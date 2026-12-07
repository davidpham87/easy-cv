(ns easy-cv.ui.components.layout
  "Reusable Reagent layout containers and MD3 split-view primitives."
  (:require [clojure.string :as str]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]
            [reagent.core :as r]))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn page-container
  "Renders the full-viewport top-level MD3 surface container."
  [props & children]
  (let [base (cls "h-dvh w-full flex overflow-hidden antialiased"
                  t/bg-page t/text-primary (:class props))]
    (into [:div (assoc (dissoc props :class) :class base)] children)))

(defn container
  "Renders a centered horizontal container."
  [props & children]
  (let [base (cls "container mx-auto px-4 md:px-6" (:class props))]
    (into [:div (assoc (dissoc props :class) :class base)] children)))

(defn section
  "Renders a padded vertical section element."
  [props & children]
  (let [base (cls "py-8" (:class props))]
    (into [:section (assoc (dissoc props :class) :class base)] children)))

(defn grid
  "Renders a responsive CSS grid container with staggered MD3 enter."
  [props & children]
  (let [base (cls "grid gap-6 m3-stagger" (:class props))]
    (into [:div (assoc (dissoc props :class) :class base)] children)))

(defn flex-row
  "Renders a vertically centered flex row."
  [props & children]
  (let [base (cls "flex items-center" (:class props))]
    (into [:div (assoc (dissoc props :class) :class base)] children)))

(defn flex-col
  "Renders a vertical flex column."
  [props & children]
  (let [base (cls "flex flex-col" (:class props))]
    (into [:div (assoc (dissoc props :class) :class base)] children)))

(defn header
  "Renders a view header element."
  [props & children]
  (let [base (cls "mb-6 m3-enter" (:class props))]
    (into [:header (assoc (dissoc props :class) :class base)] children)))

(defn main
  "Renders the primary scrollable MD3 content area."
  [props & children]
  (let [base (cls "flex-grow flex flex-col overflow-hidden relative"
                  "m3-panel-enter" (:class props))]
    (into [:main (assoc (dissoc props :class) :class base)] children)))

(def ^:private split-ratios
  {:1-1 ["w-full lg:w-1/2" "w-full lg:w-1/2"]
   :2-1 ["w-full lg:w-2/3" "w-full lg:w-1/3"]
   :1-2 ["w-full lg:w-1/3" "w-full lg:w-2/3"]
   :1-3 ["w-full lg:w-1/4" "w-full lg:w-3/4"]})

(defn- mobile-tab-bar
  [active-tab left-label right-label on-select]
  (let [btn-cls (fn [active?]
                  (if active?
                    (cls "w-full min-h-10 px-3 py-2 rounded-full text-sm"
                         "font-semibold m3-interactive shadow-sm"
                         t/md-secondary-container t/md-on-secondary-container)
                    (cls "w-full min-h-10 px-3 py-2 rounded-full text-sm"
                         "font-medium m3-interactive bg-transparent opacity-80"
                         "hover:opacity-100" t/text-secondary)))]
    [:div {:class (cls "sticky top-0 z-10 shrink-0 lg:hidden print:hidden"
                       "px-3 py-2 border-b" t/bg-toolbar t/md-outline-variant)}
     [:div {:role "tablist"
            :aria-label "Panel switcher"
            :data-testid "split-view-tabs"
            :class (cls "grid grid-cols-2 gap-1 p-1 rounded-full border"
                        t/md-surface-container t/md-outline-variant)}
      [:button {:type "button"
                :role "tab"
                :aria-selected (= active-tab :left)
                :data-testid "split-view-tab-left"
                :class (btn-cls (= active-tab :left))
                :on-click #(on-select :left)}
       left-label]
      [:button {:type "button"
                :role "tab"
                :aria-selected (= active-tab :right)
                :data-testid "split-view-tab-right"
                :class (btn-cls (= active-tab :right))
                :on-click #(on-select :right)}
       right-label]]]))

(defn- desktop-mode-bar
  [active-mode left-label right-label on-select]
  (let [btn-cls (fn [active?]
                  (if active?
                    (cls "px-3 py-1 rounded-full text-xs font-semibold"
                         "m3-interactive shadow-sm"
                         t/md-secondary-container t/md-on-secondary-container)
                    (cls "px-3 py-1 rounded-full text-xs font-medium"
                         "m3-interactive bg-transparent opacity-80"
                         "hover:opacity-100" t/text-secondary)))]
    [:div {:class (cls "hidden lg:flex items-center justify-end shrink-0"
                       "print:hidden px-4 py-1.5 border-b"
                       t/bg-toolbar t/md-outline-variant)}
     [:div {:role "group"
            :aria-label "Layout mode"
            :data-testid "split-view-desktop-mode"
            :class (cls "inline-flex items-center gap-1 p-0.5 rounded-full"
                        "border" t/md-surface-container t/md-outline-variant)}
      [:button {:type "button"
                :aria-pressed (= active-mode :split)
                :data-testid "split-view-mode-split"
                :class (btn-cls (= active-mode :split))
                :on-click #(on-select :split)}
       "Split"]
      [:button {:type "button"
                :aria-pressed (= active-mode :left)
                :data-testid "split-view-mode-left"
                :class (btn-cls (= active-mode :left))
                :on-click #(on-select :left)}
       left-label]
      [:button {:type "button"
                :aria-pressed (= active-mode :right)
                :data-testid "split-view-mode-right"
                :class (btn-cls (= active-mode :right))
                :on-click #(on-select :right)}
       right-label]]]))

(defn split-view
  "Renders a responsive MD3 two-pane view: tabbed below lg, split/focus on lg+."
  [{:keys [ratio left-label right-label default-mobile-tab]
    :or {ratio :1-2
         left-label "Workspace"
         right-label "Details"
         default-mobile-tab :left}}
   left right]
  (r/with-let [mobile-tab (r/atom (or default-mobile-tab :left))
               desktop-mode (r/atom :split)]
    (let [[left-w right-w] (get split-ratios ratio (:1-2 split-ratios))
          tab @mobile-tab
          mode @desktop-mode
          left-mobile-cls (if (= tab :left) "block" "hidden")
          right-mobile-cls (if (= tab :right) "block" "hidden")
          left-desktop-cls (case mode
                             :left "lg:block lg:w-full"
                             :right "lg:hidden"
                             (cls "lg:block lg:flex-none lg:border-r" left-w))
          right-desktop-cls (case mode
                              :right "lg:block lg:w-full"
                              :left "lg:hidden"
                              (cls "lg:block lg:flex-none" right-w))]
      [:div {:class "flex flex-col h-full w-full overflow-hidden"}
       (mobile-tab-bar tab left-label right-label #(reset! mobile-tab %))
       (desktop-mode-bar mode left-label right-label #(reset! desktop-mode %))
       [:div {:class (cls "flex flex-col lg:flex-row flex-1 min-h-0"
                          "w-full overflow-hidden")}
        [:div {:class (cls "flex-1 min-h-0 h-full overflow-auto m3-panel-enter"
                           t/md-surface-container t/md-outline-variant
                           left-mobile-cls left-desktop-cls)}
         left]
        [:div {:class (cls "flex-1 min-h-0 h-full overflow-auto m3-panel-enter"
                           "print:block print:w-full"
                           right-mobile-cls right-desktop-cls)}
         right]]])))

(defn create-panel
  "Creates a Reagent component that dispatches :init-event on mount."
  [{:keys [display-name init-event render-fn]}]
  (r/create-class
   {:display-name (or display-name "panel")
    :component-did-mount (when init-event #(rf/dispatch init-event))
    :reagent-render render-fn}))
