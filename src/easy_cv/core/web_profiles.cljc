(ns easy-cv.core.web-profiles
  "Deterministic web-CV inspired multi-role career profile archives."
  (:require [easy-cv.core.schema :as schema]
            [easy-cv.core.web-profiles-data :as core-data]
            [easy-cv.core.web-profiles-extra :as extra-data]
            [malli.core :as m]))

(def web-tiers
  "Supported web-inspired multi-role career profile tiers."
  [:academic-prof
   :staff-multi-role
   :research-director
   :civil-engineer
   :investment-banker
   :aerospace-engineer])

(def web-tier-labels
  "Human-readable display labels for each web profile tier."
  {:academic-prof      "Academic Professor (Multi-Rank Tenure)"
   :staff-multi-role   "Staff Software Engineer (Multi-Role)"
   :research-director  "Research Director (AI Lab)"
   :civil-engineer     "Senior Structural Engineer (PE)"
   :investment-banker  "Investment Banking VP (Industrials M&A)"
   :aerospace-engineer "Principal Propulsion Architect (Aerospace)"})

(defn web-profile-tier?
  "Return true when k is a recognized web profile tier keyword."
  [k]
  (boolean (some #{k} web-tiers)))

(def ^:private tier-codes
  {:academic-prof 1
   :staff-multi-role 2
   :research-director 3
   :civil-engineer 4
   :investment-banker 5
   :aerospace-engineer 6})

(def ^:private all-profile-specs
  (merge core-data/core-profile-specs extra-data/extra-profile-specs))

(def ^:private HighlightEntry
  [:map
   [:item/uuid :uuid]
   [:highlight/text [:string {:min 1 :max 160}]]
   [:output/display? :boolean]])

(defn- norm-seed
  "Normalize seed into a non-negative integer bounded to 31 bits."
  [seed]
  (let [n (int (or seed 42))
        m 2147483647]
    (mod (+ (mod n m) m) m)))

(defn- hex-pad
  "Format non-negative integer n as zero-padded lowercase hex of width."
  [n width]
  (let [raw #?(:clj (Long/toHexString (long n))
               :cljs (.toString (int n) 16))
        padded (str "000000000000" raw)]
    (subs padded (- (count padded) width))))

(defn- det-uuid
  "Build deterministic UUID from seed, tier code, and integer slot."
  [seed tier-code slot]
  (let [s-hex (hex-pad (norm-seed seed) 8)
        t-hex (hex-pad tier-code 4)
        i-hex (hex-pad slot 12)]
    (parse-uuid (str s-hex "-" t-hex "-4000-8000-" i-hex))))

(defn- build-keyed-entities
  "Hydrate a keyed map of specs into [key->entity vec-of-entities]."
  [seed tc base-slot item-type spec-map]
  (let [entries (map-indexed
                 (fn [idx [k m]]
                   [k (assoc m
                             :item/uuid (det-uuid seed tc (+ base-slot idx))
                             :item/type item-type
                             :output/display? true)])
                 spec-map)]
    [(into {} entries) (mapv second entries)]))

(defn- build-highlights
  "Convert highlight strings into composed HistoryHighlight maps."
  [seed tc item-idx texts]
  (vec
   (map-indexed
    (fn [j txt]
      {:item/uuid (det-uuid seed tc (+ 3000 (* item-idx 20) j))
       :highlight/text txt
       :output/display? true})
    texts)))

(defn- build-history
  "Hydrate history specs with org UUID refs and composed highlights."
  [seed tc org-map specs]
  (vec
   (map-indexed
    (fn [idx {:keys [org highlights] :as h}]
      (let [uid (det-uuid seed tc (+ 300 idx))
            org-id (:item/uuid (get org-map org))]
        (-> (dissoc h :org :highlights)
            (assoc :item/uuid uid :item/type :history
                   :output/display? true :history/organization org-id
                   :history/highlights (build-highlights
                                        seed tc idx highlights)))))
    specs)))

(defn- build-projects
  "Hydrate project specs with resolved skill UUID refs."
  [seed tc skill-map specs]
  (vec
   (map-indexed
    (fn [idx {:keys [skills] :as p}]
      (-> (dissoc p :skills)
          (assoc :item/uuid (det-uuid seed tc (+ 400 idx))
                 :item/type :project
                 :output/display? true
                 :project/skills
                 (mapv #(:item/uuid (get skill-map %)) skills))))
    specs)))

(defn- build-simple-vec
  "Hydrate vector of homogeneous entity specs with UUID and display?."
  [seed tc base-slot item-type specs]
  (vec
   (map-indexed
    (fn [idx m]
      (assoc m
             :item/uuid (det-uuid seed tc (+ base-slot idx))
             :item/type item-type
             :output/display? true))
    specs)))

(defn- build-configs
  "Hydrate CVConfig specs linked to person UUID."
  [seed tc person-id specs]
  (vec
   (map-indexed
    (fn [idx cfg]
      (merge {:item/uuid (det-uuid seed tc (+ 700 idx))
              :item/type :cv/config
              :cv/person person-id
              :cv/include #{}
              :cv/exclude #{}
              :cv/overrides {}
              :cv/order {}}
             cfg))
    specs)))

(defn- valid-history-item?
  "Validate HistoryItem against composed highlights and schema/HistoryItem."
  [item]
  (let [hls (:history/highlights item)
        as-strs (assoc item :history/highlights (mapv :highlight/text hls))]
    (and (m/validate [:vector HighlightEntry] hls)
         (or (schema/valid? schema/HistoryItem item)
             (schema/valid? schema/HistoryItem as-strs)))))

(defn- validate-archive!
  "Validate all entities in archive against Malli contracts."
  [archive]
  (doseq [[sch coll] [[schema/Person [(:archive/person archive)]]
                      [schema/Organization (:archive/orgs archive)]
                      [schema/Skill (:archive/skills archive)]
                      [schema/Project (:archive/projects archive)]
                      [schema/Document (:archive/documents archive)]
                      [schema/Hobby (:archive/hobbies archive)]
                      [schema/CVConfig (:archive/configs archive)]]
          item coll]
    (when-not (schema/valid? sch item)
      (throw (ex-info "Invalid web profile entity"
                      {:errors (schema/explain-human sch item)}))))
  (doseq [h (:archive/history archive)]
    (when-not (valid-history-item? h)
      (throw (ex-info "Invalid web profile history item"
                      {:item (:history/title h)}))))
  archive)

(defn- hydrate-archive
  "Build normalized archive map and ordered tx-data for tier and seed."
  [tier seed tc spec]
  (let [person (assoc (:person spec) :item/uuid (det-uuid seed tc 1)
                      :item/type :person :output/display? true)
        [org-map orgs] (build-keyed-entities seed tc 100 :org (:orgs spec))
        [sk-map skills] (build-keyed-entities seed tc 200 :skill
                                              (:skills spec))
        hist (build-history seed tc org-map (:history spec))
        projs (build-projects seed tc sk-map (:projects spec))
        docs (build-simple-vec seed tc 500 :document (:documents spec))
        hobbies (build-simple-vec seed tc 600 :hobby (:hobbies spec))
        cfgs (build-configs seed tc (:item/uuid person) (:configs spec))
        tx (vec (concat orgs skills [person] hist projs docs hobbies cfgs))]
    {:archive/tier tier :archive/person person :archive/orgs orgs
     :archive/history hist :archive/skills skills :archive/projects projs
     :archive/documents docs :archive/hobbies hobbies
     :archive/configs cfgs :archive/tx-data tx}))

(defn generate-web-archive
  "Deterministically build a realistic multi-role web CV archive for tier."
  ([tier] (generate-web-archive tier {}))
  ([tier {:keys [seed] :or {seed 42}}]
   (when-not (web-profile-tier? tier)
     (throw (ex-info "Unknown web profile tier" {:tier tier})))
   (validate-archive!
    (hydrate-archive tier seed (get tier-codes tier)
                     (get all-profile-specs tier)))))
