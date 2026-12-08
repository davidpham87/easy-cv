(ns easy-cv.core.io
  "Unified pure .cljc boundary parsers and exporters for EDN, YAML, JSON-LD,
   BibTeX, and CSL-JSON."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [easy-cv.core.bibtex :as bibtex]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.schema-org :as schema-org]
            [malli.core :as m]
            [malli.transform :as mt]
            #?@(:clj [[babashka.json :as json]
                      [clj-yaml.core :as yaml]]
                :cljs [["js-yaml" :as js-yaml]])))

(defn- parse-json-str
  "Parse JSON string into Clojure data with string keys."
  [text]
  #?(:clj (json/read-str text {:key-fn identity})
     :cljs (js->clj (js/JSON.parse text))))

(defn- write-json-str
  "Serialize Clojure data into a JSON string."
  [payload]
  #?(:clj (json/write-str payload)
     :cljs (js/JSON.stringify (clj->js payload) nil 2)))

(defn- encode-yaml-node
  "Convert Clojure-only types (UUID, keyword, set) for clean YAML output."
  [x]
  (cond
    (uuid? x) (str x)
    (keyword? x) (subs (str x) 1)
    (set? x) (vec x)
    (map? x) (into {} (map (fn [[k v]]
                             [(if (keyword? k) (subs (str k) 1) k) v]))
                   x)
    (seq? x) (vec x)
    :else x))

(defn- write-yaml-str
  "Serialize Clojure data to YAML string without JVM-specific tags."
  [payload]
  (let [encoded (walk/postwalk encode-yaml-node payload)]
    #?(:clj (yaml/generate-string encoded)
       :cljs (js-yaml/dump (clj->js encoded)))))

(defn- keywordize-keys-deep
  "Convert string map keys and ordered maps into plain keyword-keyed maps."
  [x]
  (walk/postwalk
   (fn [node]
     (cond
       (map? node) (into {} (map (fn [[k v]]
                                   [(if (string? k) (keyword k) k) v]))
                         node)
       (seq? node) (vec node)
       :else node))
   x))

(defn- parse-yaml-str
  "Parse YAML string into plain Clojure maps with keyword keys."
  [text]
  (let [raw #?(:clj (yaml/parse-string text :keywords false)
               :cljs (js->clj (js-yaml/load text)))]
    (keywordize-keys-deep raw)))

(def format-registry
  "Declarative registry of I/O, editor, and export format metadata."
  [{:fmt/key :edn :fmt/label "EDN" :fmt/ext ".edn"
    :fmt/mime "application/edn" :fmt/importable? true :fmt/editor? true}
   {:fmt/key :yaml :fmt/label "YAML" :fmt/ext ".yaml"
    :fmt/mime "application/x-yaml" :fmt/importable? true :fmt/editor? true}
   {:fmt/key :json-ld :fmt/label "JSON-LD" :fmt/ext ".jsonld"
    :fmt/filename "cv.jsonld" :fmt/mime "application/ld+json"
    :fmt/importable? true :fmt/editor? true :fmt/source-tab? true
    :fmt/export-cv? true}
   {:fmt/key :bibtex :fmt/label "BibTeX" :fmt/ext ".bib"
    :fmt/filename "cv.bib" :fmt/mime "text/plain"
    :fmt/importable? true :fmt/editor? true :fmt/export-cv? true}
   {:fmt/key :csl-json :fmt/label "CSL-JSON" :fmt/ext ".json"
    :fmt/mime "application/json" :fmt/importable? true :fmt/editor? true}
   {:fmt/key :latex :fmt/label "LaTeX" :fmt/source-label "LaTeX / Bib"
    :fmt/ext ".tex" :fmt/filename "cv.tex" :fmt/mime "application/x-tex"
    :fmt/importable? false :fmt/editor? true :fmt/source-tab? true
    :fmt/export-cv? true}
   {:fmt/key :html :fmt/label "HTML" :fmt/ext ".html"
    :fmt/filename "cv.html" :fmt/mime "text/html"
    :fmt/importable? false :fmt/editor? false :fmt/source-tab? true
    :fmt/export-cv? true}
   {:fmt/key :markdown :fmt/label "Markdown" :fmt/ext ".md"
    :fmt/filename "cv.md" :fmt/mime "text/markdown"
    :fmt/importable? false :fmt/editor? false :fmt/source-tab? true
    :fmt/export-cv? true}
   {:fmt/key :site :fmt/label "Static Site" :fmt/ext ".zip"
    :fmt/mime "application/zip" :fmt/importable? false :fmt/editor? false
    :fmt/source-tab? true :fmt/export-cv? false}])

(def format-by-key
  "Lookup map from :fmt/key to format metadata."
  (into {} (map (juxt :fmt/key identity)) format-registry))

(defn format-meta
  "Return metadata map for format keyword fmt, or nil."
  [fmt]
  (get format-by-key fmt))

(def editor-formats
  "Ordered format metadata entries supported by the Code Editor."
  (filterv :fmt/editor? format-registry))

(def source-tab-formats
  "Ordered format metadata entries displayed in the Preview source inspector."
  (mapv (fn [k]
          (let [m (get format-by-key k)]
            (assoc m :fmt/label (or (:fmt/source-label m) (:fmt/label m)))))
        [:html :latex :markdown :json-ld :site]))

(def ^:private kw-fields
  #{:item/type :history/type :document/type :org/type
    :theme :layout :section/id :font-preset :chip-style
    :palette :density :design :cv/theme :cv/layout})

(def ^:private uuid-fields
  #{:item/uuid :history/organization :cv/person})

(def ^:private kw-set-fields
  #{:item/tags :tags-any :tags-all :include-types :exclude-types})

(def ^:private uuid-set-fields
  #{:cv/include :cv/exclude})

(defn- str->uuid-or-self
  [x]
  (if (string? x) (or (parse-uuid x) x) x))

(defn- key->uuid-or-self
  [k]
  (let [s (if (keyword? k) (subs (str k) 1) (str k))]
    (or (parse-uuid s) k)))

(defn- restore-field
  "Coerce decoded YAML scalar/collection field back to expected Clojure type."
  [k v]
  (cond
    (and (contains? kw-set-fields k) (coll? v)) (set (map keyword v))
    (and (contains? uuid-set-fields k) (coll? v)) (set (map str->uuid-or-self v))
    (and (= :cv/section-order k) (coll? v)) (mapv keyword v)
    (and (= :cv/id k) (string? v)) (or (parse-uuid v) (keyword v))
    (and (contains? kw-fields k) (string? v)) (keyword v)
    (and (contains? uuid-fields k) (string? v)) (str->uuid-or-self v)
    (and (= :project/skills k) (coll? v)) (mapv str->uuid-or-self v)
    (and (= :cv/overrides k) (map? v))
    (into {} (map (fn [[ok ov]] [(key->uuid-or-self ok) ov])) v)
    (and (= :cv/order k) (map? v))
    (into {} (map (fn [[ok ov]]
                    [ok (if (coll? ov) (mapv str->uuid-or-self ov) ov)]))
          v)
    :else v))

(defn- restore-yaml-types
  "Restore UUIDs, sets, and enum keywords in nested parsed YAML structures."
  [form]
  (walk/postwalk
   (fn [node]
     (if (map? node)
       (reduce-kv (fn [acc k v] (assoc acc k (restore-field k v))) {} node)
       node))
   form))

(defn- validate-fact-vector
  "Validate each entity in a fact vector against its inferred Malli schema."
  [facts]
  (if-not (vector? facts)
    {:ok? false :errors ["Expected a vector of fact maps"]}
    (let [errs (reduce-kv
                (fn [acc idx item]
                  (let [sch (or (schema/infer-entity-schema item) :map)]
                    (if-let [e (schema/explain-human sch item)]
                      (assoc acc idx e)
                      acc)))
                {}
                facts)]
      (if (seq errs)
        {:ok? false :errors errs}
        {:ok? true :io/data facts}))))

(defn- validate-parsed
  "Validate parsed value against target Malli schema and build result map."
  [target-schema parsed]
  (if-let [errs (schema/explain-human target-schema parsed)]
    {:ok? false :errors errs}
    {:ok? true :io/data parsed}))

(defn- validate-auto
  "Validate parsed EDN/YAML value with explicit :schema, per-entity vector, or inferred schema."
  [parsed opts]
  (cond
    (:schema opts) (validate-parsed (:schema opts) parsed)
    (vector? parsed) (validate-fact-vector parsed)
    (map? parsed) (validate-parsed (or (schema/infer-entity-schema parsed) :map)
                                   parsed)
    :else (validate-parsed :any parsed)))

(defn- parse-edn-input
  "Parse EDN string and validate against inferred or explicit schema."
  [text opts]
  (when (str/blank? text)
    (throw (ex-info "EDN input is blank" {:errors ["EDN input is blank"]})))
  (validate-auto (edn/read-string text) opts))

(defn- decode-yaml-value
  "Apply Malli json-transformer decoding using explicit or inferred entity schema."
  [raw opts]
  (let [xf (mt/json-transformer)]
    (cond
      (:schema opts) (m/decode (:schema opts) raw xf)
      (vector? raw) (mapv (fn [item]
                            (if-let [sch (schema/infer-entity-schema item)]
                              (m/decode sch item xf)
                              item))
                          raw)
      (map? raw) (if-let [sch (schema/infer-entity-schema raw)]
                   (m/decode sch raw xf)
                   raw)
      :else raw)))

(defn- parse-yaml-input
  "Parse YAML string, decode schema types, and validate."
  [text opts]
  (when (str/blank? text)
    (throw (ex-info "YAML input is blank" {:errors ["YAML input is blank"]})))
  (let [raw (restore-yaml-types (parse-yaml-str text))
        decoded (decode-yaml-value raw opts)]
    (validate-auto decoded opts)))

(defn- parse-json-ld-input
  "Parse Schema.org JSON-LD string into CanonicalCV or fact vector."
  [text opts]
  (let [raw (parse-json-str text)]
    (if (= :facts (:target opts))
      (validate-fact-vector (schema-org/json-ld->facts raw))
      (validate-parsed schema/CanonicalCV
                       (schema-org/json-ld->canonical raw opts)))))

(defn- parse-bibtex-input
  "Parse BibTeX string and validate every Document fact."
  [text _opts]
  (let [docs (bibtex/parse-bibtex text)]
    (validate-parsed [:vector schema/Document] docs)))

(defn- parse-csl-input
  "Parse Zotero CSL-JSON string and validate every Document fact."
  [text _opts]
  (let [raw (parse-json-str text)
        docs (bibtex/csl-json->facts raw)]
    (validate-parsed [:vector schema/Document] docs)))

(def ^:private input-parsers
  "Format dispatch map for parse-input."
  {:edn parse-edn-input
   :yaml parse-yaml-input
   :json-ld parse-json-ld-input
   :bibtex parse-bibtex-input
   :csl-json parse-csl-input})

(def ^:private output-exporters
  "Format dispatch map for export-output."
  {:edn (fn [payload _] (pr-str payload))
   :yaml (fn [payload _] (write-yaml-str payload))
   :json-ld (fn [payload _] (write-json-str (schema-org/cv->json-ld payload)))
   :bibtex (fn [payload _] (bibtex/facts->bibtex payload))
   :csl-json (fn [payload _]
               (let [items (if (map? payload) [payload] payload)]
                 (write-json-str (mapv bibtex/fact->csl-json items))))})

(defn- format-ex-errors
  "Extract structured error list from a caught parse exception."
  [e]
  (or (:errors (ex-data e))
      [(or (ex-message e) "Parse failed")]))

(defn parse-input
  "Parse text in fmt (:edn :yaml :json-ld :bibtex :csl-json) and validate."
  ([fmt text] (parse-input fmt text {}))
  ([fmt text opts]
   (try
     (if-let [parser (get input-parsers fmt)]
       (parser text opts)
       {:ok? false :errors [(str "Unsupported input format: " fmt)]})
     (catch #?(:clj Exception :cljs :default) e
       {:ok? false :errors (format-ex-errors e)}))))

(defn export-output
  "Serialize payload to string in fmt (:edn :yaml :json-ld :bibtex :csl-json)."
  ([fmt payload] (export-output fmt payload {}))
  ([fmt payload opts]
   (if-let [exporter (get output-exporters fmt)]
     (exporter payload opts)
     (throw (ex-info (str "Unsupported export format: " fmt)
                     {:fmt fmt})))))
