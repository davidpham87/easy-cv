(ns easy-cv.core.web-profiles-test
  "Unit and property-based tests for realistic multi-role web profiles."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.db :as db]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as solver]
            [easy-cv.core.web-profiles :as wp]))

(def ^:private expected-shared-orgs
  {:academic-prof      "ETH Zurich"
   :staff-multi-role   "Cloudflare"
   :research-director  "Allen Institute for AI"
   :civil-engineer     "Arup"
   :investment-banker  "Goldman Sachs"
   :aerospace-engineer "Jet Propulsion Laboratory"})

(defn- shared-org-tenure-ok?
  "True when >= 3 :work roles share one :history/organization UUID and name."
  [archive expected-org-name]
  (let [org-by-id (into {} (map (juxt :item/uuid identity))
                        (:archive/orgs archive))
        works (filter #(= :work (:history/type %)) (:archive/history archive))
        grouped (group-by :history/organization works)
        [top-uid roles] (apply max-key (comp count val) grouped)
        top-org (get org-by-id top-uid)]
    (and (uuid? top-uid)
         (>= (count roles) 3)
         (= expected-org-name (:org/name top-org)))))

(defn- all-sections-populated?
  "True when work, education, volunteer, projects, skills, docs, hobbies exist."
  [archive]
  (let [hist (:archive/history archive)
        by-ht (group-by :history/type hist)]
    (and (seq (:work by-ht))
         (seq (:education by-ht))
         (seq (:volunteer by-ht))
         (seq (:archive/projects archive))
         (seq (:archive/skills archive))
         (seq (:archive/documents archive))
         (seq (:archive/hobbies archive))
         (>= (count (:archive/configs archive)) 2))))

(defn- all-highlights-valid?
  "True when every highlight is a map with uuid, text, and :output/display?."
  [archive]
  (let [hls (mapcat :history/highlights (:archive/history archive))]
    (and (seq hls)
         (every? #(and (map? %)
                       (uuid? (:item/uuid %))
                       (string? (:highlight/text %))
                       (not (str/blank? (:highlight/text %)))
                       (true? (:output/display? %)))
                 hls))))

(defn- all-entities-displayable?
  "True when all domain entities carry :item/uuid and :output/display? true."
  [archive]
  (let [entities (concat [(:archive/person archive)]
                         (:archive/orgs archive)
                         (:archive/history archive)
                         (:archive/skills archive)
                         (:archive/projects archive)
                         (:archive/documents archive)
                         (:archive/hobbies archive))
        uuids (map :item/uuid entities)]
    (and (every? #(and (uuid? (:item/uuid %))
                       (true? (:output/display? %)))
                 entities)
         (apply distinct? uuids))))

(defn- datascript-and-solver-ok?
  "True when :archive/tx-data transacts and solves cleanly for all configs."
  [archive]
  (let [store (db/create-db (:archive/tx-data archive))
        solved (solver/solve-all store)]
    (and (= (count (:archive/configs archive)) (count solved))
         (every? #(schema/valid? schema/CanonicalCV %) solved))))

(deftest web-tiers-and-predicates-test
  (testing "All 6 web tiers have labels and predicate support"
    (is (= 6 (count wp/web-tiers)))
    (is (= (set (keys expected-shared-orgs)) (set wp/web-tiers)))
    (doseq [tier wp/web-tiers]
      (is (true? (wp/web-profile-tier? tier)))
      (is (string? (get wp/web-tier-labels tier)))
      (is (not (str/blank? (get wp/web-tier-labels tier)))))
    (is (false? (wp/web-profile-tier? :junior)))
    (is (false? (wp/web-profile-tier? :nonexistent)))
    (is (thrown? #?(:clj clojure.lang.ExceptionInfo :cljs ExceptionInfo)
                 (wp/generate-web-archive :nonexistent)))))

(deftest all-web-profiles-invariants-test
  (testing "Every curated web profile satisfies tenure, sections, and schema"
    (doseq [tier wp/web-tiers]
      (let [arch (wp/generate-web-archive tier {:seed 101})]
        (is (= tier (:archive/tier arch)))
        (is (shared-org-tenure-ok? arch (get expected-shared-orgs tier)))
        (is (all-sections-populated? arch))
        (is (all-highlights-valid? arch))
        (is (all-entities-displayable? arch))
        (is (datascript-and-solver-ok? arch))))))

(deftest web-profiles-determinism-test
  (testing "Same seed produces identical archive; different seeds vary UUIDs"
    (doseq [tier wp/web-tiers]
      (let [a1 (wp/generate-web-archive tier {:seed 777})
            a2 (wp/generate-web-archive tier {:seed 777})
            b1 (wp/generate-web-archive tier {:seed 778})]
        (is (= a1 a2))
        (is (not= (get-in a1 [:archive/person :item/uuid])
                  (get-in b1 [:archive/person :item/uuid])))))))

(defspec web-archive-pbt-invariants 60
  (prop/for-all [tier (gen/elements wp/web-tiers)
                 seed (gen/choose -10000 10000)]
                (let [a1 (wp/generate-web-archive tier {:seed seed})
                      a2 (wp/generate-web-archive tier {:seed seed})]
                  (and (= a1 a2)
                       (shared-org-tenure-ok?
                        a1 (get expected-shared-orgs tier))
                       (all-sections-populated? a1)
                       (all-highlights-valid? a1)
                       (all-entities-displayable? a1)
                       (datascript-and-solver-ok? a1)))))
