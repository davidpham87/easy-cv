(ns easy-cv.ui.views.solver
  "Multi-CV solver view: grouped facts, bounded list, and node editor."
  (:require [clojure.string :as str]
            [easy-cv.core.cv-targets :as cv-targets]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.solver-editor :as solver-ed]
            [easy-cv.ui.views.solver-targets :as solver-targets]
            [re-frame.core :as rf]))

(def override-field-options
  "Fact attributes editable via legacy per-CV override API."
  [:history/title :history/subtitle :history/description
   :project/name :project/description :skill/name :document/name])

(def kind-order
  "Canonical display ordering for semantic fact kinds."
  solver-ed/kind-order)

(def kind-labels
  "Human-readable labels for solver type navigation pills and headers."
  solver-ed/kind-labels)

(def ^:private empty-person-draft
  {:name "" :email "" :location "" :cv-title "" :summary ""})

(def ^:private default-slice
  {:active-cv-id nil :selected-person-id nil :selected-root-id nil
   :new-cv-title "" :new-person-open? false
   :person-draft empty-person-draft :show-preview? false
   :active-type :all :max-visible-nodes 12
   :node-editor solver-ed/default-editor
   :override-draft {:override/uuid nil :override/field :history/title
                    :override/text ""}})

(defn item-label
  "Return human-readable label for any archive fact."
  [item]
  (solver-ed/item-label item))

(defn item-kind
  "Return semantic kind keyword for a candidate archive fact."
  [item]
  (solver-ed/item-kind item))

(defn group-by-kind
  "Group items into ordered [{:kind k :label s :items [...]}] sections."
  [items]
  (solver-ed/group-by-kind items))

(defn type-counts
  "Compute ordered [{:kind k :label s :count n}] for type nav pills."
  [items]
  (solver-ed/type-counts items))

(defn visible-fact-slice
  "Filter by active-type, sort deterministically, and cap to max-nodes."
  [items active-type max-nodes]
  (solver-ed/visible-fact-slice items active-type max-nodes))

(defn- fact-membership
  "Return :excluded, :included, or :auto for item-uuid under cfg."
  [cfg item-uuid]
  (cond
    (contains? (set (:cv/exclude cfg)) item-uuid) :excluded
    (contains? (set (:cv/include cfg)) item-uuid) :included
    :else :auto))

(defn- update-ed
  "Merge fields into [:solver :node-editor] in app-db."
  [db m]
  (update-in db [:solver :node-editor] merge m))

(defn- update-editor-edn
  "Transform parsed node map via f and refresh editor text in current format."
  [db f]
  (let [{:keys [format text]} (get-in db [:solver :node-editor])
        fmt (or format :edn)
        res (solver-ed/parse-node fmt (or text "") nil)]
    (if (:ok? res)
      (update-ed db {:text (solver-ed/format-node (f (:data res)) fmt)
                     :diagnostics [] :status nil})
      (update-ed db {:diagnostics (:diagnostics res)}))))

(defn- resolve-active-cv
  "Find active CVConfig in ds-db falling back to the first config."
  [db ds-db]
  (let [cfgs (db/list-cv-configs ds-db)
        chosen (get-in db [:solver :active-cv-id])]
    (if (some #(= chosen (:cv/id %)) cfgs)
      (db/find-cv-config ds-db chosen)
      (first cfgs))))

(defn- update-config-tx
  "Build :ds/transact effect updating active CVConfig via f."
  [ds-db cv-id f]
  (if-let [cfg (db/find-cv-config ds-db cv-id)]
    {:ds/transact [(merge {:db/id [:cv/id cv-id]} (f cfg))]}
    {}))

(defonce ^:private last-node-editor-trigger (atom nil))

(rf/reg-fx
 :solver/focus-node-editor
 (fn [_]
   (when (exists? js/document)
     (let [active (.-activeElement js/document)
           panel (.querySelector js/document "[data-testid='solver-node-editor']")]
       (when (and active (not (and panel (.contains panel active))))
         (reset! last-node-editor-trigger active)))
     (let [focus-heading! #(when-let [el (.getElementById js/document "solver-node-editor-heading")]
                             (.focus el))]
       (if (exists? js/requestAnimationFrame)
         (js/requestAnimationFrame focus-heading!)
         (focus-heading!))))))

(rf/reg-fx
 :solver/restore-node-editor-focus
 (fn [_]
   (when (exists? js/document)
     (let [el @last-node-editor-trigger]
       (reset! last-node-editor-trigger nil)
       (when el
         (let [restore! #(when (.-isConnected el) (.focus el))]
           (if (exists? js/requestAnimationFrame)
             (js/requestAnimationFrame restore!)
             (restore!))))))))

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(rf/reg-event-db
 ::init
 (fn [db _] (update db :solver #(merge default-slice %))))
(rf/reg-event-db ::toggle-preview
                 (fn [db _] (update-in db [:solver :show-preview?] not)))
(rf/reg-event-db ::show-more-nodes
                 (fn [db _]
                   (update-in db [:solver :max-visible-nodes]
                              #(+ (or % 12) 12))))

(doseq [[ev-k field xform]
        [[::select-cv :active-cv-id identity]
         [::select-person :selected-person-id identity]
         [::select-root-node :selected-root-id
          #(when-not (str/blank? (str %)) (str %))]
         [::set-new-cv-title :new-cv-title identity]
         [::set-active-type :active-type keyword]
         [::set-max-visible-nodes :max-visible-nodes #(max 1 (long %))]]]
  (rf/reg-event-db ev-k
                   (fn [db [_ v]] (assoc-in db [:solver field] (xform v)))))

(rf/reg-event-fx
 ::close-node-editor
 (fn [{:keys [db]} _]
   {:db (assoc-in db [:solver :node-editor] solver-ed/default-editor)
    :solver/restore-node-editor-focus true}))

(rf/reg-event-db ::toggle-new-person
                 (fn [db _] (update-in db [:solver :new-person-open?] not)))
(rf/reg-event-db ::open-new-person
                 (fn [db _] (assoc-in db [:solver :new-person-open?] true)))
(rf/reg-event-db ::set-person-draft
                 (fn [db [_ field val]]
                   (assoc-in db [:solver :person-draft field] val)))

(rf/reg-event-db
 ::set-override-draft
 (fn [app-db [_ field val]]
   (assoc-in app-db [:solver :override-draft field] val)))

(rf/reg-event-db
 ::load-override-draft
 (fn [app-db [_ item-uuid field text]]
   (assoc-in app-db [:solver :override-draft]
             {:override/uuid item-uuid
              :override/field (or field :history/title)
              :override/text (or text "")})))

(rf/reg-event-fx
 ::set-node-editor-text
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ text]]
   (let [{:keys [uuid format]} (get-in db [:solver :node-editor])
         raw (solver-ed/pull-raw-node ds-db uuid)
         diags (:diagnostics (solver-ed/parse-node (or format :edn) text raw))]
     {:db (update-ed db {:text text :diagnostics diags :status nil})})))

(rf/reg-event-fx
 ::set-node-editor-format
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ new-fmt]]
   (let [{:keys [uuid format text]} (get-in db [:solver :node-editor])
         old-fmt (or format :edn)
         nf (keyword new-fmt)
         raw (solver-ed/pull-raw-node ds-db uuid)
         res (solver-ed/parse-node old-fmt text raw)
         src (if (:ok? res) (:data res) raw)]
     {:db (update-ed db (cond-> {:format nf}
                          src (assoc :text (solver-ed/format-node src nf)
                                     :diagnostics [] :status nil)))})))

(rf/reg-event-db
 ::toggle-node-display
 (fn [app-db _]
   (update-editor-edn app-db solver-ed/toggle-item-display-in-map)))

(rf/reg-event-db
 ::toggle-highlight-display
 (fn [app-db [_ idx]]
   (update-editor-edn app-db #(solver-ed/toggle-hl-display-in-map % idx))))

(rf/reg-event-fx
 ::create-cv-target
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (let [title (str/trim (get-in db [:solver :new-cv-title] ""))
         pid (get-in db [:solver :selected-person-id])
         res (cv-targets/build-default-config-tx
              ds-db {:title title :person-uuid pid})]
     {:db (-> db
              (assoc-in [:solver :active-cv-id] (:cv/id res))
              (assoc-in [:solver :new-cv-title] ""))
      :ds/transact (:tx res)})))

(rf/reg-event-fx
 ::create-default-config
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ person-uuid]]
   (let [pid (or person-uuid (get-in db [:solver :selected-person-id]))
         res (cv-targets/build-default-config-tx ds-db {:person-uuid pid})]
     {:db (assoc-in db [:solver :active-cv-id] (:cv/id res))
      :ds/transact (:tx res)})))

(rf/reg-event-fx
 ::create-person-and-cv
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (let [draft (get-in db [:solver :person-draft] empty-person-draft)
         res (cv-targets/build-new-person-cv-tx ds-db draft)]
     {:db (-> db
              (assoc-in [:solver :active-cv-id] (:cv/id res))
              (assoc-in [:solver :selected-person-id]
                        (get-in res [:person :item/uuid]))
              (assoc-in [:solver :new-person-open?] false)
              (assoc-in [:solver :person-draft] empty-person-draft))
      :ds/transact (:tx res)})))

(rf/reg-event-fx
 ::create-person-only
 (fn [{:keys [db]} _]
   (let [{:keys [name email location summary]}
         (get-in db [:solver :person-draft] empty-person-draft)
         person (cv-targets/build-person-entity
                 #:person{:name name :email email
                          :location location :summary summary})]
     {:db (-> db
              (assoc-in [:solver :selected-person-id] (:item/uuid person))
              (assoc-in [:solver :new-person-open?] false)
              (assoc-in [:solver :person-draft] empty-person-draft))
      :ds/transact [person]})))

(doseq [[ev-k handler]
        [[::include-fact
          (fn [cfg [uid]] (cv-targets/toggle-membership cfg uid :include))]
         [::exclude-fact
          (fn [cfg [uid]] (cv-targets/toggle-membership cfg uid :exclude))]
         [::reset-fact
          (fn [cfg [uid]] (cv-targets/toggle-membership cfg uid :reset))]
         [::set-override
          (fn [cfg [uid fld txt]]
            (cv-targets/apply-legacy-override cfg uid fld txt))]
         [::clear-override
          (fn [cfg [uid]]
            {:cv/overrides (dissoc (or (:cv/overrides cfg) {}) uid)})]
         [::move-section
          (fn [cfg [sec-id dir]]
            {:cv/section-order
             (cv-targets/swap-section-order
              (:cv/section-order cfg) sec-id dir)})]]]
  (rf/reg-event-fx ev-k [(rf/inject-cofx ::ds-db)]
                   (fn [{:keys [ds-db]} [_ cv-id & args]]
                     (update-config-tx ds-db cv-id #(handler % args)))))

(rf/reg-event-fx
 ::open-node-editor
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ uid]]
   (let [cfg (resolve-active-cv db ds-db)
         fmt (get-in db [:solver :node-editor :format] :edn)
         node (solver-ed/pull-node-with-children ds-db cfg uid)]
     {:db (assoc-in db [:solver :node-editor]
                    {:open? true :uuid uid :format fmt
                     :text (solver-ed/format-node node fmt)
                     :diagnostics [] :status nil})
      :solver/focus-node-editor true})))

(defn- save-node-fx
  "Handle ::save-node-override (:override) or ::save-node-archive (:archive)."
  [{:keys [db ds-db]} mode]
  (let [{:keys [uuid format text]} (get-in db [:solver :node-editor])
        res (solver-ed/parse-node (or format :edn) text
                                  (solver-ed/pull-raw-node ds-db uuid))]
    (cond
      (not (:ok? res)) {:db (update-ed db {:diagnostics (:diagnostics res)})}
      (= mode :override)
      (if-let [cfg (resolve-active-cv db ds-db)]
        (let [ov (assoc (or (:cv/overrides cfg) {})
                        uuid (solver-ed/build-override-map (:data res)))]
          (assoc (update-config-tx ds-db (:cv/id cfg)
                                   (constantly {:cv/overrides ov}))
                 :db (update-ed db {:status "Override applied to active CV"})))
        {})
      uuid {:db (update-ed db {:status "Saved to Fact Archive"})
            :ds/transact (solver-ed/build-archive-tx ds-db uuid (:data res))}
      :else {})))

(rf/reg-event-fx ::save-node-override [(rf/inject-cofx ::ds-db)]
                 (fn [cofx _] (save-node-fx cofx :override)))

(rf/reg-event-fx ::save-node-archive [(rf/inject-cofx ::ds-db)]
                 (fn [cofx _] (save-node-fx cofx :archive)))

(rf/reg-sub ::slice (fn [app-db _] (:solver app-db)))

(doseq [[sub-k k default]
        [[::new-cv-title :new-cv-title ""]
         [::show-preview? :show-preview? false]
         [::selected-root-id :selected-root-id nil]
         [::active-type :active-type :all]
         [::max-visible-nodes :max-visible-nodes 12]
         [::node-editor :node-editor solver-ed/default-editor]
         [::override-draft :override-draft
          {:override/uuid nil :override/field :history/title
           :override/text ""}]
         [::new-person-open? :new-person-open? false]
         [::person-draft :person-draft empty-person-draft]]]
  (rf/reg-sub sub-k :<- [::slice]
              (fn [s _] (let [v (get s k)] (if (nil? v) default v)))))

(rf/reg-sub ::configs :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (db/list-cv-configs ds-db)))
(rf/reg-sub ::persons :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (db/facts-by-type ds-db :person)))
(rf/reg-sub ::selected-person-id :<- [::slice] :<- [::persons]
            (fn [[s ps] _]
              (let [chosen (:selected-person-id s)]
                (if (some #(= chosen (:item/uuid %)) ps)
                  chosen
                  (:item/uuid (first ps))))))
(rf/reg-sub ::active-cv-id :<- [::slice] :<- [::configs]
            (fn [[s cfgs] _]
              (let [chosen (:active-cv-id s)]
                (if (some #(= chosen (:cv/id %)) cfgs)
                  chosen
                  (:cv/id (first cfgs))))))
(rf/reg-sub ::active-config :<- [::configs] :<- [::active-cv-id]
            (fn [[cfgs cv-id] _] (first (filter #(= cv-id (:cv/id %)) cfgs))))
(rf/reg-sub ::root-node-options :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (solver-targets/root-node-options ds-db)))
(rf/reg-sub ::candidate-items :<- [:easy-cv.fx.datascript/db]
            :<- [::selected-root-id]
            (fn [[ds-db root-id] _]
              (let [cands (filterv cv-targets/candidate-item?
                                   (db/all-facts ds-db))]
                (solver-targets/children-for-root-node ds-db cands root-id))))
(rf/reg-sub ::solved-cv :<- [:easy-cv.fx.datascript/db] :<- [::active-cv-id]
            (fn [[ds-db cv-id] _]
              (when (and ds-db cv-id (db/find-cv-config ds-db cv-id))
                (try (solver/solve-cv ds-db cv-id)
                     (catch :default _ nil)))))
(rf/reg-sub ::section-counts :<- [::solved-cv]
            (fn [solved _]
              (mapv #(hash-map :section/id (:section/id %)
                               :section/count (count (:section/items %)))
                    (:cv/sections solved))))

(defn- btn [props lbl evt]
  [common/button (assoc props :size :xs :on-click #(rf/dispatch evt)) lbl])

(defn- target-selector-props
  [configs cfg]
  {:configs configs :active-id (:cv/id cfg)
   :persons @(rf/subscribe [::persons])
   :selected-person-id @(rf/subscribe [::selected-person-id])
   :root-nodes @(rf/subscribe [::root-node-options])
   :selected-root-id @(rf/subscribe [::selected-root-id])
   :new-cv-title @(rf/subscribe [::new-cv-title])
   :new-person-open? @(rf/subscribe [::new-person-open?])
   :person-draft @(rf/subscribe [::person-draft])
   :on-select-cv #(rf/dispatch [::select-cv %])
   :on-select-person #(rf/dispatch [::select-person %])
   :on-select-root #(rf/dispatch [::select-root-node %])
   :on-title-event [::set-new-cv-title]
   :on-create-target #(rf/dispatch [::create-cv-target])
   :on-create-default #(rf/dispatch [::create-default-config])
   :on-toggle-person #(rf/dispatch [::toggle-new-person])
   :on-draft-event (fn [k] [::set-person-draft k])
   :on-create-person-cv #(rf/dispatch [::create-person-and-cv])
   :on-create-person-only #(rf/dispatch [::create-person-only])})

(defn- fact-toggle-row
  "Render a single candidate fact with include/exclude/reset/edit actions."
  [cfg item]
  (let [cv-id (:cv/id cfg)
        uid (:item/uuid item)
        lbl (item-label item)]
    [common/tr {:key (str uid)}
     [common/td {:class "font-medium"} lbl]
     [common/td {} [common/badge {} (name (fact-membership cfg uid))]]
     [common/td {}
      [:div {:class "cv-chip-row gap-1"}
       [btn {:variant :primary :aria-label (str "Include " lbl)}
        "Include" [::include-fact cv-id uid]]
       [btn {:variant :danger :aria-label (str "Exclude " lbl)}
        "Exclude" [::exclude-fact cv-id uid]]
       [btn {:variant :default :aria-label (str "Reset " lbl)}
        "Reset" [::reset-fact cv-id uid]]
       [btn {:variant :default :aria-label (str "Edit " lbl)}
        "Edit" [::open-node-editor uid]]]]]))

(defn- group-rows
  "Render section header row followed by fact rows for one kind group."
  [cfg {:keys [kind label items]}]
  (cons [common/tr {:key (str "grp-" (name kind))
                    :data-testid (str "solver-group-" (name kind))
                    :class t/bg-table-head}
         [common/th {:col-span 3 :scope "colgroup"}
          (str label " (" (count items) ")")]]
        (for [it items] (fact-toggle-row cfg it))))

(defn- fact-table
  [cfg groups]
  [common/table-container {:class "overflow-x-auto"}
   [common/table {}
    [:caption {:class "sr-only"} "Candidate facts and inclusion controls"]
    [common/thead {}
     [common/tr {} [common/th {:scope "col"} "Fact"]
      [common/th {:scope "col"} "State"] [common/th {:scope "col"} "Actions"]]]
    [common/tbody {}
     (if (empty? groups)
       [common/tr {} [common/td {:col-span 3} "No matching facts."]]
       (mapcat #(group-rows cfg %) groups))]]])

(defn- fact-inclusion-card
  "Render grouped and bounded candidate facts table."
  [cfg items]
  (let [active-type @(rf/subscribe [::active-type])
        max-n @(rf/subscribe [::max-visible-nodes])
        {:keys [filtered-count visible-count groups]}
        (visible-fact-slice items active-type max-n)]
    [common/card {:class "mb-4"}
     [common/section-header "Fact Include / Exclude"]
     [solver-targets/type-nav-bar (type-counts items) active-type
      #(rf/dispatch [::set-active-type %])]
     [solver-targets/bounds-controls visible-count filtered-count max-n
      #(rf/dispatch [::set-max-visible-nodes %])
      #(rf/dispatch [::show-more-nodes])]
     [fact-table cfg groups]]))

(defn- section-order-card
  "Render section order controls and solved item counts per section."
  [cfg counts]
  (let [cv-id (:cv/id cfg)
        cnt-map (into {} (map (juxt :section/id :section/count) counts))
        order (vec (or (seq (:cv/section-order cfg)) solver/default-section-order))
        total (count order)]
    [common/card {:class "mb-4"}
     [common/section-header "Section Order & Solved Counts"]
     [:div {:class "space-y-2"}
      (for [[idx sec-id] (map-indexed vector order)]
        (let [sec-name (name sec-id)
              first? (zero? idx)
              last? (= idx (dec total))]
          [:div {:key sec-name
                 :class "cv-header-row text-sm"}
           [:span (str sec-name " (" (get cnt-map sec-id 0) ")")]
           [:div {:class "flex gap-1"}
            [btn {:disabled first?
                  :aria-label (str "Move " sec-name " section up")}
             "Up" [::move-section cv-id sec-id :up]]
            [btn {:disabled last?
                  :aria-label (str "Move " sec-name " section down")}
             "Down" [::move-section cv-id sec-id :down]]]]))]]))

(defn- solved-inspector-card
  "Render solved CanonicalCV summary counts and optional live preview."
  [solved]
  (let [show? @(rf/subscribe [::show-preview?])
        tot (reduce + 0 (map (comp count :section/items)
                             (:cv/sections solved)))]
    [common/card {}
     [:div {:class "cv-header-row mb-2"}
      [:h3 {:class "font-semibold"}
       (str "Solved: " (or (:cv/title solved) "None") " (" tot " items)")]
      [btn {:aria-expanded (boolean show?)
            :aria-controls "solver-live-preview"}
       (if show? "Hide Preview" "Show Preview") [::toggle-preview]]]
     (when (and show? solved)
       [:div {:id "solver-live-preview"
              :class "mt-3 overflow-auto max-h-96 border rounded p-2"}
        [cv-blocks/cv-preview solved]])]))

(def ^:private editor-callbacks
  {:on-format-change #(rf/dispatch [::set-node-editor-format %])
   :on-change #(rf/dispatch [::set-node-editor-text %])
   :on-toggle-item #(rf/dispatch [::toggle-node-display])
   :on-toggle-hl #(rf/dispatch [::toggle-highlight-display %])
   :on-close #(rf/dispatch [::close-node-editor])
   :on-save-override #(rf/dispatch [::save-node-override])
   :on-save-archive #(rf/dispatch [::save-node-archive])})

(defn- solver-left-pane
  [configs cfg items]
  [:div {:class "cv-page"}
   [common/page-header "Multi-CV Solver"
    [:span {:class (str "text-sm " t/text-muted)}
     "Configure targets, rules & overrides"]]
   [solver-targets/target-selector-card (target-selector-props configs cfg)]
   (if cfg
     [fact-inclusion-card cfg items]
     [solver-targets/no-config-empty-card
      {:on-create-default #(rf/dispatch [::create-default-config])
       :on-open-new-person #(rf/dispatch [::open-new-person])}])])

(defn view
  "Main Multi-CV Solver Reagent view component."
  []
  (let [[configs cfg items solved counts ed]
        (mapv #(deref (rf/subscribe [%]))
              [::configs ::active-config ::candidate-items ::solved-cv
               ::section-counts ::node-editor])]
    [layout/split-view {:ratio :1-1
                        :left-label "Rules & Overrides"
                        :right-label "Sections & Preview"}
     [solver-left-pane configs cfg items]
     [:div {:class "cv-page"}
      [solver-ed/node-editor-panel ed editor-callbacks]
      (when cfg [section-order-card cfg counts])
      [solved-inspector-card solved]]]))
