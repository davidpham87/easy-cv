(ns easy-cv.core.latex-wasm-test
  "Unit and property-based tests for BusyTeX LaTeX WASM payload logic."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.render.latex :as render-tex]
            [malli.core :as m]))

(def ^:private sample-canonical
  {:cv/id "cv-test"
   :cv/person {:person/name "Ada Lovelace"
               :person/email "ada@example.org"
               :person/location "London"
               :person/summary "Mathematician & pioneer."}
   :cv/sections
   [{:section/id :work
     :section/items [{:history/title "Analytical Engine Lead"
                      :history/start-date "1842"
                      :history/organization {:org/name "Babbage Lab"}}]}
    {:section/id :skills
     :section/items [{:skill/name "Clojure" :skill/level "Expert"}]}]})

(def ^:private gen-engine
  (gen/elements [:pdflatex :xelatex :lualatex :unknown nil]))

(def ^:private gen-request
  (gen/hash-map
   :tex gen/string-ascii
   :bib (gen/one-of [(gen/return nil) (gen/return "") gen/string-ascii])
   :engine gen-engine
   :bibtex? gen/boolean))

(defspec payload-always-satisfies-malli-schema-pbt 60
  (prop/for-all [req gen-request]
                (let [payload (lw/build-compile-payload req)]
                  (and (m/validate lw/BusyTexPayload payload)
                       (m/validate lw/EngineKey (:driver payload))
                       (= (:input payload) (:tex req))))))

(defspec bib-file-included-iff-non-blank-pbt 60
  (prop/for-all [tex gen/string-ascii
                 bib (gen/one-of [(gen/return "  ") gen/string-ascii])]
                (let [payload (lw/build-compile-payload {:tex tex :bib bib})
                      files (:additional-files payload)]
                  (if (str/blank? bib)
                    (empty? files)
                    (and (= 1 (count files))
                         (= "references.bib" (:path (first files))))))))

(deftest fixture-cv-produces-valid-compile-payload
  (testing "Rendered Easy CV .tex + .bib converts into BusyTexPayload"
    (let [rendered (render-tex/render-latex sample-canonical {})
          payload (lw/build-compile-payload
                   (assoc rendered :engine :pdflatex))]
      (is (m/validate lw/BusyTexPayload payload))
      (is (str/includes? (:input payload) "\\begin{document}"))
      (is (= :pdflatex (:driver payload))))))

(deftest pdf-magic-header-and-summary-checks
  (testing "Validates %PDF- prefix bytes and CompileOutcome schema"
    (is (lw/pdf-header? [37 80 68 70 45 49 46 55]))
    (is (not (lw/pdf-header? [37 80 68 70])))
    (is (m/validate lw/CompileOutcome
                    (lw/summarize-result
                     {:success true :exit-code 0 :log "ok"
                      :pdf-bytes 1024})))))

(deftest bibliography-gating-and-comments-test
  (testing "has-bibliography? ignores comments and gates :bibtex on .tex + .bib"
    (is (not (lw/has-bibliography? "% \\bibliography{references}\n")))
    (is (lw/has-bibliography? "\\bibliography{references}"))
    (is (lw/has-bibliography? "\\addbibresource {refs.bib}"))
    (let [bib "@article{k, title={T}, year={2024}}"
          no-cmd (lw/build-compile-payload
                  {:tex "\\begin{document}Hi\\end{document}"
                   :bib bib :bibtex? true})
          with-cmd (lw/build-compile-payload
                    {:tex "\\bibliography{references}" :bib bib})]
      (is (false? (:bibtex no-cmd)))
      (is (= 1 (count (:additional-files no-cmd))))
      (is (true? (:bibtex with-cmd))))))

(deftest engine-preamble-and-edge-cases-test
  (testing "Engine-specific preambles and empty-field LaTeX safety"
    (let [xel (render-tex/render-tex sample-canonical {:engine :xelatex})
          lua (render-tex/render-tex sample-canonical {:engine :lualatex})
          pdf (render-tex/render-tex sample-canonical {:engine :pdflatex})
          uni (render-tex/render-tex sample-canonical)
          minimal {:cv/id "min"
                   :cv/person {:person/name "Min User"}
                   :cv/sections [{:section/id :work
                                  :section/items
                                  [{:history/title "Eng"
                                    :history/highlights ["" "  "]}]}]}
          min-tex (render-tex/render-tex minimal)]
      (is (str/includes? xel "\\usepackage{fontspec}"))
      (is (not (str/includes? xel "inputenc")))
      (is (not (str/includes? lua "fontenc")))
      (is (str/includes? pdf "\\usepackage[utf8]{inputenc}"))
      (is (str/includes? uni "\\ifTUTeX"))
      (is (not (str/includes? min-tex "\\\\\n\\end{center}")))
      (is (not (str/includes? min-tex "\\begin{itemize}\n  \\end{itemize}"))))))

(deftest unicode-escaping-and-bib-option-test
  (testing "Typographic Unicode chars escape to engine-safe LaTeX macros"
    (let [raw "A — B – C … • · ‘q’ “d” €100 ™ ® © 90° ±1 ×2 ÷3 ≤ ≥ ≠ ≈ λ"
          escaped (render-tex/escape-latex raw)
          with-docs (assoc-in sample-canonical [:cv/sections 2]
                              {:section/id :documents
                               :section/items [{:document/name "Paper A"
                                                :document/citekey "a2024"
                                                :document/date "2024"}]})
          bib-tex (render-tex/render-tex with-docs {:bibliography? true})]
      (is (every? #(not (str/includes? escaped %))
                  ["—" "–" "…" "•" "·" "€" "™" "≤" "≥" "λ"]))
      (is (str/includes? escaped "\\textemdash{}"))
      (is (str/includes? escaped "\\texteuro{}"))
      (is (str/includes? bib-tex "\\nocite{*}"))
      (is (str/includes? bib-tex "\\bibliography{references}"))
      (is (not (str/includes? bib-tex "\\section*{Documents}"))))))

(deftest error-extraction-never-swallows-failures-test
  (testing "summarize-result extracts TeX ! and stderr errors without noise"
    (let [noise "program exited (with status: 0), but keepRuntimeAlive() is set"
          res (lw/summarize-result
               {:success false :exit-code 1
                :log "Line 1\n! Undefined control sequence.\nLine 3"
                :stderr (str noise "\nxdvipdfmx:fatal: font missing")})]
      (is (false? (:success res)))
      (is (str/includes? (:error res) "! Undefined control sequence."))
      (is (str/includes? (:error res) "xdvipdfmx:fatal: font missing"))
      (is (not (str/includes? (:error res) "keepRuntimeAlive"))))))

(defspec unicode-and-specials-escape-pbt 50
  (prop/for-all [u (gen/elements ["—" "–" "…" "•" "€" "λ" "≤" "≥"
                                  "é" "ä" "ü" "&" "%" "$" "#" "_"
                                  "{" "}" "~" "^" "\\"])
                 s gen/string-ascii]
                (let [out (render-tex/escape-latex (str s u s))]
                  (and (string? out)
                       (not (str/includes? out "\u2014"))
                       (not (str/includes? out "\u2026"))))))

(defspec bibtex-only-enabled-when-tex-uses-bib-pbt 50
  (prop/for-all [bib (gen/one-of [(gen/return nil) (gen/return "  ")
                                  (gen/return "@article{x, title={T}}")])
                 has-cmd? gen/boolean
                 force? gen/boolean]
                (let [tex (if has-cmd?
                            (str "\\begin{document}\\bibliography{references}"
                                 "\\end{document}")
                            "\\begin{document}Plain\\end{document}")
                      payload (lw/build-compile-payload
                               {:tex tex :bib bib :bibtex? force?})]
                  (= (:bibtex payload)
                     (boolean (and (not (str/blank? bib))
                                   has-cmd?
                                   (not (false? force?))))))))

(defspec failed-outcome-always-has-nonblank-error-pbt 50
  (prop/for-all [code (gen/choose 1 127)
                 log gen/string-ascii
                 stderr gen/string-ascii]
                (let [out (lw/summarize-result
                           {:success false :exit-code code
                            :log log :stderr stderr})]
                  (and (false? (:success out))
                       (m/validate lw/CompileOutcome out)
                       (not (str/blank? (:error out)))))))

(deftest autocompile-buffer-and-override-test
  (testing "5s default buffer, manual editor override, and due? gating"
    (is (= 5000 lw/default-autocompile-ms))
    (is (= "gen" (lw/effective-latex-source "gen" "custom" false)))
    (is (= "custom" (lw/effective-latex-source "gen" "custom" true)))
    (is (lw/autocompile-due?
         {:enabled? true :tex "\\documentclass{article}"
          :last-compiled-tex nil :status :ready}))
    (is (not (lw/autocompile-due?
              {:enabled? false :tex "a" :last-compiled-tex "b" :status :idle})))
    (is (not (lw/autocompile-due?
              {:enabled? true :tex "same" :last-compiled-tex "same"
               :status :ready})))
    (is (not (lw/autocompile-due?
              {:enabled? true :tex "a" :last-compiled-tex "b"
               :status :compiling})))))

(defspec autocompile-due-invariant-pbt 50
  (prop/for-all [enabled? gen/boolean
                 same? gen/boolean
                 busy? gen/boolean
                 tex (gen/elements
                      ["" "   " "\\begin{document}x\\end{document}"])]
                (let [last-tex (if same? tex "prev")
                      status (if busy? :compiling :ready)
                      due? (lw/autocompile-due?
                            {:enabled? enabled? :tex tex
                             :last-compiled-tex last-tex :status status})]
                  (= due? (boolean (and enabled? (not busy?)
                                        (not (str/blank? tex))
                                        (not same?)))))))
