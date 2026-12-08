(ns easy-cv.fx.ai-llm
  "Re-frame effect handlers wrapping public/ai-worker.js for Gemma 4 LLM
   and MediaPipe DecisionMaker / EmbeddingGemma 2."
  (:require [re-frame.core :as rf]))

(defonce ^:private worker-atom (atom nil))
(defonce ^:private callbacks-atom (atom {:llm nil
                                         :decision nil
                                         :requests {}}))
(defonce ^:private req-counter (atom 0))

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

(defn load-llm-fx!
  "Effect handler for :ai/load-llm."
  [{:keys [model-id on-progress on-ready on-error]}]
  (swap! callbacks-atom assoc :llm {:on-progress on-progress
                                    :on-ready on-ready
                                    :on-error on-error})
  (post-to-worker! {:type "load-llm"
                    :modelId model-id}
                   on-error
                   :ai/llm-error))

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
  [{:keys [req-id messages max-new-tokens on-token on-done on-error on-abort]}]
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
                     :ai/generation-error)))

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
  (when-let [^js w @worker-atom]
    (.postMessage w (clj->js {:type "abort"
                              :reqId (:req-id req)}))))

(defn terminate-worker!
  "Terminate the active AI Web Worker and clear callback state."
  [_]
  (reset-worker!))

(rf/reg-fx :ai/load-llm load-llm-fx!)
(rf/reg-fx :ai/load-decision-model load-decision-model-fx!)
(rf/reg-fx :ai/generate generate-fx!)
(rf/reg-fx :ai/evaluate-decisions evaluate-decisions-fx!)
(rf/reg-fx :ai/abort abort-fx!)
(rf/reg-fx :ai/terminate terminate-worker!)
