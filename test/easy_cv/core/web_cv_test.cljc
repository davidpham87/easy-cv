(ns easy-cv.core.web-cv-test
  "Property-based and contract tests for Easy CV <-> CV website interop."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.generators :as gens]
            [easy-cv.core.io :as io]
            [easy-cv.core.media-prompts :as media]
            [easy-cv.core.render :as render]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-cv :as web-cv]
            [easy-cv.core.web-cv-adapter :as adapter]
            [malli.core :as m]))

(def ^:private sample-org-id #uuid "11111111-1111-4111-8111-111111111111")
(def ^:private sample-edu-id #uuid "22222222-2222-4222-8222-222222222222")
(def ^:private sample-sec-id #uuid "33333333-3333-4333-8333-333333333333")
(def ^:private long-highlight
  (apply str "Built pure data pipelines " (repeat 8 "without mutation; ")))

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
                       :org/name "Acme Research" :org/short-name "Acme"
                       :org/type "company" :org/logo "images/acme.svg"}
                      {:item/uuid sample-edu-id :org/id "poly"
                       :org/name "Polytechnic" :org/type "school"}]
   :cv/history [{:item/uuid #uuid "55555555-5555-4555-8555-555555555555"
                 :history/type :work :history/organization sample-org-id
                 :history/title "Quant Engineer" :history/start-date "2022-01"
                 :history/end-date nil :item/tags #{:work :acme}
                 :history/highlights [long-highlight]}
                {:item/uuid #uuid "66666666-6666-4666-8666-666666666666"
                 :history/id "stats-cert"
                 :history/type :credential :history/organization sample-edu-id
                 :history/title "Applied Stats Cert"
                 :history/start-date "2021" :history/end-date "2021"
                 :history/platform "Online"}]
   :cv/skill-categories {:programming
                         {:skill-category/title "Programming"
                          :skill-category/subheader "Pure & functional."}}
   :cv/skills [{:item/uuid #uuid "77777777-7777-4777-8777-777777777777"
                :skill/name "Clojure" :skill/category "programming"
                :skill/kind :programming :skill/years 7.5 :skill/value 1
                :skill/level nil :skill/description "Functional systems."}]
   :cv/sections [{:item/uuid sample-sec-id :section/id "experience"
                  :section/eyebrow "Career" :section/title "Experience"
                  :section/nav-label "Experience"}]
   :cv/section-order ["experience"]
   :cv/embedding web-cv/default-embedding-config})

(deftest compiled-codec-and-io-roundtrip-test
  (testing "Malli compiled encoder/decoder and io :web-cv round-trip"
    (let [json-str (io/export-output :web-cv sample-web-config)
          parsed (io/parse-input :web-cv json-str)
          jschema (web-cv/web-config-json-schema)]
      (is (true? (:schema/valid?
                  (web-cv/validate-web-config sample-web-config))))
      (is (true? (:ok? parsed)))
      (is (= sample-web-config (:io/data parsed)))
      (is (str/includes? json-str "\"cv/embedding\""))
      (is (= "object" (:type jschema))))))

(deftest lossless-config-to-facts-test
  (testing "config->facts preserves >160-char highlights and :cv/config"
    (let [lossless (adapter/config->facts sample-web-config)
          clipped (adapter/config->facts sample-web-config
                                         {:clip-highlights? true})
          by-type (group-by :item/type clipped)
          work-raw (first (filter #(= :work (:history/type %)) lossless))]
      (is (> (count (get-in work-raw [:history/highlights 0 :highlight/text]))
             160))
      (is (some #(= :cv/config (:item/type %)) lossless))
      (is (every? #(schema/valid? schema/Person %) (:person by-type)))
      (is (every? #(schema/valid? schema/Organization %) (:org by-type)))
      (is (every? #(schema/valid? schema/HistoryItem %) (:history by-type)))
      (is (every? #(schema/valid? schema/Skill %) (:skill by-type)))
      (is (some #(= :credential (:web/history-type %)) (:history by-type))))))

(deftest generated-view-compiler-test
  (testing "web-config->generated-view conforms to WebGeneratedCV"
    (let [view (adapter/web-config->generated-view sample-web-config)
          edn-str (web-cv/export-web-config-edn sample-web-config)
          edn-parsed (web-cv/parse-web-config-edn edn-str)]
      (is (m/validate web-cv/WebGeneratedCV view))
      (is (= "Ada" (get-in view [:person :first-name])))
      (is (= "Online" (get-in view [:continuing-edu 0 :plateform])))
      (is (= 1 (count (get-in view [:prog-skills :nodes]))))
      (is (= "01.2022 -" (get-in view [:work-xp 0 :job-date])))
      (is (true? (:ok? edn-parsed)))
      (is (= sample-web-config (:io/data edn-parsed))))))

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
  "Check CanonicalCV -> WebCVConfig determinism, render, and JSON round-trip."
  [bundle]
  (let [cv (:cv/canonical bundle)
        cfg-a (adapter/canonical->web-config cv)
        cfg-b (adapter/canonical->web-config cv)
        rendered (render/render-cv :web-cv cv {})
        parsed (io/parse-input :web-cv (:web/config-json rendered))]
    (and (= cfg-a cfg-b)
         (:schema/valid? (web-cv/validate-web-config cfg-a))
         (m/validate web-cv/WebGeneratedCV (:web/generated rendered))
         (:ok? parsed)
         (m/validate web-cv/WebCVConfig (:io/data parsed)))))

(defspec canonical-to-web-cv-pbt 30
  (prop/for-all [bundle (gens/gen-cv-bundle :mid)]
                (canonical-roundtrip-ok? bundle)))

(deftest media-prompts-pr17-catalog-test
  (testing "PR #17 media specs validate and describe Three.js + SVG logos"
    (is (true? (media/valid-media-specs?)))
    (let [p-bg (media/prompt-by-id :ambient-background {:theme "cyberpunk"})
          p-emb (media/prompt-by-id :embedding-sphere {:theme "gemini"})
          p-logo (media/prompt-by-id :skill-category-logos {:theme "sunset"})]
      (is (str/includes? p-bg "28 low-opacity wireframe"))
      (is (str/includes? p-bg "240 vertex-colored particles"))
      (is (str/includes? p-emb "no Cosmograph"))
      (is (str/includes? p-logo "logo-bar-1"))
      (is (str/includes? p-logo "prefers-reduced-motion")))))
