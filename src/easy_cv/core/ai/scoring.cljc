(ns easy-cv.core.ai.scoring
  "Pure .cljc Decision Model integration (MediaPipe DecisionMaker /
   EmbeddingGemma 2) and offline TF-IDF + tag overlap relevance scorer."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [easy-cv.core.ai.catalog :as catalog]
            [easy-cv.core.ai.tools :as tools]
            [easy-cv.core.schema :as schema]))

;; ---------------------------------------------------------------------------
;; Portable Math & Tokenization Helpers
;; ---------------------------------------------------------------------------

(defn- math-log
  [x]
  #?(:clj (Math/log (double x))
     :cljs (js/Math.log x)))

(defn- math-sqrt
  [x]
  #?(:clj (Math/sqrt (double x))
     :cljs (js/Math.sqrt x)))

(defn- round4
  [x]
  (let [v (double (or x 0.0))]
    (/ #?(:clj (double (Math/round (* v 10000.0)))
          :cljs (js/Math.round (* v 10000.0)))
       10000.0)))

(defn- clamp01
  [x]
  (let [v (double (or x 0.0))]
    (cond
      (< v 0.0) 0.0
      (> v 1.0) 1.0
      :else v)))

(def ^:private stop-words
  #{"a" "an" "and" "are" "as" "at" "be" "by" "for" "from" "has" "have"
    "in" "is" "it" "of" "on" "or" "that" "the" "this" "to" "was" "were"
    "will" "with" "you" "your" "we" "our" "their" "they" "who" "what"
    "when" "where" "which" "can" "must" "should" "may" "into" "about"
    "over" "under" "such" "than" "then" "also" "using" "used" "use"
    "strong" "experience" "years" "year" "role" "team" "work" "working"})

(defn- tokenize
  "Tokenize text into normalized lowercase technical/domain terms."
  [s]
  (if (or (nil? s) (str/blank? (str s)))
    []
    (->> (re-seq #"[a-z0-9][a-z0-9+#._/-]*" (str/lower-case (str s)))
         (map #(str/replace % #"^[._/-]+|[._/-]+$" ""))
         (remove #(or (< (count %) 2)
                      (contains? stop-words %)))
         vec)))

;; ---------------------------------------------------------------------------
;; Fact Decision-Text Formatting
;; ---------------------------------------------------------------------------

(defn- history->decision-parts
  [fact]
  (let [org (:history/organization fact)
        org-name (when (map? org) (:org/name org))
        hl-text (str/join "; " (schema/visible-highlights fact))]
    [(str (some-> (:history/type fact) name str/capitalize) ": " (:history/title fact))
     (when org-name (str "at " org-name))
     (:history/subtitle fact)
     (when (:history/start-date fact)
       (str (:history/start-date fact) " to " (or (:history/end-date fact) "Present")))
     (:history/description fact)
     (when-not (str/blank? hl-text) (str "Highlights: " hl-text))]))

(defn- project->decision-parts
  [fact]
  [(str "Project: " (:project/name fact))
   (:project/description fact)
   (when (seq (:project/skills fact))
     (str "Skills: "
          (str/join ", "
                    (keep #(cond
                             (map? %) (:skill/name %)
                             (string? %) %
                             :else nil)
                          (:project/skills fact)))))])

(def ^:private decision-parts-by-kind
  {:person
   (fn [f] [(str "Person: " (:person/name f))
            (:person/email f) (:person/location f) (:person/summary f)])
   :organization
   (fn [f] [(str "Organization: " (:org/name f))
            (some-> (:org/type f) name) (:org/location f)])
   :history history->decision-parts
   :skill
   (fn [f] [(str "Skill: " (:skill/name f))
            (when (:skill/category f) (str "Category: " (:skill/category f)))
            (when (:skill/level f) (str "Level: " (:skill/level f)))
            (:skill/description f)])
   :project project->decision-parts
   :document
   (fn [f] [(str (some-> (:document/type f) name str/capitalize) ": " (:document/name f))
            (:document/venue f) (:document/date f)
            (when (seq (:document/authors f))
              (str "Authors: " (str/join ", " (:document/authors f))))])
   :hobby
   (fn [f] [(str "Hobby: " (:hobby/name f)) (:hobby/description f)])})

(defn fact->decision-text
  "Build a concise text summary of any fact for MediaPipe DecisionMaker or
   EmbeddingGemma 2 evaluation."
  [fact]
  (let [parts-fn (get decision-parts-by-kind (catalog/fact-kind fact)
                      #(vector (catalog/fact-label %)))
        tags (when (seq (:item/tags fact))
               (str "Tags: " (str/join ", " (map name (:item/tags fact)))))]
    (->> (conj (vec (parts-fn fact)) tags)
         (remove #(or (nil? %) (str/blank? (str %))))
         (str/join " | "))))

(defn build-decision-questions
  "Build MediaPipe DecisionMaker boolean relevance question payloads for every
   non-person candidate fact against a job offer."
  ([facts job-offer] (build-decision-questions facts job-offer {}))
  ([facts job-offer {:keys [question]}]
   (let [q (or question "Is this candidate background fact relevant to the job offer?")]
     (->> facts
          (remove #(or (catalog/person-fact? %) (catalog/cv-config-fact? %)))
          (filter :item/uuid)
          (mapv (fn [f]
                  {:item/uuid (:item/uuid f)
                   :uuid (str (:item/uuid f))
                   :fact/kind (catalog/fact-kind f)
                   :fact/label (catalog/fact-label f)
                   :text (fact->decision-text f)
                   :question q
                   :job-offer (str (or job-offer ""))}))))))

;; ---------------------------------------------------------------------------
;; TF-IDF & Relevance Scoring
;; ---------------------------------------------------------------------------

(defn- term-freqs
  [tokens]
  (if (empty? tokens)
    {}
    (let [total (double (count tokens))]
      (reduce-kv (fn [acc k cnt] (assoc acc k (/ (double cnt) total)))
                 {}
                 (frequencies tokens)))))

(defn- build-idf
  [token-seqs]
  (let [n-docs (double (max 1 (count token-seqs)))
        df (reduce (fn [acc toks]
                     (reduce (fn [m t] (update m t (fnil inc 0)))
                             acc
                             (set toks)))
                   {}
                   token-seqs)]
    (reduce-kv (fn [acc t freq]
                 (assoc acc t (+ 1.0 (math-log (/ (+ n-docs 1.0)
                                                  (+ (double freq) 1.0))))))
               {}
               df)))

(defn- tfidf-cosine
  [tf-a tf-b idf]
  (if (or (empty? tf-a) (empty? tf-b))
    0.0
    (let [dot (reduce-kv (fn [sum term wa]
                           (if-let [wb (get tf-b term)]
                             (let [w (get idf term 1.0)]
                               (+ sum (* wa w wb w)))
                             sum))
                         0.0
                         tf-a)
          norm (fn [tf]
                 (math-sqrt
                  (reduce-kv (fn [sum term wv]
                               (let [w (* wv (get idf term 1.0))]
                                 (+ sum (* w w))))
                             0.0
                             tf)))
          denom (* (norm tf-a) (norm tf-b))]
      (if (pos? denom)
        (clamp01 (/ dot denom))
        0.0))))

(defn- sort-and-cap-ranked
  "Sort scored fact entries (mandatory :person first, then descending score)
   and optionally cap the number of selected non-mandatory items."
  [items max-items]
  (let [sorted (vec (sort-by (fn [item]
                               [(if (:mandatory? item) 0 1)
                                (- (:score item))
                                (str/lower-case (str (:fact/label item)))
                                (str (:item/uuid item))])
                             items))]
    (if (and (pos-int? max-items) (seq sorted))
      (let [kept-opt-ids (->> sorted
                              (remove :mandatory?)
                              (filter :selected?)
                              (take max-items)
                              (map :item/uuid)
                              set)]
        (mapv (fn [item]
                (if (:mandatory? item)
                  item
                  (assoc item :selected? (contains? kept-opt-ids (:item/uuid item)))))
              sorted))
      sorted)))

(defn- score-single-fact
  [f {:keys [job-token-set job-tf fact-token-map idf threshold]}]
  (let [uid (:item/uuid f)
        label (catalog/fact-label f)]
    (if (catalog/person-fact? f)
      {:item/uuid uid
       :fact/kind :person
       :fact/label label
       :score 1.0
       :mandatory? true
       :selected? true
       :matched-terms []}
      (let [f-tokens (get fact-token-map uid [])
            tag-tokens (into #{} (mapcat (comp tokenize name)) (:item/tags f))
            matched-text (set/intersection job-token-set (set f-tokens))
            matched-tags (set/intersection job-token-set tag-tokens)
            matched (vec (sort (set/union matched-text matched-tags)))
            cos (tfidf-cosine job-tf (term-freqs f-tokens) idf)
            coverage (if (seq job-token-set)
                       (/ (double (count matched))
                          (double (min (count job-token-set) 8)))
                       0.0)
            tag-bonus (if (seq tag-tokens)
                        (* 0.25 (/ (double (count matched-tags))
                                   (double (count tag-tokens))))
                        0.0)
            raw-score (clamp01 (+ (* 0.65 cos)
                                  (* 0.35 (clamp01 coverage))
                                  tag-bonus))]
        {:item/uuid uid
         :fact/kind (catalog/fact-kind f)
         :fact/label label
         :score (round4 raw-score)
         :mandatory? false
         :selected? (>= raw-score threshold)
         :matched-terms matched}))))

(defn score-facts-for-job
  "Pure .cljc TF-IDF + tag overlap scorer returning ranked fact relevance maps.
   :person facts are ALWAYS {:mandatory? true :selected? true :score 1.0}."
  ([facts job-offer] (score-facts-for-job facts job-offer {}))
  ([facts job-offer {:keys [threshold max-items]
                     :or {threshold 0.15}}]
   (let [candidates (vec (remove catalog/cv-config-fact? facts))
         job-tokens (tokenize job-offer)
         fact-token-map (into {}
                              (map (fn [f]
                                     [(:item/uuid f) (tokenize (fact->decision-text f))]))
                              candidates)
         score-ctx {:job-token-set (set job-tokens)
                    :job-tf (term-freqs job-tokens)
                    :fact-token-map fact-token-map
                    :idf (build-idf (cons job-tokens (vals fact-token-map)))
                    :threshold threshold}
         scored (mapv #(score-single-fact % score-ctx) candidates)]
     (sort-and-cap-ranked scored max-items))))

;; ---------------------------------------------------------------------------
;; Decision Model Blending & End-to-End Selection
;; ---------------------------------------------------------------------------

(defn- index-model-scores
  "Index external model score entries [{:uuid ... :score ... :confidence ...}] by uuid string."
  [model-scores]
  (cond
    (map? model-scores)
    (reduce-kv (fn [acc k v]
                 (assoc acc (str k) (if (map? v) v {:score v})))
               {}
               model-scores)

    (sequential? model-scores)
    (reduce (fn [acc item]
              (if-let [k (or (:item/uuid item) (:uuid item) (get item "uuid"))]
                (assoc acc (str k)
                       {:score (or (:score item) (:probability item) (get item "score"))
                        :confidence (or (:confidence item) (get item "confidence"))})
                acc))
            {}
            model-scores)

    :else {}))

(defn- blend-fact-score
  [item score-idx w-model w-base threshold]
  (if (:mandatory? item)
    (assoc item
           :score 1.0
           :baseline-score 1.0
           :model-score 1.0
           :confidence 1.0
           :mandatory? true
           :selected? true)
    (let [m-entry (get score-idx (str (:item/uuid item)))
          m-score (when (number? (:score m-entry))
                    (clamp01 (:score m-entry)))
          b-score (:score item)
          final-score (if (some? m-score)
                        (round4 (clamp01 (+ (* w-model m-score)
                                            (* w-base b-score))))
                        b-score)]
      (cond-> (assoc item
                     :baseline-score b-score
                     :score final-score
                     :selected? (>= final-score threshold))
        (some? m-score) (assoc :model-score (round4 m-score))
        (number? (:confidence m-entry))
        (assoc :confidence (round4 (clamp01 (:confidence m-entry))))))))

(defn rank-facts-with-decisions
  "Blend external DecisionMaker / EmbeddingGemma 2 scores with the pure TF-IDF
   baseline, preserving the mandatory :person lock."
  ([facts job-offer model-scores]
   (rank-facts-with-decisions facts job-offer model-scores {}))
  ([facts job-offer model-scores {:keys [model-weight threshold max-items]
                                  :or {model-weight 0.75
                                       threshold 0.45}}]
   (let [baseline (score-facts-for-job facts job-offer {:threshold threshold})
         score-idx (index-model-scores model-scores)
         w-model (clamp01 model-weight)
         w-base (- 1.0 w-model)
         blended (mapv #(blend-fact-score % score-idx w-model w-base threshold) baseline)]
     (sort-and-cap-ranked blended max-items))))

(defn merge-model-decisions
  "Blend calibrated MediaPipe DecisionMaker probabilities or EmbeddingGemma 2
   cosine similarities with the mandatory :person lock and produce the final
   :select-cv-facts tool call."
  ([facts job-offer model-scores]
   (merge-model-decisions facts job-offer model-scores {}))
  ([facts job-offer model-scores opts]
   (let [ranked (rank-facts-with-decisions facts job-offer model-scores opts)
         person-ids (catalog/person-uuids-in facts)
         selected-ids (->> ranked
                           (filter :selected?)
                           (keep :item/uuid)
                           set
                           (set/union person-ids))
         excluded-ids (-> (->> ranked
                               (remove :selected?)
                               (keep :item/uuid)
                               set)
                          (set/difference person-ids selected-ids))
         tool-args (cond-> {:cv/include selected-ids
                            :cv/exclude excluded-ids}
                     (and (string? (:cv/title opts))
                          (not (str/blank? (:cv/title opts))))
                     (assoc :cv/title (:cv/title opts))

                     (seq (:cv/section-order opts))
                     (assoc :cv/section-order (vec (:cv/section-order opts))))]
     {:ranked ranked
      :included-uuids selected-ids
      :excluded-uuids excluded-ids
      :mandatory-person-uuids person-ids
      :tool-call {:tool :select-cv-facts
                  :args tool-args}})))

(defn apply-job-selection
  "End-to-end pure pipeline: merge decision scores with mandatory :person lock
   and execute the resulting :select-cv-facts tool call against ctx."
  ([ctx job-offer model-scores]
   (apply-job-selection ctx job-offer model-scores {}))
  ([ctx job-offer model-scores opts]
   (let [merged (merge-model-decisions (:facts ctx) job-offer model-scores opts)
         exec-res (tools/execute-tool-call ctx (:tool-call merged))]
     (assoc exec-res
            :ranked (:ranked merged)
            :tool-call (:tool-call merged)))))
