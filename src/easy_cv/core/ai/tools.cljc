(ns easy-cv.core.ai.tools
  "Pure .cljc structured tool-call protocol: specs, JSON parser,
   attribute normalization, and schema-validated tool execution."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [easy-cv.core.ai.catalog :as catalog]
            [easy-cv.core.cv-targets :as cv-targets]
            [easy-cv.core.schema :as schema]
            #?(:clj [babashka.json :as json])))

;; ---------------------------------------------------------------------------
;; Tool Specifications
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

;; ---------------------------------------------------------------------------
;; Schema & Attribute Normalization Maps
;; ---------------------------------------------------------------------------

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

;; ---------------------------------------------------------------------------
;; Portable JSON & Coercion Helpers
;; ---------------------------------------------------------------------------

(defn- try-parse-json
  "Parse JSON string into Clojure data (string keys), returning nil on failure."
  [s]
  (when (and (string? s) (not (str/blank? s)))
    (try
      #?(:clj (json/read-str s {:key-fn identity})
         :cljs (js->clj (js/JSON.parse s)))
      (catch #?(:clj Exception :cljs :default) _
        nil))))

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

(defn- coerce-type-kw
  [v]
  (cond
    (keyword? v) v
    (string? v) (keyword (-> v str/trim str/lower-case (str/replace #"^:" "")))
    :else v))

(declare coerce-attr-value)

(defn- coerce-org-attr
  [v]
  (cond
    (uuid? v) v
    (string? v) (or (catalog/coerce-uuid v) v)
    (map? v) (into {}
                   (map (fn [[mk mv]]
                          (let [nk (normalize-attr-key :organization mk)]
                            [nk (coerce-attr-value nk mv)])))
                   v)
    :else v))

(defn- coerce-attr-value
  [k v]
  (cond
    (nil? v) nil
    (= :item/uuid k) (or (catalog/coerce-uuid v) v)
    (= :item/tags k) (if (coll? v)
                       (into #{} (keep coerce-tag-kw) v)
                       (if-let [kw (coerce-tag-kw v)] #{kw} #{}))
    (#{:item/type :history/type :document/type :org/type} k) (coerce-type-kw v)
    (= :history/highlights k) (schema/normalize-highlights v)
    (= :history/organization k) (coerce-org-attr v)
    (= :project/skills k) (if (coll? v) (mapv #(or (catalog/coerce-uuid %) (str %)) v) v)
    (#{:person/links :document/authors} k) (if (coll? v) (mapv str v) [(str v)])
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

;; ---------------------------------------------------------------------------
;; Tool-Call Parsing
;; ---------------------------------------------------------------------------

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
    (and (map? decoded) (some #(contains? decoded %) ["tool_calls" "toolCalls" :tool_calls :tool-calls]))
    (let [calls (or (get decoded "tool_calls")
                    (get decoded "toolCalls")
                    (:tool_calls decoded)
                    (:tool-calls decoded))]
      (if (sequential? calls)
        (vec (mapcat decoded->tool-calls calls))
        []))

    (and (map? decoded) (some #(contains? decoded %) ["tool" :tool "name" :name]))
    (let [raw-tool (or (get decoded "tool") (:tool decoded)
                       (get decoded "name") (:name decoded))
          raw-args (or (get decoded "args") (:args decoded)
                       (get decoded "arguments") (:arguments decoded)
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

;; ---------------------------------------------------------------------------
;; Tool Execution
;; ---------------------------------------------------------------------------

(defn- build-new-fact
  [inferred-kind raw-fact gen-uuid]
  (let [attrs (normalize-fact-attrs inferred-kind raw-fact)
        base-type (get kind->item-type inferred-kind)
        uid (or (catalog/coerce-uuid (:item/uuid attrs)) (gen-uuid))]
    (cond-> (assoc attrs :item/uuid uid :item/type base-type)
      (not (contains? attrs :output/display?))
      (assoc :output/display? true)

      (and (#{:work :education :volunteer} inferred-kind)
           (nil? (:history/type attrs)))
      (assoc :history/type inferred-kind)

      (and (#{:publication :reference :diploma :talk} inferred-kind)
           (nil? (:document/type attrs)))
      (assoc :document/type inferred-kind))))

(defn- execute-create-fact
  [{:keys [uuid-fn]} args]
  (let [gen-uuid (or uuid-fn random-uuid)
        raw-kind (or (:kind args) (:type args) (:item/type args))
        raw-fact (if (map? (:fact args)) (:fact args) (dissoc args :kind :type :fact))
        inferred-kind (or (normalize-kind raw-kind)
                          (catalog/fact-kind (normalize-fact-attrs :unknown raw-fact)))
        target-schema (get kind->schema inferred-kind)]
    (if-not target-schema
      {:ok? false
       :tool :create-fact
       :errors [(str "Unsupported or missing fact kind: " (pr-str raw-kind))]
       :summary (str "Failed to create fact: unsupported kind " (pr-str raw-kind))}
      (let [fact (build-new-fact inferred-kind raw-fact gen-uuid)
            validation (schema/validate target-schema fact)]
        (if (:schema/valid? validation)
          {:ok? true
           :tool :create-fact
           :tx [fact]
           :fact fact
           :summary (str "Created " (name (catalog/fact-kind fact)) " fact: " (catalog/fact-label fact))}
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
        existing (find-fact-by-uuid facts (or (catalog/coerce-uuid raw-uid) raw-uid))]
    (if-not existing
      {:ok? false
       :tool :edit-fact
       :errors [(str "Fact not found for uuid: " (pr-str raw-uid))]
       :summary (str "Cannot edit fact: not found (" raw-uid ")")}
      (let [kind (catalog/fact-kind existing)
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
           :summary (str "Updated " (name kind) " fact: " (catalog/fact-label updated))}
          {:ok? false
           :tool :edit-fact
           :errors (:schema/errors validation)
           :fact updated
           :summary (str "Validation failed when editing " (catalog/fact-label existing))})))))

(defn- execute-remove-fact
  [{:keys [facts]} args]
  (let [raw-uid (or (:uuid args) (:item/uuid args))
        existing (find-fact-by-uuid facts (or (catalog/coerce-uuid raw-uid) raw-uid))]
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
         :summary (str "Removed " (name (catalog/fact-kind existing))
                       " fact: " (catalog/fact-label existing))}))))

(defn- parse-uuid-set
  [coll]
  (if (coll? coll)
    (into #{} (keep catalog/coerce-uuid) coll)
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

(defn- build-updated-cv-config
  [cv-config args person-uuids final-include final-exclude gen-uuid]
  (let [title (or (:cv/title args) (:title args))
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
                     :uuid (gen-uuid)}))]
    (cond-> (assoc base-cfg
                   :cv/include final-include
                   :cv/exclude final-exclude)
      (and (string? title) (not (str/blank? title)))
      (assoc :cv/title (str/trim title))

      (seq section-order)
      (assoc :cv/section-order section-order)

      (string? summary-override)
      (assoc :cv/summary-override summary-override)

      (and (nil? (:cv/person base-cfg)) (seq person-uuids))
      (assoc :cv/person (first person-uuids)))))

(defn- execute-select-cv-facts
  [{:keys [facts cv-config uuid-fn]} args]
  (let [gen-uuid (or uuid-fn random-uuid)
        person-uuids (catalog/person-uuids-in facts)
        req-include (parse-uuid-set (or (:cv/include args) (:include args)))
        req-exclude (parse-uuid-set (or (:cv/exclude args) (:exclude args)))
        ;; Deterministic invariant: EVERY :person fact UUID is ALWAYS included
        ;; and NEVER excluded, regardless of what the LLM or caller passed.
        final-include (set/union req-include person-uuids)
        final-exclude (set/difference req-exclude person-uuids final-include)
        updated-cfg (build-updated-cv-config
                     cv-config args person-uuids final-include final-exclude gen-uuid)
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
