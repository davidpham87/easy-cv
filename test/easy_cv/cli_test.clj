(ns easy-cv.cli-test
  "Unit and property-based tests for easy-cv.cli."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.cli :as cli]
            [easy-cv.core.web-profiles :as wp]))

(defn- tmp-file!
  [prefix suffix content]
  (let [f (java.io.File/createTempFile prefix suffix)]
    (.deleteOnExit f)
    (spit f content)
    (.getAbsolutePath f)))

(defn- tmp-dir!
  [prefix]
  (let [f (java.io.File/createTempFile prefix "")]
    (.delete f)
    (.mkdirs f)
    (.deleteOnExit f)
    (.getAbsolutePath f)))

(deftest help-and-unknown-cmd-test
  (testing "help succeeds and unknown command returns :ok? false"
    (let [ok (cli/dispatch (cli/parse-args ["help"]))
          bad (cli/dispatch (cli/parse-args ["bogus-cmd"]))]
      (is (:ok? ok))
      (is (str/includes? (:output ok) "Easy CV CLI"))
      (is (false? (:ok? bad)))
      (is (str/includes? (first (:errors bad)) "Unknown command")))))

(deftest schema-sql-prompt-commands-test
  (testing "export-schema, export-sql, and prompt produce valid output"
    (let [sch-json (cli/dispatch (cli/parse-args ["export-schema"]))
          sch-edn (cli/dispatch (cli/parse-args
                                 ["export-schema" "--format" "edn"]))
          sql (cli/dispatch (cli/parse-args ["export-sql"]))
          prm (cli/dispatch (cli/parse-args
                             ["prompt" "--target-format" "edn"
                              "--role-focus" "Staff Clojure"]))
          guide (cli/dispatch (cli/parse-args
                               ["prompt" "--kind" "format-guide"
                                "--format" "yaml"]))]
      (is (:ok? sch-json))
      (is (str/includes? (:output sch-json) "json-schema"))
      (is (:ok? sch-edn))
      (is (str/includes? (:output sch-edn) ":schema/malli"))
      (is (:ok? sql))
      (is (str/includes? (:output sql) "CREATE TABLE IF NOT EXISTS facts"))
      (is (:ok? prm))
      (is (str/includes? (:output prm) "Staff Clojure"))
      (is (:ok? guide))
      (is (:guide/importable? (edn/read-string (:output guide)))))))

(deftest profile-list-solve-render-convert-roundtrip-test
  (testing "profile -> list-cvs -> solve -> render & convert end-to-end"
    (let [arch-path (tmp-file! "easy-cv-arch" ".edn" "")
          prof-res (cli/dispatch (cli/parse-args
                                  ["profile" "--tier" "academic-prof"
                                   "--seed" "7" "--out" arch-path]))
          list-res (cli/dispatch (cli/parse-args
                                  ["list-cvs" "--file" arch-path]))
          cvs (edn/read-string (:output list-res))
          first-id (str (:cv/id (first cvs)))
          cv-path (tmp-file! "easy-cv-solved" ".edn" "")
          solve-res (cli/dispatch (cli/parse-args
                                   ["solve" "--file" arch-path
                                    "--cv-id" first-id "--out" cv-path]))
          val-res (cli/dispatch (cli/parse-args
                                 ["validate" "--format" "edn"
                                  "--file" cv-path]))
          conv-res (cli/dispatch (cli/parse-args
                                  ["convert" "--from" "edn" "--to" "json-ld"
                                   "--file" cv-path]))
          md-res (cli/dispatch (cli/parse-args
                                ["render" "--format" "markdown"
                                 "--file" cv-path]))
          html-res (cli/dispatch (cli/parse-args
                                  ["render" "--format" "html"
                                   "--file" cv-path]))
          tex-dir (tmp-dir! "easy-cv-tex")
          tex-res (cli/dispatch (cli/parse-args
                                 ["solve" "--file" arch-path
                                  "--cv-id" first-id
                                  "--format" "latex" "--out" tex-dir]))]
      (is (:ok? prof-res))
      (is (pos? (count cvs)))
      (is (:ok? solve-res))
      (is (:ok? val-res))
      (is (:ok? (edn/read-string (:output val-res))))
      (is (:ok? conv-res))
      (is (str/includes? (:output conv-res) "schema.org"))
      (is (:ok? md-res))
      (is (str/includes? (:output md-res) "# "))
      (is (:ok? html-res))
      (is (str/includes? (:output html-res) "<html"))
      (is (:ok? tex-res))
      (is (= ["cv.tex" "refs.bib"] (:files tex-res))))))

(deftest validate-invalid-input-test
  (testing "validate rejects invalid EDN for --target cv with :ok? false"
    (let [bad-path (tmp-file! "easy-cv-bad" ".edn" "{:not :valid-cv}")
          res (cli/dispatch (cli/parse-args
                             ["validate" "--format" "edn"
                              "--target" "cv" "--file" bad-path]))
          syn-path (tmp-file! "easy-cv-syn" ".edn" "{:unclosed")
          syn-res (cli/dispatch (cli/parse-args
                                 ["validate" "--format" "edn"
                                  "--file" syn-path]))]
      (is (false? (:ok? res)))
      (is (seq (:errors res)))
      (is (false? (:ok? syn-res)))
      (is (seq (:errors syn-res))))))

(defspec parse-args-roundtrip-pbt 40
  (prop/for-all [cmd (gen/not-empty gen/string-alphanumeric)
                 k (gen/not-empty gen/string-alphanumeric)
                 v (gen/not-empty gen/string-alphanumeric)]
                (let [parsed (cli/parse-args [cmd (str "--" k) v])]
                  (and (= cmd (:cmd parsed))
                       (= v (get-in parsed [:opts (keyword k)]))))))

(defspec all-web-tiers-profile-command-pbt 20
  (prop/for-all [tier (gen/elements wp/web-tiers)
                 seed (gen/choose 1 1000)]
                (let [res (cli/dispatch
                           (cli/parse-args
                            ["profile" "--tier" (name tier)
                             "--seed" (str seed)]))]
                  (and (:ok? res)
                       (map? (edn/read-string (:output res)))))))
