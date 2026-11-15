(ns easy-cv.core.archive-graph-layout
  "Pure .cljc coordinate layout, draft restoration, validation, and tx diffs."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [easy-cv.core.schema :as schema]))

(def cluster-anchors
  "Target [x y] cluster centroids per entity kind in 760x380 viewBox."
  {:person [380.0 190.0] :cv/config [135.0 90.0] :education [135.0 215.0]
   :volunteer [135.0 315.0] :work [255.0 275.0] :org [390.0 320.0]
   :hobby [380.0 66.0] :project [545.0 105.0] :skill [650.0 200.0]
   :document [555.0 295.0] :other [655.0 325.0]})

(def radial-rings
  "Concentric kind rings from center outward for :radial layout."
  [#{:person} #{:cv/config :org} #{:work :education :volunteer :project}
   #{:skill :document :hobby :other}])

(defn node-radius
  "Choose SVG circle radius based on entity kind."
  [kind]
  (case kind
    :person 18.0
    :cv/config 16.0
    (:work :education :volunteer :project :org) 13.0
    11.0))

(defn clamp
  "Clamp numeric x to [lo hi]."
  [x lo hi]
  (double (max lo (min hi x))))

(defn init-cluster-pos
  "Assign deterministic initial (x, y) near the node's kind cluster anchor."
  [idx total [cx cy]]
  (if (<= total 1)
    [(clamp cx 42.0 718.0) (clamp cy 38.0 342.0)]
    (let [ang (* idx 2.399963)
          rad (+ 20.0 (* 13.0 (Math/sqrt idx)))]
      [(clamp (+ cx (* rad (Math/cos ang))) 42.0 718.0)
       (clamp (+ cy (* 0.8 rad (Math/sin ang))) 38.0 342.0)])))

(defn init-clustered-coords
  "Compute initial clustered coordinates keyed by :node/id."
  [nodes]
  (into {}
        (mapcat
         (fn [[k grp]]
           (let [sgrp (sort-by :node/id grp)
                 tot (count sgrp)
                 anchor (get cluster-anchors k [380.0 190.0])]
             (map-indexed
              (fn [i n] [(:node/id n) (init-cluster-pos i tot anchor)])
              sgrp)))
         (group-by :node/kind nodes))))

(defn repulse-step
  "Compute deterministic pairwise repulsion force on node id at pos."
  [nid [x y] coords]
  (reduce-kv
   (fn [[fx fy] oid [ox oy]]
     (if (= nid oid)
       [fx fy]
       (let [dx (- x ox) dy (- y oy)
             d (Math/sqrt (max (+ (* dx dx) (* dy dy)) 1.0))]
         (if (< d 46.0)
           (let [push (/ (* 0.45 (- 46.0 d)) d)]
             [(+ fx (* dx push)) (+ fy (* dy push))])
           [fx fy]))))
   [0.0 0.0] coords))

(defn relax-step
  "Apply one repulsion and anchor-pull step over coords map."
  [anchors coords]
  (into {}
        (map (fn [[nid [x y]]]
               (let [[rx ry] (repulse-step nid [x y] coords)
                     [ax ay] (get anchors nid [380.0 190.0])]
                 [nid [(clamp (+ x rx (* 0.08 (- ax x))) 42.0 718.0)
                       (clamp (+ y ry (* 0.08 (- ay y))) 38.0 342.0)]]))
             coords)))

(defn relax-coords
  "Run deterministic repulsion + anchor pull iterations over coords map."
  [nodes coords]
  (let [anchors (into {} (map (fn [n]
                                [(:node/id n)
                                 (get cluster-anchors (:node/kind n)
                                      [380.0 190.0])])
                              nodes))]
    (nth (iterate #(relax-step anchors %) coords) 12)))

(defn radial-ring-coords
  "Place one concentric ring of nodes evenly around (380, 190)."
  [ring-idx grp]
  (let [sgrp (sort-by :node/id grp)
        cnt (count sgrp)
        rx (* ring-idx 98.0) ry (* ring-idx 48.0)]
    (map-indexed
     (fn [i n]
       (let [ang (if (zero? ring-idx)
                   0.0 (+ (* 0.4 ring-idx) (/ (* 2.0 Math/PI i) (max cnt 1))))
             rf (if (and (zero? ring-idx) (> cnt 1)) 24.0 1.0)
             x (+ 380.0 (* (if (zero? ring-idx) rf rx) (Math/cos ang)))
             y (+ 190.0 (* (if (zero? ring-idx) rf ry) (Math/sin ang)))]
         [(:node/id n) [(clamp x 42.0 718.0) (clamp y 38.0 342.0)]]))
     sgrp)))

(defn layout-coords
  "Compute deterministic {node-id [x y]} map for :clustered or :radial."
  [nodes layout]
  (if (= :radial layout)
    (into {}
          (mapcat (fn [[idx kset]]
                    (radial-ring-coords
                     idx (filter #(contains? kset (:node/kind %)) nodes)))
                  (map-indexed vector radial-rings)))
    (relax-coords nodes (init-clustered-coords nodes))))

(defn apply-node-coords
  "Attach :node/x and :node/y from coords map onto sorted nodes."
  [nodes coords]
  (->> nodes
       (mapv (fn [n]
               (let [[x y] (get coords (:node/id n) [380.0 190.0])]
                 (assoc n :node/x (double x) :node/y (double y)))))
       (sort-by :node/id) vec))

(defn attach-edge-coords
  "Attach endpoint coordinates and :edge/highlighted? onto edges."
  [edges node-map sel-str]
  (mapv (fn [e]
          (let [a (get node-map (:edge/from e))
                b (get node-map (:edge/to e))]
            (assoc e :edge/x1 (double (:node/x a)) :edge/y1 (double (:node/y a))
                   :edge/x2 (double (:node/x b)) :edge/y2 (double (:node/y b))
                   :edge/highlighted?
                   (boolean (and sel-str (or (= sel-str (:edge/from e))
                                             (= sel-str (:edge/to e))))))))
        edges))

(defn filter-visible-edges
  "Keep only edges whose both endpoints are in vis-nodes."
  [edges vis-nodes]
  (let [vis-ids (set (map :node/id vis-nodes))]
    (filterv #(and (contains? vis-ids (:edge/from %))
                   (contains? vis-ids (:edge/to %)))
             edges)))

(def ^:private uuid-re
  (re-pattern
   (str "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
        "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")))

(def ^:private uuid-attrs
  #{:item/uuid :snapshot/id :snapshot/parent})

(def ^:private kw-attrs
  #{:item/type :org/type :history/type :document/type
    :theme :layout :title-order})

(def ^:private kw-set-attrs
  #{:item/tags :tags-any :tags-all :include-types :exclude-types})
(def ^:private uuid-set-attrs #{:cv/include :cv/exclude})
(def ^:private kw-vec-attrs #{:cv/section-order})
(def ^:private single-ref-attrs #{:history/organization :cv/person})
(def ^:private many-ref-attrs
  #{:project/skills :history/highlights :cv/history :cv/skills :cv/projects
    :cv/documents :cv/hobbies})
(def ^:private many-card-attrs
  (set/union many-ref-attrs #{:item/tags :person/links :document/authors}))
(def ^:private all-ref-attrs (set/union single-ref-attrs many-ref-attrs))

(defn try-parse-uuid
  "Parse UUID from UUID value or canonical string; return nil otherwise."
  [v]
  (let [s (when (string? v) (str/trim v))]
    (cond
      (uuid? v) v
      (and s (re-matches uuid-re s)) #?(:clj (java.util.UUID/fromString s)
                                        :cljs (uuid s))
      :else nil)))

(defn- kw-key [k] (if (keyword? k) k (keyword (str k))))
(defn- restore-kw-coll [v] (map #(if (string? %) (keyword %) %) v))
(defn- restore-uuid-coll [v] (map #(or (try-parse-uuid %) %) v))

(declare restore-json-map)

(defn- restore-ref-item
  "Coerce JSON ref entry back into :db/id map, UUID, or lookup-ref."
  [x]
  (cond
    (uuid? x) x
    (string? x) (or (try-parse-uuid x) x)
    (map? x) (restore-json-map x nil)
    (and (vector? x) (= 2 (count x)) (#{"item/uuid" :item/uuid} (first x)))
    [:item/uuid (or (try-parse-uuid (second x)) (second x))]
    :else x))

(defn- restore-overrides
  [v]
  (into {} (map (fn [[ok ov]]
                  [(or (try-parse-uuid ok) (kw-key ok))
                   (if (map? ov) (restore-json-map ov nil) ov)]))
        v))

(defn- restore-order-map
  [v]
  (into {} (map (fn [[ok ov]]
                  [(kw-key ok)
                   (if (sequential? ov) (mapv #(or (try-parse-uuid %) %) ov)
                       ov)]))
        v))

(defn- restore-by-old
  "Fallback JSON value coercion guided by old-v type."
  [v old-v]
  (cond
    (and (map? v) (map? old-v)) (restore-json-map v old-v)
    (map? v) (restore-json-map v nil)
    (and (keyword? old-v) (string? v)) (keyword v)
    (and (uuid? old-v) (string? v)) (or (try-parse-uuid v) v)
    (and (set? old-v) (sequential? v))
    (set (if (every? keyword? old-v) (restore-kw-coll v) v))
    :else v))

(defn- restore-json-val
  "Restore Clojure types (UUID, keyword, set, ref) for key k from JSON."
  [k v old-v]
  (cond
    (nil? v) nil
    (contains? uuid-attrs k) (or (try-parse-uuid v) v)
    (and (= :cv/id k) (string? v)) (or (try-parse-uuid v) (keyword v))
    (and (contains? kw-attrs k) (string? v)) (keyword v)
    (and (contains? kw-set-attrs k) (sequential? v)) (set (restore-kw-coll v))
    (and (contains? uuid-set-attrs k) (sequential? v))
    (set (restore-uuid-coll v))
    (and (contains? kw-vec-attrs k) (sequential? v)) (vec (restore-kw-coll v))
    (contains? single-ref-attrs k) (restore-ref-item v)
    (and (contains? many-ref-attrs k) (sequential? v))
    (mapv restore-ref-item v)
    (and (= :cv/overrides k) (map? v)) (restore-overrides v)
    (and (= :cv/order k) (map? v)) (restore-order-map v)
    :else (restore-by-old v old-v)))

(defn restore-json-map
  "Recursively restore keyword keys and Clojure values from parsed JSON map."
  [m old-m]
  (reduce-kv (fn [acc k v]
               (let [kk (kw-key k)]
                 (assoc acc kk (restore-json-val kk v (get old-m kk)))))
             {}
             m))

(defn restore-identity
  "Ensure :item/uuid and :cv/id are preserved/coerced relative to old-entity."
  [parsed old-entity]
  (let [base (dissoc parsed :db/id)
        uid (or (try-parse-uuid (:item/uuid base))
                (:item/uuid old-entity))
        cid (or (:cv/id base) (:cv/id old-entity))]
    (cond-> base
      uid (assoc :item/uuid uid)
      cid (assoc :cv/id cid))))

(defn- valid-ref-val?
  [v]
  (or (uuid? v) (int? (:db/id v)) (uuid? (:item/uuid v))
      (and (vector? v) (= :item/uuid (first v)) (uuid? (second v)))
      (and (map? v) (boolean (or (:org/name v) (:person/name v)
                                 (:skill/name v) (:highlight/text v)
                                 (empty? v))))))

(defn- valid-many-ref-item?
  [k v]
  (if (= :history/highlights k)
    (and (valid-ref-val? v) (not (and (map? v) (empty? v))))
    (or (valid-ref-val? v) (string? v))))

(defn- check-ref-attrs
  "Return error diagnostic maps for invalid ref attributes on entity."
  [entity]
  (concat
   (for [k single-ref-attrs
         :let [v (get entity k)]
         :when (and (some? v) (not (valid-ref-val? v)))]
     {:diag/severity :error :diag/message (str k ": invalid ref value")})
   (for [k many-ref-attrs
         :let [vs (get entity k)]
         :when (and (some? vs)
                    (not (and (sequential? vs)
                              (every? #(valid-many-ref-item? k %) vs))))]
     {:diag/severity :error :diag/message (str k ": invalid ref list")})))

(def ^:private dummy-uuid
  (try-parse-uuid "00000000-0000-0000-0000-000000000001"))

(defn- malli-ready-highlight
  [v]
  (cond
    (and (map? v) (contains? v :highlight/text)) (dissoc v :db/id)
    (and (map? v) (or (int? (:db/id v)) (uuid? (:item/uuid v))))
    (-> (dissoc v :db/id) (assoc :highlight/text "ref"))
    :else {:item/uuid (if (uuid? v) v dummy-uuid) :highlight/text "ref"}))

(defn- malli-ready-entity
  "Replace DataScript ref maps/lookup-refs with dummy UUID for Malli check."
  [entity]
  (reduce (fn [acc k]
            (let [v (get acc k)]
              (cond
                (nil? v) acc
                (contains? single-ref-attrs k)
                (assoc acc k (if (or (uuid? v) (:org/name v) (:person/name v))
                               v dummy-uuid))
                (= :history/highlights k)
                (cond-> acc
                  (sequential? v) (assoc k (mapv malli-ready-highlight v)))
                (sequential? v)
                (assoc acc k (mapv #(if (or (uuid? %) (string? %))
                                      % dummy-uuid)
                                   v))
                :else acc)))
          entity all-ref-attrs))

(defn- schema-for-kind
  [kind]
  (case kind
    :person schema/Person :org schema/Organization
    (:work :education :volunteer) schema/HistoryItem
    :skill schema/Skill :project schema/Project :document schema/Document
    :hobby schema/Hobby :cv/config schema/CVConfig [:map [:item/uuid :uuid]]))

(defn- collect-entity-errors
  [kind entity]
  (let [ref-errs (vec (check-ref-attrs entity))
        m-errs (schema/explain-human (schema-for-kind kind)
                                     (malli-ready-entity entity))]
    (into ref-errs
          (map (fn [[k msgs]] {:diag/severity :error
                               :diag/message (str k ": " (pr-str msgs))}))
          m-errs)))

(defn validate-entity-with-kind
  "Validate entity map against Malli schema for kind and ref integrity."
  [kind entity]
  (cond
    (not (map? entity))
    {:ok? false :errors [{:diag/severity :error
                          :diag/message "Expected a map or JSON object."}]}
    (not (or (:item/uuid entity) (:cv/id entity)))
    {:ok? false :errors [{:diag/severity :error
                          :diag/message "Missing :item/uuid or :cv/id."}]}
    :else
    (let [errs (collect-entity-errors kind entity)]
      (if (seq errs)
        {:ok? false :errors errs}
        {:ok? true :entity entity :errors []}))))

(defn entity-lookup-ref
  "Return DataScript lookup ref for an entity map, or nil."
  [e]
  (cond
    (:item/uuid e) [:item/uuid (:item/uuid e)]
    (:cv/id e) [:cv/id (:cv/id e)]
    (:db/id e) (:db/id e)
    :else nil))

(defn- ref-datom-val
  "Normalize ref value to DataScript datom value (id or lookup-ref)."
  [k v]
  (cond
    (not (contains? all-ref-attrs k)) v
    (= :history/highlights k)
    (cond (map? v) (dissoc v :db/id) (uuid? v) [:item/uuid v] :else v)
    (map? v) (or (:db/id v) (when-let [u (:item/uuid v)] [:item/uuid u]) v)
    (uuid? v) [:item/uuid v]
    (and (string? v) (= :project/skills k)) [:skill/name v]
    :else v))

(defn- highlight-ref
  [v]
  (cond
    (and (map? v) (uuid? (:item/uuid v))) [:item/uuid (:item/uuid v)]
    (and (map? v) (int? (:db/id v))) (:db/id v)
    (uuid? v) [:item/uuid v]
    (and (vector? v) (= :item/uuid (first v))) v
    :else nil))

(defn- highlights-attr-tx
  [lref old-v new-v]
  (let [os (mapv #(ref-datom-val :history/highlights %) old-v)
        ns (mapv #(ref-datom-val :history/highlights %) new-v)]
    (if (= (set os) (set ns))
      []
      (let [new-refs (set (keep highlight-ref new-v))
            rems (keep #(when-let [r (highlight-ref %)]
                          (when-not (contains? new-refs r)
                            [:db.fn/retractEntity r]))
                       old-v)
            adds (remove (set os) ns)
            m-adds (filterv map? adds)
            r-adds (mapv #(vector :db/add lref :history/highlights %)
                         (remove map? adds))]
        (cond-> (vec rems)
          (seq m-adds) (conj {:db/id lref :history/highlights m-adds})
          (seq r-adds) (into r-adds))))))

(defn- many-attr-tx
  [lref k old-v new-v]
  (let [norm #(ref-datom-val k %)
        os (set (map norm (when (coll? old-v) old-v)))
        ns (set (map norm (when (coll? new-v) new-v)))
        rems (map (fn [v] [:db/retract lref k v])
                  (sort-by str (set/difference os ns)))
        adds (map (fn [v] [:db/add lref k v])
                  (sort-by str (set/difference ns os)))]
    (concat rems adds)))

(defn- one-attr-tx
  [lref k old-v new-v]
  (let [ov (when (some? old-v) (ref-datom-val k old-v))
        nv (when (some? new-v) (ref-datom-val k new-v))]
    (cond
      (and (some? ov) (nil? nv)) [[:db/retract lref k ov]]
      (and (some? nv) (not= ov nv)) [[:db/add lref k nv]]
      :else [])))

(defn build-entity-update-tx
  "Generate DataScript retract+add tx datoms updating old-entity->new-entity."
  [old-entity new-entity]
  (if-let [lref (or (entity-lookup-ref old-entity)
                    (entity-lookup-ref new-entity))]
    (let [oc (dissoc old-entity :db/id) nc (dissoc new-entity :db/id)
          id-k (when (vector? lref) (first lref))
          ks (sort-by str (distinct (concat (keys oc) (keys nc))))]
      (vec (mapcat (fn [k]
                     (let [ov (get oc k) nv (get nc k)]
                       (cond
                         (and (= k id-k) (= ov nv)) []
                         (= :history/highlights k)
                         (highlights-attr-tx lref ov nv)
                         (contains? many-card-attrs k)
                         (many-attr-tx lref k ov nv)
                         :else (one-attr-tx lref k ov nv))))
                   ks)))
    []))

(defn retract-target-ref
  "Resolve entity map, UUID, keyword, or id string to a DataScript ref."
  [target]
  (cond
    (map? target) (entity-lookup-ref target)
    (uuid? target) [:item/uuid target]
    (keyword? target) [:cv/id target]
    (string? target)
    (let [s (str/trim target)]
      (when-not (str/blank? s)
        (if-let [u (try-parse-uuid s)]
          [:item/uuid u]
          [:cv/id (keyword (if (str/starts-with? s ":") (subs s 1) s))])))
    :else nil))

(defn- cfg-clean-tx
  [cfg uid]
  (let [lref (entity-lookup-ref cfg)
        inc-s (:cv/include cfg)
        exc-s (:cv/exclude cfg)]
    (when lref
      (cond-> []
        (and (set? inc-s) (contains? inc-s uid))
        (conj [:db/add lref :cv/include (disj inc-s uid)])
        (and (set? exc-s) (contains? exc-s uid))
        (conj [:db/add lref :cv/exclude (disj exc-s uid)])))))

(defn build-retract-tx
  "Build DataScript retractEntity tx cleaning up entity and CVConfig refs."
  ([target] (build-retract-tx target nil))
  ([target cv-configs]
   (if-let [lref (retract-target-ref target)]
     (let [uid (when (and (vector? lref) (= :item/uuid (first lref)))
                 (second lref))
           cleanups (when uid
                      (mapcat #(cfg-clean-tx % uid) cv-configs))]
       (into [[:db.fn/retractEntity lref]] cleanups))
     [])))
