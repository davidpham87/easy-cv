(ns easy-cv.core.syntax-highlight
  "Pure lossless syntax tokenizer for EDN/Clojure, JSON/JSON-LD, and configs."
  (:require [clojure.string :as str]
            [malli.core :as m]))

(def TokenType
  "Malli schema for supported syntax token classes."
  [:enum :keyword :key :string :number :boolean :comment
   :tag :special :symbol :bracket :punctuation :whitespace :plain])

(def Token
  "Malli schema for a single lossless token slice."
  [:map
   [:tok/type TokenType]
   [:tok/text :string]])

(def Tokens
  "Malli schema for a tokenized source buffer."
  [:vector Token])

(def ^:private edn-specials
  #{"defn" "defn-" "def" "defonce" "defmacro" "defmulti" "defmethod"
    "ns" "let" "fn" "if" "when" "cond" "case" "loop" "recur" "for"
    "doseq" "require" "import" "assoc" "dissoc" "merge" "get" "get-in"
    "map" "filter" "reduce" "->" "->>" "comp" "partial" "apply"})

(def ^:private edn-re
  (re-pattern
   (str "(?:;[^\\n]*)|(?:\"(?:\\\\.|[^\"\\\\])*\")|"
        "(?:##?(?:Inf|-Inf|NaN))|"
        "(?:::?[A-Za-z0-9_*!?<>=+$&-]+(?:/[A-Za-z0-9_*!?<>=+$&-]+)?)|"
        "(?:#[A-Za-z][A-Za-z0-9_-]*)|"
        "(?:[+-]?\\d+(?:\\.\\d+)?(?:/\\d+)?(?:[eE][+-]?\\d+)?)|"
        "\\b(?:true|false|nil)\\b|[()\\[\\]{}]|"
        "[A-Za-z_*!?<>=+$&-][A-Za-z0-9_*!?<>=+$.&/-]*|\\s+|[\\s\\S]")))

(def ^:private json-re
  (re-pattern
   (str "(?:\"(?:\\\\.|[^\"\\\\])*\")|"
        "-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?|"
        "\\b(?:true|false|null)\\b|[\\{\\}\\[\\]]|[:,]|\\s+|[\\s\\S]")))

(def ^:private tex-re
  (re-pattern
   (str "(?:%[^\\n]*)|(?:\\\\[A-Za-z@]+)|"
        "(?:\"(?:\\\\.|[^\"\\\\])*\")|[\\{\\}\\[\\]]|\\s+|[\\s\\S]")))

(defn normalize-format
  "Normalize editor/inspector format keywords to highlighter dialects."
  [fmt]
  (case fmt
    (:edn :clojure :clj :cljs) :edn
    (:json :json-ld :csl-json) :json
    (:latex :tex) :latex
    (:yaml :bibtex) :text-kv
    :edn))

(defn- number-token?
  [s]
  (boolean (re-matches #"[+-]?\d+(?:\.\d+)?(?:/\d+)?(?:[eE][+-]?\d+)?" s)))

(defn- classify-edn
  "Classify a single regex-matched EDN or Clojure token string."
  [s]
  (cond
    (str/starts-with? s ";") :comment
    (str/starts-with? s "\"") :string
    (str/starts-with? s ":") :keyword
    (str/starts-with? s "#") :tag
    (#{"true" "false" "nil"} s) :boolean
    (contains? #{"(" ")" "[" "]" "{" "}"} s) :bracket
    (str/blank? s) :whitespace
    (number-token? s) :number
    (contains? edn-specials s) :special
    (re-matches #"[A-Za-z_*!?<>=+$&-].*" s) :symbol
    :else :plain))

(defn- next-colon?
  "Return true when the next non-whitespace token after idx is a colon."
  [chunks idx]
  (loop [j (inc idx)]
    (when (< j (count chunks))
      (let [nx (nth chunks j)]
        (if (str/blank? nx) (recur (inc j)) (= ":" nx))))))

(defn- classify-json-chunk
  "Classify JSON token at idx using next-colon lookahead for object keys."
  [chunks idx chunk]
  (cond
    (str/starts-with? chunk "\"") (if (next-colon? chunks idx) :key :string)
    (#{"true" "false" "null"} chunk) :boolean
    (contains? #{"{" "}" "[" "]"} chunk) :bracket
    (contains? #{":" ","} chunk) :punctuation
    (str/blank? chunk) :whitespace
    (number-token? chunk) :number
    :else :plain))

(defn- classify-tex
  "Classify a single LaTeX/text token string."
  [s]
  (cond
    (str/starts-with? s "%") :comment
    (str/starts-with? s "\\") :keyword
    (str/starts-with? s "\"") :string
    (contains? #{"{" "}" "[" "]"} s) :bracket
    (str/blank? s) :whitespace
    :else :plain))

(defn- tokenize-edn
  [text]
  (mapv (fn [tok] {:tok/type (classify-edn tok) :tok/text tok})
        (re-seq edn-re text)))

(defn- tokenize-json
  [text]
  (let [chunks (vec (re-seq json-re text))]
    (vec (map-indexed
          (fn [i ch] {:tok/type (classify-json-chunk chunks i ch) :tok/text ch})
          chunks))))

(defn- tokenize-tex
  [text]
  (mapv (fn [tok] {:tok/type (classify-tex tok) :tok/text tok})
        (re-seq tex-re text)))

(defn tokenize
  "Tokenize text losslessly according to fmt (:edn :clojure :json :json-ld)."
  [fmt text]
  (let [s (or text "")]
    (if (empty? s)
      []
      (case (normalize-format fmt)
        :edn (tokenize-edn s)
        :json (tokenize-json s)
        :latex (tokenize-tex s)
        (tokenize-edn s)))))

(defn tokens-text
  "Reconstruct exact source string from token vector."
  [tokens]
  (apply str (map :tok/text tokens)))

(defn valid-tokens?
  "Return true when tokens satisfy the Tokens Malli schema."
  [tokens]
  (m/validate Tokens tokens))
