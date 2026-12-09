(ns easy-cv.ui.views.ai-chat-events
  "Re-frame state, coeffects, events, and subscriptions for the AI Studio view."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [datascript.core :as d]
            [easy-cv.core.ai-assistant :as ai]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.ai-llm]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.doc-parser]
            [easy-cv.ui.views.preview :as preview]
            [re-frame.core :as rf]))

;; ---------------------------------------------------------------------------
;; Default State & Pure Helpers
;; ---------------------------------------------------------------------------

(def default-slice
  {:selected-llm-id ai/default-llm-id
   :llm-status :idle
   :llm-device nil
   :llm-progress nil
   :llm-error nil
   :chrome-llm-availability nil
   :model-cache {:supported? false
                 :models {}
                 :total-bytes 0
                 :total-mb 0.0
                 :checking? false}
   :decision-status :idle
   :decision-engine nil
   :decision-progress nil
   :decision-error nil
   :generating? false
   :active-req-id nil
   :streaming-text ""
   :chat-input ""
   :messages []
   :uploaded-doc nil
   :doc-error nil
   :job-offer-text ""
   :job-offer-filename nil
   :job-scoring? false
   :ranked-facts []
   :ranking-engine nil
   :right-tab :cv})

(defonce ^:private msg-counter (atom 0))

(defn- next-msg-id
  []
  (str "ai-msg-" (swap! msg-counter inc)))

(defn- strip-db-ids
  [form]
  (walk/postwalk #(if (map? %) (dissoc % :db/id) %) form))

(defn- pull-ai-facts
  "Pull archive facts with resolved organization/skill refs for AI context."
  [ds-db]
  (->> (d/q '[:find [(pull ?e [* {:history/organization [:item/uuid :org/name :org/type :org/location :org/url]
                                  :project/skills [:item/uuid :skill/name]}]) ...]
              :where [?e :item/uuid _]]
            ds-db)
       (mapv strip-db-ids)
       (remove #(or (:highlight/text %) (:cv/id %)))
       (mapv (fn [f]
               (cond-> f
                 (and (map? (:history/organization f))
                      (empty? (:history/organization f)))
                 (dissoc :history/organization)
                 (and (coll? (:project/skills f))
                      (every? #(and (map? %) (empty? %)) (:project/skills f)))
                 (dissoc :project/skills))))
       (sort-by (comp str :item/uuid))
       vec))

(defn- pull-active-cv-config
  "Pull active CVConfig from ds-db with :cv/person normalized to UUID."
  [ds-db active-cv-id]
  (let [cfgs (db/list-cv-configs ds-db)
        target-id (or (when (some #(= active-cv-id (:cv/id %)) cfgs)
                        active-cv-id)
                      (:cv/id (first cfgs)))]
    (when target-id
      (let [pulled (d/pull ds-db '[* {:cv/person [:item/uuid]}] [:cv/id target-id])
            clean (dissoc pulled :db/id)
            p (:cv/person clean)]
        (cond
          (and (map? p) (:item/uuid p)) (assoc clean :cv/person (:item/uuid p))
          (map? p) (dissoc clean :cv/person)
          :else clean)))))

(defn- normalize-ds-tx
  "Normalize AI tool-call tx items for DataScript (:db/retractEntity -> :db.fn/retractEntity)."
  [tx]
  (mapv (fn [item]
          (if (and (vector? item) (= :db/retractEntity (first item)))
            (assoc item 0 :db.fn/retractEntity)
            item))
        tx))

(defn- append-msg
  [db msg]
  (update-in db [:ai-chat :messages]
             (fnil conj [])
             (assoc msg :id (or (:id msg) (next-msg-id)))))

(defn- chat-history->llm-messages
  "Build OpenAI/Gemma chat message list from system prompt + recent messages."
  [system-prompt messages user-prompt]
  (let [recent (->> messages
                    (filter #(#{:user :assistant} (:role %)))
                    (take-last 8)
                    (mapv (fn [{:keys [role text]}]
                            {:role (name role)
                             :content (or text "")})))]
    (into [{:role "system" :content system-prompt}]
          (conj recent {:role "user" :content user-prompt}))))

(defn- start-generation-fx
  "Build re-frame {:db ... :ai/generate ...} map (with optional :ds/transact)."
  [db {:keys [req-id messages max-new-tokens tx]}]
  (cond-> {:db (-> db
                   (assoc-in [:ai-chat :generating?] true)
                   (assoc-in [:ai-chat :active-req-id] req-id)
                   (assoc-in [:ai-chat :streaming-text] ""))
           :ai/generate {:req-id req-id
                         :messages messages
                         :max-new-tokens (or max-new-tokens 1024)
                         :on-token [::llm-token]
                         :on-done [::llm-generation-done]
                         :on-error [::llm-generation-error]
                         :on-abort [::llm-aborted]}}
    (seq tx) (assoc :ds/transact tx)))

;; ---------------------------------------------------------------------------
;; Coeffects & Simple State Events
;; ---------------------------------------------------------------------------

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(def ^:private check-cache-fx
  {:on-result [::cache-status-loaded]})

(defn- should-refresh-cache?
  [payload]
  (let [st (:status payload)
        ph (:phase payload)]
    (or (= "initializing" st)
        (= "initializing" ph)
        (= "done" st)
        (= "ready" st))))

(rf/reg-event-fx
 ::init
 (fn [{:keys [db]} _]
   {:db (-> db
            (update :ai-chat #(merge default-slice %))
            (assoc-in [:ai-chat :model-cache :checking?] true))
    :ai/probe-chrome-llm {:on-result [::chrome-llm-availability]}
    :ai/check-cache check-cache-fx}))

(rf/reg-event-db
 ::chrome-llm-availability
 (fn [db [_ {:keys [status]}]]
   (assoc-in db [:ai-chat :chrome-llm-availability] (or status "unavailable"))))

(rf/reg-event-fx
 ::check-cache
 (fn [{:keys [db]} _]
   {:db (assoc-in db [:ai-chat :model-cache :checking?] true)
    :ai/check-cache check-cache-fx}))

(rf/reg-event-db
 ::cache-status-loaded
 (fn [db [_ summary]]
   (assoc-in db [:ai-chat :model-cache]
             (merge {:supported? false
                     :models {}
                     :total-bytes 0
                     :total-mb 0.0}
                    summary
                    {:checking? false}))))

(rf/reg-event-fx
 ::clear-model-cache
 (fn [{:keys [db]} [_ model-id]]
   (let [opts (cond-> {:on-result [::cache-status-loaded]}
                (and model-id (not= model-id :all))
                (assoc :model-id (keyword model-id)))]
     {:db (assoc-in db [:ai-chat :model-cache :checking?] true)
      :ai/clear-cache opts})))

(rf/reg-event-db
 ::set-selected-llm
 (fn [db [_ model-id]]
   (assoc-in db [:ai-chat :selected-llm-id] (keyword model-id))))

(rf/reg-event-db
 ::set-chat-input
 (fn [db [_ text]]
   (assoc-in db [:ai-chat :chat-input] text)))

(rf/reg-event-db
 ::set-job-offer-text
 (fn [db [_ text]]
   (assoc-in db [:ai-chat :job-offer-text] text)))

(rf/reg-event-db
 ::set-right-tab
 (fn [db [_ tab]]
   (assoc-in db [:ai-chat :right-tab] tab)))

(rf/reg-event-db
 ::clear-uploaded-doc
 (fn [db _]
   (-> db
       (assoc-in [:ai-chat :uploaded-doc] nil)
       (assoc-in [:ai-chat :doc-error] nil))))

(rf/reg-event-db
 ::clear-chat
 (fn [db _]
   (-> db
       (assoc-in [:ai-chat :messages] [])
       (assoc-in [:ai-chat :streaming-text] ""))))

;; ---------------------------------------------------------------------------
;; Model Loading Events
;; ---------------------------------------------------------------------------

(rf/reg-event-fx
 ::load-llm
 (fn [{:keys [db]} _]
   (let [model-id (get-in db [:ai-chat :selected-llm-id] ai/default-llm-id)
         model-entry (ai/get-model model-id)
         backend (or (:model/backend model-entry) :transformers-js)
         repo (or (:model/repo model-entry) "onnx-community/gemma-4-E2B-it-ONNX")
         label (or (:model/name model-entry) repo)]
     {:db (-> db
              (assoc-in [:ai-chat :llm-status] :loading)
              (assoc-in [:ai-chat :llm-error] nil)
              (assoc-in [:ai-chat :llm-progress] {:phase "downloading" :status "initiate" :file label :progress 0}))
      :ai/load-llm {:backend backend
                    :model-id repo
                    :on-progress [::llm-progress]
                    :on-ready [::llm-ready]
                    :on-error [::llm-error]}})))

(rf/reg-event-fx
 ::llm-progress
 (fn [{:keys [db]} [_ payload]]
   (cond-> {:db (assoc-in db [:ai-chat :llm-progress] payload)}
     (should-refresh-cache? payload)
     (assoc :ai/check-cache check-cache-fx))))

(rf/reg-event-fx
 ::llm-ready
 (fn [{:keys [db]} [_ {:keys [device model-id]}]]
   {:db (cond-> (-> db
                    (assoc-in [:ai-chat :llm-status] :ready)
                    (assoc-in [:ai-chat :llm-device] (or device "webgpu"))
                    (assoc-in [:ai-chat :llm-progress] {:phase "ready" :status "ready" :file model-id :progress 100})
                    (assoc-in [:ai-chat :llm-error] nil))
          (= device "chrome-builtin")
          (assoc-in [:ai-chat :chrome-llm-availability] "available"))
    :ai/check-cache check-cache-fx}))

(rf/reg-event-fx
 ::llm-error
 (fn [{:keys [db]} [_ {:keys [error]}]]
   {:db (-> db
            (assoc-in [:ai-chat :llm-status] :error)
            (assoc-in [:ai-chat :llm-error] (or error "Failed to load local LLM model.")))
    :ai/check-cache check-cache-fx}))

(rf/reg-event-fx
 ::load-decision-model
 (fn [{:keys [db]} _]
   {:db (-> db
            (assoc-in [:ai-chat :decision-status] :loading)
            (assoc-in [:ai-chat :decision-error] nil)
            (assoc-in [:ai-chat :decision-progress] {:phase "downloading" :status "initiate" :file "EmbeddingGemma 2" :progress 0}))
    :ai/load-decision-model {:backend "mediapipe"
                             :on-progress [::decision-progress]
                             :on-ready [::decision-ready]
                             :on-error [::decision-error]}}))

(rf/reg-event-fx
 ::decision-progress
 (fn [{:keys [db]} [_ payload]]
   (cond-> {:db (assoc-in db [:ai-chat :decision-progress] payload)}
     (should-refresh-cache? payload)
     (assoc :ai/check-cache check-cache-fx))))

(rf/reg-event-fx
 ::decision-ready
 (fn [{:keys [db]} [_ {:keys [engine model-id]}]]
   {:db (-> db
            (assoc-in [:ai-chat :decision-status] :ready)
            (assoc-in [:ai-chat :decision-engine] (or engine "mediapipe"))
            (assoc-in [:ai-chat :decision-progress] {:phase "ready" :status "ready" :file model-id :progress 100})
            (assoc-in [:ai-chat :decision-error] nil))
    :ai/check-cache check-cache-fx}))

(rf/reg-event-fx
 ::decision-error
 (fn [{:keys [db]} [_ {:keys [error]}]]
   {:db (-> db
            (assoc-in [:ai-chat :decision-status] :error)
            (assoc-in [:ai-chat :decision-error] (or error "Failed to load Decision Model."))
            (assoc-in [:ai-chat :job-scoring?] false))
    :ai/check-cache check-cache-fx}))

(defn- reset-status-on-worker-error
  [status]
  (if (= status :loading) :error :idle))

(rf/reg-event-fx
 :ai/worker-error
 (fn [{:keys [db]} [_ {:keys [error]}]]
   (let [msg (or error "AI Web Worker failed unexpectedly. Try reloading the model.")
         llm-st (get-in db [:ai-chat :llm-status])
         dec-st (get-in db [:ai-chat :decision-status])]
     {:db (-> db
              (assoc-in [:ai-chat :llm-status] (reset-status-on-worker-error llm-st))
              (assoc-in [:ai-chat :decision-status] (reset-status-on-worker-error dec-st))
              (assoc-in [:ai-chat :llm-error] msg)
              (assoc-in [:ai-chat :decision-error] msg)
              (assoc-in [:ai-chat :generating?] false)
              (assoc-in [:ai-chat :active-req-id] nil)
              (assoc-in [:ai-chat :streaming-text] "")
              (assoc-in [:ai-chat :job-scoring?] false)
              (append-msg {:role :system
                           :text (str "AI Worker error: " msg)}))
      :ai/check-cache check-cache-fx})))

;; ---------------------------------------------------------------------------
;; Document Upload & Extraction Events
;; ---------------------------------------------------------------------------

(rf/reg-event-fx
 ::upload-resume-doc
 (fn [{:keys [db]} [_ file]]
   (if file
     {:db (assoc-in db [:ai-chat :doc-error] nil)
      :ai/parse-document {:file file
                          :on-success [::resume-doc-parsed]
                          :on-error [::doc-parse-error]}}
     {})))

(defn- parse-doc-offline-fx
  [db facts cv-cfg filename text]
  (let [extracted (ai/heuristic-extract-facts text)
        exec-res (ai/execute-tool-calls {:facts facts :cv-config cv-cfg}
                                        (:tool-calls extracted))
        tx (normalize-ds-tx (:tx exec-res))
        db2 (-> db
                (append-msg {:role :user
                             :text (str "Uploaded resume document: " filename
                                        " (" (count (or text "")) " chars).")})
                (append-msg {:role :assistant
                             :text (str (:summary extracted)
                                        " (Instant offline parser — load Gemma 4 above for deep semantic extraction.)")
                             :tool-results (:results exec-res)}))]
    (cond-> {:db db2}
      (seq tx) (assoc :ds/transact tx))))

(rf/reg-event-fx
 ::resume-doc-parsed
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ {:keys [filename text] :as doc}]]
   (let [llm-ready? (= :ready (get-in db [:ai-chat :llm-status]))
         facts (pull-ai-facts ds-db)
         cv-cfg (pull-active-cv-config ds-db (get-in db [:solver :active-cv-id]))
         db1 (-> db
                 (assoc-in [:ai-chat :uploaded-doc] doc)
                 (assoc-in [:ai-chat :doc-error] nil))]
     (if llm-ready?
       (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
             user-prompt (ai/build-document-parse-prompt filename text)
             db2 (append-msg db1 {:role :user
                                  :text (str "Uploaded resume document: " filename
                                             " (" (count (or text "")) " chars). Extract structured CV facts.")})]
         (start-generation-fx db2 {:req-id (str "doc-" (.now js/Date))
                                   :messages [{:role "system" :content sys-prompt}
                                              {:role "user" :content user-prompt}]
                                   :max-new-tokens 1536}))
       (parse-doc-offline-fx db1 facts cv-cfg filename text)))))

(rf/reg-event-db
 ::doc-parse-error
 (fn [db [_ {:keys [filename error]}]]
   (assoc-in db [:ai-chat :doc-error]
             (str "Could not parse " (or filename "document") ": " error))))

(rf/reg-event-fx
 ::upload-job-doc
 (fn [_ [_ file]]
   (if file
     {:ai/parse-document {:file file
                          :on-success [::job-doc-parsed]
                          :on-error [::doc-parse-error]}}
     {})))

(rf/reg-event-db
 ::job-doc-parsed
 (fn [db [_ {:keys [filename text]}]]
   (-> db
       (assoc-in [:ai-chat :job-offer-text] (or text ""))
       (assoc-in [:ai-chat :job-offer-filename] filename)
       (assoc-in [:ai-chat :doc-error] nil))))

;; ---------------------------------------------------------------------------
;; Job Offer Tailoring Events
;; ---------------------------------------------------------------------------

(defn- apply-tailor-selection
  "Shared pure helper: merge decision scores, lock :person, build tx + assistant msg."
  [db ds-db job-offer model-scores engine-kw]
  (let [facts (pull-ai-facts ds-db)
        cv-cfg (pull-active-cv-config ds-db (get-in db [:solver :active-cv-id]))
        opts (if (seq model-scores)
               {:threshold 0.45}
               {:threshold 0.15 :model-weight 0.0})
        res (ai/apply-job-selection {:facts facts :cv-config cv-cfg}
                                    job-offer model-scores opts)
        tx (normalize-ds-tx (:tx res))
        new-cv-id (get-in res [:cv-config :cv/id])
        engine-label (case engine-kw
                       :mediapipe "MediaPipe DecisionMaker (EmbeddingGemma 2)"
                       :onnx "EmbeddingGemma 2 ONNX"
                       "Instant Local BM25 / TF-IDF")
        db1 (-> db
                (assoc-in [:ai-chat :job-scoring?] false)
                (assoc-in [:ai-chat :ranked-facts] (:ranked res))
                (assoc-in [:ai-chat :ranking-engine] engine-kw)
                (cond-> new-cv-id (assoc-in [:solver :active-cv-id] new-cv-id))
                (append-msg {:role :assistant
                             :text (str "Tailored CV using " engine-label ". "
                                        (:summary res)
                                        " All :person contact facts are deterministically locked.")
                             :tool-results [res]}))]
    {:db db1 :tx tx :ranked (:ranked res) :facts facts :cv-cfg (or (:cv-config res) cv-cfg)}))

(defn- tailor-llm-or-tx-fx
  [{:keys [db tx ranked facts cv-cfg]} job-offer req-prefix]
  (if (= :ready (get-in db [:ai-chat :llm-status]))
    (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
          user-prompt (ai/build-job-offer-prompt job-offer
                                                 {:ranked-facts ranked
                                                  :cv-title (:cv/title cv-cfg)})]
      (start-generation-fx db {:req-id (str req-prefix (.now js/Date))
                               :messages [{:role "system" :content sys-prompt}
                                          {:role "user" :content user-prompt}]
                               :max-new-tokens 1024
                               :tx tx}))
    (cond-> {:db db}
      (seq tx) (assoc :ds/transact tx))))

(rf/reg-event-fx
 ::tailor-to-job
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (let [job-offer (str/trim (get-in db [:ai-chat :job-offer-text] ""))]
     (if (str/blank? job-offer)
       {:db (append-msg db {:role :system
                            :text "Paste or upload a job offer first, then click Tailor CV to Job."})}
       (let [facts (pull-ai-facts ds-db)
             decision-ready? (= :ready (get-in db [:ai-chat :decision-status]))
             db1 (append-msg db {:role :user
                                 :text (str "Tailor my CV to this job offer ("
                                            (count job-offer) " chars).")})]
         (if decision-ready?
           (let [questions (ai/build-decision-questions facts job-offer)
                 items (mapv #(select-keys % [:uuid :text]) questions)]
             {:db (assoc-in db1 [:ai-chat :job-scoring?] true)
              :ai/evaluate-decisions {:job-offer job-offer
                                      :items items
                                      :on-results [::job-decision-results]
                                      :on-error [::decision-error]}})
           (-> (apply-tailor-selection db1 ds-db job-offer nil :bm25-tfidf)
               (tailor-llm-or-tx-fx job-offer "tailor-"))))))))

(rf/reg-event-fx
 ::job-decision-results
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ {:keys [engine scores]}]]
   (let [job-offer (get-in db [:ai-chat :job-offer-text] "")
         engine-kw (keyword (or engine "mediapipe"))]
     (-> (apply-tailor-selection db ds-db job-offer scores engine-kw)
         (tailor-llm-or-tx-fx job-offer "tailor-llm-")))))

;; ---------------------------------------------------------------------------
;; Conversational Chat & Tool-Call Execution Events
;; ---------------------------------------------------------------------------

(defn- exec-offline-calls-fx
  [db facts cv-cfg calls summary-text]
  (let [exec-res (ai/execute-tool-calls {:facts facts :cv-config cv-cfg} calls)
        tx (normalize-ds-tx (:tx exec-res))
        db2 (append-msg db {:role :assistant
                            :text summary-text
                            :tool-results (:results exec-res)})]
    (cond-> {:db db2}
      (seq tx) (assoc :ds/transact tx))))

(defn- send-chat-offline-fx
  [db facts cv-cfg text]
  (let [parsed-calls (ai/parse-tool-calls text)]
    (if (seq parsed-calls)
      (exec-offline-calls-fx db facts cv-cfg parsed-calls
                             (str "Executed " (count parsed-calls) " structured tool call(s)."))
      (let [extracted (ai/heuristic-extract-facts text)]
        (if (seq (:tool-calls extracted))
          (exec-offline-calls-fx db facts cv-cfg (:tool-calls extracted)
                                 (str (:summary extracted)
                                      " (Load Gemma 4 above for full conversational reasoning.)"))
          {:db (append-msg db
                           {:role :assistant
                            :text (str "Gemma 4 is not loaded yet. Click \"Download / Load Gemma 4\" above for conversational AI, "
                                       "or paste resume text / a job offer / JSON tool calls to run instantly offline.")})})))))

(rf/reg-event-fx
 ::send-chat
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ override-text]]
   (let [text (str/trim (or override-text (get-in db [:ai-chat :chat-input] "")))]
     (if (str/blank? text)
       {}
       (let [facts (pull-ai-facts ds-db)
             cv-cfg (pull-active-cv-config ds-db (get-in db [:solver :active-cv-id]))
             prev-msgs (get-in db [:ai-chat :messages] [])
             db1 (-> db
                     (assoc-in [:ai-chat :chat-input] "")
                     (append-msg {:role :user :text text}))]
         (if (= :ready (get-in db [:ai-chat :llm-status]))
           (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
                 llm-msgs (chat-history->llm-messages sys-prompt prev-msgs text)]
             (start-generation-fx db1 {:req-id (str "chat-" (.now js/Date))
                                       :messages llm-msgs
                                       :max-new-tokens 1024}))
           (send-chat-offline-fx db1 facts cv-cfg text)))))))

(rf/reg-event-db
 ::llm-token
 (fn [db [_ {:keys [text]}]]
   (update-in db [:ai-chat :streaming-text] str (or text ""))))

(rf/reg-event-fx
 ::llm-generation-done
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ {:keys [text aborted?]}]]
   (let [full-text (or (when-not (str/blank? text) text)
                       (get-in db [:ai-chat :streaming-text] ""))
         facts (pull-ai-facts ds-db)
         cv-cfg (pull-active-cv-config ds-db (get-in db [:solver :active-cv-id]))
         tool-calls (ai/parse-tool-calls full-text)
         exec-res (when (seq tool-calls)
                    (ai/execute-tool-calls {:facts facts :cv-config cv-cfg} tool-calls))
         tx (when exec-res (normalize-ds-tx (:tx exec-res)))
         new-cv-id (get-in exec-res [:cv-config :cv/id])
         db1 (-> db
                 (assoc-in [:ai-chat :generating?] false)
                 (assoc-in [:ai-chat :active-req-id] nil)
                 (assoc-in [:ai-chat :streaming-text] "")
                 (cond-> new-cv-id (assoc-in [:solver :active-cv-id] new-cv-id))
                 (append-msg {:role :assistant
                              :text (if aborted?
                                      (str full-text "\n\n[Generation stopped]")
                                      full-text)
                              :tool-results (:results exec-res)}))]
     (cond-> {:db db1}
       (seq tx) (assoc :ds/transact tx)))))

(rf/reg-event-db
 ::llm-generation-error
 (fn [db [_ {:keys [error]}]]
   (-> db
       (assoc-in [:ai-chat :generating?] false)
       (assoc-in [:ai-chat :active-req-id] nil)
       (assoc-in [:ai-chat :streaming-text] "")
       (append-msg {:role :system
                    :text (str "Generation error: " (or error "Unknown error"))}))))

(rf/reg-event-fx
 ::abort-generation
 (fn [{:keys [db]} _]
   (let [req-id (get-in db [:ai-chat :active-req-id])]
     {:db (assoc-in db [:ai-chat :generating?] false)
      :ai/abort {:req-id req-id}})))

(rf/reg-event-db
 ::llm-aborted
 (fn [db _]
   (-> db
       (assoc-in [:ai-chat :generating?] false)
       (assoc-in [:ai-chat :active-req-id] nil))))

;; ---------------------------------------------------------------------------
;; Subscriptions
;; ---------------------------------------------------------------------------

(rf/reg-sub ::slice (fn [db _] (merge default-slice (:ai-chat db))))
(rf/reg-sub ::active-cv-id (fn [db _] (get-in db [:solver :active-cv-id])))
(rf/reg-sub ::render-style (fn [db _] (get-in db [:render :style])))

(rf/reg-sub
 ::solved-cv
 :<- [::fx-ds/db]
 :<- [::active-cv-id]
 :<- [::render-style]
 (fn [[dval active-cv-id style-cfg] _]
   (when dval
     (let [cv-id (or active-cv-id (:cv/id (first (db/list-cv-configs dval))))]
       (when cv-id
         (try
           (-> (solver/solve-cv dval cv-id)
               (preview/apply-style-to-canonical style-cfg))
           (catch :default _ nil)))))))

(rf/reg-sub
 ::fact-count
 :<- [::fx-ds/db]
 (fn [dval _]
   (count (remove ai/cv-config-fact? (db/all-facts dval)))))
