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
                  "print:h-auto print:overflow-visible print:block"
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
                  "print:h-auto print:overflow-visible print:block"
                  "m3-panel-enter" (:class props))]
    (into [:main (assoc (dissoc props :class) :class base)] children)))

(def ^:private split-ratios
  {:1-1 ["w-full lg:w-1/2" "w-full lg:w-1/2"]
   :2-1 ["w-full lg:w-2/3" "w-full lg:w-1/3"]
   :1-2 ["w-full lg:w-1/3" "w-full lg:w-2/3"]
   :1-3 ["w-full lg:w-1/4" "w-full lg:w-3/4"]})

(defn- slug-id
  [s]
  (-> (str s)
      str/lower-case
      (str/replace #"[^a-z0-9]+" "-")
      (str/replace #"^-|-$" "")))

(defn- tab-id
  [id-prefix side]
  (str "split-tab-" id-prefix "-" (name side)))

(defn- panel-id
  [id-prefix side]
  (str "split-panel-" id-prefix "-" (name side)))

(defn- tab-btn-cls
  [active? pad-cls text-cls]
  (if active?
    (cls pad-cls "rounded-full font-medium m3-interactive cv-tonal-active"
         text-cls)
    (cls pad-cls "rounded-full font-medium m3-interactive bg-transparent"
         "opacity-80 hover:opacity-100" text-cls t/text-secondary)))

(defn- handle-mobile-tab-keydown
  [target on-select ^js e]
  (let [k (.-key e)]
    (when (#{"ArrowLeft" "ArrowRight" "Home" "End"} k)
      (.preventDefault e)
      (let [next-side (case k
                        "Home" :left
                        "End" :right
                        (if (= target :left) :right :left))]
        (on-select next-side)
        (when-let [tablist (.. e -currentTarget (closest "[role='tablist']"))]
          (let [next-tid (str "split-view-tab-" (name next-side))]
            (when-let [btn (.querySelector tablist
                                           (str "[data-testid='" next-tid "']"))]
              (.focus btn))))))))

(defn- mobile-tab-btn
  [id-prefix active-tab target label on-select]
  (let [active? (= active-tab target)]
    [:button {:type "button"
              :id (tab-id id-prefix target)
              :role "tab"
              :aria-selected active?
              :aria-controls (panel-id id-prefix target)
              :tab-index (if active? 0 -1)
              :data-testid (str "split-view-tab-" (name target))
              :class (tab-btn-cls active? "w-full min-h-10 px-3 py-2" "text-sm")
              :on-click #(on-select target)
              :on-key-down #(handle-mobile-tab-keydown target on-select %)}
     label]))

(defn- mobile-tab-bar
  [id-prefix active-tab left-label right-label on-select]
  [:div {:class (cls "sticky top-0 z-10 shrink-0 lg:hidden print:hidden"
                     "px-3 py-2 border-b" t/bg-toolbar t/md-outline-variant)}
   [:div {:role "tablist" :aria-label "Panel switcher"
          :data-testid "split-view-tabs"
          :class "cv-panel grid grid-cols-2 gap-1 p-1 rounded-full"}
    [mobile-tab-btn id-prefix active-tab :left left-label on-select]
    [mobile-tab-btn id-prefix active-tab :right right-label on-select]]])

(defn- desktop-mode-btn
  [active-mode target label on-select]
  (let [active? (= active-mode target)]
    [:button {:type "button" :aria-pressed active?
              :data-testid (str "split-view-mode-" (name target))
              :class (tab-btn-cls active? "px-3 py-1" "text-xs")
              :on-click #(on-select target)}
     label]))

(defn- desktop-mode-bar
  [active-mode left-label right-label on-select]
  [:div {:class (cls "hidden lg:flex items-center justify-end shrink-0"
                     "print:hidden px-4 py-1.5 border-b"
                     t/bg-toolbar t/md-outline-variant)}
   [:div {:role "group" :aria-label "Layout mode"
          :data-testid "split-view-desktop-mode"
          :class "cv-panel inline-flex items-center gap-1 p-0.5 rounded-full"}
    [desktop-mode-btn active-mode :split "Split" on-select]
    [desktop-mode-btn active-mode :left left-label on-select]
    [desktop-mode-btn active-mode :right right-label on-select]]])

(defn- pane-vis-cls
  [tab mode side split-w]
  (let [mob (if (= tab side) "block" "hidden")
        desk (cond
               (= mode side) "lg:block lg:w-full"
               (= mode :split) (cls "lg:block lg:flex-none" split-w
                                    (when (= side :left) "lg:border-r"))
               :else "lg:hidden")]
    (cls mob desk)))

(defn- split-pane
  [id-prefix side side-cls content]
  [:div {:id (panel-id id-prefix side)
         :role "tabpanel"
         :aria-labelledby (tab-id id-prefix side)
         :class (cls "flex-1 min-h-0 h-full overflow-auto"
                     "scroll-pt-14 lg:scroll-pt-0 m3-panel-enter"
                     side-cls)}
   content])

(defonce ^:private split-state (r/atom {}))

(defn- split-panes-row
  [opts id-prefix tab mode left right]
  (let [{:keys [ratio left-class right-class]} opts
        [left-w right-w] (get split-ratios ratio (:1-2 split-ratios))]
    [:div {:class (cls "flex flex-col lg:flex-row flex-1 min-h-0 w-full"
                       "overflow-hidden print:block print:h-auto"
                       "print:overflow-visible")}
     [split-pane id-prefix :left
      (cls t/bg-page t/md-outline-variant
           (pane-vis-cls tab mode :left left-w) left-class) left]
     [split-pane id-prefix :right
      (cls "print:block print:w-full print:h-auto"
           "print:overflow-visible" t/bg-page
           (pane-vis-cls tab mode :right right-w) right-class)
      right]]))

(defn- render-split-panes
  [opts state-key left right]
  (let [{:keys [left-label right-label default-mobile-tab]} opts
        id-prefix (str (slug-id left-label) "-" (slug-id right-label))
        tab (get-in @split-state [state-key :mobile-tab]
                    (or default-mobile-tab :left))
        mode (get-in @split-state [state-key :desktop-mode] :split)
        set-tab! #(swap! split-state assoc-in [state-key :mobile-tab] %)
        set-mode! #(swap! split-state assoc-in [state-key :desktop-mode] %)]
    [:div {:class (cls "flex flex-col h-full w-full overflow-hidden"
                       "print:block print:h-auto print:overflow-visible"
                       t/bg-page)}
     [mobile-tab-bar id-prefix tab left-label right-label set-tab!]
     [desktop-mode-bar mode left-label right-label set-mode!]
     (split-panes-row opts id-prefix tab mode left right)]))

(defn split-view
  "Renders a responsive MD3 two-pane view: tabbed below lg, split/focus lg+."
  [opts left right]
  (let [cfg (merge {:ratio :1-2 :left-label "Workspace"
                    :right-label "Details" :default-mobile-tab :left}
                   opts)
        state-key [(:left-label cfg) (:right-label cfg)]]
    (render-split-panes cfg state-key left right)))

(defn create-panel
  "Creates a Reagent component that dispatches :init-event on mount."
  [{:keys [display-name init-event render-fn]}]
  (r/create-class
   {:display-name (or display-name "panel")
    :component-did-mount (when init-event #(rf/dispatch init-event))
    :reagent-render render-fn}))
