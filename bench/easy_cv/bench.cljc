(ns easy-cv.bench
  "Benchmark suite reporting p50/p95/p99 for db, solve-cv, HoneySQL, render,
   Transit round-trip, and SQL JSON export."
  (:require [cognitect.transit :as t]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as gen]
            [easy-cv.core.honeysql :as hsql]
            [easy-cv.core.render :as render]
            [easy-cv.core.solver :as solver]))

(defn- now-ms
  []
  #?(:clj (/ (double (System/nanoTime)) 1e6)
     :cljs (if (and (exists? js/performance) (.-now js/performance))
             (.now js/performance)
             (js/Date.now))))

(defn- percentile
  [sorted-vals p]
  (let [n (count sorted-vals)]
    (if (zero? n)
      0.0
      (nth sorted-vals (min (dec n) (int (* p n)))))))

(defn- summarize-timings
  [label timings]
  (let [ordered (vec (sort timings))]
    {:bench/label label
     :bench/runs (count ordered)
     :bench/p50 (percentile ordered 0.50)
     :bench/p95 (percentile ordered 0.95)
     :bench/p99 (percentile ordered 0.99)}))

(defn- clone-fact-batch
  [base-facts batch-idx]
  (let [non-person (remove #(or (contains? % :person/email)
                                (contains? % :cv/id))
                           base-facts)]
    (map-indexed
     (fn [idx f]
       (cond-> (assoc f :item/uuid (random-uuid))
         (:skill/name f)
         (assoc :skill/name (str (:skill/name f) "-" batch-idx "-" idx))
         (:document/citekey f)
         (assoc :document/citekey
                (str (:document/citekey f) "-" batch-idx "-" idx))))
     non-person)))

(defn build-scaled-archive
  "Builds tx-data with at least target-count facts plus person and CVConfig."
  [target-count]
  (let [base (gen/generate-archive :senior {:seed 101 :size 20})
        person (:archive/person base)
        cfg (first (:archive/configs base))
        seed-tx (:archive/tx-data base)]
    (loop [acc (vec seed-tx)
           batch 0]
      (if (>= (count acc) target-count)
        {:bench/tx-data (vec (take target-count acc))
         :bench/cv-id (:cv/id cfg)
         :bench/person person
         :bench/cfg cfg}
        (recur (into acc (clone-fact-batch seed-tx batch))
               (inc batch))))))

(defn bench-solve-scale
  "Measures db creation and solve-cv p50/p95/p99 for target-count facts."
  ([target-count] (bench-solve-scale target-count 15))
  ([target-count iters]
   (let [{:bench/keys [tx-data cv-id person cfg]}
         (build-scaled-archive target-count)
         full-tx (vec (distinct (concat [person cfg] tx-data)))
         dval (db/create-db full-tx)
         timings (mapv (fn [_]
                         (let [t0 (now-ms)]
                           (solver/solve-cv dval cv-id)
                           (- (now-ms) t0)))
                       (range iters))]
     (assoc (summarize-timings (str "solve-" target-count) timings)
            :bench/fact-count target-count))))

(defn- make-fact-row
  [idx]
  {:fact/uuid (str "u-" idx)
   :fact/entity-type :history
   :fact/attrs-transit "{}"
   :fact/updated-at idx
   :fact/archived 0})

(defn bench-honeysql-batch
  "Measures HoneySQL batch query generation p50/p95/p99 for n facts."
  ([n-facts] (bench-honeysql-batch n-facts 15))
  ([n-facts iters]
   (let [rows (mapv make-fact-row (range n-facts))
         timings (mapv (fn [_]
                         (let [t0 (now-ms)]
                           (mapv hsql/upsert-fact-query rows)
                           (- (now-ms) t0)))
                       (range iters))]
     (summarize-timings (str "honeysql-" n-facts) timings))))

(defn- transit-encode
  "Encodes data to a Transit JSON string. Handles CLJ/CLJS API differences."
  [data]
  #?(:clj (let [out (java.io.ByteArrayOutputStream.)
                writer (t/writer out :json)]
            (t/write writer data)
            (.toString out "UTF-8"))
     :cljs (t/write (t/writer :json) data)))

(defn- transit-decode
  "Decodes a Transit JSON string back to data. Handles CLJ/CLJS API differences."
  [s]
  #?(:clj (let [in (java.io.ByteArrayInputStream. (.getBytes s "UTF-8"))
                reader (t/reader in :json)]
            (t/read reader))
     :cljs (t/read (t/reader :json) s)))

(defn bench-transit-roundtrip
  "Measures Transit encode+decode round-trip p50/p95/p99 for n facts.
   Exercises the worker bus serialization path (Suite C)."
  ([n-facts] (bench-transit-roundtrip n-facts 15))
  ([n-facts iters]
   (let [facts (mapv (fn [idx]
                       {:item/uuid (str "uuid-" idx)
                        :history/org {:org/name (str "Org-" idx)}
                        :history/role (str "Role-" idx)
                        :history/start {:date/year (+ 2000 (mod idx 20))}
                        :history/tags #{(keyword (str "tag-" (mod idx 10)))}})
                     (range n-facts))
         ;; Correctness check outside timing loop
         encoded (transit-encode facts)
         decoded (transit-decode encoded)
         _ (assert (= (count facts) (count decoded)))
         timings (mapv (fn [_]
                         (let [t0 (now-ms)]
                           (transit-decode (transit-encode facts))
                           (- (now-ms) t0)))
                       (range iters))
         summary (summarize-timings (str "transit-roundtrip-" n-facts) timings)]
     (assoc summary
            :bench/fact-count n-facts
            :bench/sla-ms 50.0
            :bench/sla-pass? (< (:bench/p95 summary) 50.0)))))

(defn bench-sql-json-dump
  "Measures SQL tables JSON export map construction p50/p95/p99 for n rows.
   Exercises hsql/sql-tables->json-map and hsql/db->sql-export (Suite C)."
  ([n-rows] (bench-sql-json-dump n-rows 15))
  ([n-rows iters]
   (let [fact-rows (mapv (fn [idx]
                           {:uuid (str "u-" idx)
                            :entity_type "history"
                            :attrs_transit "{}"
                            :updated_at idx
                            :archived 0})
                         (range n-rows))
         cv-rows (mapv (fn [idx]
                         {:uuid (str "cv-" idx)
                          :title (str "CV " idx)
                          :config_transit "{}"
                          :updated_at idx})
                       (range 5))
         snap-rows (mapv (fn [idx]
                           {:id (str "snap-" idx)
                            :parent_id nil
                            :label (str "Snapshot " idx)
                            :schema_version 1
                            :db_transit "{}"
                            :created_at idx})
                         (range 3))
         exported-at "2025-01-01T00:00:00Z"
         tables {:facts fact-rows :cv_configs cv-rows :snapshots snap-rows}
         ;; Correctness check outside timing loop (Malli validation is slow)
         _ (assert (hsql/valid-export? (hsql/sql-tables->json-map tables exported-at)))
         timings (mapv (fn [_]
                         (let [t0 (now-ms)]
                           (hsql/sql-tables->json-map tables exported-at)
                           (- (now-ms) t0)))
                       (range iters))
         summary (summarize-timings (str "sql-json-dump-" n-rows) timings)]
     (assoc summary
            :bench/row-count n-rows
            :bench/sla-ms 50.0
            :bench/sla-pass? (< (:bench/p95 summary) 50.0)))))

(def render-formats
  "Target formats benchmarked for live 60fps preview SLA (<10ms p95)."
  [:html :latex :markdown :json-ld])

(defn bench-render-format
  "Measures render-cv p50/p95/p99 for a solved CanonicalCV and format."
  ([canonical fmt] (bench-render-format canonical fmt 15))
  ([canonical fmt iters]
   (render/render-cv fmt canonical {})
   (let [timings (mapv (fn [_]
                         (let [t0 (now-ms)]
                           (render/render-cv fmt canonical {})
                           (- (now-ms) t0)))
                       (range iters))
         summary (summarize-timings (str "render-" (name fmt)) timings)]
     (assoc summary
            :bench/format fmt
            :bench/sla-ms 10.0
            :bench/sla-pass? (< (:bench/p95 summary) 10.0)))))

(defn bench-render-suite
  "Measures all render-cv formats against a solved senior CanonicalCV."
  ([] (bench-render-suite 15))
  ([iters]
   (let [{:bench/keys [tx-data cv-id person cfg]}
         (build-scaled-archive 100)
         full-tx (vec (distinct (concat [person cfg] tx-data)))
         dval (db/create-db full-tx)
         canonical (solver/solve-cv dval cv-id)]
     (mapv #(bench-render-format canonical % iters) render-formats))))

(defn run-suite
  "Runs all benchmark suites: solver, HoneySQL, render, Transit, SQL JSON dump."
  ([] (run-suite 15))
  ([iters]
   {:bench/solve [(bench-solve-scale 50 iters)
                  (bench-solve-scale 200 iters)
                  (bench-solve-scale 500 iters)]
    :bench/honeysql (bench-honeysql-batch 1000 iters)
    :bench/render (bench-render-suite iters)
    :bench/worker-io [(bench-transit-roundtrip 1000 iters)
                      (bench-sql-json-dump 1000 iters)]}))

(defn- format-ms
  [v]
  #?(:clj (format "%.3f" (double v))
     :cljs (.toFixed (double v) 3)))

(defn format-markdown
  "Formats benchmark results as a GitHub Step Summary Markdown table."
  [results]
  (let [rows (atom [])]
    (doseq [s (:bench/solve results)]
      (swap! rows conj
             [(str "solve-" (:bench/fact-count s))
              (format-ms (:bench/p50 s))
              (format-ms (:bench/p95 s))
              (format-ms (:bench/p99 s))
              (if (:bench/sla-pass? s) "✅" "❌")]))
    (let [h (:bench/honeysql results)]
      (swap! rows conj
             [(:bench/label h)
              (format-ms (:bench/p50 h))
              (format-ms (:bench/p95 h))
              (format-ms (:bench/p99 h))
              "—"]))
    (doseq [r (:bench/render results)]
      (swap! rows conj
             [(:bench/label r)
              (format-ms (:bench/p50 r))
              (format-ms (:bench/p95 r))
              (format-ms (:bench/p99 r))
              (if (:bench/sla-pass? r) "✅" "❌")]))
    (doseq [w (:bench/worker-io results)]
      (swap! rows conj
             [(:bench/label w)
              (format-ms (:bench/p50 w))
              (format-ms (:bench/p95 w))
              (format-ms (:bench/p99 w))
              (if (:bench/sla-pass? w) "✅" "❌")]))
    (str "### Benchmark Results (p50/p95/p99 in ms)\n\n"
         "| Benchmark | p50 | p95 | p99 | SLA |\n"
         "|-----------|-----|-----|-----|-----|\n"
         (apply str (map (fn [[label p50 p95 p99 sla]]
                           (str "| " label " | " p50 " | " p95 " | " p99 " | " sla " |\n"))
                         @rows)))))

(defn -main
  "CLI entrypoint. Pass 'md' as first arg for Markdown, else prints EDN."
  [& [fmt]]
  (let [results (run-suite 15)]
    (if (= "md" fmt)
      (println (format-markdown results))
      (println (pr-str results)))))
