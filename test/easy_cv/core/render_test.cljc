(ns easy-cv.core.render-test
  "Property-based tests for pure .cljc multi-format CV renderers."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.generators :as gens]
            [easy-cv.core.io :as io]
            [easy-cv.core.react-pdf :as rp]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.render :as render]
            [easy-cv.core.render.html :as html]
            [easy-cv.core.render.latex :as latex]
            [easy-cv.core.render.latex-templates :as tpl]
            [malli.core :as m]
            #?(:cljs [easy-cv.ui.components.cv-blocks :as cv-blocks])))

(def ^:private adversarial-strings
  ["A & B <Corp> \"100%\" $50 #1 _test_ {braces} ~ ^ \\slash"
   "Zurich — Müller & Söhne (λ-calculus, 100% pure)"
   "日本語 & Café <script>alert('xss')</script> \\textbf{hack}"
   "a_b_c %comment $math$ ^sup ~tilde {x} \\backslash"])

(defn- inject-adversarial
  "Inject adversarial Unicode and punctuation into a CanonicalCV."
  [cv adv-text]
  (-> cv
      (assoc-in [:cv/person :person/name] adv-text)
      (assoc-in [:cv/person :person/summary] adv-text)
      (assoc :cv/title adv-text)))

(defn- count-occurrences
  "Count non-overlapping substring matches of needle in s."
  [s needle]
  (loop [idx 0 cnt 0]
    (if-let [pos (str/index-of s needle idx)]
      (recur (+ pos (count needle)) (inc cnt))
      cnt)))

(defn- html-balanced?
  "Verify HTML has doctype, single html/head/body/main, and balanced sections."
  [html-str]
  (and (str/starts-with? html-str "<!doctype html>")
       (= (count-occurrences html-str "<section ")
          (count-occurrences html-str "</section>"))
       (= (+ (count-occurrences html-str "<ul>")
             (count-occurrences html-str "<ul "))
          (count-occurrences html-str "</ul>"))
       (str/includes? html-str "</html>")))

(defn- unescaped-brace-balance
  "Return brace depth of tex-str ignoring escaped \\{ and \\} tokens."
  [tex-str]
  (let [n (count tex-str)]
    (loop [i 0 depth 0]
      (if (>= i n)
        depth
        (let [ch (.charAt tex-str i)]
          (cond
            (= ch \\) (recur (+ i 2) depth)
            (= ch \{) (recur (inc i) (inc depth))
            (= ch \}) (recur (inc i) (dec depth))
            :else (recur (inc i) depth)))))))

(defn- latex-balanced?
  "Verify LaTeX has balanced braces and matched begin/end environments."
  [tex-str]
  (and (zero? (unescaped-brace-balance tex-str))
       (= (count-occurrences tex-str "\\begin{itemize}")
          (count-occurrences tex-str "\\end{itemize}"))
       (str/includes? tex-str "\\begin{document}")
       (str/includes? tex-str "\\end{document}")))

(defn- all-formats-valid?
  "Verify all 5 render-cv formats succeed and satisfy output invariants."
  [cv]
  (let [html-out (render/render :html cv)
        latex-out (render/render :latex cv)
        md-out (render/render :markdown cv)
        jld-out (render/render :json-ld cv)
        site-out (render/render :site cv)]
    (and (html-balanced? html-out)
         (not (str/includes? html-out "<script>alert"))
         (latex-balanced? (:tex latex-out))
         (string? (:bib latex-out))
         (str/starts-with? md-out "---\n")
         (:ok? (io/parse-input :json-ld jld-out))
         (every? #(contains? site-out %)
                 ["index.html" "cv.json" "cv.tex" "cv.bib" "style.css"]))))

(defspec adversarial-render-all-tiers-pbt 60
  (prop/for-all [tier (gen/elements gens/tiers)
                 adv (gen/elements adversarial-strings)
                 bundle (gens/gen-cv-bundle :junior)]
                (let [cv (if (= tier :junior)
                           (:cv/canonical bundle)
                           (gens/generate-cv tier {:seed 31 :size 15}))]
                  (all-formats-valid? (inject-adversarial cv adv)))))

(deftest latex-and-html-escaping-invariants-test
  (testing "All reserved LaTeX and HTML characters escape safely"
    (let [raw "%&$_{}~^\\"
          tex (latex/escape-latex raw)
          htm (html/escape-html "<&\"'>")]
      (is (= (str "\\%\\&\\$\\_\\{\\}"
                  "\\textasciitilde{}\\textasciicircum{}\\textbackslash{}")
             tex))
      (is (= "&lt;&amp;&quot;&#39;&gt;" htm))
      (is (zero? (unescaped-brace-balance tex))))))

(deftest custom-format-extensibility-test
  (testing "render-cv multimethod throws clear ex-info on unknown format"
    (let [cv (gens/generate-cv :student {:seed 5 :size 10})]
      (is (thrown-with-msg? #?(:clj clojure.lang.ExceptionInfo
                               :cljs js/Error)
                            #"Unsupported render format"
                            (render/render :docx cv))))))

(defn- visibility-test-items
  "Build visible and hidden HistoryItems for renderer checks."
  [vis-hl hid-hl hid-role]
  [{:item/uuid (random-uuid) :output/display? true
    :history/type :work :history/title "Principal Engineer"
    :history/organization {:org/name "Analytical Labs"}
    :history/start-date "2022-01"
    :history/highlights
    [{:item/uuid (random-uuid) :highlight/text vis-hl :output/display? true}
     {:item/uuid (random-uuid) :highlight/text hid-hl :output/display? false}]}
   {:item/uuid (random-uuid) :output/display? false
    :history/type :work :history/title hid-role
    :history/organization {:org/name "Secret Org"}
    :history/start-date "2020-01"}])

(defn- visibility-and-order-cv
  "Build a CanonicalCV fixture testing highlights, display?, and title-order."
  [vis-hl hid-hl hid-role title-order]
  {:cv/id :vis-test :cv/title "Visibility Test CV" :cv/schema-version 1
   :cv/style {:theme :modern-minimal :layout :single-column
              :title-order title-order
              :font {:heading "Inter" :body "Inter" :mono "IBM Plex Mono"}}
   :cv/person {:person/name "Ada Lovelace" :person/email "ada@example.org"}
   :cv/sections [{:section/id :work
                  :section/items
                  (visibility-test-items vis-hl hid-hl hid-role)}]})

(defn- order-headings-match?
  "Verify primary/subtitle order matches title-order across all renderers."
  [htm tex md pdf-it title-order]
  (let [exp-pri (if (= :position-first title-order)
                  "Principal Engineer" "Analytical Labs")
        exp-sub (if (= :position-first title-order)
                  "Analytical Labs" "Principal Engineer")
        exp-htm (str "<div class=\"cv-item-title\"><strong>" exp-pri
                     "</strong><span class=\"cv-dates\">2022-01 &ndash; Present"
                     "</span></div><div class=\"cv-item-sub\">"
                     "<em class=\"cv-subtitle\">" exp-sub "</em></div>")]
    (and (= exp-pri (:pdf/title pdf-it))
         (= exp-sub (:pdf/subtitle pdf-it))
         (str/includes? htm exp-htm)
         (str/includes? tex (str "\\cventry{" exp-pri "}{" exp-sub "}"))
         (str/includes? md (str "- **" exp-pri "** - " exp-sub)))))

(defn- renders-respect-visibility-and-order?
  "Check HTML, LaTeX, Markdown, React-PDF, and cv-blocks outputs."
  [vis-hl hid-hl hid-role title-order]
  (let [cv (visibility-and-order-cv vis-hl hid-hl hid-role title-order)
        htm (render/render :html cv)
        tex (:tex (render/render :latex cv))
        md (render/render :markdown cv)
        pdf-m (rp/canonical->pdf-model cv {})
        pdf-it (first (get-in pdf-m [:pdf/sections 0 :pdf/items]))
        all-txt (str htm "\n" tex "\n" md "\n" (pr-str pdf-m))]
    (and (html-balanced? htm) (latex-balanced? tex)
         (str/includes? htm vis-hl) (str/includes? tex vis-hl)
         (str/includes? md vis-hl) (= [vis-hl] (:pdf/highlights pdf-it))
         (not (str/includes? all-txt hid-hl))
         (not (str/includes? all-txt hid-role))
         (order-headings-match? htm tex md pdf-it title-order)
         #?(:clj true
            :cljs (let [tree (pr-str (cv-blocks/cv-preview cv))]
                    (and (str/includes? tree vis-hl)
                         (not (str/includes? tree hid-hl))))))))

(defspec render-visibility-and-title-order-pbt 30
  (prop/for-all [title-order (gen/elements [:institution-first :position-first])
                 suffix (gen/not-empty gen/string-alphanumeric)]
                (renders-respect-visibility-and-order?
                 (str "VisibleWin" suffix)
                 (str "HiddenSecret" suffix)
                 (str "HiddenRole" suffix)
                 title-order)))

(defspec all-latex-templates-valid-pbt 40
  (prop/for-all [tpl (gen/elements [:editorial-two-col :classic-academic
                                    :moderncv-banking :awesome-accent
                                    :jake-ats])
                 adv (gen/elements adversarial-strings)
                 bundle (gens/gen-cv-bundle :junior)]
                (let [cv (inject-adversarial (:cv/canonical bundle) adv)
                      tex (latex/render-tex cv {:latex-template tpl})
                      alt (latex/render-tex cv {:latex-template
                                                :classic-academic})
                      doc-idx #(str/index-of % "\\cvheader{")]
                  (and (latex-balanced? tex)
                       (= (subs tex (doc-idx tex))
                          (subs alt (doc-idx alt)))
                       (str/includes? tex "\\setlength{\\parindent}{0pt}")
                       (or (= tpl :classic-academic)
                           (str/includes?
                            tex "\\newcommand{\\cvsection}[1]{\\par\\vspace"))
                       (= (count-occurrences tex "\\begin{cvhighlights}")
                          (count-occurrences tex "\\end{cvhighlights}"))))))

(defspec html-two-col-and-subrow-pbt 30
  (prop/for-all [ly (gen/elements [nil :two-col :single-col])
                 bundle (gens/gen-cv-bundle :junior)]
                (let [cv (assoc-in (:cv/canonical bundle)
                                   [:cv/style :layout] ly)
                      htm (html/render-html cv)
                      t-idx (str/index-of htm "class=\"cv-item-title\"")
                      s-idx (str/index-of htm "class=\"cv-item-sub\"")]
                  (and (html-balanced? htm)
                       (= (not= ly :single-col)
                          (str/includes? htm "class=\"cv-columns\""))
                       (number? t-idx)
                       (number? s-idx)
                       (< t-idx s-idx)))))

(deftest latex-config-specs-and-rule-options-test
  (testing "LaTeX config metadata has help and rule toggle/spacing take effect"
    (is (every? #(and (keyword? (:cfg/key %))
                      (not (str/blank? (:cfg/label %)))
                      (not (str/blank? (:cfg/help %))))
                tpl/latex-config-specs))
    (let [cv {:cv/id "cfg" :cv/person {:person/name "Ada"}
              :cv/sections [{:section/id :work
                             :section/items [{:history/title "Eng"}]}]}
          with-rule (latex/render-tex
                     cv {:latex-config {:section-rule? true
                                        :rule-space-pt 9
                                        :custom-preamble "% custom-ok"}})
          no-rule (latex/render-tex
                   cv {:latex-config {:section-rule? false
                                      :rule-space-pt 2}})]
      (is (str/includes? with-rule "\\newcommand{\\cvrule}[1]{#1}"))
      (is (str/includes? with-rule "\\nobreak\\vspace{9pt}"))
      (is (str/includes? with-rule "% custom-ok"))
      (is (str/includes? no-rule "\\newcommand{\\cvrule}[1]{}"))
      (is (str/includes? no-rule "\\nobreak\\vspace{2pt}")))))

(defspec latex-config-preserves-invariant-body-pbt 30
  (prop/for-all [rule? gen/boolean
                 rspace (gen/choose 0 18)
                 sspace (gen/choose 2 18)
                 bundle (gens/gen-cv-bundle :junior)]
                (let [cv (:cv/canonical bundle)
                      a-cfg {:latex-config {:section-rule? rule?
                                            :rule-space-pt rspace}}
                      b-cfg {:latex-config {:section-space-pt sspace}}
                      a (latex/render-tex cv a-cfg)
                      b (latex/render-tex cv b-cfg)
                      idx #(str/index-of % "\\cvheader{")
                      vspace-cmd (str "\\nobreak\\vspace{" rspace "pt}")]
                  (and (latex-balanced? a)
                       (= (subs a (idx a)) (subs b (idx b)))
                       (str/includes? a vspace-cmd)))))

(deftest html-color-parity-and-print-css-test
  (testing "HTML export resolves design colors, emits vars, exact print CSS, and full contacts"
    (let [cv {:cv/id :color-parity
              :cv/title "Color Parity CV"
              :cv/schema-version 1
              :cv/style {:theme :zenburn-cv :layout :single-col}
              :cv/person {:person/name "Ada Lovelace"
                          :person/email "ada@example.org"
                          :person/phone "+41 44 555 0101"
                          :person/location "Zurich"
                          :person/website "https://ada.dev"}
              :cv/sections [{:section/id :work
                             :section/items [{:history/title "Engineer"}]}]}
          htm (html/render-html cv)
          sw-css (html/render-css {:design :swiss-editorial})]
      (is (str/includes? htm "--cv-sheet-bg:#3f3f3f;"))
      (is (str/includes? htm "--cv-text:#dcdccc;"))
      (is (str/includes? htm "--cv-muted:#9fc59f;"))
      (is (str/includes? htm "--cv-item-title:#efdcbc;"))
      (is (str/includes? htm "--cv-top-border:transparent;"))
      (is (str/includes? htm "print-color-adjust:exact"))
      (is (str/includes? htm "-webkit-print-color-adjust:exact"))
      (is (str/includes? htm "#cv-sheet{margin:0;padding:12mm;max-width:none;background:var(--cv-sheet-bg)}"))
      (is (not (str/includes? htm "background:#fff")))
      (is (str/includes? htm "+41 44 555 0101"))
      (is (str/includes? htm "https://ada.dev"))
      (is (str/includes? sw-css "--cv-top-border:#dc2626;"))
      (is (str/includes? sw-css "border-top:4px solid var(--cv-top-border)")))))

(deftest html-security-and-modern-css-test
  (testing "Document date XSS, font injection, </style> breakout, viewport, CSP, and modern CSS"
    (let [cv {:cv/id :sec-test
              :cv/title "Security CV"
              :cv/schema-version 1
              :cv/style {:layout :two-col
                         :font {:body "Inter;color:red}<script>\\x"
                                :heading "Georgia{bad}"}}
              :cv/person {:person/name "Ada Lovelace"}
              :cv/sections
              [{:section/id :documents
                :section/items
                [{:document/name "Paper"
                  :document/venue "JACM"
                  :document/date "2024<img src=x onerror=alert(1)>"}]}]}
          htm (html/render-html cv)
          custom-htm (html/render-html
                      cv {:css "body{color:red}</style><script>alert(1)</script>"})]
      (is (html-balanced? htm))
      (is (str/includes? htm "2024&lt;img src=x onerror=alert(1)&gt;"))
      (is (not (str/includes? htm "<img src=x")))
      (is (not (str/includes? htm "Inter;color:red}")))
      (is (not (str/includes? htm "Georgia{bad}")))
      (is (str/includes? htm "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"))
      (is (str/includes? htm "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:;\">"))
      (is (str/includes? htm "#cv-sheet{container-type:inline-size}"))
      (is (str/includes? htm "@container (inline-size < 640px)"))
      (is (not (str/includes? htm "@media (max-width:640px)")))
      (is (str/includes? htm "<ul role=\"list\">"))
      (is (str/includes? htm "break-inside:avoid"))
      (is (str/includes? htm "break-after:avoid"))
      (is (not (str/includes? htm ";color-adjust:exact")))
      (is (not (str/includes? custom-htm "</style><script>alert(1)")))
      (is (str/includes? custom-htm "<\\/style>")))))

(deftest site-nav-and-viewport-test
  (testing "Static site includes viewport meta, primary nav outside main with aria-current, and no duplicate subpage headings"
    (let [cv {:cv/id :site-test
              :cv/title "Site CV"
              :cv/schema-version 1
              :cv/person {:person/name "Ada Lovelace"}
              :cv/sections
              [{:section/id :projects
                :section/items [{:project/name "Analytical Engine"}]}
               {:section/id :documents
                :section/items [{:document/name "Notes on the Engine"
                                 :document/date "1843"}]}]}
          site-map (render/render :site cv)
          idx (get site-map "index.html")
          proj (get site-map "projects.html")
          pub (get site-map "publications.html")]
      (doseq [[fname page href] [["index.html" idx "index.html"]
                                 ["projects.html" proj "projects.html"]
                                 ["publications.html" pub "publications.html"]]]
        (is (str/includes? page "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">")
            fname)
        (is (str/includes? page "<nav class=\"cv-nav\" aria-label=\"Primary\">")
            fname)
        (is (str/includes? page (str "href=\"" href "\" aria-current=\"page\""))
            fname)
        (is (< (str/index-of page "</nav>")
               (str/index-of page "<main id=\"cv-sheet\">"))
            fname))
      (is (str/includes? proj "<h1>Projects</h1>"))
      (is (not (str/includes? proj "<h2>Projects</h2>")))
      (is (str/includes? pub "<h1>Publications</h1>"))
      (is (not (str/includes? pub "<h2>Documents</h2>"))))))

(defn- date-align-fixture-cv
  []
  {:cv/id :date-align
   :cv/title "Date Align CV"
   :cv/schema-version 1
   :cv/style {:theme :modern-minimal :layout :single-col}
   :cv/person {:person/name "Ada Lovelace"}
   :cv/sections
   [{:section/id :work
     :section/items [{:history/title "Staff Engineer"
                      :history/organization {:org/name "Acme"}
                      :history/start-date "2023-01"
                      :history/end-date "2025-01"}]}
    {:section/id :projects
     :section/items [{:project/name "Easy CV"
                      :project/start-date "2024-01"
                      :project/end-date "2024-12"}]}]})

(deftest date-aligned-with-title-test
  (testing "Dates align on the title row for subtitle and no-subtitle entries"
    (let [cv (date-align-fixture-cv)
          htm (html/render-html cv)
          ed-tex (latex/render-tex cv {:latex-template :editorial-two-col})]
      (is (str/includes?
           htm
           (str ".cv-item-title{display:flex;justify-content:space-between;"
                "align-items:baseline;gap:.5rem}")))
      (is (str/includes?
           htm
           (str "<div class=\"cv-item-title\"><strong>Acme</strong>"
                "<span class=\"cv-dates\">2023-01 &ndash; 2025-01</span></div>"
                "<div class=\"cv-item-sub\"><em class=\"cv-subtitle\">"
                "Staff Engineer</em></div>")))
      (is (str/includes?
           htm
           (str "<div class=\"cv-item-title\"><strong>Easy CV</strong>"
                "<span class=\"cv-dates\">2024-01 &ndash; 2024-12</span>"
                "</div></li>")))
      (is (= 1 (count-occurrences htm "class=\"cv-item-sub\"")))
      (is (str/includes?
           ed-tex
           (str "\\newcommand{\\cventry}[4]{\\par\\noindent"
                "\\textbf{\\color{cvlink}#1}"
                "\\cvif{#3}{\\hfill\\textbf{#3}}"
                "\\cvif{#2}{\\par\\noindent\\textit{#2}}")))
      #?(:cljs
         (let [tree (pr-str (cv-blocks/cv-preview cv))]
           (is (str/includes? tree "\"2023-01 — 2025-01\""))
           (is (str/includes? tree "\"2024-01 — 2024-12\"")))))))

(defn- project-link-cv
  []
  {:cv/id :project-links
   :cv/title "Project Links"
   :cv/schema-version schema/schema-version
   :cv/style {:theme :modern-minimal :layout :single-column
              :font {:heading "Inter" :body "Inter" :mono "monospace"}}
   :cv/person {:person/name "Ada Lovelace" :person/email "ada@example.org"}
   :cv/sections
   [{:section/id :projects
     :section/items
     [{:item/uuid #uuid "55555555-5555-4555-8555-555555555555"
       :item/type :project
       :project/name "Easy CV"
       :project/description "Reusable facts"
       :project/url "https://example.com"
       :project/highlights [{:highlight/text "Visible highlight"}
                            {:highlight/text "Hidden highlight"
                             :output/display? false}]
       :project/links [{:link/label "Docs"
                        :link/url "https://example.com/docs"}
                       {:link/label "Unsafe"
                        :link/url "javascript:alert(1)"}]}]}]})

(deftest project-links-and-highlights-render-everywhere-test
  (testing "All renderers emit safe links and only visible project highlights"
    (let [cv (project-link-cv)
          htm (render/render :html cv)
          md (render/render :markdown cv)
          tex (:tex (render/render :latex cv))
          pdf (rp/canonical->pdf-model cv {})
          pdf-item (get-in pdf [:pdf/sections 0 :pdf/items 0])
          jld (render/render :json-ld cv)
          facts-result (io/parse-input :json-ld jld {:target :facts})
          project (first (filter #(contains? % :project/name)
                                 (:io/data facts-result)))]
      (is (str/includes? htm "href=\"https://example.com/docs\""))
      (is (str/includes? htm ">Docs</a>"))
      (is (str/includes? md "[Docs](https://example.com/docs)"))
      (is (str/includes? tex "\\href{https://example.com/docs}{Docs}"))
      (is (= ["Visible highlight"] (:pdf/highlights pdf-item)))
      (is (= [{:pdf/link-label "Project" :pdf/link-url "https://example.com"}
              {:pdf/link-label "Docs" :pdf/link-url "https://example.com/docs"}]
             (:pdf/links pdf-item)))
      (is (m/validate rp/ReactPdfDoc pdf))
      (is (:ok? facts-result))
      (is (= ["Visible highlight"] (schema/visible-highlights project)))
      (is (= "https://example.com/docs"
             (:link/url (second (schema/project-links project)))))
      (doseq [output [htm md tex jld]]
        (is (str/includes? output "Visible highlight"))
        (is (not (str/includes? output "Hidden highlight")))
        (is (not (str/includes? output "javascript:"))))
      #?(:cljs
         (let [tree (pr-str (cv-blocks/cv-preview cv))]
           (is (str/includes? tree "https://example.com/docs"))
           (is (str/includes? tree "Visible highlight"))
           (is (not (str/includes? tree "Hidden highlight")))
           (is (not (str/includes? tree "javascript:"))))))))
