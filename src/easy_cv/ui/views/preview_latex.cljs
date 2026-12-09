(ns easy-cv.ui.views.preview-latex
  "LaTeX component config (with help), syntax-colored editor, & auto-compile."
  (:require [clojure.string :as str]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.render.latex-templates :as tpl]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]
            [reagent.core :as r]))

(defonce ^:private autocompile-timer (atom nil))

(defn cancel-autocompile-timer!
  "Clear any pending buffered LaTeX auto-compile timer."
  []
  (when-let [id @autocompile-timer]
    (js/clearTimeout id)
    (reset! autocompile-timer nil)))

(rf/reg-fx
 :latex/cancel-autocompile!
 (fn [_]
   (cancel-autocompile-timer!)))

(rf/reg-fx
 :latex/schedule-autocompile!
 (fn [{:keys [delay-ms on-fire]}]
   (cancel-autocompile-timer!)
   (reset! autocompile-timer
           (js/setTimeout
            (fn []
              (reset! autocompile-timer nil)
              (when on-fire (on-fire)))
            (or delay-ms lw/default-autocompile-ms)))))

(rf/reg-event-db
 ::set-latex-config-opt
 (fn [db [_ k v]]
   (assoc-in db [:render :style :latex-config k] v)))

(rf/reg-event-db
 ::reset-latex-config
 (fn [db _]
   (assoc-in db [:render :style :latex-config] tpl/default-latex-config)))

(rf/reg-event-db
 ::set-latex-editor-tex
 (fn [db [_ txt]]
   (assoc-in db [:render :latex-editor]
             {:custom-tex txt :manual-override? true})))

(rf/reg-event-db
 ::reset-latex-editor
 (fn [db _]
   (assoc-in db [:render :latex-editor]
             {:custom-tex nil :manual-override? false})))

(rf/reg-event-fx
 ::toggle-latex-autocompile
 (fn [{:keys [db]} _]
   (let [enabled? (get-in db [:render :latex-auto :enabled?] true)
         next-enabled? (not enabled?)]
     {:db (update-in db [:render :latex-auto] merge
                     (cond-> {:enabled? next-enabled? :pending? false
                              :pending-tex nil :pending-bib nil}
                       next-enabled? (assoc :last-seen-tex nil)))
      :latex/cancel-autocompile! true})))

(rf/reg-event-fx
 ::notify-latex-input-changed
 (fn [{:keys [db]} [_ {:keys [tex bib compile-event initial?]}]]
   (let [auto (get-in db [:render :latex-auto])
         enabled? (get auto :enabled? true)]
     (cond
       initial?
       {:db (assoc-in db [:render :latex-auto :last-seen-tex] tex)}
       (and enabled? (not (str/blank? tex)))
       {:db (update-in db [:render :latex-auto] merge
                       {:last-seen-tex tex :pending-tex tex
                        :pending-bib bib :compile-event compile-event
                        :pending? true})
        :latex/schedule-autocompile!
        {:delay-ms lw/default-autocompile-ms
         :on-fire #(rf/dispatch [::run-buffered-autocompile])}}
       :else
       {:db (assoc-in db [:render :latex-auto :last-seen-tex] tex)}))))

(rf/reg-event-fx
 ::run-buffered-autocompile
 (fn [{:keys [db]} _]
   (let [auto (get-in db [:render :latex-auto])
         status (get-in db [:render :latex-wasm :latex/status])
         tex (:pending-tex auto)
         due? (lw/autocompile-due?
               {:enabled? (get auto :enabled? true) :tex tex
                :last-compiled-tex (:last-compiled-tex auto)
                :status status})]
     (cond-> {:db (assoc-in db [:render :latex-auto :pending?] false)}
       (and due? (:compile-event auto))
       (assoc :dispatch [(:compile-event auto)
                         {:latex {:tex tex :bib (:pending-bib auto)}
                          :auto? true}])))))

(rf/reg-sub
 ::latex-editor-state
 (fn [db _]
   (merge {:custom-tex nil :manual-override? false}
          (get-in db [:render :latex-editor]))))

(rf/reg-sub
 ::latex-auto-state
 (fn [db _]
   (merge {:enabled? true :pending? false}
          (get-in db [:render :latex-auto]))))

(defn- sync-autocompile!
  [this mount?]
  (let [{:keys [tex last-seen-tex] :as props} (r/props this)
        init? (and mount? (nil? last-seen-tex))]
    (when (not= tex last-seen-tex)
      (rf/dispatch [::notify-latex-input-changed
                    (assoc props :initial? init?)]))))

(defn autocompile-observer
  "Schedule 5s buffered BusyTeX compile whenever effective LaTeX inputs change."
  [_]
  (r/create-class
   {:component-did-mount #(sync-autocompile! % true)
    :component-did-update (fn [this _] (sync-autocompile! this false))
    :component-will-unmount (fn [_] (cancel-autocompile-timer!))
    :reagent-render (fn [_] nil)}))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- cfg-testid
  [k]
  (str "latex-cfg-" (str/replace (name k) "?" "")))

(defn- cfg-help-id
  [k]
  (str "latex-help-" (str/replace (name k) "?" "")))

(defn- parse-opt-int
  [s]
  (let [trimmed (str/trim (str (or s "")))]
    (when-not (str/blank? trimmed)
      (let [n (js/parseInt trimmed 10)]
        (when-not (js/isNaN n) n)))))

(defn- render-boolean-field
  [{:cfg/keys [key label]} val on-change]
  (let [cid (cfg-testid key)]
    [:label {:for cid
             :class "flex items-center justify-between gap-2 cursor-pointer"}
     [:span {:class (cls "text-xs font-semibold" t/text-secondary)} label]
     [:input {:id cid :type "checkbox" :checked (boolean val)
              :data-testid cid
              :aria-describedby (cfg-help-id key)
              :class "w-4 h-4 accent-indigo-600 cursor-pointer"
              :on-change #(do (on-change key (.. % -target -checked))
                              (r/flush))}]]))

(defn- render-number-field
  [{:cfg/keys [key label min max]} val opt? on-change]
  (let [cid (cfg-testid key)]
    [:div {:class "flex items-center justify-between gap-2"}
     [:label {:for cid :class (cls "text-xs font-semibold" t/text-secondary)}
      label]
     [common/input
      (assoc {:id cid :type "number" :min min :max max
              :class "w-24 text-xs py-1 px-2"
              :placeholder (if opt? "Auto" "")
              :data-testid cid
              :aria-describedby (cfg-help-id key)
              :on-change #(on-change key (parse-opt-int (.. % -target -value)))}
             :value (if (some? val) (str val) ""))]]))

(defn- render-select-field
  [{:cfg/keys [key label options]} val on-change]
  (let [cid (cfg-testid key)
        cur (cond (keyword? val) (str ":" (name val))
                  (some? val) (str val)
                  :else ":auto")
        decode #(if (str/starts-with? % ":") (keyword (subs % 1)) %)]
    [:div {:class "flex items-center justify-between gap-2"}
     [:label {:for cid :class (cls "text-xs font-semibold" t/text-secondary)}
      label]
     [common/select
      (assoc {:id cid :class "text-xs py-1 px-2 max-w-[160px]"
              :data-testid cid
              :aria-describedby (cfg-help-id key)
              :on-change #(on-change key (decode (.. % -target -value)))}
             :value cur)
      (for [[v lbl] options
            :let [sv (if (keyword? v) (str ":" (name v)) (str v))]]
        ^{:key sv}
        [:option (assoc {} :value sv) lbl])]]))

(defn- render-preamble-field
  [{:cfg/keys [key label]} val on-change]
  (let [cid (cfg-testid key)]
    [:div {:class "space-y-1"}
     [:label {:for cid
              :class (cls "text-xs font-semibold block" t/text-secondary)}
      label]
     [:div {:class (cls "border rounded overflow-hidden" t/border-default)}
      [code-colors/highlighted-textarea
       {:format :latex :value (or val "")
        :id cid :testid cid :aria-describedby (cfg-help-id key)
        :on-change #(on-change key %)
        :pad-cls "p-2" :min-h-cls "min-h-16" :bg-cls t/bg-input}]]]))

(defn- render-cfg-item
  [{:cfg/keys [key kind help] :as spec} lcfg on-change]
  (let [v (get lcfg key)
        hid (cfg-help-id key)]
    [:div {:key (name key)
           :class (cls "p-2.5 rounded border space-y-1"
                       t/border-subtle t/bg-page)}
     (case kind
       :boolean [render-boolean-field spec v on-change]
       :number [render-number-field spec v false on-change]
       :opt-number [render-number-field spec v true on-change]
       :select [render-select-field spec v on-change]
       :textarea [render-preamble-field spec v on-change])
     [:p {:id hid :data-testid hid
          :class (cls "text-[11px] leading-snug" t/text-muted)}
      help]]))

(defn latex-config-panel
  "Render user-editable LaTeX preamble controls with inline macro help."
  [{:keys [latex-config on-change on-reset]}]
  (let [merged (merge tpl/default-latex-config latex-config)]
    [common/card {:class "p-4 space-y-2.5" :data-testid "latex-config-panel"}
     [:div {:class "flex items-center justify-between gap-2"}
      [:div
       [:h3 {:class "text-sm font-bold"} "LaTeX Component Config"]
       [:p {:class (cls "text-[11px]" t/text-muted)}
        "Tune preamble macros cleanly; every setting explains its TeX target."]]
      [common/button {:size :xs :data-testid "reset-latex-config-btn"
                      :on-click on-reset} "Reset Config"]]
     [:div {:class "space-y-2"}
      (for [spec tpl/latex-config-specs]
        (render-cfg-item spec merged on-change))]]))

(defn- autocompile-badge
  [{:keys [enabled? pending?]} status]
  (let [[txt tone]
        (cond
          (not enabled?) ["Auto-compile: Removed" "text-amber-500"]
          (= :compiling status) ["Auto-compile: Compiling..." "text-indigo-400"]
          pending? ["Auto-compile: Buffered (5s)..." "text-sky-400"]
          :else ["Auto-compile: Active (5s)" "text-emerald-500"])]
    [:span {:role "status"
            :data-testid "latex-autocompile-status"
            :class (cls "text-xs font-medium" tone)}
     txt]))

(defn autocompile-controls
  "Render 5s auto-compile toggle/removal bar alongside manual compile actions."
  [{:keys [auto-state status manual-override? busy?
           on-toggle-auto on-compile on-reset-tex]}]
  (let [en? (:enabled? auto-state)]
    [:div {:class "flex flex-wrap items-center justify-between gap-2"}
     [autocompile-badge auto-state status]
     [:div {:class "flex flex-wrap gap-1.5"}
      [common/button {:size :xs :data-testid "toggle-latex-autocompile-btn"
                      :aria-pressed (boolean en?)
                      :variant (if en? :tonal :primary)
                      :on-click on-toggle-auto}
       (if en? "Remove Auto-Compile" "Enable Auto-Compile (5s)")]
      (when manual-override?
        [common/button {:size :xs :data-testid "reset-latex-editor-btn"
                        :on-click on-reset-tex} "Reset to Generated .tex"])
      [common/button {:size :xs :variant :primary :disabled busy?
                      :data-testid "studio-compile-latex-btn"
                      :on-click on-compile}
       (if busy? "Compiling..." "Compile Now")]]]))

(defn- editor-header
  [manual-override?]
  [:div
   [:h3 {:class "text-sm font-bold"} "LaTeX Code Editor (.tex)"]
   [:p {:class (cls "text-[11px]" t/text-muted)}
    (if manual-override?
      "Manual .tex override active (edits trigger 5s buffered compile)."
      "Live-synced with Config & CV; edit anywhere to customize .tex.")]])

(defn latex-code-editor-panel
  "Render syntax-highlighted LaTeX code editor with 5s auto-compile bar."
  [{:keys [tex manual-override? auto-state latex-state status-bar
           on-edit-tex on-toggle-auto on-compile on-reset-tex]}]
  (let [busy? (= :compiling (:latex/status latex-state))]
    [common/card {:class "p-4 space-y-2.5" :data-testid "latex-editor-panel"}
     [editor-header manual-override?]
     [autocompile-controls
      {:auto-state auto-state :status (:latex/status latex-state)
       :manual-override? manual-override? :busy? busy?
       :on-toggle-auto on-toggle-auto :on-compile on-compile
       :on-reset-tex on-reset-tex}]
     status-bar
     [:div {:class (cls "max-h-[420px] overflow-auto border rounded"
                        t/border-default)}
      [code-colors/highlighted-textarea
       {:format :latex :value (or tex "") :on-change on-edit-tex
        :testid "latex-code-editor-textarea" :pad-cls "p-3"
        :min-h-cls "min-h-64" :bg-cls t/bg-input}]]]))

(defn latex-studio-pane
  "Combined LaTeX Config + Code Editor workspace (optional status-bar/pdf-pane)."
  [{:keys [latex-config effective-tex manual-override? auto-state latex-state
           status-bar pdf-pane on-cfg-change on-cfg-reset on-edit-tex
           on-toggle-auto on-compile on-reset-tex]}]
  [:div {:class "space-y-4" :data-testid "latex-studio-pane"}
   [latex-config-panel
    {:latex-config latex-config
     :on-change on-cfg-change
     :on-reset on-cfg-reset}]
   [latex-code-editor-panel
    {:tex effective-tex :manual-override? manual-override?
     :auto-state auto-state :latex-state latex-state
     :status-bar status-bar
     :on-edit-tex on-edit-tex :on-toggle-auto on-toggle-auto
     :on-compile on-compile :on-reset-tex on-reset-tex}]
   pdf-pane])

(defn- compiled-pdf-body
  [{:keys [pdf-url error] status :latex/status}]
  (cond
    pdf-url [:iframe {:src pdf-url :title "Compiled LaTeX PDF"
                      :data-testid "compiled-pdf-frame"
                      :class "w-full h-[640px] rounded border"}]
    (= status :compiling)
    [common/card {:role "status"}
     "Compiling LaTeX document via BusyTeX WASM..."]
    error [common/card {:role "alert"} (str "Compilation failed: " error)]
    :else [common/card {} "Click Compile PDF (BusyTeX) to build the PDF."]))

(defn compiled-pdf-pane
  "Render compiled PDF iframe, build status message, and collapsible TeX log."
  [{:keys [log] :as state}]
  [:div {:class "space-y-3" :data-testid "compiled-pdf-pane"}
   [compiled-pdf-body state]
   (when (seq log)
     [:details {:class "text-xs"}
      [:summary {:class "cursor-pointer font-semibold"} "LaTeX Log"]
      [code-colors/code-editor-box
       {:format :latex :value log :read-only? true
        :testid "latex-log-editor" :expanded? false
        :max-h-cls "max-h-64" :min-h-cls "min-h-24"}]])])

(defn with-effective-tex
  "Return outputs with :latex :tex overridden when manual code edits exist."
  [outputs {:keys [custom-tex manual-override?]}]
  (if (and outputs (get-in outputs [:latex :tex]))
    (assoc-in outputs [:latex :tex]
              (lw/effective-latex-source (get-in outputs [:latex :tex])
                                         custom-tex manual-override?))
    outputs))

(defn studio-pane
  "Connected LaTeX Studio workspace backed by re-frame LaTeX editor/auto subs."
  [{:keys [style-cfg outputs latex-state status-bar pdf-pane compile-event]}]
  (let [editor @(rf/subscribe [::latex-editor-state])
        auto-state @(rf/subscribe [::latex-auto-state])
        tex (get-in outputs [:latex :tex])]
    [latex-studio-pane
     {:latex-config (:latex-config style-cfg)
      :effective-tex tex
      :manual-override? (:manual-override? editor)
      :auto-state auto-state
      :latex-state latex-state
      :status-bar status-bar
      :pdf-pane pdf-pane
      :on-cfg-change #(rf/dispatch-sync [::set-latex-config-opt %1 %2])
      :on-cfg-reset #(rf/dispatch-sync [::reset-latex-config])
      :on-edit-tex #(rf/dispatch [::set-latex-editor-tex %])
      :on-toggle-auto #(rf/dispatch-sync [::toggle-latex-autocompile])
      :on-compile #(rf/dispatch [compile-event outputs])
      :on-reset-tex #(rf/dispatch-sync [::reset-latex-editor])}]))
