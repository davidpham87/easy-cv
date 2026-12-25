(ns easy-cv.core.web-cv-adapter
  "Deterministic, lossless adapters between Easy CV CanonicalCV/facts,
   WebCVConfig (data/cv.config.json), and WebGeneratedCV
   (data/cv.generated.json)."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-cv :as web-cv]))

(defn- slugify
  "Normalize display text into a lowercase hyphenated slug."
  [s]
  (-> (str/lower-case (str (or s "item")))
      (str/replace #"[^a-z0-9]+" "-")
      (str/replace #"^-|-$" "")))

(defn- hex-pad
  "Zero-pad non-negative integer n as lowercase hex of width chars."
  [n width]
  (let [raw #?(:clj (Long/toHexString (long n))
               :cljs (.toString (int n) 16))
        s (str "000000000000" raw)]
    (subs s (- (count s) width))))

(defn- det-uuid
  "Build a deterministic UUID in CLJ and CLJS from slot integer and key."
  [slot label]
  (let [raw (str slot ":" label)
        h (reduce (fn [acc ch]
                    (mod (+ (* acc 31)
                            #?(:clj (int ch) :cljs (.charCodeAt ch 0)))
                         2147483647))
                  17
                  raw)
        tail (mod (* h 65599) 2147483647)]
    (parse-uuid (str (hex-pad h 8) "-" (hex-pad slot 4) "-4000-8000-"
                     (hex-pad (count raw) 4) (hex-pad tail 8)))))

(defn- section-items
  "Extract items for sec-id from a CanonicalCV map."
  [canonical sec-id]
  (->> (:cv/sections canonical)
       (filter #(= sec-id (:section/id %)))
       (mapcat :section/items)
       vec))

(defn- optional-org-fields
  "Copy optional organization metadata keys from an org map."
  [org]
  (if (map? org)
    (select-keys org [:org/location :org/url :org/logo
                      :org/image :org/short-name])
    {}))

(defn- extract-org
  "Resolve or deterministically synthesize an org record and UUID."
  [item]
  (let [org (:history/organization item)
        ht (:history/type item)
        otype (if (= :education ht) "school" "company")
        org-name (if (map? org)
                   (:org/name org)
                   (or (:history/subtitle item) "Independent"))
        uid (cond
              (and (map? org) (:item/uuid org)) (:item/uuid org)
              (uuid? org) org
              :else (det-uuid 10 (str otype ":" org-name)))
        raw-type (or (when (map? org) (:org/type org)) otype)]
    [uid (merge {:item/uuid uid
                 :org/id (slugify org-name)
                 :org/name org-name
                 :org/type (web-cv/kw->str-key raw-type)}
                (optional-org-fields org))]))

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
      (seq (:item/tags item))
      (assoc :item/tags (set (map web-cv/str->kw-key (:item/tags item)))))))

(defn- history->web
  "Convert a CanonicalCV HistoryItem into [WebHistoryItem WebOrganization]."
  [item]
  (let [[org-id org] (extract-org item)
        ht (or (:history/type item) :work)
        uid (or (:item/uuid item)
                (det-uuid 20 (str (name ht) ":" (:history/title item)
                                  ":" (:history/start-date item))))
        base {:item/uuid uid
              :history/id (slugify (:history/title item))
              :history/type ht
              :history/organization org-id
              :history/title (:history/title item)
              :history/start-date (:history/start-date item)}]
    [(merge base (optional-history-fields item)) org]))

(defn- skill->web
  "Convert a CanonicalCV Skill map into a WebSkill record."
  [sk]
  (let [uid (or (:item/uuid sk) (det-uuid 30 (:skill/name sk)))]
    (cond-> {:item/uuid uid
             :skill/id (slugify (:skill/name sk))
             :skill/name (:skill/name sk)
             :skill/category (if (str/blank? (:skill/category sk))
                               "general"
                               (:skill/category sk))
             :skill/kind (or (:skill/kind sk) :expertise)
             :skill/description (or (:skill/description sk)
                                    (str "Experience with "
                                         (:skill/name sk) "."))}
      (:skill/level sk) (assoc :skill/level (:skill/level sk))
      (seq (:item/tags sk))
      (assoc :item/tags (set (map web-cv/str->kw-key (:item/tags sk)))))))

(defn- default-sections
  "Build deterministic WebSectionMeta entries for website sections."
  []
  [{:item/uuid (det-uuid 40 "experience") :section/id "experience"
    :section/eyebrow "Career" :section/title "Professional Experience"
    :section/nav-label "Experience"}
   {:item/uuid (det-uuid 40 "education") :section/id "education"
    :section/eyebrow "Foundation" :section/title "Education"
    :section/nav-label "Education"}
   {:item/uuid (det-uuid 40 "skills") :section/id "skills"
    :section/eyebrow "What I Bring" :section/title "Skills & Expertise"
    :section/nav-label "Skills"}
   {:item/uuid (det-uuid 40 "embedding-map") :section/id "embedding-map"
    :section/eyebrow "Semantic view"
    :section/title "Career in embedding space"
    :section/nav-label "3D map"}
   {:item/uuid (det-uuid 40 "contact") :section/id "contact"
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

(def ^:private web-person-keys
  [:item/uuid :person/name :person/job-title :person/email :person/phone
   :person/website :person/summary :person/location :person/links])

(defn- normalize-cv-id
  "Preserve UUID :cv/id or convert keyword/other id to string."
  [id]
  (if (uuid? id) id (web-cv/kw->str-key id)))

(defn- infer-link-meta
  "Infer {:label :url :icon} from a plain URL string."
  [url]
  (let [low (str/lower-case url)]
    (cond
      (str/includes? low "github.com") {:label "GitHub" :url url :icon "github"}
      (str/includes? low "linkedin.com")
      {:label "LinkedIn" :url url :icon "linkedin"}
      (or (str/includes? low "twitter.com")
          (re-find #"^https?://([^/]+\.)?x\.com(/|$)" low))
      {:label "Twitter" :url url :icon "twitter"}
      (str/starts-with? low "mailto:") {:label "Email" :url url :icon "mail"}
      :else {:label "Website" :url url :icon "globe"})))

(defn- normalize-person-links
  "Normalize :person/links entries to structured PersonLink maps."
  [person]
  (if (seq (:person/links person))
    (update person :person/links
            (fn [links]
              (mapv #(if (map? %) % (infer-link-meta (str %)))
                    (remove #(or (nil? %) (and (string? %) (str/blank? %)))
                            links))))
    person))

(defn- default-skill-categories
  "Build WebSkillCategory metadata map for all non-blank categories."
  [skills]
  (into {}
        (for [cat (->> skills (map :skill/category) (remove str/blank?) distinct)
              :let [label (-> (str/replace cat "-" " ") str/capitalize)]]
          [(keyword cat) {:skill-category/title label
                          :skill-category/subheader nil}])))

(defn- assemble-web-config
  "Assemble WebCVConfig map from prepared canonical parts."
  [canonical {:keys [theme media embedding]} pairs skills]
  (let [cats (default-skill-categories skills)
        secs (default-sections)
        person (-> (:cv/person canonical)
                   (select-keys web-person-keys)
                   normalize-person-links)]
    (cond-> {:cv/id (normalize-cv-id (:cv/id canonical))
             :cv/title (:cv/title canonical)
             :cv/schema-version web-cv/web-schema-version
             :cv/style (web-style-from-canonical (:cv/style canonical) theme)
             :cv/person person
             :cv/organizations (dedup-orgs (map second pairs))
             :cv/history (mapv first pairs)
             :cv/skills skills
             :cv/sections secs
             :cv/section-order (mapv :section/id secs)
             :cv/embedding (or embedding web-cv/default-embedding-config)}
      (seq cats) (assoc :cv/skill-categories cats)
      (seq media) (assoc :cv/media (vec media)))))

(defn canonical->web-config
  "Deterministically encode CanonicalCV into a WebCVConfig map."
  ([canonical] (canonical->web-config canonical {}))
  ([canonical opts]
   (let [merged (merge {:theme "gemini"} opts)
         raw-hist (mapcat #(section-items canonical %)
                          [:work :education :volunteer])
         pairs (mapv history->web raw-hist)
         skills (mapv skill->web (section-items canonical :skills))]
     (assemble-web-config canonical merged pairs skills))))

(defn- web-link->str
  "Normalize PersonLink map or URL string into a plain string URL."
  [link]
  (if (map? link) (:url link) (str link)))

(defn- web-person->fact
  "Losslessly convert WebPerson into an Easy CV DataScript :person fact."
  [p]
  (let [uid (or (:item/uuid p) (det-uuid 1 (:person/email p)))]
    (cond-> (merge p {:item/uuid uid :item/type :person :output/display? true})
      (seq (:person/links p))
      (assoc :person/links (mapv web-link->str (:person/links p))
             :web/person-links (:person/links p)))))

(defn- web-org->fact
  "Losslessly convert WebOrganization into a DataScript :org fact."
  [o]
  (let [ot (keyword (web-cv/kw->str-key (:org/type o)))
        safe-ot (if (#{:company :school :lab :community} ot) ot :company)]
    (merge o {:item/type :org :org/type safe-ot})))

(defn- normalize-hl
  "Convert highlight to HistoryHighlight; clip only when clip? is true."
  [h clip?]
  (let [raw (highlight->str h)
        text (if (and clip? (> (count raw) 160))
               (str (subs raw 0 157) "...")
               raw)]
    (schema/normalize-highlight
     (if (map? h) (assoc h :highlight/text text) text))))

(defn- web-history->fact
  "Losslessly convert WebHistoryItem into a DataScript :history fact."
  [h {:keys [clip-highlights?]}]
  (let [ht (:history/type h)
        tags (cond-> (set (map web-cv/str->kw-key (:item/tags h)))
               (= :credential ht) (conj :credential))
        hls (mapv #(normalize-hl % clip-highlights?) (:history/highlights h))]
    (cond-> (merge h {:item/type :history
                      :history/type (if (= :credential ht) :education ht)})
      (= :credential ht) (assoc :web/history-type :credential)
      (seq tags) (assoc :item/tags tags)
      (seq hls) (assoc :history/highlights hls))))

(defn- web-skill->fact
  "Losslessly convert WebSkill into a DataScript :skill fact."
  [s]
  (cond-> (merge s {:item/type :skill})
    (nil? (:skill/level s)) (dissoc :skill/level)
    (some? (:skill/level s)) (assoc :skill/level (str (:skill/level s))
                                    :web/skill-level (:skill/level s))
    (seq (:item/tags s))
    (assoc :item/tags (set (map web-cv/str->kw-key (:item/tags s))))))

(defn- web-config-fact
  "Build the DataScript :cv/config fact preserving all website settings."
  [config person-uuid]
  (let [keys-keep [:cv/id :cv/title :cv/style :cv/hero :cv/skill-categories
                   :cv/sections :cv/section-order :cv/embedding :cv/overrides
                   :cv/media]]
    (assoc (select-keys config keys-keep)
           :item/uuid (if (uuid? (:cv/id config))
                        (:cv/id config)
                        (det-uuid 50 (str (:cv/id config))))
           :item/type :cv/config
           :cv/person person-uuid)))

(defn config->facts
  "Convert WebCVConfig into lossless DataScript facts + :cv/config fact."
  ([config] (config->facts config {}))
  ([config opts]
   (let [person (web-person->fact (:cv/person config))
         orgs (mapv web-org->fact (:cv/organizations config))
         hist (mapv #(web-history->fact % opts) (:cv/history config))
         skills (mapv web-skill->fact (:cv/skills config))
         cfg-fact (web-config-fact config (:item/uuid person))]
     (vec (concat [person] orgs hist skills [cfg-fact])))))

(defn- fmt-date
  "Format ISO YYYY, YYYY-MM, or YYYY-MM-DD as website display date."
  [s]
  (when (seq s)
    (let [parts (str/split s #"-")]
      (case (count parts)
        1 (nth parts 0)
        2 (str (nth parts 1) "." (nth parts 0))
        (str (nth parts 2) "." (nth parts 1) "." (nth parts 0))))))

(defn- date-year
  "Parse leading 4-digit year integer from ISO date string."
  [s]
  (when (and (string? s) (>= (count s) 4))
    #?(:clj (Integer/parseInt (subs s 0 4))
       :cljs (js/parseInt (subs s 0 4) 10))))

(defn- work-entry-view
  "Compile one work HistoryItem into [work-xp work-desc company-entry]."
  [w org-by-id]
  (let [org (get org-by-id (:history/organization w))
        cname (:org/name org)
        rng (str/trim (str (fmt-date (:history/start-date w))
                           " - " (fmt-date (:history/end-date w))))
        gain (or (when (seq (:history/skills w))
                   (str/join ", " (:history/skills w)))
                 (:history/description w) "")]
    [{:company cname :job-dsc (:history/title w) :job-date rng
      :gain-skills gain :location (or (:history/location w)
                                      (:org/location org) "")
      :website (or (:org/url org) "")}
     {:company cname
      :html-text (mapv highlight->str (:history/highlights w))}
     [cname {:short-name (or (:org/short-name org) cname)
             :logo (:org/logo org)}]]))

(defn- build-work-views
  "Compile work history entries into [work-xp work-desc companies]."
  [work org-by-id]
  (let [entries (mapv #(work-entry-view % org-by-id) work)]
    [(mapv first entries)
     (mapv second entries)
     (into {} (map #(nth % 2)) entries)]))

(defn- formal-edu-view
  "Compile one :education HistoryItem into a formal-edu view map."
  [e org-by-id]
  (let [org (get org-by-id (:history/organization e))]
    {:degree (:history/title e)
     :description (mapv highlight->str (:history/highlights e))
     :gpa (or (:history/gpa e) (:history/description e) "")
     :grades (vec (:history/grades e))
     :graduation-date (date-year (or (:history/end-date e)
                                     (:history/start-date e)))
     :key (:org/id org)
     :location (or (:history/location e) (:org/location org) "")
     :media (or (:history/image e) (:org/image org))
     :name (:org/name org)
     :website (or (:history/website e) (:org/url org))}))

(defn- continuing-edu-view
  "Compile one :credential HistoryItem into a continuing-edu view map."
  [c org-by-id]
  (let [org (get org-by-id (:history/organization c))]
    {:description (mapv highlight->str (:history/highlights c))
     :grades (vec (:history/grades c))
     :graduation-date (date-year (or (:history/end-date c)
                                     (:history/start-date c)))
     :key (:history/id c) :name (:history/title c)
     :plateform (or (:history/platform c) (:org/name org))
     :verification-link (:history/verification-url c)
     :website (or (:history/website c) (:org/url org))}))

(defn- build-edu-views
  "Compile education and credential entries into [formal-edu continuing-edu]."
  [hist org-by-id]
  [(mapv #(formal-edu-view % org-by-id)
         (filter #(= :education (:history/type %)) hist))
   (mapv #(continuing-edu-view % org-by-id)
         (filter #(= :credential (:history/type %)) hist))])

(defn- skills-category-map
  "Build skills-data map keyed by category string."
  [config skills]
  (into {}
        (for [[k meta] (:cv/skill-categories config)
              :let [cat (web-cv/kw->str-key k)
                    items (filter #(and (= cat (:skill/category %))
                                        (= :expertise (:skill/kind %)))
                                  skills)]]
          [cat {:title (:skill-category/title meta)
                :subheader (:skill-category/subheader meta)
                :sections (mapv (fn [s]
                                  {:section (:skill/name s)
                                   :description (:skill/description s)})
                                items)}])))

(defn- build-skill-views
  "Compile skill categories, programming nodes, and competencies."
  [config]
  (let [skills (:cv/skills config)
        prog (for [s skills :when (= :programming (:skill/kind s))]
               {:name (:skill/name s) :xp (or (:skill/years s) 0)
                :value (or (:skill/value s) 0) :packages (:skill/packages s)
                :projects (:skill/projects s) :level (:skill/level s)
                :level-url (:skill/url s)})
        hard (for [s skills :when (= :competency (:skill/kind s))]
               {:subject (:skill/name s) :level (str (or (:skill/level s) 0))
                :desc (:skill/description s)
                :section (or (:skill/group s) (:skill/category s))})]
    [(skills-category-map config skills) {:nodes (vec prog)} (vec hard)]))

(defn- person-view
  "Compile WebPerson into the cv.generated.edn person map."
  [p]
  (let [names (str/split (str/trim (:person/name p)) #"\s+")]
    {:name (:person/name p) :first-name (first names)
     :last-name (str/join " " (rest names))
     :job-title (:person/job-title p) :email (:person/email p)
     :website (:person/website p) :summary (:person/summary p)
     :location (:person/location p) :links (vec (:person/links p))}))

(defn- sections-view-map
  "Compile cv/sections vector into section-id keyed view metadata map."
  [sections]
  (into {} (map (fn [s]
                  [(:section/id s)
                   {:eyebrow (:section/eyebrow s)
                    :title (:section/title s)
                    :subtitle (:section/subtitle s)
                    :nav-label (:section/nav-label s)}]))
        sections))

(defn web-config->generated-view
  "Compile WebCVConfig into WebGeneratedCV (data/cv.generated.edn)."
  [config]
  (let [org-by-id (into {} (map (juxt :item/uuid identity))
                        (:cv/organizations config))
        work (filter #(= :work (:history/type %)) (:cv/history config))
        [work-xp work-desc companies] (build-work-views work org-by-id)
        [formal cont] (build-edu-views (:cv/history config) org-by-id)
        [sdata prog hard] (build-skill-views config)]
    {:person (person-view (:cv/person config))
     :hero (or (:cv/hero config) {}) :work-xp work-xp :work-desc work-desc
     :companies companies :formal-edu formal :continuing-edu cont
     :skills-data sdata :prog-skills prog :hard-skills hard
     :sections (sections-view-map (:cv/sections config))
     :section-order (:cv/section-order config) :style (:cv/style config)
     :embedding (:cv/embedding config) :config config}))
