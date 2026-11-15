(ns easy-cv.ui.components.code-colors
  "Syntax-colored code editor overlay preserving native textarea semantics."
  (:require [clojure.string :as str]
            [easy-cv.core.syntax-highlight :as sh]
            [easy-cv.ui.theme :as t]))

(def token-color-vars
  "Map from syntax token type keywords to theme-driven CSS color vars."
  {:keyword "var(--syntax-keyword)"
   :key "var(--syntax-key)"
   :string "var(--syntax-string)"
   :number "var(--syntax-number)"
   :boolean "var(--syntax-boolean)"
   :comment "var(--syntax-comment)"
   :tag "var(--syntax-tag)"
   :special "var(--syntax-tag)"
   :bracket "var(--syntax-bracket)"
   :punctuation "var(--syntax-comment)"
   :symbol "var(--text-primary)"
   :whitespace "inherit"
   :plain "var(--text-primary)"})

(defn- token-style
  [ttype]
  (let [col (get token-color-vars ttype "var(--text-primary)")]
    (cond-> {:color col}
      (#{:keyword :key :boolean :special} ttype)
      (assoc :fontWeight "600"))))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- highlight-pre-text
  "Render colored token spans inside aria-hidden underlay <pre>."
  [fmt text pad-cls min-h-cls]
  (let [src (or text "")
        tokens (sh/tokenize fmt src)
        trailing? (or (empty? src) (str/ends-with? src "\n"))]
    [:pre {:aria-hidden "true"
           :data-testid "code-highlight-layer"
           :class (cls "col-start-1 row-start-1 m-0 font-mono text-xs"
                       "leading-6 whitespace-pre-wrap break-words"
                       "pointer-events-none select-none overflow-hidden"
                       pad-cls min-h-cls t/text-primary)}
     (map-indexed
      (fn [idx {:tok/keys [type text]}]
        ^{:key idx}
        [:span {:data-token (name type) :style (token-style type)} text])
      tokens)
     (when trailing? [:span " "])]))

(defn- textarea-attrs
  "Build attributes for transparent overlay textarea synced with <pre>."
  [{:keys [format value on-change read-only? testid pad-cls min-h-cls
           extra-cls]}]
  (let [fmt (or format :edn)]
    (cond-> {:spellCheck false
             :readOnly (boolean read-only?)
             :data-syntax-format (name (sh/normalize-format fmt))
             :class (cls "code-overlay-ta col-start-1 row-start-1 relative"
                         "z-10 w-full h-full m-0 bg-transparent font-mono"
                         "text-xs leading-6 whitespace-pre-wrap break-words"
                         "resize-none overflow-hidden focus:outline-none"
                         "caret-[var(--text-primary)]"
                         pad-cls min-h-cls extra-cls)
             :value (or value "")
             :on-change #(when on-change (on-change (.. % -target -value)))}
      testid (assoc :data-testid testid))))

(defn highlighted-textarea
  "Render a transparent overlay textarea synced over syntax-colored <pre>."
  [{:keys [format value pad-cls min-h-cls bg-cls] :as props}]
  (let [fmt (or format :edn)
        pad (or pad-cls "p-3")
        mh (or min-h-cls "min-h-64")]
    [:div {:class (cls "relative grid flex-1 min-w-0" (or bg-cls t/bg-input))}
     [highlight-pre-text fmt value pad mh]
     [:textarea (textarea-attrs (assoc props :pad-cls pad :min-h-cls mh))]]))
