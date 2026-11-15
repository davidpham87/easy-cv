(ns easy-cv.core.render.latex-templates
  "CSS-like LaTeX preamble themes over a single invariant semantic core body."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]))

(def latex-template-options
  "Ordered vector of selectable LaTeX formatter templates."
  [{:tpl/key :editorial-two-col
    :tpl/label "Editorial Two-Col (DavidPham)"}
   {:tpl/key :classic-academic
    :tpl/label "Classic Academic"}
   {:tpl/key :moderncv-banking
    :tpl/label "ModernCV Banking"}
   {:tpl/key :awesome-accent
    :tpl/label "Awesome Accent"}
   {:tpl/key :jake-ats
    :tpl/label "Compact ATS (Jake)"}])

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

(defn- classic-macros
  []
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{#1}}\\cvif{#2}{\\\\\\small #2}\\end{center}\\par"
       "\\cvif{#3}{#3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\section*{#1}}\n"
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#2}{ --- #2}\\cvif{#3}{\\hfill #3}"
       "\\cvif{#4}{\\\\#4}\\par\\vspace{3pt}}\n"))

(defn- editorial-macros
  []
  (str "\\newcommand{\\cvheader}[3]{\\noindent"
       "{\\LARGE\\textbf{\\color{cvink}#1}}"
       "\\cvif{#2}{\\\\\\small #2}\\par\\vspace{3pt}{\\color{black}\\hrule}"
       "\\vspace{5pt}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\vspace{6pt}"
       "{\\color{cvaccent}\\large\\bfseries #1}\\par\\vspace{1.5pt}"
       "{\\color{black}\\hrule height 0.5pt}\\vspace{4pt}}\n"
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{\\color{cvlink}#1}"
       "\\cvifempty{#2}{\\cvif{#3}{\\hfill\\textbf{#3}}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}"
       "\\cvif{#3}{\\hfill\\textbf{#3}}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{3pt}}\n"))

(defn- banking-macros
  []
  (str "\\newcommand{\\cvheader}[3]{\\noindent"
       "{\\LARGE\\textbf{\\color{cvaccent}#1}}"
       "\\cvif{#2}{\\\\\\small\\color{cvink!80} #2}\\par\\vspace{4pt}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\vspace{7pt}"
       "{\\color{cvaccent}\\large\\bfseries\\MakeUppercase{#1}}\\par"
       "\\vspace{1.5pt}{\\color{cvaccent}\\hrule height 0.8pt}\\vspace{4pt}}\n"
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#3}{\\hfill\\textbf{\\color{cvaccent}#3}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{3pt}}\n"))

(defn- awesome-macros
  []
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{\\color{cvink}#1}}"
       "\\cvif{#2}{\\\\\\small\\color{cvaccent} #2}\\end{center}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{4pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\vspace{7pt}"
       "\\noindent\\textcolor{cvaccent}{\\rule[-1.5pt]{3pt}{11pt}}"
       "\\hspace{6pt}{\\large\\bfseries #1}\\par\\vspace{1.5pt}"
       "{\\color{cvink!25}\\hrule height 0.5pt}\\vspace{4pt}}\n"
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{\\color{cvink}#1}"
       "\\cvif{#3}{\\hfill\\textcolor{cvink!75}{#3}}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{3pt}}\n"))

(defn- ats-macros
  []
  (str "\\newcommand{\\cvheader}[3]{\\begin{center}"
       "{\\LARGE\\textbf{#1}}\\cvif{#2}{\\\\\\small #2}\\end{center}"
       "\\cvif{#3}{\\cvsection{Profile}\\noindent #3\\par\\vspace{3pt}}}\n"
       "\\newcommand{\\cvsection}[1]{\\vspace{5pt}"
       "{\\bfseries\\large\\MakeUppercase{#1}}\\par\\vspace{1pt}"
       "{\\color{black}\\hrule height 0.4pt}\\vspace{3pt}}\n"
       "\\newcommand{\\cventry}[4]{\\par\\noindent\\textbf{#1}"
       "\\cvif{#3}{\\hfill #3}"
       "\\cvif{#2}{\\par\\noindent\\textit{#2}}"
       "\\cvif{#4}{\\par\\noindent #4}\\par\\vspace{2pt}}\n"))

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
  [engine-pkgs margin {:keys [accent link ink]}]
  (str engine-pkgs
       "\\usepackage[" margin "]{geometry}\n"
       "\\usepackage{xcolor}\n\\usepackage{amssymb}\n"
       "\\usepackage{hyperref}\n"
       "\\definecolor{cvaccent}{HTML}{" accent "}\n"
       "\\definecolor{cvlink}{HTML}{" link "}\n"
       "\\definecolor{cvink}{HTML}{" ink "}\n"
       "\\hypersetup{colorlinks=true,urlcolor=cvlink,linkcolor=cvlink}\n"
       "\\newcommand{\\cvif}[2]{\\if\\relax\\detokenize{#1}\\relax"
       "\\else#2\\fi}\n"
       "\\newcommand{\\cvifempty}[2]{\\if\\relax\\detokenize{#1}\\relax"
       "#2\\fi}\n"))

(defn build-theme-preamble
  "Generate CSS-like LaTeX preamble redefining layout and styling macros."
  [{:keys [template-key canonical engine-pkgs opts]}]
  (let [cfg (get template-configs template-key
                 (:classic-academic template-configs))
        cols (resolve-colors canonical opts (:default-accent cfg))]
    (str "\\documentclass[" (:pt cfg) ",a4paper]{article}\n"
         (preamble-packages engine-pkgs (:margin cfg) cols)
         ((:macros-fn cfg))
         (shared-cv-macros (:hl cfg))
         (column-env-macros (:two-col? cfg))
         "\\pagestyle{empty}\n\\begin{document}\n"
         (when (:sans? cfg) "\\sffamily\n")
         "\\color{cvink}\n\n")))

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

(defn- render-projects-semantic
  [esc-fn date-fn visible]
  (str (apply str
              (for [it visible]
                (str "\\cvproject{" (esc-fn (:project/name it)) "}{"
                     (or (date-fn it) "") "}{"
                     (esc-fn (:project/description it)) "}\n")))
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
