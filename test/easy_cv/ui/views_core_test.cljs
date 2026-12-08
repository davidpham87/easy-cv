(ns easy-cv.ui.views-core-test
  "Re-frame slice isolation, solver workflow, and cv-blocks render tests."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [datascript.core :as d]
            [day8.re-frame.test :as rf-test]
            [easy-cv.core.generators :as cv-gen]
            [easy-cv.core.honeysql :as honeysql]
            [easy-cv.core.schema :as schema]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.views.archive :as archive]
            [easy-cv.ui.views.solver :as solver]
            [malli.core :as m]
            [re-frame.core :as rf]
            [re-frame.db :as rf-db]))

(defn- reset-test-conn!
  "Reset shared DataScript conn and return an empty db."
  []
  (d/reset-conn! fx-ds/conn @(d/create-conn schema/ds-schema)))

(defn- contains-hiccup-tag?
  "Recursively check whether rendered Hiccup tree contains tag keyword."
  [tree tag]
  (cond
    (vector? tree) (or (= tag (first tree))
                       (boolean (some #(contains-hiccup-tag? % tag)
                                      (rest tree))))
    (seq? tree) (boolean (some #(contains-hiccup-tag? % tag) tree))
    :else false))

(defn- seed-slices-db!
  "Register a test-only seeding event with sibling app-db slices."
  []
  (rf/reg-event-db
   ::seed-slices
   (fn [_ _]
     {:editor {:editor/mode :edn}
      :ui {:theme :light}}))
  (rf/dispatch [::seed-slices]))

(deftest archive-and-solver-slice-isolation-test
  (testing "Archive and Solver events never leak across app-db slices"
    (reset-test-conn!)
    (rf-test/run-test-sync
     (seed-slices-db!)
     (rf/dispatch [::archive/init])
     (rf/dispatch [::solver/init])
     (let [solver-before (:solver @rf-db/app-db)]
       (rf/dispatch [::archive/set-filter-type :skill])
       (rf/dispatch [::archive/set-filter-tag "clojure"])
       (rf/dispatch [::archive/set-search-text "re-frame"])
       (rf/dispatch [::archive/set-selected-tier :senior])
       (rf/dispatch [::archive/update-quick-fact :fact/title "Malli"])
       (is (= solver-before (:solver @rf-db/app-db)))
       (is (= {:editor/mode :edn} (:editor @rf-db/app-db)))
       (is (= {:theme :light} (:ui @rf-db/app-db))))
     (let [archive-before (:archive @rf-db/app-db)]
       (rf/dispatch [::solver/select-cv :custom])
       (rf/dispatch [::solver/set-new-cv-title "Staff CV"])
       (rf/dispatch [::solver/toggle-preview])
       (rf/dispatch [::solver/set-override-draft :override/text "Edited"])
       (is (= archive-before (:archive @rf-db/app-db)))
       (is (= {:editor/mode :edn} (:editor @rf-db/app-db)))
       (is (= {:theme :light} (:ui @rf-db/app-db)))))))

(deftest archive-facts-snapshots-and-sql-export-test
  (testing "Archive loads tier, adds quick fact, snapshots, and exports SQL"
    (reset-test-conn!)
    (let [downloaded (atom nil)]
      (rf-test/run-test-sync
       (rf/reg-fx :io/download-file #(reset! downloaded %))
       (rf/dispatch [::archive/init])
       (rf/dispatch [::archive/load-tier-archive :junior])
       (rf/dispatch [::archive/set-snapshot-label "Before quick fact"])
       (rf/dispatch [::archive/capture-snapshot])
       (let [snaps @(rf/subscribe [::archive/snapshots])
             snap-id (:snapshot/id (first snaps))
             cnt-before (count @(rf/subscribe [::archive/all-facts]))]
         (rf/dispatch [::archive/update-quick-fact :fact/title "Datomic"])
         (rf/dispatch [::archive/add-quick-fact])
         (is (= (inc cnt-before) (count @(rf/subscribe [::archive/all-facts]))))
         (rf/dispatch [::archive/export-sql-json])
         (is (string? (:io/content @downloaded)))
         (is (= "application/json" (:io/mime-type @downloaded)))
         (rf/dispatch [::archive/restore-snapshot snap-id])
         (is (= cnt-before (count @(rf/subscribe [::archive/all-facts])))))))))

(deftest solver-target-rules-overrides-and-order-test
  (testing "Solver toggles facts, edits overrides, and reorders sections"
    (reset-test-conn!)
    (rf-test/run-test-sync
     (rf/dispatch [::archive/init])
     (rf/dispatch [::solver/init])
     (rf/dispatch [::archive/load-tier-archive :junior])
     (let [items @(rf/subscribe [::solver/candidate-items])
           first-uid (:item/uuid (first items))
           cv-id @(rf/subscribe [::solver/active-cv-id])]
       (rf/dispatch [::solver/exclude-fact cv-id first-uid])
       (rf/dispatch [::solver/include-fact cv-id first-uid])
       (rf/dispatch [::solver/set-override cv-id first-uid
                     :history/title "Principal Consultant"])
       (rf/dispatch [::solver/move-section cv-id :education :up])
       (let [solved @(rf/subscribe [::solver/solved-cv])]
         (is (m/validate schema/CanonicalCV solved))
         (is (= :education (:section/id (first (:cv/sections solved))))))))))

(deftest cv-blocks-layouts-and-sections-render-test
  (testing "cv-preview renders single-col, two-col, sidebar, and volunteer"
    (let [base-cv (cv-gen/generate-cv :junior {:seed 7})
          vol-sec {:section/id :volunteer
                   :section/items [{:item/uuid (random-uuid)
                                    :history/type :volunteer
                                    :history/title "OSS Maintainer"
                                    :history/start-date "2023-01"}]}
          rich-cv (update base-cv :cv/sections conj vol-sec)]
      (is (= :div (first (cv-blocks/cv-preview nil))))
      (doseq [layout-k [:single-col :two-col :sidebar]]
        (let [hiccup (cv-blocks/cv-preview
                      (assoc-in rich-cv [:cv/style :layout] layout-k))]
          (is (= :article (first hiccup)))
          (is (contains-hiccup-tag? hiccup :header))
          (is (contains-hiccup-tag? hiccup :section))
          (when (not= :single-col layout-k)
            (is (contains-hiccup-tag? hiccup :aside))))))))

(defn- expand-hiccup
  "Recursively expand Reagent [fn & args] component nodes for smoke tests."
  [node]
  (cond
    (and (vector? node) (fn? (first node)))
    (expand-hiccup (apply (first node) (rest node)))
    (vector? node) (mapv expand-hiccup node)
    (seq? node) (doall (map expand-hiccup node))
    :else node))

(defn- find-select-on-change
  "Return first :on-change fn found on a :select element in Hiccup tree."
  [node]
  (cond
    (and (vector? node) (= :select (first node)) (map? (second node)))
    (:on-change (second node))
    (vector? node) (some find-select-on-change (rest node))
    (seq? node) (some find-select-on-change node)
    :else nil))

(deftest views-hiccup-render-smoke-test
  (testing "Archive and Solver views expand all child components cleanly"
    (reset-test-conn!)
    (rf-test/run-test-sync
     (rf/dispatch [::archive/init])
     (rf/dispatch [::solver/init])
     (rf/dispatch [::archive/load-tier-archive :junior])
     (rf/dispatch [::solver/toggle-preview])
     (let [arch-tree (expand-hiccup [archive/view])
           solv-tree (expand-hiccup [solver/view])
           on-chg (find-select-on-change arch-tree)]
       (is (= :div (first arch-tree)))
       (is (= :div (first solv-tree)))
       (is (contains-hiccup-tag? arch-tree :label))
       (is (contains-hiccup-tag? solv-tree :select))
       (is (fn? on-chg))
       (on-chg #js {:target #js {:value "skill"}})
       (is (= :skill @(rf/subscribe [::archive/filter-type])))))))

(defspec generated-cvs-render-and-export-cleanly 24
  (prop/for-all
   [tier (gen/elements cv-gen/tiers)
    layout-k (gen/elements [:single-col :two-col :sidebar])
    seed (gen/choose 1 500)]
   (let [cv (assoc-in (cv-gen/generate-cv tier {:seed seed})
                      [:cv/style :layout] layout-k)
         hiccup (cv-blocks/cv-preview cv)
         export-map (archive/build-sql-export-payload
                     (d/empty-db schema/ds-schema)
                     [] 1000 "2026-01-01T00:00Z")]
     (and (m/validate schema/CanonicalCV cv)
          (= :article (first hiccup))
          (honeysql/valid-export? export-map)))))

(deftest causal-snapshot-dag-and-coeffects-test
  (testing "Causal snapshot DAG branches from restored epoch and uses injected coeffects"
    (reset-test-conn!)
    (let [uuids (atom [(uuid "11111111-1111-1111-1111-111111111111")
                       (uuid "22222222-2222-2222-2222-222222222222")
                       (uuid "33333333-3333-3333-3333-333333333333")
                       (uuid "44444444-4444-4444-4444-444444444444")])
          next-uuid! #(let [u (first @uuids)] (swap! uuids rest) u)
          downloaded (atom nil)]
      (rf-test/run-test-sync
       (rf/reg-cofx :uuid (fn [c _] (assoc c :uuid (next-uuid!))))
       (rf/reg-cofx :now-ms (fn [c _] (assoc c :now-ms 1700000000000)))
       (rf/reg-cofx :iso-now (fn [c _] (assoc c :iso-now "2026-06-01T12:00:00.000Z")))
       (rf/reg-fx :io/download-file #(reset! downloaded %))
       (rf/dispatch [::archive/init])
       (rf/dispatch [::archive/set-snapshot-label "Root"])
       (rf/dispatch [::archive/capture-snapshot])
       (rf/dispatch [::archive/update-quick-fact :fact/title "Clojure"])
       (rf/dispatch [::archive/add-quick-fact])
       (rf/dispatch [::archive/set-snapshot-label "Child A"])
       (rf/dispatch [::archive/capture-snapshot])
       (let [[s1 s2] @(rf/subscribe [::archive/snapshots])]
         (is (= (uuid "11111111-1111-1111-1111-111111111111") (:snapshot/id s1)))
         (is (nil? (:snapshot/parent s1)))
         (is (= 1700000000000 (:snapshot/created-at s1)))
         (is (= (uuid "33333333-3333-3333-3333-333333333333") (:snapshot/id s2)))
         (is (= (:snapshot/id s1) (:snapshot/parent s2)))
         (is (= (:snapshot/id s2) @(rf/subscribe [::archive/current-snapshot-id])))
         ;; Restore Root S1 and capture S3 -> parent must be S1 (not S2)
         (rf/dispatch [::archive/restore-snapshot (:snapshot/id s1)])
         (is (= (:snapshot/id s1) @(rf/subscribe [::archive/current-snapshot-id])))
         (rf/dispatch [::archive/set-snapshot-label "Branch B"])
         (rf/dispatch [::archive/capture-snapshot])
         (let [s3 (last @(rf/subscribe [::archive/snapshots]))]
           (is (= (uuid "44444444-4444-4444-4444-444444444444") (:snapshot/id s3)))
           (is (= (:snapshot/id s1) (:snapshot/parent s3)))
           (is (= (:snapshot/id s3) @(rf/subscribe [::archive/current-snapshot-id]))))
         ;; Export uses deterministic :iso-now
         (rf/dispatch [::archive/export-sql-json])
         (is (re-find #"2026-06-01T12:00:00\.000Z" (:io/content @downloaded))))))))

(deftest persistence-write-sync-test
  (testing "Domain writes emit :worker/send payloads when persistence is ready"
    (reset-test-conn!)
    (let [sent (atom [])
          u-fact (uuid "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
          u-snap (uuid "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
          u-cv (uuid "cccccccc-cccc-cccc-cccc-cccccccccccc")
          uuids (atom [u-fact u-snap u-cv])
          next-uuid! #(let [u (first @uuids)] (swap! uuids rest) u)]
      (rf-test/run-test-sync
       (rf/reg-cofx :uuid (fn [c _] (assoc c :uuid (next-uuid!))))
       (rf/reg-cofx :now-ms (fn [c _] (assoc c :now-ms 1700000001234)))
       (rf/reg-fx :worker/send #(swap! sent conj %))
       (rf/reg-event-db ::mark-ready
                        (fn [db _]
                          (assoc-in db [:ui :persistence]
                                    {:persistence/ok true :storage/tier :opfs})))
       (rf/dispatch [::mark-ready])
       (rf/dispatch [::archive/init])
       (rf/dispatch [::solver/init])
       (rf/dispatch [::archive/update-quick-fact :fact/title "SQLite"])
       (rf/dispatch [::archive/add-quick-fact])
       (rf/dispatch [::archive/capture-snapshot])
       (rf/dispatch [::solver/set-new-cv-title "Staff Engineer"])
       (rf/dispatch [::solver/create-cv-target])
       (rf/dispatch [::solver/include-fact :staff-engineer u-fact])
       (is (= [:persistence/upsert-fact
               :persistence/save-snapshot
               :persistence/upsert-cv-config
               :persistence/upsert-cv-config]
              (mapv :worker/op @sent)))
       (is (= u-fact (get-in @sent [0 :worker/payload :fact/uuid])))
       (is (= 1700000001234 (get-in @sent [0 :worker/payload :fact/updated-at])))
       (is (= u-snap (get-in @sent [1 :worker/payload :snapshot/id])))
       (is (= u-cv (get-in @sent [2 :worker/payload :cv/uuid])))
       (is (= u-cv (get-in @sent [3 :worker/payload :cv/uuid])))))))
