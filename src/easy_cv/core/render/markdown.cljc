(ns easy-cv.core.render.markdown
  "Pure .cljc GitHub-Flavored Markdown CV renderer with YAML frontmatter."
  (:require [clojure.string :as str]
            [easy-cv.core.render.common :as common]))

(defn- escape-md-line
  "Collapse newlines in single-line Markdown headings and bullets."
  [s]
  (-> (str (or s ""))
      (str/replace #"[\r\n]+" " ")
      str/trim))

(defn- render-item-md
  "Format one projected section item as a Markdown bullet."
  [sec-id item]
  (let [{:keys [title subtitle meta detail]}
        (common/item->display sec-id item " -- ")]
    (str "- **" (escape-md-line title) "**"
         (when subtitle (str " - " (escape-md-line subtitle)))
         (when meta (str " (" (escape-md-line meta) ")"))
         (when detail (str ": " (escape-md-line detail)))
         "\n")))

(defn- render-section-md
  "Render one CanonicalCV section as Markdown."
  [{:section/keys [id items]}]
  (if (empty? items)
    ""
    (str "## " (common/section-heading id) "\n\n"
         (apply str (map #(render-item-md id %) items))
         "\n")))

(defn- render-frontmatter
  "Build YAML frontmatter header for Markdown CV export."
  [canonical]
  (let [p (:cv/person canonical)
        style (:cv/style canonical)]
    (str "---\n"
         "title: " (pr-str (escape-md-line (:cv/title canonical))) "\n"
         "author: " (pr-str (escape-md-line (:person/name p))) "\n"
         "theme: " (name (:theme style)) "\n"
         "layout: " (name (:layout style)) "\n"
         "---\n\n")))

(defn render-markdown
  "Render CanonicalCV into a GFM Markdown string with YAML frontmatter."
  ([canonical] (render-markdown canonical {}))
  ([canonical _opts]
   (let [p (:cv/person canonical)
         body (apply str (map render-section-md (:cv/sections canonical)))]
     (str (render-frontmatter canonical)
          "# " (escape-md-line (:person/name p)) "\n\n"
          (escape-md-line (:person/email p))
          (when-let [loc (:person/location p)]
            (str " | " (escape-md-line loc)))
          "\n\n"
          (when-let [sum (:person/summary p)]
            (str (escape-md-line sum) "\n\n"))
          body))))
