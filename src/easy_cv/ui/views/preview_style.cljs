(ns easy-cv.ui.views.preview-style
  "Style and personalized color customizer subcomponents for preview view."
  (:require [clojure.string :as str]
            [easy-cv.core.render.latex-templates :as latex-tpl]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.styles :as styles]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]))

(def ^:private color-fields
  [{:color/key :header-bg :color/label "Header Background"
    :color/testid "cv-color-header-bg"}
   {:color/key :header-fg :color/label "Header Text"
    :color/testid "cv-color-header-fg"}
   {:color/key :accent :color/label "Accent / Headings"
    :color/testid "cv-color-accent"}
   {:color/key :chip-bg :color/label "Chip / Badge Background"
    :color/testid "cv-color-chip-bg"}
   {:color/key :chip-fg :color/label "Chip / Badge Text"
    :color/testid "cv-color-chip-fg"}])

(def ^:private title-order-options
  [[:institution-first "Institution first (School / Org -> Role / Degree)"]
   [:position-first "Position / degree first (Role / Degree -> School / Org)"]])

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- option-pair
  [opt]
  (if (vector? opt) opt [opt (name opt)]))

(defn- style-select
  ([label opt-key current-val options]
   (style-select label opt-key current-val options nil))
  ([label opt-key current-val options testid]
   (let [pairs (map option-pair options)
         default-k (ffirst pairs)
         input-id (str "style-select-" (name opt-key))
         on-chg #(rf/dispatch [:easy-cv.ui.views.preview/set-style-opt
                               opt-key (keyword (.. % -target -value))])
         sel-props (cond-> {:id input-id :on-change on-chg}
                     testid (assoc :data-testid testid))]
     [:div {:class "flex flex-col gap-1"}
      [:label {:for input-id
               :class (cls "text-xs font-semibold uppercase" t/text-muted)}
       label]
      [common/select
       (assoc sel-props (keyword "value") (name (or current-val default-k)))
       (for [[k lbl] pairs]
         ^{:key k}
         [:option (assoc {} (keyword "value") (name k)) lbl])]])))

(defn- swatch-button
  [pk pal active?]
  [:button
   (assoc {:data-testid (str "cv-palette-" (name pk))
           :aria-pressed (boolean active?)
           :on-click #(rf/dispatch [:easy-cv.ui.views.preview/apply-palette pk])
           :class (cls "inline-flex items-center gap-1.5 px-2 py-1 rounded-lg"
                       "text-xs border transition-all cursor-pointer"
                       (if active?
                         (cls "border-indigo-500 ring-1"
                              "ring-indigo-500 font-semibold")
                         t/border-subtle))}
          (keyword "type") "button")
   [:span {:class "w-2.5 h-2.5 rounded-full border"
           :style {:backgroundColor (:header-bg pal)}}]
   [:span {:class "w-2.5 h-2.5 rounded-full border"
           :style {:backgroundColor (:accent pal)}}]
   [:span {:class "w-2.5 h-2.5 rounded-full border"
           :style {:backgroundColor (:chip-bg pal)}}]
   [:span (name pk)]])

(defn- color-swatch-bar
  [active-palette]
  [:div {:class "space-y-1.5"}
   [:span {:class (cls "text-xs font-semibold uppercase block" t/text-muted)}
    "Color Palettes"]
   [:div {:class "cv-chip-row"}
    (for [[pk pal] styles/color-palettes]
      ^{:key pk} [swatch-button pk pal (= pk active-palette)])]])

(defn- color-input
  [input-id testid key hex]
  [:input (assoc {:id input-id
                  :data-testid testid
                  :on-change #(rf/dispatch
                               [:easy-cv.ui.views.preview/set-color-opt
                                key
                                (.. % -target -value)])
                  :class (cls "w-7 h-6 rounded border cursor-pointer"
                              "bg-transparent")}
                 (keyword "type") "color"
                 (keyword "value") hex)])

(defn- color-picker-row
  [resolved-colors {:color/keys [key label testid]}]
  (let [hex (get resolved-colors key "#1e293b")
        input-id (str "cv-color-" (name key))]
    [:div {:class "cv-header-row"}
     [:label {:for input-id :class (cls "text-xs" t/text-secondary)} label]
     [:div {:class "flex items-center gap-1.5"}
      [:span {:class (cls "text-[11px] font-mono px-1.5 py-0.5 rounded border"
                          t/border-subtle t/text-muted)}
       hex]
      [color-input input-id testid key hex]]]))

(defn- personalized-colors-panel
  [style-cfg]
  (let [resolved (styles/resolve-cv-colors style-cfg)
        custom? (boolean (seq (:colors style-cfg)))]
    [:div {:class "space-y-2 pt-2 border-t border-slate-200/30"}
     [color-swatch-bar (:palette style-cfg)]
     [:div {:class "flex items-center justify-between pt-1"}
      [:span {:class (cls "text-xs font-semibold uppercase" t/text-muted)}
       "Custom Colors"]
      (when custom?
        [common/button
         {:size :xs :data-testid "cv-color-reset"
          :on-click #(rf/dispatch [:easy-cv.ui.views.preview/reset-colors])}
         "Reset"])]
     [:div {:class "space-y-1.5"}
      (for [cf color-fields]
        ^{:key (:color/key cf)}
        [color-picker-row resolved cf])]]))

(defn- bundle-buttons-bar
  []
  [:div {:class "cv-chip-row"}
   (for [bk (keys styles/style-bundles)]
     ^{:key bk}
     [common/button
      {:size :xs
       :on-click #(rf/dispatch [:easy-cv.ui.views.preview/apply-bundle bk])}
      (name bk)])])

(defn- style-select-specs
  []
  [["Design" :design (keys styles/design-presets) nil]
   ["Layout" :layout (keys styles/layout-presets) "cv-layout-select"]
   ["Font" :font (keys styles/font-presets) nil]
   ["Density" :density (keys styles/density-presets) nil]
   ["Chip Style" :chip-style (keys styles/chip-presets) nil]
   ["Title Order" :title-order title-order-options "cv-title-order-select"]
   ["LaTeX Template" :latex-template
    (mapv (juxt :tpl/key :tpl/label) latex-tpl/latex-template-options)
    "cv-latex-template-select"]])

(defn style-customizer-panel
  "Renders design, layout, font, density, chip, and color controls."
  [style-cfg]
  [common/card {:class "p-4 space-y-3"}
   [:h3 {:class "text-sm font-bold"} "Style Customizer"]
   [bundle-buttons-bar]
   (for [[lbl opt-k opts testid] (style-select-specs)]
     ^{:key opt-k}
     [style-select lbl opt-k (opt-k style-cfg) opts testid])
   [personalized-colors-panel style-cfg]])

(defn html-frame-pane
  "Render standalone HTML document inside an isolated printable iframe."
  [{:keys [html-str on-print on-open-window]}]
  [:div {:class "space-y-2" :data-testid "html-frame-pane"}
   [:div {:class "cv-toolbar print:hidden"}
    [common/button {:size :xs :variant :primary
                    :data-testid "frame-print-html-btn"
                    :on-click on-print}
     "Print HTML Frame"]
    [common/button {:size :xs :variant :tonal
                    :data-testid "frame-open-html-tab-btn"
                    :on-click on-open-window}
     "Open in New Window"]]
   [:iframe {:id "html-print-frame" :data-testid "html-print-frame"
             :title "Printable HTML CV" :srcDoc (or html-str "")
             :sandbox "allow-same-origin allow-modals"
             :class "w-full h-[640px] rounded border bg-white"}]])

(defn export-buttons-panel
  "Render HTML/LaTeX/Markdown/JSON-LD export, print, and open-window buttons."
  [{:keys [specs html-str export-msg on-print on-open-window
           on-download on-sql]}]
  [common/card {:class "p-4 space-y-2"}
   [:h3 {:class "text-sm font-bold"} "Export & Print"]
   [:div {:class "cv-toolbar"}
    [common/button {:size :xs :variant :primary :data-testid "print-sheet-btn"
                    :on-click on-print} "Print / PDF"]
    [common/button {:size :xs :variant :tonal
                    :data-testid "open-html-window-btn"
                    :on-click #(on-open-window html-str)} "Open HTML Window"]
    (for [{:export/keys [label file mime content]} specs]
      ^{:key label}
      [common/button {:size :xs :on-click #(on-download file mime content)}
       label])
    [common/button {:size :xs :on-click on-sql} "SQL JSON"]]
   (when export-msg
     [:p {:role "status" :class (cls "text-xs" t/text-muted)} export-msg])])
