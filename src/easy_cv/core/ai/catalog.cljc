(ns easy-cv.core.ai.catalog
  "Plain-data model catalog and fact classification/labeling helpers
   shared across AI tool execution, scoring, prompts, and heuristics."
  (:require [clojure.string :as str]))

;; ---------------------------------------------------------------------------
;; Model Catalog
;; ---------------------------------------------------------------------------

(def model-catalog
  "Plain-data catalog of supported local Gemma 4 LLMs and Decision Models."
  {:gemma-4-e2b
   {:model/id :gemma-4-e2b
    :model/role :llm
    :model/name "Gemma 4 E2B IT"
    :model/repo "onnx-community/gemma-4-E2B-it-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4f16"
    :model/fallback-dtype "q4"
    :model/default? true
    :model/description "Compact Gemma 4 2B instruction-tuned model for in-browser tool calling and resume extraction."}

   :gemma-4-e4b
   {:model/id :gemma-4-e4b
    :model/role :llm
    :model/name "Gemma 4 E4B IT"
    :model/repo "onnx-community/gemma-4-E4B-it-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4f16"
    :model/fallback-dtype "q4"
    :model/default? false
    :model/description "Larger Gemma 4 4B instruction-tuned model for higher-accuracy resume parsing and tailoring."}

   :smollm2-360m
   {:model/id :smollm2-360m
    :model/role :llm
    :model/name "SmolLM2 360M Instruct (Mobile-Safe)"
    :model/repo "HuggingFaceTB/SmolLM2-360M-Instruct"
    :model/backend :transformers-js
    :model/dtype "q4"
    :model/fallback-dtype "q8"
    :model/mobile-safe? true
    :model/default? false
    :model/description "Lightweight ~273 MB (WebGPU q4f16) / ~365 MB (WASM q8) instruction-tuned LLM for mobile & desktop."}

   :smollm2-135m
   {:model/id :smollm2-135m
    :model/role :llm
    :model/name "SmolLM2 135M Instruct (Ultra-Light Mobile)"
    :model/repo "HuggingFaceTB/SmolLM2-135M-Instruct"
    :model/backend :transformers-js
    :model/dtype "q8"
    :model/fallback-dtype "q4"
    :model/mobile-safe? true
    :model/default? false
    :model/description "Ultra-compact ~118 MB (WebGPU q4f16) / ~137 MB (WASM q8) LLM safest for iPhone/iOS Safari."}

   :chrome-builtin
   {:model/id :chrome-builtin
    :model/role :llm
    :model/name "Chrome Built-in AI (Gemini Nano)"
    :model/repo "chrome-builtin-language-model"
    :model/backend :chrome-prompt-api
    :model/size "Browser-managed"
    :model/mobile-safe? false
    :model/default? false
    :model/description "On-device Gemini Nano via Chrome's built-in Prompt API (window.LanguageModel), zero manual weights download."}

   :mediapipe-embeddinggemma-2
   {:model/id :mediapipe-embeddinggemma-2
    :model/role :decision
    :model/name "MediaPipe EmbeddingGemma 2 (DecisionMaker)"
    :model/url "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm"
    :model/backend :mediapipe-decision-maker
    :model/delegate :gpu
    :model/default? true
    :model/description "MediaPipe DecisionMaker WebGPU model for calibrated boolean relevance scoring."}

   :onnx-embeddinggemma-2
   {:model/id :onnx-embeddinggemma-2
    :model/role :decision
    :model/name "EmbeddingGemma 2 ONNX (WebGPU q4)"
    :model/repo "onnx-community/embeddinggemma-2-ONNX"
    :model/backend :transformers-js
    :model/dtype "q4"
    :model/default? false
    :model/description "Transformers.js WebGPU q4 EmbeddingGemma 2 for cosine-similarity fact ranking."}

   :onnx-embeddinggemma-2-wasm
   {:model/id :onnx-embeddinggemma-2-wasm
    :model/role :decision
    :model/name "EmbeddingGemma 2 ONNX (WASM-Safe)"
    :model/repo "sjenit/embeddinggemma-2-ONNX-wasm"
    :model/backend :transformers-js
    :model/dtype "q4"
    :model/mobile-safe? true
    :model/default? false
    :model/description "EmbeddingGemma 2 ONNX with standard WASM ops (avoids GatherBlockQuantized)."}

   :minilm-l6-v2
   {:model/id :minilm-l6-v2
    :model/role :decision
    :model/name "All-MiniLM-L6-v2 (~23 MB Mobile-Safe)"
    :model/repo "Xenova/all-MiniLM-L6-v2"
    :model/backend :transformers-js
    :model/dtype "q8"
    :model/mobile-safe? true
    :model/default? false
    :model/description "Compact ~23 MB universal WASM embedding model for mobile and low-memory browsers."}})

(def default-llm-id :gemma-4-e2b)
(def default-decision-model-id :mediapipe-embeddinggemma-2)

(defn get-model
  "Return model catalog entry by keyword id, or nil."
  [model-id]
  (get model-catalog model-id))

(defn- models-by-role
  [role]
  (->> (vals model-catalog)
       (filter #(= role (:model/role %)))
       (sort-by (fn [m] [(if (:model/default? m) 0 1) (name (:model/id m))]))
       vec))

(defn llm-models
  "Return vector of LLM catalog entries, default first."
  []
  (models-by-role :llm))

(defn decision-models
  "Return vector of Decision Model catalog entries, default first."
  []
  (models-by-role :decision))

(defn embedding-models
  "Alias for decision-models (embedding & relevance scoring models)."
  []
  (decision-models))

;; ---------------------------------------------------------------------------
;; Browser Model Cache URL Matching & Summarization
;; ---------------------------------------------------------------------------

(defn- strip-url-query
  [url]
  (let [s (str (or url ""))
        q-idx (str/index-of s "?")]
    (if q-idx (subs s 0 q-idx) s)))

(defn weight-file-url?
  "Return true when URL points to an ONNX, LiteRT, or safetensors weight file."
  [url]
  (let [path (str/lower-case (strip-url-query url))]
    (boolean
     (or (str/ends-with? path ".onnx")
         (str/includes? path ".onnx_data")
         (str/ends-with? path ".litertlm")
         (str/ends-with? path ".safetensors")))))

(defn tokenizer-file-url?
  "Return true when URL points to a tokenizer or processor config file."
  [url]
  (let [path (str/lower-case (strip-url-query url))]
    (boolean
     (or (str/includes? path "tokenizer.json")
         (str/includes? path "tokenizer_config.json")
         (str/includes? path "sentencepiece")))))

(defn model-cache-match?
  "Return true when a cached request URL belongs to the given model catalog entry."
  [model url]
  (when (and (map? model) (string? url) (not (str/blank? url)))
    (let [repo (:model/repo model)
          direct-url (:model/url model)]
      (boolean
       (or (and (string? direct-url)
                (not (str/blank? direct-url))
                (str/includes? url direct-url))
           (and (string? repo)
                (not (str/blank? repo))
                (not= repo "chrome-builtin-language-model")
                (str/includes? url (str "/" repo "/"))))))))

(defn bytes->mb
  "Convert byte count to megabytes rounded to 1 decimal place."
  [n]
  (let [b (if (and (number? n) (pos? n)) (double n) 0.0)
        mb (/ b 1048576.0)
        rounded #?(:clj (Math/round (* mb 10.0))
                   :cljs (js/Math.round (* mb 10.0)))]
    (/ (double rounded) 10.0)))

(defn summarize-model-cache
  "Summarize matching cache entries [{:url str :bytes n}] for a single catalog model."
  [model entries]
  (let [matched (filter #(model-cache-match? model (:url %)) entries)
        total-bytes (reduce (fn [acc e]
                              (let [b (:bytes e)]
                                (+ acc (if (and (number? b) (pos? b)) b 0))))
                            0
                            matched)
        has-weights? (boolean (some #(weight-file-url? (:url %)) matched))
        has-tokenizer? (boolean (some #(tokenizer-file-url? (:url %)) matched))
        file-count (count matched)]
    {:model/id (:model/id model)
     :model/repo (or (:model/repo model) (:model/url model))
     :cached? has-weights?
     :partial? (and (pos? file-count) (not has-weights?))
     :has-weights? has-weights?
     :has-tokenizer? has-tokenizer?
     :file-count file-count
     :bytes total-bytes
     :mb (bytes->mb total-bytes)}))

(defn summarize-cached-entries
  "Summarize a collection of Cache API entries [{:url str :bytes n}] across all
   catalog models. Returns {:models {model-id summary ...} :total-bytes n :total-mb m}."
  [entries]
  (let [all-models (concat (llm-models) (embedding-models))
        models-map (into {}
                         (map (fn [m]
                                [(:model/id m) (summarize-model-cache m entries)]))
                         all-models)
        total-bytes (reduce (fn [acc e]
                              (let [b (:bytes e)]
                                (+ acc (if (and (number? b) (pos? b)) b 0))))
                            0
                            entries)]
    {:models models-map
     :total-bytes total-bytes
     :total-mb (bytes->mb total-bytes)}))

;; ---------------------------------------------------------------------------
;; Fact Classification, Labeling & UUID Helpers
;; ---------------------------------------------------------------------------

(defn coerce-uuid
  "Coerce UUID or canonical UUID string into a UUID, returning nil otherwise."
  [v]
  (cond
    (uuid? v) v
    (string? v) (parse-uuid (str/trim v))
    :else nil))

(defn person-fact?
  "Return true when fact represents a :person contact information entity."
  [fact]
  (and (map? fact)
       (or (= :person (:item/type fact))
           (contains? fact :person/email)
           (contains? fact :person/name))))

(defn cv-config-fact?
  "Return true when entity is a CVConfig rather than a candidate fact."
  [entity]
  (and (map? entity) (contains? entity :cv/id)))

(defn fact-kind
  "Infer canonical fact kind keyword from a fact map."
  [fact]
  (when (map? fact)
    (cond
      (cv-config-fact? fact) :cv/config
      (person-fact? fact) :person
      (or (#{:org :organization} (:item/type fact))
          (contains? fact :org/name)) :organization
      (or (#{:history :work :education :volunteer} (:item/type fact))
          (contains? fact :history/title)
          (contains? fact :history/type)) :history
      (or (= :skill (:item/type fact))
          (contains? fact :skill/name)) :skill
      (or (= :project (:item/type fact))
          (contains? fact :project/name)) :project
      (or (#{:document :publication :reference :diploma :talk} (:item/type fact))
          (contains? fact :document/name)
          (contains? fact :document/type)) :document
      (or (= :hobby (:item/type fact))
          (contains? fact :hobby/name)) :hobby
      :else (or (:item/type fact) :unknown))))

(defn fact-label
  "Return a concise human-readable label for any fact."
  [fact]
  (case (fact-kind fact)
    :person (or (:person/name fact) (:person/email fact) "Person")
    :organization (or (:org/name fact) "Organization")
    :history (let [title (:history/title fact)
                   org (:history/organization fact)
                   org-name (when (map? org) (:org/name org))]
               (cond
                 (and title org-name) (str title " @ " org-name)
                 title title
                 org-name org-name
                 :else "History item"))
    :skill (or (:skill/name fact) "Skill")
    :project (or (:project/name fact) "Project")
    :document (or (:document/name fact) "Document")
    :hobby (or (:hobby/name fact) "Hobby")
    :cv/config (or (:cv/title fact) (some-> (:cv/id fact) name) "CV Config")
    (str (or (:item/uuid fact) "Fact"))))

(defn person-uuids-in
  "Return set of all :item/uuid values belonging to :person facts."
  [facts]
  (->> facts
       (filter person-fact?)
       (keep (comp coerce-uuid :item/uuid))
       set))
