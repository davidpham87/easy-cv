(ns easy-cv.core.schema
  "DataScript fact schema and Malli boundary contracts for Easy CV."
  (:require [malli.core :as m]
            [malli.error :as me]))

(def schema-version
  "Current canonical CV and snapshot schema version."
  1)

(def ds-schema
  "Accreted DataScript schema preserving all wiki/docs/schema.md keys."
  {:item/uuid            {:db/unique :db.unique/identity}
   :item/type            {}
   :item/tags            {:db/cardinality :db.cardinality/many}
   :item/archived?       {}

   :person/email         {:db/unique :db.unique/identity}
   :person/name          {}
   :person/phone         {}
   :person/website       {}
   :person/summary       {}
   :person/location      {}
   :person/links         {:db/cardinality :db.cardinality/many}

   :org/name             {}
   :org/type             {}
   :org/location         {}
   :org/url              {}

   :history/organization {:db/valueType :db.type/ref}
   :history/type         {}
   :history/title        {}
   :history/subtitle     {}
   :history/start-date   {}
   :history/end-date     {}
   :history/description  {}
   :history/highlights   {:db/cardinality :db.cardinality/many}
   :history/location     {}

   :skill/name           {:db/unique :db.unique/identity}
   :skill/category       {}
   :skill/level          {}
   :skill/description    {}

   :project/name         {}
   :project/description  {}
   :project/url          {}
   :project/start-date   {}
   :project/end-date     {}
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

(def DateISO
  "ISO date string matching YYYY, YYYY-MM, or YYYY-MM-DD."
  [:and
   :string
   [:re #"^\d{4}(-\d{2}(-\d{2})?)?$"]])

(def ^:private TagColl
  [:or [:set :keyword] [:vector :keyword]])

(def ^:private NonEmptyStr
  [:string {:min 1 :max 160}])

(def ^:private base-attribute-specs
  "Leaf attribute-first Malli specs keyed by namespaced domain attribute."
  {:item/uuid            :uuid
   :item/type            [:enum :person :org :history :skill :project
                          :document :hobby :cv/config]
   :item/tags            TagColl
   :item/archived?       :boolean

   :person/name          NonEmptyStr
   :person/email         NonEmptyStr
   :person/phone         :string
   :person/website       :string
   :person/summary       :string
   :person/location      :string
   :person/links         [:vector :string]

   :org/name             NonEmptyStr
   :org/type             [:enum :company :school :lab :community]
   :org/location         :string
   :org/url              :string

   :history/type         [:enum :work :education :volunteer]
   :history/title        NonEmptyStr
   :history/subtitle     :string
   :history/start-date   DateISO
   :history/end-date     DateISO
   :history/description  :string
   :history/highlights   [:vector :string]
   :history/location     :string

   :skill/name           NonEmptyStr
   :skill/category       :string
   :skill/level          :string
   :skill/description    :string

   :project/name         NonEmptyStr
   :project/description  :string
   :project/url          :string
   :project/start-date   DateISO
   :project/end-date     DateISO

   :document/name        NonEmptyStr
   :document/url         :string
   :document/type        [:enum :publication :reference :diploma :talk]
   :document/date        DateISO
   :document/citekey     :string
   :document/doi         :string
   :document/venue       :string
   :document/authors     [:vector :string]
   :document/bibtex      :string
   :document/csl-json    :map

   :hobby/name           NonEmptyStr
   :hobby/description    :string

   :cv/id                [:or :keyword :uuid]
   :cv/title             NonEmptyStr
   :cv/schema-version    pos-int?
   :cv/include           [:set :uuid]
   :cv/exclude           [:set :uuid]
   :cv/overrides         [:map-of :uuid :map]
   :cv/order             [:map-of :keyword [:vector :uuid]]
   :cv/section-order     [:vector :keyword]
   :cv/summary-override  :string

   :section/id           :keyword
   :section/items        [:vector :map]})

(defn- entity-map-schema
  "Assemble an open Malli :map schema from reg using required/optional attr keys."
  [reg {:keys [req opt]}]
  (into [:map]
        (concat
         (map (fn [k] [k (get reg k)]) req)
         (map (fn [k] [k {:optional true} (get reg k)]) opt))))

(def CVStyle
  "Malli schema for CV visual theme, layout, and font family strings."
  [:map
   [:theme :keyword]
   [:layout :keyword]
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

(def Person
  "Malli schema for the CV owner profile."
  (entity-map-schema
   base-attribute-specs
   {:req [:person/name :person/email]
    :opt [:item/uuid :item/tags :item/archived?
          :person/phone :person/website :person/summary
          :person/location :person/links]}))

(def Organization
  "Malli schema for a company, university, lab, or community."
  (entity-map-schema
   base-attribute-specs
   {:req [:org/name :org/type]
    :opt [:item/uuid :org/location :org/url]}))

(def Skill
  "Malli schema for a technical or domain skill."
  (entity-map-schema
   base-attribute-specs
   {:req [:skill/name]
    :opt [:item/uuid :item/tags :item/archived?
          :skill/category :skill/level :skill/description]}))

(def CVSection
  "Malli schema for a resolved section inside CanonicalCV."
  (entity-map-schema
   base-attribute-specs
   {:req [:section/id :section/items]}))

(def attribute-registry
  "Canonical attribute-first Malli registry for all Easy CV namespaced attributes."
  (assoc base-attribute-specs
         :history/organization [:or :uuid Organization]
         :project/skills       [:vector [:or :uuid :string Skill]]
         :cv/person            [:or :uuid Person]
         :cv/rules             CVRules
         :cv/style             CVStyle
         :cv/sections          [:vector CVSection]))

(def HistoryItem
  "Malli schema for work, education, or volunteer timeline entries."
  (entity-map-schema
   attribute-registry
   {:req [:history/type :history/title :history/start-date]
    :opt [:item/uuid :item/tags :item/archived?
          :history/subtitle :history/organization
          :history/end-date :history/description
          :history/highlights :history/location]}))

(def Project
  "Malli schema for a software, research, or coursework project."
  (entity-map-schema
   attribute-registry
   {:req [:project/name]
    :opt [:item/uuid :item/tags :item/archived?
          :project/description :project/url
          :project/start-date :project/end-date
          :project/skills]}))

(def Document
  "Malli schema for a publication, diploma, reference, or talk."
  (entity-map-schema
   attribute-registry
   {:req [:document/name :document/type]
    :opt [:item/uuid :item/tags :item/archived?
          :document/url :document/date :document/citekey
          :document/doi :document/venue :document/authors
          :document/bibtex :document/csl-json]}))

(def Hobby
  "Malli schema for an interest or hobby."
  (entity-map-schema
   attribute-registry
   {:req [:hobby/name]
    :opt [:item/uuid :item/tags :item/archived?
          :hobby/description]}))

(def CVConfig
  "Malli schema for a multi-CV solver target configuration."
  (entity-map-schema
   attribute-registry
   {:req [:cv/id :cv/title :cv/section-order :cv/style]
    :opt [:item/uuid :cv/person :cv/include :cv/exclude
          :cv/rules :cv/overrides :cv/order :cv/summary-override]}))

(def CanonicalCV
  "Open Malli IR schema for a resolved, renderer-ready CV."
  [:map
   [:cv/id (:cv/id attribute-registry)]
   [:cv/title (:cv/title attribute-registry)]
   [:cv/schema-version (:cv/schema-version attribute-registry)]
   [:cv/style CVStyle]
   [:cv/person Person]
   [:cv/sections (:cv/sections attribute-registry)]])

(def entity-schemas
  "Map from :item/type keyword to its canonical entity Malli schema."
  {:person Person
   :org Organization
   :history HistoryItem
   :skill Skill
   :project Project
   :document Document
   :hobby Hobby
   :cv/config CVConfig})

(defn infer-entity-schema
  "Infer the canonical Malli schema for a fact or CV map by :item/type or marker."
  [m]
  (when (map? m)
    (or (when (contains? m :cv/sections) CanonicalCV)
        (get entity-schemas (:item/type m))
        (cond
          (contains? m :cv/id) CVConfig
          (or (contains? m :person/email) (contains? m :person/name)) Person
          (contains? m :org/name) Organization
          (or (contains? m :history/title) (contains? m :history/type)) HistoryItem
          (contains? m :skill/name) Skill
          (contains? m :project/name) Project
          (or (contains? m :document/name) (contains? m :document/type)) Document
          (contains? m :hobby/name) Hobby))))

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
