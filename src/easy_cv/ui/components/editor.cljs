(ns easy-cv.ui.components.editor
  "Polymorphic code editor component with line numbers and diagnostics."
  (:require [clojure.string :as str]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]
            [reagent.core :as r]))

(def editor-formats
  "Supported source formats for CV editing."
  [{:fmt/key :edn :fmt/label "EDN"}
   {:fmt/key :yaml :fmt/label "YAML"}
   {:fmt/key :json-ld :fmt/label "JSON-LD"}
   {:fmt/key :bibtex :fmt/label "BibTeX"}
   {:fmt/key :latex :fmt/label "LaTeX"}])

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- line-count
  [text]
  (max 1 (count (str/split (or text "") #"\n" -1))))

(defn- line-numbers-gutter
  [text]
  [:div {:aria-hidden "true"
         :class (cls "select-none text-right pr-3 py-3 font-mono text-xs"
                     "leading-6 border-r shrink-0"
                     t/bg-sidebar t/text-muted t/border-subtle)}
   (for [n (range 1 (inc (line-count text)))]
     ^{:key n}
     [:div n])])

(defn- diagnostic-badge
  [diag]
  (let [sev (:diag/severity diag)
        line (:diag/line diag)
        msg (:diag/message diag)
        tone (if (= :error sev)
               "bg-red-950/60 text-red-300 border-red-700"
               "bg-amber-950/60 text-amber-200 border-amber-700")]
    [:div {:class (cls "px-2 py-1 rounded border text-xs font-mono" tone)}
     (str (if line (str "L" line " ") "") msg)]))

(defn- diagnostics-bar
  [diagnostics]
  (if (seq diagnostics)
    [:div {:class (cls "flex flex-wrap gap-2 p-2 border-t"
                       t/bg-toolbar t/border-subtle)}
     (for [[idx d] (map-indexed vector diagnostics)]
       ^{:key idx}
       [diagnostic-badge d])]
    [:div {:class (cls "px-3 py-1.5 border-t text-xs font-mono"
                       "text-emerald-400" t/bg-toolbar t/border-subtle)}
     "OK: Valid"]))

(defn- toolbar-actions
  [on-apply apply-label expanded? on-toggle-expand]
  [:div {:class "flex items-center gap-2"}
   (when on-toggle-expand
     [common/button {:size :xs :data-testid "editor-toggle-expand-btn"
                     :aria-pressed (boolean expanded?)
                     :on-click on-toggle-expand}
      (if expanded? "Compact (21L)" "Expand Full")])
   (when on-apply
     [common/button {:variant :primary :size :sm :on-click on-apply}
      (or apply-label "Apply")])])

(defn- editor-toolbar
  [{:editor/keys [format formats on-format-change on-apply apply-label
                  expanded? on-toggle-expand]}]
  (let [fmts (or formats editor-formats)]
    [:div {:role "toolbar"
           :aria-label "Editor actions"
           :class (cls "flex items-center justify-between px-3 py-2 border-b"
                       t/bg-toolbar t/border-subtle)}
     [common/select
      (assoc {:data-testid "editor-format-select"
              :aria-label "Editor format"
              :on-change #(when on-format-change
                            (on-format-change
                             (keyword (.. % -target -value))))}
             :value (name (or format :edn)))
      (for [{:fmt/keys [key label]} fmts]
        ^{:key key} [:option (assoc {} :value (name key)) label])]
     [toolbar-actions on-apply apply-label expanded? on-toggle-expand]]))

(defmulti render-editor
  "Polymorphic editor view dispatching on :editor/engine (default :textarea)."
  (fn [props]
    (or (:editor/engine props) :textarea)))

(defmethod render-editor :default
  [{:editor/keys [format text on-change diagnostics read-only? expanded?]
    :as props}]
  (r/with-let [exp? (r/atom (if (some? expanded?) (boolean expanded?) true))]
    (let [fmt (or format :edn)
          wrap-cls (if @exp?
                     "flex flex-1 min-h-64"
                     "flex flex-1 min-h-64 max-h-[32rem] overflow-auto")]
      [:div {:class (cls "flex flex-col border rounded overflow-hidden"
                         t/bg-input t/border-default)}
       [editor-toolbar (assoc props
                              :editor/expanded? @exp?
                              :editor/on-toggle-expand #(swap! exp? not))]
       [:div {:class wrap-cls}
        [line-numbers-gutter text]
        [code-colors/highlighted-textarea
         {:format fmt :value text :on-change on-change
          :read-only? read-only? :pad-cls "p-3" :min-h-cls "min-h-64"
          :bg-cls t/bg-input
          :aria-label (str (str/upper-case (name fmt)) " source code editor")
          :autoCorrect "off"
          :autoCapitalize "none"}]]
       [diagnostics-bar diagnostics]])))

(defn editor-panel
  "Renders the configured polymorphic CV code editor."
  [props]
  [render-editor props])
