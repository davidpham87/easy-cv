(ns easy-cv.ui.components.common
  "Reusable Reagent UI primitives styled with MD3 surfaces and theme vars."
  (:require [cljs-components.headless.tabs :as cc-tabs]
            [cljs-components.headless.text-input :as cc-ti]
            [cljs-components.style.core :as cc-style]
            [cljs-components.style.unstyled]
            [cljs-components.ui.badge :as cc-badge]
            [cljs-components.ui.button :as cc-btn]
            [cljs-components.ui.card :as cc-card]
            [cljs-components.ui.code-view :as cc-code]
            [cljs-components.ui.form :as cc-form]
            [cljs-components.ui.table :as cc-table]
            [cljs-components.ui.text-input :as cc-in]
            [clojure.string :as str]
            [easy-cv.core.syntax-highlight]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(def ^:private button-sizes
  {:xs (cls "text-xs px-3 py-1 rounded-full font-medium m3-interactive"
            t/bg-button-xs t/bg-button-xs-hover t/text-button)
   :sm (cls "py-1.5 px-4 text-sm font-medium rounded-full border"
            t/md-outline-variant "m3-interactive")
   :md (cls "py-2 px-5 text-sm font-semibold rounded-full border"
            t/md-outline-variant "m3-interactive")})

(def ^:private button-variants
  {:primary (cls t/bg-button-primary t/bg-button-primary-hover
                 t/text-button-primary)
   :danger (cls t/bg-button-danger t/bg-button-danger-hover "text-white")
   :tonal (cls "cv-tonal-active" t/bg-button-hover)
   :default (cls t/bg-button t/bg-button-hover t/text-button)})

(defn- button-classes
  [variant disabled? size]
  (let [sz (get button-sizes (or size :md) (:md button-sizes))
        v-cls (if disabled?
                (cls t/bg-button-disabled t/text-disabled
                     "cursor-not-allowed opacity-60")
                (if (and (= size :xs) (nil? variant))
                  ""
                  (get button-variants (or variant :default)
                       (:default button-variants))))]
    (cls sz v-cls)))

(defn button
  "Renders a MD3 pill button (:variant :primary/:danger/:tonal, :size)."
  [props & children]
  (let [{:keys [variant disabled class size]} props
        clean (dissoc props :variant :class :size)
        final-cls (cls (button-classes variant disabled size) class)]
    (apply cc-btn/button
           (assoc clean :skin :unstyled :slot-mode :replace
                  :slots {:root final-cls})
           children)))

(defn button-info
  "Renders a compact informational pill action button."
  [props & children]
  (let [extra (cls "!bg-blue-600 hover:!bg-blue-700 !text-white"
                   (:class props))]
    (into [button (assoc props :size :xs :class extra)] children)))

(defn badge
  "Renders a MD3 tonal status or tag chip."
  [props & children]
  (let [base (cls "inline-flex items-center px-2.5 py-0.5 rounded-full"
                  "text-xs font-medium border m3-tonal-surface"
                  t/text-secondary t/md-outline-variant (:class props))]
    (apply cc-badge/badge
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:root base})
           children)))

(defn help-button
  "Renders a subtle circular MD3 help icon link."
  [{:keys [href title aria-label class]}]
  (let [help-cls (cls "inline-flex items-center justify-center rounded-full"
                      "w-7 h-7 opacity-70 hover:opacity-100 m3-interactive"
                      t/text-secondary class)]
    (cc-btn/help-button {:href href
                         :title title
                         :aria-label aria-label
                         :skin :unstyled
                         :slot-mode :replace
                         :slots {:root help-cls}})))

(defn- emit-change!
  [on-change on-change-event input-type e]
  (when on-change (on-change e))
  (when on-change-event
    (let [target (.-target e)
          v (if (= input-type "checkbox")
              (.-checked target)
              (.-value target))]
      (rf/dispatch (conj on-change-event v)))))

(defn input
  "Renders an MD3 outlined input with optional :on-change-event."
  [{:keys [value on-change on-change-event placeholder class checked]
    input-type :type :as props}]
  (let [base (cls "cv-field w-full rounded-xl px-3 py-1.5 focus:ring-1"
                  "focus-visible:outline-2 focus-visible:outline-offset-2"
                  t/ring-focus class)
        clean (dissoc props :class :value :on-change :on-change-event
                      :placeholder :type :checked)
        on-chg #(emit-change! on-change on-change-event input-type %)]
    [:input (assoc clean :class base :type (or input-type "text")
                   :value value :checked checked
                   :placeholder placeholder :on-change on-chg)]))

(defn select
  "Renders an MD3 outlined select dropdown."
  [props & children]
  (let [{:keys [on-change on-change-event class value]} props
        base (cls "cv-field px-3 py-1.5 rounded-xl cursor-pointer"
                  "focus-visible:outline-2 focus-visible:outline-offset-2"
                  class)
        clean (dissoc props :class :value :on-change :on-change-event)]
    (into [:select (assoc clean
                          :class base
                          :value value
                          :on-change #(emit-change! on-change
                                                    on-change-event
                                                    "select" %))]
          children)))

(defn- textarea-namespaced-props
  [props]
  (into {} (filter (fn [[k _]]
                     (and (keyword? k) (#{"input" "rf"} (namespace k))))
                   props)))

(defn- textarea-flag-props
  [{:keys [disabled readOnly read-only required maxLength max-length]}]
  (let [ro (if (some? readOnly) readOnly read-only)
        ml (if (some? maxLength) maxLength max-length)]
    (cond-> {}
      (some? disabled) (assoc :input/disabled? (boolean disabled))
      (some? ro) (assoc :input/read-only? (boolean ro))
      (some? required) (assoc :input/required? (boolean required))
      (some? ml) (assoc :input/max-length ml))))

(defn- compose-commit
  [on-change-event on-commit]
  (when (or on-change-event on-commit)
    (fn [v]
      (when on-change-event
        (rf/dispatch (conj on-change-event v)))
      (when on-commit (on-commit v)))))

(defn textarea-ctrl-props
  "Maps HTML/common textarea props to cljs-components controller props."
  [{:keys [id name value placeholder aria-label on-change-event
           on-commit on-key-down] :as props}
   final-cls]
  (let [commit-fn (compose-commit on-change-event on-commit)]
    (cond-> (merge (textarea-namespaced-props props)
                   (textarea-flag-props props)
                   {:input/type :textarea :skin :unstyled
                    :slot-mode :replace :slots {:root final-cls}})
      id (assoc :input/id id)
      name (assoc :input/name name)
      (contains? props :value) (assoc :input/value value)
      placeholder (assoc :input/placeholder placeholder)
      aria-label (assoc :input/aria-label aria-label)
      commit-fn (assoc :on-commit commit-fn)
      on-key-down (assoc :on-key-down on-key-down))))

(defn textarea-extra-attrs
  "Extracts DOM attributes not forwarded by cljs-components build-input-attrs."
  [props]
  (let [dropped #{:class :value :placeholder :id :name :disabled
                  :readOnly :read-only :required :maxLength :max-length
                  :aria-label :on-change :on-change-event :on-commit
                  :on-key-down :on-focus :on-blur :on-composition-start
                  :on-composition-end :auto-grow? :skin :slot-mode :slots}]
    (into {}
          (remove (fn [[k _]]
                    (or (contains? dropped k)
                        (and (keyword? k)
                             (#{"input" "rf"} (namespace k)))))
                  props))))

(defn- wrap-textarea-handlers
  [handlers on-change]
  (if on-change
    (let [base-chg (:on-change handlers)]
      (assoc handlers :on-change (fn [^js e] (base-chg e) (on-change e))))
    handlers))

(defn textarea
  "IME-safe MD3 textarea via with-input-controller + make-ctrl-attrs so
  :data-testid, :style, caller :aria-describedby, and DOM :on-change stay
  intact. Wires :on-change-event via :on-commit for IME/Escape consistency."
  [{:keys [class on-change] :as props}]
  (let [base (cls "cv-field w-full rounded-2xl p-3.5 font-mono text-sm"
                  "focus:ring-1 focus-visible:outline-2"
                  "focus-visible:outline-offset-2"
                  t/ring-focus class)
        ta-props (textarea-ctrl-props props base)
        extra (textarea-extra-attrs props)]
    (cc-in/with-input-controller
     ta-props
     (fn [st handlers]
       (let [slots (cc-style/resolve-slots ta-props :textarea st)
             s-state (cc-ti/build-slot-state st ta-props)
             s-attrs (cc-style/slot-attrs slots :root s-state)
             h (wrap-textarea-handlers handlers on-change)]
         [:textarea (cc-in/make-ctrl-attrs st ta-props h s-attrs extra)])))))

(defn pre-block
  "Renders a preformatted scrollable MD3 code surface."
  [{:keys [content class aria-label code-format]}]
  (let [base (cls "w-full border rounded-2xl p-4 font-mono text-sm"
                  "overflow-auto m3-tonal-surface" t/text-code
                  t/md-outline-variant class)]
    (cc-code/code-pre {:code/format (or code-format :edn)
                       :code/text (str (or content ""))
                       :aria-label (or aria-label "Code block")
                       :skin :unstyled
                       :slot-mode :replace
                       :slots {:root base :code ""}})))

(defn card
  "Renders a MD3 elevated tonal card container."
  [props & children]
  (let [base (cls "rounded-2xl border p-5 m3-card-elevated m3-enter"
                  "m3-hover-lift" t/text-primary t/md-outline-variant
                  (:class props))]
    (apply cc-card/card
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:root base})
           children)))

(defn table-container
  "Renders a horizontally scrollable MD3 table container."
  [props & children]
  (let [base (cls "overflow-x-auto rounded-2xl border m3-card-elevated"
                  "m3-enter" t/bg-table-body t/md-outline-variant
                  (:class props))]
    (apply cc-table/table-container
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:container base})
           children)))

(defn table
  "Renders a styled table."
  [props & children]
  (let [base (cls "min-w-full divide-y" t/border-subtle (:class props))]
    (apply cc-table/table
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:table base})
           children)))

(defn thead
  "Renders a table header."
  [props & children]
  (let [base (cls t/bg-table-head (:class props))]
    (apply cc-table/thead
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:thead base})
           children)))

(defn tbody
  "Renders a table body."
  [props & children]
  (let [base (cls "divide-y" t/bg-table-body t/border-subtle
                  (:class props))]
    (apply cc-table/tbody
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:tbody base})
           children)))

(defn tr
  "Renders a table row with smooth hover highlight."
  [props & children]
  (let [base (cls "transition-colors" t/bg-table-row-hover
                  (:class props))]
    (apply cc-table/tr
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:tr base})
           children)))

(defn th
  "Renders a table header cell."
  [props & children]
  (let [base (cls "px-4 py-2.5 text-left text-xs font-semibold uppercase"
                  "tracking-wider" t/text-accent (:class props))]
    (apply cc-table/th
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:th base})
           children)))

(defn td
  "Renders a table data cell."
  [props & children]
  (let [base (cls "px-4 py-2 whitespace-nowrap text-sm"
                  t/text-primary (:class props))]
    (apply cc-table/td
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {:td base})
           children)))

(defn page-header
  "Renders an MD3 headline page header with optional right actions."
  [first-arg & more]
  (let [[opts text children] (if (map? first-arg)
                               [first-arg (first more) (rest more)]
                               [{} first-arg more])
        heading-tag (or (:as opts) :h1)]
    (into [:div {:class (cls "cv-header-row mb-6 pb-3 border-b"
                             t/md-outline-variant (:class opts))}
           [heading-tag {:class (cls "text-2xl font-bold tracking-tight"
                                     t/text-accent)} text]]
          children)))

(defn section-header
  "Renders an MD3 section header with optional right actions."
  [text & children]
  (into [:div {:class "cv-header-row mb-4"}
         [:h3 {:class (cls "text-lg font-semibold tracking-tight"
                           t/text-accent)} text]]
        children))

(defn label
  "Renders an MD3 form field label. Supports (label text) and (label props & children)."
  ([text]
   (label {} text))
  ([props & children]
   (let [p (if (map? props) props {})
         kids (if (map? props) children (cons props children))
         base (cls "block text-xs font-semibold uppercase tracking-wide"
                   "mb-1.5" t/text-secondary (:class p))]
     (apply cc-form/label
            (assoc (dissoc p :class) :skin :unstyled :slot-mode :replace
                   :slots {:root base})
            kids))))

(defn- handle-tab-keydown
  [tabs idx on-change ^js e]
  (let [k (.-key e)
        items (mapv #(assoc % :tab/id (or (:tab/id %) (:id %))) tabs)
        cur-id (:tab/id (nth items idx nil))
        res (cc-tabs/on-key-down {:tabs/id "ecv" :tabs/active-id cur-id
                                  :tabs/focused-id cur-id
                                  :tabs/activation :auto}
                                 items k :horizontal)]
    (when (:prevent-default? res)
      (.preventDefault e)
      (let [next-tid (:focus-id res)
            next-idx (first (keep-indexed
                             #(when (= (:tab/id %2) next-tid) %1) items))]
        (when on-change (on-change next-tid))
        (when-let [tablist (.. e -currentTarget (closest "[role='tablist']"))]
          (let [btns (.querySelectorAll tablist "[role='tab']")]
            (when-let [target (and next-idx (aget btns next-idx))]
              (.focus target))))))))

(defn- tab-item-view
  [tab idx tabs active-tab-id on-change]
  (let [tid (or (:tab/id tab) (:id tab))
        lbl (or (:tab/label tab) (:label tab))
        on-close (or (:tab/on-close tab) (:on-close tab))
        active? (= tid active-tab-id)
        wrap-cls (cls "flex items-center border-t border-l border-r"
                      "rounded-t-xl min-w-fit m3-interactive"
                      (if active?
                        (cls t/bg-card t/border-default t/text-accent
                             "-mb-px z-10")
                        (cls t/bg-input "border-transparent"
                             t/text-secondary "opacity-75")))]
    [:div {:class wrap-cls}
     [:button {:type "button"
               :role "tab"
               :aria-selected active?
               :tab-index (if active? 0 -1)
               :class (cls "px-4 py-2 cursor-pointer whitespace-nowrap"
                           "font-medium text-sm bg-transparent border-0"
                           "focus-visible:outline-2 focus-visible:outline-offset-2")
               :on-click #(when on-change (on-change tid))
               :on-key-down #(handle-tab-keydown tabs idx on-change %)}
      lbl]
     (when on-close
       [:button {:type "button"
                 :aria-label (str "Close " lbl)
                 :class (cls "mr-2 p-0.5 rounded-full hover:bg-white/10"
                             t/text-muted "hover:text-red-400")
                 :on-click (fn [e] (.stopPropagation e) (on-close tid))}
        [:span {:aria-hidden "true" :class "text-xs font-bold leading-none"} "x"]])]))

(defn tabs
  "Renders a horizontal MD3 tab bar with optional close and add actions."
  [{:keys [tabs active-tab-id on-change on-add class aria-label]}]
  (let [tabs-vec (vec tabs)]
    [:div {:class (cls "flex items-center space-x-2 border-b"
                       t/md-outline-variant class)}
     [:div {:role "tablist"
            :aria-label (or aria-label "Tabs")
            :class "flex-grow flex items-center space-x-1 overflow-x-auto px-1"}
      (map-indexed
       (fn [idx tab]
         ^{:key (str (or (:tab/id tab) (:id tab)))}
         [tab-item-view tab idx tabs-vec active-tab-id on-change])
       tabs-vec)]
     (when on-add
       [:button {:type "button"
                 :aria-label "Add tab"
                 :class (cls "px-3 py-1.5 rounded-full font-bold text-sm"
                             "leading-none mb-1 m3-interactive" t/bg-button-xs
                             t/bg-button-xs-hover t/text-button)
                 :on-click on-add
                 :title "Add New"}
        "+"])]))

(defn nav-tabs
  "Renders secondary horizontal MD3 navigation tabs."
  [{:keys [tabs active-tab-id on-change class]}]
  [:div {:class (cls "flex flex-row space-x-2 border-b px-4 py-1.5"
                     "shrink-0" t/md-outline-variant t/bg-toolbar class)}
   (for [tab tabs]
     (let [tid (or (:tab/id tab) (:id tab))
           lbl (or (:tab/label tab) (:label tab))
           active? (= tid active-tab-id)
           btn-cls (cls "px-3.5 py-2 rounded-full text-sm font-medium"
                        "m3-interactive"
                        (if active?
                          "cv-tonal-active"
                          (cls "bg-transparent opacity-80 hover:opacity-100"
                               t/text-secondary)))]
       ^{:key (str tid)}
       [:button {:type "button"
                 :class btn-cls
                 :on-click #(when on-change (on-change tid))}
        lbl]))])
