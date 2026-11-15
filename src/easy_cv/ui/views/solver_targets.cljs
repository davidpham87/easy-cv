(ns easy-cv.ui.views.solver-targets
  "Target selector, person picker, New Person & CV, and empty-config UI."
  (:require [clojure.string :as str]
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
    [:div [common/label "Active CV Target"]
     [common/select
      (with-val {:class "w-full text-sm" :on-change on-ch
                 :data-testid "solver-active-cv-select"
                 :disabled (empty? configs)}
        (if active-id (str active-id) ""))
      (if (empty? configs)
        [(select-opt "" "No CV configs created yet")]
        (for [c configs]
          (select-opt (str (:cv/id c))
                      (str (or (:cv/title c) (:cv/id c))))))]]))

(defn- person-select-box
  "Render target person dropdown for creating or attaching a CV target."
  [persons selected-person-id on-select-person]
  (let [on-ch #(let [v (.. % -target -value)]
                 (on-select-person (when-not (str/blank? v) (uuid v))))]
    [:div [common/label "Person"]
     [common/select
      (with-val {:class "w-full text-sm" :on-change on-ch
                 :data-testid "solver-person-select"}
        (if selected-person-id (str selected-person-id) ""))
      (if (empty? persons)
        [(select-opt "" "Auto: New Candidate")]
        (for [p persons]
          (select-opt (str (:item/uuid p)) (person-label p))))]]))

(defn- new-cv-row
  "Render New CV input plus Create and New Default Config action buttons."
  [{:keys [new-cv-title on-title-event on-create-target on-create-default]}]
  [:div {:class "flex flex-wrap gap-2 items-end"}
   [:div {:class "flex-grow min-w-[140px]"}
    [common/label "New CV Target"]
    [common/input (with-val {:placeholder "Staff Backend CV"
                             :data-testid "solver-new-cv-input"
                             :on-change-event on-title-event}
                    new-cv-title)]]
   [common/button {:variant :primary :size :sm
                   :data-testid "solver-create-cv-btn"
                   :on-click on-create-target}
    "Create"]
   [common/button {:variant :tonal :size :sm
                   :data-testid "create-default-config-btn"
                   :on-click on-create-default}
    "New Default Config"]])

(defn- draft-field
  [lbl testid placeholder val evt]
  [:div [common/label lbl]
   [common/input (with-val {:placeholder placeholder :data-testid testid
                            :on-change-event evt}
                   (or val ""))]])

(defn- person-draft-grid
  [person-draft on-draft-event]
  [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-2.5"}
   [draft-field "Full Name" "new-person-name" "Dr. Ada Lovelace"
    (:name person-draft) (on-draft-event :name)]
   [draft-field "Email (auto if blank)" "new-person-email"
    "ada@example.com" (:email person-draft) (on-draft-event :email)]
   [draft-field "Location / Role" "new-person-location" "Zurich / Engineer"
    (:location person-draft) (on-draft-event :location)]
   [draft-field "CV Title (auto if blank)" "new-person-cv-title"
    "Ada Lovelace CV" (:cv-title person-draft) (on-draft-event :cv-title)]])

(defn- new-person-form
  "Render collapsible inline form to create a new person and optional CV."
  [{:keys [person-draft on-draft-event on-create-person-cv
           on-create-person-only]}]
  [:div {:data-testid "new-person-cv-panel"
         :class (str "mt-3 pt-3 border-t space-y-3 " t/md-outline-variant)}
   [person-draft-grid person-draft on-draft-event]
   [draft-field "Summary" "new-person-summary"
    "Concise career headline or summary..."
    (:summary person-draft) (on-draft-event :summary)]
   [:div {:class "flex flex-wrap gap-2"}
    [common/button {:variant :primary :size :sm
                    :data-testid "create-person-cv-btn"
                    :on-click on-create-person-cv} "Create Person & CV"]
    [common/button {:variant :default :size :sm
                    :data-testid "create-person-only-btn"
                    :on-click on-create-person-only} "Add Person Only"]]])

(defn target-selector-card
  "Render CV target switcher, person picker, default config, & new person."
  [{:keys [configs active-id persons selected-person-id new-person-open?
           on-select-cv on-select-person on-toggle-person] :as opts}]
  [common/card {:class "mb-4"}
   [:div {:class "grid grid-cols-1 md:grid-cols-2 gap-3 items-end"}
    [cv-select-box configs active-id on-select-cv]
    [person-select-box persons selected-person-id on-select-person]]
   [:div {:class "mt-3 flex flex-wrap gap-2 items-end justify-between"}
    [:div {:class "flex-grow"} [new-cv-row opts]]
    [common/button {:variant (if new-person-open? :primary :tonal) :size :sm
                    :data-testid "toggle-new-person-btn"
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
