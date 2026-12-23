(ns easy-cv.core.syntax-highlight-test
  "Unit and PBT specs for EDN/Clojure, JSON, and Easy CV syntax dialects."
  (:require [cljs-components.headless.syntax :as cc-syntax]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.syntax-highlight :as sh]))

(deftest edn-and-clojure-token-types-test
  (testing "EDN and Clojure tokenize keywords, strings, nums, bools, notes"
    (let [src (str "; note\n(defn f [x] {:person/name \"Ada\""
                   " :count 42 :active true :u #uuid \"a\"})")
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
      (is (contains? types :tag))
      (is (contains? types :bracket)))))

(deftest edn-special-float-tags-test
  (testing "EDN ##Inf, ##-Inf, and ##NaN stay single lossless :tag tokens"
    (let [src "[##Inf ##-Inf ##NaN]"
          toks (sh/tokenize :edn src)
          tags (vec (keep #(when (= :tag (:tok/type %)) (:tok/text %)) toks))]
      (is (= src (sh/tokens-text toks)))
      (is (sh/valid-tokens? toks))
      (is (= ["##Inf" "##-Inf" "##NaN"] tags)))))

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

(deftest cljs-components-dialect-registration-test
  (testing "Easy CV extra dialects register on cc-syntax multimethods"
    (is (= :latex (cc-syntax/normalize-format :latex)))
    (is (= :latex (cc-syntax/normalize-format :tex)))
    (is (= :html (cc-syntax/normalize-format :html)))
    (is (= :html (cc-syntax/normalize-format :htm)))
    (is (= :markdown (cc-syntax/normalize-format :markdown)))
    (is (= :markdown (cc-syntax/normalize-format :md)))
    (is (= :text-kv (cc-syntax/normalize-format :yaml)))
    (is (= :text-kv (cc-syntax/normalize-format :yml)))
    (is (= :text-kv (cc-syntax/normalize-format :bibtex)))
    (is (= :text-kv (cc-syntax/normalize-format :bib)))
    (is (= :text-kv (cc-syntax/normalize-format :text-kv)))
    (is (= :json (cc-syntax/normalize-format :csl-json)))
    (is (= :edn (sh/normalize-format :unknown-dialect)))
    (is (= :plain (cc-syntax/normalize-format :unknown-dialect)))
    (let [tex-t (cc-syntax/tokenize :tex "% note\n\\section{Hi}\n")]
      (is (= "% note\n\\section{Hi}\n" (sh/tokens-text tex-t)))
      (is (some #(= :comment (:tok/type %)) tex-t))
      (is (some #(= :keyword (:tok/type %)) tex-t)))
    (let [csl-t (cc-syntax/tokenize :csl-json "{\"id\": \"k1\"}")]
      (is (= "{\"id\": \"k1\"}" (sh/tokens-text csl-t)))
      (is (some #(= :key (:tok/type %)) csl-t)))))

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
  (prop/for-all [fmt (gen/elements [:edn :clojure :json :json-ld :csl-json
                                    :latex :tex :html :htm :markdown :md
                                    :yaml :yml :bibtex :bib :text-kv])
                 txt (gen/fmap #(apply str %)
                               (gen/vector gen/char-ascii 0 120))]
                (let [toks (sh/tokenize fmt txt)]
                  (and (sh/valid-tokens? toks)
                       (= txt (sh/tokens-text toks))))))
