(ns easy-cv.ui.components.layout
  "Reusable Reagent layout containers and MD3 split-view primitives."
  (:require [cljs-components.headless.split-view :as cc-sv]
            [cljs-components.style.unstyled]
            [cljs-components.ui.layout :as cc-layout]
            [clojure.string :as str]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]
            [reagent.core :as r]))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- wrap-layout
  [f slot-k base-cls props children]
  (let [final-cls (cls base-cls (:class props))]
    (apply f
           (assoc (dissoc props :class) :skin :unstyled :slot-mode :replace
                  :slots {slot-k final-cls})
           children)))

(defn page-container
  "Renders the full-viewport top-level MD3 surface container."
  [props & children]
  (wrap-layout cc-layout/page-container :page
               (cls "h-dvh w-full flex overflow-hidden antialiased"
                    "print:h-auto print:overflow-visible print:block"
                    t/bg-page t/text-primary)
               props children))

(defn container
  "Renders a centered horizontal container."
  [props & children]
  (wrap-layout cc-layout/container :container
               "container mx-auto px-4 md:px-6" props children))

(defn section
  "Renders a padded vertical section element."
  [props & children]
  (wrap-layout cc-layout/section :section "py-8" props children))

(defn grid
  "Renders a responsive CSS grid container with staggered MD3 enter."
  [props & children]
  (wrap-layout cc-layout/grid :grid "grid gap-6 m3-stagger" props children))

(defn flex-row
  "Renders a vertically centered flex row."
  [props & children]
  (wrap-layout cc-layout/flex-row :flex-row "flex items-center"
               props children))

(defn flex-col
  "Renders a vertical flex column."
  [props & children]
  (wrap-layout cc-layout/flex-col :flex-col "flex flex-col" props children))

(defn header
  "Renders a view header element."
  [props & children]
  (wrap-layout cc-layout/header :header "mb-6 m3-enter" props children))

(defn main
  "Renders the primary scrollable MD3 content area."
  [props & children]
  (wrap-layout cc-layout/main :main
               (cls "flex-grow flex flex-col overflow-hidden relative"
                    "print:h-auto print:overflow-visible print:block"
                    "m3-panel-enter")
               props children))

(def ^:private split-ratios
  {:1-1 ["w-full lg:w-1/2" "w-full lg:w-1/2"]
   :2-1 ["w-full lg:w-2/3" "w-full lg:w-1/3"]
   :1-2 ["w-full lg:w-1/3" "w-full lg:w-2/3"]
   :1-3 ["w-full lg:w-1/4" "w-full lg:w-3/4"]})

(defn- tab-btn-cls
  [active? pad-cls text-cls]
  (if active?
    (cls pad-cls "rounded-full font-medium m3-interactive cv-tonal-active"
         text-cls)
    (cls pad-cls "rounded-full font-medium m3-interactive bg-transparent"
         "opacity-80 hover:opacity-100" text-cls t/text-secondary)))

(defn- handle-mobile-tab-keydown
  [target on-select ^js e]
  (when-let [next-side (cc-sv/mobile-tab-key-intent target (.-key e))]
    (.preventDefault e)
    (on-select next-side)
    (when-let [tablist (.. e -currentTarget (closest "[role='tablist']"))]
      (let [next-tid (str "split-view-tab-" (name next-side))]
        (when-let [btn (.querySelector tablist
                                       (str "[data-testid='" next-tid "']"))]
          (.focus btn))))))

(defn- mobile-tab-btn
  [st target label on-select]
  (let [active? (= (:split/mobile-tab st) target)
        attrs (merge (cc-sv/build-mobile-tab-attrs st target)
                     {:data-testid (str "split-view-tab-" (name target))
                      :class (tab-btn-cls active? "w-full min-h-10 px-3 py-2"
                                          "text-sm")
                      :on-click #(on-select target)
                      :on-key-down #(handle-mobile-tab-keydown target
                                                               on-select %)})]
    [:button attrs label]))

(defn- mobile-tab-bar
  [st left-label right-label on-select]
  [:div {:class (cls "sticky top-0 z-10 shrink-0 lg:hidden print:hidden"
                     "px-3 py-2 border-b" t/bg-toolbar t/md-outline-variant)}
   [:div {:role "tablist" :aria-label "Panel switcher"
          :data-testid "split-view-tabs"
          :class "cv-panel grid grid-cols-2 gap-1 p-1 rounded-full"}
    [mobile-tab-btn st :left left-label on-select]
    [mobile-tab-btn st :right right-label on-select]]])

(defn- desktop-mode-btn
  [st target label on-select]
  (let [active? (= (:split/desktop-mode st) target)
        attrs (merge (cc-sv/build-mode-btn-attrs st target)
                     {:data-testid (str "split-view-mode-" (name target))
                      :class (tab-btn-cls active? "px-3 py-1" "text-xs")
                      :on-click #(on-select target)})]
    [:button attrs label]))

(defn- desktop-mode-bar
  [st left-label right-label on-select]
  [:div {:class (cls "hidden lg:flex items-center justify-end shrink-0"
                     "print:hidden px-4 py-1.5 border-b"
                     t/bg-toolbar t/md-outline-variant)}
   [:div {:role "group" :aria-label "Layout mode"
          :data-testid "split-view-desktop-mode"
          :class "cv-panel inline-flex items-center gap-1 p-0.5 rounded-full"}
    [desktop-mode-btn st :split "Split" on-select]
    [desktop-mode-btn st :left left-label on-select]
    [desktop-mode-btn st :right right-label on-select]]])

(defn- pane-vis-cls
  [st side split-w]
  (let [tab (:split/mobile-tab st)
        mode (:split/desktop-mode st)
        mob (if (= tab side) "block" "hidden")
        desk (cond
               (= mode side) "lg:block lg:w-full"
               (= mode :split) (cls "lg:block lg:flex-none" split-w
                                    (when (= side :left) "lg:border-r"))
               :else "lg:hidden")]
    (cls mob desk)))

(defn- split-pane
  [st side side-cls content]
  (let [attrs (assoc (cc-sv/build-pane-attrs st side)
                     :class (cls "flex-1 min-h-0 h-full overflow-auto"
                                 "scroll-pt-14 lg:scroll-pt-0 m3-panel-enter"
                                 side-cls))]
    [:div attrs content]))

(defn- split-panes-row
  [opts st left right]
  (let [{:keys [left-class right-class]} opts
        [left-w right-w] (get split-ratios (:split/ratio st)
                              (:1-2 split-ratios))]
    [:div {:class (cls "flex flex-col lg:flex-row flex-1 min-h-0 w-full"
                       "overflow-hidden print:block print:h-auto"
                       "print:overflow-visible")}
     [split-pane st :left
      (cls t/bg-page t/md-outline-variant
           (pane-vis-cls st :left left-w) left-class) left]
     [split-pane st :right
      (cls "print:block print:w-full print:h-auto"
           "print:overflow-visible" t/bg-page
           (pane-vis-cls st :right right-w) right-class)
      right]]))

(defn- render-split-panes
  [cfg st-atom left right]
  (let [st @st-atom
        {:keys [left-label right-label]} cfg
        set-tab! #(swap! st-atom cc-sv/set-mobile-tab %)
        set-mode! #(swap! st-atom cc-sv/set-desktop-mode %)]
    [:div {:class (cls "flex flex-col h-full w-full overflow-hidden"
                       "print:block print:h-auto print:overflow-visible"
                       t/bg-page)}
     [mobile-tab-bar st left-label right-label set-tab!]
     [desktop-mode-bar st left-label right-label set-mode!]
     (split-panes-row cfg st left right)]))

(defn split-view
  "Renders a responsive MD3 two-pane view: tabbed below lg, split/focus lg+."
  [opts left right]
  (let [cfg (merge {:ratio :1-2 :left-label "Workspace"
                    :right-label "Details" :default-mobile-tab :left}
                   opts)
        init-props {:split/ratio (:ratio cfg)
                    :split/left-label (:left-label cfg)
                    :split/right-label (:right-label cfg)
                    :split/default-mobile-tab (:default-mobile-tab cfg)}]
    (r/with-let [st-atom (r/atom (cc-sv/init-state init-props))]
      (render-split-panes cfg st-atom left right))))

(defn create-panel
  "Creates a Reagent component that dispatches :init-event on mount."
  [{:keys [display-name init-event render-fn]}]
  (r/create-class
   {:display-name (or display-name "panel")
    :component-did-mount (when init-event #(rf/dispatch init-event))
    :reagent-render render-fn}))
