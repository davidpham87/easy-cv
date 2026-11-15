(ns easy-cv.core.react-pdf
  "Pure .cljc document model mapping CanonicalCV into @react-pdf/renderer data."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]))

(def PdfItemLine
  "Malli schema for one formatted resume entry row."
  [:map
   [:pdf/title :string]
   [:pdf/subtitle {:optional true} [:maybe :string]]
   [:pdf/meta {:optional true} [:maybe :string]]
   [:pdf/detail {:optional true} [:maybe :string]]
   [:pdf/highlights {:optional true} [:vector :string]]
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
   [:pdf/accent-hex :string]
   [:pdf/header-bg {:optional true} [:maybe :string]]
   [:pdf/header-fg {:optional true} :string]
   [:pdf/chip-bg {:optional true} :string]
   [:pdf/chip-fg {:optional true} :string]
   [:pdf/chip-border {:optional true} :string]
   [:pdf/sheet-bg {:optional true} :string]
   [:pdf/chip-style {:optional true} :keyword]
   [:pdf/font-family [:enum "Helvetica" "Times-Roman" "Courier"]]
   [:pdf/person-name :string]
   [:pdf/contact-line :string]
   [:pdf/summary {:optional true} [:maybe :string]]
   [:pdf/sections [:vector PdfSection]]])

(defn- theme->accent-hex
  "Map design preset keyword to a hex accent color string."
  [design]
  (case design
    :academic "#1e3a8a"
    :modern "#3730a3"
    :material-tonal "#3730a3"
    :zenburn-cv "#8c5353"
    :nordic-slate "#5e81ac"
    :swiss-editorial "#b91c1c"
    :nordic "#2e3440"
    :solarized "#b58900"
    :minimal "#111827"
    "#0f172a"))

(defn- font->pdf-family
  "Map Easy CV font preset keyword to built-in standard PDF font family."
  [font]
  (case font
    (:serif :academic) "Times-Roman"
    (:mono :mono-tech) "Courier"
    "Helvetica"))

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

(defn format-item-lines
  "Convert a CanonicalCV section item into a PdfItemLine map."
  ([sec-id item] (format-item-lines sec-id item :institution-first))
  ([sec-id item title-order]
   (case sec-id
     (:work :education :volunteer) (history-item-line title-order item)
     :projects {:pdf/title (str (or (:project/name item) ""))
                :pdf/meta (format-dates item)
                :pdf/detail (:project/description item)
                :pdf/tags (project-tags item)}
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
       :pdf/heading (-> (name id) (str/replace "-" " ") str/upper-case)
       :pdf/items (mapv #(format-item-lines id % title-order) visible)})))

(defn- contact-summary
  "Build compact single-line header metadata from Person map."
  [person]
  (->> [(:person/email person) (:person/location person) (:person/phone person)]
       (remove str/blank?)
       (str/join " | ")))

(defn- resolve-pdf-colors
  [canonical style-cfg design]
  (let [colors (or (:colors style-cfg) (get-in canonical [:cv/style :colors]))
        accent (or (:accent colors) (theme->accent-hex design))]
    {:pdf/accent-hex accent
     :pdf/header-bg (:header-bg colors)
     :pdf/header-fg (or (:header-fg colors) accent)
     :pdf/chip-bg (or (:chip-bg colors) "#f1f5f9")
     :pdf/chip-fg (or (:chip-fg colors) "#1e293b")
     :pdf/chip-border (or (:chip-border colors) "#cbd5e1")
     :pdf/sheet-bg (or (:sheet-bg colors) "#ffffff")}))

(defn canonical->pdf-model
  "Purely transform CanonicalCV and UI style-cfg into a ReactPdfDoc map."
  [canonical style-cfg]
  (when canonical
    (let [person (:cv/person canonical)
          design (or (:design style-cfg) (get-in canonical [:cv/style :theme]))
          chip-st (or (:chip-style style-cfg)
                      (get-in canonical [:cv/style :chip-style]) :pill)
          to (schema/resolve-title-order canonical style-cfg)
          secs (vec (keep #(section->pdf-section to %)
                          (:cv/sections canonical)))]
      (merge
       (resolve-pdf-colors canonical style-cfg design)
       {:pdf/page-size (if (= :letter (:page-size style-cfg)) "LETTER" "A4")
        :pdf/chip-style chip-st
        :pdf/font-family (font->pdf-family (or (:font style-cfg) :sans))
        :pdf/person-name (str (or (:person/name person) "Curriculum Vitae"))
        :pdf/contact-line (contact-summary person)
        :pdf/summary (:person/summary person)
        :pdf/sections secs}))))
