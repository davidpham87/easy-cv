(ns easy-cv.core.web-cv-adapter
  "Pure adapters between Easy CV CanonicalCV/facts and WebCVConfig."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-cv :as web-cv]))

(defn- slugify
  "Normalize display text into a lowercase hyphenated slug."
  [s]
  (-> (str/lower-case (str (or s "item")))
      (str/replace #"[^a-z0-9]+" "-")
      (str/replace #"^-|-$" "")))

(defn- section-items
  "Extract items for sec-id from a CanonicalCV map."
  [canonical sec-id]
  (->> (:cv/sections canonical)
       (filter #(= sec-id (:section/id %)))
       (mapcat :section/items)
       vec))

(defn- extract-org
  "Resolve or synthesize an Organization record and UUID for a history item."
  [item]
  (let [org (:history/organization item)
        ht (:history/type item)
        otype (if (= :education ht) "school" "company")]
    (if (map? org)
      (let [uid (or (:item/uuid org) (random-uuid))]
        [uid (cond-> {:item/uuid uid
                      :org/id (slugify (:org/name org))
                      :org/name (:org/name org)
                      :org/type (web-cv/kw->str-key (or (:org/type org) otype))}
               (:org/location org) (assoc :org/location (:org/location org))
               (:org/url org) (assoc :org/url (:org/url org)))])
      (let [uid (if (uuid? org) org (random-uuid))]
        [uid {:item/uuid uid
              :org/id (slugify (:history/title item))
              :org/name (or (:history/subtitle item) "Independent")
              :org/type otype}]))))

(defn- highlight->str
  "Extract plain highlight text from a string or HistoryHighlight map."
  [h]
  (if (map? h) (:highlight/text h) (str h)))

(defn- optional-history-fields
  "Build optional WebHistoryItem fields from a CanonicalCV HistoryItem."
  [item]
  (let [hls (mapv highlight->str (filter schema/displayable?
                                         (:history/highlights item)))]
    (cond-> {}
      (contains? item :history/end-date)
      (assoc :history/end-date (:history/end-date item))
      (:history/description item)
      (assoc :history/description (:history/description item))
      (seq hls) (assoc :history/highlights hls)
      (:history/location item)
      (assoc :history/location (:history/location item))
      (:item/tags item)
      (assoc :item/tags (mapv web-cv/kw->str-key (:item/tags item))))))

(defn- history->web
  "Convert a CanonicalCV HistoryItem into [WebHistoryItem WebOrganization]."
  [item]
  (let [[org-id org] (extract-org item)
        base {:item/uuid (or (:item/uuid item) (random-uuid))
              :history/id (slugify (:history/title item))
              :history/type (or (:history/type item) :work)
              :history/organization org-id
              :history/title (:history/title item)
              :history/start-date (:history/start-date item)}]
    [(merge base (optional-history-fields item)) org]))

(defn- skill->web
  "Convert a CanonicalCV Skill map into a WebSkill record."
  [sk]
  (let [kw->s web-cv/kw->str-key]
    (cond-> {:item/uuid (or (:item/uuid sk) (random-uuid))
             :skill/id (slugify (:skill/name sk))
             :skill/name (:skill/name sk)
             :skill/category (or (:skill/category sk) "general")
             :skill/kind :expertise
             :skill/description (or (:skill/description sk)
                                    (str "Experience with "
                                         (:skill/name sk) "."))}
      (:skill/level sk) (assoc :skill/level (:skill/level sk))
      (:item/tags sk) (assoc :item/tags (mapv kw->s (:item/tags sk))))))

(defn- default-sections
  "Build WebSectionMeta entries matching the default website sections."
  []
  [{:item/uuid (random-uuid) :section/id "experience"
    :section/eyebrow "Career" :section/title "Professional Experience"
    :section/nav-label "Experience"}
   {:item/uuid (random-uuid) :section/id "education"
    :section/eyebrow "Foundation" :section/title "Education"
    :section/nav-label "Education"}
   {:item/uuid (random-uuid) :section/id "skills"
    :section/eyebrow "What I Bring" :section/title "Skills & Expertise"
    :section/nav-label "Skills"}
   {:item/uuid (random-uuid) :section/id "embedding-map"
    :section/eyebrow "Semantic view"
    :section/title "Career in embedding space"
    :section/nav-label "3D map"}
   {:item/uuid (random-uuid) :section/id "contact"
    :section/eyebrow "Contact" :section/title "Get in touch"
    :section/nav-label nil}])

(defn- dedup-orgs
  "Deduplicate organizations by :item/uuid preserving latest attributes."
  [orgs]
  (vec (vals (reduce (fn [acc o] (assoc acc (:item/uuid o) o)) {} orgs))))

(defn- web-style-from-canonical
  "Convert CanonicalCV style map into WebStyle map."
  [st theme]
  {:theme theme
   :layout (web-cv/kw->str-key (:layout st))
   :font (:font st)
   :available-themes web-cv/default-themes})

(defn- web-person-from-canonical
  "Select WebPerson-compatible attributes from CanonicalCV person."
  [person]
  (select-keys person [:item/uuid :person/name :person/email :person/phone
                       :person/website :person/summary :person/location
                       :person/links]))

(defn canonical->web-config
  "Encode an Easy CV CanonicalCV into a validated WebCVConfig map."
  ([canonical] (canonical->web-config canonical {}))
  ([canonical {:keys [theme media embedding] :or {theme "gemini"}}]
   (let [raw-hist (mapcat #(section-items canonical %)
                          [:work :education :volunteer])
         pairs (mapv history->web raw-hist)
         secs (default-sections)
         base {:cv/id (:cv/id canonical)
               :cv/title (:cv/title canonical)
               :cv/schema-version web-cv/web-schema-version
               :cv/style (web-style-from-canonical (:cv/style canonical) theme)
               :cv/person (web-person-from-canonical (:cv/person canonical))
               :cv/organizations (dedup-orgs (map second pairs))
               :cv/history (mapv first pairs)
               :cv/skills (mapv skill->web (section-items canonical :skills))
               :cv/sections secs
               :cv/section-order (mapv :section/id secs)
               :cv/embedding (or embedding web-cv/default-embedding-config)}]
     (cond-> base (seq media) (assoc :cv/media (vec media))))))

(defn- web-link->str
  "Normalize PersonLink map or URL string into a plain string URL."
  [link]
  (if (map? link) (:url link) (str link)))

(defn- web-person->fact
  "Convert a WebPerson map into an Easy CV schema/Person DataScript fact."
  [p]
  (cond-> {:item/uuid (or (:item/uuid p) (random-uuid))
           :item/type :person
           :output/display? true
           :person/name (:person/name p)
           :person/email (:person/email p)}
    (:person/phone p) (assoc :person/phone (:person/phone p))
    (:person/website p) (assoc :person/website (:person/website p))
    (:person/summary p) (assoc :person/summary (:person/summary p))
    (:person/location p) (assoc :person/location (:person/location p))
    (seq (:person/links p))
    (assoc :person/links (mapv web-link->str (:person/links p)))))

(defn- web-org->fact
  "Convert a WebOrganization into an Easy CV schema/Organization fact."
  [o]
  (let [ot (keyword (web-cv/kw->str-key (:org/type o)))
        safe-ot (if (#{:company :school :lab :community} ot) ot :company)]
    (cond-> {:item/uuid (:item/uuid o)
             :item/type :org
             :org/name (:org/name o)
             :org/type safe-ot}
      (:org/location o) (assoc :org/location (:org/location o))
      (:org/url o) (assoc :org/url (:org/url o)))))

(defn- clip-highlight
  "Normalize highlight text to HistoryHighlight within 160-char contract."
  [h]
  (let [raw (highlight->str h)
        text (if (> (count raw) 160) (str (subs raw 0 157) "...") raw)]
    (schema/normalize-highlight
     (if (map? h) (assoc h :highlight/text text) text))))

(defn- history-fact-opts
  "Extract optional fields and merged keyword tags for a HistoryItem fact."
  [h ht]
  (let [hls (mapv clip-highlight (:history/highlights h))
        tags (cond-> (set (map web-cv/str->kw-key (:item/tags h)))
               (= :credential ht) (conj :credential))]
    (cond-> {}
      (seq tags) (assoc :item/tags tags)
      (contains? h :history/end-date)
      (assoc :history/end-date (:history/end-date h))
      (:history/description h)
      (assoc :history/description (:history/description h))
      (:history/location h) (assoc :history/location (:history/location h))
      (seq hls) (assoc :history/highlights hls))))

(defn- web-history->fact
  "Convert a WebHistoryItem into an Easy CV schema/HistoryItem fact."
  [h]
  (let [ht (:history/type h)
        base {:item/uuid (:item/uuid h)
              :item/type :history
              :history/type (if (= :credential ht) :education ht)
              :history/title (:history/title h)
              :history/organization (:history/organization h)
              :history/start-date (:history/start-date h)}]
    (merge base (history-fact-opts h ht))))

(defn- web-skill->fact
  "Convert a WebSkill into an Easy CV schema/Skill fact."
  [s]
  (cond-> {:item/uuid (:item/uuid s)
           :item/type :skill
           :skill/name (:skill/name s)
           :skill/category (:skill/category s)
           :skill/description (:skill/description s)}
    (some? (:skill/level s)) (assoc :skill/level (str (:skill/level s)))
    (seq (:item/tags s))
    (assoc :item/tags (set (map web-cv/str->kw-key (:item/tags s))))))

(defn config->facts
  "Convert a WebCVConfig into Easy CV DataScript-compatible fact maps."
  [config]
  (let [person (web-person->fact (:cv/person config))
        orgs (mapv web-org->fact (:cv/organizations config))
        hist (mapv web-history->fact (:cv/history config))
        skills (mapv web-skill->fact (:cv/skills config))]
    (vec (concat [person] orgs hist skills))))
