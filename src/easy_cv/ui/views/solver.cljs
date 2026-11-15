(ns easy-cv.ui.views.solver
  "Multi-CV solver view: grouped facts, bounded list, and node editor."
  (:require [clojure.string :as str]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.solver-editor :as solver-ed]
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

(def ^:private default-slice
  {:active-cv-id nil
   :new-cv-title ""
   :show-preview? false
   :active-type :all
   :max-visible-nodes 12
   :node-editor solver-ed/default-editor
   :override-draft {:override/uuid nil
                    :override/field :history/title
                    :override/text ""}})

(defn- slug->cv-id
  "Convert a human CV title string into a keyword :cv/id."
  [title]
  (let [cleaned (-> (str/lower-case (str title))
                    (str/replace #"[^a-z0-9]+" "-")
                    (str/replace #"^-|-$" ""))]
    (keyword (if (str/blank? cleaned) "custom-cv" cleaned))))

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

(defn- swap-section-order
  "Move sec-id one slot :up or :down inside order-vec."
  [order-vec sec-id dir]
  (let [v (vec (or (seq order-vec) solver/default-section-order))
        idx (first (keep-indexed #(when (= %2 sec-id) %1) v))
        target (when idx (if (= dir :up) (dec idx) (inc idx)))]
    (if (and idx target (<= 0 target) (< target (count v)))
      (assoc v idx (nth v target) target sec-id)
      v)))

(defn- candidate-item?
  "True for career fact entities selectable by the solver."
  [fact]
  (boolean (or (:history/title fact) (:project/name fact) (:skill/name fact)
               (:document/name fact) (:hobby/name fact))))

(defn- update-ed
  "Merge fields into [:solver :node-editor] in app-db."
  [db m]
  (update-in db [:solver :node-editor] merge m))

(defn- update-editor-edn
  "Transform parsed node EDN map via f and refresh editor text."
  [db f]
  (let [res (solver-ed/parse-node-edn
             (get-in db [:solver :node-editor :text] ""))]
    (if (:ok? res)
      (update-ed db {:text (solver-ed/pretty-edn (f (:data res)))
                     :diagnostics []
                     :status nil})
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

(defn- toggle-membership
  "Return updated :cv/include and :cv/exclude sets for membership change."
  [cfg item-uuid mode]
  (let [inc-s (set (:cv/include cfg))
        exc-s (set (:cv/exclude cfg))]
    (case mode
      :include {:cv/include (conj inc-s item-uuid)
                :cv/exclude (disj exc-s item-uuid)}
      :exclude {:cv/exclude (conj exc-s item-uuid)}
      :reset {:cv/include (disj inc-s item-uuid)
              :cv/exclude (disj exc-s item-uuid)})))

(defn- apply-legacy-override
  "Return updated :cv/overrides map for legacy per-CV field override."
  [cfg item-uuid field text]
  (let [ov (or (:cv/overrides cfg) {})
        cur (get ov item-uuid {})
        nxt (if (str/blank? text) (dissoc cur field) (assoc cur field text))]
    {:cv/overrides (if (empty? nxt) (dissoc ov item-uuid)
                       (assoc ov item-uuid nxt))}))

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
         [::set-new-cv-title :new-cv-title identity]
         [::set-active-type :active-type keyword]
         [::set-max-visible-nodes :max-visible-nodes #(max 1 (long %))]
         [::close-node-editor :node-editor
          (constantly solver-ed/default-editor)]]]
  (rf/reg-event-db ev-k
                   (fn [db [_ v]] (assoc-in db [:solver field] (xform v)))))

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

(rf/reg-event-db
 ::set-node-editor-text
 (fn [app-db [_ text]]
   (let [diags (:diagnostics (solver-ed/parse-node-edn text))]
     (update-ed app-db {:text text :diagnostics diags :status nil}))))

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
   (let [title (str/trim (get-in db [:solver :new-cv-title] ""))]
     (if (str/blank? title)
       {}
       (let [cv-id (slug->cv-id title)
             pid (some :item/uuid (db/facts-by-type ds-db :person))
             cfg (cond-> {:item/uuid (random-uuid) :cv/id cv-id
                          :cv/title title :cv/include #{} :cv/exclude #{}
                          :cv/overrides {}
                          :cv/section-order solver/default-section-order
                          :cv/style solver/default-style}
                   pid (assoc :cv/person pid))]
         {:db (-> db
                  (assoc-in [:solver :active-cv-id] cv-id)
                  (assoc-in [:solver :new-cv-title] ""))
          :ds/transact [cfg]})))))

(doseq [[ev-k handler]
        [[::include-fact (fn [cfg [uid]] (toggle-membership cfg uid :include))]
         [::exclude-fact (fn [cfg [uid]] (toggle-membership cfg uid :exclude))]
         [::reset-fact (fn [cfg [uid]] (toggle-membership cfg uid :reset))]
         [::set-override
          (fn [cfg [uid fld txt]] (apply-legacy-override cfg uid fld txt))]
         [::clear-override
          (fn [cfg [uid]]
            {:cv/overrides (dissoc (or (:cv/overrides cfg) {}) uid)})]
         [::move-section
          (fn [cfg [sec-id dir]]
            {:cv/section-order
             (swap-section-order (:cv/section-order cfg) sec-id dir)})]]]
  (rf/reg-event-fx ev-k [(rf/inject-cofx ::ds-db)]
                   (fn [{:keys [ds-db]} [_ cv-id & args]]
                     (update-config-tx ds-db cv-id #(handler % args)))))

(rf/reg-event-fx
 ::open-node-editor
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} [_ uid]]
   (let [cfg (resolve-active-cv db ds-db)
         node (solver-ed/pull-node-with-children ds-db cfg uid)]
     {:db (assoc-in db [:solver :node-editor]
                    {:open? true
                     :uuid uid
                     :text (if node (solver-ed/pretty-edn node) "")
                     :diagnostics []
                     :status nil})})))

(defn- save-node-fx
  "Handle ::save-node-override (:override) or ::save-node-archive (:archive)."
  [{:keys [db ds-db]} mode]
  (let [{:keys [uuid text]} (get-in db [:solver :node-editor])
        res (solver-ed/parse-node-edn text)]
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
         [::active-type :active-type :all]
         [::max-visible-nodes :max-visible-nodes 12]
         [::node-editor :node-editor solver-ed/default-editor]
         [::override-draft :override-draft
          {:override/uuid nil :override/field :history/title
           :override/text ""}]]]
  (rf/reg-sub sub-k :<- [::slice]
              (fn [s _] (let [v (get s k)] (if (nil? v) default v)))))

(rf/reg-sub ::configs :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (db/list-cv-configs ds-db)))
(rf/reg-sub ::active-cv-id :<- [::slice] :<- [::configs]
            (fn [[s cfgs] _]
              (let [chosen (:active-cv-id s)]
                (if (some #(= chosen (:cv/id %)) cfgs)
                  chosen
                  (:cv/id (first cfgs))))))
(rf/reg-sub ::active-config :<- [::configs] :<- [::active-cv-id]
            (fn [[cfgs cv-id] _] (first (filter #(= cv-id (:cv/id %)) cfgs))))
(rf/reg-sub ::candidate-items :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (filterv candidate-item? (db/all-facts ds-db))))
(rf/reg-sub ::solved-cv :<- [:easy-cv.fx.datascript/db] :<- [::active-cv-id]
            (fn [[ds-db cv-id] _]
              (when (and ds-db cv-id (db/find-cv-config ds-db cv-id))
                (solver/solve-cv ds-db cv-id))))
(rf/reg-sub ::section-counts :<- [::solved-cv]
            (fn [solved _]
              (mapv #(hash-map :section/id (:section/id %)
                               :section/count (count (:section/items %)))
                    (:cv/sections solved))))

(defn- with-val [p v] (assoc p (keyword "value") v))
(defn- select-opt [v lbl] [:option (with-val {:key v} v) lbl])
(defn- btn [props lbl evt]
  [common/button (assoc props :size :xs :on-click #(rf/dispatch evt)) lbl])

(defn- find-cv-id [configs s]
  (some #(when (= s (str (:cv/id %))) (:cv/id %)) configs))

(defn- target-selector-card
  "Render CV target switcher and new target creation input."
  [configs active-id]
  (let [new-t @(rf/subscribe [::new-cv-title])
        on-sel #(when-let [id (find-cv-id configs (.. % -target -value))]
                  (rf/dispatch [::select-cv id]))]
    [common/card {:class "mb-4"}
     [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-3 items-end"}
      [:div [common/label "Active CV Target"]
       [common/select (with-val {:class "w-full text-sm" :on-change on-sel}
                        (if active-id (str active-id) ""))
        (for [c configs]
          (select-opt (str (:cv/id c)) (str (or (:cv/title c) (:cv/id c)))))]]
      [:div {:class "flex gap-2 items-end"}
       [:div {:class "flex-grow"} [common/label "New CV Target"]
        [common/input (with-val {:placeholder "Staff Backend CV"
                                 :on-change-event [::set-new-cv-title]} new-t)]]
       [common/button {:variant :primary :size :sm
                       :on-click #(rf/dispatch [::create-cv-target])}
        "Create"]]]]))

(defn- type-nav-bar
  "Render semantic kind filter pills with item counts."
  [items active-type]
  [:div {:data-testid "solver-type-nav" :class "flex flex-wrap gap-1.5 mb-2"}
   (for [{:keys [kind label count]} (type-counts items)]
     ^{:key (name kind)}
     [btn {:data-testid (str "solver-type-pill-" (name kind))
           :variant (if (= kind active-type) :primary :default)}
      (str label " (" count ")") [::set-active-type kind]])])

(defn- bounds-controls
  "Render count banner, max-visible-nodes select, and Show More (+12) button."
  [vis-cnt filt-cnt max-n]
  (let [opts (distinct (sort (conj [12 24 48] max-n)))
        on-max #(rf/dispatch [::set-max-visible-nodes
                              (js/parseInt (.. % -target -value) 10)])]
    [:div {:class "flex flex-wrap items-center justify-between gap-2 mb-3"}
     [:span {:data-testid "solver-count-banner"
             :class (str "text-xs font-medium " t/text-muted)}
      (str "Showing " vis-cnt " of " filt-cnt)]
     [:div {:class "flex items-center gap-2"}
      [common/select (with-val {:class "text-xs py-1 px-2"
                                :data-testid "solver-max-nodes-select"
                                :on-change on-max} (str max-n))
       (for [n opts] (select-opt (str n) (str n " max")))]
      [btn {:data-testid "solver-show-more-btn"
            :disabled (>= vis-cnt filt-cnt)}
       "Show More (+12)" [::show-more-nodes]]]]))

(defn- fact-toggle-row
  "Render a single candidate fact with include/exclude/reset/edit actions."
  [cfg item]
  (let [cv-id (:cv/id cfg)
        uid (:item/uuid item)]
    [common/tr {:key (str uid)}
     [common/td {:class "font-medium"} (item-label item)]
     [common/td {} [common/badge {} (name (fact-membership cfg uid))]]
     [common/td {}
      [:div {:class "flex flex-wrap gap-1"}
       [btn {:variant :primary} "Include" [::include-fact cv-id uid]]
       [btn {:variant :danger} "Exclude" [::exclude-fact cv-id uid]]
       [btn {:variant :default} "Reset" [::reset-fact cv-id uid]]
       [btn {:variant :default} "Edit" [::open-node-editor uid]]]]]))

(defn- group-rows
  "Render section header row followed by fact rows for one kind group."
  [cfg {:keys [kind label items]}]
  (cons [common/tr {:key (str "grp-" (name kind))
                    :data-testid (str "solver-group-" (name kind))
                    :class t/bg-table-head}
         [common/th {:col-span 3} (str label " (" (count items) ")")]]
        (for [it items] (fact-toggle-row cfg it))))

(defn- fact-inclusion-card
  "Render grouped and bounded candidate facts table."
  [cfg items]
  (let [active-type @(rf/subscribe [::active-type])
        max-n @(rf/subscribe [::max-visible-nodes])
        {:keys [filtered-count visible-count groups]}
        (visible-fact-slice items active-type max-n)]
    [common/card {:class "mb-4"}
     [common/section-header "Fact Include / Exclude"]
     [type-nav-bar items active-type]
     [bounds-controls visible-count filtered-count max-n]
     [common/table-container {}
      [common/table {}
       [common/thead {}
        [common/tr {} [common/th {} "Fact"]
         [common/th {} "State"] [common/th {} "Actions"]]]
       [common/tbody {}
        (if (empty? groups)
          [common/tr {} [common/td {:col-span 3} "No matching facts."]]
          (mapcat #(group-rows cfg %) groups))]]]]))

(defn- section-order-card
  "Render section order controls and solved item counts per section."
  [cfg counts]
  (let [cv-id (:cv/id cfg)
        cnt-map (into {} (map (juxt :section/id :section/count) counts))
        order (or (seq (:cv/section-order cfg)) solver/default-section-order)]
    [common/card {:class "mb-4"}
     [common/section-header "Section Order & Solved Counts"]
     [:div {:class "space-y-2"}
      (for [sec-id order]
        [:div {:key (name sec-id)
               :class "flex items-center justify-between text-sm"}
         [:span (str (name sec-id) " (" (get cnt-map sec-id 0) ")")]
         [:div {:class "flex gap-1"}
          [btn {} "Up" [::move-section cv-id sec-id :up]]
          [btn {} "Down" [::move-section cv-id sec-id :down]]]])]]))

(defn- solved-inspector-card
  "Render solved CanonicalCV summary counts and optional live preview."
  [solved]
  (let [show? @(rf/subscribe [::show-preview?])
        tot (reduce + 0 (map (comp count :section/items)
                             (:cv/sections solved)))]
    [common/card {}
     [:div {:class "flex items-center justify-between mb-2"}
      [:h3 {:class "font-semibold"}
       (str "Solved: " (or (:cv/title solved) "None") " (" tot " items)")]
      [btn {} (if show? "Hide Preview" "Show Preview") [::toggle-preview]]]
     (when (and show? solved)
       [:div {:class "mt-3 overflow-auto max-h-96 border rounded p-2"}
        [cv-blocks/cv-preview solved]])]))

(def ^:private editor-callbacks
  {:on-change #(rf/dispatch [::set-node-editor-text %])
   :on-toggle-item #(rf/dispatch [::toggle-node-display])
   :on-toggle-hl #(rf/dispatch [::toggle-highlight-display %])
   :on-close #(rf/dispatch [::close-node-editor])
   :on-save-override #(rf/dispatch [::save-node-override])
   :on-save-archive #(rf/dispatch [::save-node-archive])})

(defn view
  "Main Multi-CV Solver Reagent view component."
  []
  (let [[configs cfg items solved counts ed]
        (mapv #(deref (rf/subscribe [%]))
              [::configs ::active-config ::candidate-items ::solved-cv
               ::section-counts ::node-editor])]
    [layout/split-view {:ratio :1-1}
     [:div {:class "p-4"}
      [common/page-header "Multi-CV Solver"
       [:span {:class (str "text-sm " t/text-muted)}
        "Configure targets, rules & overrides"]]
      [target-selector-card configs (:cv/id cfg)]
      (when cfg [fact-inclusion-card cfg items])]
     [:div {:class "p-4"}
      [solver-ed/node-editor-panel ed editor-callbacks]
      (when cfg [section-order-card cfg counts])
      [solved-inspector-card solved]]]))
