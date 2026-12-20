(ns easy-cv.core.db
  "Pure DataScript fact store, Datalog queries, and snapshot versioning."
  (:require [clojure.walk :as walk]
            [datascript.core :as d]
            [easy-cv.core.schema :as schema]))

(def ^:private ref-attrs
  "DataScript attributes whose :db/valueType is :db.type/ref."
  #{:history/organization :project/skills :cv/person :cv/history
    :cv/skills :cv/projects :cv/documents :cv/hobbies})

(defn- as-db
  "Return immutable DataScript DB value from either a DB or conn."
  [db-or-conn]
  (if (d/conn? db-or-conn) @db-or-conn db-or-conn))

(defn- uuid->lookup-ref
  "Convert raw UUIDs to DataScript [:item/uuid uuid] lookup refs."
  [v]
  (cond
    (uuid? v) [:item/uuid v]
    (sequential? v) (mapv #(if (uuid? %) [:item/uuid %] %) v)
    :else v))

(defn- strip-db-ids
  "Recursively remove :db/id keys from pulled entity and component maps."
  [form]
  (walk/postwalk #(if (map? %) (dissoc % :db/id) %) form))

(defn- normalize-highlight-field
  "Coerce :history/highlights entries into component maps or lookup refs."
  [v]
  (if (or (sequential? v) (set? v))
    (mapv (fn [x]
            (cond
              (uuid? x) [:item/uuid x]
              (and (vector? x) (= :item/uuid (first x))) x
              :else (schema/normalize-highlight x)))
          v)
    v))

(defn- normalize-fact-map
  "Normalize ref-typed UUIDs and composed highlights for DataScript tx."
  [fact]
  (if (map? fact)
    (reduce-kv (fn [acc k v]
                 (assoc acc k (cond
                                (= :history/highlights k)
                                (normalize-highlight-field v)
                                (contains? ref-attrs k)
                                (uuid->lookup-ref v)
                                :else v)))
               {}
               fact)
    fact))

(defn create-db
  "Create an immutable DataScript DB value, optionally seeded with facts."
  ([] (d/empty-db schema/ds-schema))
  ([facts]
   (d/db-with (create-db) (mapv normalize-fact-map facts))))

(defn empty-conn
  "Create a mutable DataScript connection initialized with ds-schema."
  []
  (d/create-conn schema/ds-schema))

(defn transact-facts
  "Purely apply facts to an immutable DataScript db, returning new db."
  [db facts]
  (d/db-with (as-db db) (mapv normalize-fact-map facts)))

(defn retract-entity
  "Purely retract an entity by :item/uuid, lookup-ref, or eid from db."
  [db id-or-ref]
  (let [dval (as-db db)
        ref (cond
              (uuid? id-or-ref) [:item/uuid id-or-ref]
              (vector? id-or-ref) id-or-ref
              (number? id-or-ref) id-or-ref
              :else [:item/uuid id-or-ref])]
    (if (d/entity dval ref)
      (d/db-with dval [[:db.fn/retractEntity ref]])
      dval)))

(defn capture-snapshot
  "Capture an immutable, serializable snapshot map from a DataScript db."
  ([db] (capture-snapshot db {}))
  ([db {:snapshot/keys [id parent label created-at]}]
   (let [snap-db (d/serializable (as-db db))]
     (cond-> {:snapshot/id (or id (random-uuid))
              :snapshot/schema-version schema/schema-version
              :snapshot/db snap-db}
       parent (assoc :snapshot/parent parent)
       label (assoc :snapshot/label label)
       created-at (assoc :snapshot/created-at created-at)))))

(defn migrate-snapshot
  "Apply additive migrations when loading a snapshot from older versions."
  [snap-db from-version to-version]
  (if (< (or from-version 1) to-version)
    snap-db
    snap-db))

(defn restore-snapshot
  "Restore an immutable DataScript db value from a captured snapshot."
  [snapshot]
  (let [from-v (:snapshot/schema-version snapshot)
        payload (or (:snapshot/db snapshot) snapshot)
        migrated (migrate-snapshot payload from-v schema/schema-version)]
    (d/from-serializable migrated)))

(defn all-facts
  "Query all top-level entities with :item/uuid from db as clean maps."
  [db]
  (->> (d/q '[:find [(pull ?e [*]) ...]
              :where [?e :item/uuid _]]
            (as-db db))
       (mapv strip-db-ids)
       (remove :highlight/text)
       (sort-by (comp str :item/uuid))
       vec))

(def ^:private type-marker-attr
  "Fallback defining attribute per canonical entity type."
  {:person :person/email
   :org :org/name
   :history :history/title
   :skill :skill/name
   :project :project/name
   :document :document/name
   :hobby :hobby/name
   :cv/config :cv/id})

(defn- matches-fact-type?
  "Return true when pulled entity matches requested item-type."
  [fact item-type]
  (or (= item-type (:item/type fact))
      (= item-type (:history/type fact))
      (= item-type (:document/type fact))
      (when-let [attr (get type-marker-attr item-type)]
        (contains? fact attr))))

(defn facts-by-type
  "Query facts matching item-type (e.g. :history, :work, :skill, :cv/config)."
  [db item-type]
  (->> (all-facts db)
       (filterv #(matches-fact-type? % item-type))))

(defn list-cv-configs
  "Query all CVConfig entities sorted deterministically by :cv/id."
  [db]
  (->> (d/q '[:find [(pull ?e [*]) ...]
              :where [?e :cv/id _]]
            (as-db db))
       (mapv #(dissoc % :db/id))
       (sort-by (comp str :cv/id))
       vec))

(defn all-entities
  "Query all facts plus CVConfig entities without duplicating UUID items."
  [db]
  (vec (concat (all-facts db)
               (remove :item/uuid (list-cv-configs db)))))

(defn- portable-ref
  "Resolve a pulled reference against db and return stable portable data."
  [db v]
  (cond
    (uuid? v) v
    (and (vector? v) (= :item/uuid (first v))) (second v)
    (map? v)
    (or (:item/uuid v)
        (:cv/id v)
        (when (int? (:db/id v))
          (let [pulled (d/pull db '[*] (:db/id v))]
            (or (:item/uuid pulled)
                (:cv/id pulled)
                (strip-db-ids pulled))))
        (strip-db-ids v))
    :else v))

(defn- portable-entity
  "Strip database ids and replace entity references with portable values."
  [db entity]
  (reduce-kv
   (fn [acc k v]
     (assoc acc k
            (if (contains? ref-attrs k)
              (if (and (sequential? v)
                       (not (and (vector? v) (= :item/uuid (first v)))))
                (mapv #(portable-ref db %) v)
                (portable-ref db v))
              (strip-db-ids v))))
   {}
   (dissoc entity :db/id)))

(defn- portable-rank
  "Return dependency order so lookup refs exist before they are referenced."
  [entity]
  (cond
    (:cv/id entity) 3
    (or (:person/email entity) (:org/name entity)) 0
    (:skill/name entity) 1
    :else 2))

(defn archive-entities
  "Return all archive entities as portable data suitable for EDN persistence."
  [db]
  (let [dval (as-db db)
        facts (d/q '[:find [(pull ?e [*]) ...]
                     :where [?e :item/uuid _]]
                   dval)
        entities (concat (remove :highlight/text facts)
                         (remove :item/uuid (list-cv-configs dval)))]
    (->> entities
         (sort-by (fn [e]
                    [(portable-rank e) (str (or (:item/uuid e) (:cv/id e)))]))
         (mapv #(portable-entity dval %)))))

(defn find-cv-config
  "Lookup a CVConfig entity by :cv/id or :item/uuid, returning nil if absent."
  [db cv-id]
  (let [dval (as-db db)
        by-id (d/pull dval '[*] [:cv/id cv-id])
        found (if (some? (:cv/id by-id))
                by-id
                (when (uuid? cv-id)
                  (d/pull dval '[*] [:item/uuid cv-id])))]
    (when (some? (:cv/id found))
      (dissoc found :db/id))))
