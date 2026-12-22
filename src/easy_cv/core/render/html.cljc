(ns easy-cv.core.render.html
  "Pure .cljc standalone HTML5 CV renderer with inline print CSS."
  (:require [clojure.string :as str]
            [easy-cv.core.io :as io]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.style-tokens :as tokens]))

(def ^:private html-escapes
  {\& "&amp;"
   \< "&lt;"
   \> "&gt;"
   \" "&quot;"
   \' "&#39;"})

(defn escape-html
  "Escape HTML special characters in a single pass."
  [s]
  (str/escape (str (or s "")) html-escapes))

(defn- safe-hex
  "Return hex color string when valid #rgb/#rrggbb, else fallback."
  [v fallback]
  (if (and (string? v) (re-matches #"^#[0-9a-fA-F]{3,8}$" v))
    v
    fallback))

(defn- format-dates
  "Format start-date and optional end-date into an HTML-escaped range."
  [{:history/keys [start-date end-date] :as item}]
  (let [sd (or start-date (:project/start-date item) (:document/date item))
        ed (or end-date (:project/end-date item))]
    (when sd
      (str (escape-html sd)
           (when (or start-date (:project/start-date item))
             (str " &ndash; " (if ed (escape-html ed) "Present")))))))

(defn- render-highlights-ul
  "Render visible highlights list as plain HTML <ul><li>...</li></ul>."
  [hls]
  (when (seq hls)
    (str "<ul>"
         (apply str (map #(str "<li>" (escape-html %) "</li>") hls))
         "</ul>")))

(defn- render-item-heading
  "Render title and period on line 1, with optional subtitle on line 2."
  [title subtitle period]
  (let [has-sub? (not (str/blank? subtitle))
        has-per? (not (str/blank? period))]
    (str "<div class=\"cv-item-title\"><strong>" (escape-html title)
         "</strong>"
         (when has-per?
           (str "<span class=\"cv-dates\">" period "</span>"))
         "</div>"
         (when has-sub?
           (str "<div class=\"cv-item-sub\"><em class=\"cv-subtitle\">"
                (escape-html subtitle) "</em></div>")))))

(defn- render-history-li
  "Render one work, education, or volunteer HistoryItem as HTML."
  [title-order item]
  (let [{:keys [primary subtitle]} (schema/history-heading item title-order)
        dates (format-dates item)
        desc (:history/description item)
        hls (schema/visible-highlights item)]
    (str "<li class=\"cv-item\">"
         (render-item-heading primary subtitle dates)
         (when desc (str "<p>" (escape-html desc) "</p>"))
         (render-highlights-ul hls)
         "</li>")))

(defn- render-project-tags
  [skills]
  (when (seq skills)
    (str "<div class=\"cv-tags\">"
         (apply str (map #(str "<span class=\"cv-chip\">"
                               (escape-html %) "</span>")
                         skills))
         "</div>")))

(defn- render-project-links
  "Render safe project hyperlinks as standalone HTML."
  [item]
  (let [links (schema/project-links item)]
    (when (seq links)
      (str "<div class=\"cv-links\">"
           (apply str
                  (map (fn [{:link/keys [label url]}]
                         (str "<a href=\"" (escape-html url)
                              "\" target=\"_blank\" rel=\"noopener noreferrer\">"
                              (escape-html (or label url)) "</a>"))
                       links))
           "</div>"))))

(defn- render-project-li
  "Render one Project item as HTML."
  [item]
  (let [skills (mapv #(if (map? %) (:skill/name %) (str %))
                     (:project/skills item))]
    (str "<li class=\"cv-item\">"
         (render-item-heading (:project/name item) nil (format-dates item))
         (when-let [d (:project/description item)]
           (str "<p>" (escape-html d) "</p>"))
         (render-highlights-ul (schema/visible-highlights item))
         (render-project-links item)
         (render-project-tags skills)
         "</li>")))

(defn- render-skill-li
  "Render one Skill item as an HTML badge/row."
  [item]
  (str "<li class=\"cv-skill\"><strong>"
       (escape-html (:skill/name item)) "</strong>"
       (when-let [lvl (:skill/level item)]
         (str " (" (escape-html lvl) ")"))
       "</li>"))

(defn- render-doc-li
  "Render one Document/Publication item as HTML."
  [item]
  (let [authors (when (seq (:document/authors item))
                  (str/join ", " (:document/authors item)))
        sub (str/join " · "
                      (remove str/blank? [authors (:document/venue item)]))
        dt (some-> (:document/date item) escape-html)]
    (str "<li class=\"cv-item\">"
         (render-item-heading (:document/name item) sub dt)
         "</li>")))

(defn- render-hobby-li
  "Render one Hobby item as HTML."
  [item]
  (str "<li class=\"cv-item\"><strong>"
       (escape-html (:hobby/name item)) "</strong>"
       (when-let [d (:hobby/description item)]
         (str ": " (escape-html d)))
       "</li>"))

(defn- render-generic-li
  "Fallback renderer for custom accreted section items."
  [item]
  (str "<li class=\"cv-item\">" (escape-html (pr-str item)) "</li>"))

(defn- item-renderer
  "Select HTML list-item renderer by section id and title-order."
  [sec-id title-order]
  (case sec-id
    (:work :education :volunteer) #(render-history-li title-order %)
    :projects render-project-li
    :skills render-skill-li
    :documents render-doc-li
    :hobbies render-hobby-li
    render-generic-li))

(defn render-section-html
  "Render one CanonicalCV section as an HTML <section> element."
  ([sec] (render-section-html sec {}))
  ([{:section/keys [id items] :as sec} opts]
   (let [visible (filterv schema/displayable? items)
         to (or (:title-order opts) :institution-first)]
     (if (or (not (schema/displayable? sec)) (empty? visible))
       ""
       (let [heading (-> (clojure.core/name id)
                         (str/replace "-" " ")
                         str/capitalize)
             rf (item-renderer id to)]
         (str "<section class=\"cv-section\" data-section=\""
              (escape-html (clojure.core/name id)) "\">"
              (when-not (:omit-heading? opts)
                (str "<h2>" (escape-html heading) "</h2>"))
              "<ul role=\"list\">" (apply str (map rf visible)) "</ul>"
              "</section>"))))))

(defn- chip-radius
  [chip-style]
  (get-in tokens/chip-radii [chip-style :css] "9999px"))

(defn- resolve-html-colors
  [style]
  (tokens/resolve-cv-colors style))

(defn- safe-css-font
  "Sanitize a CSS font name by stripping injection characters and escaping HTML."
  [s]
  (-> (str (or s ""))
      (str/replace #"[;{}<>\\]" "")
      escape-html))

(defn- css-vars-block
  [style colors]
  (let [font (get-in style [:font :body] "Inter")
        hfont (get-in style [:font :heading] font)]
    (str ":root{--cv-font-body:\"" (safe-css-font font) "\",sans-serif;"
         "--cv-font-head:\"" (safe-css-font hfont) "\",sans-serif;"
         "--cv-accent:" (safe-hex (:accent colors) "#1e3a8a") ";"
         "--cv-header-bg:" (safe-hex (:header-bg colors) "transparent") ";"
         "--cv-header-fg:" (safe-hex (:header-fg colors) "#0f172a") ";"
         "--cv-chip-bg:" (safe-hex (:chip-bg colors) "#f1f5f9") ";"
         "--cv-chip-fg:" (safe-hex (:chip-fg colors) "#1e293b") ";"
         "--cv-chip-border:" (safe-hex (:chip-border colors) "#cbd5e1") ";"
         "--cv-sheet-bg:" (safe-hex (:sheet-bg colors) "#ffffff") ";"
         "--cv-text:" (safe-hex (:text colors) "#0f172a") ";"
         "--cv-muted:" (safe-hex (:muted colors) "#475569") ";"
         "--cv-item-title:" (safe-hex (:item-title colors) "#0f172a") ";"
         "--cv-top-border:" (safe-hex (:top-border colors) "transparent") ";}")))

(defn- header-and-chip-css
  [style colors]
  (let [has-hdr-bg? (some? (:header-bg colors))
        has-top-bdr? (some? (:top-border colors))
        rad (chip-radius (:chip-style style))]
    (str (when has-top-bdr?
           "#cv-sheet{border-top:4px solid var(--cv-top-border);padding-top:1rem}")
         ".cv-header{background:var(--cv-header-bg);color:var(--cv-header-fg);"
         (if has-hdr-bg?
           "padding:1.25rem 1.5rem;border-radius:8px;"
           "padding-bottom:.75rem;border-bottom:1.5px solid var(--cv-chip-border);")
         "margin-bottom:1.25rem}"
         ".cv-header h1,.cv-header .cv-contact,.cv-header .cv-summary"
         "{color:var(--cv-header-fg)}"
         ".cv-tags{display:flex;flex-wrap:wrap;gap:.35rem;margin-top:.35rem}"
         ".cv-section[data-section=\"skills\"] ul{list-style:none;"
         "padding:0;display:flex;flex-wrap:wrap;gap:.4rem}"
         ".cv-skill,.cv-chip{display:inline-block;padding:.15rem .55rem;"
         "font-size:.82em;border-radius:" rad ";"
         "background:var(--cv-chip-bg);color:var(--cv-chip-fg);"
         "border:1px solid var(--cv-chip-border)}")))

(defn- layout-and-item-css
  []
  (str "#cv-sheet{container-type:inline-size}"
       ".cv-nav ul{list-style:none;padding:0;margin:0 0 1rem;"
       "display:flex;flex-wrap:wrap;gap:.75rem}"
       ".cv-columns{display:grid;grid-template-columns:1.38fr 1fr;"
       "gap:1.5rem;align-items:start}"
       ".cv-col-main,.cv-col-side{min-width:0}"
       ".cv-section>ul{list-style:none;padding-left:0;margin:.35rem 0 .9rem}"
       ".cv-item{margin-bottom:.65rem;break-inside:avoid}"
       ".cv-item-title{display:flex;justify-content:space-between;"
       "align-items:baseline;gap:.5rem}"
       ".cv-item-title strong{color:var(--cv-item-title)}"
       ".cv-item-sub{margin-top:.1rem}"
       ".cv-subtitle{font-style:italic;color:var(--cv-muted)}"
       ".cv-dates{color:var(--cv-muted);font-size:.88em;font-weight:600;"
       "white-space:nowrap;margin-left:auto}"
       ".cv-item ul{list-style:disc;padding-left:1.15rem;margin:.25rem 0}"
       "@container (inline-size < 640px){.cv-columns{grid-template-columns:1fr}}"))

(defn render-css
  "Generate self-contained CSS rules from CVStyle."
  [style]
  (let [colors (resolve-html-colors style)]
    (str (css-vars-block style colors)
         "body{font-family:var(--cv-font-body);max-width:960px;"
         "margin:1.5rem auto;padding:1.5rem;color:var(--cv-text);line-height:1.45;"
         "background:var(--cv-sheet-bg)}"
         "h1,h2{font-family:var(--cv-font-head)}"
         "h2{color:var(--cv-accent);break-after:avoid;"
         "border-bottom:1.5px solid var(--cv-accent);padding-bottom:.2rem}"
         (layout-and-item-css)
         (header-and-chip-css style colors)
         "@media print{@page{size:A4;margin:0}"
         "*,*::before,*::after{-webkit-print-color-adjust:exact;"
         "print-color-adjust:exact}"
         "html,body{margin:0;padding:0;max-width:none;"
         "background:var(--cv-sheet-bg)}"
         "#cv-sheet{margin:0;padding:12mm;max-width:none;"
         "background:var(--cv-sheet-bg)}"
         ".cv-columns{display:grid;grid-template-columns:1.38fr 1fr;gap:1.25rem}"
         "nav,header.app-header,.no-print{display:none!important}}")))

(def ^:private single-col-layouts
  #{:single-col :single-column :header-banner})

(def ^:private side-section-ids
  #{:education :documents :skills :hobbies})

(defn- displayable-nonempty-sections
  [sections]
  (filterv #(and (schema/displayable? %)
                 (seq (filter schema/displayable? (:section/items %))))
           sections))

(defn partition-html-sections
  "Partition displayable sections into {:two-col? :main :side} for HTML."
  [sections style opts]
  (let [vis (displayable-nonempty-sections sections)
        ly (or (:layout opts) (:layout style))
        two-col? (and (not (contains? single-col-layouts ly))
                      (> (count vis) 1))]
    (if-not two-col?
      {:two-col? false :main vis :side nil}
      (let [main0 (filterv #(not (contains? side-section-ids (:section/id %)))
                           vis)
            side0 (filterv #(contains? side-section-ids (:section/id %)) vis)]
        (if (and (seq main0) (seq side0))
          {:two-col? true :main main0 :side side0}
          (let [indexed (map-indexed vector vis)]
            {:two-col? true
             :main (mapv second (filter (comp even? first) indexed))
             :side (mapv second (filter (comp odd? first) indexed))}))))))

(defn- visible-canonical
  "Filter out hidden sections and items before JSON-LD serialization."
  [canonical]
  (update canonical :cv/sections
          (fn [secs]
            (->> secs
                 (filter schema/displayable?)
                 (mapv #(update % :section/items
                                (partial filterv schema/displayable?)))))))

(defn- safe-json-ld-script
  "Wrap Schema.org JSON-LD safely inside a <script> tag."
  [canonical]
  (let [raw (io/export-output :json-ld (visible-canonical canonical))
        escaped (str/replace raw "<" "\\u003c")]
    (str "<script type=\"application/ld+json\">" escaped "</script>")))

(defn- render-header
  "Render CV header block from person map."
  [p]
  (let [parts (->> [(:person/email p)
                    (:person/phone p)
                    (:person/location p)
                    (:person/website p)]
                   (remove str/blank?)
                   (map escape-html))]
    (str "<header class=\"cv-header\">"
         "<h1>" (escape-html (:person/name p)) "</h1>"
         (when (seq parts)
           (str "<p class=\"cv-contact\">"
                (str/join " &middot; " parts)
                "</p>"))
         (when-let [sum (:person/summary p)]
           (str "<p class=\"cv-summary\">" (escape-html sum) "</p>"))
         "</header>")))

(defn- render-body-html
  [canonical to opts]
  (let [{:keys [two-col? main side]}
        (partition-html-sections (:cv/sections canonical)
                                 (:cv/style canonical) opts)
        ren #(apply str (map (fn [s] (render-section-html s {:title-order to}))
                             %))]
    (if two-col?
      (str "<div class=\"cv-columns\">"
           "<div class=\"cv-col-main\">" (ren main) "</div>"
           "<aside class=\"cv-col-side\">" (ren side) "</aside></div>")
      (ren main))))

(defn- safe-inline-css
  "Prevent </style> breakout in inline <style> blocks."
  [css]
  (str/replace (str (or css "")) "</" "<\\/"))

(defn render-html
  "Render a CanonicalCV map into a standalone HTML5 string."
  ([canonical] (render-html canonical {}))
  ([canonical opts]
   (let [p (:cv/person canonical)
         css (safe-inline-css (or (:css opts) (render-css (:cv/style canonical))))
         to (schema/resolve-title-order canonical opts)
         body (render-body-html canonical to opts)]
     (str "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
          "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"
          "<meta http-equiv=\"Content-Security-Policy\" "
          "content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:;\">"
          "<title>" (escape-html (:cv/title canonical)) "</title>"
          "<style>" css "</style>"
          (safe-json-ld-script canonical)
          "</head><body>"
          (or (:nav-html opts) "")
          "<main id=\"cv-sheet\">"
          (render-header p) body
          "</main></body></html>"))))
