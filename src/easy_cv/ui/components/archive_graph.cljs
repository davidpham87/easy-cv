(ns easy-cv.ui.components.archive-graph
  "MD3 Network Graph SVG, Data Structure Inspector, filter/sort chips, table."
  (:require [clojure.string :as str]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]))

(def ^:private sort-options
  [[:kind "Kind"] [:label "Label"] [:date "Date"] [:tags-count "Tags"]])

(defn- truncate-label
  "Truncate s to at most max-len characters with ellipsis."
  [s max-len]
  (let [txt (str s)]
    (if (> (count txt) max-len)
      (str (subs txt 0 (- max-len 1)) "…")
      txt)))

(defn- kind-name
  "Format keyword kind without leading colon."
  [k]
  (if (keyword? k) (subs (str k) 1) (str k)))

(defn- chip-classes
  "Compute flat MD3 pill classes for active vs inactive filter/sort chips."
  [active?]
  (if active?
    "cv-chip cv-tonal-active font-semibold border-transparent m3-interactive"
    (str "cv-chip m3-interactive " t/bg-card " " t/text-secondary)))

(defn- tag-chip-btn
  "Render a single clickable tag facet chip button."
  [tag count norm-active on-select-tag]
  (let [tname (name tag)
        active? (= norm-active (str/lower-case tname))]
    [:button {:key tname :type "button" :class (chip-classes active?)
              :aria-pressed (boolean active?)
              :data-testid (str "tag-chip-" tname)
              :on-click #(when on-select-tag
                           (on-select-tag (if active? "" tname)))}
     [:span (str "#" tname)]
     [:span {:class "opacity-70 text-[10px]"} count]]))

(defn tag-facet-chips
  "Render clickable tag facet filter chips from extract-tag-facets."
  [{:keys [facets active-tag on-select-tag]}]
  (let [norm (str/lower-case (str/trim (str active-tag)))]
    (when (seq facets)
      [:div {:class "mt-3 cv-chip-row items-center"
             :data-testid "tag-facet-chips"}
       [:span {:class (str "text-xs font-semibold uppercase mr-1 "
                           t/text-muted)}
        "Tags:"]
       (for [{:keys [tag count]} (take 14 facets)]
         (tag-chip-btn tag count norm on-select-tag))
       (when-not (str/blank? norm)
         [common/button {:variant :tonal :size :xs
                         :on-click #(when on-select-tag (on-select-tag ""))}
          "Clear"])])))

(defn sort-controls-bar
  "Render MD3 sort key pills and asc/desc direction toggle."
  [{:keys [sort-by sort-dir on-sort-by on-toggle-dir]}]
  (let [cur-by (or sort-by :label)
        cur-dir (or sort-dir :asc)
        desc? (= :desc cur-dir)]
    [:div {:class "mb-4 cv-header-row"
           :data-testid "archive-sort-controls"}
     [:div {:class "cv-chip-row items-center"}
      [:span {:class (str "text-xs font-semibold uppercase mr-1 " t/text-muted)}
       "Sort:"]
      (for [[k lbl] sort-options]
        [:button {:key (name k) :type "button"
                  :aria-pressed (= cur-by k)
                  :class (chip-classes (= cur-by k))
                  :data-testid (str "sort-by-" (name k))
                  :on-click #(when on-sort-by (on-sort-by k))} lbl])]
     [common/button {:variant :tonal :size :xs :data-testid "sort-dir-toggle"
                     :aria-pressed desc?
                     :aria-label (str "Sort direction: "
                                      (if desc? "descending" "ascending"))
                     :on-click #(when on-toggle-dir (on-toggle-dir))}
      (if desc? "Desc ↓" "Asc ↑")]]))

(defn- legend-bar
  "Render kind color legend pills for nodes currently in the graph."
  [nodes]
  (let [kinds (->> nodes (map (juxt :node/kind :node/color)) distinct
                   (sort-by (comp kind-name first)))]
    (when (seq kinds)
      [:div {:class "cv-toolbar mb-2"
             :data-testid "graph-kind-legend"}
       (for [[k color] kinds]
         [:span {:key (kind-name k)
                 :class (str "inline-flex items-center gap-1 text-[11px] px-2 "
                             "py-0.5 rounded-full border "
                             t/md-outline-variant " " t/text-secondary)}
          [:span {:class "inline-block w-2 h-2 rounded-full"
                  :style {:background-color color}}]
          [:span (kind-name k)]])])))

(defn- hover-node-info
  "Render compact badge + summary for a hovered graph node."
  [node]
  [:div {:class "flex items-center gap-2 truncate"}
   [:span {:class "inline-block w-2.5 h-2.5 rounded-full shrink-0"
           :style {:background-color (:node/color node)}}]
   [:span {:class (str "font-semibold " t/text-primary)} (:node/label node)]
   [:span {:class t/text-muted} (str "(" (kind-name (:node/kind node)) ")")]
   (when-not (str/blank? (:node/sublabel node))
     [:span {:class (str "truncate " t/text-secondary)}
      (str "· " (:node/sublabel node))])])

(defn- hover-tooltip-bar
  "Render flat unified tooltip bar for the hovered graph node."
  [nodes hovered-id]
  (let [node (when hovered-id
               (first (filter #(= hovered-id (:node/id %)) nodes)))]
    [:div {:class (str "cv-panel cv-header-row mb-2 px-3 py-1.5 text-xs "
                       "min-h-[30px] " t/bg-page)
           :data-testid "graph-hover-tooltip"}
     (if node
       [hover-node-info node]
       [:span {:class t/text-muted}
        "Hover or focus a node for details; click or press Enter/Space to inspect."])]))

(defn- graph-edge-el
  "Render one SVG relationship edge line styled via CSS reduced-motion rules."
  [edge selected-id]
  (let [hl? (:edge/highlighted? edge)
        stroke (if hl?
                 "var(--md-primary, #6366f1)"
                 "var(--md-outline, #94a3b8)")]
    [:line {:key (:edge/id edge)
            :class "graph-edge"
            :x1 (:edge/x1 edge) :y1 (:edge/y1 edge)
            :x2 (:edge/x2 edge) :y2 (:edge/y2 edge)
            :stroke stroke
            :stroke-width (if hl? 2.2 1.1)
            :stroke-opacity (if hl? 0.92 (if selected-id 0.2 0.45))}
     [:title (:edge/label edge)]]))

(defn- node-circles
  "Render highlight ring and main circle for a graph node."
  [node r sel? selected-id]
  [:<>
   (when sel?
     [:circle {:r (+ r 5.5) :fill "none" :stroke "var(--md-primary, #6366f1)"
               :stroke-width 2.5 :stroke-dasharray "4 2"}])
   [:circle {:r r :fill (:node/color node)
             :fill-opacity (if (and selected-id (not sel?)) 0.65 0.95)
             :stroke "#ffffff" :stroke-width 1.8}]])

(defn- node-key-down
  [nid on-select e]
  (let [k (.-key e)]
    (cond
      (= k "Enter") (do (.preventDefault e)
                        (when on-select (on-select nid)))
      (= k " ") (.preventDefault e))))

(defn- node-key-up
  [nid on-select e]
  (when (= " " (.-key e))
    (when on-select (on-select nid))))

(defn- graph-node-el
  "Render one clickable, keyboard-accessible SVG node group."
  [node selected-id on-select on-hover]
  (let [nid (:node/id node)
        r (:node/r node)
        sel? (boolean (:node/selected? node))
        lbl (str (kind-name (:node/kind node)) ": " (:node/label node))
        xform (str "translate(" (:node/x node) "," (:node/y node) ")")]
    [:g {:key nid :class "graph-node cursor-pointer"
         :role "button" :tab-index 0
         :aria-label lbl :aria-pressed sel?
         :data-testid (str "graph-node-" nid) :transform xform
         :on-click #(when on-select (on-select nid))
         :on-key-down #(node-key-down nid on-select %)
         :on-key-up #(node-key-up nid on-select %)
         :on-mouse-enter #(when on-hover (on-hover nid))
         :on-mouse-leave #(when on-hover (on-hover nil))
         :on-focus #(when on-hover (on-hover nid))
         :on-blur #(when on-hover (on-hover nil))}
     [node-circles node r sel? selected-id]
     [:text {:y (+ r 12) :text-anchor "middle" :font-size "9"
             :fill "var(--text-secondary, #64748b)"
             :class "pointer-events-none select-none"}
      (truncate-label (:node/label node) 16)]
     [:title lbl]]))

(defn- layout-btn
  "Render a single layout mode pill toggle button."
  [mode active-mode lbl testid on-toggle]
  (let [active? (= mode active-mode)]
    [common/button {:variant (if active? :primary :default)
                    :size :xs :data-testid testid
                    :aria-pressed active?
                    :on-click #(when on-toggle (on-toggle mode))} lbl]))

(defn- format-tab-btn
  "Render a single inspector format tab button."
  [fmt active-fmt lbl testid on-change]
  (let [active? (= fmt active-fmt)]
    [common/button {:variant (if active? :primary :default)
                    :size :xs :data-testid testid
                    :role "tab" :aria-selected active?
                    :on-click #(when on-change (on-change fmt))} lbl]))

(defn- graph-toolbar-actions
  "Render layout toggle and reset selection buttons for graph header."
  [nodes edges mode selected-id on-toggle on-reset]
  [:div {:class "cv-chip-row items-center"}
   [common/badge {} (str (count nodes) " nodes · " (count edges) " edges")]
   [layout-btn :clustered mode "Clustered" "layout-clustered-btn" on-toggle]
   [layout-btn :radial mode "Radial" "layout-radial-btn" on-toggle]
   [common/button {:variant :tonal :size :xs :disabled (nil? selected-id)
                   :data-testid "reset-graph-selection"
                   :on-click #(when on-reset (on-reset))} "Reset"]])

(defn- graph-svg
  "Render SVG canvas with edges and nodes."
  [graph selected-id on-select on-hover]
  (let [nodes (:graph/nodes graph)
        edges (:graph/edges graph)
        title-id "archive-network-graph-title"
        desc-id "archive-network-graph-desc"]
    [:svg {:data-testid "archive-network-graph"
           :viewBox (or (:graph/viewbox graph) ag/graph-viewbox)
           :role "group"
           :aria-labelledby title-id
           :aria-describedby desc-id
           :class (str "cv-panel w-full h-72 " t/bg-page)}
     [:title {:id title-id} "Archive Knowledge Network Graph"]
     [:desc {:id desc-id}
      (str "Interactive knowledge graph with " (count nodes) " nodes and "
           (count edges) " edges. Tab to focus nodes and press Enter or Space to inspect.")]
     [:g {:class "graph-edges"}
      (for [edge edges] (graph-edge-el edge selected-id))]
     [:g {:class "graph-nodes"}
      (for [node nodes] (graph-node-el node selected-id on-select on-hover))]]))

(defn- empty-graph-box
  []
  [:div {:class (str "cv-panel h-48 flex items-center justify-center "
                     "text-sm " t/bg-page " " t/text-muted)}
   "Load a tier or add facts to visualize archive relationships."])

(defn network-graph-panel
  "Render flat MD3 interactive SVG Network Graph panel."
  [{:keys [graph layout-mode selected-id hovered-id
           on-select on-hover on-toggle-layout on-reset]}]
  (let [nodes (:graph/nodes graph)
        edges (:graph/edges graph)
        mode (or layout-mode (:graph/layout graph) :clustered)]
    [common/card {:class (str "mb-4 !shadow-none " t/bg-card)
                  :data-testid "archive-network-graph-panel"}
     [common/section-header
      "Knowledge Network Graph"
      [graph-toolbar-actions
       nodes edges mode selected-id on-toggle-layout on-reset]]
     [legend-bar nodes]
     [hover-tooltip-bar nodes hovered-id]
     (if (empty? nodes)
       [empty-graph-box]
       [graph-svg graph selected-id on-select on-hover])]))

(defn- inspector-diagnostics-bar
  [diagnostics]
  (when (seq diagnostics)
    [:div {:role "alert"
           :class (str "flex flex-col gap-1 p-2 border-t text-xs font-mono "
                       t/bg-card " " t/md-outline-variant " " t/text-danger)}
     (for [[idx d] (map-indexed vector diagnostics)]
       ^{:key idx} [:div (:diag/message d)])]))

(defn- inspector-code-window
  "Render expandable syntax-colored line-numbered code editor & diagnostics."
  [fmt text diagnostics on-draft-change]
  [:div {:class "space-y-1" :data-testid "inspector-editor-window"}
   [code-colors/code-editor-box
    {:format fmt :value text :on-change on-draft-change
     :testid "inspector-code-editor" :expanded? true
     :pad-cls "p-2.5" :min-h-cls "min-h-40" :bg-cls t/bg-page}]
   [inspector-diagnostics-bar diagnostics]])

(defn- status-text-and-cls
  [status]
  (case status
    :saved ["Saved" "text-emerald-500"]
    :error ["Validation error" t/text-danger]
    :dirty ["Unsaved changes" "text-amber-500"]
    ["Ready" t/text-muted]))

(defn- inspector-action-buttons
  [eid err? on-save on-reset on-remove]
  [:div {:class "cv-chip-row items-center"}
   [common/button {:variant :primary :size :xs :disabled err?
                   :data-testid "inspector-save-btn"
                   :on-click #(when on-save (on-save))}
    "Save Changes"]
   [common/button {:variant :tonal :size :xs
                   :data-testid "inspector-reset-btn"
                   :on-click #(when on-reset (on-reset))}
    "Reset"]
   [common/button {:variant :danger :size :xs
                   :data-testid "inspector-remove-btn"
                   :on-click #(when (and eid on-remove) (on-remove eid))}
    "Remove"]])

(defn- inspector-action-bar
  "Render Save Changes, Reset, Remove buttons and inline status indicator."
  [{:keys [entity diagnostics status on-save on-reset on-remove]}]
  (let [[s-lbl s-cls] (status-text-and-cls status)
        eid (ag/entity-id-str entity)
        err? (boolean (seq diagnostics))]
    [:div {:class "cv-header-row pt-1"}
     [inspector-action-buttons eid err? on-save on-reset on-remove]
     [:span {:role "status"
             :class (str "text-xs font-medium " s-cls)
             :data-testid "inspector-status"}
      s-lbl]]))

(defn- inspector-header-actions
  "Render [EDN | JSON | YAML] format tabs and Copy button."
  [fmt entity text copied? on-format-change on-copy]
  [:div {:class "flex items-center gap-1.5"}
   [:div {:role "tablist" :aria-label "Inspector format"
          :class "flex items-center gap-1.5"}
    [format-tab-btn :edn fmt "EDN" "inspector-fmt-edn" on-format-change]
    [format-tab-btn :json fmt "JSON" "inspector-fmt-json" on-format-change]
    [format-tab-btn :yaml fmt "YAML" "inspector-fmt-yaml" on-format-change]]
   [common/button {:variant :tonal :size :xs :disabled (nil? entity)
                   :data-testid "inspector-copy-btn"
                   :on-click #(when (and entity on-copy) (on-copy text))}
    (if copied? "Copied" "Copy")]])

(defn- inspector-body
  "Render live code editor inspector body or empty selection hint."
  [{:keys [entity format text diagnostics status
           on-draft-change on-save on-reset on-remove]}]
  (if entity
    [:div {:class "space-y-2"}
     [:div {:class "cv-toolbar text-xs"}
      [common/badge {} (kind-name (ag/fact-kind entity))]
      [:span {:class (str "font-semibold truncate " t/text-primary)}
       (ag/fact-label entity)]]
     [inspector-code-window format text diagnostics on-draft-change]
     [inspector-action-bar
      {:entity entity :diagnostics diagnostics :status status
       :on-save on-save :on-reset on-reset :on-remove on-remove}]]
    [:div {:class (str "cv-panel p-4 text-xs text-center "
                       t/bg-page " " t/text-muted)}
     "Click a table row or network graph node to inspect and edit."]))

(defn inspector-card
  "Render flat Live Code Editor Inspector card with EDN/JSON toggle."
  [{:keys [entity format draft diagnostics status copied?
           on-format-change on-copy on-draft-change
           on-save on-reset on-remove]}]
  (let [fmt (or format :edn)
        formatted (when entity (ag/inspect-entity->formats entity))
        text (if (some? draft) draft (if formatted (get formatted fmt "") ""))]
    [common/card {:class (str "!shadow-none " t/bg-card)
                  :data-testid "fact-inspector"}
     [common/section-header
      "Live Inspector"
      [inspector-header-actions
       fmt entity text copied? on-format-change on-copy]]
     [inspector-body
      {:entity entity :format fmt :text text :diagnostics diagnostics
       :status status :on-draft-change on-draft-change :on-save on-save
       :on-reset on-reset :on-remove on-remove}]]))

(defn- sort-th
  "Render clickable sortable table header cell with direction indicator."
  [lbl col-k active-k dir on-sort]
  (let [active? (= col-k active-k)
        arrow (when active? (if (= :desc dir) " ↓" " ↑"))
        aria-sort (when active? (if (= :desc dir) "descending" "ascending"))]
    [common/th (cond-> {:scope "col"}
                 aria-sort (assoc :aria-sort aria-sort))
     [:button {:type "button"
               :class (str "inline-flex items-center gap-1 cursor-pointer "
                           "select-none hover:opacity-80 uppercase "
                           "tracking-wider font-semibold")
               :data-testid (str "col-sort-" (name col-k))
               :aria-description "Sortable"
               :on-click #(when on-sort (on-sort col-k))}
      lbl
      (when arrow [:span {:aria-hidden "true"} arrow])]]))

(defn- remove-row-btn
  [eid fact-lbl on-remove]
  [common/button {:variant :danger :size :xs
                  :data-testid (str "remove-fact-" eid)
                  :aria-label (str "Remove " fact-lbl)
                  :on-click (fn [e]
                              (.stopPropagation e)
                              (when on-remove (on-remove eid)))}
   "Remove"])

(defn- fact-row
  "Render a single fact row with Title selection button and Remove button."
  [fact eid selected-id on-select on-remove]
  (let [sel? (and selected-id (= eid selected-id))
        lbl (ag/fact-label fact)
        row-cls (when sel? "cv-tonal-active")]
    [common/tr {:key eid :class row-cls
                :style {:contentVisibility "auto"
                        :containIntrinsicSize "auto 44px"}
                :data-testid (str "fact-row-" eid)}
     [common/td {} [common/badge {} (name (ag/fact-kind fact))]]
     [common/td {:class "font-medium"}
      [:button {:type "button"
                :class "text-left font-medium hover:underline cursor-pointer"
                :aria-pressed (boolean sel?)
                :on-click #(when on-select (on-select eid))}
       lbl]]
     [common/td {:class (str "text-xs font-mono " t/text-muted)}
      (ag/fact-date fact)]
     [common/td {:class (str "text-xs " t/text-muted)} (ag/fact-summary fact)]
     [common/td {}
      [:div {:class "cv-chip-row gap-1"}
       (for [tag (:item/tags fact)]
         [common/badge {:key (name tag)} (name tag)])]]
     [common/td {} [remove-row-btn eid lbl on-remove]]]))

(defn- facts-table-head
  [sort-by sort-dir on-sort]
  [common/thead {:class (str "sticky top-0 z-10 " t/bg-card
                             " border-b " t/md-outline-variant)}
   [common/tr {}
    [sort-th "Type" :kind sort-by sort-dir on-sort]
    [sort-th "Title" :label sort-by sort-dir on-sort]
    [sort-th "Date" :date sort-by sort-dir on-sort]
    [common/th {:scope "col"} "Details"]
    [sort-th "Tags" :tags-count sort-by sort-dir on-sort]
    [common/th {:scope "col"} "Actions"]]])

(defn facts-table
  "Render filtered, sorted, accessible archive facts table."
  [{:keys [facts sort-by sort-dir selected-id id-fn
           on-sort on-select on-remove]}]
  (let [sort-lbl (or (some (fn [[k l]] (when (= k sort-by) l)) sort-options)
                     (name (or sort-by :label)))
        dir-lbl (if (= :desc sort-dir) "descending" "ascending")]
    [:div {:class "w-full"}
     [:p {:role "status" :class "sr-only"}
      (str "Sorted by " sort-lbl ", " dir-lbl ", " (count facts)
           " facts shown")]
     [common/table-container
      {:tab-index 0 :role "region" :aria-label "Archive facts table"
       :class (str "!shadow-none max-h-[36rem] overflow-auto "
                   t/bg-card " " t/md-outline-variant)}
      [common/table {:class t/md-outline-variant}
       [:caption {:class "sr-only"} "Archive facts"]
       [facts-table-head sort-by sort-dir on-sort]
       [common/tbody {:class (str t/bg-page " divide-y " t/md-outline-variant)}
        (if (empty? facts)
          [common/tr {}
           [common/td {:col-span 6 :class "text-center py-6"}
            "No matching facts. Load a seeded tier or add a quick fact."]]
          (for [fact facts]
            (fact-row fact (id-fn fact) selected-id on-select on-remove)))]]]]))

(defn- opt-el [v lbl] [:option (assoc {:key v} (keyword "value") v) lbl])
(defn tier-loader-card
  "Render seeded fake archive tier loader card."
  [{:keys [tier tiers on-tier-change on-load]}]
  [common/card {:class (str "!shadow-none " t/bg-card)}
   [common/section-header "Seeded Fake Archives"]
   [:div {:class "flex gap-2 items-center"}
    [:label {:for "ag-tier-select" :class "sr-only"} "Archive tier"]
    [common/select
     (assoc {:id "ag-tier-select"
             :class "flex-grow text-sm"
             :on-change #(on-tier-change (keyword (.. % -target -value)))}
            (keyword "value") (name (or tier :junior)))
     (for [tk tiers] (opt-el (name tk) (name tk)))]
    [common/button {:variant :primary :size :sm
                    :on-click on-load} "Load Tier"]]])
(defn- snapshot-row [snap on-restore]
  [:div {:key (str (:snapshot/id snap))
         :class "flex items-center justify-between py-1 text-xs"}
   [:span (:snapshot/label snap)]
   [common/button {:variant :default :size :xs
                   :on-click #(on-restore (:snapshot/id snap))} "Restore"]])
(defn snapshots-card
  "Render epochal snapshots capture and restore card."
  [{:keys [snapshots label on-label-event on-capture on-restore]}]
  [common/card {:class (str "!shadow-none " t/bg-card)}
   [common/section-header "Epochal Snapshots"]
   [:div {:class "flex gap-2 mb-3"}
    [:label {:for "snapshot-label-input" :class "sr-only"} "Snapshot label"]
    [common/input (assoc {:id "snapshot-label-input"
                          :placeholder "Snapshot label..."
                          :on-change-event on-label-event}
                         (keyword "value") (or label ""))]
    [common/button {:variant :default :size :sm
                    :on-click on-capture} "Capture"]]
   (for [snap (reverse snapshots)] (snapshot-row snap on-restore))])
(defn sql-export-card
  "Render SQLite/JSON export action card."
  [{:keys [on-export]}]
  [common/card {:class (str "!shadow-none " t/bg-card)}
   [common/section-header "SQLite / JSON Export"]
   [common/button {:variant :primary :size :sm :class "w-full"
                   :on-click on-export} "Export SQL Tables JSON"]])

(defn- qf-input [id lbl placeholder val evt]
  [:div [common/label {:for id} lbl]
   [common/input (assoc {:id id :placeholder placeholder :on-change-event evt}
                        (keyword "value") (or val ""))]])
(defn- qf-textarea [id lbl placeholder val evt]
  [:div [common/label {:for id} lbl]
   [common/textarea {:id id :rows 2 :placeholder placeholder
                     :on-change-event evt :value (or val "")}]])
(defn- qf-kind-select [kind on-kind-change]
  [:div [common/label {:for "quick-add-kind"} "Kind"]
   [common/select
    (assoc {:id "quick-add-kind"
            :class "w-full text-sm" :data-testid "quick-add-kind-select"
            :on-change #(on-kind-change (keyword (.. % -target -value)))}
           (keyword "value") (name (or kind :skill)))
    (for [k [:skill :work :education :project :document :hobby :person]]
      (opt-el (name k) (name k)))]])
(defn- quick-add-actions [qf on-add on-add-person-cv]
  [:div {:class "flex gap-1.5 items-end"}
   [:div {:class "flex-grow"}
    [qf-input "quick-add-tags" "Tags" "clojure, sql" (:fact/tags-text qf)
     [:easy-cv.ui.views.archive/update-quick-fact :fact/tags-text]]]
   [common/button {:variant :primary :size :sm :on-click on-add
                   :data-testid "quick-add-btn"} "Add"]
   (when (and (= :person (:fact/kind qf)) on-add-person-cv)
     [common/button {:variant :tonal :size :sm :on-click on-add-person-cv
                     :data-testid "quick-add-person-cv-btn"} "Add + CV"])])
(defn- project-quick-fields
  [qf]
  [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-2 mt-2"}
   [qf-input "quick-add-project-link" "Project URL"
     "https://github.com/you/project" (:fact/link qf)
     [:easy-cv.ui.views.archive/update-quick-fact :fact/link]]
   [qf-textarea "quick-add-project-highlights" "Highlights (one per line)"
     "Built a reusable EDN archive\nAdded clickable project links"
     (:fact/highlights-text qf)
     [:easy-cv.ui.views.archive/update-quick-fact :fact/highlights-text]]])

(defn quick-add-card
  "Render inline form for quickly adding a fact to DataScript."
  [{:keys [qf error has-configs? on-kind-change on-add on-add-person-cv
           on-create-default]}]
  [common/card {:class (str "mb-4 !shadow-none " t/bg-card)}
   [common/section-header "Quick Add Fact"
    (when (and (false? has-configs?) on-create-default)
      [common/button {:variant :tonal :size :xs :on-click on-create-default
                      :data-testid "archive-create-default-config-btn"}
       "New Default Config"])]
   [:div {:class "grid grid-cols-1 md:grid-cols-4 gap-2 items-end"}
    [qf-kind-select (:fact/kind qf) on-kind-change]
    [qf-input "quick-add-title" "Title / Name" "Clojure, Dev" (:fact/title qf)
     [:easy-cv.ui.views.archive/update-quick-fact :fact/title]]
    [qf-input "quick-add-detail" "Details / Description" "Category/email/description"
     (:fact/detail qf)
     [:easy-cv.ui.views.archive/update-quick-fact :fact/detail]]
    [quick-add-actions qf on-add on-add-person-cv]]
   (when (= :project (:fact/kind qf))
     [project-quick-fields qf])
   (when-not (str/blank? error)
     [:p {:role "alert" :class "text-xs text-red-600 mt-2"}
      error])])
