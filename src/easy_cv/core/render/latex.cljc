(ns easy-cv.core.render.latex
  "Pure .cljc LaTeX (.tex + .bib) CV renderer with full special-char escaping."
  (:require [clojure.string :as str]
            [easy-cv.core.bibtex :as bibtex]
            [easy-cv.core.render.latex-templates :as tpl]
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

(defn- render-bib-block
  "Emit BibTeX directives when :bibliography? is true and bib is non-blank."
  [canonical opts]
  (when (and (:bibliography? opts) (not (str/blank? (render-bib canonical))))
    "\\nocite{*}\n\\bibliographystyle{plain}\n\\bibliography{references}\n\n"))

(defn- active-sections
  [canonical bib-block]
  (if bib-block
    (remove #(= :documents (:section/id %)) (:cv/sections canonical))
    (:cv/sections canonical)))

(defn resolve-template-key
  "Resolve active LaTeX formatter template from opts or CanonicalCV style."
  [canonical opts]
  (or (:latex-template opts)
      (get-in canonical [:cv/style :latex-template])
      :classic-academic))

(defmulti render-latex-template
  "Polymorphic LaTeX theme preamble renderer dispatching on template keyword."
  (fn [tpl-key _ctx] tpl-key))

(defmethod render-latex-template :default
  [tpl-key ctx]
  (str (tpl/build-theme-preamble (assoc ctx :template-key tpl-key))
       (tpl/render-core-body ctx)))

(defn render-tex
  "Render CanonicalCV into a compilable LaTeX .tex string."
  ([canonical] (render-tex canonical {}))
  ([canonical opts]
   (let [bib-block (render-bib-block canonical opts)
         secs (active-sections canonical bib-block)
         tpl-key (resolve-template-key canonical opts)]
     (render-latex-template
      tpl-key
      {:canonical canonical
       :opts opts
       :sections secs
       :bib-block bib-block
       :engine-pkgs (engine-preamble-pkgs (:engine opts))
       :esc-fn escape-latex
       :date-fn format-dates}))))

(defn render-latex
  "Render CanonicalCV into {:tex <string> :bib <string>}."
  ([canonical] (render-latex canonical {}))
  ([canonical opts]
   {:tex (render-tex canonical opts)
    :bib (render-bib canonical)}))
