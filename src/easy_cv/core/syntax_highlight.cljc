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

(def ^:private html-re
  (re-pattern
   (str "(?:<!--[\\s\\S]*?-->)|"
        "(?:<\\/?[A-Za-z][A-Za-z0-9:-]*)|"
        "(?:\\/?>)|"
        "(?:\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')|"
        "(?:[A-Za-z_:][A-Za-z0-9_.:-]*(?=\\s*=))|"
        "[\\{\\}\\[\\];:=]|\\s+|[\\s\\S]")))

(def ^:private md-re
  (re-pattern
   (str "(?:^#{1,6}[^\\n]*)|"
        "(?:`[^`\\n]+`)|"
        "(?:\\[[^\\]]+\\]\\([^)]+\\))|"
        "(?:\\*\\*[^*\\n]+\\*\\*)|"
        "\\s+|[\\s\\S]")))

(def ^:private kv-re
  (re-pattern
   (str "(?:[#%][^\\n]*)|"
        "(?:@[A-Za-z]+)|"
        "(?:\"(?:\\\\.|[^\"\\\\])*\")|"
        "(?:[A-Za-z0-9_./-]+(?=\\s*[:=]))|"
        "\\b(?:true|false|null)\\b|"
        "[+-]?\\d+(?:\\.\\d+)?|"
        "[\\{\\}\\[\\]:=,]|\\s+|[\\s\\S]")))

(defn normalize-format
  "Normalize editor/inspector format keywords to highlighter dialects."
  [fmt]
  (case fmt
    (:edn :clojure :clj :cljs) :edn
    (:json :json-ld :csl-json :json-schema) :json
    (:latex :tex) :latex
    (:html :htm) :html
    (:markdown :md) :markdown
    (:yaml :yml :bibtex :bib) :text-kv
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

(defn- classify-html
  [s]
  (cond
    (str/starts-with? s "<!--") :comment
    (or (str/starts-with? s "<") (#{">" "/>"} s)) :tag
    (or (str/starts-with? s "\"") (str/starts-with? s "'")) :string
    (contains? #{"{" "}" "[" "]"} s) :bracket
    (contains? #{";" ":" "="} s) :punctuation
    (str/blank? s) :whitespace
    (re-matches #"[A-Za-z_:][A-Za-z0-9_.:-]*" s) :key
    :else :plain))

(defn- classify-md
  [s]
  (cond
    (str/starts-with? s "#") :keyword
    (str/starts-with? s "`") :string
    (str/starts-with? s "[") :tag
    (str/starts-with? s "**") :special
    (str/blank? s) :whitespace
    :else :plain))

(defn- classify-kv
  [s]
  (cond
    (or (str/starts-with? s "#") (str/starts-with? s "%")) :comment
    (str/starts-with? s "@") :keyword
    (str/starts-with? s "\"") :string
    (#{"true" "false" "null"} s) :boolean
    (contains? #{"{" "}" "[" "]"} s) :bracket
    (contains? #{":" "=" ","} s) :punctuation
    (str/blank? s) :whitespace
    (number-token? s) :number
    (re-matches #"[A-Za-z0-9_./-]+" s) :key
    :else :plain))

(defn- tokenize-with
  [re classify-fn text]
  (mapv (fn [tok] {:tok/type (classify-fn tok) :tok/text tok})
        (re-seq re text)))

(defn- tokenize-json
  [text]
  (let [chunks (vec (re-seq json-re text))]
    (vec (map-indexed
          (fn [i ch] {:tok/type (classify-json-chunk chunks i ch) :tok/text ch})
          chunks))))

(defn tokenize
  "Tokenize text losslessly according to fmt."
  [fmt text]
  (let [s (or text "")]
    (if (empty? s)
      []
      (case (normalize-format fmt)
        :edn (tokenize-with edn-re classify-edn s)
        :json (tokenize-json s)
        :latex (tokenize-with tex-re classify-tex s)
        :html (tokenize-with html-re classify-html s)
        :markdown (tokenize-with md-re classify-md s)
        :text-kv (tokenize-with kv-re classify-kv s)
        (tokenize-with edn-re classify-edn s)))))

(defn tokens-text
  "Reconstruct exact source string from token vector."
  [tokens]
  (apply str (map :tok/text tokens)))

(defn valid-tokens?
  "Return true when tokens satisfy the Tokens Malli schema."
  [tokens]
  (m/validate Tokens tokens))
