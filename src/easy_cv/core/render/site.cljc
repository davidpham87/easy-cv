(ns easy-cv.core.render.site
  "Pure .cljc static portfolio website generator for multi-file export."
  (:require [easy-cv.core.io :as io]
            [easy-cv.core.render.html :as html]
            [easy-cv.core.render.latex :as latex]))

(def ^:private nav-links
  [["index.html" "Overview"]
   ["projects.html" "Projects"]
   ["publications.html" "Publications"]
   ["cv.json" "JSON-LD"]
   ["cv.tex" "LaTeX"]])

(defn- nav-bar
  "Build shared HTML navigation links for generated static site pages."
  [current-href]
  (str "<nav class=\"cv-nav\" aria-label=\"Primary\">"
       "<ul role=\"list\">"
       (apply str
              (for [[href label] nav-links]
                (str "<li><a href=\"" href "\""
                     (when (= href current-href)
                       " aria-current=\"page\"")
                     ">" label "</a></li>")))
       "</ul></nav>"))

(defn- wrap-subpage
  "Wrap a filtered CanonicalCV section page in standalone HTML5."
  [current-href title heading body-html]
  (str "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
       "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"
       "<title>" (html/escape-html title) "</title>"
       "<link rel=\"stylesheet\" href=\"style.css\"></head>"
       "<body>"
       (nav-bar current-href)
       "<main id=\"cv-sheet\">"
       "<h1>" (html/escape-html heading) "</h1>"
       body-html
       "</main></body></html>"))

(defn- subpage-section-html
  "Render a single named section from CanonicalCV for subpages."
  [canonical sec-id]
  (let [sec (some #(when (= sec-id (:section/id %)) %)
                  (:cv/sections canonical))]
    (if sec
      (html/render-section-html sec {:omit-heading? true})
      "")))

(defn render-site
  "Render CanonicalCV into a filename->content map for static deployment."
  ([canonical] (render-site canonical {}))
  ([canonical opts]
   (let [style (:cv/style canonical)
         css (html/render-css style)
         {:keys [tex bib]} (latex/render-latex canonical opts)
         pname (get-in canonical [:cv/person :person/name])
         proj-html (subpage-section-html canonical :projects)
         pub-html (subpage-section-html canonical :documents)]
     {"index.html" (html/render-html
                    canonical
                    (assoc opts :nav-html (nav-bar "index.html")))
      "projects.html" (wrap-subpage "projects.html"
                                    (str pname " - Projects")
                                    "Projects" proj-html)
      "publications.html" (wrap-subpage "publications.html"
                                        (str pname " - Publications")
                                        "Publications" pub-html)
      "cv.json" (io/export-output :json-ld canonical)
      "cv.tex" tex
      "cv.bib" bib
      "style.css" css})))
