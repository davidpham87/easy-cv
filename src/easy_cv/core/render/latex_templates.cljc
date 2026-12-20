(ns easy-cv.core.render.latex-templates
  "CSS-like LaTeX preamble themes over a single invariant semantic core body."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]))

(def latex-template-options
  "Ordered vector of selectable LaTeX formatter templates."
  [{:tpl/key :editorial-two-col
    :tpl/label "Editorial Two-Col"}
   {:tpl/key :classic-academic
    :tpl/label "Classic Academic"}
   {:tpl/key :moderncv-banking
    :tpl/label "ModernCV Banking"}
   {:tpl/key :awesome-accent
    :tpl/label "Awesome Accent"}
   {:tpl/key :jake-ats
    :tpl/label "Compact ATS (Jake)"}])

(def default-latex-config
  "Default user-editable LaTeX preamble component settings."
  {:section-rule? true
   :rule-space-pt 6
   :section-space-pt 7
   :entry-gap-pt 4
   :margin-mm nil
   :font-size :auto
   :column-mode :auto
   :custom-preamble ""})

(def latex-config-specs
  "Configurable LaTeX CV parameters with UI metadata and inline help."
  [{:cfg/key :section-rule? :cfg/kind :boolean :cfg/label "Rule Below Section"
    :cfg/help (str "Toggle the horizontal \\hrule drawn below each \\cvsection"
                   " heading (and header rule) via the \\cvrule macro.")}
   {:cfg/key :rule-space-pt :cfg/kind :number :cfg/min 0 :cfg/max 24
    :cfg/label "Space Below Rule (pt)"
    :cfg/help (str "Vertical gap (\\vspace{...pt}) inserted directly beneath"
                   " the section rule before entries begin.")}
   {:cfg/key :section-space-pt :cfg/kind :number :cfg/min 0 :cfg/max 24
    :cfg/label "Space Above Section (pt)"
    :cfg/help "Vertical space added above each \\cvsection heading."}
   {:cfg/key :entry-gap-pt :cfg/kind :number :cfg/min 0 :cfg/max 18
    :cfg/label "Entry Spacing (pt)"
    :cfg/help "Vertical gap after each \\cventry or \\cvproject block."}
   {:cfg/key :margin-mm :cfg/kind :opt-number :cfg/min 6 :cfg/max 30
    :cfg/label "Page Margin (mm)"
    :cfg/help (str "Override geometry page margins in millimeters (leave"
                   " blank to keep the active template default).")}
   {:cfg/key :font-size :cfg/kind :select :cfg/label "Font Size"
    :cfg/options [[:auto "Template Default"] ["9pt" "9 pt"] ["10pt" "10 pt"]
                  ["10.5pt" "10.5 pt"] ["11pt" "11 pt"] ["12pt" "12 pt"]]
    :cfg/help "Overrides the base \\documentclass[...]{article} point size."}
   {:cfg/key :column-mode :cfg/kind :select :cfg/label "Column Layout"
    :cfg/options [[:auto "Template Default"] [:two-col "Two Columns"]
                  [:single-col "Single Column"]]
    :cfg/help (str "Override cvmaincol/cvsidecol split vs full-width"
                   " single-column flow without changing document body.")}
   {:cfg/key :custom-preamble :cfg/kind :textarea
    :cfg/label "Custom Preamble Macros (.tex)"
    :cfg/help (str "Appended before \\begin{document}; use \\renewcommand"
                   "{\\cvsection}[1]{...} or \\definecolor to customize.")}])

(def ^:private section-titles
  {:work "Professional Experience"
   :education "Education"
   :volunteer "Volunteer & Service"
   :projects "Projects"
   :skills "Skills"
   :documents "Publications & Documents"
   :hobbies "Interests & Hobbies"})

(def ^:private side-section-ids
  #{:education :documents :skills :hobbies})

(defn- clean-hex
  "Normalize #RRGGBB string to uppercase 6-char hex, or return fallback."
  [hex fallback]
  (let [raw (str/replace (or hex "") #"^#" "")]
    (if (re-matches #"[0-9a-fA-F]{6}" raw) (str/upper-case raw) fallback)))

(defn- resolve-colors
  [canonical opts default-accent]
  (let [accent (or (get-in opts [:colors :accent])
                   (get-in canonical [:cv/style :colors :accent]))]
    {:accent (clean-hex accent default-accent)
     :link "1E3A8A"
     :ink "1F2937"}))

(defn- shared-cv-macros
  [hl-cmd]
  (str "\\newenvironment{cvhighlights}{\\begin{itemize}}{\\end{itemize}}\n"
       "\\newcommand{\\cvhighlight}[1]{" hl-cmd " #1}\n"
       "\\newcommand{\\cvproject}[3]{\\cventry{#1}{}{#2}{#3}}\n"
       "\\newcommand{\\cvskill}[2]{\\textbf{#1}\\cvif{#2}{ (#2)}}\n"
       "\\newcommand{\\cvskillsblock}[1]{\\noindent #1\\par\\vspace{4pt}}\n"
       "\\newenvironment{cvlist}{\\begin{itemize}}{\\end{itemize}}\n"
       "\\newcommand{\\cvdocument}[4]{\\item \\textbf{#1}\\cvif{#2}{ --- #2}"
       "\\cvif{#3}{ \\textit{#3}}\\cvif{#4}{ (#4)}}\n"
       "\\newcommand{\\cvhobby}[2]{\\item \\textbf{#1}\\cvif{#2}{: #2}}\n"
       "\\newcommand{\\cvgeneric}[1]{\\item #1}\n"))

(defn- column-env-macros
  [two-col?]
  (if two-col?
    (str "\\newenvironment{cvbody}{\\par\\raggedright}{}"
         "\\newenvironment{cvmaincol}{\\minipage[t]{0.56\\textwidth}"
         "\\vspace{0pt}}{\\endminipage}"
         "\\newcommand{\\cvcolbreak}{\\hfill}"
         "\\newenvironment{cvsidecol}{\\minipage[t]{0.40\\textwidth}"
         "\\vspace{0pt}}{\\endminipage}\n")
    (str "\\newenvironment{cvbody}{}{}\\newenvironment{cvmaincol}{}{}"
         "\\newenvironment{cvsidecol}{}{}\\newcommand{\\cvcolbreak}{}\n")))

(defn- clamp-num
  [v lo hi fallback]
  (if (number? v) (max lo (min hi v)) fallback))

(defn resolve-latex-config
  "Merge default, CV style, and opts :latex-config with safe numeric bounds."
  [canonical opts]
  (let [raw (merge default-latex-config
                   (get-in canonical [:cv/style :latex-config])
                   (:latex-config opts))]
    (-> raw
        (update :section-rule? #(if (nil? %) true (boolean %)))
        (update :rule-space-pt #(clamp-num % 0 24 6))
        (update :section-space-pt #(clamp-num % 0 24 7))
        (update :entry-gap-pt #(clamp-num % 0 18 4))
        (update :margin-mm #(when (number? %) (clamp-num % 6 30 %)))
        (update :custom-preamble #(str (or % ""))))))

(defn- sec-tail
  [rule-cmd rule-sp]
  (str "\\par\\nobreak\\vspace{2pt}\\cvrule{" rule-cmd "}"
       "\\nobreak\\vspace{" rule-sp "pt}}\n"))

(defn- classic-macros
  [{:keys [section-space-pt rule-space-pt entry-gap-pt]}]
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{#1}}\\cvif{#2}{\\\\\\small #2}\\end{center}\\par"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\par\\vspace{" section-space-pt "pt}"
       "\\noindent{\\large\\bfseries\\color{cvink}#1}"
       (sec-tail "{\\color{cvaccent}\\hrule height 0.4pt}" rule-space-pt)
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#2}{ --- #2}\\cvif{#3}{\\hfill #3}"
       "\\cvif{#4}{\\\\#4}\\par\\vspace{" entry-gap-pt "pt}}\n"))

(defn- editorial-macros
  [{:keys [section-space-pt rule-space-pt entry-gap-pt]}]
  (str "\\newcommand{\\cvheader}[3]{\\noindent"
       "{\\LARGE\\textbf{\\color{cvink}#1}}"
       "\\cvif{#2}{\\\\\\small #2}\\par\\vspace{3pt}"
       "\\cvrule{{\\color{black}\\hrule}}\\vspace{5pt}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\par\\vspace{" section-space-pt "pt}"
       "\\noindent{\\color{cvaccent}\\large\\bfseries #1}"
       (sec-tail "{\\color{black}\\hrule height 0.5pt}" rule-space-pt)
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{\\color{cvlink}#1}"
       "\\cvif{#3}{\\hfill\\textbf{#3}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{" entry-gap-pt "pt}}\n"))

(defn- banking-macros
  [{:keys [section-space-pt rule-space-pt entry-gap-pt]}]
  (str "\\newcommand{\\cvheader}[3]{\\noindent"
       "{\\LARGE\\textbf{\\color{cvaccent}#1}}"
       "\\cvif{#2}{\\\\\\small\\color{cvink!80} #2}\\par\\vspace{4pt}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\par\\vspace{" section-space-pt "pt}"
       "\\noindent{\\color{cvaccent}\\large\\bfseries\\MakeUppercase{#1}}"
       (sec-tail "{\\color{cvaccent}\\hrule height 0.8pt}" rule-space-pt)
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#3}{\\hfill\\textbf{\\color{cvaccent}#3}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{" entry-gap-pt "pt}}\n"))

(defn- awesome-macros
  [{:keys [section-space-pt rule-space-pt entry-gap-pt]}]
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{\\color{cvink}#1}}"
       "\\cvif{#2}{\\\\\\small\\color{cvaccent} #2}\\end{center}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\par\\vspace{" section-space-pt "pt}"
       "\\noindent\\textcolor{cvaccent}{\\rule[-1.5pt]{3pt}{11pt}}"
       "\\hspace{6pt}{\\large\\bfseries #1}"
       (sec-tail "{\\color{cvink!25}\\hrule height 0.5pt}" rule-space-pt)
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{\\color{cvink}#1}"
       "\\cvif{#3}{\\hfill\\textcolor{cvink!75}{#3}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{" entry-gap-pt "pt}}\n"))

(defn- ats-macros
  [{:keys [section-space-pt rule-space-pt entry-gap-pt]}]
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{#1}}\\cvif{#2}{\\\\\\small #2}\\end{center}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{3pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\par\\vspace{" section-space-pt "pt}"
       "\\noindent{\\bfseries\\large\\MakeUppercase{#1}}"
       (sec-tail "{\\color{black}\\hrule height 0.4pt}" rule-space-pt)
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#3}{\\hfill #3}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{" entry-gap-pt "pt}}\n"))

(def ^:private template-configs
  {:classic-academic {:margin "margin=18mm" :pt "11pt" :default-accent "1E3A8A"
                      :macros-fn classic-macros :hl "\\item"
                      :sans? false :two-col? false}
   :editorial-two-col {:margin "hmargin=10mm,vmargin=13mm" :pt "10pt"
                       :default-accent "800000" :macros-fn editorial-macros
                       :hl "\\item[$\\diamond$]" :sans? false :two-col? true}
   :moderncv-banking {:margin "margin=15mm" :pt "10.5pt"
                      :default-accent "1E3A8A" :macros-fn banking-macros
                      :hl "\\item" :sans? true :two-col? false}
   :awesome-accent {:margin "margin=14mm" :pt "10pt" :default-accent "B91C1C"
                    :macros-fn awesome-macros :hl "\\item"
                    :sans? true :two-col? false}
   :jake-ats {:margin "margin=11mm" :pt "10pt" :default-accent "111827"
              :macros-fn ats-macros :hl "\\item"
              :sans? false :two-col? false}})

(defn- preamble-packages
  [engine-pkgs margin section-rule? {:keys [accent link ink]}]
  (str engine-pkgs
       "\\usepackage[" margin "]{geometry}\n"
       "\\usepackage{xcolor}\n\\usepackage{amssymb}\n"
       "\\usepackage{hyperref}\n"
       "\\setlength{\\parindent}{0pt}\n"
       "\\definecolor{cvaccent}{HTML}{" accent "}\n"
       "\\definecolor{cvlink}{HTML}{" link "}\n"
       "\\definecolor{cvink}{HTML}{" ink "}\n"
       "\\hypersetup{colorlinks=true,urlcolor=cvlink,linkcolor=cvlink}\n"
       "\\newcommand{\\cvif}[2]{\\if\\relax\\detokenize{#1}\\relax"
       "\\else#2\\fi}\n"
       "\\newcommand{\\cvifempty}[2]{\\if\\relax\\detokenize{#1}\\relax"
       "#2\\fi}\n"
       "\\newcommand{\\cvrule}[1]{" (when section-rule? "#1") "}\n"))

(defn- resolve-two-col
  [cfg {:keys [column-mode]}]
  (case column-mode
    :two-col true
    :single-col false
    (:two-col? cfg)))

(defn- resolve-doc-geom
  [cfg {:keys [font-size margin-mm custom-preamble]}]
  {:pt (if (and (string? font-size) (re-matches #"[0-9.]+pt" font-size))
         font-size (:pt cfg))
   :margin (if margin-mm (str "margin=" margin-mm "mm") (:margin cfg))
   :extra (str/trim (or custom-preamble ""))})

(defn build-theme-preamble
  "Generate CSS-like LaTeX preamble redefining layout and styling macros."
  [{:keys [template-key canonical engine-pkgs opts]}]
  (let [cfg (get template-configs template-key
                 (:classic-academic template-configs))
        lcfg (resolve-latex-config canonical opts)
        cols (resolve-colors canonical opts (:default-accent cfg))
        {:keys [pt margin extra]} (resolve-doc-geom cfg lcfg)]
    (str "\\documentclass[" pt ",a4paper]{article}\n"
         (preamble-packages engine-pkgs margin (:section-rule? lcfg) cols)
         ((:macros-fn cfg) lcfg)
         (shared-cv-macros (:hl cfg))
         (column-env-macros (resolve-two-col cfg lcfg))
         (when-not (str/blank? extra) (str extra "\n"))
         "\\pagestyle{empty}\n\\begin{document}\n"
         (when (:sans? cfg) "\\sffamily\n") "\\color{cvink}\n\n")))

(defn- sec-title
  [id]
  (or (get section-titles id)
      (-> (name id) (str/replace "-" " ") str/capitalize)))

(defn- render-history-semantic
  [esc-fn date-fn to item]
  (let [{:keys [primary subtitle]} (schema/history-heading item to)
        hls (remove str/blank? (schema/visible-highlights item))]
    (str "\\cventry{" (esc-fn primary) "}{" (esc-fn subtitle) "}{"
         (or (date-fn item) "") "}{" (esc-fn (:history/description item)) "}\n"
         (when (seq hls)
           (str "\\begin{cvhighlights}\n"
                (apply str (map #(str "  \\cvhighlight{" (esc-fn %) "}\n") hls))
                "\\end{cvhighlights}\n")))))

(defn- render-list-item-semantic
  [esc-fn sec-id item]
  (case sec-id
    :documents (let [aus (remove str/blank? (:document/authors item))]
                 (str "  \\cvdocument{" (esc-fn (:document/name item)) "}{"
                      (esc-fn (str/join ", " aus)) "}{"
                      (esc-fn (:document/venue item)) "}{"
                      (esc-fn (:document/date item)) "}\n"))
    :hobbies (str "  \\cvhobby{" (esc-fn (:hobby/name item)) "}{"
                  (esc-fn (:hobby/description item)) "}\n")
    (str "  \\cvgeneric{" (esc-fn (pr-str item)) "}\n")))

(defn- render-project-details-semantic
  [esc-fn item]
  (let [hls (remove str/blank? (schema/visible-highlights item))
        links (schema/project-links item)]
    (str (when (seq hls)
           (str "\\begin{cvhighlights}\n"
                (apply str (map #(str "  \\cvhighlight{" (esc-fn %) "}\n") hls))
                "\\end{cvhighlights}\n"))
         (when (seq links)
           (str "\\par\\noindent\\small "
                (str/join " \\quad "
                          (map (fn [{:link/keys [label url]}]
                                 (str "\\href{" (esc-fn url) "}{"
                                      (esc-fn (or label url)) "}"))
                               links))
                "\\par\n")))))

(defn- render-projects-semantic
  [esc-fn date-fn visible]
  (str (apply str
              (for [it visible]
                (str "\\cvproject{" (esc-fn (:project/name it)) "}{"
                     (or (date-fn it) "") "}{"
                     (esc-fn (:project/description it)) "}\n"
                     (render-project-details-semantic esc-fn it))))
       "\n"))

(defn- render-skills-semantic
  [esc-fn visible]
  (str "\\cvskillsblock{"
       (str/join ", " (for [it visible]
                        (str "\\cvskill{" (esc-fn (:skill/name it)) "}{"
                             (esc-fn (:skill/level it)) "}")))
       "}\n\n"))

(defn- render-sec-semantic
  [esc-fn date-fn to {:section/keys [id items] :as sec}]
  (let [visible (filterv schema/displayable? items)]
    (when (and (schema/displayable? sec) (seq visible))
      (let [head (str "\\cvsection{" (esc-fn (sec-title id)) "}\n")]
        (cond
          (#{:work :education :volunteer} id)
          (str head (apply str (map #(render-history-semantic esc-fn date-fn
                                                              to %)
                                    visible)) "\n")
          (= :projects id)
          (str head (render-projects-semantic esc-fn date-fn visible))
          (= :skills id)
          (str head (render-skills-semantic esc-fn visible))
          :else
          (str head "\\begin{cvlist}\n"
               (apply str (map #(render-list-item-semantic esc-fn id %)
                               visible))
               "\\end{cvlist}\n\n"))))))

(defn render-core-body
  "Emit the single invariant semantic LaTeX body shared by all themes."
  [{:keys [canonical sections bib-block esc-fn date-fn opts]}]
  (let [p (:cv/person canonical)
        to (schema/resolve-title-order canonical opts)
        contact (->> [(:person/email p) (:person/location p)]
                     (remove str/blank?) (map esc-fn)
                     (str/join " \\textbar{} "))
        main-s (remove #(contains? side-section-ids (:section/id %)) sections)
        side-s (filter #(contains? side-section-ids (:section/id %)) sections)]
    (str "\\cvheader{" (esc-fn (:person/name p)) "}{" contact "}{"
         (esc-fn (:person/summary p)) "}\n\n"
         "\\begin{cvbody}\n\\begin{cvmaincol}\n"
         (apply str (map #(render-sec-semantic esc-fn date-fn to %) main-s))
         "\\end{cvmaincol}\n\\cvcolbreak\n\\begin{cvsidecol}\n"
         (apply str (map #(render-sec-semantic esc-fn date-fn to %) side-s))
         "\\end{cvsidecol}\n\\end{cvbody}\n" bib-block "\\end{document}\n")))
