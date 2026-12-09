(ns easy-cv.ui.views.solver-editor
  "Node & Children multi-format editor, tx building, & root-node filtering."
  (:require [cljs.pprint :as pp]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [datascript.core :as d]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.schema :as schema]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.editor :as editor]
            [easy-cv.ui.theme :as t]))

(def node-editor-formats
  "Editable formats supported by the Solver Node & Children editor."
  [{:fmt/key :edn :fmt/label "EDN"}
   {:fmt/key :json :fmt/label "JSON"}
   {:fmt/key :yaml :fmt/label "YAML"}])

(def default-editor
  "Initial state map for the solver node & children editor."
  {:open? false
   :uuid nil
   :format :edn
   :text ""
   :diagnostics []
   :status nil})

(def ^:private many-or-ref-attrs
  "Attributes retracted cleanly before re-asserting archive edits."
  #{:history/highlights :project/skills :item/tags
    :history/organization :document/authors :person/links})

(def kind-order
  "Canonical display ordering for semantic fact kinds."
  [:work :education :volunteer :project :skill :document :hobby])

(def kind-labels
  "Human-readable labels for solver type navigation pills and headers."
  {:all "All" :work "Work" :education "Education" :volunteer "Volunteer"
   :project "Projects" :skill "Skills" :document "Documents"
   :hobby "Hobbies" :other "Other"})

(defn item-label
  "Return human-readable label for any archive fact."
  [item]
  (or (:history/title item)
      (:project/name item)
      (:skill/name item)
      (:document/name item)
      (:hobby/name item)
      (str (:item/uuid item))))

(defn item-kind
  "Return semantic kind keyword for a candidate archive fact."
  [item]
  (or (:history/type item)
      (cond
        (:history/title item) :work
        (:project/name item) :project
        (:skill/name item) :skill
        (:document/name item) :document
        (:hobby/name item) :hobby
        :else :other)))

(defn group-by-kind
  "Group items into ordered [{:kind k :label s :items [...]}] sections."
  [items]
  (let [grouped (group-by item-kind items)
        ks (concat (filter #(seq (get grouped %)) kind-order)
                   (when (seq (get grouped :other)) [:other]))]
    (mapv (fn [k]
            {:kind k
             :label (get kind-labels k (name k))
             :items (vec (get grouped k))})
          ks)))

(defn type-counts
  "Compute ordered [{:kind k :label s :count n}] for type nav pills."
  [items]
  (into [{:kind :all :label "All" :count (count items)}]
        (map #(-> (dissoc % :items)
                  (assoc :count (count (:items %))))
             (group-by-kind items))))

(defn- kind-rank
  "Return numeric sort rank for semantic kind k."
  [k]
  (or (first (keep-indexed (fn [i x] (when (= x k) i)) kind-order)) 99))

(defn visible-fact-slice
  "Filter by active-type, sort deterministically, and cap to max-nodes."
  [items active-type max-nodes]
  (let [ok? (if (or (nil? active-type) (= :all active-type))
              (constantly true)
              #(= active-type (item-kind %)))
        filt (->> items
                  (filter ok?)
                  (sort-by (juxt (comp kind-rank item-kind)
                                 (comp str/lower-case item-label)
                                 (comp str :item/uuid)))
                  vec)
        vis (vec (take (max 1 (long (or max-nodes 12))) filt))]
    {:filtered-count (count filt)
     :visible-count (count vis)
     :visible-items vis
     :groups (group-by-kind vis)}))

(defn pretty-edn
  "Format a Clojure data value as trimmed pretty-printed EDN."
  [v]
  (str/trim (with-out-str (pp/pprint v))))

(defn- hl-ref-schema?
  "True when ds-db configures :history/highlights as :db.type/ref."
  [ds-db]
  (= :db.type/ref
     (get-in (d/schema ds-db) [:history/highlights :db/valueType])))

(defn- strip-db-ids
  "Recursively remove DataScript :db/id keys from pulled entity maps."
  [form]
  (walk/postwalk #(if (map? %) (dissoc % :db/id) %) form))

(defn pull-raw-node
  "Pull entity and resolved children from ds-db, stripping :db/id."
  [ds-db uid]
  (when (and ds-db uid)
    (let [refs (cond-> {:history/organization '[*] :project/skills '[*]}
                 (hl-ref-schema? ds-db) (assoc :history/highlights '[*]))
          ent (d/pull ds-db ['* refs] [:item/uuid uid])]
      (when (:item/uuid ent)
        (strip-db-ids ent)))))

(defn- merge-highlight-override
  "Normalize highlight and merge per-CV highlight overrides."
  [hl all-ovs hl-ovs]
  (let [norm (schema/normalize-highlight hl)
        huid (:item/uuid norm)
        hov (merge (get all-ovs huid) (get hl-ovs huid))]
    (if (seq hov) (merge norm hov) norm)))

(defn pull-node-with-children
  "Pull node and children from ds-db merged with active CV overrides."
  [ds-db cfg uid]
  (when-let [raw (pull-raw-node ds-db uid)]
    (let [all-ovs (or (:cv/overrides cfg) {})
          ov (get all-ovs uid)
          hl-ovs (or (:highlight/overrides ov) {})
          merged (merge raw (dissoc ov :highlight/overrides))
          base (assoc merged :output/display? (schema/displayable? merged))]
      (if-not (contains? base :history/highlights)
        base
        (update base :history/highlights
                #(mapv (fn [hl]
                         (merge-highlight-override hl all-ovs hl-ovs))
                       %))))))

(defn- diag-err
  "Build validation error result map for editor diagnostics."
  [msg]
  {:ok? false
   :diagnostics [{:diag/severity :error :diag/message msg}]})

(defn- valid-highlight-entry?
  "Return true when hl is a string or valid HistoryHighlight map."
  [hl]
  (or (string? hl)
      (and (map? hl)
           (string? (:highlight/text hl))
           (or (not (contains? hl :output/display?))
               (boolean? (:output/display? hl))))))

(defn- node-validation-error
  "Return error string if parsed node EDN violates expected shape."
  [v]
  (cond
    (not (map? v)) "Root EDN value must be a map"
    (and (contains? v :output/display?)
         (not (boolean? (:output/display? v))))
    ":output/display? must be a boolean"
    (and (contains? v :history/highlights)
         (not (and (sequential? (:history/highlights v))
                   (every? valid-highlight-entry? (:history/highlights v)))))
    ":history/highlights must be a vector of highlight maps or strings"))

(defn parse-node-edn
  "Parse and validate edited node+children EDN text."
  [text]
  (if (str/blank? text)
    (diag-err "Editor text cannot be empty")
    (try
      (let [v (edn/read-string text)]
        (if-let [err (node-validation-error v)]
          (diag-err err)
          {:ok? true :data v :diagnostics []}))
      (catch :default e
        (diag-err (ex-message e))))))

(defn format-node
  "Format pulled node+children map in fmt (:edn, :json, or :yaml)."
  [node fmt]
  (if node
    (get (ag/inspect-entity->formats node) (or fmt :edn) "")
    ""))

(defn parse-node
  "Parse and validate node+children buffer in fmt (:edn, :json, or :yaml)."
  [fmt text old-node]
  (let [f (or fmt :edn)]
    (cond
      (str/blank? text) (diag-err "Editor text cannot be empty")
      (= :edn f) (parse-node-edn text)
      :else
      (let [res (ag/parse-entity-draft f text (or old-node {}))]
        (if-not (:ok? res)
          {:ok? false :diagnostics (:errors res)}
          (if-let [err (node-validation-error (:entity res))]
            (diag-err err)
            {:ok? true :data (:entity res) :diagnostics []}))))))

(defn toggle-item-display-in-map
  "Toggle top-level :output/display? boolean in an edited node map."
  [m]
  (assoc m :output/display? (false? (:output/display? m))))

(defn toggle-hl-display-in-map
  "Toggle :output/display? on highlight at idx in an edited node map."
  [m idx]
  (let [hls (vec (:history/highlights m))]
    (if (<= 0 idx (dec (count hls)))
      (let [hl (schema/normalize-highlight (nth hls idx))]
        (assoc m :history/highlights
               (assoc hls idx (update hl :output/display? not))))
      m)))

(defn- strip-nils
  "Remove entries with nil values from map m."
  [m]
  (into {} (remove (comp nil? val)) m))

(defn- build-highlight-overrides
  "Derive :highlight/overrides map keyed by highlight :item/uuid."
  [edited]
  (let [base (or (:highlight/overrides edited) {})
        hls (schema/normalize-highlights (:history/highlights edited))]
    (reduce (fn [acc hl]
              (if-let [huid (:item/uuid hl)]
                (assoc acc huid (select-keys hl [:highlight/text
                                                 :output/display?]))
                acc))
            base
            hls)))

(defn build-override-map
  "Build per-CV override map preserving display flags and highlights."
  [edited]
  (let [clean (strip-nils (dissoc edited :db/id :item/uuid))]
    (if (contains? clean :history/highlights)
      (let [hls (schema/normalize-highlights (:history/highlights clean))]
        (assoc clean
               :history/highlights hls
               :highlight/overrides (build-highlight-overrides clean)))
      clean)))

(defn- ref-tx-pair
  "Return [optional-entity-tx lookup-ref] for a ref map, uuid, or skill."
  [ds-db x]
  (cond
    (map? x)
    (let [u (or (:item/uuid x) (random-uuid))]
      [(strip-nils (assoc (dissoc x :db/id) :item/uuid u)) [:item/uuid u]])
    (uuid? x)
    [nil [:item/uuid x]]
    (string? x)
    (let [existing (d/entity ds-db [:skill/name x])
          u (or (:item/uuid existing) (random-uuid))]
      [{:item/uuid u :skill/name x} [:item/uuid u]])))

(defn- normalize-hl-for-tx
  "Normalize a highlight entry for DataScript transaction."
  [ref? hl]
  (let [m (schema/normalize-highlight hl)]
    (strip-nils (if ref?
                  (assoc m :item/uuid (or (:item/uuid m) (random-uuid)))
                  m))))

(defn- prep-children-tx
  "Separate component/ref child transactions from parent entity map."
  [ds-db uid clean]
  (let [ref? (hl-ref-schema? ds-db)
        hls (mapv #(normalize-hl-for-tx ref? %) (:history/highlights clean))
        org (:history/organization clean)
        [otx oref] (when (or (and (map? org) (:org/name org)) (uuid? org))
                     (ref-tx-pair ds-db org))
        sks (keep #(ref-tx-pair ds-db %) (:project/skills clean))
        ent (cond-> (dissoc clean :history/highlights :history/organization
                            :project/skills)
              (seq hls) (assoc :history/highlights hls))
        ref-adds (cond-> (mapv #(vector :db/add [:item/uuid uid]
                                        :project/skills (second %))
                               sks)
                   oref (conj [:db/add [:item/uuid uid]
                               :history/organization oref]))]
    [(vec (keep identity (cons otx (map first sks)))) ent ref-adds]))

(defn build-archive-tx
  "Build DataScript transaction items updating fact and children."
  [ds-db uid edited]
  (let [old (or (pull-raw-node ds-db uid) {})
        base (-> edited (dissoc :db/id :highlight/overrides)
                 (assoc :item/uuid uid))
        c0 (if (seq (:item/tags base))
             (assoc base :item/tags (set (:item/tags base)))
             (dissoc base :item/tags))
        [child-txs ent ref-adds] (prep-children-tx ds-db uid c0)
        mr (for [k many-or-ref-attrs :when (contains? old k)]
             [:db.fn/retractAttribute [:item/uuid uid] k])
        sr (for [[k v] old
                 :when (and (not (many-or-ref-attrs k))
                            (not (#{:db/id :item/uuid} k))
                            (not (contains? ent k)))]
             [:db/retract [:item/uuid uid] k v])]
    (vec (concat sr mr child-txs [(strip-nils ent)] ref-adds))))

(defn- btn
  "Render an extra-small button with click callback."
  [props lbl on-click]
  [common/button (assoc props :size :xs :on-click on-click) lbl])

(defn- hl-toggle-chip
  "Render clickable visibility toggle chip for a highlight entry."
  [idx hl on-toggle-hl]
  (let [vis? (schema/displayable? hl)
        txt (if (map? hl) (or (:highlight/text hl) "") (str hl))
        short (if (> (count txt) 26) (str (subs txt 0 23) "...") txt)]
    ^{:key (str "hl-" idx)}
    [btn {:data-testid (str "solver-toggle-hl-" idx)
          :aria-pressed (boolean vis?)
          :variant (if vis? :tonal :default)}
     (str (if vis? "[Shown] " "[Hidden] ") short)
     #(on-toggle-hl idx)]))

(defn- node-editor-header
  "Render editor title, Show/Hide Fact button, Close, and highlight chips."
  [parsed {:keys [on-toggle-item on-toggle-hl on-close]}]
  (let [vis? (schema/displayable? parsed)
        hls (:history/highlights parsed)]
    [:div {:class "space-y-2 mb-3"}
     [:div {:class "flex flex-wrap items-center justify-between gap-2"}
      [:h3 {:id "solver-node-editor-heading"
            :tab-index -1
            :class "font-semibold text-sm focus:outline-none"}
       (str "Node Editor: " (if parsed (item-label parsed) "EDN"))]
      [:div {:class "flex gap-1.5"}
       [btn {:data-testid "solver-toggle-item-display-btn"
             :aria-pressed (boolean vis?)
             :variant (if vis? :tonal :default)}
        (if vis? "Hide Fact" "Show Fact") on-toggle-item]
       [btn {:data-testid "solver-close-editor-btn"} "Close" on-close]]]
     (when (seq hls)
       [:div {:class "flex flex-wrap gap-1"}
        (map-indexed #(hl-toggle-chip %1 %2 on-toggle-hl) hls)])]))

(defn- editor-footer
  "Render Apply Override, Save to Fact Archive, and status badge."
  [{:keys [on-save-override on-save-archive]} status]
  [:div {:class "flex flex-wrap items-center gap-2 mt-3"}
   [btn {:variant :primary :data-testid "solver-apply-override-btn"}
    "Apply Override (This CV)" on-save-override]
   [btn {:variant :tonal :data-testid "solver-save-fact-btn"}
    "Save to Fact Archive" on-save-archive]
   [:span {:role "status"
           :aria-live "polite"
           :data-testid "solver-node-editor-status"
           :class (str "text-xs " t/text-accent)}
    (or status "")]])

(defn node-editor-panel
  "Render Node & Children multi-format editor panel when :open? is true."
  [{:keys [open? format text diagnostics status]} callbacks]
  (let [fmt (or format :edn)
        parsed (:data (parse-node fmt text nil))]
    (when open?
      [common/card {:class "mb-4" :data-testid "solver-node-editor"}
       [node-editor-header parsed callbacks]
       [editor/editor-panel
        {:editor/format fmt
         :editor/formats node-editor-formats
         :editor/text text
         :editor/diagnostics diagnostics
         :editor/expanded? true
         :editor/on-format-change (:on-format-change callbacks)
         :editor/on-change (:on-change callbacks)}]
       [editor-footer callbacks status]])))
