(ns easy-cv.core.web-cv-test
  "Property-based and contract tests for Easy CV <-> CV website interop."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.generators :as gens]
            [easy-cv.core.media-prompts :as media]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-cv :as web-cv]
            [easy-cv.core.web-cv-adapter :as adapter]
            [malli.core :as m]))

(def ^:private sample-org-id #uuid "11111111-1111-4111-8111-111111111111")
(def ^:private sample-edu-id #uuid "22222222-2222-4222-8222-222222222222")
(def ^:private sample-sec-id #uuid "33333333-3333-4333-8333-333333333333")

(def ^:private sample-web-config
  "Synthetic PII-free WebCVConfig mirroring davidpham87.github.io shape."
  {:cv/id #uuid "44444444-4444-4444-8444-444444444444"
   :cv/title "Ada Lovelace — Analyst & Engineer"
   :cv/schema-version 1
   :cv/style {:theme "gemini"
              :layout "single-col"
              :font {:heading "Inter" :body "Inter" :mono "JetBrains Mono"}
              :available-themes web-cv/default-themes}
   :cv/person {:person/name "Ada Lovelace"
               :person/job-title "Applied Mathematician"
               :person/email "ada@example.org"
               :person/location "Zurich, CH"
               :person/links [{:label "GitHub"
                               :url "https://github.com/example"
                               :icon "github"}]}
   :cv/organizations [{:item/uuid sample-org-id :org/id "acme"
                       :org/name "Acme Research" :org/type "company"}
                      {:item/uuid sample-edu-id :org/id "poly"
                       :org/name "Polytechnic" :org/type "school"}]
   :cv/history [{:item/uuid #uuid "55555555-5555-4555-8555-555555555555"
                 :history/type :work :history/organization sample-org-id
                 :history/title "Quant Engineer" :history/start-date "2022-01"
                 :history/end-date nil
                 :history/highlights ["Built pure data pipelines."]}
                {:item/uuid #uuid "66666666-6666-4666-8666-666666666666"
                 :history/type :credential :history/organization sample-edu-id
                 :history/title "Applied Stats Cert"
                 :history/start-date "2021" :history/end-date "2021"
                 :history/platform "Online"}]
   :cv/skills [{:item/uuid #uuid "77777777-7777-4777-8777-777777777777"
                :skill/name "Clojure" :skill/category "programming"
                :skill/kind :programming :skill/years 7.5 :skill/value 1
                :skill/level nil :skill/description "Functional systems."}]
   :cv/sections [{:item/uuid sample-sec-id :section/id "experience"
                  :section/eyebrow "Career" :section/title "Experience"
                  :section/nav-label "Experience"}]
   :cv/section-order ["experience"]
   :cv/embedding web-cv/default-embedding-config})

(deftest synthetic-web-config-validates-and-roundtrips-test
  (testing "WebCVConfig validates, encodes to JSON, and decodes cleanly"
    (let [json-str (web-cv/export-web-config-json sample-web-config)
          parsed (web-cv/parse-web-config-json json-str)]
      (is (true? (:schema/valid?
                  (web-cv/validate-web-config sample-web-config))))
      (is (true? (:ok? parsed)))
      (is (= sample-web-config (:io/data parsed)))
      (is (str/includes? json-str "\"cv/embedding\"")))))

(deftest web-config-to-facts-contract-test
  (testing "config->facts produces valid Easy CV DataScript entities"
    (let [facts (adapter/config->facts sample-web-config)
          by-type (group-by :item/type facts)]
      (is (every? #(schema/valid? schema/Person %) (:person by-type)))
      (is (every? #(schema/valid? schema/Organization %) (:org by-type)))
      (is (every? #(schema/valid? schema/HistoryItem %) (:history by-type)))
      (is (every? #(schema/valid? schema/Skill %) (:skill by-type)))
      (is (some #(contains? (:item/tags %) :credential) (:history by-type))))))

(deftest ref-integrity-rejections-test
  (testing "Referential integrity catches bad orgs, dup UUIDs, bad themes"
    (let [bad-org (assoc-in sample-web-config
                            [:cv/history 0 :history/organization]
                            #uuid "99999999-9999-4999-8999-999999999999")
          bad-sec (assoc sample-web-config :cv/section-order ["missing"])
          bad-theme (assoc-in sample-web-config [:cv/style :theme] "unknown")]
      (is (false? (:schema/valid? (web-cv/validate-web-config bad-org))))
      (is (false? (:schema/valid? (web-cv/validate-web-config bad-sec))))
      (is (false? (:schema/valid? (web-cv/validate-web-config bad-theme)))))))

(defn- canonical-roundtrip-ok?
  "Check CanonicalCV encodes to valid WebCVConfig and JSON round-trips."
  [bundle]
  (let [web-cfg (adapter/canonical->web-config (:cv/canonical bundle))
        val-res (web-cv/validate-web-config web-cfg)
        json-str (web-cv/export-web-config-json web-cfg)
        parsed (web-cv/parse-web-config-json json-str)]
    (and (:schema/valid? val-res)
         (:ok? parsed)
         (m/validate web-cv/WebCVConfig (:io/data parsed)))))

(defspec canonical-to-web-cv-pbt 30
  (prop/for-all [bundle (gens/gen-cv-bundle :mid)]
                (canonical-roundtrip-ok? bundle)))

(deftest media-prompts-catalog-test
  (testing "All media specs validate and build SVG/Three.js prompts"
    (is (true? (media/valid-media-specs?)))
    (let [p-hero (media/prompt-by-id :hero-emblem {:theme "cyberpunk"})
          p-ethz (media/prompt-by-id :edu-ethz {:theme "gemini"})]
      (is (str/includes? p-hero "Three.js"))
      (is (str/includes? p-hero "#00f0ff"))
      (is (str/includes? p-ethz "SVG"))
      (is (str/includes? p-ethz "prefers-reduced-motion")))))
