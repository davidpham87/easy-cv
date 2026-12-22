(ns easy-cv.core.drive
  "Pure versioned EDN archive codec and Google Drive file-query contracts."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [easy-cv.core.schema :as schema]))

(def archive-format
  "Canonical marker stored in every Easy CV Drive envelope."
  :easy-cv/archive)

(def archive-schema-version
  "Current portable Drive envelope version, independent of the CV schema."
  1)

(def file-name
  "Default Drive file name used for reusable Easy CV data."
  "easy-cv-archive.edn")

(def mime-type
  "Drive MIME type for UTF-8 Easy CV EDN content."
  "application/vnd.easy-cv+edn")

(def app-property-key
  "Drive app property used to identify files created by Easy CV."
  "easy-cv.format")

(def app-property-value
  "Drive app property value for version-one Easy CV archives."
  "archive-v1")

(def ArchiveEnvelope
  "Malli contract for a portable Easy CV Drive archive."
  [:map
   [:easy-cv/format [:= archive-format]]
   [:easy-cv/schema-version pos-int?]
   [:easy-cv/saved-at :string]
   [:easy-cv/facts [:vector :map]]])

(defn- normalize-fact
  "Normalize and validate a project while preserving all other open fact maps."
  [fact]
  (when-not (map? fact)
    (throw (ex-info "Every archived fact must be a map" {:fact fact})))
  (if (contains? fact :project/name)
    (let [normalized (schema/normalize-project fact)]
      (when-not (schema/valid? schema/Project normalized)
        (throw (ex-info "Invalid project fact"
                        {:errors (schema/explain-human schema/Project normalized)
                         :fact normalized})))
      normalized)
    fact))

(defn- normalize-facts
  "Normalize a fact sequence into a validated vector."
  [facts]
  (when-not (sequential? facts)
    (throw (ex-info "Easy CV archive facts must be a vector" {:facts facts})))
  (mapv normalize-fact facts))

(defn encode-archive
  "Serialize facts into a validated, versioned EDN envelope at saved-at."
  [facts saved-at]
  (let [envelope {:easy-cv/format archive-format
                  :easy-cv/schema-version archive-schema-version
                  :easy-cv/saved-at saved-at
                  :easy-cv/facts (normalize-facts facts)}]
    (when-not (schema/valid? ArchiveEnvelope envelope)
      (throw (ex-info "Invalid Easy CV archive envelope"
                      {:errors (schema/explain-human ArchiveEnvelope envelope)})))
    (pr-str envelope)))

(defn- decode-envelope
  "Return the envelope map from an EDN value or throw a boundary error."
  [value]
  (cond
    (vector? value) {:easy-cv/format archive-format
                     :easy-cv/schema-version archive-schema-version
                     :easy-cv/saved-at ""
                     :easy-cv/facts value}
    (and (map? value) (= archive-format (:easy-cv/format value))) value
    :else (throw (ex-info "Expected an Easy CV archive envelope or fact vector"
                          {:value value}))))

(defn decode-archive
  "Parse and validate EDN, returning facts or structured boundary errors."
  [text]
  (try
    (when (str/blank? text)
      (throw (ex-info "Drive file is empty" {})))
    (let [envelope (decode-envelope (edn/read-string text))
          version (:easy-cv/schema-version envelope)]
      (when (and (int? version) (> version archive-schema-version))
        (throw (ex-info "Drive archive was created by a newer Easy CV version"
                        {:schema-version version})))
      (when-not (and (pos-int? version)
                     (schema/valid? ArchiveEnvelope envelope))
        (throw (ex-info "Invalid Easy CV archive envelope"
                        {:errors (schema/explain-human ArchiveEnvelope envelope)})))
      {:ok? true
       :facts (normalize-facts (:easy-cv/facts envelope))
       :saved-at (:easy-cv/saved-at envelope)
       :schema-version version})
    (catch #?(:clj Exception :cljs :default) e
      {:ok? false
       :errors [(or (ex-message e) "Could not decode Easy CV archive")]
       :details (ex-data e)})))

(defn escape-query-value
  "Escape a literal string for use inside a Drive query single-quoted value."
  [value]
  (-> (str value)
      (str/replace "\\" "\\\\")
      (str/replace "'" "\\'")))

(defn file-query
  "Build the Drive query for the latest non-trashed Easy CV archive file."
  ([] (file-query file-name))
  ([name]
   (str "name = '" (escape-query-value name)
        "' and trashed = false and appProperties has {key='"
        (escape-query-value app-property-key) "',value='"
        (escape-query-value app-property-value) "'}")))
