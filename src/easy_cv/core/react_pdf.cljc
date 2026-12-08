(ns easy-cv.core.react-pdf
  "Pure .cljc document model mapping CanonicalCV into @react-pdf/renderer data."
  (:require [clojure.string :as str]
            [easy-cv.core.render.common :as common]))

(def PdfItemLine
  "Malli schema for one formatted resume entry row."
  [:map
   [:pdf/title :string]
   [:pdf/subtitle {:optional true} :string]
   [:pdf/meta {:optional true} :string]
   [:pdf/detail {:optional true} :string]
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
   [:pdf/header-bg {:optional true} :string]
   [:pdf/header-fg {:optional true} :string]
   [:pdf/chip-bg {:optional true} :string]
   [:pdf/chip-fg {:optional true} :string]
   [:pdf/chip-border {:optional true} :string]
   [:pdf/sheet-bg {:optional true} :string]
   [:pdf/chip-style {:optional true} :keyword]
   [:pdf/font-family [:enum "Helvetica" "Times-Roman" "Courier"]]
   [:pdf/person-name :string]
   [:pdf/contact-line :string]
   [:pdf/summary {:optional true} :string]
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

(defn format-item-lines
  "Convert a CanonicalCV section item into a compact PdfItemLine map."
  [sec-id item]
  (let [{:keys [title subtitle meta detail tags]}
        (common/item->display sec-id item " - ")]
    (cond-> {:pdf/title title}
      (some? subtitle) (assoc :pdf/subtitle subtitle)
      (some? meta) (assoc :pdf/meta meta)
      (some? detail) (assoc :pdf/detail detail)
      (seq tags) (assoc :pdf/tags tags))))

(defn- section->pdf-section
  "Convert a non-empty CanonicalCV section into a PdfSection map."
  [{:section/keys [id items]}]
  (when (seq items)
    {:pdf/section-id id
     :pdf/heading (str/upper-case (common/section-heading id))
     :pdf/items (mapv #(format-item-lines id %) items)}))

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
    (cond-> {:pdf/accent-hex accent
             :pdf/header-fg (or (:header-fg colors) accent)
             :pdf/chip-bg (or (:chip-bg colors) "#f1f5f9")
             :pdf/chip-fg (or (:chip-fg colors) "#1e293b")
             :pdf/chip-border (or (:chip-border colors) "#cbd5e1")
             :pdf/sheet-bg (or (:sheet-bg colors) "#ffffff")}
      (some? (:header-bg colors)) (assoc :pdf/header-bg (:header-bg colors)))))

(defn canonical->pdf-model
  "Purely transform CanonicalCV and UI style-cfg into a ReactPdfDoc map."
  [canonical style-cfg]
  (when canonical
    (let [person (:cv/person canonical)
          design (or (:design style-cfg) (get-in canonical [:cv/style :theme]))
          font (or (:font style-cfg)
                   (get-in canonical [:cv/style :font-preset])
                   :sans)
          chip-st (or (:chip-style style-cfg)
                      (get-in canonical [:cv/style :chip-style])
                      :pill)
          secs (->> (:cv/sections canonical) (keep section->pdf-section) vec)]
      (cond-> (merge
               (resolve-pdf-colors canonical style-cfg design)
               {:pdf/page-size (if (= :letter (:page-size style-cfg)) "LETTER" "A4")
                :pdf/chip-style chip-st
                :pdf/font-family (font->pdf-family font)
                :pdf/person-name (str (or (:person/name person) "Curriculum Vitae"))
                :pdf/contact-line (contact-summary person)
                :pdf/sections secs})
        (some? (:person/summary person))
        (assoc :pdf/summary (:person/summary person))))))
