(ns easy-cv.core.syntax-highlight
  "Pure lossless syntax tokenizer registering dialects on cljs-components."
  (:require [cljs-components.headless.syntax :as cc-syntax]
            [clojure.string :as str]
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

(defmethod cc-syntax/normalize-format :latex [_] :latex)
(defmethod cc-syntax/normalize-format :tex [_] :latex)
(defmethod cc-syntax/normalize-format :html [_] :html)
(defmethod cc-syntax/normalize-format :htm [_] :html)
(defmethod cc-syntax/normalize-format :markdown [_] :markdown)
(defmethod cc-syntax/normalize-format :md [_] :markdown)
(defmethod cc-syntax/normalize-format :yaml [_] :text-kv)
(defmethod cc-syntax/normalize-format :yml [_] :text-kv)
(defmethod cc-syntax/normalize-format :bibtex [_] :text-kv)
(defmethod cc-syntax/normalize-format :bib [_] :text-kv)
(defmethod cc-syntax/normalize-format :csl-json [_] :json)
(defmethod cc-syntax/normalize-format :text-kv [_] :text-kv)

(defn normalize-format
  "Normalize editor/inspector format keywords to highlighter dialects.
  Falls back to :edn when cljs-components returns :plain for unknown formats."
  [fmt]
  (let [norm (cc-syntax/normalize-format fmt)]
    (if (= norm :plain) :edn norm)))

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

(defn- tokenize-src
  [re classify-fn src]
  (let [s (or src "")]
    (if (empty? s) [] (tokenize-with re classify-fn s))))

(defmethod cc-syntax/tokenize-format :latex [_ src]
  (tokenize-src tex-re classify-tex src))

(defmethod cc-syntax/tokenize-format :html [_ src]
  (tokenize-src html-re classify-html src))

(defmethod cc-syntax/tokenize-format :markdown [_ src]
  (tokenize-src md-re classify-md src))

(defmethod cc-syntax/tokenize-format :text-kv [_ src]
  (tokenize-src kv-re classify-kv src))

(defn tokenize
  "Tokenize text losslessly according to fmt.
  Handles :edn locally to preserve ##Inf/##-Inf/##NaN :tag matching without
  overriding cljs-components' built-in :edn defmethod; delegates all other
  dialects through cljs-components.headless.syntax/tokenize."
  [fmt text]
  (let [s (or text "")
        norm (normalize-format fmt)]
    (cond
      (empty? s) []
      (= :edn norm) (tokenize-with edn-re classify-edn s)
      :else (cc-syntax/tokenize norm s))))

(defn tokens-text
  "Reconstruct exact source string from token vector."
  [tokens]
  (apply str (map :tok/text tokens)))

(defn valid-tokens?
  "Return true when tokens satisfy the Tokens Malli schema."
  [tokens]
  (m/validate Tokens tokens))
