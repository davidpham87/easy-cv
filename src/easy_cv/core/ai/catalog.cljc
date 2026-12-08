(ns easy-cv.core.ai.catalog
  "Plain-data model catalog and fact classification/labeling helpers
   shared across AI tool execution, scoring, prompts, and heuristics."
  (:require [clojure.string :as str]))

;; ---------------------------------------------------------------------------
;; Model Catalog
;; ---------------------------------------------------------------------------

(def model-catalog
  "Plain-data catalog of supported local Gemma 4 LLMs and Decision Models."
  {:gemma-4-e2b
   {:model/id :gemma-4-e2b
    :model/role :llm
    :model/name "Gemma 4 E2B IT"
    :model/repo "onnx-community/gemma-4-E2B-it-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4f16"
    :model/fallback-dtype "q4"
    :model/default? true
    :model/description "Compact Gemma 4 2B instruction-tuned model for in-browser tool calling and resume extraction."}

   :gemma-4-e4b
   {:model/id :gemma-4-e4b
    :model/role :llm
    :model/name "Gemma 4 E4B IT"
    :model/repo "onnx-community/gemma-4-E4B-it-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4f16"
    :model/fallback-dtype "q4"
    :model/default? false
    :model/description "Larger Gemma 4 4B instruction-tuned model for higher-accuracy resume parsing and tailoring."}

   :mediapipe-embeddinggemma-2
   {:model/id :mediapipe-embeddinggemma-2
    :model/role :decision
    :model/name "MediaPipe EmbeddingGemma 2 (DecisionMaker)"
    :model/url "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm"
    :model/backend :mediapipe-decision-maker
    :model/delegate :gpu
    :model/default? true
    :model/description "MediaPipe DecisionMaker WebGPU model for calibrated boolean relevance scoring."}

   :onnx-embeddinggemma-2
   {:model/id :onnx-embeddinggemma-2
    :model/role :decision
    :model/name "EmbeddingGemma 2 ONNX (q4 fallback)"
    :model/repo "onnx-community/embeddinggemma-2-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4"
    :model/default? false
    :model/description "Transformers.js q4 EmbeddingGemma 2 fallback for cosine-similarity fact ranking."}})

(def default-llm-id :gemma-4-e2b)
(def default-decision-model-id :mediapipe-embeddinggemma-2)

(defn get-model
  "Return model catalog entry by keyword id, or nil."
  [model-id]
  (get model-catalog model-id))

(defn- models-by-role
  [role]
  (->> (vals model-catalog)
       (filter #(= role (:model/role %)))
       (sort-by (fn [m] [(if (:model/default? m) 0 1) (name (:model/id m))]))
       vec))

(defn llm-models
  "Return vector of LLM catalog entries, default first."
  []
  (models-by-role :llm))

(defn decision-models
  "Return vector of Decision Model catalog entries, default first."
  []
  (models-by-role :decision))

;; ---------------------------------------------------------------------------
;; Fact Classification, Labeling & UUID Helpers
;; ---------------------------------------------------------------------------

(defn coerce-uuid
  "Coerce UUID or canonical UUID string into a UUID, returning nil otherwise."
  [v]
  (cond
    (uuid? v) v
    (string? v) (parse-uuid (str/trim v))
    :else nil))

(defn person-fact?
  "Return true when fact represents a :person contact information entity."
  [fact]
  (and (map? fact)
       (or (= :person (:item/type fact))
           (contains? fact :person/email)
           (contains? fact :person/name))))

(defn cv-config-fact?
  "Return true when entity is a CVConfig rather than a candidate fact."
  [entity]
  (and (map? entity) (contains? entity :cv/id)))

(defn fact-kind
  "Infer canonical fact kind keyword from a fact map."
  [fact]
  (when (map? fact)
    (cond
      (cv-config-fact? fact) :cv/config
      (person-fact? fact) :person
      (or (#{:org :organization} (:item/type fact))
          (contains? fact :org/name)) :organization
      (or (#{:history :work :education :volunteer} (:item/type fact))
          (contains? fact :history/title)
          (contains? fact :history/type)) :history
      (or (= :skill (:item/type fact))
          (contains? fact :skill/name)) :skill
      (or (= :project (:item/type fact))
          (contains? fact :project/name)) :project
      (or (#{:document :publication :reference :diploma :talk} (:item/type fact))
          (contains? fact :document/name)
          (contains? fact :document/type)) :document
      (or (= :hobby (:item/type fact))
          (contains? fact :hobby/name)) :hobby
      :else (or (:item/type fact) :unknown))))

(defn fact-label
  "Return a concise human-readable label for any fact."
  [fact]
  (case (fact-kind fact)
    :person (or (:person/name fact) (:person/email fact) "Person")
    :organization (or (:org/name fact) "Organization")
    :history (let [title (:history/title fact)
                   org (:history/organization fact)
                   org-name (when (map? org) (:org/name org))]
               (cond
                 (and title org-name) (str title " @ " org-name)
                 title title
                 org-name org-name
                 :else "History item"))
    :skill (or (:skill/name fact) "Skill")
    :project (or (:project/name fact) "Project")
    :document (or (:document/name fact) "Document")
    :hobby (or (:hobby/name fact) "Hobby")
    :cv/config (or (:cv/title fact) (some-> (:cv/id fact) name) "CV Config")
    (str (or (:item/uuid fact) "Fact"))))

(defn person-uuids-in
  "Return set of all :item/uuid values belonging to :person facts."
  [facts]
  (->> facts
       (filter person-fact?)
       (keep (comp coerce-uuid :item/uuid))
       set))
