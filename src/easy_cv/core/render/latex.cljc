(ns easy-cv.core.render.latex
  "Pure .cljc LaTeX (.tex + .bib) CV renderer with full special-char escaping."
  (:require [clojure.string :as str]
            [easy-cv.core.bibtex :as bibtex]
            [easy-cv.core.schema :as schema]))

(def ^:private latex-char-escapes
  {\\ "\\textbackslash{}"
   \{ "\\{"
   \} "\\}"
   \$ "\\$"
   \& "\\&"
   \# "\\#"
   \_ "\\_"
   \% "\\%"
   \~ "\\textasciitilde{}"
   \^ "\\textasciicircum{}"
   \u00a0 "~"
   \u00a9 "\\textcopyright{}"
   \u00ae "\\textregistered{}"
   \u00b0 "\\textdegree{}"
   \u00b1 "\\textpm{}"
   \u00b7 "\\textperiodcentered{}"
   \u00d7 "\\texttimes{}"
   \u00f7 "\\textdiv{}"
   \u03bb "\\ensuremath{\\lambda}"
   \u2013 "\\textendash{}"
   \u2014 "\\textemdash{}"
   \u2018 "\\textquoteleft{}"
   \u2019 "\\textquoteright{}"
   \u201c "\\textquotedblleft{}"
   \u201d "\\textquotedblright{}"
   \u2022 "\\textbullet{}"
   \u2026 "\\textellipsis{}"
   \u20ac "\\texteuro{}"
   \u2122 "\\texttrademark{}"
   \u2190 "\\textleftarrow{}"
   \u2191 "\\textuparrow{}"
   \u2192 "\\textrightarrow{}"
   \u2193 "\\textdownarrow{}"
   \u2248 "\\ensuremath{\\approx}"
   \u2260 "\\ensuremath{\\neq}"
   \u2264 "\\ensuremath{\\leq}"
   \u2265 "\\ensuremath{\\geq}"})

(defn escape-latex
  "Escape LaTeX specials (%&$_{}~^\\) and typographic Unicode chars."
  [s]
  (str/escape (str (or s "")) latex-char-escapes))

(defn- format-dates
  "Format start and optional end dates for LaTeX output."
  [{:history/keys [start-date end-date] :as item}]
  (let [sd (or start-date (:project/start-date item) (:document/date item))
        ed (or end-date (:project/end-date item))]
    (when-not (str/blank? sd)
      (str (escape-latex sd)
           (when-not (str/blank? (or start-date (:project/start-date item)))
             (str " -- " (if (str/blank? ed) "Present" (escape-latex ed))))))))

(defn- render-highlights-tex
  "Format visible non-blank highlights as a nested LaTeX itemize block."
  [hls]
  (let [clean (remove str/blank? hls)]
    (when (seq clean)
      (str "\n  \\begin{itemize}\n"
           (apply str (map #(str "    \\item " (escape-latex %) "\n") clean))
           "  \\end{itemize}"))))

(defn- render-history-tex
  "Format one work/education/volunteer item as a LaTeX \\item."
  [title-order item]
  (let [{:keys [primary subtitle]} (schema/history-heading item title-order)
        dates (format-dates item)
        desc (:history/description item)
        hls (schema/visible-highlights item)]
    (str "\\item \\textbf{" (escape-latex primary) "}"
         (when-not (str/blank? subtitle)
           (str " --- " (escape-latex subtitle)))
         (when dates (str " \\hfill " dates))
         (when-not (str/blank? desc) (str "\\\\\n  " (escape-latex desc)))
         (render-highlights-tex hls)
         "\n")))

(defn- render-project-tex
  "Format one Project item as a LaTeX \\item."
  [item]
  (let [desc (:project/description item)]
    (str "\\item \\textbf{" (escape-latex (:project/name item)) "}"
         (when-let [d (format-dates item)] (str " \\hfill " d))
         (when-not (str/blank? desc) (str "\\\\\n  " (escape-latex desc)))
         "\n")))

(defn- render-skill-tex
  "Format one Skill item as a LaTeX \\item."
  [item]
  (let [lvl (:skill/level item)]
    (str "\\item \\textbf{" (escape-latex (:skill/name item)) "}"
         (when-not (str/blank? lvl) (str " (" (escape-latex lvl) ")"))
         "\n")))

(defn- render-doc-tex
  "Format one Document item as a LaTeX \\item."
  [item]
  (let [authors (remove str/blank? (:document/authors item))
        venue (:document/venue item)
        d (:document/date item)]
    (str "\\item \\textbf{" (escape-latex (:document/name item)) "}"
         (when (seq authors)
           (str " --- " (escape-latex (str/join ", " authors))))
         (when-not (str/blank? venue)
           (str " \\textit{" (escape-latex venue) "}"))
         (when-not (str/blank? d) (str " (" (escape-latex d) ")"))
         "\n")))

(defn- render-hobby-tex
  "Format one Hobby item as a LaTeX \\item."
  [item]
  (let [d (:hobby/description item)]
    (str "\\item \\textbf{" (escape-latex (:hobby/name item)) "}"
         (when-not (str/blank? d) (str ": " (escape-latex d)))
         "\n")))

(defn- render-generic-tex
  "Fallback LaTeX item formatter for custom section entries."
  [item]
  (str "\\item " (escape-latex (pr-str item)) "\n"))

(defn- section-tex-fn
  "Select LaTeX item formatter by section id and title-order."
  [sec-id title-order]
  (case sec-id
    (:work :education :volunteer) #(render-history-tex title-order %)
    :projects render-project-tex
    :skills render-skill-tex
    :documents render-doc-tex
    :hobbies render-hobby-tex
    render-generic-tex))

(defn- render-section-tex
  "Render one CanonicalCV section as a LaTeX \\section* with itemize."
  [title-order {:section/keys [id items] :as sec}]
  (let [visible (filterv schema/displayable? items)]
    (if (or (not (schema/displayable? sec)) (empty? visible))
      ""
      (let [heading (-> (clojure.core/name id)
                        (str/replace "-" " ")
                        str/capitalize)
            rf (section-tex-fn id title-order)]
        (str "\\section*{" (escape-latex heading) "}\n"
             "\\begin{itemize}\n"
             (apply str (map rf visible))
             "\\end{itemize}\n\n")))))

(defn render-bib
  "Extract :documents section items and export as a BibTeX string."
  [canonical]
  (let [docs (->> (:cv/sections canonical)
                  (filter #(and (= :documents (:section/id %))
                                (schema/displayable? %)))
                  (mapcat :section/items)
                  (filter schema/displayable?)
                  vec)]
    (if (seq docs)
      (bibtex/facts->bibtex docs)
      "")))

(defn- engine-preamble-pkgs
  "Return encoding and font packages appropriate for engine (:pdflatex/etc)."
  [engine]
  (case engine
    (:xelatex :lualatex) "\\usepackage{fontspec}\n"
    :pdflatex (str "\\usepackage[utf8]{inputenc}\n"
                   "\\usepackage[T1]{fontenc}\n"
                   "\\usepackage{lmodern}\n")
    (str "\\usepackage{iftex}\n"
         "\\ifTUTeX\n  \\usepackage{fontspec}\n\\else\n"
         "  \\usepackage[utf8]{inputenc}\n  \\usepackage[T1]{fontenc}\n"
         "  \\usepackage{lmodern}\n\\fi\n")))

(defn render-preamble
  "Build engine-aware LaTeX preamble (:pdflatex, :xelatex, :lualatex, or nil)."
  ([] (render-preamble {}))
  ([{:keys [engine]}]
   (str "\\documentclass[11pt,a4paper]{article}\n"
        (engine-preamble-pkgs engine)
        "\\usepackage[margin=18mm]{geometry}\n"
        "\\begin{document}\n\n")))

(defn- render-header-tex
  "Format centered person name, contact line, and optional summary."
  [{:person/keys [name email location summary]}]
  (let [contact (->> [email location]
                     (remove str/blank?)
                     (map escape-latex)
                     (str/join " \\textbar{} "))]
    (str "\\begin{center}\n"
         "{\\LARGE\\textbf{" (escape-latex name) "}}"
         (when-not (str/blank? contact) (str "\\\\\n" contact))
         "\n\\end{center}\n\n"
         (when-not (str/blank? summary)
           (str (escape-latex summary) "\n\n")))))

(defn- render-bib-block
  "Emit BibTeX directives when :bibliography? is true and bib is non-blank."
  [canonical opts]
  (when (and (:bibliography? opts) (not (str/blank? (render-bib canonical))))
    "\\nocite{*}\n\\bibliographystyle{plain}\n\\bibliography{references}\n\n"))

(defn render-tex
  "Render CanonicalCV into a compilable LaTeX .tex string."
  ([canonical] (render-tex canonical {}))
  ([canonical opts]
   (let [to (schema/resolve-title-order canonical opts)
         bib-block (render-bib-block canonical opts)
         secs (if bib-block
                (remove #(= :documents (:section/id %))
                        (:cv/sections canonical))
                (:cv/sections canonical))
         body (apply str (map #(render-section-tex to %) secs))]
     (str (render-preamble opts)
          (render-header-tex (:cv/person canonical))
          body
          bib-block
          "\\end{document}\n"))))

(defn render-latex
  "Render CanonicalCV into {:tex <string> :bib <string>}."
  ([canonical] (render-latex canonical {}))
  ([canonical opts]
   {:tex (render-tex canonical opts)
    :bib (render-bib canonical)}))
