(ns easy-cv.workers.persistence
  "SQLite WASM persistence worker using cljs-worker.server and zero-copy
   Transferable ArrayBuffer exports."
  (:require ["@sqlite.org/sqlite-wasm" :default sqlite3InitModule]
            [cljs-worker.server :as ws]
            [easy-cv.core.honeysql :as hsql]
            [easy-cv.utils.worker :as worker]))

(defonce ^:private db-state (atom nil))

(defn- log!
  [& args]
  (apply js/console.log "[persistence-worker]" args))

(defn- log-error!
  [& args]
  (apply js/console.error "[persistence-worker]" args))

(defn- exec-sql!
  [^js db [sql-str & params]]
  (let [opts (cond-> {"sql" sql-str}
               (seq params) (assoc "bind" (vec params)))]
    (.exec db (clj->js opts))))

(defn- query-rows!
  [^js db [sql-str & params]]
  (let [opts (cond-> {"sql"         sql-str
                      "rowMode"     "object"
                      "returnValue" "resultRows"}
               (seq params) (assoc "bind" (vec params)))
        rows (.exec db (clj->js opts))]
    (js->clj rows :keywordize-keys true)))

(defn- ensure-tables!
  [db]
  (doseq [stmt (hsql/ddl-statements)]
    (exec-sql! db stmt)))

(defn- export-sqlite-bytes!
  [{:sqlite/keys [lib db]}]
  (let [capi (.-capi ^js lib)
        p-db (.-pointer ^js db)]
    (.sqlite3_js_db_export capi p-db)))

(defn- export-sqlite-transfer!
  [state]
  (let [^js u8 (export-sqlite-bytes! state)
        buf    (.-buffer u8)]
    (ws/with-transfer {:sqlite/byte-length (.-byteLength u8)}
                      buf
                      [buf])))

(defn- export-sql-json!
  [db exported-at]
  (hsql/db->sql-export #(query-rows! db %) exported-at))

(defn- load-all!
  [db opts]
  {:facts      (query-rows! db (hsql/select-facts-query (or opts {})))
   :cv-configs (query-rows! db (hsql/select-cv-configs-query))
   :snapshots  (query-rows! db (hsql/select-snapshots-query))})

(defn- exec-ok!
  [db query]
  (exec-sql! db query)
  {:persistence/ok true})

(defn- with-db
  [f]
  (fn [payload _]
    (if-let [state @db-state]
      (f state payload)
      {:persistence/error "SQLite DB not initialized"})))

(def ^:private op-table
  {:persistence/upsert-fact
   (with-db (fn [{:sqlite/keys [db]} p]
              (exec-ok! db (hsql/upsert-fact-query p))))
   :persistence/delete-fact
   (with-db (fn [{:sqlite/keys [db]} p]
              (exec-ok! db (hsql/delete-fact-query (:fact/uuid p)))))
   :persistence/upsert-cv-config
   (with-db (fn [{:sqlite/keys [db]} p]
              (exec-ok! db (hsql/upsert-cv-config-query p))))
   :persistence/save-snapshot
   (with-db (fn [{:sqlite/keys [db]} p]
              (exec-ok! db (hsql/insert-snapshot-query p))))
   :persistence/load-all
   (with-db (fn [{:sqlite/keys [db]} p] (load-all! db p)))
   :persistence/export-sql-json
   (with-db (fn [{:sqlite/keys [db]} p]
              (export-sql-json! db (:exported-at p))))
   :persistence/export-sqlite
   (with-db (fn [state _] (export-sqlite-transfer! state)))})

(defn- request-persistent-storage!
  []
  (when (and (exists? js/navigator)
             (.-storage js/navigator)
             (fn? (.. js/navigator -storage -persist)))
    (-> (.persist (.-storage js/navigator))
        (.then #(log! "Persistent storage granted:" %))
        (.catch #(log-error! "Persistent storage request failed:"
                             (or (when % (.-message %)) %))))))

(defn- start-db!
  [^js sqlite3]
  (let [oo1   (.-oo1 sqlite3)
        opfs? (exists? (.-opfs oo1))
        db    (if opfs?
                (new (.-OpfsDb oo1) "/easy-cv.sqlite3")
                (new (.-DB oo1) "/easy-cv.sqlite3" "ct"))
        tier  (if opfs? :opfs :memory)]
    (when opfs? (request-persistent-storage!))
    (ensure-tables! db)
    (reset! db-state {:sqlite/lib sqlite3 :sqlite/db db :storage/tier tier})
    (log! "SQLite ready, tier:" (name tier)
          "version:" (.. sqlite3 -version -libVersion))
    {:storage/tier tier}))

(defn ^:export init
  "Initializes SQLite WASM via cljs-worker.server async :init gate."
  []
  (ws/serve-worker!
   {:ops           op-table
    :codec         worker/transit-codec
    :ready-op      :persistence/ready
    :init-error-op :persistence/init-error
    :init          (fn []
                     (-> (sqlite3InitModule #js {"print" log!
                                                 "printErr" log-error!})
                         (.then start-db!)))}))
