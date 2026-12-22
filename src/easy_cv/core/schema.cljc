(ns easy-cv.core.schema
  "DataScript fact schema and Malli boundary contracts for Easy CV."
  (:require [clojure.string :as str]
            [clojure.test.check.generators :as gen]
            [malli.core :as m]
            [malli.error :as me]))

(def schema-version
  "Current canonical CV and snapshot schema version."
  2)

(def ds-schema
  "Accreted DataScript schema preserving all wiki/docs/schema.md keys."
  {:item/uuid            {:db/unique :db.unique/identity}
   :item/type            {}
   :item/tags            {:db/cardinality :db.cardinality/many}
   :item/archived?       {}
   :output/display?      {}

   :person/email         {:db/unique :db.unique/identity}
   :person/name          {}
   :person/phone         {}
   :person/website       {}
   :person/summary       {}
   :person/location      {}
   :person/job-title     {}
   :person/links         {:db/cardinality :db.cardinality/many}

   :org/id               {}
   :org/name             {}
   :org/short-name       {}
   :org/type             {}
   :org/location         {}
   :org/url              {}
   :org/logo             {}
   :org/image            {}

   :history/id           {}
   :history/organization {:db/valueType :db.type/ref}
   :history/type         {}
   :history/title        {}
   :history/subtitle     {}
   :history/start-date   {}
   :history/end-date     {}
   :history/description  {}
   :history/highlights   {:db/valueType :db.type/ref
                          :db/isComponent true
                          :db/cardinality :db.cardinality/many}
   :history/location     {}
   :history/skills       {:db/cardinality :db.cardinality/many}
   :history/gpa          {}
   :history/grades       {:db/cardinality :db.cardinality/many}
   :history/image        {}
   :history/platform     {}
   :history/website      {}
   :history/verification-url {}
   :highlight/text       {}

   :skill/id             {}
   :skill/name           {:db/unique :db.unique/identity}
   :skill/category       {}
   :skill/kind           {}
   :skill/group          {}
   :skill/level          {}
   :skill/years          {}
   :skill/value          {}
   :skill/packages       {}
   :skill/projects       {}
   :skill/url            {}
   :skill/description    {}

   :project/name         {}
   :project/description  {}
   :project/url          {}
   :project/start-date   {}
   :project/end-date     {}
   :project/highlights   {}
   :project/links        {}
   :project/skills       {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}

   :document/name        {}
   :document/url         {}
   :document/type        {}
   :document/date        {}
   :document/citekey     {:db/unique :db.unique/identity}
   :document/doi         {}
   :document/venue       {}
   :document/authors     {:db/cardinality :db.cardinality/many}
   :document/bibtex      {}
   :document/csl-json    {}

   :hobby/name           {}
   :hobby/description    {}

   :cv/id                {:db/unique :db.unique/identity}
   :cv/title             {}
   :cv/person            {:db/valueType :db.type/ref}
   :cv/history           {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}
   :cv/skills            {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}
   :cv/projects          {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}
   :cv/documents         {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}
   :cv/hobbies           {:db/cardinality :db.cardinality/many
                          :db/valueType   :db.type/ref}
   :cv/include           {}
   :cv/exclude           {}
   :cv/rules             {}
   :cv/overrides         {}
   :cv/order             {}
   :cv/section-order     {}
   :cv/sections          {}
   :cv/skill-categories  {}
   :cv/hero              {}
   :cv/embedding         {}
   :cv/media             {}
   :cv/style             {}
   :cv/theme             {}
   :cv/layout            {}
   :cv/font              {}
   :cv/summary-override  {}

   :snapshot/id          {:db/unique :db.unique/identity}
   :snapshot/parent      {}
   :snapshot/label       {}
   :snapshot/created-at  {}
   :snapshot/schema-version {}})

(defn- pad-two
  "Zero-pad integers < 10 to two digits."
  [n]
  (if (< n 10) (str "0" n) (str n)))

(def ^:private date-iso-gen
  "Generator for ISO partial dates YYYY-MM or YYYY-MM-DD."
  (gen/let [y (gen/choose 1985 2026)
            m (gen/choose 1 12)
            d (gen/one-of [(gen/return nil) (gen/choose 1 28)])]
    (if d
      (str y "-" (pad-two m) "-" (pad-two d))
      (str y "-" (pad-two m)))))

(def DateISO
  "ISO date string matching YYYY, YYYY-MM, or YYYY-MM-DD."
  [:and
   {:gen/gen date-iso-gen}
   :string
   [:re #"^\d{4}(-\d{2}(-\d{2})?)?$"]])

(def ^:private TagColl
  [:or [:set :keyword] [:vector :keyword]])

(def ^:private NonEmptyStr
  [:string {:min 1 :max 160}])

(def ^:private http-url-re
  #"^[Hh][Tt][Tt][Pp][Ss]?://\S+$")

(def HttpUrl
  "Malli schema for absolute HTTP(S) links safe to expose in renderers."
  [:and
   {:error/message "Expected an absolute HTTP(S) URL"}
   :string
   [:re http-url-re]])

(def ProjectLink
  "Malli schema for a labeled project hyperlink."
  [:map
   [:link/label {:optional true} NonEmptyStr]
   [:link/url HttpUrl]])

(defn safe-http-url?
  "Return true when value is a non-blank absolute HTTP(S) URL string."
  [v]
  (and (string? v)
       (boolean (re-matches http-url-re (str/trim v)))))

(defn normalize-http-url
  "Trim a URL, defaulting schemeless input to HTTPS and rejecting other schemes."
  [s]
  (let [value (str/trim (str (or s "")))
        candidate (cond
                    (str/blank? value) nil
                    (re-find #"(?i)^https?://" value) value
                    (str/starts-with? value "//") (str "https:" value)
                    (re-find #"^[A-Za-z][A-Za-z0-9+.-]*:" value) nil
                    :else (str "https://" value))]
    (when (safe-http-url? candidate) candidate)))

(def Person
  "Malli schema for the CV owner profile."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:person/name NonEmptyStr]
   [:person/email NonEmptyStr]
   [:person/phone {:optional true} :string]
   [:person/website {:optional true} :string]
   [:person/summary {:optional true} :string]
   [:person/location {:optional true} :string]
   [:person/links {:optional true} [:vector :string]]])

(def Organization
  "Malli schema for a company, university, lab, or community."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:output/display? {:optional true} :boolean]
   [:org/name NonEmptyStr]
   [:org/type [:enum :company :school :lab :community]]
   [:org/location {:optional true} :string]
   [:org/url {:optional true} :string]])

(def HistoryHighlight
  "Malli schema for a composed highlight entry inside HistoryItem."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:highlight/text NonEmptyStr]
   [:output/display? {:optional true} :boolean]])

(def HistoryItem
  "Malli schema for work, education, or volunteer timeline entries."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:history/type [:enum :work :education :volunteer]]
   [:history/title NonEmptyStr]
   [:history/subtitle {:optional true} :string]
   [:history/organization {:optional true} [:or :uuid Organization]]
   [:history/start-date DateISO]
   [:history/end-date {:optional true} [:maybe DateISO]]
   [:history/description {:optional true} :string]
   [:history/highlights {:optional true} [:vector HistoryHighlight]]
   [:history/location {:optional true} :string]])

(def Skill
  "Malli schema for a technical or domain skill."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:skill/name NonEmptyStr]
   [:skill/category {:optional true} :string]
   [:skill/level {:optional true} :string]
   [:skill/description {:optional true} :string]])

(def Project
  "Malli schema for a software, research, or coursework project."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:project/name NonEmptyStr]
   [:project/description {:optional true} :string]
   [:project/url {:optional true} HttpUrl]
   [:project/start-date {:optional true} DateISO]
   [:project/end-date {:optional true} [:maybe DateISO]]
   [:project/highlights {:optional true}
    [:vector [:or :string HistoryHighlight]]]
   [:project/links {:optional true} [:vector [:or HttpUrl ProjectLink]]]
   [:project/skills {:optional true} [:vector [:or :uuid :string Skill]]]])

(def Document
  "Malli schema for a publication, diploma, reference, or talk."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:document/name NonEmptyStr]
   [:document/url {:optional true} :string]
   [:document/type [:enum :publication :reference :diploma :talk]]
   [:document/date {:optional true} DateISO]
   [:document/citekey {:optional true} :string]
   [:document/doi {:optional true} :string]
   [:document/venue {:optional true} :string]
   [:document/authors {:optional true} [:vector :string]]
   [:document/bibtex {:optional true} :string]
   [:document/csl-json {:optional true} :map]])

(def Hobby
  "Malli schema for an interest or hobby."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:item/tags {:optional true} TagColl]
   [:item/archived? {:optional true} :boolean]
   [:output/display? {:optional true} :boolean]
   [:hobby/name NonEmptyStr]
   [:hobby/description {:optional true} :string]])

(def CVStyle
  "Malli schema for CV visual theme, layout, and font family strings."
  [:map
   [:theme :keyword]
   [:layout :keyword]
   [:title-order {:optional true}
    [:enum :institution-first :position-first]]
   [:font [:map
           [:heading NonEmptyStr]
           [:body NonEmptyStr]
           [:mono NonEmptyStr]]]])

(def CVRules
  "Malli schema for declarative CV fact filtering and budget rules."
  [:map
   [:tags-any {:optional true} TagColl]
   [:tags-all {:optional true} TagColl]
   [:include-types {:optional true} TagColl]
   [:exclude-types {:optional true} TagColl]
   [:after-date {:optional true} DateISO]
   [:before-date {:optional true} DateISO]
   [:max-items {:optional true} [:map-of :keyword pos-int?]]])

(def CVConfig
  "Malli schema for a multi-CV solver target configuration."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:cv/id [:or :keyword :uuid]]
   [:cv/title NonEmptyStr]
   [:cv/person {:optional true} [:or :uuid Person]]
   [:cv/include {:optional true} [:set :uuid]]
   [:cv/exclude {:optional true} [:set :uuid]]
   [:cv/rules {:optional true} CVRules]
   [:cv/overrides {:optional true} [:map-of :uuid :map]]
   [:cv/order {:optional true} [:map-of :keyword [:vector :uuid]]]
   [:cv/section-order [:vector :keyword]]
   [:cv/style CVStyle]
   [:cv/summary-override {:optional true} :string]])

(def CVSection
  "Malli schema for a resolved section inside CanonicalCV."
  [:map
   [:section/id :keyword]
   [:section/items [:vector :map]]])

(def CanonicalCV
  "Open Malli IR schema for a resolved, renderer-ready CV."
  [:map
   [:cv/id [:or :keyword :uuid]]
   [:cv/title NonEmptyStr]
   [:cv/schema-version pos-int?]
   [:cv/style CVStyle]
   [:cv/person Person]
   [:cv/sections [:vector CVSection]]])

(defn valid?
  "Return true when value conforms to the given Malli schema."
  [schema value]
  (m/validate schema value))

(defn explain-human
  "Return humanized Malli validation errors, or nil when valid."
  [schema value]
  (some-> (m/explain schema value) me/humanize))

(defn validate
  "Validate value against schema, returning :schema/valid? result map."
  [schema value]
  (if-let [errors (explain-human schema value)]
    {:schema/valid? false :schema/errors errors}
    {:schema/valid? true :schema/value value}))

(defn displayable?
  "Return true unless :output/display? is explicitly false."
  [x]
  (not (false? (:output/display? x))))

(defn normalize-highlight
  "Normalize a string or map highlight into a HistoryHighlight map."
  [x]
  (if (map? x)
    (let [disp (if (contains? x :output/display?)
                 (boolean (:output/display? x))
                 true)]
      (cond-> (assoc x :output/display? disp)
        (nil? (:item/uuid x)) (assoc :item/uuid (random-uuid))
        (nil? (:highlight/text x)) (assoc :highlight/text "")))
    {:item/uuid (random-uuid)
     :highlight/text (str x)
     :output/display? true}))

(defn normalize-highlights
  "Normalize a collection of string or map highlights into a vector."
  [hs]
  (if (or (sequential? hs) (set? hs))
    (mapv normalize-highlight hs)
    []))

(defn normalize-project-link
  "Normalize a URL string or link map without discarding invalid boundary input."
  [x]
  (let [link (if (map? x) x {:link/url x})
        url (str/trim (str (or (:link/url link) "")))
        label (str/trim (str (or (:link/label link) url)))]
    (cond-> {:link/url url}
      (not (str/blank? label)) (assoc :link/label label))))

(defn normalize-project
  "Normalize ordered project highlights and additional links at I/O boundaries."
  [project]
  (cond-> project
    (contains? project :project/highlights)
    (update :project/highlights normalize-highlights)
    (contains? project :project/links)
    (update :project/links #(mapv normalize-project-link %))))

(defn project-links
  "Return distinct safe project links, including the legacy primary URL."
  [project]
  (let [primary (when (safe-http-url? (:project/url project))
                  {:link/label "Project" :link/url (:project/url project)})]
    (->> (cons primary (:project/links project))
         (keep identity)
         (map normalize-project-link)
         (filter #(safe-http-url? (:link/url %)))
         (reduce (fn [links link]
                   (if (some #(= (:link/url link) (:link/url %)) links)
                     links
                     (conj links link)))
                 [])
         vec)))

(defn visible-highlights
  "Return vector of displayable highlight strings from a HistoryItem or Project."
  [item]
  (->> (or (:history/highlights item) (:project/highlights item))
       (filter displayable?)
       (mapv #(or (:highlight/text %) (str %)))
       (remove str/blank?)
       vec))

(defn resolve-title-order
  "Resolve :title-order from CanonicalCV style and optional opts map."
  [canonical opts]
  (or (:title-order opts)
      (get-in opts [:cv/style :title-order])
      (get-in canonical [:cv/style :title-order])
      :institution-first))

(defn history-heading
  "Return {:primary ... :subtitle ...} for a HistoryItem per title-order."
  [item title-order]
  (let [org (:history/organization item)
        org-name (when (and (map? org) (not (str/blank? (:org/name org))))
                   (:org/name org))
        pos-title (str (or (:history/title item) ""))
        loc (or (:history/location item)
                (when (map? org) (:org/location org)))
        inst? (and (not= :position-first title-order) org-name)
        parts (if inst?
                [pos-title (:history/subtitle item) loc]
                [org-name (:history/subtitle item) loc])
        sub (str/join " · " (remove str/blank? parts))]
    {:primary (if inst? org-name pos-title)
     :subtitle (when-not (str/blank? sub) sub)}))
