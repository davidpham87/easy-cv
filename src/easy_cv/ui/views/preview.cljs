(ns easy-cv.ui.views.preview
  "Style Customizer, live CV preview, and multi-format export view."
  (:require [clojure.string :as str]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.db :as db]
            [easy-cv.core.honeysql :as honeysql]
            [easy-cv.core.io :as io]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.pdf :as pdf-core]
            [easy-cv.core.render :as render]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.browser]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.latex-wasm]
            [easy-cv.fx.react-pdf]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.styles :as styles]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.preview-style :as preview-style]
            [re-frame.core :as rf]))

(def default-style
  "Default visual style selection for live CV preview."
  {:design :academic
   :layout :single-col
   :font :sans
   :density :balanced
   :chip-style :pill})

(def source-tabs
  "Output format tabs displayed in the source inspector."
  io/source-tab-formats)

(defn- font-preset->cv-font
  [font-key]
  (let [fam (get-in styles/font-presets [font-key :font-family] "Inter")]
    {:heading fam :body fam :mono "JetBrains Mono"}))

(defn style-cfg->cv-style
  "Converts a preview style-cfg map into a CVStyle-compatible map for CVConfig."
  [style-cfg]
  (let [{:keys [design layout font density chip-style palette colors]}
        (merge default-style style-cfg)]
    (cond-> {:theme design
             :layout layout
             :font (font-preset->cv-font font)
             :font-preset font}
      density (assoc :density density)
      chip-style (assoc :chip-style chip-style)
      palette (assoc :palette palette)
      (seq colors) (assoc :colors colors))))

(defn apply-style-to-canonical
  "Merges [:render :style] selections onto a solved CanonicalCV."
  [canonical style-cfg]
  (when canonical
    (update canonical :cv/style merge (style-cfg->cv-style style-cfg))))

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
     :site (render/render-cv :site canonical {})}))

(defn- format-rendered-output
  "Format a single rendered output payload for the source inspector."
  [tab v]
  (cond
    (string? v) v
    (= :latex tab) (str (:tex v) "\n\n% --- BibTeX ---\n" (:bib v))
    (= :site tab)
    (str/join "\n"
              (for [[fname content] (sort-by key v)]
                (str "=== " fname " (" (count content) " chars) ===")))
    :else ""))

(defn- render-export-content
  "Render export payload for fmt-key on demand from canonical CV."
  [canonical fmt-key]
  (case fmt-key
    :latex (:tex (render/render-cv :latex canonical {}))
    :bibtex (:bib (render/render-cv :latex canonical {}))
    (render/render-cv fmt-key canonical {})))

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(defn- active-cv-id-in-db
  [app-db ds-db]
  (or (get-in app-db [:solver :active-cv-id])
      (when ds-db (:cv/id (first (db/list-cv-configs ds-db))))))

(defn- persist-style-fx
  "Updates [:render :style] and persists :cv/style onto the active CVConfig."
  [app-db ds-db update-style-fn]
  (let [next-db (update-in app-db [:render :style]
                           #(update-style-fn (merge default-style %)))
        new-style (get-in next-db [:render :style])
        cv-id (active-cv-id-in-db next-db ds-db)
        cfg (when (and ds-db cv-id) (db/find-cv-config ds-db cv-id))]
    (cond-> {:db next-db}
      cfg (assoc :ds/transact
                 [{:db/id [:cv/id cv-id]
                   :cv/style (style-cfg->cv-style new-style)}]))))

(rf/reg-event-fx
 ::set-style-opt
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ opt-key val-kw]]
   (persist-style-fx db ds-db #(assoc % opt-key val-kw))))

(rf/reg-event-fx
 ::apply-bundle
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ bundle-kw]]
   (let [bundle (get styles/style-bundles bundle-kw default-style)]
     (persist-style-fx db ds-db #(merge % bundle)))))

(rf/reg-event-fx
 ::apply-palette
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ palette-kw]]
   (let [pal (get styles/color-palettes palette-kw)]
     (persist-style-fx db ds-db #(assoc % :palette palette-kw :colors pal)))))

(rf/reg-event-fx
 ::set-color-opt
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ color-key hex-str]]
   (persist-style-fx db ds-db #(assoc-in % [:colors color-key] hex-str))))

(rf/reg-event-fx
 ::reset-colors
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (persist-style-fx db ds-db #(dissoc % :colors :palette))))

(rf/reg-event-db
 ::set-source-tab
 (fn [db [_ tab]]
   (assoc-in db [:render :source-tab] tab)))

(rf/reg-event-db
 ::set-preview-mode
 (fn [db [_ mode]]
   (assoc-in db [:render :preview-mode] mode)))

(rf/reg-event-fx
 ::download-export
 (fn [_ [_ filename mime-type content]]
   {:io/download-file {:io/content content
                       :io/filename filename
                       :io/mime-type mime-type}}))

(rf/reg-event-fx
 ::export-format
 (fn [_ [_ canonical fmt-key]]
   (when canonical
     (let [{:fmt/keys [filename mime]} (io/format-meta fmt-key)]
       {:io/download-file {:io/content (render-export-content canonical fmt-key)
                           :io/filename filename
                           :io/mime-type mime}}))))

(defn build-fallback-sql-export
  "Purely builds a SqlExportMap from in-memory DataScript DB and snapshots."
  [ds-db snapshots ts exported-at]
  (let [facts (mapv (fn [f]
                      {:uuid (str (:item/uuid f))
                       :entity_type (name (ag/fact-kind f))
                       :attrs_transit (pr-str f)
                       :updated_at ts
                       :archived (if (:item/archived? f) 1 0)})
                    (remove :cv/id (db/all-facts ds-db)))
        configs (mapv (fn [c]
                        {:uuid (str (:item/uuid c))
                         :title (or (:cv/title c) (str (:cv/id c)))
                         :config_transit (pr-str c)
                         :updated_at ts})
                      (db/list-cv-configs ds-db))
        snaps (mapv (fn [s]
                      (-> {:parent_id (some-> (:snapshot/parent s) str)
                           :label (or (:snapshot/label s) "")
                           :schema_version (or (:snapshot/schema-version s) 1)
                           :db_transit (pr-str (:snapshot/db s))
                           :created_at (or (:snapshot/created-at s) ts)}
                          (assoc (keyword "id") (str (:snapshot/id s)))))
                    snapshots)]
    (honeysql/sql-tables->json-map
     {:facts facts :cv_configs configs :snapshots snaps}
     exported-at)))

(defn- empty-sql-export?
  [payload]
  (let [tables (:tables payload)]
    (or (not (map? tables))
        (every? empty? (vals tables)))))

(rf/reg-event-fx
 ::export-sql-json
 (fn [_ _]
   {:worker/send {:worker/op :persistence/export-sql-json
                  :worker/payload {:exported-at (.toISOString (js/Date.))}
                  :worker/on-success [::sql-export-ready]
                  :worker/on-error [::sql-export-failed]}}))

(rf/reg-event-fx
 ::sql-export-ready
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ payload]]
   (let [final-payload (if (and (empty-sql-export? payload) ds-db)
                         (build-fallback-sql-export
                          ds-db
                          (get-in db [:archive :snapshots] [])
                          (.now js/Date)
                          (or (:exported-at payload) (.toISOString (js/Date.))))
                         payload)]
     {:db (assoc-in db [:render :export-msg] "SQL JSON exported")
      :io/download-file {:io/content (js/JSON.stringify (clj->js final-payload) nil 2)
                         :io/filename "easy-cv-sql-dump.json"
                         :io/mime-type "application/json"}})))

(rf/reg-event-fx
 ::sql-export-failed
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ err]]
   (if ds-db
     (let [payload (build-fallback-sql-export
                    ds-db
                    (get-in db [:archive :snapshots] [])
                    (.now js/Date)
                    (.toISOString (js/Date.)))]
       {:db (assoc-in db [:render :export-msg] "SQL JSON exported")
        :io/download-file {:io/content (js/JSON.stringify (clj->js payload) nil 2)
                           :io/filename "easy-cv-sql-dump.json"
                           :io/mime-type "application/json"}})
     {:db (assoc-in db [:render :export-msg]
                    (str "SQL export unavailable: "
                         (or (:msg/op err) "worker not ready")))})))

(rf/reg-event-fx
 ::print-pdf
 (fn [_ _]
   {:browser/print! true}))

(rf/reg-event-db
 ::set-latex-engine
 (fn [db [_ engine-kw]]
   (assoc-in db [:render :latex-wasm :engine]
             (lw/normalize-engine engine-kw))))

(rf/reg-event-fx
 ::compile-latex-pdf
 (fn [{:keys [db]} [_ canonical-or-outputs]]
   (let [latex-out (or (:latex canonical-or-outputs)
                       (when canonical-or-outputs
                         (render/render-cv :latex canonical-or-outputs {})))
         wasm-state (get-in db [:render :latex-wasm])
         engine (lw/normalize-engine (:engine wasm-state))
         req-id (inc (or (:req-id wasm-state) 0))]
     {:db (update-in db [:render :latex-wasm] merge
                     {:engine engine
                      :pdf/backend :latex-wasm
                      :latex/status :compiling
                      :req-id req-id
                      :error nil})
      :latex/compile {:tex (:tex latex-out)
                      :bib (:bib latex-out)
                      :engine engine
                      :req-id req-id
                      :on-success [::latex-compile-ok]
                      :on-error [::latex-compile-err]}})))

(rf/reg-event-fx
 ::compile-react-pdf
 (fn [{:keys [db]} [_ canonical style-cfg]]
   (let [req-id (inc (or (get-in db [:render :latex-wasm :req-id]) 0))]
     {:db (update-in db [:render :latex-wasm] merge
                     {:latex/status :compiling
                      :pdf/backend :react-pdf
                      :req-id req-id
                      :error nil})
      :react-pdf/compile {:canonical canonical
                          :style-cfg style-cfg
                          :req-id req-id
                          :on-success [::latex-compile-ok]
                          :on-error [::latex-compile-err]}})))

(defn- stale-reply?
  [cur-req-id reply-req-id]
  (and (some? reply-req-id)
       (some? cur-req-id)
       (not= reply-req-id cur-req-id)))

(rf/reg-event-fx
 ::latex-compile-ok
 (fn [{:keys [db]} [_ {:keys [outcome pdf-url pdf-uint8 req-id]}]]
   (let [cur-state (get-in db [:render :latex-wasm])
         cur-req-id (:req-id cur-state)
         prev-url (:pdf-url cur-state)]
     (if (stale-reply? cur-req-id req-id)
       (cond-> {}
         pdf-url (assoc :browser/revoke-object-url pdf-url))
       (cond-> {:db (-> db
                        (update-in [:render :latex-wasm] merge
                                   {:latex/status :ready
                                    :pdf-url pdf-url
                                    :pdf-uint8 pdf-uint8
                                    :pdf-bytes (:pdf-bytes outcome)
                                    :log (:log outcome)
                                    :error nil})
                        (assoc-in [:render :preview-mode] :pdf))}
         (and prev-url (not= prev-url pdf-url))
         (assoc :browser/revoke-object-url prev-url))))))

(rf/reg-event-db
 ::latex-compile-err
 (fn [db [_ outcome]]
   (let [cur-req-id (get-in db [:render :latex-wasm :req-id])]
     (if (stale-reply? cur-req-id (:req-id outcome))
       db
       (update-in db [:render :latex-wasm] merge
                  {:latex/status :error
                   :log (:log outcome)
                   :error (or (:error outcome)
                              (not-empty (:log outcome))
                              (str "Exit " (:exit-code outcome)))})))))

(rf/reg-sub
 ::latex-wasm
 (fn [db _]
   (merge (pdf-core/initial-state) (get-in db [:render :latex-wasm]))))

(rf/reg-sub
 ::style-config
 (fn [db _]
   (merge default-style (get-in db [:render :style]))))

(rf/reg-sub ::source-tab
            (fn [db _] (get-in db [:render :source-tab] :html)))
(rf/reg-sub ::preview-mode
            (fn [db _] (get-in db [:render :preview-mode] :sheet)))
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

(rf/reg-sub
 ::active-source-text
 :<- [::resolved-cv]
 :<- [::preview-mode]
 :<- [::source-tab]
 (fn [[canonical mode tab] _]
   (when (and canonical (= mode :source))
     (format-rendered-output tab (render/render-cv tab canonical {})))))

(def ^:private export-format-keys
  [:html :latex :bibtex :markdown :json-ld])

(defn- latex-compile-status-bar
  [{:keys [pdf-bytes error pdf-uint8] status :latex/status}]
  [:div {:class "space-y-1"}
   (when (= status :ready)
     [:div {:class "flex flex-wrap items-center gap-2"}
      [:span {:data-testid "latex-compile-status"
              :class "text-xs font-medium text-emerald-500"}
       (str "Compiled PDF (" pdf-bytes " bytes)")]
      (when pdf-uint8
        [common/button
         {:size :xs :data-testid "download-compiled-pdf-btn"
          :on-click #(rf/dispatch [::download-export "cv.pdf"
                                   "application/pdf" pdf-uint8])}
         "Download cv.pdf"])])
   (when (= status :error)
     [:p {:data-testid "latex-compile-error"
          :class "text-xs text-rose-500"}
      error])])

(defn- busytex-controls
  [engine canonical busy?]
  [:<>
   [common/select
    (assoc {:data-testid "latex-engine-select"
            :on-change #(rf/dispatch [::set-latex-engine
                                      (keyword (.. % -target -value))])}
           :value (name engine))
    (for [{:engine/keys [key label]} lw/engine-labels]
      ^{:key key}
      [:option (assoc {} :value (name key)) label])]
   [common/button
    {:size :xs :disabled busy? :data-testid "compile-latex-pdf-btn"
     :on-click #(rf/dispatch [::compile-latex-pdf canonical])}
    (if busy? "Compiling..." "Compile PDF (BusyTeX)")]])

(defn- pdf-engine-panel
  [canonical style-cfg latex-state]
  (let [busy? (= :compiling (:latex/status latex-state))]
    [common/card {:class "p-4 space-y-2"}
     [:h3 {:class "text-sm font-bold"} "PDF Build (React-PDF / BusyTeX)"]
     [:div {:class "flex flex-wrap items-center gap-2"}
      [common/button
       {:size :xs :variant :primary :disabled busy?
        :data-testid "compile-react-pdf-btn"
        :on-click #(rf/dispatch [::compile-react-pdf canonical style-cfg])}
       (if busy? "Building..." "Instant PDF (React-PDF)")]
      [busytex-controls (:engine latex-state) canonical busy?]]
     [latex-compile-status-bar latex-state]]))

(defn- export-buttons-panel
  [canonical export-msg]
  [common/card {:class "p-4 space-y-2"}
   [:h3 {:class "text-sm font-bold"} "Export & Print"]
   [:div {:class "flex flex-wrap gap-2"}
    [common/button {:size :xs :variant :primary
                    :on-click #(rf/dispatch [::print-pdf])}
     "Print / PDF"]
    (for [fmt-key export-format-keys
          :let [{:fmt/keys [ext]} (io/format-meta fmt-key)]]
      ^{:key fmt-key}
      [common/button
       {:size :xs
        :on-click #(rf/dispatch [::export-format canonical fmt-key])}
       ext])
    [common/button
     {:size :xs :on-click #(rf/dispatch [::export-sql-json])}
     "SQL JSON"]]
   (when export-msg
     [:p {:class (t/cls "text-xs" t/text-muted)} export-msg])])

(defn- live-sheet-preview
  [canonical style-cfg]
  [:div (assoc {} :id "cv-sheet" :class "print:shadow-none")
   [cv-blocks/cv-preview
    canonical
    {:font-preset (:font style-cfg)
     :density (:density style-cfg)
     :chip-style (:chip-style style-cfg)
     :colors (:colors style-cfg)
     :class-overrides {:sheet "print:shadow-none print:border-0"}}]])

(defn- compiled-pdf-pane
  [{:keys [pdf-url log error] status :latex/status}]
  [:div {:class "space-y-3" :data-testid "compiled-pdf-pane"}
   (cond
     (= status :compiling)
     [common/card {} "Compiling PDF document..."]
     (or (= status :error) error)
     [common/card {} (str "Compilation failed: " error)]
     (and (= status :ready) pdf-url)
     [:iframe {:src pdf-url :title "Compiled LaTeX PDF"
               :data-testid "compiled-pdf-frame"
               :class "w-full h-[65dvh] lg:h-[640px] rounded border"}]
     :else
     [common/card {} "Click Instant PDF (React-PDF) or Compile PDF (BusyTeX) to build the PDF."])
   (when (seq log)
     [:details {:class "text-xs"}
      [:summary {:class "cursor-pointer font-semibold"} "LaTeX Log"]
      [common/pre-block {:content log}]])])

(defn- preview-toolbar
  [mode tab]
  [:div {:class (t/cls "flex flex-wrap items-center justify-between gap-2"
                       "pb-3 mb-4 border-b print:hidden" t/border-subtle)}
   [:div {:class "flex flex-wrap gap-2"}
    (for [[m lbl] [[:sheet "Live Sheet"]
                   [:source "Source Inspector"]
                   [:pdf "Compiled PDF"]]]
      ^{:key m}
      [common/button {:size :sm :variant (when (= mode m) :primary)
                      :on-click #(rf/dispatch [::set-preview-mode m])}
       lbl])]
   (when (= mode :source)
     [:div {:class "flex flex-wrap gap-2"}
      (for [{:fmt/keys [key label]} source-tabs]
        ^{:key key}
        [common/button {:size :xs :variant (when (= tab key) :primary)
                        :on-click #(rf/dispatch [::set-source-tab key])}
         label])])])

(defn- preview-pane
  [canonical style-cfg source-text mode tab latex-state]
  [:div {:class "p-4 lg:p-6 overflow-auto h-full min-w-0"}
   [preview-toolbar mode tab]
   (if canonical
     (case mode
       :source [common/pre-block {:content (or source-text "")}]
       :pdf [compiled-pdf-pane latex-state]
       [live-sheet-preview canonical style-cfg])
     [common/card {} "No CVConfig found in DataScript archive."])])

(defn view
  "Style Customizer, live preview, and multi-format export view."
  []
  (let [style-cfg @(rf/subscribe [::style-config])
        mode @(rf/subscribe [::preview-mode])
        tab @(rf/subscribe [::source-tab])
        canonical @(rf/subscribe [::resolved-cv])
        source-text @(rf/subscribe [::active-source-text])
        export-msg @(rf/subscribe [::export-msg])
        latex-state @(rf/subscribe [::latex-wasm])]
    [layout/split-view {:ratio :1-2
                        :left-label "Style & Export"
                        :right-label "Live Preview"}
     [:div {:class "p-4 lg:p-6 space-y-4 print:hidden min-w-0"}
      [preview-style/style-customizer-panel
       style-cfg
       {:on-set-style-opt #(rf/dispatch [::set-style-opt %1 %2])
        :on-apply-palette #(rf/dispatch [::apply-palette %])
        :on-set-color-opt #(rf/dispatch [::set-color-opt %1 %2])
        :on-reset-colors  #(rf/dispatch [::reset-colors])
        :on-apply-bundle  #(rf/dispatch [::apply-bundle %])}]
      (when canonical
        [:<>
         [export-buttons-panel canonical export-msg]
         [pdf-engine-panel canonical style-cfg latex-state]])]
     [preview-pane canonical style-cfg source-text mode tab latex-state]]))
