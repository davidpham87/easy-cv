(ns easy-cv.core.react-pdf-test
  "Unit and property-based tests for pure React-PDF CV document mapping."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.react-pdf :as rp]
            [malli.core :as m]))

(def ^:private gen-style
  (gen/hash-map
   :design (gen/elements [:academic :nordic :solarized :minimal :modern])
   :layout (gen/elements [:single-col :two-col :sidebar :compact-grid])
   :font (gen/elements [:sans :serif :mono])
   :page-size (gen/elements [:a4 :letter])))

(def ^:private gen-canonical
  (gen/let [pname (gen/not-empty gen/string-alphanumeric)
            email (gen/not-empty gen/string-alphanumeric)
            role (gen/not-empty gen/string-alphanumeric)
            skill (gen/not-empty gen/string-alphanumeric)]
    {:cv/id "cv-pbt"
     :cv/person {:person/name pname
                 :person/email (str email "@example.org")
                 :person/location "Paris"}
     :cv/sections [{:section/id :work
                    :section/items [{:history/title role
                                     :history/start-date "2024"}]}
                   {:section/id :skills
                    :section/items
                    [{:skill/name skill :skill/level "High"}]}]}))

(defspec canonical-to-pdf-model-satisfies-schema-pbt 60
  (prop/for-all [canon gen-canonical
                 style gen-style]
                (let [doc (rp/canonical->pdf-model canon style)
                      expected (get-in canon [:cv/person :person/name])]
                  (and (m/validate rp/ReactPdfDoc doc)
                       (= (:pdf/person-name doc) expected)
                       (= 2 (count (:pdf/sections doc)))))))

(defspec long-title-scales-font-and-stacks-meta-pbt 50
  (prop/for-all [n (gen/choose 5 90)
                 ly (gen/elements [:single-col :two-col :sidebar])
                 has-sub? gen/boolean]
                (let [title (apply str (repeat n "A"))
                      sub (when has-sub? (apply str (repeat n "B")))
                      spec (rp/title-layout-spec
                            {:title title :subtitle sub
                             :meta "2020 - 2024" :layout ly})
                      short-spec (rp/title-layout-spec
                                  {:title "Short" :subtitle sub
                                   :meta "2024" :layout ly})]
                  (and (<= (:font-size spec) (:font-size short-spec))
                       (not (:stack-meta? short-spec))
                       (not (:stack-sub-meta? spec))
                       (not (:stack-sub-meta? short-spec))
                       (= (:stack-meta? spec)
                          (> n (if (= ly :single-col) 46 28)))))))

(defspec header-name-shrinks-for-long-names-pbt 40
  (prop/for-all [short-n (gen/choose 3 25)
                 long-n (gen/choose 48 80)]
                (let [s-spec (rp/header-name-spec
                              (apply str (repeat short-n "x")))
                      l-spec (rp/header-name-spec
                              (apply str (repeat long-n "x")))]
                  (< (:font-size l-spec) (:font-size s-spec)))))

(deftest formatting-and-two-column-partition-test
  (testing "davidpham editorial headings, highlights, and 2-col split"
    (let [canon {:cv/id "dp"
                 :cv/person {:person/name "Julien Blanc"
                             :person/email "j@ex.org"
                             :person/website "https://ex.org"}
                 :cv/sections
                 [{:section/id :work
                   :section/items [{:history/title "Quant Analyst"
                                    :history/organization {:org/name "Vontobel"}
                                    :history/highlights
                                    ["Built Risk Engine" "Spoke at Conf"]}]}
                  {:section/id :education
                   :section/items [{:history/title "MSc Applied Math"
                                    :history/organization
                                    {:org/name "ETHZ"}}]}]}
          doc (rp/canonical->pdf-model canon {:design :academic
                                              :layout :two-col})
          parts (rp/partition-pdf-sections :two-col (:pdf/sections doc))
          work-sec (first (:pdf/sections doc))]
      (is (= "Times-Roman" (:pdf/font-family doc)))
      (is (= "#292524" (:pdf/section-hex doc)))
      (is (= "#1c1917" (:pdf/text-hex doc)))
      (is (= "#57534e" (:pdf/muted-hex doc)))
      (is (= "#1c1917" (:pdf/item-title-hex doc)))
      (is (= "Professional Experience" (:pdf/heading work-sec)))
      (is (= ["Built Risk Engine" "Spoke at Conf"]
             (get-in work-sec [:pdf/items 0 :pdf/highlights])))
      (is (= 1 (count (:main parts))))
      (is (= 1 (count (:side parts))))
      (is (nil? (:side (rp/partition-pdf-sections
                        :two-col [(first (:pdf/sections doc))]))))))

  (testing "design->colors parity for zenburn, material-tonal, modern, swiss"
    (let [canon {:cv/id "c"
                 :cv/person {:person/name "Ada"}
                 :cv/sections [{:section/id :work
                                :section/items [{:history/title "Eng"}]}]}
          zb (rp/canonical->pdf-model canon {:design :zenburn-cv})
          mt (rp/canonical->pdf-model canon {:design :material-tonal})
          sw (rp/canonical->pdf-model canon {:design :swiss-editorial})
          custom (rp/canonical->pdf-model
                  canon {:design :academic
                         :colors {:accent "#047857" :sheet-bg "#faf8f2"
                                  :text "#112233" :muted "#445566"
                                  :item-title "#778899" :top-border "#aabbcc"}})]
      (is (m/validate rp/ReactPdfDoc zb))
      (is (= "#3f3f3f" (:pdf/sheet-bg zb)))
      (is (= "#dcdccc" (:pdf/text-hex zb)))
      (is (= "#efdcbc" (:pdf/item-title-hex zb)))
      (is (= "#9fc59f" (:pdf/muted-hex zb)))
      (is (= "#eef2ff" (:pdf/header-bg mt)))
      (is (= "#dc2626" (:pdf/top-border-hex sw)))
      (is (= "#047857" (:pdf/section-hex custom)))
      (is (= "#112233" (:pdf/text-hex custom)))
      (is (= "#445566" (:pdf/muted-hex custom)))
      (is (= "#778899" (:pdf/item-title-hex custom)))
      (is (= "#aabbcc" (:pdf/top-border-hex custom)))))

  (testing "nil safety and fallback section formatting"
    (let [line (rp/format-item-lines :other {:x 1})]
      (is (nil? (rp/canonical->pdf-model nil {})))
      (is (str/includes? (:pdf/title line) ":x")))))
