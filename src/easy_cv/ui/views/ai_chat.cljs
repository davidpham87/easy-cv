(ns easy-cv.ui.views.ai-chat
  "Gemini-inspired MD3 AI Studio chat, document extraction, and job-tailoring view."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [datascript.core :as d]
            [easy-cv.core.ai-assistant :as ai]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.ai-llm]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.doc-parser]
            [easy-cv.fx.router :as fx-router]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.preview :as preview]
            [re-frame.core :as rf]))

;; ---------------------------------------------------------------------------
;; Constants & Helpers
;; ---------------------------------------------------------------------------

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(def ^:private llm-display-labels
  {:gemma-4-e2b "Gemma 4 E2B (WebGPU)"
   :gemma-4-e4b "Gemma 4 E4B (WebGPU)"})

(def ^:private starter-prompts
  ["Extract facts from pasted text"
   "Tailor CV to job offer"
   "List & clean up my skills"])

(def ^:private default-slice
  {:selected-llm-id ai/default-llm-id
   :llm-status :idle
   :llm-device nil
   :llm-progress nil
   :llm-error nil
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

(defn- format-pct
  [x]
  (if (number? x)
    (str (js/Math.round (* 100 (double x))) "%")
    "—"))

(defn- format-progress-pct
  [p]
  (when (number? p)
    (let [n (if (<= p 1.0) (* 100.0 p) (double p))]
      (js/Math.max 0 (js/Math.min 100 (js/Math.round n))))))

;; ---------------------------------------------------------------------------
;; Re-frame Coeffects, Events & Subscriptions
;; ---------------------------------------------------------------------------

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(rf/reg-event-db
 ::init
 (fn [db _]
   (update db :ai-chat #(merge default-slice %))))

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

;; --- Model Loading ---

(rf/reg-event-fx
 ::load-llm
 (fn [{:keys [db]} _]
   (let [model-id (get-in db [:ai-chat :selected-llm-id] ai/default-llm-id)
         model-entry (ai/get-model model-id)
         repo (or (:model/repo model-entry) "onnx-community/gemma-4-E2B-it-ONNX")]
     {:db (-> db
              (assoc-in [:ai-chat :llm-status] :loading)
              (assoc-in [:ai-chat :llm-error] nil)
              (assoc-in [:ai-chat :llm-progress] {:status "initiate" :file repo :progress 0}))
      :ai/load-llm {:model-id repo
                    :on-progress [::llm-progress]
                    :on-ready [::llm-ready]
                    :on-error [::llm-error]}})))

(rf/reg-event-db
 ::llm-progress
 (fn [db [_ payload]]
   (assoc-in db [:ai-chat :llm-progress] payload)))

(rf/reg-event-db
 ::llm-ready
 (fn [db [_ {:keys [device model-id]}]]
   (-> db
       (assoc-in [:ai-chat :llm-status] :ready)
       (assoc-in [:ai-chat :llm-device] (or device "webgpu"))
       (assoc-in [:ai-chat :llm-progress] {:status "ready" :file model-id :progress 100})
       (assoc-in [:ai-chat :llm-error] nil))))

(rf/reg-event-db
 ::llm-error
 (fn [db [_ {:keys [error]}]]
   (-> db
       (assoc-in [:ai-chat :llm-status] :error)
       (assoc-in [:ai-chat :llm-error] (or error "Failed to load Gemma 4 model.")))))

(rf/reg-event-fx
 ::load-decision-model
 (fn [{:keys [db]} _]
   {:db (-> db
            (assoc-in [:ai-chat :decision-status] :loading)
            (assoc-in [:ai-chat :decision-error] nil)
            (assoc-in [:ai-chat :decision-progress] {:status "initiate" :file "EmbeddingGemma 2" :progress 0}))
    :ai/load-decision-model {:backend "mediapipe"
                             :on-progress [::decision-progress]
                             :on-ready [::decision-ready]
                             :on-error [::decision-error]}}))

(rf/reg-event-db
 ::decision-progress
 (fn [db [_ payload]]
   (assoc-in db [:ai-chat :decision-progress] payload)))

(rf/reg-event-db
 ::decision-ready
 (fn [db [_ {:keys [engine model-id]}]]
   (-> db
       (assoc-in [:ai-chat :decision-status] :ready)
       (assoc-in [:ai-chat :decision-engine] (or engine "mediapipe"))
       (assoc-in [:ai-chat :decision-progress] {:status "ready" :file model-id :progress 100})
       (assoc-in [:ai-chat :decision-error] nil))))

(rf/reg-event-db
 ::decision-error
 (fn [db [_ {:keys [error]}]]
   (-> db
       (assoc-in [:ai-chat :decision-status] :error)
       (assoc-in [:ai-chat :decision-error] (or error "Failed to load Decision Model."))
       (assoc-in [:ai-chat :job-scoring?] false))))

;; --- Document Upload & Extraction ---

(rf/reg-event-fx
 ::upload-resume-doc
 (fn [{:keys [db]} [_ file]]
   (if file
     {:db (assoc-in db [:ai-chat :doc-error] nil)
      :ai/parse-document {:file file
                          :on-success [::resume-doc-parsed]
                          :on-error [::doc-parse-error]}}
     {})))

(rf/reg-event-fx
 ::resume-doc-parsed
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ {:keys [filename text] :as doc}]]
   (let [llm-ready? (= :ready (get-in db [:ai-chat :llm-status]))
         facts (pull-ai-facts ds-db)
         active-cv-id (get-in db [:solver :active-cv-id])
         cv-cfg (pull-active-cv-config ds-db active-cv-id)
         db1 (-> db
                 (assoc-in [:ai-chat :uploaded-doc] doc)
                 (assoc-in [:ai-chat :doc-error] nil))]
     (if llm-ready?
       (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
             user-prompt (ai/build-document-parse-prompt filename text)
             req-id (str "doc-" (.now js/Date))
             db2 (-> db1
                     (append-msg {:role :user
                                  :text (str "Uploaded resume document: " filename
                                             " (" (count (or text "")) " chars). Extract structured CV facts.")})
                     (assoc-in [:ai-chat :generating?] true)
                     (assoc-in [:ai-chat :active-req-id] req-id)
                     (assoc-in [:ai-chat :streaming-text] ""))]
         {:db db2
          :ai/generate {:req-id req-id
                        :messages [{:role "system" :content sys-prompt}
                                   {:role "user" :content user-prompt}]
                        :max-new-tokens 1536
                        :on-token [::llm-token]
                        :on-done [::llm-generation-done]
                        :on-error [::llm-generation-error]
                        :on-abort [::llm-aborted]}})
       ;; Instant offline heuristic extraction when Gemma 4 is not yet loaded
       (let [extracted (ai/heuristic-extract-facts text)
             exec-res (ai/execute-tool-calls {:facts facts :cv-config cv-cfg}
                                             (:tool-calls extracted))
             tx (normalize-ds-tx (:tx exec-res))
             db2 (-> db1
                     (append-msg {:role :user
                                  :text (str "Uploaded resume document: " filename
                                             " (" (count (or text "")) " chars).")})
                     (append-msg {:role :assistant
                                  :text (str (:summary extracted)
                                             " (Instant offline parser — load Gemma 4 above for deep semantic extraction.)")
                                  :tool-results (:results exec-res)}))]
         (cond-> {:db db2}
           (seq tx) (assoc :ds/transact tx)))))))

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

;; --- Job Offer Tailoring ---

(defn- apply-tailor-selection
  "Shared pure helper: merge decision scores, lock :person, build tx + assistant msg."
  [db ds-db job-offer model-scores engine-kw]
  (let [facts (pull-ai-facts ds-db)
        active-cv-id (get-in db [:solver :active-cv-id])
        cv-cfg (pull-active-cv-config ds-db active-cv-id)
        opts (if (seq model-scores)
               {:threshold 0.45}
               {:threshold 0.15 :model-weight 0.0})
        res (ai/apply-job-selection {:facts facts :cv-config cv-cfg}
                                    job-offer
                                    model-scores
                                    opts)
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
    {:db db1
     :tx tx
     :ranked (:ranked res)
     :facts facts
     :cv-cfg (or (:cv-config res) cv-cfg)}))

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
             llm-ready? (= :ready (get-in db [:ai-chat :llm-status]))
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
           (let [{:keys [db tx ranked cv-cfg]}
                 (apply-tailor-selection db1 ds-db job-offer nil :bm25-tfidf)]
             (if llm-ready?
               (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
                     user-prompt (ai/build-job-offer-prompt
                                  job-offer
                                  {:ranked-facts ranked
                                   :cv-title (:cv/title cv-cfg)})
                     req-id (str "tailor-" (.now js/Date))]
                 (cond-> {:db (-> db
                                  (assoc-in [:ai-chat :generating?] true)
                                  (assoc-in [:ai-chat :active-req-id] req-id)
                                  (assoc-in [:ai-chat :streaming-text] ""))
                          :ai/generate {:req-id req-id
                                        :messages [{:role "system" :content sys-prompt}
                                                   {:role "user" :content user-prompt}]
                                        :max-new-tokens 1024
                                        :on-token [::llm-token]
                                        :on-done [::llm-generation-done]
                                        :on-error [::llm-generation-error]
                                        :on-abort [::llm-aborted]}}
                   (seq tx) (assoc :ds/transact tx)))
               (cond-> {:db db}
                 (seq tx) (assoc :ds/transact tx))))))))))

(rf/reg-event-fx
 ::job-decision-results
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ {:keys [engine scores]}]]
   (let [job-offer (get-in db [:ai-chat :job-offer-text] "")
         engine-kw (keyword (or engine "mediapipe"))
         {:keys [db tx ranked facts cv-cfg]}
         (apply-tailor-selection db ds-db job-offer scores engine-kw)
         llm-ready? (= :ready (get-in db [:ai-chat :llm-status]))]
     (if llm-ready?
       (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
             user-prompt (ai/build-job-offer-prompt
                          job-offer
                          {:ranked-facts ranked
                           :cv-title (:cv/title cv-cfg)})
             req-id (str "tailor-llm-" (.now js/Date))]
         (cond-> {:db (-> db
                          (assoc-in [:ai-chat :generating?] true)
                          (assoc-in [:ai-chat :active-req-id] req-id)
                          (assoc-in [:ai-chat :streaming-text] ""))
                  :ai/generate {:req-id req-id
                                :messages [{:role "system" :content sys-prompt}
                                           {:role "user" :content user-prompt}]
                                :max-new-tokens 1024
                                :on-token [::llm-token]
                                :on-done [::llm-generation-done]
                                :on-error [::llm-generation-error]
                                :on-abort [::llm-aborted]}}
           (seq tx) (assoc :ds/transact tx)))
       (cond-> {:db db}
         (seq tx) (assoc :ds/transact tx))))))

;; --- Conversational Chat & Tool-Call Execution ---

(rf/reg-event-fx
 ::send-chat
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ override-text]]
   (let [text (str/trim (or override-text (get-in db [:ai-chat :chat-input] "")))]
     (if (str/blank? text)
       {}
       (let [facts (pull-ai-facts ds-db)
             active-cv-id (get-in db [:solver :active-cv-id])
             cv-cfg (pull-active-cv-config ds-db active-cv-id)
             llm-ready? (= :ready (get-in db [:ai-chat :llm-status]))
             prev-msgs (get-in db [:ai-chat :messages] [])
             db1 (-> db
                     (assoc-in [:ai-chat :chat-input] "")
                     (append-msg {:role :user :text text}))]
         (if llm-ready?
           (let [sys-prompt (ai/build-system-prompt facts {:cv-config cv-cfg})
                 llm-msgs (chat-history->llm-messages sys-prompt prev-msgs text)
                 req-id (str "chat-" (.now js/Date))]
             {:db (-> db1
                      (assoc-in [:ai-chat :generating?] true)
                      (assoc-in [:ai-chat :active-req-id] req-id)
                      (assoc-in [:ai-chat :streaming-text] ""))
              :ai/generate {:req-id req-id
                            :messages llm-msgs
                            :max-new-tokens 1024
                            :on-token [::llm-token]
                            :on-done [::llm-generation-done]
                            :on-error [::llm-generation-error]
                            :on-abort [::llm-aborted]}})
           ;; Offline fallback: support direct JSON tool calls or heuristic extraction
           (let [parsed-calls (ai/parse-tool-calls text)]
             (if (seq parsed-calls)
               (let [exec-res (ai/execute-tool-calls {:facts facts :cv-config cv-cfg} parsed-calls)
                     tx (normalize-ds-tx (:tx exec-res))
                     db2 (append-msg db1 {:role :assistant
                                          :text (str "Executed " (count (:results exec-res))
                                                     " structured tool call(s).")
                                          :tool-results (:results exec-res)})]
                 (cond-> {:db db2}
                   (seq tx) (assoc :ds/transact tx)))
               (let [extracted (ai/heuristic-extract-facts text)]
                 (if (seq (:tool-calls extracted))
                   (let [exec-res (ai/execute-tool-calls {:facts facts :cv-config cv-cfg}
                                                         (:tool-calls extracted))
                         tx (normalize-ds-tx (:tx exec-res))
                         db2 (append-msg db1 {:role :assistant
                                              :text (str (:summary extracted)
                                                         " (Load Gemma 4 above for full conversational reasoning.)")
                                              :tool-results (:results exec-res)})]
                     (cond-> {:db db2}
                       (seq tx) (assoc :ds/transact tx)))
                   {:db (append-msg db1 {:role :assistant
                                         :text (str "Gemma 4 is not loaded yet. Click \"Download / Load Gemma 4\" above for conversational AI, "
                                                    "or paste resume text / a job offer / JSON tool calls to run instantly offline.")})}))))))))))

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
         active-cv-id (get-in db [:solver :active-cv-id])
         cv-cfg (pull-active-cv-config ds-db active-cv-id)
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

;; --- Subscriptions ---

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

;; ---------------------------------------------------------------------------
;; UI Subcomponents
;; ---------------------------------------------------------------------------

(defn- status-badge-cls
  [status]
  (case status
    :ready "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"
    :loading "!border-blue-500/40 !text-blue-600 dark:!text-blue-400"
    :error "!border-red-500/40 !text-red-600 dark:!text-red-400"
    ""))

(defn- llm-status-label
  [status device]
  (case status
    :loading "Downloading"
    :ready (str "Ready (" (str/upper-case (or device "WebGPU")) ")")
    :error "Error"
    "Idle"))

(defn- decision-status-label
  [status engine]
  (case status
    :loading "Downloading"
    :ready (if (= engine "onnx")
             "Ready (ONNX Fallback)"
             "Ready (MediaPipe GPU)")
    :error "Error"
    "Local BM25 Ready"))

(defn- progress-bar
  [{:keys [progress file status]}]
  (let [pct (or (format-progress-pct progress) 0)]
    [:div {:class "mt-2 space-y-1"}
     [:div {:class (cls "flex items-center justify-between text-[11px]" t/text-muted)}
      [:span {:class "truncate max-w-[75%]"} (or file status "Downloading model...")]
      [:span {:class "font-mono font-semibold"} (str pct "%")]]
     [:div {:class (cls "w-full h-1.5 rounded-full overflow-hidden" t/md-surface-container-high)}
      [:div {:class (cls "h-full transition-all duration-200 rounded-full" t/bg-button-primary)
             :style {:width (str pct "%")}}]]]))

(defn- model-decision-bar
  [{:keys [selected-llm-id llm-status llm-device llm-progress llm-error
           decision-status decision-engine decision-progress decision-error]}]
  [:div {:class (cls "p-3 border-b space-y-2.5 shrink-0"
                     t/md-surface-container t/md-outline-variant)}
   ;; Row 1: Gemma 4 LLM controls
   [:div {:class "flex flex-wrap items-center gap-2"}
    [common/select
     {:data-testid "ai-llm-select"
      :aria-label "Select Gemma 4 Model"
      :class "text-xs !py-1.5 !px-2.5 font-medium"
      :value (name (or selected-llm-id ai/default-llm-id))
      :on-change-event [::set-selected-llm]}
     (for [{:model/keys [id name]} (ai/llm-models)]
       ^{:key (clojure.core/name id)}
       [:option {:value (clojure.core/name id)}
        (get llm-display-labels id name)])]
    [common/button
     {:data-testid "ai-load-llm-btn"
      :size :xs
      :variant (if (= llm-status :ready) :tonal :primary)
      :disabled (= llm-status :loading)
      :on-click #(rf/dispatch [::load-llm])}
     (case llm-status
       :loading "Loading Gemma 4..."
       :ready "Reload Gemma 4"
       "Download / Load Gemma 4")]
    [common/badge {:data-testid "ai-llm-status"
                   :class (status-badge-cls llm-status)}
     (llm-status-label llm-status llm-device)]]

   (when (= llm-status :loading)
     [progress-bar llm-progress])
   (when (and (= llm-status :error) llm-error)
     [:div {:class (cls "text-xs" t/text-danger)} llm-error])

   ;; Row 2: MediaPipe DecisionMaker / EmbeddingGemma 2 controls
   [:div {:class "flex flex-wrap items-center gap-2 pt-1 border-t border-dashed border-[var(--md-outline-variant)]"}
    [common/button
     {:data-testid "ai-load-decision-btn"
      :size :xs
      :variant (if (= decision-status :ready) :tonal :default)
      :disabled (= decision-status :loading)
      :on-click #(rf/dispatch [::load-decision-model])}
     (case decision-status
       :loading "Loading Decision Model..."
       :ready "Reload Decision Model"
       "Load Decision Model (EmbeddingGemma 2)")]
    [common/badge {:data-testid "ai-decision-status"
                   :class (status-badge-cls decision-status)}
     (decision-status-label decision-status decision-engine)]
    [:span {:class (cls "text-[11px]" t/text-muted)}
     "Instant local BM25 scoring works immediately before download."]]

   (when (= decision-status :loading)
     [progress-bar decision-progress])
   (when (and (= decision-status :error) decision-error)
     [:div {:class (cls "text-xs" t/text-danger)} decision-error])])

(defn- upload-and-job-strip
  [{:keys [uploaded-doc doc-error job-offer-text job-offer-filename job-scoring?]}]
  [:div {:class (cls "p-3 border-b space-y-2.5 shrink-0"
                     t/bg-page t/md-outline-variant)}
   ;; Resume / Document upload row
   [:div {:class "flex flex-wrap items-center gap-2"}
    [:label {:class (cls "inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full"
                         "text-xs font-medium border cursor-pointer m3-interactive"
                         t/md-secondary-container t/md-on-secondary-container
                         t/md-outline-variant)}
     [:span "Upload Resume / Doc (PDF, DOCX, TXT, MD)"]
     [:input {:type "file"
              :data-testid "ai-doc-upload"
              :accept ".pdf,.docx,.txt,.md,.json,.edn"
              :class "hidden"
              :on-change (fn [^js e]
                           (when-let [f (aget (.. e -target -files) 0)]
                             (rf/dispatch [::upload-resume-doc f])
                             (set! (.. e -target -value) "")))}]]
    [:label {:class (cls "inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full"
                         "text-xs font-medium border cursor-pointer m3-interactive"
                         t/bg-button t/text-button t/md-outline-variant)}
     [:span "Upload Job Offer"]
     [:input {:type "file"
              :data-testid "ai-job-upload"
              :accept ".pdf,.docx,.txt,.md,.json,.edn"
              :class "hidden"
              :on-change (fn [^js e]
                           (when-let [f (aget (.. e -target -files) 0)]
                             (rf/dispatch [::upload-job-doc f])
                             (set! (.. e -target -value) "")))}]]
    (when job-offer-filename
      [common/badge {} (str "Job: " job-offer-filename)])]

   ;; Extracted document preview
   (when uploaded-doc
     [:div {:class (cls "rounded-xl border p-2.5 text-xs space-y-1"
                        t/md-surface-container t/md-outline-variant)}
      [:div {:class "flex items-center justify-between gap-2"}
       [:span {:class (cls "font-semibold truncate" t/text-accent)}
        (str "Parsed: " (:filename uploaded-doc) " (" (:char-count uploaded-doc) " chars)")]
       [common/button {:size :xs
                       :on-click #(rf/dispatch [::clear-uploaded-doc])}
        "Dismiss"]]
      [:pre {:class (cls "max-h-20 overflow-y-auto whitespace-pre-wrap font-mono text-[11px]"
                         t/text-secondary)}
       (let [txt (or (:text uploaded-doc) "")]
         (if (> (count txt) 400)
           (str (subs txt 0 400) "...")
           txt))]])

   (when doc-error
     [:div {:class (cls "text-xs" t/text-danger)} doc-error])

   ;; Job Offer textarea + Tailor button
   [:div {:class "flex flex-col sm:flex-row gap-2 items-stretch sm:items-end"}
    [:div {:class "flex-1"}
     [common/textarea
      {:data-testid "ai-job-offer-input"
       :rows 2
       :class "!p-2.5 !text-xs !font-sans !rounded-xl resize-y"
       :placeholder "Paste a job description here (or upload above) to rank facts & tailor your CV..."
       :value job-offer-text
       :on-change-event [::set-job-offer-text]}]]
    [common/button
     {:data-testid "ai-tailor-job-btn"
      :size :sm
      :variant :primary
      :disabled (or job-scoring? (str/blank? job-offer-text))
      :class "shrink-0 whitespace-nowrap"
      :on-click #(rf/dispatch [::tailor-to-job])}
     (if job-scoring? "Scoring..." "Tailor CV to Job")]]])

(defn- tool-result-badge
  [{:keys [tool ok?]}]
  (let [[icon label color-cls]
        (if-not ok?
          ["!" "Error" "!text-red-600 !border-red-500/40"]
          (case tool
            :create-fact ["+" "Created" "!text-emerald-600 !border-emerald-500/40"]
            :edit-fact ["✎" "Edited" "!text-blue-600 !border-blue-500/40"]
            :remove-fact ["×" "Removed" "!text-amber-600 !border-amber-500/40"]
            :select-cv-facts ["✓" "Updated CV" "!text-indigo-600 !border-indigo-500/40"]
            ["•" (name (or tool :tool)) ""]))]
    [common/badge {:class (cls "gap-1 shrink-0" color-cls)}
     [:span {:class "font-bold"} icon]
     [:span label]]))

(defn- tool-call-action-cards
  [results]
  (when (seq results)
    [:div {:class "mt-2 space-y-1.5"}
     (for [[idx res] (map-indexed vector results)]
       ^{:key idx}
       [:div {:data-testid "ai-tool-action-card"
              :class (cls "flex items-start gap-2 rounded-xl border px-2.5 py-1.5 text-xs"
                          t/md-surface-container t/md-outline-variant)}
        [tool-result-badge res]
        [:div {:class "min-w-0 flex-1"}
         [:div {:class (cls "font-medium" t/text-primary)} (:summary res)]
         (when (and (not (:ok? res)) (seq (:errors res)))
           [:div {:class (cls "text-[11px] mt-0.5" t/text-danger)}
            (pr-str (:errors res))])]])]))

(defn- chat-bubble
  [{:keys [role text tool-results]}]
  (let [user? (= role :user)
        sys? (= role :system)]
    [:div {:class (cls "flex" (if user? "justify-end" "justify-start"))}
     [:div {:class (cls "max-w-[90%] rounded-2xl px-3.5 py-2.5 text-sm border"
                        (cond
                          user? (cls t/md-secondary-container t/md-on-secondary-container
                                     "border-transparent rounded-br-sm")
                          sys? (cls t/md-surface-container t/text-muted t/md-outline-variant
                                    "text-xs")
                          :else (cls t/bg-card t/text-primary t/md-outline-variant
                                     "rounded-bl-sm")))}
      [:div {:class "whitespace-pre-wrap break-words leading-relaxed"} text]
      [tool-call-action-cards tool-results]]]))

(defn- chat-thread
  [{:keys [messages generating? streaming-text]}]
  [:div {:data-testid "ai-chat-messages"
         :class "flex-1 min-h-0 overflow-y-auto p-3.5 space-y-3"}
   (if (and (empty? messages) (not generating?))
     [:div {:class (cls "rounded-2xl border p-5 text-center space-y-2 my-4"
                        t/md-surface-container t/md-outline-variant)}
      [:div {:class (cls "text-base font-semibold" t/text-accent)}
       "Easy CV Local AI Studio"]
      [:p {:class (cls "text-xs max-w-md mx-auto leading-relaxed" t/text-secondary)}
       "Chat with local Gemma 4 (WebGPU/WASM), upload a PDF/DOCX resume to extract facts, "
       "or paste a job offer to rank and tailor your CV using MediaPipe DecisionMaker / EmbeddingGemma 2. "
       "All contact info (:person) is deterministically locked, and every change persists directly to your archive."]]
     (for [m messages]
       ^{:key (:id m)}
       [chat-bubble m]))
   (when generating?
     [:div {:class "flex justify-start"}
      [:div {:class (cls "max-w-[90%] rounded-2xl rounded-bl-sm px-3.5 py-2.5 text-sm border"
                         t/bg-card t/text-primary t/md-outline-variant)}
       [:div {:class "flex items-center gap-2 text-xs font-medium mb-1 text-[var(--text-accent)]"}
        [:span {:class "inline-block w-2 h-2 rounded-full bg-current animate-pulse"}]
        "Gemma 4 is generating..."]
       [:div {:class "whitespace-pre-wrap break-words leading-relaxed"}
        (if (str/blank? streaming-text) "..." streaming-text)]]])])

(defn- chat-composer
  [{:keys [chat-input generating?]}]
  [:div {:class (cls "p-3 border-t space-y-2 shrink-0"
                     t/md-surface-container t/md-outline-variant)}
   ;; Starter prompt chips
   [:div {:class "flex flex-wrap gap-1.5"}
    (for [chip starter-prompts]
      ^{:key chip}
      [:button {:type "button"
                :class (cls "px-2.5 py-1 rounded-full text-[11px] font-medium border m3-interactive"
                            t/bg-card t/text-secondary t/md-outline-variant
                            "hover:border-[var(--border-focus)]")
                :on-click #(rf/dispatch [::set-chat-input chip])}
       chip])]
   ;; Composer input + Send / Stop
   [:div {:class "flex gap-2 items-end"}
    [:div {:class "flex-1"}
     [common/textarea
      {:data-testid "ai-chat-input"
       :rows 2
       :class "!p-2.5 !text-sm !font-sans !rounded-2xl resize-none"
       :placeholder "Ask Gemma 4 to create, edit, remove facts, or paste resume content..."
       :value chat-input
       :on-change-event [::set-chat-input]
       :on-key-down (fn [^js e]
                      (when (and (= "Enter" (.-key e))
                                 (or (.-metaKey e) (.-ctrlKey e)))
                        (.preventDefault e)
                        (when-not generating?
                          (rf/dispatch [::send-chat]))))}]]
    (if generating?
      [common/button
       {:data-testid "ai-chat-stop-btn"
        :size :sm
        :variant :danger
        :on-click #(rf/dispatch [::abort-generation])}
       "Stop"]
      [common/button
       {:data-testid "ai-chat-send-btn"
        :size :sm
        :variant :primary
        :disabled (str/blank? chat-input)
        :on-click #(rf/dispatch [::send-chat])}
       "Send"])]])

(defn- left-chat-pane
  [slice]
  [:div {:class "flex flex-col h-full min-h-0 overflow-hidden"}
   [model-decision-bar slice]
   [upload-and-job-strip slice]
   [chat-thread slice]
   [chat-composer slice]])

(defn- job-match-table
  [ranked-facts ranking-engine]
  [:div {:class "p-4 space-y-3"}
   [:div {:class "flex flex-wrap items-center justify-between gap-2"}
    [:div
     [:h3 {:class (cls "text-sm font-semibold" t/text-accent)}
      "Job Match Decision Breakdown"]
     [:p {:class (cls "text-xs" t/text-muted)}
      (str "Engine: " (case ranking-engine
                        :mediapipe "MediaPipe DecisionMaker (EmbeddingGemma 2)"
                        :onnx "EmbeddingGemma 2 ONNX"
                        :bm25-tfidf "Instant Local BM25 / TF-IDF"
                        "Not run yet"))]]
    [common/badge {} (str (count (filter :selected? ranked-facts))
                          " / " (count ranked-facts) " selected")]]
   (if (empty? ranked-facts)
     [:div {:class (cls "rounded-2xl border p-6 text-center text-xs"
                        t/md-surface-container t/text-muted t/md-outline-variant)}
      "Paste or upload a job offer and click \"Tailor CV to Job\" to inspect relevance scores, confidence, and matched terms."]
     [common/table-container {}
      [common/table {}
       [common/thead {}
        [common/tr {}
         [common/th {} "Fact"]
         [common/th {} "Type"]
         [common/th {} "Score"]
         [common/th {} "Confidence"]
         [common/th {} "Status"]
         [common/th {} "Matched Terms"]]]
       [common/tbody {}
        (for [item ranked-facts]
          ^{:key (str (:item/uuid item))}
          [common/tr {}
           [common/td {:class "!whitespace-normal max-w-[220px] font-medium"}
            (:fact/label item)]
           [common/td {}
            [common/badge {} (name (or (:fact/kind item) :fact))]]
           [common/td {:class "font-mono text-xs"}
            (format-pct (:score item))]
           [common/td {:class "font-mono text-xs"}
            (if (number? (:confidence item))
              (format-pct (:confidence item))
              "—")]
           [common/td {}
            (cond
              (:mandatory? item)
              [common/badge {:class "!border-indigo-500/40 !text-indigo-600 dark:!text-indigo-400"}
               "Mandatory Contact"]
              (:selected? item)
              [common/badge {:class "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"}
               "Included"]
              :else
              [common/badge {} "Excluded"])]
           [common/td {:class "!whitespace-normal text-xs max-w-[180px]"}
            (if (seq (:matched-terms item))
              (str/join ", " (take 6 (:matched-terms item)))
              "—")]])]]])])

(defn- right-cv-pane
  [{:keys [right-tab ranked-facts ranking-engine]} solved-cv fact-count]
  [:div {:class "flex flex-col h-full min-h-0 overflow-hidden"}
   ;; Right pane toolbar
   [:div {:class (cls "flex flex-wrap items-center justify-between gap-2 px-4 py-2.5"
                      "border-b shrink-0" t/md-surface-container t/md-outline-variant)}
    [:div {:class "flex items-center gap-2 min-w-0"}
     [:span {:class (cls "text-sm font-semibold truncate" t/text-accent)}
      (or (:cv/title solved-cv) "Live Adapted CV")]
     [common/badge {} (str fact-count " facts")]]
    [:div {:class "flex items-center gap-1.5"}
     [common/button
      {:size :xs
       :variant (if (= right-tab :cv) :tonal :default)
       :on-click #(rf/dispatch [::set-right-tab :cv])}
      "Live CV"]
     [common/button
      {:size :xs
       :variant (if (= right-tab :ranking) :tonal :default)
       :on-click #(rf/dispatch [::set-right-tab :ranking])}
      (str "Job Match" (when (seq ranked-facts) (str " (" (count ranked-facts) ")")))]
     [:a {:href "#/preview"
          :class (cls "text-xs px-3 py-1 rounded-full font-medium m3-interactive"
                      t/bg-button-primary t/bg-button-primary-hover t/text-button-primary)
          :on-click #(rf/dispatch [::fx-router/navigate :preview])}
      "Preview & Export"]]]
   ;; Right pane body
   [:div {:class "flex-1 min-h-0 overflow-y-auto"}
    (if (= right-tab :ranking)
      [job-match-table ranked-facts ranking-engine]
      [:div {:class "p-4 space-y-2"}
       [:div {:class (cls "text-[11px] flex items-center justify-between px-1" t/text-muted)}
        [:span "Rendered deterministically by Easy CV's Clojure solver from structured tool-call facts."]
        (when (seq ranked-facts)
          [:button {:type "button"
                    :class (cls "underline font-medium" t/text-accent)
                    :on-click #(rf/dispatch [::set-right-tab :ranking])}
           "View Job Match breakdown"])]
       [:div {:data-testid "ai-live-cv-preview"
              :class "rounded-2xl overflow-hidden"}
        [cv-blocks/cv-preview solved-cv]]])]])

;; ---------------------------------------------------------------------------
;; Root View Component
;; ---------------------------------------------------------------------------

(defn- ai-chat-panel
  []
  (let [slice @(rf/subscribe [::slice])
        solved-cv @(rf/subscribe [::solved-cv])
        fact-count @(rf/subscribe [::fact-count])]
    [layout/split-view
     {:ratio :1-1
      :left-label "AI Chat & Documents"
      :right-label "Live Adapted CV"
      :default-mobile-tab :left}
     [left-chat-pane slice]
     [right-cv-pane slice solved-cv fact-count]]))

(def view
  "AI Assistant Studio split-view panel."
  (layout/create-panel
   {:display-name "AiChatView"
    :init-event [::init]
    :render-fn ai-chat-panel}))
