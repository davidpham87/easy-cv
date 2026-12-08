(ns easy-cv.core.ai-assistant
  "Pure .cljc AI Assistant data catalog, structured tool-call engine,
   decision scorer (MediaPipe DecisionMaker / EmbeddingGemma 2 + TF-IDF),
   prompt builders, and heuristic fallback fact extractor."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [easy-cv.core.cv-targets :as cv-targets]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as solver]
            #?(:clj [babashka.json :as json])))

;; ---------------------------------------------------------------------------
;; Portable Math & JSON Helpers
;; ---------------------------------------------------------------------------

(defn- math-log
  [x]
  #?(:clj (Math/log (double x))
     :cljs (js/Math.log x)))

(defn- math-sqrt
  [x]
  #?(:clj (Math/sqrt (double x))
     :cljs (js/Math.sqrt x)))

(defn- round4
  [x]
  (let [v (double (or x 0.0))]
    (/ #?(:clj (double (Math/round (* v 10000.0)))
          :cljs (js/Math.round (* v 10000.0)))
       10000.0)))

(defn- clamp01
  [x]
  (let [v (double (or x 0.0))]
    (cond
      (< v 0.0) 0.0
      (> v 1.0) 1.0
      :else v)))

(defn- try-parse-json
  "Parse JSON string into Clojure data (string keys), returning nil on failure."
  [s]
  (when (and (string? s) (not (str/blank? s)))
    (try
      #?(:clj (json/read-str s {:key-fn identity})
         :cljs (js->clj (js/JSON.parse s)))
      (catch #?(:clj Exception :cljs :default) _
        nil))))

(defn- coerce-uuid
  "Coerce UUID or canonical UUID string into a UUID, returning nil otherwise."
  [v]
  (cond
    (uuid? v) v
    (string? v) (parse-uuid (str/trim v))
    :else nil))

(defn- normalize-tool-kw
  "Normalize a tool name string or keyword to canonical kebab-case keyword."
  [t]
  (when (some? t)
    (let [s (-> (if (keyword? t) (name t) (str t))
                str/trim
                str/lower-case
                (str/replace #"_" "-"))]
      (case s
        "create-fact" :create-fact
        "edit-fact" :edit-fact
        "remove-fact" :remove-fact
        "select-cv-facts" :select-cv-facts
        (keyword s)))))

;; ---------------------------------------------------------------------------
;; 1. Model Catalog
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

(defn llm-models
  "Return vector of LLM catalog entries, default first."
  []
  (->> (vals model-catalog)
       (filter #(= :llm (:model/role %)))
       (sort-by (fn [m] [(if (:model/default? m) 0 1) (name (:model/id m))]))
       vec))

(defn decision-models
  "Return vector of Decision Model catalog entries, default first."
  []
  (->> (vals model-catalog)
       (filter #(= :decision (:model/role %)))
       (sort-by (fn [m] [(if (:model/default? m) 0 1) (name (:model/id m))]))
       vec))

;; ---------------------------------------------------------------------------
;; Fact Classification & Labeling Helpers
;; ---------------------------------------------------------------------------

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

(defn- person-uuids-in
  "Return set of all :item/uuid values belonging to :person facts."
  [facts]
  (->> facts
       (filter person-fact?)
       (keep (comp coerce-uuid :item/uuid))
       set))

;; ---------------------------------------------------------------------------
;; 2. Structured Tool-Call Protocol
;; ---------------------------------------------------------------------------

(def tool-specs
  "Declarative descriptions of the 4 structured tools Gemma 4 can invoke."
  [{:tool/name "create_fact"
    :tool/kw :create-fact
    :tool/description "Create a new validated CV archive fact (:person, :organization, :history, :skill, :project, :document, :hobby)."
    :tool/parameters
    {:kind "One of: person, organization, history, skill, project, document, hobby"
     :fact "Map of namespaced fact attributes matching easy-cv.core.schema (e.g. {\"skill/name\": \"Clojure\", \"item/tags\": [\"fp\"]})"}}

   {:tool/name "edit_fact"
    :tool/kw :edit-fact
    :tool/description "Update an existing archive fact identified by its :item/uuid."
    :tool/parameters
    {:uuid "UUID string of the existing fact to edit"
     :updates "Map of attributes to merge into the existing fact"}}

   {:tool/name "remove_fact"
    :tool/kw :remove-fact
    :tool/description "Remove an existing archive fact identified by its :item/uuid."
    :tool/parameters
    {:uuid "UUID string of the existing fact to remove"}}

   {:tool/name "select_cv_facts"
    :tool/kw :select-cv-facts
    :tool/description "Update or create a CVConfig selecting which facts to include/exclude. All :person contact facts are ALWAYS included and NEVER excluded."
    :tool/parameters
    {:include "Array of fact UUID strings to include in :cv/include"
     :exclude "Array of fact UUID strings to exclude in :cv/exclude"
     :title "Optional string title for :cv/title"
     :section_order "Optional array of section keywords (e.g. [\"work\", \"projects\", \"skills\", \"education\"])"}}])

(def tool-spec-by-kw
  "Lookup map of tool specs by canonical keyword."
  (into {} (map (juxt :tool/kw identity)) tool-specs))

(def ^:private kind->schema
  {:person schema/Person
   :organization schema/Organization
   :org schema/Organization
   :history schema/HistoryItem
   :work schema/HistoryItem
   :education schema/HistoryItem
   :volunteer schema/HistoryItem
   :skill schema/Skill
   :project schema/Project
   :document schema/Document
   :publication schema/Document
   :reference schema/Document
   :diploma schema/Document
   :talk schema/Document
   :hobby schema/Hobby})

(def ^:private kind->item-type
  {:person :person
   :organization :org
   :org :org
   :history :history
   :work :history
   :education :history
   :volunteer :history
   :skill :skill
   :project :project
   :document :document
   :publication :document
   :reference :document
   :diploma :document
   :talk :document
   :hobby :hobby})

(def ^:private short-key-aliases
  {:person {"name" :person/name "email" :person/email "phone" :person/phone
            "website" :person/website "summary" :person/summary
            "location" :person/location "links" :person/links}
   :organization {"name" :org/name "type" :org/type
                  "location" :org/location "url" :org/url}
   :history {"type" :history/type "title" :history/title "subtitle" :history/subtitle
             "organization" :history/organization "start-date" :history/start-date
             "start_date" :history/start-date "end-date" :history/end-date
             "end_date" :history/end-date "description" :history/description
             "highlights" :history/highlights "location" :history/location}
   :skill {"name" :skill/name "category" :skill/category
           "level" :skill/level "description" :skill/description}
   :project {"name" :project/name "description" :project/description
             "url" :project/url "start-date" :project/start-date
             "start_date" :project/start-date "end-date" :project/end-date
             "end_date" :project/end-date "skills" :project/skills}
   :document {"name" :document/name "url" :document/url "type" :document/type
              "date" :document/date "citekey" :document/citekey "doi" :document/doi
              "venue" :document/venue "authors" :document/authors
              "bibtex" :document/bibtex "csl-json" :document/csl-json
              "csl_json" :document/csl-json}
   :hobby {"name" :hobby/name "description" :hobby/description}})

(def ^:private common-key-aliases
  {"uuid" :item/uuid
   "tags" :item/tags
   "archived" :item/archived?
   "archived?" :item/archived?
   "display" :output/display?
   "display?" :output/display?})

(defn- normalize-kind
  [k]
  (when (some? k)
    (let [s (-> (if (keyword? k) (name k) (str k))
                str/trim
                str/lower-case)]
      (case s
        "org" :organization
        (keyword s)))))

(defn- normalize-attr-key
  [kind k]
  (cond
    (keyword? k)
    (if (namespace k)
      k
      (let [s (name k)]
        (or (get-in short-key-aliases [kind s])
            (get common-key-aliases s)
            k)))

    (string? k)
    (let [trimmed (str/trim k)
          cleaned (if (str/starts-with? trimmed ":") (subs trimmed 1) trimmed)]
      (if (str/includes? cleaned "/")
        (let [[ns-part name-part] (str/split cleaned #"/" 2)]
          (keyword ns-part (str/replace name-part "_" "-")))
        (or (get-in short-key-aliases [kind cleaned])
            (get common-key-aliases cleaned)
            (keyword (str/replace cleaned "_" "-")))))

    :else k))

(defn- coerce-tag-kw
  [t]
  (cond
    (keyword? t) t
    (string? t) (let [s (-> t str/trim str/lower-case
                            (str/replace #"^:" "")
                            (str/replace #"[^a-z0-9_-]+" "-")
                            (str/replace #"^-|-$" ""))]
                  (when-not (str/blank? s) (keyword s)))
    :else nil))

(defn- coerce-attr-value
  [k v]
  (cond
    (nil? v) nil

    (= :item/uuid k) (or (coerce-uuid v) v)

    (= :item/tags k)
    (if (coll? v)
      (into #{} (keep coerce-tag-kw) v)
      (if-let [kw (coerce-tag-kw v)] #{kw} #{}))

    (#{:item/type :history/type :document/type :org/type} k)
    (cond
      (keyword? v) v
      (string? v) (keyword (-> v str/trim str/lower-case (str/replace #"^:" "")))
      :else v)

    (= :history/highlights k)
    (schema/normalize-highlights v)

    (= :history/organization k)
    (cond
      (uuid? v) v
      (string? v) (or (coerce-uuid v) v)
      (map? v) (into {}
                     (map (fn [[mk mv]]
                            (let [nk (normalize-attr-key :organization mk)]
                              [nk (coerce-attr-value nk mv)])))
                     v)
      :else v)

    (= :project/skills k)
    (if (coll? v)
      (mapv #(or (coerce-uuid %) (str %)) v)
      v)

    (#{:person/links :document/authors} k)
    (if (coll? v) (mapv str v) [(str v)])

    :else v))

(defn- normalize-fact-attrs
  "Normalize raw LLM/JSON attribute map into schema-ready namespaced Clojure map."
  [kind raw-map]
  (let [canonical-kind (case kind
                         (:work :education :volunteer) :history
                         (:publication :reference :diploma :talk) :document
                         :org :organization
                         kind)]
    (reduce-kv
     (fn [acc k v]
       (let [nk (normalize-attr-key canonical-kind k)
             nv (coerce-attr-value nk v)]
         (if (and (nil? nv)
                  (not (#{:history/end-date :project/end-date} nk)))
           acc
           (assoc acc nk nv))))
     {}
     (or raw-map {}))))

(defn- extract-balanced-json-objects
  "Scan text for top-level balanced {...} JSON object substrings."
  [text]
  (let [n (count text)]
    (loop [i 0
           depth 0
           in-str? false
           esc? false
           start nil
           out []]
      (if (>= i n)
        out
        (let [ch (nth text i)]
          (cond
            in-str?
            (cond
              esc? (recur (inc i) depth true false start out)
              (= ch \\) (recur (inc i) depth true true start out)
              (= ch \") (recur (inc i) depth false false start out)
              :else (recur (inc i) depth true false start out))

            (= ch \")
            (recur (inc i) depth true false start out)

            (= ch \{)
            (recur (inc i) (inc depth) false false (if (zero? depth) i start) out)

            (and (= ch \}) (pos? depth))
            (let [nd (dec depth)]
              (if (zero? nd)
                (recur (inc i) 0 false false nil (conj out (subs text start (inc i))))
                (recur (inc i) nd false false start out)))

            :else
            (recur (inc i) depth false false start out)))))))

(defn- keywordize-shallow-args
  "Convert top-level string keys in args map to keywords without breaking namespaced strings."
  [m]
  (if (map? m)
    (into {}
          (map (fn [[k v]]
                 [(if (string? k)
                    (if (str/includes? k "/")
                      (let [[ns-p n-p] (str/split k #"/" 2)]
                        (keyword ns-p n-p))
                      (keyword (str/replace k "_" "-")))
                    k)
                  v]))
          m)
    {}))

(defn- decoded->tool-calls
  "Normalize decoded JSON data (map or vector) into a vector of tool-call maps."
  [decoded]
  (cond
    (and (map? decoded) (or (contains? decoded "tool_calls")
                            (contains? decoded "toolCalls")
                            (contains? decoded :tool_calls)
                            (contains? decoded :tool-calls)))
    (let [calls (or (get decoded "tool_calls")
                    (get decoded "toolCalls")
                    (:tool_calls decoded)
                    (:tool-calls decoded))]
      (if (sequential? calls)
        (vec (mapcat decoded->tool-calls calls))
        []))

    (and (map? decoded) (or (contains? decoded "tool")
                            (contains? decoded :tool)
                            (contains? decoded "name")
                            (contains? decoded :name)))
    (let [raw-tool (or (get decoded "tool")
                       (:tool decoded)
                       (get decoded "name")
                       (:name decoded))
          raw-args (or (get decoded "args")
                       (:args decoded)
                       (get decoded "arguments")
                       (:arguments decoded)
                       (dissoc decoded "tool" :tool "name" :name))
          tool-kw (normalize-tool-kw raw-tool)]
      (if tool-kw
        [{:tool tool-kw
          :args (if (map? raw-args) (keywordize-shallow-args raw-args) {})}]
        []))

    (sequential? decoded)
    (vec (mapcat decoded->tool-calls decoded))

    :else []))

(defn parse-tool-calls
  "Parse Gemma 4 tool calls from ```json ... ``` fenced blocks or raw JSON
   objects/arrays into normalized Clojure maps {:tool :kw :args {...}}.
   Works identically in JVM Clojure and ClojureScript."
  [text]
  (if-not (and (string? text) (not (str/blank? text)))
    []
    (let [fenced-matches (re-seq #"```(?:json|JSON)?\s*([\s\S]*?)```" text)
          fenced-calls (->> fenced-matches
                            (map second)
                            (keep try-parse-json)
                            (mapcat decoded->tool-calls)
                            vec)]
      (if (seq fenced-calls)
        fenced-calls
        (if-let [direct (try-parse-json (str/trim text))]
          (decoded->tool-calls direct)
          (->> (extract-balanced-json-objects text)
               (keep try-parse-json)
               (mapcat decoded->tool-calls)
               vec))))))

(defn- execute-create-fact
  [{:keys [uuid-fn]} args]
  (let [gen-uuid (or uuid-fn random-uuid)
        raw-kind (or (:kind args) (:type args) (:item/type args))
        kind (normalize-kind raw-kind)
        raw-fact (if (map? (:fact args))
                   (:fact args)
                   (dissoc args :kind :type :fact))
        inferred-kind (or kind (fact-kind (normalize-fact-attrs :unknown raw-fact)))
        target-schema (get kind->schema inferred-kind)]
    (if-not target-schema
      {:ok? false
       :tool :create-fact
       :errors [(str "Unsupported or missing fact kind: " (pr-str raw-kind))]
       :summary (str "Failed to create fact: unsupported kind " (pr-str raw-kind))}
      (let [attrs (normalize-fact-attrs inferred-kind raw-fact)
            base-type (get kind->item-type inferred-kind)
            uid (or (coerce-uuid (:item/uuid attrs)) (gen-uuid))
            fact (cond-> (assoc attrs
                                :item/uuid uid
                                :item/type base-type)
                   (not (contains? attrs :output/display?))
                   (assoc :output/display? true)

                   (and (#{:work :education :volunteer} inferred-kind)
                        (nil? (:history/type attrs)))
                   (assoc :history/type inferred-kind)

                   (and (#{:publication :reference :diploma :talk} inferred-kind)
                        (nil? (:document/type attrs)))
                   (assoc :document/type inferred-kind))
            validation (schema/validate target-schema fact)]
        (if (:schema/valid? validation)
          {:ok? true
           :tool :create-fact
           :tx [fact]
           :fact fact
           :summary (str "Created " (name (fact-kind fact)) " fact: " (fact-label fact))}
          {:ok? false
           :tool :create-fact
           :errors (:schema/errors validation)
           :fact fact
           :summary (str "Validation failed for " (name inferred-kind) " fact.")})))))

(defn- find-fact-by-uuid
  [facts uid]
  (when uid
    (let [uid-str (str uid)]
      (first (filter #(= uid-str (str (:item/uuid %))) facts)))))

(defn- execute-edit-fact
  [{:keys [facts]} args]
  (let [raw-uid (or (:uuid args) (:item/uuid args))
        uid (coerce-uuid raw-uid)
        existing (find-fact-by-uuid facts (or uid raw-uid))]
    (if-not existing
      {:ok? false
       :tool :edit-fact
       :errors [(str "Fact not found for uuid: " (pr-str raw-uid))]
       :summary (str "Cannot edit fact: not found (" raw-uid ")")}
      (let [kind (fact-kind existing)
            target-schema (get kind->schema kind)
            raw-updates (or (:updates args) (:patch args) (:fields args)
                            (dissoc args :uuid :item/uuid))
            normalized-updates (dissoc (normalize-fact-attrs kind raw-updates) :item/uuid)
            updated (merge existing normalized-updates)
            validation (if target-schema
                         (schema/validate target-schema updated)
                         {:schema/valid? true :schema/value updated})]
        (if (:schema/valid? validation)
          {:ok? true
           :tool :edit-fact
           :tx [updated]
           :fact updated
           :summary (str "Updated " (name kind) " fact: " (fact-label updated))}
          {:ok? false
           :tool :edit-fact
           :errors (:schema/errors validation)
           :fact updated
           :summary (str "Validation failed when editing " (fact-label existing))})))))

(defn- execute-remove-fact
  [{:keys [facts]} args]
  (let [raw-uid (or (:uuid args) (:item/uuid args))
        uid (coerce-uuid raw-uid)
        existing (find-fact-by-uuid facts (or uid raw-uid))]
    (if-not existing
      {:ok? false
       :tool :remove-fact
       :errors [(str "Fact not found for uuid: " (pr-str raw-uid))]
       :summary (str "Cannot remove fact: not found (" raw-uid ")")}
      (let [target-uid (:item/uuid existing)]
        {:ok? true
         :tool :remove-fact
         :tx [[:db/retractEntity [:item/uuid target-uid]]]
         :removed-uuid target-uid
         :summary (str "Removed " (name (fact-kind existing)) " fact: " (fact-label existing))}))))

(defn- parse-uuid-set
  [coll]
  (if (coll? coll)
    (into #{} (keep coerce-uuid) coll)
    #{}))

(defn- parse-section-order
  [coll]
  (when (and (coll? coll) (seq coll))
    (->> coll
         (keep (fn [x]
                 (cond
                   (keyword? x) x
                   (string? x) (let [s (-> x str/trim str/lower-case (str/replace #"^:" ""))]
                                 (when-not (str/blank? s) (keyword s)))
                   :else nil)))
         vec)))

(defn- execute-select-cv-facts
  [{:keys [facts cv-config uuid-fn]} args]
  (let [gen-uuid (or uuid-fn random-uuid)
        person-uuids (person-uuids-in facts)
        req-include (parse-uuid-set (or (:cv/include args) (:include args)))
        req-exclude (parse-uuid-set (or (:cv/exclude args) (:exclude args)))
        ;; Deterministic invariant: EVERY :person fact UUID is ALWAYS included
        ;; and NEVER excluded, regardless of what the LLM or caller passed.
        final-include (set/union req-include person-uuids)
        final-exclude (set/difference req-exclude person-uuids final-include)
        title (or (:cv/title args) (:title args))
        section-order (parse-section-order (or (:cv/section-order args)
                                               (:section-order args)
                                               (:section_order args)))
        summary-override (or (:cv/summary-override args)
                             (:summary-override args)
                             (:summary_override args))
        base-cfg (if (map? cv-config)
                   cv-config
                   (cv-targets/build-cv-config
                    {:title (when (and (string? title) (not (str/blank? title))) title)
                     :person-uuid (first person-uuids)
                     :uuid (gen-uuid)}))
        updated-cfg (cond-> (assoc base-cfg
                                   :cv/include final-include
                                   :cv/exclude final-exclude)
                      (and (string? title) (not (str/blank? title)))
                      (assoc :cv/title (str/trim title))

                      (seq section-order)
                      (assoc :cv/section-order section-order)

                      (string? summary-override)
                      (assoc :cv/summary-override summary-override)

                      (and (nil? (:cv/person base-cfg)) (seq person-uuids))
                      (assoc :cv/person (first person-uuids)))
        validation (schema/validate schema/CVConfig updated-cfg)]
    (if (:schema/valid? validation)
      {:ok? true
       :tool :select-cv-facts
       :tx [updated-cfg]
       :cv-config updated-cfg
       :included-count (count final-include)
       :excluded-count (count final-exclude)
       :mandatory-person-uuids person-uuids
       :summary (str "Selected " (count final-include) " facts ("
                     (count person-uuids) " mandatory contact) and excluded "
                     (count final-exclude) " facts for " (:cv/title updated-cfg))}
      {:ok? false
       :tool :select-cv-facts
       :errors (:schema/errors validation)
       :cv-config updated-cfg
       :summary "Validation failed for updated CVConfig."})))

(defn execute-tool-call
  "Purely execute a single tool call against {:facts ... :cv-config ... :uuid-fn ...}.
   Returns {:ok? bool :tool kw :tx [...] :summary \"...\" ...}."
  [ctx tool-call]
  (let [tool-kw (normalize-tool-kw (or (:tool tool-call)
                                       (get tool-call "tool")
                                       (:name tool-call)))
        args (let [a (or (:args tool-call) (get tool-call "args") {})]
               (if (map? a) (keywordize-shallow-args a) {}))]
    (case tool-kw
      :create-fact (execute-create-fact ctx args)
      :edit-fact (execute-edit-fact ctx args)
      :remove-fact (execute-remove-fact ctx args)
      :select-cv-facts (execute-select-cv-facts ctx args)
      {:ok? false
       :tool tool-kw
       :errors [(str "Unknown tool: " (pr-str tool-kw))]
       :summary (str "Unknown tool: " (pr-str tool-kw))})))

(defn execute-tool-calls
  "Purely execute a sequence of tool calls, threading updated facts and cv-config.
   Returns {:ok? bool :tx [...] :results [...] :facts [...] :cv-config ...}."
  [ctx tool-calls]
  (reduce
   (fn [{:keys [facts cv-config tx results ok?]} tc]
     (let [res (execute-tool-call (assoc ctx :facts facts :cv-config cv-config) tc)
           next-facts (if (:ok? res)
                        (case (:tool res)
                          :create-fact (conj (vec facts) (:fact res))
                          :edit-fact (mapv #(if (= (:item/uuid %) (:item/uuid (:fact res)))
                                              (:fact res)
                                              %)
                                           facts)
                          :remove-fact (vec (remove #(= (:item/uuid %) (:removed-uuid res))
                                                    facts))
                          facts)
                        facts)
           next-cfg (if (and (:ok? res) (= :select-cv-facts (:tool res)))
                      (:cv-config res)
                      cv-config)]
       {:ok? (and ok? (boolean (:ok? res)))
        :tx (into tx (:tx res))
        :results (conj results res)
        :facts next-facts
        :cv-config next-cfg}))
   {:ok? true
    :tx []
    :results []
    :facts (vec (:facts ctx))
    :cv-config (:cv-config ctx)}
   tool-calls))

;; ---------------------------------------------------------------------------
;; 3. Decision Model Integration & Offline TF-IDF Scorer
;; ---------------------------------------------------------------------------

(def ^:private stop-words
  #{"a" "an" "and" "are" "as" "at" "be" "by" "for" "from" "has" "have"
    "in" "is" "it" "of" "on" "or" "that" "the" "this" "to" "was" "were"
    "will" "with" "you" "your" "we" "our" "their" "they" "who" "what"
    "when" "where" "which" "can" "must" "should" "may" "into" "about"
    "over" "under" "such" "than" "then" "also" "using" "used" "use"
    "strong" "experience" "years" "year" "role" "team" "work" "working"})

(defn- tokenize
  "Tokenize text into normalized lowercase technical/domain terms."
  [s]
  (if (or (nil? s) (str/blank? (str s)))
    []
    (->> (re-seq #"[a-z0-9][a-z0-9+#._/-]*" (str/lower-case (str s)))
         (map #(str/replace % #"^[._/-]+|[._/-]+$" ""))
         (remove #(or (< (count %) 2)
                      (contains? stop-words %)))
         vec)))

(defn fact->decision-text
  "Build a concise text summary of any fact for MediaPipe DecisionMaker or
   EmbeddingGemma 2 evaluation."
  [fact]
  (let [kind (fact-kind fact)
        tags (when (seq (:item/tags fact))
               (str "Tags: " (str/join ", " (map name (:item/tags fact)))))
        parts
        (case kind
          :person
          [(str "Person: " (:person/name fact))
           (:person/email fact)
           (:person/location fact)
           (:person/summary fact)]

          :organization
          [(str "Organization: " (:org/name fact))
           (some-> (:org/type fact) name)
           (:org/location fact)]

          :history
          (let [org (:history/organization fact)
                org-name (when (map? org) (:org/name org))
                hl-text (str/join "; " (schema/visible-highlights fact))]
            [(str (some-> (:history/type fact) name str/capitalize) ": " (:history/title fact))
             (when org-name (str "at " org-name))
             (:history/subtitle fact)
             (when (:history/start-date fact)
               (str (:history/start-date fact) " to " (or (:history/end-date fact) "Present")))
             (:history/description fact)
             (when-not (str/blank? hl-text) (str "Highlights: " hl-text))])

          :skill
          [(str "Skill: " (:skill/name fact))
           (when (:skill/category fact) (str "Category: " (:skill/category fact)))
           (when (:skill/level fact) (str "Level: " (:skill/level fact)))
           (:skill/description fact)]

          :project
          [(str "Project: " (:project/name fact))
           (:project/description fact)
           (when (seq (:project/skills fact))
             (str "Skills: "
                  (str/join ", "
                            (keep #(cond
                                     (map? %) (:skill/name %)
                                     (string? %) %
                                     :else nil)
                                  (:project/skills fact)))))]

          :document
          [(str (some-> (:document/type fact) name str/capitalize) ": " (:document/name fact))
           (:document/venue fact)
           (:document/date fact)
           (when (seq (:document/authors fact))
             (str "Authors: " (str/join ", " (:document/authors fact))))]

          :hobby
          [(str "Hobby: " (:hobby/name fact))
           (:hobby/description fact)]

          [(fact-label fact)])]
    (->> (conj (vec parts) tags)
         (remove #(or (nil? %) (str/blank? (str %))))
         (str/join " | "))))

(defn build-decision-questions
  "Build MediaPipe DecisionMaker boolean relevance question payloads for every
   non-person candidate fact against a job offer."
  ([facts job-offer] (build-decision-questions facts job-offer {}))
  ([facts job-offer {:keys [question]}]
   (let [q (or question "Is this candidate background fact relevant to the job offer?")]
     (->> facts
          (remove #(or (person-fact? %) (cv-config-fact? %)))
          (filter :item/uuid)
          (mapv (fn [f]
                  {:item/uuid (:item/uuid f)
                   :uuid (str (:item/uuid f))
                   :fact/kind (fact-kind f)
                   :fact/label (fact-label f)
                   :text (fact->decision-text f)
                   :question q
                   :job-offer (str (or job-offer ""))}))))))

(defn- term-freqs
  [tokens]
  (if (empty? tokens)
    {}
    (let [total (double (count tokens))]
      (reduce-kv (fn [acc k cnt] (assoc acc k (/ (double cnt) total)))
                 {}
                 (frequencies tokens)))))

(defn- build-idf
  [token-seqs]
  (let [n-docs (double (max 1 (count token-seqs)))
        df (reduce (fn [acc toks]
                     (reduce (fn [m t] (update m t (fnil inc 0)))
                             acc
                             (set toks)))
                   {}
                   token-seqs)]
    (reduce-kv (fn [acc t freq]
                 (assoc acc t (+ 1.0 (math-log (/ (+ n-docs 1.0)
                                                  (+ (double freq) 1.0))))))
               {}
               df)))

(defn- tfidf-cosine
  [tf-a tf-b idf]
  (if (or (empty? tf-a) (empty? tf-b))
    0.0
    (let [dot (reduce-kv (fn [sum term wa]
                           (if-let [wb (get tf-b term)]
                             (let [w (get idf term 1.0)]
                               (+ sum (* wa w wb w)))
                             sum))
                         0.0
                         tf-a)
          norm (fn [tf]
                 (math-sqrt
                  (reduce-kv (fn [sum term wv]
                               (let [w (* wv (get idf term 1.0))]
                                 (+ sum (* w w))))
                             0.0
                             tf)))
          denom (* (norm tf-a) (norm tf-b))]
      (if (pos? denom)
        (clamp01 (/ dot denom))
        0.0))))

(defn score-facts-for-job
  "Pure .cljc TF-IDF + tag overlap scorer returning ranked fact relevance maps.
   :person facts are ALWAYS {:mandatory? true :selected? true :score 1.0}."
  ([facts job-offer] (score-facts-for-job facts job-offer {}))
  ([facts job-offer {:keys [threshold max-items]
                     :or {threshold 0.15}}]
   (let [candidates (vec (remove cv-config-fact? facts))
         job-tokens (tokenize job-offer)
         job-token-set (set job-tokens)
         job-tf (term-freqs job-tokens)
         fact-token-map (into {}
                              (map (fn [f]
                                     [(:item/uuid f) (tokenize (fact->decision-text f))]))
                              candidates)
         idf (build-idf (cons job-tokens (vals fact-token-map)))
         scored
         (mapv
          (fn [f]
            (let [uid (:item/uuid f)
                  kind (fact-kind f)
                  label (fact-label f)]
              (if (person-fact? f)
                {:item/uuid uid
                 :fact/kind :person
                 :fact/label label
                 :score 1.0
                 :mandatory? true
                 :selected? true
                 :matched-terms []}
                (let [f-tokens (get fact-token-map uid [])
                      f-token-set (set f-tokens)
                      tag-tokens (into #{}
                                       (mapcat (comp tokenize name))
                                       (:item/tags f))
                      matched-text (set/intersection job-token-set f-token-set)
                      matched-tags (set/intersection job-token-set tag-tokens)
                      matched (vec (sort (set/union matched-text matched-tags)))
                      cos (tfidf-cosine job-tf (term-freqs f-tokens) idf)
                      coverage (if (seq job-token-set)
                                 (/ (double (count matched))
                                    (double (min (count job-token-set) 8)))
                                 0.0)
                      tag-bonus (if (seq tag-tokens)
                                  (* 0.25 (/ (double (count matched-tags))
                                             (double (count tag-tokens))))
                                  0.0)
                      raw-score (clamp01 (+ (* 0.65 cos)
                                            (* 0.35 (clamp01 coverage))
                                            tag-bonus))]
                  {:item/uuid uid
                   :fact/kind kind
                   :fact/label label
                   :score (round4 raw-score)
                   :mandatory? false
                   :selected? (>= raw-score threshold)
                   :matched-terms matched}))))
          candidates)
         sorted (vec (sort-by (fn [item]
                                [(if (:mandatory? item) 0 1)
                                 (- (:score item))
                                 (str/lower-case (str (:fact/label item)))
                                 (str (:item/uuid item))])
                              scored))]
     (if (and (pos-int? max-items) (seq sorted))
       (let [optional (remove :mandatory? sorted)
             kept-opt-ids (->> optional
                               (filter :selected?)
                               (take max-items)
                               (map :item/uuid)
                               set)]
         (mapv (fn [item]
                 (if (:mandatory? item)
                   item
                   (assoc item :selected? (contains? kept-opt-ids (:item/uuid item)))))
               sorted))
       sorted))))

(defn- index-model-scores
  "Index external model score entries [{:uuid ... :score ... :confidence ...}] by uuid string."
  [model-scores]
  (cond
    (map? model-scores)
    (reduce-kv (fn [acc k v]
                 (let [entry (if (map? v) v {:score v})]
                   (assoc acc (str k) entry)))
               {}
               model-scores)

    (sequential? model-scores)
    (reduce (fn [acc item]
              (let [k (or (:item/uuid item) (:uuid item) (get item "uuid"))]
                (if k
                  (assoc acc (str k)
                         {:score (or (:score item) (:probability item) (get item "score"))
                          :confidence (or (:confidence item) (get item "confidence"))})
                  acc)))
            {}
            model-scores)

    :else {}))

(defn rank-facts-with-decisions
  "Blend external DecisionMaker / EmbeddingGemma 2 scores with the pure TF-IDF
   baseline, preserving the mandatory :person lock."
  ([facts job-offer model-scores]
   (rank-facts-with-decisions facts job-offer model-scores {}))
  ([facts job-offer model-scores {:keys [model-weight threshold max-items]
                                  :or {model-weight 0.75
                                       threshold 0.45}}]
   (let [baseline (score-facts-for-job facts job-offer {:threshold threshold})
         score-idx (index-model-scores model-scores)
         w-model (clamp01 model-weight)
         w-base (- 1.0 w-model)
         blended
         (mapv
          (fn [item]
            (if (:mandatory? item)
              (assoc item
                     :score 1.0
                     :baseline-score 1.0
                     :model-score 1.0
                     :confidence 1.0
                     :mandatory? true
                     :selected? true)
              (let [m-entry (get score-idx (str (:item/uuid item)))
                    m-score (when (number? (:score m-entry))
                              (clamp01 (:score m-entry)))
                    b-score (:score item)
                    final-score (if (some? m-score)
                                  (round4 (clamp01 (+ (* w-model m-score)
                                                      (* w-base b-score))))
                                  b-score)]
                (cond-> (assoc item
                               :baseline-score b-score
                               :score final-score
                               :selected? (>= final-score threshold))
                  (some? m-score) (assoc :model-score (round4 m-score))
                  (number? (:confidence m-entry))
                  (assoc :confidence (round4 (clamp01 (:confidence m-entry))))))))
          baseline)
         sorted (vec (sort-by (fn [item]
                                [(if (:mandatory? item) 0 1)
                                 (- (:score item))
                                 (str/lower-case (str (:fact/label item)))
                                 (str (:item/uuid item))])
                              blended))]
     (if (and (pos-int? max-items) (seq sorted))
       (let [kept-opt-ids (->> sorted
                               (remove :mandatory?)
                               (filter :selected?)
                               (take max-items)
                               (map :item/uuid)
                               set)]
         (mapv (fn [item]
                 (if (:mandatory? item)
                   item
                   (assoc item :selected? (contains? kept-opt-ids (:item/uuid item)))))
               sorted))
       sorted))))

(defn merge-model-decisions
  "Blend calibrated MediaPipe DecisionMaker probabilities or EmbeddingGemma 2
   cosine similarities with the mandatory :person lock and produce the final
   :select-cv-facts tool call."
  ([facts job-offer model-scores]
   (merge-model-decisions facts job-offer model-scores {}))
  ([facts job-offer model-scores opts]
   (let [ranked (rank-facts-with-decisions facts job-offer model-scores opts)
         person-ids (person-uuids-in facts)
         selected-ids (->> ranked
                           (filter :selected?)
                           (keep :item/uuid)
                           set
                           (set/union person-ids))
         excluded-ids (-> (->> ranked
                               (remove :selected?)
                               (keep :item/uuid)
                               set)
                          (set/difference person-ids selected-ids))
         tool-args (cond-> {:cv/include selected-ids
                            :cv/exclude excluded-ids}
                     (and (string? (:cv/title opts))
                          (not (str/blank? (:cv/title opts))))
                     (assoc :cv/title (:cv/title opts))

                     (seq (:cv/section-order opts))
                     (assoc :cv/section-order (vec (:cv/section-order opts))))]
     {:ranked ranked
      :included-uuids selected-ids
      :excluded-uuids excluded-ids
      :mandatory-person-uuids person-ids
      :tool-call {:tool :select-cv-facts
                  :args tool-args}})))

(defn apply-job-selection
  "End-to-end pure pipeline: merge decision scores with mandatory :person lock
   and execute the resulting :select-cv-facts tool call against ctx."
  ([ctx job-offer model-scores]
   (apply-job-selection ctx job-offer model-scores {}))
  ([ctx job-offer model-scores opts]
   (let [merged (merge-model-decisions (:facts ctx) job-offer model-scores opts)
         exec-res (execute-tool-call ctx (:tool-call merged))]
     (assoc exec-res
            :ranked (:ranked merged)
            :tool-call (:tool-call merged)))))

;; ---------------------------------------------------------------------------
;; 4. Prompt Builders & Heuristic Fallback Extractor
;; ---------------------------------------------------------------------------

(defn- format-fact-directory-line
  [fact]
  (let [uid (str (:item/uuid fact))
        kind (name (fact-kind fact))
        label (fact-label fact)
        tags (if (seq (:item/tags fact))
               (str/join "," (sort (map name (:item/tags fact))))
               "-")]
    (str uid " | " kind " | " label " | " tags)))

(defn build-system-prompt
  "Build a concise Gemma 4 system prompt listing available tools, JSON call
   format, mandatory :person retention rule, and compact archive directory."
  ([facts] (build-system-prompt facts {}))
  ([facts {:keys [cv-config max-facts] :or {max-facts 120}}]
   (let [candidate-facts (->> facts
                              (remove cv-config-fact?)
                              (filter :item/uuid)
                              (take max-facts))
         tool-lines (->> tool-specs
                         (map (fn [{:tool/keys [name description]}]
                                (str "- " name ": " description)))
                         (str/join "\n"))
         dir-lines (if (seq candidate-facts)
                     (->> candidate-facts
                          (map format-fact-directory-line)
                          (str/join "\n"))
                     "(archive is currently empty)")
         cv-line (when (map? cv-config)
                   (str "\nActive CV target: " (:cv/title cv-config)
                        " (id: " (some-> (:cv/id cv-config) name) ")"))]
     (str "You are Easy CV's local AI assistant powered by Gemma 4.\n"
          "You help the user maintain their structured CV fact archive and tailor CVs to job offers.\n\n"
          "Available tools (emit inside a ```json ... ``` fenced block as {\"tool\": \"...\", \"args\": {...}} or {\"tool_calls\": [...]}):\n"
          tool-lines "\n\n"
          "Rules:\n"
          "1. Always emit valid JSON tool calls when creating, editing, removing, or selecting facts.\n"
          "2. NEVER exclude :person contact information facts in select_cv_facts — every :person UUID is mandatory.\n"
          "3. Use ISO dates (YYYY, YYYY-MM, or YYYY-MM-DD) for history/project/document dates.\n"
          "4. Reference existing facts strictly by their exact UUID from the archive directory below."
          cv-line "\n\n"
          "Archive Fact Directory (uuid | kind | label | tags):\n"
          dir-lines))))

(defn build-document-parse-prompt
  "Build a structured user prompt asking Gemma 4 to extract CV facts from an
   uploaded PDF/DOCX/text resume."
  ([filename text] (build-document-parse-prompt filename text {}))
  ([filename text {:keys [max-chars] :or {max-chars 12000}}]
   (let [raw (str (or text ""))
         clipped (if (> (count raw) max-chars)
                   (str (subs raw 0 max-chars) "\n...[truncated]")
                   raw)]
     (str "Parse the following resume document (" (or filename "document") ") and emit a ```json block with {\"tool_calls\": [...]} "
          "using `create_fact` calls for:\n"
          "- `person` (person/name, person/email, person/phone, person/location, person/website, person/summary)\n"
          "- `history` (history/type: work|education|volunteer, history/title, history/start-date, history/end-date, history/description, history/highlights)\n"
          "- `skill` (skill/name, skill/category, skill/level, item/tags)\n"
          "- `project` (project/name, project/description, project/url, item/tags)\n"
          "- `document` (publications, talks, diplomas)\n\n"
          "Document text:\n"
          clipped))))

(defn build-job-offer-prompt
  "Build a structured user prompt asking Gemma 4 to tailor the active CV for a
   job offer using `select_cv_facts` (optionally informed by DecisionMaker scores)."
  ([job-offer-text] (build-job-offer-prompt job-offer-text {}))
  ([job-offer-text {:keys [ranked-facts cv-title]}]
   (let [ranking-summary
         (when (seq ranked-facts)
           (str "\n\nPre-computed relevance scores (Decision Model):\n"
                (->> ranked-facts
                     (map (fn [{:keys [item/uuid fact/kind fact/label score mandatory?]}]
                            (str "- " uuid " | " (name kind) " | " label
                                 " | score=" score
                                 (when mandatory? " [MANDATORY PERSON]"))))
                     (str/join "\n"))))]
     (str "Tailor the CV"
          (when (and (string? cv-title) (not (str/blank? cv-title)))
            (str " \"" cv-title "\""))
          " to the following job offer.\n"
          "Emit a ```json block calling `select_cv_facts` with `include` and `exclude` UUID arrays.\n"
          "Remember: ALL :person contact facts MUST be in `include` and NEVER in `exclude`.\n\n"
          "Job Offer:\n"
          (str (or job-offer-text ""))
          ranking-summary))))

;; ---------------------------------------------------------------------------
;; Heuristic Fallback Fact Extractor (Offline, Zero-Model)
;; ---------------------------------------------------------------------------

(defn- extract-email
  [text]
  (second (re-find #"([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})" text)))

(defn- extract-phone
  [text]
  (when-let [m (re-find #"(\+?\d[\d\s().-]{7,18}\d)" text)]
    (str/trim (first m))))

(defn- extract-url
  [text]
  (re-find #"https?://[^\s,)>]+" text))

(defn- extract-name
  [lines]
  (->> lines
       (map str/trim)
       (remove str/blank?)
       (remove #(or (str/includes? % "@")
                    (str/includes? % "http")
                    (re-find #"^\+?\d" %)
                    (re-find #"^(resume|curriculum vitae|cv|summary|experience|skills|education)\b"
                             (str/lower-case %))))
       (filter #(and (>= (count %) 3)
                     (<= (count %) 60)
                     (<= (count (str/split % #"\s+")) 5)))
       first))

(defn- extract-skills
  [lines]
  (let [skill-header-re #"^(?:technical\s+)?skills?\s*[:\-]?\s*(.*)$"
        section-break-re #"^(?:experience|work|education|projects?|publications?|hobbies|interests|summary)\b"]
    (loop [remaining lines
           in-skills? false
           found []]
      (if (empty? remaining)
        (->> found
             (map str/trim)
             (remove #(or (str/blank? %) (> (count %) 60)))
             distinct
             vec)
        (let [line (str/trim (first remaining))
              lower (str/lower-case line)]
          (cond
            (str/blank? line)
            (recur (rest remaining) false found)

            (re-find skill-header-re lower)
            (let [after (str/trim (or (second (re-find #"^[^:\-]+[:\-]\s*(.+)$" line)) ""))
                  items (if-not (str/blank? after)
                          (str/split after #"[,;|•·]+")
                          [])]
              (recur (rest remaining) true (into found items)))

            (and in-skills? (re-find section-break-re lower))
            (recur (rest remaining) false found)

            in-skills?
            (let [cleaned (str/replace line #"^[\-\*•·]\s*" "")
                  parts (str/split cleaned #"[,;|•·]+")]
              (recur (rest remaining) true (into found parts)))

            :else
            (recur (rest remaining) false found)))))))

(defn- extract-history-entries
  [lines]
  (let [edu-re #"(b\.?s\.?|b\.?a\.?|m\.?s\.?|m\.?sc\.?|ph\.?d\.?|university|college|institute|bachelor|master|degree)"]
    (->> lines
         (map str/trim)
         (remove str/blank?)
         (keep (fn [line]
                 (let [lower (str/lower-case line)]
                   (when-let [m (re-find #"((?:19|20)\d{2}(?:-\d{2})?)\s*(?:-|–|—|to)\s*((?:19|20)\d{2}(?:-\d{2})?|present|current|now)" lower)]
                     (let [start-d (nth m 1)
                           raw-end (nth m 2)
                           end-d (when-not (#{"present" "current" "now"} raw-end)
                                   raw-end)
                           title (-> line
                                     (str/replace #"((?:19|20)\d{2}(?:-\d{2})?)\s*(?:-|–|—|to)\s*((?:19|20)\d{2}(?:-\d{2})?|[Pp]resent|[Cc]urrent|[Nn]ow)" "")
                                     (str/replace #"[\(\)\[\]|–—\-]+$" "")
                                     (str/replace #"^[\-\*•·\s]+" "")
                                     str/trim)
                           title (if (str/blank? title) "Experience" title)
                           htype (if (re-find edu-re lower) :education :work)]
                       (cond-> {:history/type htype
                                :history/title (subs title 0 (min (count title) 120))
                                :history/start-date start-d}
                         end-d (assoc :history/end-date end-d)))))))
         vec)))

(defn heuristic-extract-facts
  "Pure offline fallback parser that extracts basic contact (:person), :skill,
   and :history facts from pasted/uploaded resume text when Gemma 4 is not
   yet downloaded. Returns {:facts [...] :tool-calls [...] :summary \"...\"}."
  ([text] (heuristic-extract-facts text {}))
  ([text {:keys [uuid-fn]}]
   (let [gen-uuid (or uuid-fn random-uuid)
         raw (str (or text ""))
         lines (str/split-lines raw)
         email (extract-email raw)
         phone (extract-phone raw)
         website (extract-url raw)
         pname (extract-name lines)
         person-fact (when (or email pname)
                       (let [p (cond-> {:item/uuid (gen-uuid)
                                        :item/type :person
                                        :output/display? true
                                        :person/name (or pname "Candidate")
                                        :person/email (or email "candidate@example.com")}
                                 phone (assoc :person/phone phone)
                                 website (assoc :person/website website))]
                         (when (schema/valid? schema/Person p) p)))
         skill-facts (->> (extract-skills lines)
                          (keep (fn [sname]
                                  (let [f {:item/uuid (gen-uuid)
                                           :item/type :skill
                                           :output/display? true
                                           :skill/name sname}]
                                    (when (schema/valid? schema/Skill f) f))))
                          vec)
         history-facts (->> (extract-history-entries lines)
                            (keep (fn [h]
                                    (let [f (assoc h
                                                   :item/uuid (gen-uuid)
                                                   :item/type :history
                                                   :output/display? true)]
                                      (when (schema/valid? schema/HistoryItem f) f))))
                            vec)
         facts (vec (concat (when person-fact [person-fact])
                            history-facts
                            skill-facts))
         tool-calls (mapv (fn [f]
                            {:tool :create-fact
                             :args {:kind (fact-kind f)
                                    :fact f}})
                          facts)]
     {:facts facts
      :tool-calls tool-calls
      :summary (str "Heuristically extracted " (count facts) " facts ("
                    (if person-fact 1 0) " person, "
                    (count history-facts) " history, "
                    (count skill-facts) " skills).")})))
