(ns easy-cv.core.ai-assistant-test
  "Pure .cljc tests (JVM + CLJS) for easy-cv.core.ai-assistant."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [easy-cv.core.ai-assistant :as ai]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as solver]))

(def ^:private u-person-1 #uuid "00000000-0000-4000-8000-000000000001")
(def ^:private u-person-2 #uuid "00000000-0000-4000-8000-000000000002")
(def ^:private u-work-clj #uuid "00000000-0000-4000-8000-000000000010")
(def ^:private u-work-chef #uuid "00000000-0000-4000-8000-000000000011")
(def ^:private u-skill-clj #uuid "00000000-0000-4000-8000-000000000020")
(def ^:private u-skill-pottery #uuid "00000000-0000-4000-8000-000000000021")
(def ^:private u-proj-db #uuid "00000000-0000-4000-8000-000000000030")
(def ^:private u-doc-paper #uuid "00000000-0000-4000-8000-000000000040")
(def ^:private u-hobby-climb #uuid "00000000-0000-4000-8000-000000000050")
(def ^:private u-cv-cfg #uuid "00000000-0000-4000-8000-000000000099")
(def ^:private u-new-1 #uuid "00000000-0000-4000-8000-000000000101")
(def ^:private u-new-2 #uuid "00000000-0000-4000-8000-000000000102")

(def ^:private sample-facts
  [{:item/uuid u-person-1
    :item/type :person
    :output/display? true
    :person/name "Ada Lovelace"
    :person/email "ada@analytical.org"
    :person/location "London, UK"
    :person/summary "Staff Clojure and distributed systems engineer."}
   {:item/uuid u-work-clj
    :item/type :history
    :output/display? true
    :history/type :work
    :history/title "Staff Clojure Engineer"
    :history/organization {:org/name "Datomic Labs" :org/type :company}
    :history/start-date "2021-03"
    :history/description "Built distributed DataScript and Kafka event pipelines in Clojure."
    :history/highlights [(schema/normalize-highlight "Cut p99 latency by 45% in Clojure microservices")]
    :item/tags #{:clojure :backend :distributed}}
   {:item/uuid u-work-chef
    :item/type :history
    :output/display? true
    :history/type :work
    :history/title "Pastry Chef"
    :history/start-date "2016-01"
    :history/end-date "2018-05"
    :history/description "Prepared croissants, sourdough bread, and French desserts."
    :item/tags #{:culinary :baking}}
   {:item/uuid u-skill-clj
    :item/type :skill
    :output/display? true
    :skill/name "Clojure & ClojureScript"
    :skill/category "Languages"
    :skill/level "Expert"
    :item/tags #{:clojure :clojurescript :fp}}
   {:item/uuid u-skill-pottery
    :item/type :skill
    :output/display? true
    :skill/name "Wheel-Thrown Ceramics"
    :skill/category "Crafts"
    :item/tags #{:ceramics :art}}
   {:item/uuid u-proj-db
    :item/type :project
    :output/display? true
    :project/name "Immutable Graph Engine"
    :project/description "Open-source ClojureScript DataScript query planner with WebGPU acceleration."
    :project/skills ["ClojureScript" "DataScript"]
    :item/tags #{:clojure :datascript :webgpu}}
   {:item/uuid u-doc-paper
    :item/type :document
    :output/display? true
    :document/type :publication
    :document/name "Pure Data Pipelines in Clojure"
    :document/venue "Clojure/conj"
    :document/date "2024-10"
    :document/authors ["Ada Lovelace"]
    :item/tags #{:clojure :architecture}}
   {:item/uuid u-hobby-climb
    :item/type :hobby
    :output/display? true
    :hobby/name "Bouldering"
    :hobby/description "Weekend indoor rock climbing."
    :item/tags #{:sports}}])

(def ^:private sample-cv-config
  {:item/uuid u-cv-cfg
   :cv/id :default-cv
   :cv/title "Default CV"
   :cv/person u-person-1
   :cv/include #{u-person-1}
   :cv/exclude #{}
   :cv/section-order solver/default-section-order
   :cv/style solver/default-style})

(defn- make-seq-uuid-fn
  [uuids]
  (let [a (atom (vec uuids))]
    (fn []
      (let [next-u (first @a)]
        (swap! a subvec 1)
        (or next-u (random-uuid))))))

;; ---------------------------------------------------------------------------
;; 1. Model Catalog Tests
;; ---------------------------------------------------------------------------

(deftest model-catalog-test
  (testing "Model catalog contains expected Gemma 4, SmolLM2, Chrome Built-in AI, and Decision Models"
    (is (= "onnx-community/gemma-4-E2B-it-ONNX"
           (get-in ai/model-catalog [:gemma-4-e2b :model/repo])))
    (is (true? (get-in ai/model-catalog [:gemma-4-e2b :model/default?])))
    (is (= "onnx-community/gemma-4-E4B-it-ONNX"
           (get-in ai/model-catalog [:gemma-4-e4b :model/repo])))
    (is (= "HuggingFaceTB/SmolLM2-360M-Instruct"
           (get-in ai/model-catalog [:smollm2-360m :model/repo])))
    (is (= "q4" (get-in ai/model-catalog [:smollm2-360m :model/dtype])))
    (is (= "q8" (get-in ai/model-catalog [:smollm2-360m :model/fallback-dtype])))
    (is (true? (get-in ai/model-catalog [:smollm2-360m :model/mobile-safe?])))
    (is (= "HuggingFaceTB/SmolLM2-135M-Instruct"
           (get-in ai/model-catalog [:smollm2-135m :model/repo])))
    (is (= "q8" (get-in ai/model-catalog [:smollm2-135m :model/dtype])))
    (is (true? (get-in ai/model-catalog [:smollm2-135m :model/mobile-safe?])))
    (is (= :chrome-builtin (get-in ai/model-catalog [:chrome-builtin :model/id])))
    (is (= "chrome-builtin-language-model"
           (get-in ai/model-catalog [:chrome-builtin :model/repo])))
    (is (= :chrome-prompt-api
           (get-in ai/model-catalog [:chrome-builtin :model/backend])))
    (is (= "Chrome Built-in AI (Gemini Nano)"
           (get-in ai/model-catalog [:chrome-builtin :model/name])))
    (is (some #(= :chrome-builtin (:model/id %)) (ai/llm-models)))
    (is (some #(= :smollm2-360m (:model/id %)) (ai/llm-models)))
    (is (some #(= :smollm2-135m (:model/id %)) (ai/llm-models)))
    (is (= "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm"
           (get-in ai/model-catalog [:mediapipe-embeddinggemma-2 :model/url])))
    (is (= :mediapipe-decision-maker
           (get-in ai/model-catalog [:mediapipe-embeddinggemma-2 :model/backend])))
    (is (= "onnx-community/embeddinggemma-2-ONNX"
           (get-in ai/model-catalog [:onnx-embeddinggemma-2 :model/repo])))
    (is (= :gemma-4-e2b (:model/id (first (ai/llm-models)))))
    (is (= :mediapipe-embeddinggemma-2 (:model/id (first (ai/decision-models)))))
    (is (= (ai/decision-models) (ai/embedding-models)))
    (is (= (ai/get-model :gemma-4-e4b) (:gemma-4-e4b ai/model-catalog)))))

(deftest model-cache-summary-test
  (testing "URL classifiers identify weight and tokenizer files with query strings"
    (is (true? (ai/weight-file-url? "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/onnx/model_q4.onnx?download=1")))
    (is (true? (ai/weight-file-url? "https://huggingface.co/onnx-community/gemma-4-E2B-it-ONNX/resolve/main/onnx/model_q4f16.onnx_data")))
    (is (true? (ai/weight-file-url? "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm")))
    (is (false? (ai/weight-file-url? "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/tokenizer.json")))
    (is (true? (ai/tokenizer-file-url? "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/tokenizer.json")))
    (is (true? (ai/tokenizer-file-url? "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/tokenizer_config.json"))))

  (testing "summarize-cached-entries aggregates cached, partial, and embedding models accurately"
    (let [entries [{:url "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/tokenizer.json"
                    :bytes 2097152}
                   {:url "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct/resolve/main/onnx/model_quantized.onnx"
                    :bytes 364564671}
                   {:url "https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct/resolve/main/tokenizer_config.json"
                    :bytes 4096}
                   {:url "https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/main/onnx/model_quantized.onnx"
                    :bytes 24117248}]
          summary (ai/summarize-cached-entries entries)
          smol-360 (get-in summary [:models :smollm2-360m])
          smol-135 (get-in summary [:models :smollm2-135m])
          minilm (get-in summary [:models :minilm-l6-v2])
          chrome (get-in summary [:models :chrome-builtin])]
      (is (true? (:cached? smol-360)))
      (is (false? (:partial? smol-360)))
      (is (true? (:has-weights? smol-360)))
      (is (true? (:has-tokenizer? smol-360)))
      (is (= 2 (:file-count smol-360)))
      (is (= 349.7 (:mb smol-360)))
      (is (false? (:cached? smol-135)))
      (is (true? (:partial? smol-135)))
      (is (= 1 (:file-count smol-135)))
      (is (true? (:cached? minilm)))
      (is (= 23.0 (:mb minilm)))
      (is (false? (:cached? chrome)))
      (is (= (+ 2097152 364564671 4096 24117248) (:total-bytes summary))))))

;; ---------------------------------------------------------------------------
;; 2. Tool-Call Parsing Tests
;; ---------------------------------------------------------------------------

(deftest parse-tool-calls-test
  (testing "Parses single fenced ```json tool object"
    (let [resp "Sure, adding that skill:\n```json\n{\"tool\": \"create_fact\", \"args\": {\"kind\": \"skill\", \"fact\": {\"skill/name\": \"Rust\"}}}\n```"
          calls (ai/parse-tool-calls resp)]
      (is (= 1 (count calls)))
      (is (= :create-fact (:tool (first calls))))
      (is (= "skill" (get-in (first calls) [:args :kind])))))

  (testing "Parses fenced tool_calls batch"
    (let [resp "```json\n{\"tool_calls\": [{\"tool\": \"edit_fact\", \"args\": {\"uuid\": \"00000000-0000-4000-8000-000000000020\", \"updates\": {\"skill/level\": \"Principal\"}}}, {\"tool\": \"remove_fact\", \"args\": {\"uuid\": \"00000000-0000-4000-8000-000000000050\"}}]}\n```"
          calls (ai/parse-tool-calls resp)]
      (is (= [:edit-fact :remove-fact] (mapv :tool calls)))))

  (testing "Parses raw JSON tool object without fences"
    (let [resp "{\"tool\": \"select_cv_facts\", \"args\": {\"include\": [\"00000000-0000-4000-8000-000000000010\"], \"exclude\": []}}"
          calls (ai/parse-tool-calls resp)]
      (is (= 1 (count calls)))
      (is (= :select-cv-facts (:tool (first calls))))))

  (testing "Parses JSON embedded in prose and ignores malformed inputs"
    (let [resp "I will run {\"tool\": \"remove_fact\", \"args\": {\"uuid\": \"00000000-0000-4000-8000-000000000050\"}} now."
          calls (ai/parse-tool-calls resp)]
      (is (= 1 (count calls)))
      (is (= :remove-fact (:tool (first calls)))))
    (is (= [] (ai/parse-tool-calls nil)))
    (is (= [] (ai/parse-tool-calls "")))
    (is (= [] (ai/parse-tool-calls "Just plain text with {broken json")))))

;; ---------------------------------------------------------------------------
;; 3. Tool Execution & Mandatory :person Lock Tests
;; ---------------------------------------------------------------------------

(deftest execute-create-edit-remove-fact-test
  (testing "create_fact validates against schema and assigns injected UUID"
    (let [res (ai/execute-tool-call
               {:facts sample-facts
                :uuid-fn (make-seq-uuid-fn [u-new-1])}
               {:tool :create-fact
                :args {:kind "skill"
                       :fact {"skill/name" "Kafka"
                              "skill/category" "Distributed Systems"
                              "item/tags" ["streaming" "backend"]}}})]
      (is (true? (:ok? res)))
      (is (= :create-fact (:tool res)))
      (is (= u-new-1 (get-in res [:fact :item/uuid])))
      (is (= #{:streaming :backend} (get-in res [:fact :item/tags])))
      (is (schema/valid? schema/Skill (:fact res)))
      (is (= [(:fact res)] (:tx res)))))

  (testing "create_fact rejects schema-invalid payload without emitting :tx"
    (let [res (ai/execute-tool-call
               {:facts sample-facts :uuid-fn (make-seq-uuid-fn [u-new-1])}
               {:tool :create-fact
                :args {:kind "history"
                       :fact {:history/type "work"
                              :history/title "Broken Date Role"
                              :history/start-date "not-an-iso-date"}}})]
      (is (false? (:ok? res)))
      (is (nil? (:tx res)))
      (is (some? (:errors res)))))

  (testing "edit_fact merges updates, preserves UUID, and validates"
    (let [res (ai/execute-tool-call
               {:facts sample-facts}
               {:tool :edit-fact
                :args {:uuid (str u-skill-clj)
                       :updates {"skill/level" "Principal"
                                 "item/tags" ["clojure" "lisp"]}}})]
      (is (true? (:ok? res)))
      (is (= u-skill-clj (get-in res [:fact :item/uuid])))
      (is (= "Principal" (get-in res [:fact :skill/level])))
      (is (= #{:clojure :lisp} (get-in res [:fact :item/tags])))
      (is (schema/valid? schema/Skill (:fact res)))))

  (testing "remove_fact emits exact [:db/retractEntity [:item/uuid uuid]] tx"
    (let [res (ai/execute-tool-call
               {:facts sample-facts}
               {:tool :remove-fact
                :args {:uuid (str u-hobby-climb)}})]
      (is (true? (:ok? res)))
      (is (= :remove-fact (:tool res)))
      (is (= u-hobby-climb (:removed-uuid res)))
      (is (= [[:db/retractEntity [:item/uuid u-hobby-climb]]] (:tx res)))))

  (testing "remove_fact returns error for unknown UUID"
    (let [res (ai/execute-tool-call
               {:facts sample-facts}
               {:tool :remove-fact
                :args {:uuid (str u-new-2)}})]
      (is (false? (:ok? res)))
      (is (nil? (:tx res))))))

(deftest select-cv-facts-enforces-person-lock-test
  (let [two-persons (conj sample-facts
                          {:item/uuid u-person-2
                           :item/type :person
                           :person/name "Ada Secondary Contact"
                           :person/email "ada.alt@analytical.org"})]
    (testing "select_cv_facts ALWAYS includes every :person UUID and NEVER excludes any :person UUID"
      (let [res (ai/execute-tool-call
                 {:facts two-persons
                  :cv-config sample-cv-config}
                 {:tool :select-cv-facts
                  :args {:include [(str u-work-clj) (str u-skill-clj)]
                         ;; Adversarial attempt to exclude BOTH :person facts!
                         :exclude [(str u-person-1) (str u-person-2) (str u-work-chef)]
                         :title "Clojure Backend CV"
                         :section_order ["work" "projects" "skills"]}})
            cfg (:cv-config res)]
        (is (true? (:ok? res)))
        (is (schema/valid? schema/CVConfig cfg))
        (is (= "Clojure Backend CV" (:cv/title cfg)))
        (is (= [:work :projects :skills] (:cv/section-order cfg)))
        (is (contains? (:cv/include cfg) u-person-1))
        (is (contains? (:cv/include cfg) u-person-2))
        (is (contains? (:cv/include cfg) u-work-clj))
        (is (not (contains? (:cv/exclude cfg) u-person-1)))
        (is (not (contains? (:cv/exclude cfg) u-person-2)))
        (is (contains? (:cv/exclude cfg) u-work-chef))))

    (testing "select_cv_facts creates a valid CVConfig when :cv-config is omitted"
      (let [res (ai/execute-tool-call
                 {:facts sample-facts
                  :uuid-fn (make-seq-uuid-fn [u-new-1])}
                 {:tool :select-cv-facts
                  :args {:include [(str u-work-clj)]
                         :exclude [(str u-person-1) (str u-hobby-climb)]
                         :title "Tailored Staff CV"}})
            cfg (:cv-config res)]
        (is (true? (:ok? res)))
        (is (schema/valid? schema/CVConfig cfg))
        (is (contains? (:cv/include cfg) u-person-1))
        (is (not (contains? (:cv/exclude cfg) u-person-1)))))))

(deftest execute-tool-calls-threads-state-test
  (testing "execute-tool-calls threads created facts into subsequent edit/select calls"
    (let [res (ai/execute-tool-calls
               {:facts sample-facts
                :cv-config sample-cv-config
                :uuid-fn (make-seq-uuid-fn [u-new-1])}
               [{:tool :create-fact
                 :args {:kind :skill
                        :fact {:skill/name "Datomic" :item/tags [:clojure :db]}}}
                {:tool :edit-fact
                 :args {:uuid (str u-new-1)
                        :updates {:skill/level "Expert"}}}
                {:tool :select-cv-facts
                 :args {:include [(str u-new-1)]
                        :exclude [(str u-person-1) (str u-work-chef)]}}])]
      (is (true? (:ok? res)))
      (is (= 3 (count (:results res))))
      (is (= 3 (count (:tx res))))
      (is (contains? (get-in res [:cv-config :cv/include]) u-person-1))
      (is (contains? (get-in res [:cv-config :cv/include]) u-new-1))
      (is (not (contains? (get-in res [:cv-config :cv/exclude]) u-person-1))))))

;; ---------------------------------------------------------------------------
;; 4. Decision Model Integration & Offline TF-IDF Scorer Tests
;; ---------------------------------------------------------------------------

(deftest decision-questions-and-offline-tfidf-test
  (let [job-offer "Hiring a Senior Clojure & ClojureScript Engineer to build distributed DataScript and Kafka microservices."]
    (testing "build-decision-questions excludes :person facts and formats text payloads"
      (let [qs (ai/build-decision-questions sample-facts job-offer)]
        (is (= (dec (count sample-facts)) (count qs)))
        (is (not-any? #(= :person (:fact/kind %)) qs))
        (is (every? #(and (string? (:uuid %))
                          (not (str/blank? (:text %)))
                          (not (str/blank? (:question %))))
                    qs))))

    (testing "score-facts-for-job ranks Clojure facts above culinary/ceramics and locks :person"
      (let [ranked (ai/score-facts-for-job sample-facts job-offer)
            by-id (into {} (map (juxt :item/uuid identity)) ranked)
            person-row (get by-id u-person-1)
            clj-work (get by-id u-work-clj)
            clj-skill (get by-id u-skill-clj)
            chef-work (get by-id u-work-chef)
            pottery (get by-id u-skill-pottery)]
        (is (true? (:mandatory? person-row)))
        (is (true? (:selected? person-row)))
        (is (= 1.0 (:score person-row)))
        (is (> (:score clj-work) (:score chef-work)))
        (is (> (:score clj-skill) (:score pottery)))
        (is (seq (:matched-terms clj-work)))
        (is (true? (:selected? clj-work)))
        (is (false? (:selected? pottery)))))

    (testing "merge-model-decisions and apply-job-selection blend scores and enforce :person lock"
      (let [;; Simulate MediaPipe DecisionMaker scores, including adversarial 0.0 on :person!
            model-scores [{:uuid (str u-person-1) :score 0.0 :confidence 0.99}
                          {:uuid (str u-work-clj) :score 0.96 :confidence 0.92}
                          {:uuid (str u-skill-clj) :score 0.91 :confidence 0.88}
                          {:uuid (str u-proj-db) :score 0.84 :confidence 0.80}
                          {:uuid (str u-doc-paper) :score 0.72 :confidence 0.75}
                          {:uuid (str u-work-chef) :score 0.04 :confidence 0.95}
                          {:uuid (str u-skill-pottery) :score 0.02 :confidence 0.98}
                          {:uuid (str u-hobby-climb) :score 0.08 :confidence 0.90}]
            merged (ai/merge-model-decisions sample-facts job-offer model-scores
                                             {:threshold 0.5 :cv/title "Staff Clojure CV"})
            applied (ai/apply-job-selection {:facts sample-facts
                                             :cv-config sample-cv-config}
                                            job-offer
                                            model-scores
                                            {:threshold 0.5 :cv/title "Staff Clojure CV"})]
        (is (= :select-cv-facts (get-in merged [:tool-call :tool])))
        (is (contains? (:included-uuids merged) u-person-1))
        (is (not (contains? (:excluded-uuids merged) u-person-1)))
        (is (contains? (:included-uuids merged) u-work-clj))
        (is (contains? (:excluded-uuids merged) u-work-chef))
        (is (true? (:ok? applied)))
        (is (schema/valid? schema/CVConfig (:cv-config applied)))
        (is (= "Staff Clojure CV" (get-in applied [:cv-config :cv/title])))
        (is (contains? (get-in applied [:cv-config :cv/include]) u-person-1))
        (is (not (contains? (get-in applied [:cv-config :cv/exclude]) u-person-1)))))))

;; ---------------------------------------------------------------------------
;; 5. Prompt Builders & Heuristic Fallback Extractor Tests
;; ---------------------------------------------------------------------------

(deftest prompt-builders-test
  (testing "build-system-prompt includes tool names, person rule, and fact directory"
    (let [prompt (ai/build-system-prompt sample-facts {:cv-config sample-cv-config})]
      (is (str/includes? prompt "create_fact"))
      (is (str/includes? prompt "edit_fact"))
      (is (str/includes? prompt "remove_fact"))
      (is (str/includes? prompt "select_cv_facts"))
      (is (str/includes? prompt (str u-person-1)))
      (is (str/includes? prompt "Staff Clojure Engineer"))
      (is (str/includes? prompt "Default CV"))))

  (testing "build-document-parse-prompt and build-job-offer-prompt include inputs"
    (let [doc-p (ai/build-document-parse-prompt "resume.pdf" "Ada Lovelace\nada@analytical.org")
          ranked (ai/score-facts-for-job sample-facts "Clojure distributed systems")
          job-p (ai/build-job-offer-prompt "Seeking Clojure engineer"
                                           {:ranked-facts ranked :cv-title "Backend CV"})]
      (is (str/includes? doc-p "resume.pdf"))
      (is (str/includes? doc-p "create_fact"))
      (is (str/includes? job-p "Seeking Clojure engineer"))
      (is (str/includes? job-p "select_cv_facts"))
      (is (str/includes? job-p "MANDATORY PERSON")))))

(deftest heuristic-extract-facts-test
  (testing "Extracts valid person, history, and skill facts offline without Gemma 4"
    (let [resume-text (str "Grace Hopper\n"
                           "grace@navy.mil | +1 (555) 123-4567 | https://grace.dev\n\n"
                           "Experience\n"
                           "Principal Compiler Architect at Eckert-Mauchly (2020-01 - Present)\n"
                           "PhD Mathematics, Yale University 2014 - 2019\n\n"
                           "Skills: Clojure, Compilers, Distributed Systems, WebAssembly\n")
          extracted (ai/heuristic-extract-facts resume-text)
          facts (:facts extracted)
          persons (filter ai/person-fact? facts)
          histories (filter #(= :history (ai/fact-kind %)) facts)
          skills (filter #(= :skill (ai/fact-kind %)) facts)]
      (is (= 1 (count persons)))
      (is (= "Grace Hopper" (:person/name (first persons))))
      (is (= "grace@navy.mil" (:person/email (first persons))))
      (is (schema/valid? schema/Person (first persons)))
      (is (= 2 (count histories)))
      (is (every? #(schema/valid? schema/HistoryItem %) histories))
      (is (= #{:work :education} (set (map :history/type histories))))
      (is (>= (count skills) 4))
      (is (every? #(schema/valid? schema/Skill %) skills))
      (is (= (count facts) (count (:tool-calls extracted)))))))
