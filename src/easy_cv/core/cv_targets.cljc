(ns easy-cv.core.cv-targets
  "Pure builders for Person entities and default or person-linked CVConfigs."
  (:require [clojure.string :as str]
            [easy-cv.core.db :as db]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as solver]))

(defn slug->cv-id
  "Convert a human CV title string into a keyword :cv/id."
  [title]
  (let [cleaned (-> (str/lower-case (str title))
                    (str/replace #"[^a-z0-9]+" "-")
                    (str/replace #"^-|-$" ""))]
    (keyword (if (str/blank? cleaned) "default-cv" cleaned))))

(defn unique-cv-id
  "Derive a unique keyword :cv/id avoiding collisions in existing-configs."
  [existing-configs title]
  (let [taken (into #{} (keep :cv/id) existing-configs)
        base (name (slug->cv-id title))]
    (loop [n 1]
      (let [cand (keyword (if (= n 1) base (str base "-" n)))]
        (if (contains? taken cand)
          (recur (inc n))
          cand)))))

(defn next-default-title
  "Choose a readable default CV title avoiding duplicates."
  [existing-configs]
  (let [titles (into #{} (keep :cv/title) existing-configs)]
    (loop [n 1]
      (let [cand (if (= n 1) "Default CV" (str "Default CV " n))]
        (if (contains? titles cand)
          (recur (inc n))
          cand)))))

(defn- trim-opt
  [s]
  (let [v (str/trim (str (or s "")))]
    (when-not (str/blank? v) v)))

(defn build-person-entity
  "Build a DataScript-ready :person entity map with a unique email."
  [{:person/keys [name email location website phone summary] :keys [uuid]}]
  (let [uid (or uuid (random-uuid))
        pname (or (trim-opt name) "New Candidate")
        pemail (or (trim-opt email)
                   (str "candidate-" (subs (str uid) 0 8) "@example.com"))]
    (cond-> {:item/uuid uid
             :item/type :person
             :output/display? true
             :person/name pname
             :person/email pemail}
      (trim-opt location) (assoc :person/location (trim-opt location))
      (trim-opt website) (assoc :person/website (trim-opt website))
      (trim-opt phone) (assoc :person/phone (trim-opt phone))
      (trim-opt summary) (assoc :person/summary (trim-opt summary)))))

(defn build-cv-config
  "Build a DataScript-ready CVConfig map optionally linked to person-uuid."
  [{:keys [title person-uuid existing-configs uuid]}]
  (let [cfgs (or existing-configs [])
        resolved-title (or (trim-opt title) (next-default-title cfgs))
        cv-id (unique-cv-id cfgs resolved-title)]
    (cond-> {:item/uuid (or uuid (random-uuid))
             :cv/id cv-id
             :cv/title resolved-title
             :cv/include #{}
             :cv/exclude #{}
             :cv/overrides {}
             :cv/section-order solver/default-section-order
             :cv/style solver/default-style}
      person-uuid (assoc :cv/person person-uuid))))

(defn- resolve-person-for-tx
  "Return [target-uuid new-person-or-nil] from preferred uuid or ds-db."
  [ds-db preferred-uuid]
  (let [persons (db/facts-by-type ds-db :person)
        chosen (when preferred-uuid
                 (first (filter #(= preferred-uuid (:item/uuid %)) persons)))
        existing (or chosen (first persons))]
    (if existing
      [(:item/uuid existing) nil]
      (let [p (build-person-entity {})]
        [(:item/uuid p) p]))))

(defn build-default-config-tx
  "Build {:tx ... :cv/id ...} creating a fallback person only if needed."
  [ds-db {:keys [person-uuid title]}]
  (let [cfgs (db/list-cv-configs ds-db)
        [pid new-person] (resolve-person-for-tx ds-db person-uuid)
        cfg (build-cv-config {:title title
                              :person-uuid pid
                              :existing-configs cfgs})]
    {:tx (vec (keep identity [new-person cfg]))
     :cv/id (:cv/id cfg)
     :person new-person
     :config cfg}))

(defn build-new-person-cv-tx
  "Build {:tx [person cfg] :cv/id ...} for a new person and linked CV."
  [ds-db {:keys [cv-title name email location website phone summary]}]
  (let [cfgs (db/list-cv-configs ds-db)
        person (build-person-entity
                #:person{:name name :email email :location location
                         :website website :phone phone :summary summary})
        resolved-title (or (trim-opt cv-title)
                           (str (:person/name person) " CV"))
        cfg (build-cv-config {:title resolved-title
                              :person-uuid (:item/uuid person)
                              :existing-configs cfgs})]
    {:tx [person cfg]
     :cv/id (:cv/id cfg)
     :person person
     :config cfg}))

(defn parse-tags
  "Parse comma-separated tags string into a set of keywords."
  [s]
  (->> (str/split (str s) #",")
       (map (comp str/lower-case str/trim))
       (remove str/blank?)
       (map keyword)
       set))

(defn- quick-person-fact
  [uid title detail]
  (let [email? (str/includes? (str detail) "@")]
    (build-person-entity
     (cond-> {:person/name title :uuid uid}
       email? (assoc :person/email detail)
       (and (not email?) (not (str/blank? detail)))
       (assoc :person/location detail)))))

(defn- parse-project-highlights
  "Parse one project highlight per line into normalized highlight maps."
  [s]
  (->> (str/split (str (or s "")) #"\r?\n")
       (map str/trim)
       (remove str/blank?)
       schema/normalize-highlights))

(defn- quick-project-fact
  "Build a project with an optional safe URL and ordered highlights."
  [base title detail link highlights-text]
  (let [url (schema/normalize-http-url link)]
    (when (and (not (str/blank? link)) (nil? url))
      (throw (ex-info "Project URL must be a valid HTTP(S) link"
                      {:type ::invalid-project-link})))
    (cond-> (assoc base :project/name title :project/description detail)
      url (assoc :project/url url)
      (not (str/blank? highlights-text))
      (assoc :project/highlights (parse-project-highlights highlights-text)))))

(defn build-quick-fact
  "Build a schema-compatible DataScript fact map from quick-entry fields."
  [{:fact/keys [kind title detail tags-text link highlights-text]}]
  (let [uid (random-uuid)
        tags (parse-tags tags-text)
        base (cond-> {:item/uuid uid} (seq tags) (assoc :item/tags tags))]
    (case kind
      :person (merge base (quick-person-fact uid title detail))
      :skill (assoc base :skill/name title :skill/category
                    (if (str/blank? detail) "General" detail))
      :project (quick-project-fact base title detail link highlights-text)
      :hobby (assoc base :hobby/name title :hobby/description detail)
      :document (assoc base :document/name title :document/type :publication
                       :document/venue detail)
      :education (assoc base :history/type :education :history/title title
                        :history/start-date "2024-01"
                        :history/description detail)
      (assoc base :history/type :work :history/title title
             :history/start-date "2024-01" :history/description detail))))

(defn swap-section-order
  "Move sec-id one slot :up or :down inside order-vec."
  [order-vec sec-id dir]
  (let [v (vec (or (seq order-vec) solver/default-section-order))
        idx (first (keep-indexed #(when (= %2 sec-id) %1) v))
        target (when idx (if (= dir :up) (dec idx) (inc idx)))]
    (if (and idx target (<= 0 target) (< target (count v)))
      (assoc v idx (nth v target) target sec-id)
      v)))

(defn toggle-membership
  "Return updated :cv/include and :cv/exclude sets for membership change."
  [cfg item-uuid mode]
  (let [inc-s (set (:cv/include cfg))
        exc-s (set (:cv/exclude cfg))]
    (case mode
      :include {:cv/include (conj inc-s item-uuid)
                :cv/exclude (disj exc-s item-uuid)}
      :exclude {:cv/exclude (conj exc-s item-uuid)}
      :reset {:cv/include (disj inc-s item-uuid)
              :cv/exclude (disj exc-s item-uuid)})))

(defn apply-legacy-override
  "Return updated :cv/overrides map for legacy per-CV field override."
  [cfg item-uuid field text]
  (let [ov (or (:cv/overrides cfg) {})
        cur (get ov item-uuid {})
        nxt (if (str/blank? text) (dissoc cur field) (assoc cur field text))]
    {:cv/overrides (if (empty? nxt) (dissoc ov item-uuid)
                       (assoc ov item-uuid nxt))}))

(defn candidate-item?
  "True for career fact entities selectable by the solver."
  [fact]
  (boolean (or (:history/title fact) (:project/name fact) (:skill/name fact)
               (:document/name fact) (:hobby/name fact))))
