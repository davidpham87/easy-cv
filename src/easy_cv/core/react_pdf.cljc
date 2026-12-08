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
    "#1e3a8a"))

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
  [{:keys [title subtitle meta layout]}]
  (let [narrow? (contains? #{:two-col :sidebar :compact-grid} layout)
        inline-max (if narrow? 28 46)
        dense-max (if narrow? 42 64)
        tlen (count (str (or title "")))
        slen (count (str (or subtitle "")))
        has-sub? (not (str/blank? subtitle))
        has-meta? (not (str/blank? meta))]
    {:font-size (cond (> tlen dense-max) 8.5
                      (> tlen inline-max) 9.1
                      :else 9.8)
     :subtitle-font-size (if (> slen inline-max) 8.4 8.9)
     :stack-meta? (and has-meta? (not has-sub?) (> tlen inline-max))
     :stack-sub-meta? (and has-meta? has-sub? (> slen (+ inline-max 12)))}))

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

(def ^:private design->colors
  {:academic
   {:sheet-bg "#ffffff" :text "#1c1917" :muted "#57534e" :item-title "#1c1917"
    :header-fg "#0c0a09" :accent "#292524"
    :chip-bg "#f5f5f4" :chip-fg "#292524" :chip-border "#d6d3d1"}
   :minimal
   {:sheet-bg "#ffffff" :text "#171717" :muted "#737373" :item-title "#171717"
    :header-fg "#0a0a0a" :accent "#525252"
    :chip-bg "#f5f5f5" :chip-fg "#404040" :chip-border "#e5e5e5"}
   :modern
   {:sheet-bg "#ffffff" :text "#0f172a" :muted "#64748b" :item-title "#0f172a"
    :header-fg "#020617" :accent "#3730a3" :top-border "#4f46e5"
    :chip-bg "#eef2ff" :chip-fg "#3730a3" :chip-border "#c7d2fe"}
   :classic
   {:sheet-bg "#ffffff" :text "#111827" :muted "#4b5563" :item-title "#111827"
    :header-fg "#030712" :accent "#111827"
    :chip-bg "#f3f4f6" :chip-fg "#1f2937" :chip-border "#d1d5db"}
   :material-tonal
   {:sheet-bg "#f8fafc" :text "#0f172a" :muted "#475569" :item-title "#0f172a"
    :header-bg "#eef2ff" :header-fg "#1e1b4b" :accent "#3730a3"
    :chip-bg "#e0e7ff" :chip-fg "#312e81" :chip-border "#c7d2fe"}
   :zenburn-cv
   {:sheet-bg "#3f3f3f" :text "#dcdccc" :muted "#9fc59f" :item-title "#efdcbc"
    :header-fg "#f0dfaf" :accent "#dfaf8f"
    :chip-bg "#4f4f4f" :chip-fg "#cc9393" :chip-border "#6f6f6f"}
   :nordic-slate
   {:sheet-bg "#f8fafc" :text "#0f172a" :muted "#475569" :item-title "#0f172a"
    :header-fg "#0f172a" :accent "#0c4a6e"
    :chip-bg "#e0f2fe" :chip-fg "#0c4a6e" :chip-border "#bae6fd"}
   :swiss-editorial
   {:sheet-bg "#ffffff" :text "#0a0a0a" :muted "#525252" :item-title "#0a0a0a"
    :header-fg "#0a0a0a" :accent "#b91c1c" :top-border "#dc2626"
    :chip-bg "#0a0a0a" :chip-fg "#ffffff" :chip-border "#0a0a0a"}})

(def ^:private color-palettes
  {:indigo-material
   {:header-bg "#eef2ff" :header-fg "#1e1b4b" :accent "#3730a3"
    :chip-bg "#e0e7ff" :chip-fg "#312e81" :chip-border "#a5b4fc"
    :sheet-bg "#ffffff"}
   :zenburn
   {:header-bg "#3f3f3f" :header-fg "#f0dfaf" :accent "#8c5353"
    :chip-bg "#4f4f4f" :chip-fg "#efdcbc" :chip-border "#6f6f6f"
    :sheet-bg "#faf8f2"}
   :emerald-sage
   {:header-bg "#ecfdf5" :header-fg "#064e3b" :accent "#047857"
    :chip-bg "#d1fae5" :chip-fg "#065f46" :chip-border "#6ee7b7"
    :sheet-bg "#ffffff"}
   :nord-frost
   {:header-bg "#2e3440" :header-fg "#eceff4" :accent "#5e81ac"
    :chip-bg "#e5e9f0" :chip-fg "#2e3440" :chip-border "#88c0d0"
    :sheet-bg "#f8fafc"}
   :terracotta
   {:header-bg "#fff7ed" :header-fg "#7c2d12" :accent "#c2410c"
    :chip-bg "#ffedd5" :chip-fg "#9a3412" :chip-border "#fdba74"
    :sheet-bg "#fffbf7"}
   :monochrome
   {:header-bg "#18181b" :header-fg "#fafafa" :accent "#27272a"
    :chip-bg "#f4f4f5" :chip-fg "#18181b" :chip-border "#d4d4d8"
    :sheet-bg "#ffffff"}})

(def ^:private design-aliases
  {:modern-minimal :modern
   :swiss-grid :modern
   :academic-classic :academic
   :executive-serif :classic
   :compact-ats :minimal
   :nordic :nordic-slate
   :solarized :academic})

(defn- resolve-pdf-colors
  [canonical style-cfg design]
  (let [palette (or (:palette style-cfg) (get-in canonical [:cv/style :palette]))
        raw-colors (or (:colors style-cfg) (get-in canonical [:cv/style :colors]))
        base (cond
               (and palette (get color-palettes palette))
               (get color-palettes palette)
               design
               (get design->colors (get design-aliases design design) {})
               :else {})
        custom (into {} (filter #(string? (val %))) raw-colors)
        colors (merge base custom)
        accent (or (:accent colors) (theme->accent-hex design))]
    {:pdf/accent-hex accent
     :pdf/section-hex accent
     :pdf/header-bg (:header-bg colors)
     :pdf/header-fg (or (:header-fg colors) accent)
     :pdf/chip-bg (or (:chip-bg colors) "#f1f5f9")
     :pdf/chip-fg (or (:chip-fg colors) "#1e293b")
     :pdf/chip-border (or (:chip-border colors) "#cbd5e1")
     :pdf/sheet-bg (or (:sheet-bg colors) "#ffffff")
     :pdf/text-hex (or (:text colors) "#0f172a")
     :pdf/muted-hex (or (:muted colors) "#475569")
     :pdf/item-title-hex (or (:item-title colors) "#0f172a")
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
