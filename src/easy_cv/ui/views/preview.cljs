(ns easy-cv.ui.views.preview
  "Style Customizer, live CV preview, and multi-format export view."
  (:require [clojure.string :as str]
            [easy-cv.core.db :as db]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.render :as render]
            [easy-cv.core.render.latex-templates :as tpl]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.latex-wasm]
            [easy-cv.fx.react-pdf]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.styles :as styles]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.preview-latex :as preview-latex]
            [easy-cv.ui.views.preview-style :as preview-style]
            [re-frame.core :as rf]))

(def default-style
  "Default visual style selection for live CV preview."
  {:design :academic
   :layout :two-col
   :font :sans
   :density :balanced
   :chip-style :pill
   :latex-template :editorial-two-col
   :latex-config tpl/default-latex-config
   :title-order :institution-first})

(def source-tabs
  "Output format tabs displayed in the source inspector."
  [{:fmt/key :html :fmt/label "HTML"}
   {:fmt/key :latex :fmt/label "LaTeX / Bib"}
   {:fmt/key :markdown :fmt/label "Markdown"}
   {:fmt/key :json-ld :fmt/label "JSON-LD"}
   {:fmt/key :site :fmt/label "Static Site"}
   {:fmt/key :web-cv :fmt/label "Web CV"}])

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- font-preset->cv-font
  [font-key]
  (let [fam (get-in styles/font-presets [font-key :font-family] "Inter")]
    {:heading fam :body fam :mono "JetBrains Mono"}))

(defn apply-style-to-canonical
  "Merges [:render :style] selections onto a solved CanonicalCV."
  [canonical style-cfg]
  (when canonical
    (let [merged (merge default-style style-cfg)
          {:keys [design layout font chip-style palette
                  latex-template latex-config title-order]} merged
          resolved-colors (styles/resolve-cv-colors merged)
          base {:theme design
                :layout layout
                :font (font-preset->cv-font font)
                :colors resolved-colors}]
      (update canonical :cv/style merge
              (cond-> base
                chip-style (assoc :chip-style chip-style)
                latex-template (assoc :latex-template latex-template)
                (seq latex-config) (assoc :latex-config latex-config)
                title-order (assoc :title-order title-order)
                palette (assoc :palette palette))))))

(defn solve-active-cv
  "Purely resolves the active (or first) CVConfig from DataScript db."
  [dval active-cv-id style-cfg]
  (when dval
    (let [cv-id (or active-cv-id (:cv/id (first (db/list-cv-configs dval))))]
      (when cv-id
        (try
          (-> (solver/solve-cv dval cv-id)
              (apply-style-to-canonical style-cfg))
          (catch :default _ nil))))))

(defn render-all-formats
  "Purely renders CanonicalCV into all supported export payloads."
  [canonical]
  (when canonical
    {:html (render/render-cv :html canonical {})
     :latex (render/render-cv :latex canonical {})
     :markdown (render/render-cv :markdown canonical {})
     :json-ld (render/render-cv :json-ld canonical {})
     :site (render/render-cv :site canonical {})
     :web-cv (try (render/render-cv :web-cv canonical {})
                  (catch :default e
                    {:web/error (ex-message e)}))}))

(defn- format-source-text
  [outputs tab]
  (let [v (get outputs tab)]
    (cond
      (string? v) v
      (= :latex tab) (str (:tex v) "\n\n% --- BibTeX ---\n" (:bib v))
      (= :web-cv tab) (or (:web/config-edn v)
                          (:web/config-json v)
                          (when-let [err (:web/error v)] (str "Error: " err))
                          "")
      (= :site tab)
      (str/join "\n"
                (for [[fname content] (sort-by key v)]
                  (str "=== " fname " (" (count content) " chars) ===")))
      :else "")))

(rf/reg-fx
 :render/print!
 (fn [opts]
   (when (exists? js/window)
     (if (and (map? opts) (:defer? opts))
       (if (exists? js/requestAnimationFrame)
         (js/requestAnimationFrame
          #(js/requestAnimationFrame (fn [] (.print js/window))))
         (.print js/window))
       (.print js/window)))))

(rf/reg-fx
 :render/open-html-window!
 (fn [html-str]
   (when (and (exists? js/Blob) (exists? js/URL) (exists? js/window)
              (not (str/blank? html-str)))
     (let [blob (js/Blob. #js [html-str] #js {"type" "text/html;charset=utf-8"})
           url (js/URL.createObjectURL blob)]
       (js/window.open url "_blank" "noopener")
       (when (exists? js/URL.revokeObjectURL)
         (js/setTimeout #(js/URL.revokeObjectURL url) 60000))))))

(rf/reg-fx
 :render/print-html-frame!
 (fn [_]
   (when (exists? js/document)
     (when-let [^js frm (js/document.querySelector "#html-print-frame")]
       (when-let [^js cw (.-contentWindow frm)]
         (.focus cw)
         (.print cw))))))

(rf/reg-event-db
 ::set-style-opt
 (fn [db [_ opt-key val-kw]]
   (assoc-in db [:render :style opt-key] val-kw)))

(rf/reg-event-db
 ::apply-bundle
 (fn [db [_ bundle-kw]]
   (let [bundle (get styles/style-bundles bundle-kw default-style)]
     (update-in db [:render :style] merge bundle))))

(rf/reg-event-db
 ::apply-palette
 (fn [db [_ palette-kw]]
   (let [pal (get styles/color-palettes palette-kw)]
     (-> db
         (assoc-in [:render :style :palette] palette-kw)
         (assoc-in [:render :style :colors] pal)))))

(rf/reg-event-db
 ::set-color-opt
 (fn [db [_ color-key hex-str]]
   (assoc-in db [:render :style :colors color-key] hex-str)))

(rf/reg-event-db
 ::reset-colors
 (fn [db _]
   (update-in db [:render :style] dissoc :colors :palette)))

(rf/reg-event-db
 ::set-source-tab
 (fn [db [_ tab]]
   (assoc-in db [:render :source-tab] tab)))

(rf/reg-event-db
 ::set-preview-mode
 (fn [db [_ mode]]
   (if (= mode :latex-studio)
     (-> db
         (assoc-in [:render :sidebar-tab] :latex-studio)
         (assoc-in [:render :preview-mode] :pdf))
     (assoc-in db [:render :preview-mode] mode))))

(rf/reg-event-db
 ::set-sidebar-tab
 (fn [db [_ tab]]
   (cond-> (assoc-in db [:render :sidebar-tab] tab)
     (= tab :latex-studio) (assoc-in [:render :preview-mode] :pdf))))

(rf/reg-event-fx
 ::download-export
 (fn [_ [_ filename mime-type content]]
   {:io/download-file {:io/content content
                       :io/filename filename
                       :io/mime-type mime-type}}))

(rf/reg-event-fx
 ::export-sql-json
 (fn [_ _]
   {:worker/send {:worker/op :persistence/export-sql-json
                  :worker/payload {:exported-at (.toISOString (js/Date.))}
                  :worker/on-success [::sql-export-ready]
                  :worker/on-error [::sql-export-failed]}}))

(rf/reg-event-fx
 ::sql-export-ready
 (fn [{:keys [db]} [_ payload]]
   {:db (assoc-in db [:render :export-msg] "SQL JSON exported")
    :io/download-file {:io/content (js/JSON.stringify (clj->js payload) nil 2)
                       :io/filename "easy-cv-sql-dump.json"
                       :io/mime-type "application/json"}}))

(rf/reg-event-db
 ::sql-export-failed
 (fn [db [_ err]]
   (assoc-in db [:render :export-msg]
             (str "SQL export unavailable: "
                  (or (:msg/op err) "worker not ready")))))

(rf/reg-event-fx
 ::print-pdf
 (fn [{:keys [db]} _]
   (let [mode (get-in db [:render :preview-mode] :sheet)]
     (if (= mode :sheet)
       {:render/print! true}
       {:db (assoc-in db [:render :preview-mode] :sheet)
        :render/print! {:defer? true}}))))

(rf/reg-event-fx
 ::open-html-window
 (fn [_ [_ html-str]]
   {:render/open-html-window! html-str}))

(rf/reg-event-fx
 ::print-html-frame
 (fn [_ _]
   {:render/print-html-frame! true}))

(rf/reg-event-db
 ::set-latex-engine
 (fn [db [_ engine-kw]]
   (assoc-in db [:render :latex-wasm :engine]
             (lw/normalize-engine engine-kw))))

(rf/reg-event-fx
 ::compile-latex-pdf
 (fn [{:keys [db]} [_ {:keys [latex auto?]}]]
   (let [wasm-state (get-in db [:render :latex-wasm])
         engine (lw/normalize-engine (:engine wasm-state))
         tex (:tex latex)]
     {:db (-> db
              (update-in [:render :latex-wasm] merge
                         {:engine engine :latex/status :compiling
                          :latex/auto? (boolean auto?) :error nil})
              (update-in [:render :latex-auto] merge
                         {:pending? false :last-compiled-tex tex
                          :last-seen-tex tex}))
      :latex/cancel-autocompile! true
      :latex/compile {:tex tex :bib (:bib latex) :engine engine
                      :prev-url (:pdf-url wasm-state)
                      :on-success [::latex-compile-ok]
                      :on-error [::latex-compile-err]}})))

(rf/reg-event-fx
 ::compile-react-pdf
 (fn [{:keys [db]} [_ canonical style-cfg]]
   (let [prev-url (get-in db [:render :latex-wasm :pdf-url])]
     {:db (update-in db [:render :latex-wasm] merge
                     {:latex/status :compiling :pdf/backend :react-pdf
                      :latex/auto? false :error nil})
      :latex/cancel-autocompile! true
      :react-pdf/compile {:canonical canonical
                          :style-cfg style-cfg
                          :prev-url prev-url
                          :on-success [::latex-compile-ok]
                          :on-error [::latex-compile-err]}})))

(rf/reg-event-db
 ::latex-compile-ok
 (fn [db [_ {:keys [outcome pdf-url pdf-uint8]}]]
   (let [auto? (boolean (get-in db [:render :latex-wasm :latex/auto?]))]
     (cond-> (update-in db [:render :latex-wasm] merge
                        {:latex/status :ready :pdf-url pdf-url
                         :pdf-uint8 pdf-uint8 :pdf-bytes (:pdf-bytes outcome)
                         :log (:log outcome) :error nil})
       (not auto?) (assoc-in [:render :preview-mode] :pdf)))))

(rf/reg-event-db
 ::latex-compile-err
 (fn [db [_ outcome]]
   (update-in db [:render :latex-wasm] merge
              {:latex/status :error
               :pdf-url nil
               :pdf-uint8 nil
               :pdf-bytes nil
               :log (:log outcome)
               :error (or (:error outcome)
                          (lw/extract-error-summary outcome))})))

(rf/reg-sub
 ::latex-wasm
 (fn [db _]
   (merge (lw/initial-state) (get-in db [:render :latex-wasm]))))

(rf/reg-sub
 ::style-config
 (fn [db _]
   (merge default-style (get-in db [:render :style]))))

(rf/reg-sub ::source-tab
            (fn [db _] (get-in db [:render :source-tab] :html)))
(rf/reg-sub ::preview-mode
            (fn [db _] (get-in db [:render :preview-mode] :sheet)))
(rf/reg-sub ::sidebar-tab
            (fn [db _] (get-in db [:render :sidebar-tab] :style)))
(rf/reg-sub ::export-msg (fn [db _] (get-in db [:render :export-msg])))
(rf/reg-sub ::active-cv-id (fn [db _] (get-in db [:solver :active-cv-id])))

(rf/reg-sub
 ::resolved-cv
 :<- [::fx-ds/db]
 :<- [::active-cv-id]
 :<- [::style-config]
 (fn [[dval active-id style-cfg] _]
   (solve-active-cv dval active-id style-cfg)))

(rf/reg-sub
 ::rendered-outputs
 :<- [::resolved-cv]
 (fn [canonical _]
   (render-all-formats canonical)))

(defn- extra-export-specs
  [outputs]
  (let [web-cfg (get-in outputs [:web-cv :web/config])
        web-json (get-in outputs [:web-cv :web/config-json])
        site-map (:site outputs)]
    (cond-> []
      web-cfg
      (conj {:export/label "cv.config.edn" :export/file "cv.config.edn"
             :export/mime "application/edn"
             :export/content (pr-str web-cfg)})
      (and web-cfg web-json)
      (conj {:export/label "cv.config.json" :export/file "cv.config.json"
             :export/mime "application/json" :export/content web-json})
      (map? site-map)
      (conj {:export/label "site.json" :export/file "cv-site.json"
             :export/mime "application/json"
             :export/content (js/JSON.stringify (clj->js site-map) nil 2)}))))

(defn- export-specs
  [outputs]
  (let [tex-bib (:latex outputs)]
    (into [{:export/label ".html" :export/file "cv.html"
            :export/mime "text/html" :export/content (:html outputs)}
           {:export/label ".tex" :export/file "cv.tex"
            :export/mime "application/x-tex" :export/content (:tex tex-bib)}
           {:export/label ".bib" :export/file "cv.bib"
            :export/mime "text/plain" :export/content (:bib tex-bib)}
           {:export/label ".md" :export/file "cv.md"
            :export/mime "text/markdown" :export/content (:markdown outputs)}
           {:export/label ".jsonld" :export/file "cv.jsonld"
            :export/mime "application/ld+json"
            :export/content (:json-ld outputs)}]
          (extra-export-specs outputs))))

(defn- latex-compile-status-bar
  [{:keys [pdf-bytes error pdf-uint8] status :latex/status}]
  [:div {:class "space-y-1"}
   (when (= status :ready)
     [:div {:class "cv-toolbar"}
      [:span {:role "status"
              :data-testid "latex-compile-status"
              :class "text-xs font-medium text-emerald-500"}
       (str "Compiled PDF (" pdf-bytes " bytes)")]
      (when pdf-uint8
        [common/button
         {:size :xs :data-testid "download-compiled-pdf-btn"
          :on-click #(rf/dispatch [::download-export "cv.pdf"
                                   "application/pdf" pdf-uint8])}
         "Download cv.pdf"])])
   (when (= status :error)
     [:p {:role "alert"
          :data-testid "latex-compile-error"
          :class "text-xs text-rose-500"}
      error])])

(defn- busytex-controls
  [engine outputs busy?]
  [:<>
   [:label {:for "latex-engine-select" :class "sr-only"} "LaTeX engine"]
   [common/select
    (assoc {:id "latex-engine-select"
            :data-testid "latex-engine-select"
            :on-change #(rf/dispatch [::set-latex-engine
                                      (keyword (.. % -target -value))])}
           :value (name engine))
    (for [{:engine/keys [key label]} lw/engine-labels]
      ^{:key key}
      [:option (assoc {} :value (name key)) label])]
   [common/button
    {:size :xs :disabled busy? :data-testid "compile-latex-pdf-btn"
     :on-click #(rf/dispatch [::compile-latex-pdf outputs])}
    (if busy? "Compiling..." "Compile PDF (BusyTeX)")]])

(defn- pdf-engine-panel
  [canonical style-cfg outputs latex-state]
  (let [busy? (= :compiling (:latex/status latex-state))]
    [common/card {:class "p-4 space-y-2"}
     [:div {:class "cv-header-row"}
      [:h3 {:class "text-sm font-bold"} "PDF Build (React-PDF / BusyTeX)"]
      [common/button {:size :xs :data-testid "open-latex-studio-btn"
                      :on-click #(rf/dispatch
                                  [::set-sidebar-tab :latex-studio])}
       "LaTeX Config & Editor"]]
     [:div {:class "cv-toolbar"}
      [common/button
       {:size :xs :variant :primary :disabled busy?
        :data-testid "compile-react-pdf-btn"
        :on-click #(rf/dispatch [::compile-react-pdf canonical style-cfg])}
       (if busy? "Building..." "Instant PDF (React-PDF)")]
      [busytex-controls (:engine latex-state) outputs busy?]]
     [latex-compile-status-bar latex-state]]))

(defn- export-buttons-panel
  [outputs export-msg]
  [preview-style/export-buttons-panel
   {:specs (export-specs outputs)
    :html-str (:html outputs)
    :export-msg export-msg
    :on-print #(rf/dispatch [::print-pdf])
    :on-open-window #(rf/dispatch [::open-html-window %])
    :on-download #(rf/dispatch [::download-export %1 %2 %3])
    :on-sql #(rf/dispatch [::export-sql-json])}])

(defn- live-sheet-action-bar
  [canonical style-cfg html-str busy?]
  [:div {:class "cv-toolbar mb-3 print:hidden"
         :data-testid "live-sheet-actions"}
   [common/button {:size :xs :variant :primary
                   :data-testid "live-sheet-print-btn"
                   :on-click #(rf/dispatch [::print-pdf])}
    "Print Live Sheet"]
   [common/button {:size :xs :variant :tonal
                   :data-testid "live-sheet-export-html-btn"
                   :on-click #(rf/dispatch
                               [::download-export "cv.html" "text/html"
                                (or html-str "")])}
    "Export Printable HTML"]
   [common/button {:size :xs :variant :tonal
                   :data-testid "live-sheet-open-html-btn"
                   :on-click #(rf/dispatch [::open-html-window html-str])}
    "Open Printable HTML"]
   [common/button {:size :xs :variant :tonal :disabled busy?
                   :data-testid "live-sheet-pdf-btn"
                   :on-click #(rf/dispatch
                               [::compile-react-pdf canonical style-cfg])}
    (if busy? "Building PDF..." "Export Colored PDF")]])

(defn- live-sheet-preview
  [canonical style-cfg outputs latex-state]
  (let [busy? (= :compiling (:latex/status latex-state))]
    [:<>
     [live-sheet-action-bar canonical style-cfg (:html outputs) busy?]
     [:div (assoc {} :id "cv-sheet" :class "print:shadow-none")
      [cv-blocks/cv-preview
       canonical
       {:density (:density style-cfg)
        :chip-style (:chip-style style-cfg)
        :title-order (:title-order style-cfg)
        :colors (:colors style-cfg)
        :class-overrides {:sheet "print:shadow-none print:border-0"}}]]]))

(def ^:private preview-modes
  [[:sheet "Live Sheet"]
   [:html-frame "HTML Frame"]
   [:source "Source Inspector"]
   [:pdf "Compiled PDF"]])

(defn- preview-toolbar
  [mode tab]
  [:div {:class (cls "cv-header-row pb-3 mb-4 border-b print:hidden"
                     t/border-subtle)}
   [:div {:class "cv-toolbar" :role "tablist" :aria-label "Preview modes"}
    (for [[m lbl] preview-modes]
      ^{:key m}
      [common/button {:size :sm :variant (when (= mode m) :primary)
                      :role "tab" :aria-selected (= mode m)
                      :data-testid (str "preview-mode-" (name m))
                      :on-click #(rf/dispatch [::set-preview-mode m])} lbl])]
   (when (= mode :source)
     [:div {:class "cv-toolbar" :role "tablist" :aria-label "Source formats"}
      (for [{:fmt/keys [key label]} source-tabs]
        ^{:key key}
        [common/button {:size :xs :variant (when (= tab key) :primary)
                        :role "tab" :aria-selected (= tab key)
                        :on-click #(rf/dispatch [::set-source-tab key])}
         label])])])

(defn- no-canonical-card
  "Render empty-config recovery card with one-click default config creation."
  []
  [common/card {:data-testid "preview-empty-config-card"}
   [:p {:class (str "text-sm mb-3 " t/text-muted)}
    (str "No CVConfig found in DataScript archive. Create a default config "
         "or add a new person & CV in Multi-CV Solver.")]
   [:div {:class "cv-toolbar"}
    [common/button
     {:variant :primary :size :sm
      :data-testid "preview-create-default-config-btn"
      :on-click #(rf/dispatch [:easy-cv.ui.views.solver/create-default-config])}
     "New Default Config"]
    [:a {:href "#/solver"
         :data-testid "preview-new-person-link"
         :class (cls "inline-flex items-center justify-center py-1.5 px-4"
                     "text-sm font-medium rounded-full border m3-interactive"
                     "cv-tonal-active" t/md-outline-variant t/bg-button-hover)
         :on-click #(rf/dispatch [:easy-cv.ui.views.solver/open-new-person])}
     "+ New Person & CV"]]])

(defn- render-mode-pane
  [canonical style-cfg outputs mode tab latex-state]
  (case mode
    :source [code-colors/code-editor-box
             {:format tab :value (format-source-text outputs tab)
              :read-only? true :testid "source-inspector-editor"
              :expanded? false :max-h-cls "max-h-[42rem]"}]
    :html-frame [preview-style/html-frame-pane
                 {:html-str (:html outputs)
                  :on-print #(rf/dispatch [::print-html-frame])
                  :on-open-window #(rf/dispatch [::open-html-window
                                                 (:html outputs)])}]
    :pdf [preview-latex/compiled-pdf-pane latex-state]
    [live-sheet-preview canonical style-cfg outputs latex-state]))

(defn- preview-pane
  [canonical style-cfg outputs mode tab latex-state]
  [:div {:class (cls "cv-page print:p-0 overflow-auto"
                     "print:overflow-visible h-full")}
   [preview-toolbar mode tab]
   (if canonical
     [render-mode-pane canonical style-cfg outputs mode tab latex-state]
     [no-canonical-card])])

(def ^:private sidebar-tabs
  [[:style "Style & Export"]
   [:latex-studio "LaTeX Studio"]])

(defn- sidebar-tab-id
  [k]
  (str "preview-sidebar-tab-" (name k)))

(defn- handle-sidebar-tab-keydown
  [target ^js e]
  (let [k (.-key e)]
    (when (#{"ArrowLeft" "ArrowRight" "Home" "End"} k)
      (.preventDefault e)
      (let [next-tab (case k
                       "Home" :style
                       "End" :latex-studio
                       (if (= target :style) :latex-studio :style))]
        (rf/dispatch [::set-sidebar-tab next-tab])
        (when-let [tablist (.. e -currentTarget (closest "[role='tablist']"))]
          (when-let [btn (.querySelector tablist
                                         (str "#" (sidebar-tab-id next-tab)))]
            (.focus btn)))))))

(defn- sidebar-tab-btn
  [active-tab k label]
  (let [active? (= active-tab k)]
    [:button {:type "button"
              :id (sidebar-tab-id k)
              :role "tab"
              :aria-selected active?
              :tab-index (if active? 0 -1)
              :data-testid (sidebar-tab-id k)
              :class (cls "w-full px-3 py-1.5 rounded-full text-xs font-medium"
                          "m3-interactive border"
                          (if active?
                            "cv-tonal-active border-current"
                            (cls "bg-transparent border-transparent opacity-80"
                                 "hover:opacity-100" t/text-secondary)))
              :on-click #(rf/dispatch [::set-sidebar-tab k])
              :on-key-down #(handle-sidebar-tab-keydown k %)}
     label]))

(defn- sidebar-tabs-bar
  [active-tab]
  [:div {:role "tablist"
         :aria-label "Style and LaTeX Studio"
         :data-testid "preview-sidebar-tabs"
         :class "cv-panel grid grid-cols-2 gap-1 p-1 rounded-full"}
   (for [[k lbl] sidebar-tabs]
     ^{:key k} [sidebar-tab-btn active-tab k lbl])])

(defn- preview-sidebar
  [canonical style-cfg outputs export-msg latex-state auto sidebar-tab]
  [:div {:class "cv-page space-y-4 print:hidden"}
   [preview-latex/autocompile-observer
    {:tex (get-in outputs [:latex :tex]) :bib (get-in outputs [:latex :bib])
     :last-seen-tex (:last-seen-tex auto)
     :compile-event ::compile-latex-pdf}]
   [sidebar-tabs-bar sidebar-tab]
   [:div {:role "tabpanel"
          :aria-labelledby (sidebar-tab-id sidebar-tab)
          :class "space-y-4"}
    (if (= sidebar-tab :latex-studio)
      [preview-latex/studio-pane
       {:style-cfg style-cfg :outputs outputs :latex-state latex-state
        :status-bar [latex-compile-status-bar latex-state]
        :compile-event ::compile-latex-pdf}]
      [:<>
       [preview-style/style-customizer-panel style-cfg]
       (when outputs
         [:<>
          [export-buttons-panel outputs export-msg]
          [pdf-engine-panel canonical style-cfg outputs latex-state]])])]])

(defn view
  "Style Customizer, live preview, and multi-format export view."
  []
  (let [[style-cfg mode tab sidebar-tab canonical export-msg latex-state
         ed auto]
        (mapv #(deref (rf/subscribe [%]))
              [::style-config ::preview-mode ::source-tab ::sidebar-tab
               ::resolved-cv ::export-msg ::latex-wasm
               ::preview-latex/latex-editor-state
               ::preview-latex/latex-auto-state])
        outputs (preview-latex/with-effective-tex
                  @(rf/subscribe [::rendered-outputs]) ed)]
    [layout/split-view {:ratio :1-2
                        :left-label "Style & Export"
                        :right-label "Live Preview"
                        :left-class "print:hidden"
                        :right-class (str "print:!w-full print:!h-auto "
                                          "print:!overflow-visible")}
     [preview-sidebar canonical style-cfg outputs export-msg
      latex-state auto sidebar-tab]
     [preview-pane canonical style-cfg outputs mode tab latex-state]]))
