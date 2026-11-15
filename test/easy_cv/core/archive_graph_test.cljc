(ns easy-cv.core.archive-graph-test
  "Malli schema and property-based tests for easy-cv.core.archive-graph."
  (:require #?(:clj [babashka.json :as json])
            #?(:cljs [day8.re-frame.test :as rf-test])
            #?(:cljs [easy-cv.core.schema :as schema])
            #?(:cljs [easy-cv.fx.datascript :as fx-ds])
            #?(:cljs [easy-cv.ui.components.archive-graph :as ag-ui])
            #?(:cljs [easy-cv.ui.views.archive])
            #?(:cljs [re-frame.core :as rf])
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [datascript.core :as d]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.archive-graph-layout :as layout]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as gens]
            [malli.core :as m]))

(defn- sort-val
  "Extract comparable sort key matching archive-graph sort semantics."
  [f k]
  (case k
    :type (str/lower-case (name (ag/fact-kind f)))
    :date (ag/fact-date f)
    :tags-count (count (:item/tags f))
    (str/lower-case (str (ag/fact-label f)))))

(defn- monotonic-pair?
  "True when consecutive items [a b] respect sort-by and sort-dir."
  [a b sort-by sort-dir]
  (let [ka (sort-val a sort-by)
        kb (sort-val b sort-by)
        c (compare ka kb)]
    (if (= :desc sort-dir) (>= c 0) (<= c 0))))

(defspec sort-facts-preserves-items-and-orders-pbt 40
  (prop/for-all
   [archive (gens/gen-archive :junior)
    sort-by (gen/elements [:type :title :date :tags-count])
    sort-dir (gen/elements [:asc :desc])]
   (let [facts (:archive/tx-data archive)
         s1 (ag/sort-facts facts sort-by sort-dir)
         s2 (ag/sort-facts facts sort-by sort-dir)
         pairs (partition 2 1 s1)]
     (and (m/validate ag/SortBy sort-by)
          (m/validate ag/SortDir sort-dir)
          (= s1 s2)
          (= (frequencies facts) (frequencies s1))
          (every? (fn [[a b]] (monotonic-pair? a b sort-by sort-dir))
                  pairs)))))

(defspec extract-tag-facets-counts-and-order-pbt 40
  (prop/for-all
   [archive (gens/gen-archive :mid)]
   (let [facts (:archive/tx-data archive)
         facets (ag/extract-tag-facets facts)
         total-from-facets (reduce + 0 (map :count facets))
         total-raw (reduce + 0 (map #(count (ag/fact-tags %)) facts))
         order-keys (map (fn [{:keys [tag count]}] [(- count) (name tag)])
                         facets)]
     (and (every? #(m/validate ag/TagFacet %) facets)
          (= total-from-facets total-raw)
          (= order-keys (sort order-keys))))))

(defn- valid-graph-bounds?
  "True when all graph nodes stay inside 760x380 and edges are non-dangling."
  [graph]
  (let [nodes (:graph/nodes graph)
        edges (:graph/edges graph)
        nids (set (map :node/id nodes))]
    (and (m/validate ag/NetworkGraph graph)
         (every? #(and (<= 0.0 (:node/x %) 760.0)
                       (<= 0.0 (:node/y %) 380.0))
                 nodes)
         (every? #(and (contains? nids (:edge/from %))
                       (contains? nids (:edge/to %)))
                 edges))))

(defspec network-graph-layout-and-filter-invariants-pbt 30
  (prop/for-all
   [tier (gen/elements [:student :junior :mid])
    layout (gen/elements [:clustered :radial])
    fkind (gen/elements [:all :work :skill :project])]
   (let [arch (gens/generate-archive tier {:seed 31 :size 16})
         facts (:archive/tx-data arch)
         cfgs (:archive/configs arch)
         sel (:item/uuid (first facts))
         g1 (ag/archive->network-graph
             facts cfgs {:filter-kind fkind :selected-id sel :layout layout})
         g2 (ag/archive->network-graph
             facts cfgs {:filter-kind fkind :selected-id sel :layout layout})]
     (and (= g1 g2)
          (valid-graph-bounds? g1)
          (every? #(or (= :all fkind) (= fkind (:node/kind %)))
                  (:graph/nodes g1))))))

(defn- parse-json-ok?
  "Return true when s is valid non-blank JSON object text."
  [s]
  (let [parsed #?(:clj (json/read-str s)
                  :cljs (js->clj (js/JSON.parse s)))]
    (map? parsed)))

(defspec inspect-entity-formats-roundtrip-pbt 30
  (prop/for-all
   [archive (gens/gen-archive :junior)]
   (let [facts (:archive/tx-data archive)]
     (every? (fn [entity]
               (let [res (ag/inspect-entity->formats entity)
                     edn-back (edn/read-string (:edn res))]
                 (and (m/validate ag/InspectedFormats res)
                      (= (dissoc entity :db/id) edn-back)
                      (parse-json-ok? (:json res)))))
             (take 6 facts)))))

(deftest network-graph-links-and-selection-test
  (testing "Graph links person, history, org, project, skill, cfg, and tags"
    (let [arch (gens/generate-archive :junior {:seed 19 :size 15})
          facts (:archive/tx-data arch)
          cfgs (:archive/configs arch)
          sel-id (:item/uuid (:archive/person arch))
          graph (ag/archive->network-graph
                 facts cfgs {:filter-kind :all :selected-id sel-id})
          rels (set (map :edge/rel (:graph/edges graph)))
          selected (filter :node/selected? (:graph/nodes graph))]
      (is (valid-graph-bounds? graph))
      (is (= 1 (count selected)))
      (is (= (str sel-id) (:node/id (first selected))))
      (is (contains? rels :person-history))
      (is (contains? rels :at-org))
      (is (contains? rels :uses-skill))
      (is (contains? rels :cv-person))
      (is (contains? rels :shared-tag))))
  (testing "UI sort aliases :kind and :label match :type and :title"
    (let [facts (:archive/tx-data (gens/generate-archive :junior {:seed 9}))]
      (is (= (ag/sort-facts facts :type :asc)
             (ag/sort-facts facts :kind :asc)))
      (is (= (ag/sort-facts facts :title :desc)
             (ag/sort-facts facts :label :desc)))
      (is (= 18.0 (layout/node-radius :person))))))

(defspec edn-and-json-draft-roundtrip-pbt 30
  (prop/for-all
   [archive (gens/gen-archive :junior)]
   (let [store (db/create-db (:archive/tx-data archive))
         pulled (concat (db/all-facts store) (db/list-cv-configs store))
         raw-all (concat (:archive/tx-data archive) (:archive/configs archive))]
     (and
      (every? (fn [ent]
                (let [{:keys [edn json]} (ag/inspect-entity->formats ent)
                      r-edn (ag/parse-and-validate-entity :edn edn ent)
                      r-json (ag/parse-and-validate-entity :json json ent)]
                  (and (:ok? r-edn) (:ok? r-json)
                       (= (dissoc ent :db/id) (:entity r-edn))
                       (= (dissoc ent :db/id) (:entity r-json)))))
              (take 6 raw-all))
      (every? (fn [ent]
                (let [{:keys [edn json]} (ag/inspect-entity->formats ent)
                      r-edn (ag/parse-and-validate-entity :edn edn ent)
                      r-json (ag/parse-and-validate-entity :json json ent)]
                  (and (:ok? r-edn) (:ok? r-json)
                       (empty? (ag/build-entity-update-tx ent (:entity r-edn)))
                       (empty?
                        (ag/build-entity-update-tx ent (:entity r-json))))))
              (take 6 pulled))))))

(defn- mutate-skill-entity
  [skill new-name]
  (-> skill
      (assoc :skill/name new-name :item/tags #{:edited-tag})
      (dissoc :skill/level)))

(defspec build-entity-update-tx-applies-cleanly-pbt 30
  (prop/for-all
   [archive (gens/gen-archive :junior)
    suffix (gen/not-empty gen/string-alphanumeric)]
   (let [store (db/create-db (:archive/tx-data archive))
         skill (first (db/facts-by-type store :skill))
         new-name (str "Edited-" suffix)
         edited (mutate-skill-entity skill new-name)
         tx (ag/build-entity-update-tx skill edited)
         store2 (d/db-with store tx)
         after (dissoc (d/pull store2 '[*] [:item/uuid (:item/uuid skill)])
                       :db/id)]
     (and (= new-name (:skill/name after))
          (= [:edited-tag] (:item/tags after))
          (nil? (:skill/level after))))))

(defspec retract-node-cleans-db-and-graph-pbt 30
  (prop/for-all
   [archive (gens/gen-archive :junior)]
   (let [store (db/create-db (:archive/tx-data archive))
         facts0 (db/all-facts store)
         target (first (db/facts-by-type store :skill))
         tid (ag/entity-id-str target)
         cfgs0 (db/list-cv-configs store)
         tx (ag/build-retract-tx target cfgs0)
         store2 (d/db-with store tx)
         facts1 (db/all-facts store2)
         cfgs1 (db/list-cv-configs store2)
         graph (ag/archive->network-graph facts1 cfgs1 {:filter-kind :all})]
     (and (= (dec (count facts0)) (count facts1))
          (not-any? #(= tid (:node/id %)) (:graph/nodes graph))
          (valid-graph-bounds? graph)))))

(deftest parse-validate-and-update-tx-edge-cases-test
  (testing "Parse errors, Malli errors, identity restore, and ref updates"
    (let [u-org1 (random-uuid) u-org2 (random-uuid) u-work (random-uuid)
          store (db/create-db
                 [{:item/uuid u-org1 :org/name "Acme" :org/type :company}
                  {:item/uuid u-org2 :org/name "Beta" :org/type :lab}
                  {:item/uuid u-work :history/type :work :history/title "Eng"
                   :history/start-date "2022-01" :history/description "Old"
                   :history/organization u-org1}])
          work (dissoc (d/pull store '[*] [:item/uuid u-work]) :db/id)]
      (is (not (:ok? (ag/parse-and-validate-entity :edn "{:bad" work))))
      (is (not (:ok? (ag/parse-and-validate-entity :json "{bad" work))))
      (is (not (:ok? (ag/parse-and-validate-entity :edn "[1 2]" work))))
      (let [bad-s (pr-str (assoc work :history/start-date "nope"))
            bad-date (ag/parse-and-validate-entity :edn bad-s work)
            no-id-j (str "{\"history/title\":\"Staff\","
                         "\"history/type\":\"work\","
                         "\"history/start-date\":\"2023-05\"}")
            no-id (ag/parse-and-validate-entity :json no-id-j work)]
        (is (not (:ok? bad-date)))
        (is (:ok? no-id))
        (is (= u-work (get-in no-id [:entity :item/uuid]))))
      (let [edited (-> work
                       (assoc :history/title "Lead"
                              :history/organization u-org2)
                       (dissoc :history/description))
            s2 (d/db-with store (ag/build-entity-update-tx work edited))
            w2 (d/pull s2 '[*] [:item/uuid u-work])]
        (is (= "Lead" (:history/title w2)))
        (is (nil? (:history/description w2)))
        (is (= (:db/id (d/pull s2 '[:db/id] [:item/uuid u-org2]))
               (get-in w2 [:history/organization :db/id])))))))

(deftest build-retract-tx-by-id-and-ref-cleanup-test
  (testing "build-retract-tx accepts entity, UUID str, and :cv/id"
    (let [u-sk (random-uuid) u-pr (random-uuid)
          store (db/create-db
                 [{:item/uuid u-sk :skill/name "Clojure"}
                  {:item/uuid u-pr :project/name "App"
                   :project/skills [u-sk]}
                  {:item/uuid (random-uuid) :cv/id :main
                   :cv/title "Main" :cv/include #{u-sk}
                   :cv/section-order [:projects]
                   :cv/style {:theme :modern-minimal :layout :single-column
                              :font {:heading "A" :body "B" :mono "C"}}}])
          cfgs (db/list-cv-configs store)
          s2 (d/db-with store (ag/build-retract-tx (str u-sk) cfgs))
          proj (d/pull s2 '[*] [:item/uuid u-pr])
          cfg (d/pull s2 '[*] [:cv/id :main])]
      (is (nil? (:skill/name (d/pull s2 '[*] [:item/uuid u-sk]))))
      (is (empty? (:project/skills proj)))
      (is (not (contains? (:cv/include cfg) u-sk)))
      (let [s3 (d/db-with s2 (ag/build-retract-tx ":main"))]
        (is (empty? (db/list-cv-configs s3)))))))

#?(:cljs
   (defn- expand-hiccup
     [node]
     (cond
       (and (vector? node) (fn? (first node)))
       (expand-hiccup (apply (first node) (rest node)))
       (vector? node) (mapv expand-hiccup node)
       (seq? node) (doall (map expand-hiccup node))
       :else node)))

#?(:cljs
   (defn- hiccup-contains-str?
     [node target]
     (cond
       (string? node) (str/includes? node target)
       (keyword? node) (= (name node) target)
       (map? node) (some #(hiccup-contains-str? % target) (vals node))
       (coll? node) (boolean (some #(hiccup-contains-str? % target) node))
       :else false)))

#?(:cljs
   (defn- assert-inspector-ui!
     [sk facts sid]
     (let [ui-tree (expand-hiccup
                    [ag-ui/inspector-card
                     {:entity sk :format :edn :draft "{}" :status :saved}])
           tbl-tree (expand-hiccup
                     [ag-ui/facts-table
                      {:facts facts :sort-by :label :sort-dir :asc
                       :selected-id sid :id-fn ag/entity-id-str}])]
       (is (hiccup-contains-str? ui-tree "inspector-code-editor"))
       (is (hiccup-contains-str? ui-tree "inspector-save-btn"))
       (is (hiccup-contains-str? ui-tree "inspector-remove-btn"))
       (is (hiccup-contains-str? ui-tree "inspector-status"))
       (is (hiccup-contains-str? tbl-tree (str "remove-fact-" sid)))
       (is (not (hiccup-contains-str? ui-tree "shadow-sm")))
       (is (not (hiccup-contains-str? tbl-tree "shadow-sm"))))))

#?(:cljs
   (deftest archive-live-edit-and-remove-reframe-test
     (testing "Archive live inspector draft, save, reset, and remove events"
       (d/reset-conn! fx-ds/conn @(d/create-conn schema/ds-schema))
       (rf-test/run-test-sync
        (rf/dispatch [:easy-cv.ui.views.archive/init])
        (rf/dispatch [:easy-cv.ui.views.archive/load-tier-archive :junior])
        (let [facts @(rf/subscribe [:easy-cv.ui.views.archive/all-facts])
              sk (first (filter :skill/name facts))
              sid (ag/entity-id-str sk)]
          (rf/dispatch [:easy-cv.ui.views.archive/select-node sid])
          (is (= sid @(rf/subscribe [:easy-cv.ui.views.archive/selected-id])))
          (is (string?
               @(rf/subscribe [:easy-cv.ui.views.archive/inspector-draft])))
          (rf/dispatch [:easy-cv.ui.views.archive/set-inspector-draft "{:bad"])
          (is (= :error
                 @(rf/subscribe [:easy-cv.ui.views.archive/inspector-status])))
          (rf/dispatch [:easy-cv.ui.views.archive/reset-inspector])
          (is (nil?
               @(rf/subscribe [:easy-cv.ui.views.archive/inspector-status])))
          (let [new-edn (pr-str (assoc sk :skill/name "Updated-Clojure"))]
            (rf/dispatch
             [:easy-cv.ui.views.archive/set-inspector-draft new-edn])
            (is (= :dirty
                   @(rf/subscribe
                     [:easy-cv.ui.views.archive/inspector-status])))
            (rf/dispatch [:easy-cv.ui.views.archive/save-inspector])
            (is (= :saved
                   @(rf/subscribe
                     [:easy-cv.ui.views.archive/inspector-status]))))
          (assert-inspector-ui! sk facts sid)
          (rf/dispatch [:easy-cv.ui.views.archive/remove-entity sid])
          (is (nil? @(rf/subscribe [:easy-cv.ui.views.archive/selected-id])))
          (is (= (dec (count facts))
                 (count
                  @(rf/subscribe [:easy-cv.ui.views.archive/all-facts])))))))))

(defn- roundtrip-raw-ok?
  [ent]
  (let [{:keys [edn json yaml]} (ag/inspect-entity->formats ent)
        r-edn (ag/parse-and-validate-entity :edn edn ent)
        r-json (ag/parse-and-validate-entity :json json ent)
        r-yaml (ag/parse-and-validate-entity :yaml yaml ent)]
    (and (:ok? r-edn) (:ok? r-json) (:ok? r-yaml)
         (= (dissoc ent :db/id) (:entity r-edn))
         (= (dissoc ent :db/id) (:entity r-json))
         (= (dissoc ent :db/id) (:entity r-yaml)))))

(defn- roundtrip-pulled-ok?
  [ent]
  (let [{:keys [edn json yaml]} (ag/inspect-entity->formats ent)
        r-edn (ag/parse-and-validate-entity :edn edn ent)
        r-json (ag/parse-and-validate-entity :json json ent)
        r-yaml (ag/parse-and-validate-entity :yaml yaml ent)]
    (and (:ok? r-edn) (:ok? r-json) (:ok? r-yaml)
         (empty? (ag/build-entity-update-tx ent (:entity r-edn)))
         (empty? (ag/build-entity-update-tx ent (:entity r-json)))
         (empty? (ag/build-entity-update-tx ent (:entity r-yaml))))))

(defn- assert-highlights-edit!
  [store work]
  (let [hl0 (first (:history/highlights work))
        hl-new {:item/uuid (random-uuid) :highlight/text "Added bullet"
                :output/display? true}
        edited (assoc work :history/highlights
                      [(assoc hl0 :highlight/text "Updated bullet"
                              :output/display? false)
                       hl-new])
        tx (ag/build-entity-update-tx work edited)
        s2 (d/db-with store tx)
        after (d/pull s2 '[*] [:item/uuid (:item/uuid work)])
        texts (set (map :highlight/text (:history/highlights after)))]
    (is (= #{"Updated bullet" "Added bullet"} texts))
    (is (false? (:output/display?
                 (first (filter #(= (:item/uuid hl0) (:item/uuid %))
                                (:history/highlights after))))))))

(deftest web-profile-roundtrip-and-highlights-edit-test
  (testing "Web profile tiers roundtrip and highlight updates apply cleanly"
    (let [arch (gens/generate-archive :academic-prof {:seed 42})
          store (db/create-db (:archive/tx-data arch))
          raw-all (concat (:archive/tx-data arch) (:archive/configs arch))
          pulled (concat (db/all-facts store) (db/list-cv-configs store))
          work (first (filter #(and (= :work (:history/type %))
                                    (seq (:history/highlights %)))
                              (db/all-facts store)))
          raw-work (d/pull store '[*] [:item/uuid (:item/uuid work)])]
      (is (some #{:academic-prof} gens/all-tiers))
      (is (= "Academic Professor (Multi-Rank Tenure)"
             (gens/tier-label :academic-prof)))
      (is (every? roundtrip-raw-ok? raw-all))
      (is (every? roundtrip-pulled-ok? pulled))
      (is (roundtrip-pulled-ok? raw-work))
      (assert-highlights-edit! store work))))

#?(:cljs
   (deftest web-profile-archive-ui-load-test
     (testing "Archive UI loads web profiles and renders tier labels"
       (d/reset-conn! fx-ds/conn @(d/create-conn schema/ds-schema))
       (rf-test/run-test-sync
        (rf/dispatch [:easy-cv.ui.views.archive/init])
        (rf/dispatch
         [:easy-cv.ui.views.archive/load-tier-archive :academic-prof])
        (let [facts @(rf/subscribe [:easy-cv.ui.views.archive/all-facts])
              cfgs @(rf/subscribe [:easy-cv.ui.views.archive/cv-configs])
              tree (expand-hiccup [easy-cv.ui.views.archive/view])]
          (is (pos? (count facts)))
          (is (= #{:academic-full :industry-advisory}
                 (set (map :cv/id cfgs))))
          (is (hiccup-contains-str?
               tree "Academic Professor (Multi-Rank Tenure)")))))))
