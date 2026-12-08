(ns easy-cv.core.render.latex
  "Pure .cljc LaTeX (.tex + .bib) CV renderer with full special-char escaping."
  (:require [clojure.string :as str]
            [easy-cv.core.bibtex :as bibtex]
            [easy-cv.core.render.common :as common]))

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
   \^ "\\textasciicircum{}"})

(defn escape-latex
  "Escape all LaTeX special characters (%&$_{}~^\\) in a single pass."
  [s]
  (str/escape (str (or s "")) latex-char-escapes))

(defn- render-item-tex
  "Format one projected section item as a LaTeX \\item."
  [sec-id item]
  (let [{:keys [title subtitle meta detail]}
        (common/item->display sec-id item " -- ")]
    (str "\\item \\textbf{" (escape-latex title) "}"
         (when subtitle (str " --- " (escape-latex subtitle)))
         (when meta (str " \\hfill " (escape-latex meta)))
         (when detail (str "\\\\\n  " (escape-latex detail)))
         "\n")))

(defn- render-section-tex
  "Render one CanonicalCV section as a LaTeX \\section* with itemize."
  [{:section/keys [id items]}]
  (if (empty? items)
    ""
    (str "\\section*{" (escape-latex (common/section-heading id)) "}\n"
         "\\begin{itemize}\n"
         (apply str (map #(render-item-tex id %) items))
         "\\end{itemize}\n\n")))

(defn render-bib
  "Extract :documents section items and export as a BibTeX string."
  [canonical]
  (let [docs (->> (:cv/sections canonical)
                  (filter #(= :documents (:section/id %)))
                  (mapcat :section/items)
                  vec)]
    (if (seq docs)
      (bibtex/facts->bibtex docs)
      "")))

(defn- render-preamble
  "Build LaTeX document preamble."
  []
  (str "\\documentclass[11pt,a4paper]{article}\n"
       "\\usepackage[utf8]{inputenc}\n"
       "\\usepackage[T1]{fontenc}\n"
       "\\usepackage[margin=18mm]{geometry}\n"
       "\\begin{document}\n\n"))

(defn render-tex
  "Render CanonicalCV into a compilable LaTeX .tex string."
  ([canonical] (render-tex canonical {}))
  ([canonical _opts]
   (let [p (:cv/person canonical)
         body (apply str (map render-section-tex (:cv/sections canonical)))]
     (str (render-preamble)
          "\\begin{center}\n"
          "{\\LARGE\\textbf{" (escape-latex (:person/name p)) "}}\\\\\n"
          (escape-latex (:person/email p))
          (when-let [loc (:person/location p)]
            (str " \\textbar{} " (escape-latex loc)))
          "\n\\end{center}\n\n"
          (when-let [sum (:person/summary p)]
            (str (escape-latex sum) "\n\n"))
          body
          "\\end{document}\n"))))

(defn render-latex
  "Render CanonicalCV into {:tex <string> :bib <string>}."
  ([canonical] (render-latex canonical {}))
  ([canonical opts]
   {:tex (render-tex canonical opts)
    :bib (render-bib canonical)}))
