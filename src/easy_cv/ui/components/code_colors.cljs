(ns easy-cv.ui.components.code-colors
  "Syntax-colored code editor overlay preserving native textarea semantics."
  (:require [cljs-components.headless.syntax :as cc-syntax]
            [clojure.string :as str]
            [easy-cv.core.syntax-highlight :as sh]
            [easy-cv.ui.theme :as t]
            [reagent.core :as r]))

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
           extra-cls id aria-label aria-describedby aria-invalid
           autoCorrect autoCapitalize]}]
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
      testid (assoc :data-testid testid)
      id (assoc :id id)
      aria-label (assoc :aria-label aria-label)
      aria-describedby (assoc :aria-describedby aria-describedby)
      (some? aria-invalid) (assoc :aria-invalid aria-invalid)
      (some? autoCorrect) (assoc :autoCorrect autoCorrect)
      (some? autoCapitalize) (assoc :autoCapitalize autoCapitalize))))

(defn highlighted-textarea
  "Render a transparent overlay textarea synced over syntax-colored <pre>."
  [{:keys [format value pad-cls min-h-cls bg-cls] :as props}]
  (let [fmt (or format :edn)
        pad (or pad-cls "p-3")
        mh (or min-h-cls "min-h-64")]
    [:div {:class (cls "relative grid flex-1 min-w-0" (or bg-cls t/bg-input))}
     [highlight-pre-text fmt value pad mh]
     [:textarea (textarea-attrs (assoc props :pad-cls pad :min-h-cls mh))]]))

(defn line-count
  "Return total lines (>= 1) in source text."
  [text]
  (cc-syntax/line-count text))

(defn line-gutter
  "Render aligned monospace line numbers matching p-3 / leading-6."
  [text pad-cls]
  [:div {:aria-hidden "true"
         :class (cls "select-none text-right pr-2.5 pl-2 font-mono text-xs"
                     "leading-6 border-r shrink-0" (or pad-cls "py-3")
                     t/bg-sidebar t/text-muted t/md-outline-variant)}
   (for [n (range 1 (inc (line-count text)))]
     ^{:key n} [:div n])])

(defn- box-header
  [fmt lines expanded? on-toggle]
  [:div {:class (cls "flex items-center justify-between px-2.5 py-1 border-b"
                     "text-[0.6875rem] font-mono"
                     t/bg-toolbar t/text-muted t/border-subtle)}
   [:span (str (str/upper-case (name (or fmt :edn))) " · " lines " lines")]
   [:button {:type "button" :data-testid "code-editor-expand-btn"
             :class "underline cursor-pointer hover:opacity-80"
             :on-click on-toggle}
    (if expanded? "Compact" "Expand All")]])

(defn code-editor-box
  "Line-numbered, syntax-colored code editor wrapper for editable or view code."
  [{:keys [format value on-change read-only? testid expanded?
           max-h-cls min-h-cls pad-cls bg-cls
           id aria-label aria-describedby aria-invalid
           autoCorrect autoCapitalize]}]
  (r/with-let [exp? (r/atom (if (some? expanded?) (boolean expanded?) true))]
    (let [lines (line-count value)
          scroll-cls (when-not @exp?
                       (str (or max-h-cls "max-h-80") " overflow-auto"))
          pad (or pad-cls "p-3")]
      [:div {:class (cls "rounded-xl border overflow-hidden"
                         "focus-within:outline-2 focus-within:outline-[var(--md-primary)]"
                         (or bg-cls t/bg-input) t/md-outline-variant)}
       [box-header format lines @exp? #(swap! exp? not)]
       [:div {:class (cls "flex" scroll-cls)}
        [line-gutter value (if (= pad "p-2.5") "py-2.5" "py-3")]
        [highlighted-textarea
         {:format format :value value :on-change on-change
          :read-only? read-only? :testid testid
          :id id :aria-label aria-label
          :aria-describedby aria-describedby :aria-invalid aria-invalid
          :autoCorrect autoCorrect :autoCapitalize autoCapitalize
          :pad-cls pad :min-h-cls (or min-h-cls "min-h-32")
          :bg-cls (or bg-cls t/bg-input)}]]])))
