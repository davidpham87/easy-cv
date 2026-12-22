(ns easy-cv.core.schema-test
  "Property-based and boundary tests for Malli schemas and CV generators."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.generators :as gens]
            [easy-cv.core.schema :as schema]
            [malli.core :as m]))

(defn- valid-cv-bundle?
  "Return true when generated bundle passes CanonicalCV and CVConfig."
  [{:cv/keys [config canonical]}]
  (and (schema/valid? schema/CVConfig config)
       (schema/valid? schema/CanonicalCV canonical)
       (m/validate schema/CanonicalCV canonical)
       (:schema/valid? (schema/validate schema/CVConfig config))
       (:schema/valid? (schema/validate schema/CanonicalCV canonical))))

(deftest generated-tiers-validate-pbt-test
  (testing "100 generated CVs per tier satisfy CanonicalCV and CVConfig"
    (doseq [tier gens/tiers]
      (let [prop (prop/for-all [bundle (gens/gen-cv-bundle tier)]
                               (valid-cv-bundle? bundle))
            res (tc/quick-check 100 prop)]
        (is (true? (:pass? res))
            (str "Tier " tier " failed PBT: " (pr-str res)))))))

(deftest seeded-determinism-and-open-accretion-test
  (testing "Seeded generation is deterministic and schemas allow extra keys"
    (let [cv-a (gens/generate-cv :junior {:seed 99 :size 15})
          cv-b (gens/generate-cv :junior {:seed 99 :size 15})
          accreted (assoc cv-a :custom/extra-field "preserved")]
      (is (= cv-a cv-b))
      (is (schema/valid? schema/CanonicalCV accreted)))))

(deftest boundary-explain-human-test
  (testing "Invalid inputs return structured human-readable errors"
    (let [bad-style {:theme :minimal :layout :single :font {:heading 42}}
          res (schema/validate schema/CVStyle bad-style)]
      (is (false? (:schema/valid? res)))
      (is (map? (:schema/errors res)))
      (is (some? (schema/explain-human schema/DateISO "not-a-date")))
      (is (nil? (schema/explain-human schema/DateISO "2024-05"))))))

(deftest highlight-normalization-and-displayable-test
  (testing "HistoryHighlight normalization and displayable? defaults"
    (let [from-str (schema/normalize-highlight "Shipped feature")
          hidden (schema/normalize-highlight
                  {:highlight/text "Hidden bullet" :output/display? false})
          hs (schema/normalize-highlights ["One" hidden])]
      (is (m/validate schema/HistoryHighlight from-str))
      (is (true? (:output/display? from-str)))
      (is (uuid? (:item/uuid from-str)))
      (is (false? (schema/displayable? hidden)))
      (is (true? (schema/displayable? {:history/title "No flag"})))
      (is (= 2 (count hs)))
      (is (every? #(m/validate schema/HistoryHighlight %) hs))
      (is (not (m/validate schema/HistoryHighlight {:highlight/text ""}))))))

(defspec display-flag-and-highlights-pbt 40
  (prop/for-all [disp gen/boolean
                 txt (gen/not-empty gen/string-alphanumeric)]
                (let [hl (schema/normalize-highlight
                          {:highlight/text txt :output/display? disp})
                      item {:history/type :work
                            :history/title "Engineer"
                            :history/start-date "2023-01"
                            :output/display? disp
                            :history/highlights [hl]}]
                  (and (m/validate schema/HistoryHighlight hl)
                       (m/validate schema/HistoryItem item)
                       (= disp (schema/displayable? item))
                       (= disp (schema/displayable? hl))))))

(deftest project-links-and-highlights-test
  (testing "Projects normalize ordered safe links and reusable highlights"
    (let [project (schema/normalize-project
                   {:project/name "Easy CV"
                    :project/url "https://example.com"
                    :project/highlights ["Visible"
                                         {:highlight/text "Hidden"
                                          :output/display? false}]
                    :project/links ["https://example.com"
                                    {:link/label "Docs"
                                     :link/url "https://example.com/docs"}
                                    {:link/label "Unsafe"
                                     :link/url "javascript:alert(1)"}]})
          links (schema/project-links project)]
      (is (schema/valid? schema/Project
                         (dissoc project :project/links)))
      (is (= ["Visible"] (schema/visible-highlights project)))
      (is (= ["https://example.com" "https://example.com/docs"]
             (mapv :link/url links)))
      (is (= ["Project" "Docs"] (mapv :link/label links)))
      (is (= "https://example.com/docs"
             (schema/normalize-http-url "example.com/docs")))
      (is (nil? (schema/normalize-http-url "javascript:alert(1)")))
      (is (not (schema/valid? schema/Project project))))))
