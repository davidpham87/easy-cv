(ns easy-cv.fx.ai-llm
  "Re-frame effect handlers wrapping public/ai-worker.js (Gemma 4 / SmolLM2 /
   MediaPipe DecisionMaker), Chrome Built-in AI (window.LanguageModel), and
   browser Cache Storage inspection for cached model weights."
  (:require [cljs-worker.browser :as wb]
            [clojure.string :as str]
            [easy-cv.core.ai.catalog :as catalog]
            [re-frame.core :as rf]))

(defonce ^:private worker-atom (atom nil))
(defonce ^:private callbacks-atom (atom {:llm nil
                                         :decision nil
                                         :requests {}}))
(defonce ^:private req-counter (atom 0))
(defonce ^:private active-backend-atom (atom :worker))
(defonce ^:private chrome-state-atom (atom {:session nil
                                            :abort-controller nil
                                            :req-id nil}))

(defn resolve-asset-url
  "Resolve a relative asset path against document.baseURI when available
   (supports root and GitHub Pages subpath hosting like /easy-cv/)."
  [rel-path]
  (wb/resolve-asset-url rel-path))

(defn- next-req-id!
  [prefix]
  (str prefix "-" (swap! req-counter inc)))

(defn- dispatch-ev!
  [ev-vec fallback-kw payload]
  (let [target (or ev-vec [fallback-kw])]
    (rf/dispatch (conj target payload))))

(defn- progress-payload
  [msg]
  (select-keys msg [:phase :status :file :progress :loaded :total]))

(def ^:private message-routes
  {"llm-progress"
   {:slot :llm
    :cb-key :on-progress
    :fallback :ai/llm-progress
    :payload progress-payload}

   "llm-ready"
   {:slot :llm
    :cb-key :on-ready
    :fallback :ai/llm-ready
    :payload (fn [msg] {:model-id (:modelId msg) :device (:device msg)})}

   "llm-error"
   {:slot :llm
    :cb-key :on-error
    :fallback :ai/llm-error
    :payload (fn [msg] {:model-id (:modelId msg) :error (:error msg)})}

   "token"
   {:slot :req
    :cb-key :on-token
    :fallback :ai/token
    :payload (fn [msg] {:req-id (:reqId msg) :text (:text msg)})}

   "generation-done"
   {:slot :req
    :cb-key :on-done
    :fallback :ai/generation-done
    :terminal? true
    :payload (fn [msg]
               {:req-id (:reqId msg)
                :text (:text msg)
                :aborted? (boolean (:aborted msg))})}

   "generation-error"
   {:slot :req
    :cb-key :on-error
    :fallback :ai/generation-error
    :terminal? true
    :payload (fn [msg] {:req-id (:reqId msg) :error (:error msg)})}

   "aborted"
   {:slot :req
    :cb-key :on-abort
    :fallback :ai/aborted
    :terminal? true
    :payload (fn [msg] {:req-id (:reqId msg)})}

   "decision-progress"
   {:slot :decision
    :cb-key :on-progress
    :fallback :ai/decision-progress
    :payload progress-payload}

   "decision-ready"
   {:slot :decision
    :cb-key :on-ready
    :fallback :ai/decision-ready
    :payload (fn [msg] {:engine (:engine msg) :model-id (:modelId msg)})}

   "decision-results"
   {:slot :req
    :cb-key :on-results
    :fallback :ai/decision-results
    :terminal? true
    :payload (fn [msg]
               {:req-id (:reqId msg)
                :engine (:engine msg)
                :scores (some-> (:scores msg)
                                (js->clj :keywordize-keys true))})}

   "decision-error"
   {:slot :req-or-decision
    :cb-key :on-error
    :fallback :ai/decision-error
    :terminal? true
    :payload (fn [msg] {:req-id (:reqId msg) :error (:error msg)})}

   "worker-error"
   {:slot :none
    :fallback :ai/worker-error
    :payload (fn [msg] {:error (:error msg)})}})

(defn- resolve-callback
  [callbacks req-id {:keys [slot cb-key]}]
  (case slot
    :llm (get-in callbacks [:llm cb-key])
    :decision (get-in callbacks [:decision cb-key])
    :req (get-in callbacks [:requests req-id cb-key])
    :req-or-decision (or (get-in callbacks [:requests req-id cb-key])
                         (get-in callbacks [:decision cb-key]))
    nil))

(declare cancel-all-token-pumps!)

(defn- reset-worker!
  []
  (cancel-all-token-pumps!)
  (when-let [^js w @worker-atom]
    (try (.terminate w) (catch :default _ nil)))
  (reset! worker-atom nil)
  (reset! callbacks-atom {:llm nil :decision nil :requests {}}))

(def ^:private shallow-ai-codec
  "Shallow JS adapter translating ai-worker.js headers without deep js->clj."
  (wb/make-shallow-js-codec
   {:to-wire   clj->js
    :from-wire (fn [^js raw]
                 {:type     (.-type raw)
                  :reqId    (.-reqId raw)
                  :modelId  (.-modelId raw)
                  :device   (.-device raw)
                  :engine   (.-engine raw)
                  :text     (.-text raw)
                  :aborted  (.-aborted raw)
                  :error    (.-error raw)
                  :scores   (.-scores raw)
                  :phase    (.-phase raw)
                  :status   (.-status raw)
                  :file     (.-file raw)
                  :progress (.-progress raw)
                  :loaded   (.-loaded raw)
                  :total    (.-total raw)})}))

(defonce ^:private token-pumps-atom (atom {}))

(defn- flush-token-pump!
  [req-id]
  (when-let [pump (get @token-pumps-atom req-id)]
    (swap! token-pumps-atom dissoc req-id)
    ((:flush! pump))))

(defn- cancel-all-token-pumps!
  []
  (doseq [[_ pump] @token-pumps-atom]
    ((:cancel! pump)))
  (reset! token-pumps-atom {}))

(defn- push-token!
  [req-id cb fallback text]
  (when (and req-id (not-empty text))
    (let [pump (or (get @token-pumps-atom req-id)
                   (let [p (wb/create-stream-pump
                            {:mode     :raf
                             :strategy :concat
                             :on-flush #(dispatch-ev!
                                         cb fallback
                                         {:req-id req-id :text %})})]
                     (swap! token-pumps-atom assoc req-id p)
                     p))]
      ((:push! pump) text))))

(defn- handle-worker-message!
  [^js event]
  (when-let [raw (.-data event)]
    (let [msg (wb/decode-frame shallow-ai-codec raw)]
      (when-let [route (get message-routes (:type msg))]
        (let [t      (:type msg)
              req-id (:reqId msg)
              cb     (resolve-callback @callbacks-atom req-id route)]
          (cond
            (= "token" t)
            (push-token! req-id cb (:fallback route) (:text msg))

            :else
            (do
              (when (= "worker-error" t)
                (cancel-all-token-pumps!)
                (swap! callbacks-atom assoc :requests {}))
              (when (and (:terminal? route) req-id)
                (flush-token-pump! req-id)
                (swap! callbacks-atom update :requests dissoc req-id))
              (dispatch-ev! cb (:fallback route)
                            ((:payload route) msg)))))))))

(defn- handle-worker-error!
  [^js err]
  (let [message (or (and err (.-message err))
                    (str err)
                    "AI Web Worker encountered an unexpected error.")]
    (reset-worker!)
    (rf/dispatch [:ai/worker-error {:error message}])))

(defn ensure-worker!
  "Lazily instantiate the ES module AI Web Worker."
  []
  (if-let [w @worker-atom]
    w
    (when (exists? js/Worker)
      (let [url (resolve-asset-url "ai-worker.js")
            ^js w (js/Worker. url #js {"type" "module"})]
        (set! (.-onmessage w) handle-worker-message!)
        (set! (.-onerror w) handle-worker-error!)
        (reset! worker-atom w)
        w))))

(defn- post-to-worker!
  [payload on-error fallback-kw]
  (if-let [^js w (ensure-worker!)]
    (.postMessage w (clj->js payload))
    (dispatch-ev! on-error fallback-kw
                  {:error "Web Workers are not available in this environment."})))

;; ---------------------------------------------------------------------------
;; Chrome Built-in AI (window.LanguageModel / Prompt API)
;; ---------------------------------------------------------------------------

(def ^:private chrome-unavailable-msg
  (str "Chrome Built-in AI (window.LanguageModel) is unavailable in this browser. "
       "Requires desktop Chrome 138+/148+ with Gemini Nano Prompt API enabled and sufficient local storage/VRAM. "
       "Select Gemma 4 or SmolLM2 instead."))

(defn- language-model-api
  []
  (when (and (exists? js/LanguageModel)
             (fn? (.-availability js/LanguageModel))
             (fn? (.-create js/LanguageModel)))
    js/LanguageModel))

(defn- chrome-backend?
  [backend model-id]
  (or (= backend :chrome-prompt-api)
      (= backend "chrome-prompt-api")
      (= model-id "chrome-builtin-language-model")))

(defn- destroy-session!
  [^js session]
  (when (and session (fn? (.-destroy session)))
    (try (.destroy session) (catch :default _ nil))))

(defn- reset-chrome-llm!
  []
  (let [{:keys [session abort-controller]} @chrome-state-atom]
    (when (and abort-controller (fn? (.-abort ^js abort-controller)))
      (try (.abort ^js abort-controller) (catch :default _ nil)))
    (destroy-session! session)
    (reset! chrome-state-atom {:session nil :abort-controller nil :req-id nil})))

(defn- extract-chunk-delta
  [accumulated chunk]
  (let [s (str chunk)]
    (if (and (>= (count accumulated) 16)
             (> (count s) (count accumulated))
             (str/starts-with? s accumulated))
      (subs s (count accumulated))
      s)))

(defn- split-messages-for-chrome
  [messages]
  (let [sys-msgs (->> messages
                      (filter #(= "system" (:role %)))
                      (mapv (fn [{:keys [content]}]
                              {:role "system" :content (or content "")})))
        turns (->> messages
                   (remove #(= "system" (:role %)))
                   (mapv (fn [{:keys [role content]}]
                           {:role (if (= "assistant" role) "assistant" "user")
                            :content (or content "")})))
        prior (if (> (count turns) 1) (subvec turns 0 (dec (count turns))) [])
        prompt (or (:content (peek turns)) "")]
    {:initial-prompts (into sys-msgs prior)
     :prompt prompt}))

(defn- make-chrome-monitor
  [on-progress]
  (fn [^js m]
    (when (and m (fn? (.-addEventListener m)))
      (.addEventListener
       m "downloadprogress"
       (fn [^js e]
         (let [loaded (double (or (.-loaded e) 0))
               clamped (js/Math.max 0.0 (js/Math.min 1.0 loaded))
               pct (js/Math.round (* 100.0 clamped))]
           (dispatch-ev! on-progress :ai/llm-progress
                         {:status "downloading"
                          :file "Chrome Built-in AI (Gemini Nano)"
                          :progress pct
                          :loaded clamped
                          :total 1})))))))

(defn- load-chrome-llm!
  [{:keys [model-id on-progress on-ready on-error]}]
  (let [mid (or model-id "chrome-builtin-language-model")
        ^js api (language-model-api)]
    (if-not api
      (dispatch-ev! on-error :ai/llm-error {:model-id mid :error chrome-unavailable-msg})
      (-> (.availability api)
          (.then (fn [status]
                   (if (= "unavailable" (str status))
                     (js/Promise.reject (js/Error. chrome-unavailable-msg))
                     (do
                       (reset-chrome-llm!)
                       (.create api #js {:monitor (make-chrome-monitor on-progress)})))))
          (.then (fn [^js session]
                   (reset! chrome-state-atom {:session session :abort-controller nil :req-id nil})
                   (reset! active-backend-atom :chrome-prompt-api)
                   (dispatch-ev! on-ready :ai/llm-ready
                                 {:model-id mid :device "chrome-builtin"})))
          (.catch (fn [^js err]
                    (dispatch-ev! on-error :ai/llm-error
                                  {:model-id mid
                                   :error (or (and err (.-message err))
                                              (str err)
                                              chrome-unavailable-msg)})))))))

(defn- stream-chrome-response!
  [^js stream ^js turn-session ^js abort-ctrl rid {:keys [on-token on-done on-error]}]
  (let [^js reader (.getReader stream)
        acc (atom "")]
    (letfn [(cleanup! []
              (destroy-session! turn-session)
              (swap! chrome-state-atom assoc :abort-controller nil :req-id nil))
            (pump! []
              (-> (.read reader)
                  (.then (fn [^js chunk]
                           (if (.-done chunk)
                             (do (cleanup!)
                                 (dispatch-ev! on-done :ai/generation-done
                                               {:req-id rid :text @acc :aborted? false}))
                             (let [delta (extract-chunk-delta @acc (.-value chunk))]
                               (when (seq delta)
                                 (swap! acc str delta)
                                 (dispatch-ev! on-token :ai/token {:req-id rid :text delta}))
                               (pump!)))))
                  (.catch (fn [^js err]
                            (let [aborted? (or (and abort-ctrl (.-aborted (.-signal abort-ctrl)))
                                               (= "AbortError" (and err (.-name err))))]
                              (cleanup!)
                              (if aborted?
                                (dispatch-ev! on-done :ai/generation-done
                                              {:req-id rid :text @acc :aborted? true})
                                (dispatch-ev! on-error :ai/generation-error
                                              {:req-id rid
                                               :error (or (and err (.-message err))
                                                          (str err)
                                                          "Chrome Built-in AI generation failed.")})))))))]
      (pump!))))

(defn- generate-chrome-llm!
  [{:keys [req-id messages on-token on-done on-error]}]
  (let [rid (or req-id (next-req-id! "gen"))
        ^js base-session (:session @chrome-state-atom)
        ^js api (language-model-api)]
    (if-not (and base-session api)
      (dispatch-ev! on-error :ai/generation-error
                    {:req-id rid :error "Chrome Built-in AI session is not loaded yet."})
      (let [{:keys [initial-prompts prompt]} (split-messages-for-chrome messages)
            ^js abort-ctrl (when (exists? js/AbortController) (js/AbortController.))
            session-promise (if (seq initial-prompts)
                              (.create api #js {:initialPrompts (clj->js initial-prompts)})
                              (.clone base-session))]
        (swap! chrome-state-atom assoc :abort-controller abort-ctrl :req-id rid)
        (-> session-promise
            (.then (fn [^js turn-session]
                     (let [opts (if abort-ctrl #js {:signal (.-signal abort-ctrl)} #js {})
                           stream (.promptStreaming turn-session prompt opts)]
                       (stream-chrome-response! stream turn-session abort-ctrl rid
                                                {:on-token on-token
                                                 :on-done on-done
                                                 :on-error on-error}))))
            (.catch (fn [^js err]
                      (swap! chrome-state-atom assoc :abort-controller nil :req-id nil)
                      (dispatch-ev! on-error :ai/generation-error
                                    {:req-id rid
                                     :error (or (and err (.-message err))
                                                (str err)
                                                "Chrome Built-in AI generation failed.")}))))))))

(defn probe-chrome-llm-fx!
  "Effect handler for :ai/probe-chrome-llm."
  [{:keys [on-result]}]
  (if-let [^js api (language-model-api)]
    (-> (.availability api)
        (.then (fn [status]
                 (let [st (or (some-> status str) "unavailable")]
                   (dispatch-ev! on-result :ai/chrome-llm-availability
                                 {:status st :supported? (not= "unavailable" st)}))))
        (.catch (fn [^js err]
                  (dispatch-ev! on-result :ai/chrome-llm-availability
                                {:status "unavailable"
                                 :supported? false
                                 :error (and err (.-message err))}))))
    (dispatch-ev! on-result :ai/chrome-llm-availability
                  {:status "unavailable" :supported? false})))

;; ---------------------------------------------------------------------------
;; Re-frame Effect Handlers
;; ---------------------------------------------------------------------------

(defn load-llm-fx!
  "Effect handler for :ai/load-llm."
  [{:keys [backend model-id on-progress on-ready on-error] :as opts}]
  (if (chrome-backend? backend model-id)
    (load-chrome-llm! opts)
    (do
      (reset-chrome-llm!)
      (reset! active-backend-atom :worker)
      (swap! callbacks-atom assoc :llm {:on-progress on-progress
                                        :on-ready on-ready
                                        :on-error on-error})
      (post-to-worker! {:type "load-llm"
                        :modelId model-id}
                       on-error
                       :ai/llm-error))))

(defn load-decision-model-fx!
  "Effect handler for :ai/load-decision-model."
  [{:keys [backend model-id on-progress on-ready on-error]}]
  (swap! callbacks-atom assoc :decision {:on-progress on-progress
                                         :on-ready on-ready
                                         :on-error on-error})
  (post-to-worker! (cond-> {:type "load-decision-model"
                            :backend (or backend "mediapipe")}
                     model-id (assoc :modelId model-id))
                   on-error
                   :ai/decision-error))

(defn generate-fx!
  "Effect handler for :ai/generate."
  [{:keys [req-id messages max-new-tokens on-token on-done on-error on-abort] :as opts}]
  (if (= :chrome-prompt-api @active-backend-atom)
    (generate-chrome-llm! opts)
    (let [rid (or req-id (next-req-id! "gen"))]
      (swap! callbacks-atom assoc-in [:requests rid]
             {:on-token on-token
              :on-done on-done
              :on-error on-error
              :on-abort on-abort})
      (post-to-worker! {:type "generate"
                        :reqId rid
                        :messages (vec messages)
                        :maxNewTokens (or max-new-tokens 1024)}
                       on-error
                       :ai/generation-error))))

(defn evaluate-decisions-fx!
  "Effect handler for :ai/evaluate-decisions."
  [{:keys [req-id job-offer items on-results on-error]}]
  (let [rid (or req-id (next-req-id! "dec"))]
    (swap! callbacks-atom assoc-in [:requests rid]
           {:on-results on-results
            :on-error on-error})
    (post-to-worker! {:type "evaluate-decisions"
                      :reqId rid
                      :jobOffer (or job-offer "")
                      :items (mapv (fn [{:keys [uuid text]}]
                                     {:uuid (str uuid)
                                      :text (or text "")})
                                   items)}
                     on-error
                     :ai/decision-error)))

(defn abort-fx!
  "Effect handler for :ai/abort."
  [req]
  (if (= :chrome-prompt-api @active-backend-atom)
    (when-let [^js ctrl (:abort-controller @chrome-state-atom)]
      (try (.abort ctrl) (catch :default _ nil)))
    (when-let [^js w @worker-atom]
      (.postMessage w (clj->js {:type "abort"
                                :reqId (:req-id req)})))))

(defn unload-llm-fx!
  "Effect handler for :ai/unload. Destroys any active Chrome Built-in AI session."
  [_]
  (reset-chrome-llm!)
  (reset! active-backend-atom :worker))

(defn terminate-worker!
  "Terminate the active AI Web Worker, destroy Chrome AI session, and clear state."
  [_]
  (reset-chrome-llm!)
  (reset! active-backend-atom :worker)
  (reset-worker!))

;; ---------------------------------------------------------------------------
;; Browser Model Cache Storage Inspection & Management
;; ---------------------------------------------------------------------------

(def ^:private transformers-cache-name "transformers-cache")
(def ^:private cache-meta-storage-key "easy-cv/ai-model-cache-meta")

(defn- browser-caches-api
  []
  (when (and (exists? js/caches) (fn? (.-open js/caches)))
    js/caches))

(defn- write-cache-meta!
  [summary]
  (when (exists? js/localStorage)
    (try
      (let [payload {:updated-at (.now js/Date)
                     :total-bytes (:total-bytes summary)
                     :total-mb (:total-mb summary)
                     :models (into {}
                                   (keep (fn [[k v]]
                                           (when (or (:cached? v) (:partial? v))
                                             [(name k) (select-keys v [:cached? :partial? :file-count :bytes :mb])])))
                                   (:models summary))}]
        (.setItem js/localStorage cache-meta-storage-key
                  (js/JSON.stringify (clj->js payload))))
      (catch :default _ nil))))

(defn- response-content-length
  [^js resp]
  (if (and resp (.-headers resp) (fn? (.-get (.-headers resp))))
    (let [raw (.get (.-headers resp) "content-length")
          parsed (when raw (js/parseInt raw 10))]
      (if (and (number? parsed) (not (js/Number.isNaN parsed)) (pos? parsed))
        parsed
        0))
    0))

(defn- inspect-cache-request
  [^js cache ^js req]
  (let [url (or (and req (.-url req)) "")]
    (-> (.match cache req)
        (.then (fn [^js resp]
                 {:url url
                  :bytes (response-content-length resp)}))
        (.catch (fn [_] {:url url :bytes 0})))))

(defn check-cache-fx!
  "Effect handler for :ai/check-cache. Scans Cache Storage ('transformers-cache')
   without loading model weight blobs into RAM."
  [{:keys [on-result]}]
  (if-let [^js caches-api (browser-caches-api)]
    (-> (.open caches-api transformers-cache-name)
        (.then (fn [^js cache]
                 (-> (.keys cache)
                     (.then (fn [reqs]
                              (js/Promise.all
                               (clj->js (map #(inspect-cache-request cache %) (array-seq reqs)))))))))
        (.then (fn [entries-arr]
                 (let [entries (vec (array-seq entries-arr))
                       summary (catalog/summarize-cached-entries entries)]
                   (write-cache-meta! summary)
                   (dispatch-ev! on-result :ai/cache-status
                                 (assoc summary :supported? true)))))
        (.catch (fn [^js err]
                  (dispatch-ev! on-result :ai/cache-status
                                {:supported? true
                                 :models {}
                                 :total-bytes 0
                                 :total-mb 0.0
                                 :error (or (and err (.-message err)) (str err))}))))
    (dispatch-ev! on-result :ai/cache-status
                  {:supported? false :models {} :total-bytes 0 :total-mb 0.0})))

(defn- delete-matching-cache-entries!
  [^js cache model repo]
  (-> (.keys cache)
      (.then (fn [reqs]
               (let [matches (filter (fn [^js req]
                                       (let [url (or (and req (.-url req)) "")]
                                         (if model
                                           (catalog/model-cache-match? model url)
                                           (and (string? repo)
                                                (not (str/blank? repo))
                                                (str/includes? url repo)))))
                                     (array-seq reqs))]
                 (js/Promise.all
                  (clj->js (map #(.delete cache %) matches))))))))

(defn clear-cache-fx!
  "Effect handler for :ai/clear-cache. Deletes cached entries for a specific
   :model-id / :repo, or clears the entire 'transformers-cache' when omitted."
  [{:keys [model-id repo on-result]}]
  (if-let [^js caches-api (browser-caches-api)]
    (let [model (when model-id (catalog/get-model model-id))
          target-repo (or repo (:model/repo model) (:model/url model))
          refresh! (fn [] (check-cache-fx! {:on-result on-result}))]
      (-> (if (or model target-repo)
            (-> (.open caches-api transformers-cache-name)
                (.then #(delete-matching-cache-entries! % model target-repo)))
            (.delete caches-api transformers-cache-name))
          (.then (fn [_] (refresh!)))
          (.catch (fn [_] (refresh!)))))
    (dispatch-ev! on-result :ai/cache-status
                  {:supported? false :models {} :total-bytes 0 :total-mb 0.0})))

(rf/reg-fx :ai/probe-chrome-llm probe-chrome-llm-fx!)
(rf/reg-fx :ai/check-cache check-cache-fx!)
(rf/reg-fx :ai/clear-cache clear-cache-fx!)
(rf/reg-fx :ai/load-llm load-llm-fx!)
(rf/reg-fx :ai/load-decision-model load-decision-model-fx!)
(rf/reg-fx :ai/generate generate-fx!)
(rf/reg-fx :ai/evaluate-decisions evaluate-decisions-fx!)
(rf/reg-fx :ai/abort abort-fx!)
(rf/reg-fx :ai/unload unload-llm-fx!)
(rf/reg-fx :ai/terminate terminate-worker!)
