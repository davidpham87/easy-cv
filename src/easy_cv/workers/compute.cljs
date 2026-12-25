(ns easy-cv.workers.compute
  "Compute Web Worker offloading archive generation, solving, and bench."
  (:require [cljs-worker.server :as ws]
            [easy-cv.core.db :as db]
            [easy-cv.core.generators :as gen]
            [easy-cv.core.solver :as solver]
            [easy-cv.utils.worker :as worker]))

(defn- now-ms
  []
  (if (and (exists? js/performance) (.-now js/performance))
    (.now js/performance)
    (js/Date.now)))

(defn- percentile
  [sorted-vals p]
  (let [n (count sorted-vals)]
    (if (zero? n)
      0.0
      (nth sorted-vals (min (dec n) (int (* p n)))))))

(defn- run-bench-op
  [{:bench/keys [tier fact-iters] :or {tier :junior fact-iters 20}} cancelled?]
  (let [archive (gen/generate-archive tier {:seed 42 :size 20})
        dval    (db/create-db (:archive/tx-data archive))
        cv-id   (:cv/id (first (:archive/configs archive)))
        timings (reduce (fn [acc _]
                          (if (and cancelled? (cancelled?))
                            (reduced acc)
                            (let [t0 (now-ms)]
                              (solver/solve-cv dval cv-id)
                              (conj acc (- (now-ms) t0)))))
                        []
                        (range fact-iters))
        ordered (vec (sort timings))]
    {:bench/iters (count ordered)
     :bench/p50   (percentile ordered 0.50)
     :bench/p95   (percentile ordered 0.95)
     :bench/p99   (percentile ordered 0.99)}))

(def ^:private op-table
  {:compute/generate-archive
   (fn [{:compute/keys [tier seed size] :or {tier :student seed 42 size 20}} _]
     (gen/generate-archive tier {:seed seed :size size}))
   :compute/solve-all
   (fn [{:compute/keys [facts]} _]
     {:compute/cvs (solver/solve-all (db/create-db facts))})
   :compute/run-bench
   (fn [payload ctx]
     (run-bench-op payload (:cancelled? ctx)))})

(defn ^:export init
  "Initializes the compute Web Worker via cljs-worker.server."
  []
  (ws/serve-worker!
   {:ops      op-table
    :codec    worker/transit-codec
    :ready-op :compute/ready
    :init     (fn [] {:worker/kind :compute})}))
