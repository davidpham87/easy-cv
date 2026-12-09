(ns easy-cv.core.ai-assistant
  "Public facade for Easy CV's pure .cljc AI Assistant engine:
   model catalog, structured tool-call parser/executor, decision scorer,
   prompt builders, and offline heuristic fallback extractor."
  (:require [easy-cv.core.ai.catalog :as catalog]
            [easy-cv.core.ai.heuristic :as heuristic]
            [easy-cv.core.ai.prompts :as prompts]
            [easy-cv.core.ai.scoring :as scoring]
            [easy-cv.core.ai.tools :as tools]))

;; 1. Model Catalog & Fact Classification
(def model-catalog catalog/model-catalog)
(def default-llm-id catalog/default-llm-id)
(def default-decision-model-id catalog/default-decision-model-id)
(def get-model catalog/get-model)
(def llm-models catalog/llm-models)
(def decision-models catalog/decision-models)
(def embedding-models catalog/embedding-models)
(def weight-file-url? catalog/weight-file-url?)
(def tokenizer-file-url? catalog/tokenizer-file-url?)
(def model-cache-match? catalog/model-cache-match?)
(def bytes->mb catalog/bytes->mb)
(def summarize-model-cache catalog/summarize-model-cache)
(def summarize-cached-entries catalog/summarize-cached-entries)
(def person-fact? catalog/person-fact?)
(def cv-config-fact? catalog/cv-config-fact?)
(def fact-kind catalog/fact-kind)
(def fact-label catalog/fact-label)

;; 2. Structured Tool-Call Protocol
(def tool-specs tools/tool-specs)
(def tool-spec-by-kw tools/tool-spec-by-kw)
(def parse-tool-calls tools/parse-tool-calls)
(def execute-tool-call tools/execute-tool-call)
(def execute-tool-calls tools/execute-tool-calls)

;; 3. Decision Model Integration & Offline TF-IDF Scorer
(def fact->decision-text scoring/fact->decision-text)
(def build-decision-questions scoring/build-decision-questions)
(def score-facts-for-job scoring/score-facts-for-job)
(def rank-facts-with-decisions scoring/rank-facts-with-decisions)
(def merge-model-decisions scoring/merge-model-decisions)
(def apply-job-selection scoring/apply-job-selection)

;; 4. Prompt Builders & Heuristic Fallback Extractor
(def build-system-prompt prompts/build-system-prompt)
(def build-document-parse-prompt prompts/build-document-parse-prompt)
(def build-job-offer-prompt prompts/build-job-offer-prompt)
(def heuristic-extract-facts heuristic/heuristic-extract-facts)
