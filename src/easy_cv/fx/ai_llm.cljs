(ns easy-cv.fx.ai-llm
  "Re-frame effect handlers wrapping public/ai-worker.js (Gemma 4 / SmolLM2 /
   MediaPipe DecisionMaker) and Chrome Built-in AI (window.LanguageModel)."
  (:require [clojure.string :as str]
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
  (if (and (exists? js/document)
           (not-empty (.-baseURI js/document))
           (exists? js/URL))
    (.-href (js/URL. rel-path (.-baseURI js/document)))
    rel-path))

(defn- next-req-id!
  [prefix]
  (str prefix "-" (swap! req-counter inc)))

(defn- dispatch-ev!
  [ev-vec fallback-kw payload]
  (let [target (or ev-vec [fallback-kw])]
    (rf/dispatch (conj target payload))))

(defn- progress-payload
  [msg]
  (select-keys msg [:status :file :progress :loaded :total]))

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
                :scores (:scores msg)})}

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

(defn- reset-worker!
  []
  (when-let [^js w @worker-atom]
    (try (.terminate w) (catch :default _ nil)))
  (reset! worker-atom nil)
  (reset! callbacks-atom {:llm nil :decision nil :requests {}}))

(defn- handle-worker-message!
  [^js event]
  (when-let [raw (.-data event)]
    (let [msg (js->clj raw :keywordize-keys true)]
      (when-let [route (get message-routes (:type msg))]
        (let [req-id (:reqId msg)
              cb (resolve-callback @callbacks-atom req-id route)]
          (when (= "worker-error" (:type msg))
            (swap! callbacks-atom assoc :requests {}))
          (when (and (:terminal? route) req-id)
            (swap! callbacks-atom update :requests dissoc req-id))
          (dispatch-ev! cb (:fallback route) ((:payload route) msg)))))))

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

(rf/reg-fx :ai/probe-chrome-llm probe-chrome-llm-fx!)
(rf/reg-fx :ai/load-llm load-llm-fx!)
(rf/reg-fx :ai/load-decision-model load-decision-model-fx!)
(rf/reg-fx :ai/generate generate-fx!)
(rf/reg-fx :ai/evaluate-decisions evaluate-decisions-fx!)
(rf/reg-fx :ai/abort abort-fx!)
(rf/reg-fx :ai/unload unload-llm-fx!)
(rf/reg-fx :ai/terminate terminate-worker!)
