(ns easy-cv.ui.views-core-test
  "Re-frame slice isolation, solver workflow, and cv-blocks render tests."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [datascript.core :as d]
            [day8.re-frame.test :as rf-test]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as cv-gen]
            [easy-cv.core.honeysql :as honeysql]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as core-solver]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.components.navigation :as nav]
            [easy-cv.ui.core :as ui-core]
            [easy-cv.ui.views.archive :as archive]
            [easy-cv.ui.views.solver :as solver]
            [easy-cv.ui.views.solver-editor :as solver-ed]
            [easy-cv.ui.views.solver-targets :as solver-targets]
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

(defn- find-by-testid
  "Find first Hiccup element vector having matching :data-testid."
  [node tid]
  (cond
    (and (vector? node) (map? (second node))
         (= tid (:data-testid (second node)))) node
    (vector? node) (some #(find-by-testid % tid) (rest node))
    (seq? node) (some #(find-by-testid % tid) node)))

(defn- seed-solver!
  "Reset DataScript conn and load tier archive with solver initialized."
  [tier]
  (reset-test-conn!)
  (rf/dispatch [::archive/init])
  (rf/dispatch [::solver/init])
  (rf/dispatch [::archive/load-tier-archive tier]))

(deftest solver-grouping-and-type-nav-test
  (testing "Facts group by semantic kind and quick-nav filters cleanly"
    (rf-test/run-test-sync
     (seed-solver! :senior)
     (let [items @(rf/subscribe [::solver/candidate-items])
           grps (solver/group-by-kind items)
           cnts (solver/type-counts items)]
       (is (= (count items) (:count (first cnts))))
       (is (= (count items) (reduce + 0 (map (comp count :items) grps))))
       (rf/dispatch [::solver/set-active-type :skill])
       (is (= :skill @(rf/subscribe [::solver/active-type])))
       (let [tree (expand-hiccup [solver/view])]
         (is (some? (find-by-testid tree "solver-type-nav")))
         (is (some? (find-by-testid tree "solver-type-pill-skill")))
         (is (some? (find-by-testid tree "solver-group-skill")))
         (is (nil? (find-by-testid tree "solver-group-work"))))))))

(deftest solver-bounded-display-and-show-more-test
  (testing "Max visible nodes defaults to 12 and supports Show More (+12)"
    (rf-test/run-test-sync
     (seed-solver! :senior)
     (let [items @(rf/subscribe [::solver/candidate-items])]
       (is (> (count items) 12))
       (is (= 12 @(rf/subscribe [::solver/max-visible-nodes])))
       (let [tree (expand-hiccup [solver/view])
             banner (find-by-testid tree "solver-count-banner")]
         (is (some? (find-by-testid tree "solver-show-more-btn")))
         (is (some? (find-by-testid tree "solver-max-nodes-select")))
         (is (= (str "Showing 12 of " (count items)) (nth banner 2))))
       (rf/dispatch [::solver/show-more-nodes])
       (is (= 24 @(rf/subscribe [::solver/max-visible-nodes])))
       (rf/dispatch [::solver/set-max-visible-nodes 48])
       (is (= 48 @(rf/subscribe [::solver/max-visible-nodes])))
       (rf/dispatch [::solver/set-max-visible-nodes 5])
       (is (= 5 @(rf/subscribe [::solver/max-visible-nodes])))))))

(defn- synthetic-item
  "Create minimal synthetic candidate item for property-based tests."
  [idx k]
  (let [u (random-uuid)]
    (case k
      :work {:item/uuid u :history/type :work :history/title (str "Job " idx)}
      :project {:item/uuid u :project/name (str "Proj " idx)}
      {:item/uuid u :skill/name (str "Skill " idx)})))

(defspec solver-max-visible-nodes-cap-invariant 30
  (prop/for-all
   [n (gen/choose 0 35)
    max-n (gen/choose 1 30)
    type-k (gen/elements [:all :work :skill :project])]
   (let [kinds [:work :skill :project]
         items (mapv #(synthetic-item % (nth kinds (mod % 3))) (range n))
         res (solver/visible-fact-slice items type-k max-n)
         grp-cnt (reduce + 0 (map (comp count :items) (:groups res)))]
     (and (<= (:visible-count res) max-n)
          (<= (:visible-count res) (:filtered-count res))
          (= (:visible-count res) (count (:visible-items res)))
          (= (:visible-count res) grp-cnt)))))

(defn- editor-data
  "Parse current solver node editor EDN text into a Clojure map."
  []
  (:data (solver-ed/parse-node-edn
          (:text @(rf/subscribe [::solver/node-editor])))))

(defn- has-db-id?
  "True if any nested map inside form contains :db/id."
  [form]
  (cond
    (map? form) (or (contains? form :db/id)
                    (boolean (some has-db-id? (vals form))))
    (coll? form) (boolean (some has-db-id? form))
    :else false))

(deftest solver-node-editor-edn-and-highlights-test
  (testing "Node editor handles EDN validation, children, and display toggles"
    (is (false? (:ok? (solver-ed/parse-node-edn "{"))))
    (is (false? (:ok? (solver-ed/parse-node-edn "[1 2]"))))
    (is (false? (:ok? (solver-ed/parse-node-edn "{:output/display? 1}"))))
    (is (false? (:ok? (solver-ed/parse-node-edn "{:history/highlights [1]}"))))
    (rf-test/run-test-sync
     (seed-solver! :junior)
     (let [w (first (filter #(= :work (solver/item-kind %))
                            @(rf/subscribe [::solver/candidate-items])))]
       (rf/dispatch [::solver/open-node-editor (:item/uuid w)])
       (let [ed @(rf/subscribe [::solver/node-editor])
             parsed (edn/read-string (:text ed))
             tree (expand-hiccup [solver/view])]
         (is (:open? ed))
         (is (not (has-db-id? parsed)))
         (is (some? (find-by-testid tree "solver-node-editor")))
         (is (some? (find-by-testid tree "solver-apply-override-btn")))
         (is (some? (find-by-testid tree "solver-save-fact-btn")))
         (is (some? (find-by-testid tree "solver-toggle-item-display-btn")))
         (rf/dispatch [::solver/toggle-node-display])
         (is (false? (:output/display? (editor-data))))
         (when (seq (:history/highlights parsed))
           (rf/dispatch [::solver/toggle-highlight-display 0])
           (is (false? (:output/display?
                        (first (:history/highlights (editor-data)))))))
         (rf/dispatch [::solver/close-node-editor])
         (is (false? (:open? @(rf/subscribe [::solver/node-editor])))))))))

(defn- solved-work-items
  "Extract :work section items from solved CanonicalCV."
  [cv-id]
  (->> (:cv/sections (core-solver/solve-cv @fx-ds/conn cv-id))
       (filter #(= :work (:section/id %)))
       first
       :section/items))

(deftest solver-override-vs-archive-save-test
  (testing "Override isolates to active CV; Save Archive mutates DataScript"
    (rf-test/run-test-sync
     (seed-solver! :junior)
     (let [first-id @(rf/subscribe [::solver/active-cv-id])
           w (first (filter #(= :work (solver/item-kind %))
                            @(rf/subscribe [::solver/candidate-items])))
           uid (:item/uuid w)]
       (rf/dispatch [::solver/set-new-cv-title "Tailored CV"])
       (rf/dispatch [::solver/create-cv-target])
       (rf/dispatch [::solver/open-node-editor uid])
       (let [d (editor-data)
             hl-off (assoc d :history/title "CV2 Role" :output/display? true
                           :history/highlights
                           [{:item/uuid (random-uuid)
                             :highlight/text "Hidden bullet"
                             :output/display? false}])]
         (rf/dispatch [::solver/set-node-editor-text
                       (solver-ed/pretty-edn hl-off)])
         (rf/dispatch [::solver/save-node-override])
         (is (= "CV2 Role"
                (get-in (db/find-cv-config @fx-ds/conn :tailored-cv)
                        [:cv/overrides uid :history/title])))
         (is (nil? (get-in (db/find-cv-config @fx-ds/conn first-id)
                           [:cv/overrides uid])))
         (let [w2 (first (filter #(= uid (:item/uuid %))
                                 (solved-work-items :tailored-cv)))
               w1 (first (filter #(= uid (:item/uuid %))
                                 (solved-work-items first-id)))]
           (is (= "CV2 Role" (:history/title w2)))
           (is (empty? (:history/highlights w2)))
           (is (not= "CV2 Role" (:history/title w1))))
         (rf/dispatch [::solver/set-node-editor-text
                       (solver-ed/pretty-edn
                        (assoc d :history/title "Archived Role"
                               :output/display? true
                               :history/highlights
                               [{:highlight/text "Shipped v2"
                                 :output/display? false}]))])
         (rf/dispatch [::solver/save-node-archive])
         (let [ent (d/entity @fx-ds/conn [:item/uuid uid])
               pulled (solver-ed/pull-node-with-children @fx-ds/conn nil uid)]
           (is (= "Archived Role" (:history/title ent)))
           (is (false? (:output/display?
                        (first (:history/highlights pulled)))))))))))

(deftest solver-node-archive-tx-children-test
  (testing "Pull and archive tx round-trip highlights and project skills"
    (let [conn (d/create-conn schema/ds-schema)
          p-uid (random-uuid)
          s-uid (random-uuid)]
      (d/transact! conn [{:item/uuid s-uid :skill/name "Clojure"}
                         {:item/uuid p-uid :project/name "Solver"
                          :project/skills [[:item/uuid s-uid]]
                          :output/display? true}])
      (let [pulled (solver-ed/pull-node-with-children @conn nil p-uid)
            edited (assoc pulled :project/name "Solver v2"
                          :project/skills [{:item/uuid s-uid
                                            :skill/name "ClojureScript"}])
            tx (solver-ed/build-archive-tx @conn p-uid edited)]
        (is (= "Clojure" (get-in pulled [:project/skills 0 :skill/name])))
        (d/transact! conn tx)
        (let [after (solver-ed/pull-node-with-children @conn nil p-uid)]
          (is (= "Solver v2" (:project/name after)))
          (is (= "ClojureScript"
                 (get-in after [:project/skills 0 :skill/name]))))))))

(defspec node-edn-roundtrip-and-display-toggle-invariant 25
  (prop/for-all
   [title (gen/not-empty gen/string-alphanumeric)
    disp? gen/boolean
    hls (gen/vector (gen/tuple (gen/not-empty gen/string-alphanumeric)
                               gen/boolean) 1 5)]
   (let [m {:item/uuid (random-uuid) :history/type :work :history/title title
            :output/display? disp?
            :history/highlights (mapv (fn [[t b]] {:highlight/text t
                                                   :output/display? b}) hls)}
         parsed (:data (solver-ed/parse-node-edn (solver-ed/pretty-edn m)))
         flipped (solver-ed/toggle-item-display-in-map parsed)
         hl-flipped (solver-ed/toggle-hl-display-in-map parsed 0)]
     (and (= m parsed)
          (= (not disp?) (:output/display? flipped))
          (= disp? (:output/display? hl-flipped))
          (= (not (second (first hls)))
             (:output/display? (first (:history/highlights hl-flipped))))))))

(defn- two-person-tx
  "Build sample two-person tx vector from entity UUID map."
  [{:keys [pa pb sa sb pr-a pr-b w-a w-b]} st]
  [{:item/uuid pa :item/type :person :person/name "Alice"}
   {:item/uuid pb :item/type :person :person/name "Bob"}
   {:item/uuid sa :skill/name "Clojure"}
   {:item/uuid sb :skill/name "Rust"}
   {:item/uuid pr-a :project/name "AliceProj" :project/skills [[:item/uuid sa]]}
   {:item/uuid pr-b :project/name "BobProj" :project/skills [[:item/uuid sb]]}
   {:item/uuid w-a :history/type :work :history/title "AliceWork"}
   {:item/uuid w-b :history/type :work :history/title "BobWork"}
   {:item/uuid (random-uuid) :cv/id :alice-cv :cv/title "Alice CV"
    :cv/person [:item/uuid pa] :cv/include #{w-a pr-a}
    :cv/section-order [:work :projects :skills] :cv/style st}
   {:item/uuid (random-uuid) :cv/id :bob-cv :cv/title "Bob CV"
    :cv/person [:item/uuid pb] :cv/include #{w-b pr-b}
    :cv/section-order [:work :projects :skills] :cv/style st}])

(defn- two-person-db
  "Create DataScript db with two independent Persons and owned children."
  []
  (let [ids {:pa (random-uuid) :pb (random-uuid) :sa (random-uuid)
             :sb (random-uuid) :pr-a (random-uuid) :pr-b (random-uuid)
             :w-a (random-uuid) :w-b (random-uuid)}
        st {:theme :modern-minimal :layout :single-column
            :font {:heading "A" :body "B" :mono "C"}}]
    (assoc ids :conn (d/create-conn schema/ds-schema)
           :tx (two-person-tx ids st))))

(defn- assert-node-formats!
  "Verify format-node and parse-node round-trip EDN, JSON, and YAML."
  [node]
  (doseq [fmt [:edn :json :yaml]]
    (let [parsed (solver-ed/parse-node fmt (solver-ed/format-node node fmt)
                                       node)]
      (is (:ok? parsed) (str "Failed fmt " fmt))
      (is (= "AliceWork" (get-in parsed [:data :history/title]))))))

(deftest solver-multiformat-editor-and-root-filter-test
  (testing "Node editor supports EDN/JSON/YAML & filters children by Person"
    (let [{:keys [pa pb sa pr-a w-a conn tx]} (two-person-db)]
      (d/transact! conn tx)
      (let [ds @conn
            cand (db/all-facts ds)
            opts (solver-targets/root-node-options ds)
            kids #(set (map :item/uuid (solver-targets/children-for-root-node
                                        ds cand (str %))))]
        (assert-node-formats! (solver-ed/pull-node-with-children ds nil w-a))
        (is (= [:person :person] (map :node/kind (take 2 opts))))
        (is (= #{w-a pr-a sa} (kids pa)))
        (is (empty? (set/intersection (kids pa) (kids pb))))
        (is (= (count cand)
               (count (solver-targets/children-for-root-node ds cand nil))))))))

(defn- find-hiccup
  "Find first Hiccup element matching predicate `(pred node)`."
  [node pred]
  (cond
    (and (vector? node) (pred node)) node
    (vector? node) (some #(find-hiccup % pred) (rest node))
    (seq? node) (some #(find-hiccup % pred) node)
    :else nil))

(deftest mwg-ui-primitives-and-contracts-test
  (testing "common primitives: label 1/2-arg, button type, tabs, page-header, table/code a11y"
    (let [lbl1 (common/label "Email")
          lbl2 (common/label {:for "email-id" :class "mt-2"} "Email")
          btn (common/button {} "Save")
          btn-sub (common/button {:type "submit"} "Submit")
          hdr1 (common/page-header "Archive")
          hdr2 (common/page-header {:as :h2} "Subpage")
          help (common/help-button {:href "https://example.com" :title "Docs"})
          pre (common/pre-block {:content "(+ 1 2)"})
          tbl-c (common/table-container {} [:table])
          th-el (common/th {} "Name")
          tabs-tree (expand-hiccup
                     [common/tabs
                      {:tabs [{:id :a :label "Alpha" :on-close identity}
                              {:id :b :label "Beta"}]
                       :active-tab-id :a
                       :on-change identity
                       :on-add identity}])]
      (is (= :label (first lbl1)))
      (is (= "email-id" (get-in lbl2 [1 :for])))
      (is (re-find #"mt-2" (get-in lbl2 [1 :class])))
      (is (= "button" (get-in btn [1 :type])))
      (is (= "submit" (get-in btn-sub [1 :type])))
      (is (contains-hiccup-tag? hdr1 :h1))
      (is (contains-hiccup-tag? hdr2 :h2))
      (is (re-find #"new tab" (get-in help [1 :aria-label])))
      (is (= 0 (get-in pre [1 :tab-index])))
      (is (= "region" (get-in pre [1 :role])))
      (is (contains-hiccup-tag? pre :code))
      (is (= 0 (get-in tbl-c [1 :tab-index])))
      (is (= "region" (get-in tbl-c [1 :role])))
      (is (= "col" (get-in th-el [1 :scope])))
      (is (some? (find-hiccup tabs-tree #(= "tablist" (get-in % [1 :role])))))
      (is (some? (find-hiccup tabs-tree #(and (= :button (first %))
                                              (= "tab" (get-in % [1 :role]))
                                              (= 0 (get-in % [1 :tab-index]))))))
      (is (some? (find-hiccup tabs-tree #(= "Close Alpha" (get-in % [1 :aria-label])))))
      (is (some? (find-hiccup tabs-tree #(= "Add tab" (get-in % [1 :aria-label]))))))))

(deftest mwg-navigation-layout-shell-cv-and-code-colors-test
  (testing "navigation native <dialog>, <header>, ul/li, layout split-pane, cv-blocks, code-colors, shell"
    (rf-test/run-test-sync
     (let [bar (expand-hiccup [nav/top-bar {:active-route :archive}])
           dlg (find-hiccup bar #(= :dialog (first %)))
           close-btn (find-by-testid bar "close-drawer-btn")
           split (expand-hiccup [layout/split-view {:left-label "Edit" :right-label "View"}
                                 [:div "L"] [:div "R"]])
           tab-l (find-by-testid split "split-view-tab-left")
           panel-l (find-hiccup split #(= "tabpanel" (get-in % [1 :role])))
           ta-tree (expand-hiccup
                    [code-colors/highlighted-textarea
                     {:id "ed-1" :aria-label "Code" :aria-describedby "hint-1"
                      :aria-invalid true :autoCorrect "off" :autoCapitalize "none"
                      :value "a\nb"}])
           ta (find-hiccup ta-tree #(= :textarea (first %)))
           gutter (code-colors/line-gutter "a\nb" nil)
           cv (cv-gen/generate-cv :junior {:seed 3})
           prev-def (cv-blocks/cv-preview cv)
           prev-dark (cv-blocks/cv-preview (assoc-in cv [:cv/style :design] :zenburn-cv)
                                           {:heading-tag :h1})
           shell (expand-hiccup [ui-core/root-view])]
       (is (= :header (first bar)))
       (is (re-find #"min-h-14" (get-in bar [1 :class])))
       (is (some? dlg))
       (is (= "mobile-nav-drawer" (get-in dlg [1 :id])))
       (is (= "Navigation" (get-in dlg [1 :aria-label])))
       (is (nil? (get-in dlg [1 :role])))
       (is (nil? (get-in dlg [1 :aria-modal])))
       (is (true? (get-in close-btn [1 :auto-focus])))
       (is (contains-hiccup-tag? bar :ul))
       (is (contains-hiccup-tag? bar :li))
       (is (= 0 (get-in tab-l [1 :tab-index])))
       (is (= (get-in tab-l [1 :id]) (get-in panel-l [1 :aria-labelledby])))
       (is (re-find #"scroll-pt-14" (get-in panel-l [1 :class])))
       (is (= "ed-1" (get-in ta [1 :id])))
       (is (= "Code" (get-in ta [1 :aria-label])))
       (is (= "hint-1" (get-in ta [1 :aria-describedby])))
       (is (true? (get-in ta [1 :aria-invalid])))
       (is (= "off" (get-in ta [1 :autoCorrect])))
       (is (= "none" (get-in ta [1 :autoCapitalize])))
       (is (= "true" (get-in gutter [1 :aria-hidden])))
       (is (re-find #"@container" (get-in prev-def [1 :class])))
       (is (= "only light" (get-in prev-def [1 :style :colorScheme])))
       (is (= "only dark" (get-in prev-dark [1 :style :colorScheme])))
       (is (contains-hiccup-tag? prev-dark :h1))
       (is (not (contains-hiccup-tag? prev-def :h1)))
       (is (some? (find-hiccup shell #(= "#main-content" (get-in % [1 :href])))))
       (is (some? (find-hiccup shell #(= "main-content" (get-in % [1 :id])))))
       (is (some? (find-hiccup shell #(= "app-live-region" (get-in % [1 :id])))))))))
