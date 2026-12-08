(ns easy-cv.core.render.common
  "Shared pure .cljc CV section headings, date formatting, and item display projection."
  (:require [clojure.string :as str]))

(def section-titles
  "Canonical human-readable headings for standard CV sections."
  {:work "Work Experience"
   :education "Education"
   :volunteer "Volunteer & Service"
   :projects "Projects"
   :skills "Skills"
   :documents "Publications & Documents"
   :hobbies "Interests & Hobbies"})

(defn section-heading
  "Return display heading for a section keyword, with fallback capitalization."
  [sec-id]
  (or (get section-titles sec-id)
      (-> (name sec-id)
          (str/replace "-" " ")
          str/capitalize)))

(defn format-dates
  "Format item start/end date range using sep (default \" -- \")."
  ([item] (format-dates item " -- "))
  ([item sep]
   (let [sd (or (:history/start-date item)
                (:project/start-date item)
                (:document/date item))
         ed (or (:history/end-date item) (:project/end-date item))]
     (when sd
       (if (or (:history/start-date item) (:project/start-date item))
         (str sd sep (or ed "Present"))
         sd)))))

(defn- project-tags
  [item]
  (vec (keep #(if (map? %) (:skill/name %) (when (string? %) %))
             (:project/skills item))))

(defn- history->display
  [item date-sep]
  (let [org (get-in item [:history/organization :org/name])
        dates (format-dates item date-sep)
        desc (:history/description item)]
    (cond-> {:title (str (or (:history/title item) ""))}
      (some? org) (assoc :subtitle org)
      (some? dates) (assoc :meta dates)
      (some? desc) (assoc :detail desc))))

(defn- project->display
  [item date-sep]
  (let [dates (format-dates item date-sep)
        desc (:project/description item)
        tags (project-tags item)]
    (cond-> {:title (str (or (:project/name item) ""))}
      (some? dates) (assoc :meta dates)
      (some? desc) (assoc :detail desc)
      (seq tags) (assoc :tags tags))))

(defn- skill->display
  [item _date-sep]
  (cond-> {:title (str (or (:skill/name item) ""))}
    (some? (:skill/level item)) (assoc :meta (:skill/level item))))

(defn- document->display
  [item _date-sep]
  (let [authors (when (seq (:document/authors item))
                  (str/join ", " (:document/authors item)))
        dt (:document/date item)
        venue (:document/venue item)]
    (cond-> {:title (str (or (:document/name item) (:document/title item) ""))}
      (some? authors) (assoc :subtitle authors)
      (some? dt) (assoc :meta dt)
      (some? venue) (assoc :detail venue))))

(defn- hobby->display
  [item _date-sep]
  (cond-> {:title (str (or (:hobby/name item) ""))}
    (some? (:hobby/description item)) (assoc :detail (:hobby/description item))))

(def ^:private item-projectors
  "Fallback map from standard section keyword to item display projector."
  {:work history->display
   :education history->display
   :volunteer history->display
   :projects project->display
   :skills skill->display
   :documents document->display
   :hobbies hobby->display})

(defn- projector-for-item
  "Select item display projector by attribute shape, falling back to sec-id."
  [sec-id item]
  (cond
    (and (map? item)
         (or (contains? item :history/title)
             (contains? item :history/type)
             (contains? item :history/organization)))
    history->display

    (and (map? item)
         (or (contains? item :project/name)
             (contains? item :project/skills)))
    project->display

    (and (map? item)
         (or (contains? item :skill/name)
             (contains? item :skill/level)))
    skill->display

    (and (map? item)
         (or (contains? item :document/name)
             (contains? item :document/title)
             (contains? item :document/type)))
    document->display

    (and (map? item)
         (or (contains? item :hobby/name)
             (contains? item :hobby/description)))
    hobby->display

    :else
    (get item-projectors sec-id)))

(defn item->display
  "Project any CanonicalCV section item into a compact display map
   {:title :subtitle :meta :detail :tags}, omitting absent/nil fields."
  ([sec-id item] (item->display sec-id item " -- "))
  ([sec-id item date-sep]
   (if-let [proj (projector-for-item sec-id item)]
     (proj item date-sep)
     {:title (pr-str item)})))
