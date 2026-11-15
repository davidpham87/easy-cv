(ns easy-cv.core.syntax-highlight-test
  "Unit and PBT specs for EDN/Clojure and JSON/JSON-LD syntax highlighting."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.syntax-highlight :as sh]))

(deftest edn-and-clojure-token-types-test
  (testing "EDN and Clojure tokenize keywords, strings, nums, bools, notes"
    (let [src (str "; note\n(defn f [x] {:person/name \"Ada\""
                   " :count 42 :active true})")
          toks (sh/tokenize :clojure src)
          types (set (map :tok/type toks))]
      (is (= src (sh/tokens-text toks)))
      (is (sh/valid-tokens? toks))
      (is (contains? types :comment))
      (is (contains? types :special))
      (is (contains? types :keyword))
      (is (contains? types :string))
      (is (contains? types :number))
      (is (contains? types :boolean))
      (is (contains? types :bracket)))))

(deftest json-and-json-ld-token-types-test
  (testing "JSON / JSON-LD distinguish object keys from string values"
    (let [src "{\"@type\": \"Person\", \"years\": 5, \"ok\": false}"
          toks (sh/tokenize :json-ld src)
          keys-txt (set (keep #(when (= :key (:tok/type %)) (:tok/text %))
                              toks))
          strs-txt (set (keep #(when (= :string (:tok/type %)) (:tok/text %))
                              toks))]
      (is (= src (sh/tokens-text toks)))
      (is (sh/valid-tokens? toks))
      (is (contains? keys-txt "\"@type\""))
      (is (contains? keys-txt "\"years\""))
      (is (contains? strs-txt "\"Person\""))
      (is (some #(= :number (:tok/type %)) toks))
      (is (some #(= :boolean (:tok/type %)) toks)))))

(deftest html-markdown-yaml-bibtex-token-types-test
  (testing "HTML, Markdown, YAML, and BibTeX produce highlighted tokens"
    (let [html-t (sh/tokenize :html "<!-- x --><div class=\"a\">Hi</div>")
          md-t (sh/tokenize :markdown "# Title\n- item **bold** `code`\n")
          yml-t (sh/tokenize :yaml "person/name: Ada\ncount: 3\nok: true\n")
          bib-t (sh/tokenize :bibtex "@article{k1,\n  author = {Ada},\n}\n")]
      (is (= "<!-- x --><div class=\"a\">Hi</div>" (sh/tokens-text html-t)))
      (is (= "# Title\n- item **bold** `code`\n" (sh/tokens-text md-t)))
      (is (= "person/name: Ada\ncount: 3\nok: true\n" (sh/tokens-text yml-t)))
      (is (= "@article{k1,\n  author = {Ada},\n}\n" (sh/tokens-text bib-t)))
      (is (some #(= :comment (:tok/type %)) html-t))
      (is (some #(= :tag (:tok/type %)) html-t))
      (is (some #(= :keyword (:tok/type %)) md-t))
      (is (some #(= :key (:tok/type %)) yml-t))
      (is (some #(= :number (:tok/type %)) yml-t))
      (is (some #(= :keyword (:tok/type %)) bib-t)))))

(defspec tokenize-is-lossless-and-schema-valid-pbt 60
  (prop/for-all [fmt (gen/elements [:edn :clojure :json :json-ld :latex
                                    :html :markdown :yaml :bibtex])
                 txt (gen/fmap #(apply str %)
                               (gen/vector gen/char-ascii 0 120))]
                (let [toks (sh/tokenize fmt txt)]
                  (and (sh/valid-tokens? toks)
                       (= txt (sh/tokens-text toks))))))
