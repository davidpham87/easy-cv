(ns easy-cv.ui.views.archive
  "Fact archive view: filtering, sorting, graph, live inspector, snapshots."
  (:require [clojure.string :as str]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.cv-targets :as cv-targets]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as gen]
            [easy-cv.core.honeysql :as honeysql]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.archive-graph :as archive-graph-ui]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]))

(def fact-type-options
  "Supported fact category filters for the archive toolbar."
  [:all :work :education :volunteer :project :skill
   :document :hobby :person :org :cv/config])

(defn- now-ms [] (.now js/Date))
(defn- iso-now [] (.toISOString (js/Date.)))

(defn fact-kind [fact] (ag/fact-kind fact))
(defn fact-label [fact] (ag/fact-label fact))
(defn fact-summary [fact] (ag/fact-summary fact))

(defn- entity-id-str
  "Return canonical string identifier matching archive-graph node ids."
  [e]
  (ag/entity-id-str e))

(defn- find-entity-by-id
  [ds-db id-str]
  (when (and ds-db id-str)
    (first (filter #(= id-str (ag/entity-id-str %))
                   (db/all-entities ds-db)))))

(defn- entity-draft
  [entity fmt]
  (when entity
    (get (ag/inspect-entity->formats entity) (or fmt :edn) "")))

(defn- matches-filter?
  "True when fact satisfies type-k, tag-q, and text-q filters."
  [fact type-k tag-q text-q]
  (let [kind-ok? (or (= :all type-k) (= type-k (fact-kind fact)))
        tags (set (map name (:item/tags fact)))
        tq (str/lower-case (str/trim (str tag-q)))
        sq (str/lower-case (str/trim (str text-q)))
        tag-ok? (or (str/blank? tq)
                    (boolean (some #(str/includes? (str/lower-case %) tq)
                                   tags)))
        haystack (str/lower-case (str (fact-label fact) " "
                                      (fact-summary fact)))
        text-ok? (or (str/blank? sq) (str/includes? haystack sq))]
    (and kind-ok? tag-ok? text-ok?)))

(defn build-quick-fact
  "Build a schema-compatible DataScript fact map from quick-entry fields."
  [qf]
  (cv-targets/build-quick-fact qf))

(defn- fact-sql-row [f ts]
  {:uuid (str (:item/uuid f)) :entity_type (name (fact-kind f))
   :attrs_transit (pr-str f) :updated_at ts
   :archived (if (:item/archived? f) 1 0)})

(defn- cfg-sql-row [c ts]
  {:uuid (str (:item/uuid c)) :title (or (:cv/title c) (str (:cv/id c)))
   :config_transit (pr-str c) :updated_at ts})

(defn- snap-sql-row [s ts]
  (assoc {:parent_id (some-> (:snapshot/parent s) str)
          :label (or (:snapshot/label s) "")
          :schema_version (or (:snapshot/schema-version s) 1)
          :db_transit (pr-str (:snapshot/db s))
          :created_at (or (:snapshot/created-at s) ts)}
         (keyword "id") (str (:snapshot/id s))))

(defn build-sql-export-payload
  "Build and validate SQL tables JSON export map via honeysql/db->sql-export."
  [ds-db snapshots ts exported-at]
  (let [facts (remove :cv/id (db/all-facts ds-db))
        cfgs (db/list-cv-configs ds-db)
        qfn (fn [[sql-str]]
              (cond (str/includes? sql-str "FROM facts")
                    (mapv #(fact-sql-row % ts) facts)
                    (str/includes? sql-str "FROM cv_configs")
                    (mapv #(cfg-sql-row % ts) cfgs)
                    (str/includes? sql-str "FROM snapshots")
                    (mapv #(snap-sql-row % ts) snapshots)
                    :else []))]
    (honeysql/db->sql-export qfn exported-at)))

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(rf/reg-fx ::copy-clipboard!
           (fn [text]
             (when (and (exists? js/navigator) (.-clipboard js/navigator))
               (.writeText (.-clipboard js/navigator) (str text)))))

(defn- empty-quick-fact
  [kind]
  {:fact/kind kind :fact/title "" :fact/detail "" :fact/tags-text ""
   :fact/link "" :fact/highlights-text ""})

(def ^:private default-slice
  {:filter-type :all :filter-tag "" :search-text ""
   :sort-by :label :sort-dir :asc
   :selected-id nil :hovered-id nil :graph-layout :clustered
   :inspector-format :edn :inspector-copied? false
   :inspector-draft nil :inspector-diagnostics [] :inspector-status nil
   :selected-tier :junior :snapshot-label "" :snapshots []
   :quick-fact-error nil :quick-fact (empty-quick-fact :skill)})

(defn- clear-inspector-state
  [db]
  (-> db (assoc-in [:archive :inspector-copied?] false)
      (assoc-in [:archive :inspector-draft] nil)
      (assoc-in [:archive :inspector-diagnostics] [])
      (assoc-in [:archive :inspector-status] nil)))

(rf/reg-event-db
 ::init
 (fn [db _] (update db :archive #(merge default-slice %))))

(doseq [[ev-k field xform]
        [[::set-filter-type :filter-type keyword]
         [::set-filter-tag :filter-tag identity]
         [::set-search-text :search-text identity]
         [::set-hovered-node :hovered-id identity]
         [::set-graph-layout :graph-layout keyword]
         [::set-selected-tier :selected-tier keyword]
         [::set-snapshot-label :snapshot-label identity]]]
  (rf/reg-event-db ev-k
                   (fn [db [_ v]] (assoc-in db [:archive field] (xform v)))))

(rf/reg-event-db
 ::set-sort-by
 (fn [db [_ col]]
   (let [cur (get-in db [:archive :sort-by] :label)]
     (if (= cur col)
       (update-in db [:archive :sort-dir] #(if (= :desc %) :asc :desc))
       (-> db (assoc-in [:archive :sort-by] col)
           (assoc-in [:archive :sort-dir] :asc))))))
(rf/reg-event-db
 ::toggle-sort-dir
 (fn [db _] (update-in db [:archive :sort-dir] #(if (= :desc %) :asc :desc))))

(defn- select-node-db
  [db ds-db nid]
  (let [id-str (some-> nid str)
        fmt (get-in db [:archive :inspector-format] :edn)
        ent (find-entity-by-id ds-db id-str)]
    (-> (clear-inspector-state db)
        (assoc-in [:archive :selected-id] id-str)
        (assoc-in [:archive :inspector-draft] (entity-draft ent fmt)))))

(defn- switch-format-db
  [db ds-db fmt]
  (let [nf (keyword fmt)
        of (get-in db [:archive :inspector-format] :edn)
        ent (find-entity-by-id ds-db (get-in db [:archive :selected-id]))
        cur (get-in db [:archive :inspector-draft])
        res (when (and ent cur) (ag/parse-and-validate-entity of cur ent))
        tgt (if (:ok? res) (:entity res) ent)]
    (-> (clear-inspector-state db)
        (assoc-in [:archive :inspector-format] nf)
        (assoc-in [:archive :inspector-draft] (entity-draft tgt nf))
        (assoc-in [:archive :inspector-status]
                  (when (and (:ok? res) (not= tgt ent)) :dirty)))))

(defn- update-draft-db
  [db ds-db text]
  (let [fmt (get-in db [:archive :inspector-format] :edn)
        ent (find-entity-by-id ds-db (get-in db [:archive :selected-id]))
        res (when ent (ag/parse-and-validate-entity fmt text ent))]
    (-> db (assoc-in [:archive :inspector-draft] text)
        (assoc-in [:archive :inspector-copied?] false)
        (assoc-in [:archive :inspector-diagnostics] (or (:errors res) []))
        (assoc-in [:archive :inspector-status]
                  (when ent (if (:ok? res) :dirty :error))))))

(defn- save-inspector-fx
  [{:keys [db ds-db]} _]
  (let [fmt (get-in db [:archive :inspector-format] :edn)
        ent (find-entity-by-id ds-db (get-in db [:archive :selected-id]))
        draft (or (get-in db [:archive :inspector-draft])
                  (entity-draft ent fmt))
        res (when ent (ag/parse-and-validate-entity fmt draft ent))]
    (if (:ok? res)
      (let [new-ent (:entity res)
            tx (ag/build-entity-update-tx ent new-ent)]
        (cond-> {:db (-> (clear-inspector-state db)
                         (assoc-in [:archive :inspector-draft]
                                   (entity-draft new-ent fmt))
                         (assoc-in [:archive :inspector-status] :saved))}
          (seq tx) (assoc :ds/transact tx)))
      {:db (-> db
               (assoc-in [:archive :inspector-diagnostics]
                         (or (:errors res) []))
               (assoc-in [:archive :inspector-status] :error))})))

(defn- remove-entity-fx
  [{:keys [db ds-db]} [_ id-str]]
  (let [tid (some-> id-str str)
        ent (find-entity-by-id ds-db tid)
        tx (ag/build-retract-tx (or ent tid) (db/list-cv-configs ds-db))
        sel-id (get-in db [:archive :selected-id])
        hov-id (get-in db [:archive :hovered-id])
        db1 (cond-> db
              (= tid sel-id) (-> (assoc-in [:archive :selected-id] nil)
                                 clear-inspector-state)
              (= tid hov-id) (assoc-in [:archive :hovered-id] nil))]
    (cond-> {:db db1}
      (seq tx) (assoc :ds/transact tx))))

(doseq [[ev-k handler]
        [[::select-node (fn [{:keys [db ds-db]} [_ nid]]
                          {:db (select-node-db db ds-db nid)})]
         [::set-inspector-format (fn [{:keys [db ds-db]} [_ fmt]]
                                   {:db (switch-format-db db ds-db fmt)})]
         [::set-inspector-draft (fn [{:keys [db ds-db]} [_ text]]
                                  {:db (update-draft-db db ds-db text)})]
         [::save-inspector save-inspector-fx]
         [::reset-inspector
          (fn [{:keys [db ds-db]} _]
            {:db (select-node-db db ds-db
                                 (get-in db [:archive :selected-id]))})]
         [::remove-entity remove-entity-fx]
         [::capture-snapshot
          (fn [{:keys [db ds-db]} _]
            (let [snaps (get-in db [:archive :snapshots] [])
                  raw-lbl (get-in db [:archive :snapshot-label])
                  lbl (if (str/blank? raw-lbl)
                        (str "Snapshot #" (inc (count snaps))) raw-lbl)
                  snap (db/capture-snapshot
                        ds-db {:snapshot/parent (:snapshot/id (last snaps))
                               :snapshot/label lbl
                               :snapshot/created-at (now-ms)})]
              {:db (-> db (update-in [:archive :snapshots] (fnil conj []) snap)
                       (assoc-in [:archive :snapshot-label] ""))}))]
         [::export-sql-json
          (fn [{:keys [db ds-db]} _]
            (let [snaps (get-in db [:archive :snapshots] [])
                  pl (build-sql-export-payload ds-db snaps (now-ms) (iso-now))]
              {:io/download-file
               {:io/content (js/JSON.stringify (clj->js pl) nil 2)
                :io/filename "easy-cv-sql-export.json"
                :io/mime-type "application/json"}}))]]]
  (rf/reg-event-fx ev-k [(rf/inject-cofx ::ds-db)] handler))

(defn- archive-tx-data
  "Collect archive tx-data ensuring any missing :archive/configs are included."
  [arch]
  (let [tx (vec (:archive/tx-data arch))
        seen (into #{} (keep :item/uuid tx))
        extra-cfgs (remove #(contains? seen (:item/uuid %))
                           (:archive/configs arch))]
    (into tx extra-cfgs)))

(rf/reg-event-db ::reset-selection
                 (fn [db _]
                   (-> (clear-inspector-state db)
                       (assoc-in [:archive :selected-id] nil))))
(rf/reg-event-fx ::copy-inspector
                 (fn [{:keys [db]} [_ text]]
                   {:db (assoc-in db [:archive :inspector-copied?] true)
                    ::copy-clipboard! text}))
(rf/reg-event-db ::update-quick-fact
                 (fn [db [_ f v]]
                   (-> db
                       (assoc-in [:archive :quick-fact f] v)
                       (assoc-in [:archive :quick-fact-error] nil))))
(rf/reg-event-fx
 ::add-quick-fact
 (fn [{:keys [db]} _]
   (let [qf (get-in db [:archive :quick-fact])]
     (if (str/blank? (:fact/title qf))
       {}
       (try
         {:db (-> db
                  (assoc-in [:archive :quick-fact]
                            (empty-quick-fact (:fact/kind qf :skill)))
                  (assoc-in [:archive :quick-fact-error] nil))
          :ds/transact [(build-quick-fact qf)]}
         (catch :default e
           {:db (assoc-in db [:archive :quick-fact-error]
                          (or (ex-message e) "Could not add fact"))}))))))
(rf/reg-event-fx
 ::add-quick-person-cv
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (let [qf (get-in db [:archive :quick-fact])
         detail (str (:fact/detail qf))
         email? (str/includes? detail "@")
         res (cv-targets/build-new-person-cv-tx
              ds-db {:name (:fact/title qf)
                     :email (when email? (:fact/detail qf))
                     :location (when-not email? (:fact/detail qf))})]
     {:db (-> db
              (assoc-in [:solver :active-cv-id] (:cv/id res))
              (assoc-in [:archive :quick-fact]
                        (empty-quick-fact :person)))
      :ds/transact (:tx res)})))
(rf/reg-event-fx
 ::load-tier-archive
 (fn [{:keys [db]} [_ tier-override]]
   (let [tier (or tier-override (get-in db [:archive :selected-tier]) :junior)
         arch (gen/generate-archive tier {:seed (mod (now-ms) 100000)})]
     {:db (assoc-in db [:archive :selected-tier] tier)
      :ds/transact (archive-tx-data arch)})))
(rf/reg-event-fx
 ::restore-snapshot
 (fn [{:keys [db]} [_ snap-id]]
   (let [snaps (get-in db [:archive :snapshots] [])
         snap (first (filter #(= snap-id (:snapshot/id %)) snaps))]
     (if snap {:ds/restore-snapshot snap} {}))))

(rf/reg-sub ::slice (fn [app-db _] (:archive app-db)))

(doseq [[sub-k field default-v]
        [[::filter-type :filter-type :all] [::filter-tag :filter-tag ""]
         [::search-text :search-text ""] [::sort-by :sort-by :label]
         [::sort-dir :sort-dir :asc] [::selected-id :selected-id nil]
         [::hovered-id :hovered-id nil]
         [::graph-layout :graph-layout :clustered]
         [::inspector-format :inspector-format :edn]
         [::inspector-copied? :inspector-copied? false]
         [::inspector-draft :inspector-draft nil]
         [::inspector-diagnostics :inspector-diagnostics []]
         [::inspector-status :inspector-status nil]
         [::selected-tier :selected-tier :junior] [::snapshots :snapshots []]
         [::snapshot-label :snapshot-label ""]
         [::quick-fact-error :quick-fact-error nil]
         [::quick-fact :quick-fact (empty-quick-fact :skill)]]]
  (rf/reg-sub sub-k :<- [::slice]
              (fn [s _] (let [v (get s field)] (if (some? v) v default-v)))))
(rf/reg-sub ::all-facts :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (db/all-entities ds-db)))
(rf/reg-sub ::cv-configs :<- [:easy-cv.fx.datascript/db]
            (fn [ds-db _] (db/list-cv-configs ds-db)))
(rf/reg-sub ::fact-counts :<- [::all-facts]
            (fn [facts _] (frequencies (map fact-kind facts))))
(rf/reg-sub ::tag-facets :<- [::all-facts]
            (fn [facts _] (ag/extract-tag-facets facts)))
(rf/reg-sub ::filtered-facts :<- [::all-facts] :<- [::filter-type]
            :<- [::filter-tag] :<- [::search-text]
            :<- [::sort-by] :<- [::sort-dir]
            (fn [[facts tk tq sq sk sd] _]
              (-> (filterv #(matches-filter? % tk tq sq) facts)
                  (ag/sort-facts sk sd))))
(rf/reg-sub ::network-graph :<- [::all-facts] :<- [::cv-configs]
            :<- [::filter-type] :<- [::selected-id] :<- [::graph-layout]
            (fn [[facts cfgs tk sid lay] _]
              (ag/archive->network-graph
               facts cfgs {:filter-kind tk :selected-id sid :layout lay})))
(rf/reg-sub ::selected-entity :<- [::all-facts] :<- [::cv-configs]
            :<- [::selected-id]
            (fn [[facts cfgs sel-id] _]
              (when sel-id
                (first (filter #(= sel-id (entity-id-str %))
                               (concat facts cfgs))))))

(defn- with-val [props v] (assoc props (keyword "value") v))
(defn- select-opt [v lbl] [:option (with-val {:key v} v) lbl])
(defn- labeled-input
  ([id lbl placeholder v evt] (labeled-input id lbl placeholder v evt "text"))
  ([id lbl placeholder v evt input-type]
   [:div [common/label {:for id} lbl]
    [common/input (with-val {:id id :type input-type :placeholder placeholder
                             :on-change-event evt} v)]]))

(defn- filter-type-select
  "Render Fact Type dropdown (first <select> in view)."
  [ft]
  (let [on-type #(rf/dispatch [::set-filter-type
                               (keyword (.. % -target -value))])]
    [:div [common/label {:for "archive-filter-type"} "Fact Type"]
     [common/select
      (with-val {:id "archive-filter-type"
                 :class "w-full text-sm" :data-testid "archive-filter-type"
                 :on-change on-type} (subs (str ft) 1))
      (for [k fact-type-options]
        (let [s (subs (str k) 1)] (select-opt s s)))]]))

(defn- filter-toolbar
  "Render fact category, tag input, search, and clickable tag facet chips."
  []
  (let [ft @(rf/subscribe [::filter-type])
        ftag @(rf/subscribe [::filter-tag])
        fq @(rf/subscribe [::search-text])]
    [:search {:aria-label "Filter archive facts"}
     [common/card {:class (str "mb-4 !shadow-none " t/bg-card)}
      [:div {:class "grid grid-cols-1 md:grid-cols-3 gap-3"}
       [filter-type-select ft]
       [labeled-input "archive-filter-tag" "Tag Filter" "clojure, sql..."
        ftag [::set-filter-tag]]
       [labeled-input "archive-search" "Search" "Search title or summary..."
        fq [::set-search-text] "search"]]
      [archive-graph-ui/tag-facet-chips
       {:facets @(rf/subscribe [::tag-facets]) :active-tag ftag
        :on-select-tag #(rf/dispatch [::set-filter-tag %])}]]]))

(defn- inspector-sidebar-card []
  [archive-graph-ui/inspector-card
   {:entity @(rf/subscribe [::selected-entity])
    :format @(rf/subscribe [::inspector-format])
    :draft @(rf/subscribe [::inspector-draft])
    :diagnostics @(rf/subscribe [::inspector-diagnostics])
    :status @(rf/subscribe [::inspector-status])
    :copied? @(rf/subscribe [::inspector-copied?])
    :on-format-change #(rf/dispatch [::set-inspector-format %])
    :on-copy #(rf/dispatch [::copy-inspector %])
    :on-draft-change #(rf/dispatch [::set-inspector-draft %])
    :on-save #(rf/dispatch [::save-inspector])
    :on-reset #(rf/dispatch [::reset-inspector])
    :on-remove #(rf/dispatch [::remove-entity %])}])

(defn- tier-loader-card
  "Render seeded fake archive & web profile tier loader card."
  [{:keys [tier tiers on-tier-change on-load]}]
  [common/card {:class (str "!shadow-none " t/bg-card)
                :data-testid "tier-loader-card"}
   [common/section-header "Seeded Fake Archives"]
   [:div {:class "cv-toolbar sm:flex-nowrap"}
    [:label {:for "archive-tier-select" :class "sr-only"} "Archive tier"]
    [common/select
     (with-val {:id "archive-tier-select"
                :class "flex-grow min-w-0 text-sm" :data-testid "tier-select"
                :on-change #(on-tier-change (keyword (.. % -target -value)))}
       (name (or tier :junior)))
     (for [tk tiers] (select-opt (name tk) (gen/tier-label tk)))]
    [common/button {:variant :primary :size :sm :data-testid "load-tier-btn"
                    :on-click on-load} "Load Tier"]]])

(defn- sidebar-controls
  "Render Live Inspector and archive management sidebar cards."
  []
  [:div {:class "cv-page space-y-4"}
   [inspector-sidebar-card]
   [tier-loader-card
    {:tier @(rf/subscribe [::selected-tier]) :tiers gen/all-tiers
     :on-tier-change #(rf/dispatch [::set-selected-tier %])
     :on-load #(rf/dispatch [::load-tier-archive])}]
   [archive-graph-ui/snapshots-card
    {:snapshots @(rf/subscribe [::snapshots])
     :label @(rf/subscribe [::snapshot-label])
     :on-label-event [::set-snapshot-label]
     :on-capture #(rf/dispatch [::capture-snapshot])
     :on-restore #(rf/dispatch [::restore-snapshot %])}]
   [archive-graph-ui/sql-export-card
    {:on-export #(rf/dispatch [::export-sql-json])}]])

(defn- network-graph-section
  "Subscribe to graph slice and render network-graph-panel."
  []
  (let [graph @(rf/subscribe [::network-graph])
        layout @(rf/subscribe [::graph-layout])
        sel-id @(rf/subscribe [::selected-id])
        hov-id @(rf/subscribe [::hovered-id])]
    [archive-graph-ui/network-graph-panel
     {:graph graph :layout-mode layout :selected-id sel-id :hovered-id hov-id
      :on-select #(rf/dispatch [::select-node %])
      :on-hover #(rf/dispatch [::set-hovered-node %])
      :on-toggle-layout #(rf/dispatch [::set-graph-layout %])
      :on-reset #(rf/dispatch [::reset-selection])}]))

(defn- quick-add-props []
  {:qf @(rf/subscribe [::quick-fact])
   :error @(rf/subscribe [::quick-fact-error])
   :has-configs? (boolean (seq @(rf/subscribe [::cv-configs])))
   :on-kind-change #(rf/dispatch [::update-quick-fact :fact/kind %])
   :on-add #(rf/dispatch [::add-quick-fact])
   :on-add-person-cv #(rf/dispatch [::add-quick-person-cv])
   :on-create-default #(rf/dispatch
                        [:easy-cv.ui.views.solver/create-default-config])})

(defn- sort-and-table-section
  "Render sort controls, network graph, quick add, and facts table."
  [shown sort-k sort-d sel-id]
  [:<>
   [archive-graph-ui/sort-controls-bar
    {:sort-by sort-k :sort-dir sort-d
     :on-sort-by #(rf/dispatch [::set-sort-by %])
     :on-toggle-dir #(rf/dispatch [::toggle-sort-dir])}]
   [network-graph-section]
   [archive-graph-ui/quick-add-card (quick-add-props)]
   [archive-graph-ui/facts-table
    {:facts shown :sort-by sort-k :sort-dir sort-d :selected-id sel-id
     :id-fn entity-id-str :on-sort #(rf/dispatch [::set-sort-by %])
     :on-select #(rf/dispatch [::select-node %])
     :on-remove #(rf/dispatch [::remove-entity %])}]])

(defn- main-archive-pane
  "Render header, filters, sort controls, network graph, quick add, table."
  []
  (let [all-facts @(rf/subscribe [::all-facts])
        shown @(rf/subscribe [::filtered-facts])
        sort-k @(rf/subscribe [::sort-by])
        sort-d @(rf/subscribe [::sort-dir])
        sel-id @(rf/subscribe [::selected-id])]
    [:div {:class "cv-page"}
     [common/page-header "Fact Archive"
      [:span {:role "status" :class (str "text-sm " t/text-muted)}
       (str (count shown) " shown of " (count all-facts) " facts")]]
     [filter-toolbar]
     [sort-and-table-section shown sort-k sort-d sel-id]]))

(defn view
  "Main Fact Archive Reagent view component."
  []
  [layout/split-view
   {:ratio :2-1 :left-label "Facts & Graph" :right-label "Inspector & Tools"}
   [main-archive-pane]
   [sidebar-controls]])
