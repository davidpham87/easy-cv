(ns easy-cv.core.react-pdf
  "Pure .cljc document model mapping CanonicalCV into @react-pdf/renderer data."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.style-tokens :as tokens]))

(def PdfLink
  "Malli schema for one clickable PDF hyperlink."
  [:map
   [:pdf/link-label :string]
   [:pdf/link-url :string]])

(def PdfItemLine
  "Malli schema for one formatted resume entry row."
  [:map
   [:pdf/title :string]
   [:pdf/subtitle {:optional true} [:maybe :string]]
   [:pdf/meta {:optional true} [:maybe :string]]
   [:pdf/detail {:optional true} [:maybe :string]]
   [:pdf/highlights {:optional true} [:vector :string]]
   [:pdf/links {:optional true} [:vector PdfLink]]
   [:pdf/tags {:optional true} [:vector :string]]])

(def PdfSection
  "Malli schema for one rendered CV section block."
  [:map
   [:pdf/section-id :keyword]
   [:pdf/heading :string]
   [:pdf/items [:vector PdfItemLine]]])

(def ReactPdfDoc
  "Malli schema for pure document spec consumed by fx.react-pdf."
  [:map
   [:pdf/page-size [:enum "A4" "LETTER"]]
   [:pdf/layout {:optional true} :keyword]
   [:pdf/accent-hex :string]
   [:pdf/section-hex {:optional true} :string]
   [:pdf/header-bg {:optional true} [:maybe :string]]
   [:pdf/header-fg {:optional true} :string]
   [:pdf/chip-bg {:optional true} :string]
   [:pdf/chip-fg {:optional true} :string]
   [:pdf/chip-border {:optional true} :string]
   [:pdf/sheet-bg {:optional true} :string]
   [:pdf/text-hex {:optional true} :string]
   [:pdf/muted-hex {:optional true} :string]
   [:pdf/item-title-hex {:optional true} :string]
   [:pdf/top-border-hex {:optional true} [:maybe :string]]
   [:pdf/chip-style {:optional true} :keyword]
   [:pdf/font-family [:enum "Helvetica" "Times-Roman" "Courier"]]
   [:pdf/person-name :string]
   [:pdf/contact-line :string]
   [:pdf/summary {:optional true} [:maybe :string]]
   [:pdf/sections [:vector PdfSection]]])

(def ^:private section-headings
  {:work "Professional Experience"
   :education "Education"
   :volunteer "Volunteer & Service"
   :projects "Projects"
   :skills "Skills"
   :documents "Publications & Documents"
   :hobbies "Interests & Hobbies"})

(def ^:private two-col-side-ids
  #{:education :documents :skills :hobbies})

(def ^:private sidebar-only-ids
  #{:skills :hobbies :documents})

(defn section-heading
  "Return editorial display heading for a CV section keyword."
  [sec-id]
  (or (get section-headings sec-id)
      (-> (name sec-id) (str/replace "-" " ") str/capitalize)))

(defn- font->pdf-family
  "Map Easy CV font preset keyword to built-in standard PDF font family."
  [font]
  (case font
    (:serif :academic) "Times-Roman"
    (:mono :mono-tech) "Courier"
    "Helvetica"))

(defn header-name-spec
  "Compute adaptive PDF header font size and line-height for long names."
  [person-name]
  (let [n (count (str (or person-name "")))]
    (cond
      (> n 46) {:font-size 12.5 :line-height 1.22}
      (> n 30) {:font-size 14.5 :line-height 1.2}
      :else {:font-size 17.0 :line-height 1.15})))

(defn title-layout-spec
  "Compute adaptive font sizes and date stacking based on title length."
  [item]
  (let [title (or (:pdf/title item) (:title item))
        subtitle (or (:pdf/subtitle item) (:subtitle item))
        meta-str (or (:pdf/meta item) (:meta item))
        layout (or (:pdf/layout item) (:layout item))
        narrow? (contains? #{:two-col :sidebar :compact-grid} layout)
        inline-max (if narrow? 28 46)
        dense-max (if narrow? 42 64)
        tlen (count (str (or title "")))
        slen (count (str (or subtitle "")))
        has-meta? (not (str/blank? meta-str))]
    {:font-size (cond (> tlen dense-max) 8.5
                      (> tlen inline-max) 9.1
                      :else 9.8)
     :subtitle-font-size (if (> slen inline-max) 8.4 8.9)
     :stack-meta? (and has-meta? (> tlen inline-max))
     :stack-sub-meta? false}))

(defn partition-pdf-sections
  "Split PdfSections into {:main [...] :side [...]} when two-column active."
  [layout sections]
  (let [side-set (case layout
                   :two-col two-col-side-ids
                   (:sidebar :compact-grid) sidebar-only-ids
                   nil)]
    (if-not side-set
      {:main sections :side nil}
      (let [main-secs (filterv #(not (contains? side-set (:pdf/section-id %)))
                               sections)
            side-secs (filterv #(contains? side-set (:pdf/section-id %))
                               sections)]
        (if (and (seq main-secs) (seq side-secs))
          {:main main-secs :side side-secs}
          {:main sections :side nil})))))

(defn- format-dates
  "Format item start/end date range when available."
  [item]
  (let [sd (or (:history/start-date item)
               (:project/start-date item)
               (:document/date item))
        ed (or (:history/end-date item) (:project/end-date item))]
    (when sd
      (if (or (:history/start-date item) (:project/start-date item))
        (str sd " - " (or ed "Present"))
        sd))))

(defn- project-tags
  [item]
  (vec (keep #(if (map? %) (:skill/name %) (when (string? %) %))
             (:project/skills item))))

(defn- history-item-line
  [title-order item]
  (let [{:keys [primary subtitle]} (schema/history-heading item title-order)
        hls (schema/visible-highlights item)]
    (cond-> {:pdf/title (str (or primary ""))
             :pdf/subtitle subtitle
             :pdf/meta (format-dates item)
             :pdf/detail (:history/description item)}
      (seq hls) (assoc :pdf/highlights hls))))

(defn- doc-item-line
  [item]
  {:pdf/title (str (or (:document/name item) ""))
   :pdf/subtitle (when (seq (:document/authors item))
                   (str/join ", " (:document/authors item)))
   :pdf/meta (:document/date item)
   :pdf/detail (:document/venue item)})

(defn- project-item-line
  [item]
  (let [hls (schema/visible-highlights item)
        links (mapv (fn [{:link/keys [label url]}]
                      {:pdf/link-label (or label url)
                       :pdf/link-url url})
                    (schema/project-links item))]
    (cond-> {:pdf/title (str (or (:project/name item) ""))
             :pdf/meta (format-dates item)
             :pdf/detail (:project/description item)
             :pdf/tags (project-tags item)}
      (seq hls) (assoc :pdf/highlights hls)
      (seq links) (assoc :pdf/links links))))

(defn format-item-lines
  "Convert a CanonicalCV section item into a PdfItemLine map."
  ([sec-id item] (format-item-lines sec-id item :institution-first))
  ([sec-id item title-order]
   (case sec-id
     (:work :education :volunteer) (history-item-line title-order item)
     :projects (project-item-line item)
     :skills {:pdf/title (str (or (:skill/name item) ""))
              :pdf/meta (:skill/level item)}
     :documents (doc-item-line item)
     :hobbies {:pdf/title (str (or (:hobby/name item) ""))
               :pdf/detail (:hobby/description item)}
     {:pdf/title (pr-str item)})))

(defn- section->pdf-section
  "Convert a non-empty CanonicalCV section into a PdfSection map."
  [title-order {:section/keys [id items] :as sec}]
  (let [visible (filterv schema/displayable? items)]
    (when (and (schema/displayable? sec) (seq visible))
      {:pdf/section-id id
       :pdf/heading (section-heading id)
       :pdf/items (mapv #(format-item-lines id % title-order) visible)})))

(defn- contact-summary
  "Build compact single-line header metadata from Person map."
  [person]
  (->> [(:person/phone person)
        (:person/email person)
        (:person/location person)
        (:person/website person)]
       (remove str/blank?)
       (str/join "  |  ")))

(defn- resolve-pdf-colors
  [canonical style-cfg design]
  (let [colors (tokens/resolve-cv-colors
                {:palette (or (:palette style-cfg)
                              (get-in canonical [:cv/style :palette]))
                 :design design
                 :colors (or (:colors style-cfg)
                             (get-in canonical [:cv/style :colors]))})
        accent (:accent colors)]
    {:pdf/accent-hex accent
     :pdf/section-hex accent
     :pdf/header-bg (:header-bg colors)
     :pdf/header-fg (or (:header-fg colors) accent)
     :pdf/chip-bg (:chip-bg colors)
     :pdf/chip-fg (:chip-fg colors)
     :pdf/chip-border (:chip-border colors)
     :pdf/sheet-bg (:sheet-bg colors)
     :pdf/text-hex (:text colors)
     :pdf/muted-hex (:muted colors)
     :pdf/item-title-hex (:item-title colors)
     :pdf/top-border-hex (:top-border colors)}))

(defn- resolve-pdf-layout
  [canonical style-cfg]
  (or (:layout style-cfg)
      (get-in canonical [:cv/style :layout])
      :single-col))

(defn- resolve-pdf-font
  [style-cfg design]
  (font->pdf-family (or (:font style-cfg)
                        (when (= :academic design) :serif)
                        :sans)))

(defn- build-pdf-sections
  [canonical style-cfg]
  (let [to (schema/resolve-title-order canonical style-cfg)]
    (vec (keep #(section->pdf-section to %) (:cv/sections canonical)))))

(defn canonical->pdf-model
  "Purely transform CanonicalCV and UI style-cfg into a ReactPdfDoc map."
  [canonical style-cfg]
  (when canonical
    (let [person (:cv/person canonical)
          design (or (:design style-cfg) (get-in canonical [:cv/style :theme]))
          chip-st (or (:chip-style style-cfg)
                      (get-in canonical [:cv/style :chip-style]) :pill)]
      (merge
       (resolve-pdf-colors canonical style-cfg design)
       {:pdf/page-size (if (= :letter (:page-size style-cfg)) "LETTER" "A4")
        :pdf/layout (resolve-pdf-layout canonical style-cfg)
        :pdf/chip-style chip-st
        :pdf/font-family (resolve-pdf-font style-cfg design)
        :pdf/person-name (str (or (:person/name person) "Curriculum Vitae"))
        :pdf/contact-line (contact-summary person)
        :pdf/summary (:person/summary person)
        :pdf/sections (build-pdf-sections canonical style-cfg)}))))
