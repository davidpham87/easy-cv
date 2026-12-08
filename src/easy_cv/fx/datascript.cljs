(ns easy-cv.fx.datascript
  "Reactive DataScript connection, subscriptions, coeffects, and Re-frame effect handlers."
  (:require [datascript.core :as d]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as gen]
            [easy-cv.core.honeysql :as honeysql]
            [easy-cv.core.schema :as schema]
            [easy-cv.utils.worker :as worker]
            [re-frame.core :as rf]
            [reagent.core :as r]))

(defonce conn
  (d/create-conn schema/ds-schema))

(defonce ds-version
  (r/atom 0))

(defonce version-listener
  (d/listen! conn ::ds-version (fn [_] (swap! ds-version inc))))

(defn- uuid->ref
  [v]
  (cond
    (uuid? v) [:item/uuid v]
    (sequential? v) (mapv #(if (uuid? %) [:item/uuid %] %) v)
    :else v))

(defn- normalize-tx-item
  [item]
  (if (map? item)
    (reduce-kv (fn [acc k v]
                 (assoc acc k (if (contains? db/ref-attrs k)
                                (uuid->ref v)
                                v)))
               {}
               item)
    item))

(defn transact-fx!
  "Applies normalized transaction data to conn."
  [tx-data]
  (when (seq tx-data)
    (d/transact! conn (mapv normalize-tx-item tx-data))))

(defn restore-snapshot-fx!
  "Restores conn to an epochal snapshot value."
  [snapshot]
  (when snapshot
    (d/reset-conn! conn (db/restore-snapshot snapshot))))

(defn seed-demo-archive!
  "Seeds conn with a deterministic :student demo archive when empty."
  ([] (seed-demo-archive! {}))
  ([{:keys [tier seed size]
     :or {tier :student seed 42 size 20}}]
   (when (empty? (db/all-facts @conn))
     (let [archive (gen/generate-archive tier {:seed seed :size size})]
       (transact-fx! (:archive/tx-data archive))
       archive))))

(defn persistence-ready?
  "True when the persistence worker has reported ready in app-db."
  [app-db]
  (boolean (get-in app-db [:ui :persistence :persistence/ok])))

(defn- resolve-ref-for-persistence
  [ds-db v]
  (cond
    (uuid? v) v
    (and (map? v) (:item/uuid v)) (:item/uuid v)
    (and (map? v) (:db/id v) ds-db) (:item/uuid (d/entity ds-db (:db/id v)))
    (sequential? v) (vec (keep #(resolve-ref-for-persistence ds-db %) v))
    :else nil))

(defn- clean-entity-for-persistence
  "Strips :db/id and resolves DataScript ref maps to :item/uuid values."
  [ds-db entity]
  (reduce-kv
   (fn [acc k v]
     (cond
       (= k :db/id) acc
       (contains? db/ref-attrs k)
       (let [resolved (resolve-ref-for-persistence ds-db v)]
         (if (or (uuid? resolved) (and (sequential? resolved) (seq resolved)))
           (assoc acc k resolved)
           acc))
       :else (assoc acc k v)))
   {}
   entity))

(defn fact->persistence-payload
  "Builds a :persistence/upsert-fact RPC payload from a fact map."
  ([fact entity-type now-ms]
   (fact->persistence-payload nil fact entity-type now-ms))
  ([ds-db fact entity-type now-ms]
   (let [clean (clean-entity-for-persistence ds-db fact)]
     {:fact/uuid (:item/uuid clean)
      :fact/entity-type entity-type
      :fact/attrs-transit (worker/transit-encode clean)
      :fact/updated-at now-ms
      :fact/archived (if (:item/archived? clean) 1 0)})))

(defn cv-config->persistence-payload
  "Builds a :persistence/upsert-cv-config RPC payload from a CVConfig map."
  ([cfg now-ms]
   (cv-config->persistence-payload nil cfg now-ms))
  ([ds-db cfg now-ms]
   (let [clean (clean-entity-for-persistence ds-db cfg)]
     {:cv/uuid (:item/uuid clean)
      :cv/title (or (:cv/title clean) (str (:cv/id clean)))
      :cv/config-transit (worker/transit-encode clean)
      :cv/updated-at now-ms})))

(defn snapshot->persistence-payload
  "Builds a :persistence/save-snapshot RPC payload from a snapshot map."
  [snap]
  {:snapshot/id (:snapshot/id snap)
   :snapshot/parent-id (some-> (:snapshot/parent snap) str)
   :snapshot/label (or (:snapshot/label snap) "")
   :snapshot/schema-ver (or (:snapshot/schema-version snap) 1)
   :snapshot/db-transit (worker/transit-encode (:snapshot/db snap))
   :snapshot/created-at (:snapshot/created-at snap)})

(defn- safe-transit-decode
  [s]
  (when (string? s)
    (try
      (worker/transit-decode s)
      (catch :default _ nil))))

(defn- parse-uuid-safe
  [v]
  (cond
    (uuid? v) v
    (and (string? v) (seq v)) (try (uuid v) (catch :default _ v))
    :else nil))

(defn decode-persisted-facts
  "Decodes SQLite fact rows into DataScript fact maps."
  [rows]
  (into []
        (keep (fn [row]
                (when-let [m (safe-transit-decode (:attrs_transit row))]
                  (when (map? m) (dissoc m :db/id)))))
        rows))

(defn decode-persisted-cv-configs
  "Decodes SQLite cv_configs rows into DataScript CVConfig maps."
  [rows]
  (into []
        (keep (fn [row]
                (when-let [m (safe-transit-decode (:config_transit row))]
                  (when (map? m) (dissoc m :db/id)))))
        rows))

(defn decode-persisted-snapshots
  "Decodes SQLite snapshot rows into epochal snapshot maps."
  [rows]
  (into []
        (keep (fn [row]
                (when-let [snap-db (safe-transit-decode (:db_transit row))]
                  (let [parent-id (parse-uuid-safe (:parent_id row))]
                    (cond-> {:snapshot/id (parse-uuid-safe (:id row))
                             :snapshot/label (or (:label row) "")
                             :snapshot/schema-version (or (:schema_version row) 1)
                             :snapshot/db snap-db
                             :snapshot/created-at (:created_at row)}
                      (some? parent-id) (assoc :snapshot/parent parent-id))))))
        rows))

(defn- existing-uuids
  [ds-db items]
  (into (set (map :item/uuid (db/all-facts ds-db)))
        (keep :item/uuid)
        items))

(defn- filter-resolvable-refs
  "Drops ref-attr values whose target :item/uuid is absent from valid-uuids."
  [valid-uuids item]
  (if (map? item)
    (reduce-kv
     (fn [acc k v]
       (if (contains? db/ref-attrs k)
         (cond
           (uuid? v)
           (if (contains? valid-uuids v) (assoc acc k v) acc)
           (sequential? v)
           (let [kept (filterv #(contains? valid-uuids %) v)]
             (if (seq kept) (assoc acc k kept) acc))
           :else acc)
         (assoc acc k v)))
     {}
     item)
    item))

(defn- facts->sql-rows
  [ds-db facts now-ms]
  (mapv (fn [f]
          (let [clean (clean-entity-for-persistence ds-db f)]
            {:uuid (str (:item/uuid clean))
             :entity_type (name (ag/fact-kind clean))
             :attrs_transit (worker/transit-encode clean)
             :updated_at now-ms
             :archived (if (:item/archived? clean) 1 0)}))
        (remove :cv/id facts)))

(defn- configs->sql-rows
  [ds-db configs now-ms]
  (mapv (fn [c]
          (let [clean (clean-entity-for-persistence ds-db c)]
            {:uuid (str (:item/uuid clean))
             :title (or (:cv/title clean) (str (:cv/id clean)))
             :config_transit (worker/transit-encode clean)
             :updated_at now-ms}))
        configs))

(defn- snapshots->sql-rows
  [snapshots now-ms]
  (mapv (fn [s]
          (-> {:parent_id (some-> (:snapshot/parent s) str)
               :label (or (:snapshot/label s) "")
               :schema_version (or (:snapshot/schema-version s)
                                   honeysql/schema-version)
               :db_transit (worker/transit-encode (:snapshot/db s))
               :created_at (or (:snapshot/created-at s) now-ms)}
              (assoc (keyword "id") (str (:snapshot/id s)))))
        snapshots))

(defn build-sql-export-payload
  "Purely builds a Transit-encoded SqlExportMap from ds-db and snapshots."
  [ds-db snapshots iso-now now-ms]
  (let [facts (db/all-facts ds-db)
        configs (db/list-cv-configs ds-db)]
    (honeysql/sql-tables->json-map
     {:facts (facts->sql-rows ds-db facts now-ms)
      :cv_configs (configs->sql-rows ds-db configs now-ms)
      :snapshots (snapshots->sql-rows snapshots now-ms)}
     iso-now)))

(defn hydrate-persistence-fx!
  "Hydrates conn from persisted snapshot, facts, and CV configs.
   Resets conn to a fresh empty DB when facts/cv-configs are present without a
   snapshot so seeded demo archive facts never pollute persisted user data."
  [{:keys [facts cv-configs latest-snapshot]}]
  (let [all-items (into (vec facts) cv-configs)]
    (when (or latest-snapshot (seq all-items))
      (let [base-db (if latest-snapshot
                      (db/restore-snapshot latest-snapshot)
                      (db/create-db))
            final-db (if (seq all-items)
                       (let [valid-uuids (existing-uuids base-db all-items)
                             safe-items (mapv #(normalize-tx-item
                                                (filter-resolvable-refs valid-uuids %))
                                              all-items)]
                         (try
                           (d/db-with base-db safe-items)
                           (catch :default _
                             (reduce (fn [acc item]
                                       (try (d/db-with acc [item])
                                            (catch :default _ acc)))
                                     base-db
                                     safe-items))))
                       base-db)]
        (d/reset-conn! conn final-db)))))

(rf/reg-cofx
 :ds/db
 (fn [coeffects _]
   (assoc coeffects :ds/db @conn)))

(rf/reg-cofx
 :now-ms
 (fn [cofx _]
   (assoc cofx :now-ms (.now js/Date))))

(rf/reg-cofx
 :iso-now
 (fn [cofx _]
   (assoc cofx :iso-now (.toISOString (js/Date.)))))

(rf/reg-cofx
 :uuid
 (fn [cofx _]
   (assoc cofx :uuid (random-uuid))))

(rf/reg-sub-raw
 ::ds-version
 (fn [_ _]
   (r/reaction @ds-version)))

(rf/reg-sub
 ::db
 :<- [::ds-version]
 (fn [_ _]
   @conn))

(rf/reg-fx :ds/transact transact-fx!)
(rf/reg-fx :ds/restore-snapshot restore-snapshot-fx!)
(rf/reg-fx :ds/hydrate hydrate-persistence-fx!)
