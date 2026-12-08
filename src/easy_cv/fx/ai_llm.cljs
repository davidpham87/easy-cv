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

(defn- handle-worker-message!
  [^js event]
  (let [raw (.-data event)
        msg (when raw (js->clj raw :keywordize-keys true))
        msg-type (:type msg)
        req-id (:reqId msg)
        {:keys [llm decision requests]} @callbacks-atom
        req-cb (get requests req-id)]
    (case msg-type
      "llm-progress"
      (dispatch-ev! (:on-progress llm) :ai/llm-progress
                    {:status (:status msg)
                     :file (:file msg)
                     :progress (:progress msg)
                     :loaded (:loaded msg)
                     :total (:total msg)})

      "llm-ready"
      (dispatch-ev! (:on-ready llm) :ai/llm-ready
                    {:model-id (:modelId msg)
                     :device (:device msg)})

      "llm-error"
      (dispatch-ev! (:on-error llm) :ai/llm-error
                    {:model-id (:modelId msg)
                     :error (:error msg)})

      "token"
      (dispatch-ev! (:on-token req-cb) :ai/token
                    {:req-id req-id
                     :text (:text msg)})

      "generation-done"
      (do
        (swap! callbacks-atom update :requests dissoc req-id)
        (dispatch-ev! (:on-done req-cb) :ai/generation-done
                      {:req-id req-id
                       :text (:text msg)
                       :aborted? (boolean (:aborted msg))}))

      "generation-error"
      (do
        (swap! callbacks-atom update :requests dissoc req-id)
        (dispatch-ev! (:on-error req-cb) :ai/generation-error
                      {:req-id req-id
                       :error (:error msg)}))

      "aborted"
      (do
        (when req-id
          (swap! callbacks-atom update :requests dissoc req-id))
        (dispatch-ev! (:on-abort req-cb) :ai/aborted
                      {:req-id req-id}))

      "decision-progress"
      (dispatch-ev! (:on-progress decision) :ai/decision-progress
                    {:status (:status msg)
                     :file (:file msg)
                     :progress (:progress msg)
                     :loaded (:loaded msg)
                     :total (:total msg)})

      "decision-ready"
      (dispatch-ev! (:on-ready decision) :ai/decision-ready
                    {:engine (:engine msg)
                     :model-id (:modelId msg)})

      "decision-results"
      (do
        (swap! callbacks-atom update :requests dissoc req-id)
        (dispatch-ev! (:on-results req-cb) :ai/decision-results
                      {:req-id req-id
                       :engine (:engine msg)
                       :scores (:scores msg)}))

      "decision-error"
      (do
        (when req-id
          (swap! callbacks-atom update :requests dissoc req-id))
        (dispatch-ev! (or (:on-error req-cb) (:on-error decision))
                      :ai/decision-error
                      {:req-id req-id
                       :error (:error msg)}))

      "worker-error"
      (rf/dispatch [:ai/worker-error {:error (:error msg)}])

      nil)))

(defn- handle-worker-error!
  [^js err]
  (let [message (or (.-message err) (str err))]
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
  (when-let [^js w @worker-atom]
    (.terminate w)
    (reset! worker-atom nil)
    (reset! callbacks-atom {:llm nil :decision nil :requests {}})))

(rf/reg-fx :ai/load-llm load-llm-fx!)
(rf/reg-fx :ai/load-decision-model load-decision-model-fx!)
(rf/reg-fx :ai/generate generate-fx!)
(rf/reg-fx :ai/evaluate-decisions evaluate-decisions-fx!)
(rf/reg-fx :ai/abort abort-fx!)
(rf/reg-fx :ai/terminate terminate-worker!)
