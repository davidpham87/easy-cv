(ns easy-cv.ui.views.solver-targets
  "Target selector, person picker, root-node filter, & empty-config UI."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [datascript.core :as d]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]))

(defn- with-val [p v] (assoc p (keyword "value") v))
(defn- select-opt [v lbl] [:option (with-val {:key v} v) lbl])

(defn- find-cv-id [configs s]
  (some #(when (= s (str (:cv/id %))) (:cv/id %)) configs))

(defn- person-label [p]
  (let [n (:person/name p)
        e (:person/email p)]
    (if (and (not (str/blank? n)) (not (str/blank? e)))
      (str n " (" e ")")
      (or n e "Unnamed Person"))))

(defn- cv-select-box
  "Render active CV target dropdown including empty-config placeholder."
  [configs active-id on-select-cv]
  (let [on-ch #(when-let [id (find-cv-id configs (.. % -target -value))]
                 (on-select-cv id))]
    [:div [common/label {:for "solver-active-cv-select"} "Active CV Target"]
     [common/select
      (with-val {:id "solver-active-cv-select"
                 :name "active-cv-id"
                 :class "w-full text-sm" :on-change on-ch
                 :data-testid "solver-active-cv-select"
                 :disabled (empty? configs)}
        (if active-id (str active-id) ""))
      (if (empty? configs)
        (select-opt "" "No CV configs created yet")
        (for [c configs]
          (select-opt (str (:cv/id c))
                      (str (or (:cv/title c) (:cv/id c))))))]]))

(defn- person-select-box
  "Render target person dropdown for creating or attaching a CV target."
  [persons selected-person-id on-select-person]
  (let [on-ch #(let [v (.. % -target -value)]
                 (on-select-person (when-not (str/blank? v) (uuid v))))]
    [:div [common/label {:for "solver-person-select"} "Person"]
     [common/select
      (with-val {:id "solver-person-select"
                 :name "person-id"
                 :class "w-full text-sm" :on-change on-ch
                 :data-testid "solver-person-select"}
        (if selected-person-id (str selected-person-id) ""))
      (if (empty? persons)
        (select-opt "" "Auto: New Candidate")
        (for [p persons]
          (select-opt (str (:item/uuid p)) (person-label p))))]]))

(defn- new-cv-row
  "Render New CV input plus Create and New Default Config action buttons."
  [{:keys [new-cv-title on-title-event on-create-target on-create-default]}]
  [:form {:class "flex flex-wrap gap-2 items-end"
          :on-submit (fn [^js e]
                       (.preventDefault e)
                       (when on-create-target (on-create-target)))}
   [:div {:class "flex-grow min-w-[140px]"}
    [common/label {:for "solver-new-cv-input"} "New CV Target"]
    [common/input (with-val {:id "solver-new-cv-input"
                             :name "new-cv-title"
                             :placeholder "Staff Backend CV"
                             :data-testid "solver-new-cv-input"
                             :on-change-event on-title-event}
                    new-cv-title)]]
   [common/button {:type "submit"
                   :variant :primary :size :sm
                   :data-testid "solver-create-cv-btn"}
    "Create"]
   [common/button {:variant :tonal :size :sm
                   :data-testid "create-default-config-btn"
                   :on-click on-create-default}
    "New Default Config"]])

(defn- draft-field
  ([lbl testid placeholder val evt]
   (draft-field lbl testid placeholder val evt nil))
  ([lbl testid placeholder val evt extra-props]
   [:div [common/label {:for testid} lbl]
    [common/input (with-val (merge {:id testid
                                    :name testid
                                    :placeholder placeholder
                                    :data-testid testid
                                    :on-change-event evt}
                                   extra-props)
                    (or val ""))]]))

(defn- person-draft-grid
  [person-draft on-draft-event]
  [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-2.5"}
   [draft-field "Full Name" "new-person-name" "Dr. Ada Lovelace"
    (:name person-draft) (on-draft-event :name)
    {:name "name" :autoComplete "name"}]
   [draft-field "Email (auto if blank)" "new-person-email"
    "ada@example.com" (:email person-draft) (on-draft-event :email)
    {:name "email"
     :type "email"
     :autoComplete "email"
     :inputMode "email"
     :autoCorrect "off"
     :autoCapitalize "none"
     :spellCheck false}]
   [draft-field "Location / Role" "new-person-location" "Zurich / Engineer"
    (:location person-draft) (on-draft-event :location)
    {:name "location"}]
   [draft-field "CV Title (auto if blank)" "new-person-cv-title"
    "Ada Lovelace CV" (:cv-title person-draft) (on-draft-event :cv-title)
    {:name "cv-title"}]])

(defn- new-person-form
  "Render collapsible inline form to create a new person and optional CV."
  [{:keys [person-draft on-draft-event on-create-person-cv
           on-create-person-only]}]
  [:form {:id "new-person-cv-panel"
          :data-testid "new-person-cv-panel"
          :class (str "mt-3 pt-3 border-t space-y-3 " t/md-outline-variant)
          :on-submit (fn [^js e]
                       (.preventDefault e)
                       (when on-create-person-cv (on-create-person-cv)))}
   [person-draft-grid person-draft on-draft-event]
   [:div
    [common/label {:for "new-person-summary"} "Summary"]
    [common/textarea
     {:id "new-person-summary"
      :name "summary"
      :data-testid "new-person-summary"
      :rows 2
      :class "!p-2.5 !text-sm !font-sans !rounded-xl resize-y"
      :placeholder "Concise career headline or summary..."
      :value (or (:summary person-draft) "")
      :on-change-event (on-draft-event :summary)}]]
   [:div {:class "flex flex-wrap gap-2"}
    [common/button {:type "submit"
                    :variant :primary :size :sm
                    :data-testid "create-person-cv-btn"} "Create Person & CV"]
    [common/button {:variant :default :size :sm
                    :data-testid "create-person-only-btn"
                    :on-click on-create-person-only} "Add Person Only"]]])

(defn- root-node-select
  [root-nodes selected-root-id on-select-root]
  [:div {:class "flex-grow min-w-[200px]"}
   [common/label {:for "solver-root-node-select"} "Filter Children by Root Node ID"]
   [common/select
    (with-val {:id "solver-root-node-select"
               :name "root-node-id"
               :class "w-full text-sm" :data-testid "solver-root-node-select"
               :on-change #(let [v (.. % -target -value)]
                             (on-select-root (when-not (str/blank? v) v)))}
      (or selected-root-id ""))
    (select-opt "" "All Archive Facts (No Root Filter)")
    (for [{:node/keys [id label]} root-nodes]
      (select-opt id label))]])

(defn- root-node-row
  [{:keys [root-nodes selected-root-id selected-person-id on-select-root]}]
  (when on-select-root
    [:search {:aria-label "Filter facts by root node"
              :class "mt-3 flex flex-wrap gap-2 items-end"}
     [root-node-select root-nodes selected-root-id on-select-root]
     (when selected-person-id
       [common/button {:variant :tonal :size :sm
                       :data-testid "solver-root-person-btn"
                       :on-click #(on-select-root (str selected-person-id))}
        "Filter Selected Person"])
     (when-not (str/blank? (str selected-root-id))
       [common/button {:variant :default :size :sm
                       :data-testid "solver-clear-root-btn"
                       :on-click #(on-select-root nil)}
        "Clear Root"])]))

(defn target-selector-card
  "Render CV target switcher, person picker, root filter, & new person."
  [{:keys [configs active-id persons selected-person-id new-person-open?
           on-select-cv on-select-person on-toggle-person] :as opts}]
  [common/card {:class "mb-4"}
   [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-3 items-end"}
    [cv-select-box configs active-id on-select-cv]
    [person-select-box persons selected-person-id on-select-person]]
   [root-node-row opts]
   [:div {:class "mt-3 flex flex-wrap gap-2 items-end justify-between"}
    [:div {:class "flex-grow"} [new-cv-row opts]]
    [common/button {:variant (if new-person-open? :primary :tonal) :size :sm
                    :data-testid "toggle-new-person-btn"
                    :aria-expanded (boolean new-person-open?)
                    :aria-controls "new-person-cv-panel"
                    :on-click on-toggle-person}
     (if new-person-open? "Close New Person" "+ New Person & CV")]]
   (when new-person-open? [new-person-form opts])])

(defn no-config-empty-card
  "Render empty-config card offering one-click default config or new person."
  [{:keys [on-create-default on-open-new-person]}]
  [common/card {:class "mb-4" :data-testid "no-config-empty-state"}
   [common/section-header "No CV Config Created Yet"]
   [:p {:class (str "text-sm mb-3 " t/text-muted)}
    (str "Create a default config to add/include facts and order sections, "
         "or create a brand-new person and CV.")]
   [:div {:class "flex flex-wrap gap-2"}
    [common/button {:variant :primary :size :sm
                    :data-testid "empty-create-default-config-btn"
                    :on-click on-create-default}
     "New Default Config"]
    [common/button {:variant :tonal :size :sm
                    :data-testid "empty-new-person-btn"
                    :on-click on-open-new-person}
     "+ New Person & CV"]]])

(defn type-nav-bar
  "Render semantic kind filter pills with item counts."
  [counts active-type on-select-type]
  [:div {:data-testid "solver-type-nav" :class "flex flex-wrap gap-1.5 mb-2"}
   (for [{:keys [kind label count]} counts]
     ^{:key (name kind)}
     [common/button {:size :xs
                     :data-testid (str "solver-type-pill-" (name kind))
                     :aria-pressed (= kind active-type)
                     :variant (when (= kind active-type) :primary)
                     :on-click #(on-select-type kind)}
      (str label " (" count ")")])])

(defn bounds-controls
  "Render count banner, max-visible-nodes select, and Show More / All."
  [vis-cnt filt-cnt max-n on-max-change on-show-more]
  (let [opts (distinct (sort (conj [12 24 48 10000] max-n)))
        parse-max #(on-max-change (js/parseInt (.. % -target -value) 10))]
    [:div {:class "flex flex-wrap items-center justify-between gap-2 mb-3"}
     [:span {:data-testid "solver-count-banner"
             :role "status"
             :aria-live "polite"
             :class (str "text-xs font-medium " t/text-muted)}
      (str "Showing " vis-cnt " of " filt-cnt)]
     [:div {:class "flex items-center gap-2"}
      [common/label {:for "solver-max-nodes-select" :class "sr-only"}
       "Maximum visible rows"]
      [common/select (with-val {:id "solver-max-nodes-select"
                                :name "max-visible-nodes"
                                :class "text-xs py-1 px-2"
                                :data-testid "solver-max-nodes-select"
                                :on-change parse-max}
                       (str max-n))
       (for [n opts]
         (select-opt (str n) (if (>= n 10000) "All rows" (str n " max"))))]
      [common/button {:size :xs :data-testid "solver-show-more-btn"
                      :disabled (>= vis-cnt filt-cnt)
                      :on-click on-show-more}
       "Show More (+12)"]]]))

(defn- resolve-uuid-ref
  [ds-db r]
  (cond
    (uuid? r) r
    (map? r) (or (:item/uuid r)
                 (when-let [eid (:db/id r)]
                   (:item/uuid (d/pull ds-db [:item/uuid] eid))))
    (string? r) (parse-uuid r)
    :else nil))

(defn- cfg-owned-uuids
  [ds-db cfg]
  (let [inc-raw (concat (:cv/include cfg) (:cv/history cfg) (:cv/skills cfg)
                        (:cv/projects cfg) (:cv/documents cfg)
                        (:cv/hobbies cfg))
        inc-ids (into #{} (keep #(resolve-uuid-ref ds-db %)) inc-raw)
        exc-ids (into #{} (keep #(resolve-uuid-ref ds-db %)) (:cv/exclude cfg))
        solved-ids (when (or (seq (:cv/rules cfg)) (empty? inc-ids))
                     (try
                       (let [cv (solver/solve-cv ds-db (:cv/id cfg))]
                         (into #{} (comp (mapcat :section/items)
                                         (keep :item/uuid))
                               (:cv/sections cv)))
                       (catch :default _ nil)))]
    (set/difference (set/union inc-ids (or solved-ids #{})) exc-ids)))

(defn- expand-project-skills
  [ds-db items seed-uuids]
  (reduce (fn [acc item]
            (let [uid (:item/uuid item)]
              (if (contains? acc uid)
                (let [pulled (d/pull ds-db [{:project/skills [:item/uuid]}]
                                     [:item/uuid uid])
                      sks (or (:project/skills pulled) (:project/skills item))]
                  (into acc (keep #(resolve-uuid-ref ds-db %)) sks))
                acc)))
          (set seed-uuids)
          items))

(defn- person-child-uuids
  [ds-db all-candidates cfgs puid]
  (let [pcvs (filter #(= puid (resolve-uuid-ref ds-db (:cv/person %))) cfgs)
        cv-kids (reduce #(set/union %1 (cfg-owned-uuids ds-db %2)) #{} pcvs)
        direct (into #{}
                     (comp (filter #(= puid (resolve-uuid-ref
                                             ds-db (or (:item/person %)
                                                       (:person %)
                                                       (:history/person %)))))
                           (keep :item/uuid))
                     all-candidates)]
    (expand-project-skills ds-db all-candidates (set/union cv-kids direct))))

(defn- org-child-uuids
  [ds-db all-candidates org-uid]
  (into #{}
        (comp (filter
               (fn [item]
                 (let [uid (:item/uuid item)
                       p (d/pull ds-db [{:history/organization [:item/uuid]}]
                                 [:item/uuid uid])
                       org (or (:history/organization p)
                               (:history/organization item))]
                   (= org-uid (resolve-uuid-ref ds-db org)))))
              (keep :item/uuid))
        all-candidates))

(defn- project-skill-uuids
  [ds-db root]
  (let [uid (:item/uuid root)
        p (d/pull ds-db [{:project/skills [:item/uuid]}] [:item/uuid uid])
        sks (or (:project/skills p) (:project/skills root))]
    (into #{uid} (keep #(resolve-uuid-ref ds-db %)) sks)))

(defn- target-uuids-for-root
  [ds-db all-candidates root]
  (let [cfgs (db/list-cv-configs ds-db)
        uid (:item/uuid root)]
    (cond
      (:cv/id root)
      (expand-project-skills ds-db all-candidates (cfg-owned-uuids ds-db root))
      (or (= :person (:item/type root)) (contains? root :person/name)
          (contains? root :person/email))
      (person-child-uuids ds-db all-candidates cfgs uid)
      (contains? root :org/name) (org-child-uuids ds-db all-candidates uid)
      (contains? root :project/name) (project-skill-uuids ds-db root)
      uid #{uid}
      :else #{})))

(defn children-for-root-node
  "Filter all-candidates down to child entities reachable from root-id-str."
  [ds-db all-candidates root-id-str]
  (if (or (nil? ds-db) (str/blank? (str root-id-str)))
    all-candidates
    (let [entities (concat (db/all-facts ds-db) (db/list-cv-configs ds-db))
          root (first (filter #(= (str root-id-str) (ag/entity-id-str %))
                              entities))]
      (if-not root
        []
        (let [keep-ids (target-uuids-for-root ds-db all-candidates root)]
          (filterv #(contains? keep-ids (:item/uuid %)) all-candidates))))))

(defn- root-node-entry
  [e]
  (let [nid (ag/entity-id-str e)
        k (ag/fact-kind e)
        short-id (if (> (count nid) 8) (subs nid 0 8) nid)]
    {:node/id nid
     :node/kind k
     :node/label (str "[" (name k) "] " (ag/fact-label e) " (" short-id ")")}))

(defn root-node-options
  "Return ordered selectable parent nodes (Persons first, CVs, Orgs, Projects)."
  [ds-db]
  (when ds-db
    (let [rank {:person 0 :cv/config 1 :org 2 :project 3
                :work 4 :education 5 :volunteer 6}
          eligible (filter #(contains? rank (ag/fact-kind %))
                           (concat (db/all-facts ds-db)
                                   (db/list-cv-configs ds-db)))]
      (->> eligible
           (mapv root-node-entry)
           (sort-by (juxt #(get rank (:node/kind %) 9) :node/label :node/id))
           vec))))
