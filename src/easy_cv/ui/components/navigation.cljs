(ns easy-cv.ui.components.navigation
  "MD3 top bar, desktop pill nav, modal navigation drawer, and top-bar portal."
  (:require ["react-dom" :as rdom]
            [clojure.string :as str]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]
            [re-frame.core :as rf]
            [reagent.core :as r]
            [reitit.frontend.easy :as rfe]))

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(defn- nav-svg
  [& paths]
  (into [:svg {:viewBox "0 0 24 24"
               :fill "none"
               :stroke "currentColor"
               :stroke-width "1.75"
               :stroke-linecap "round"
               :stroke-linejoin "round"
               :class "w-4 h-4 shrink-0"
               :aria-hidden "true"}]
        paths))

(def nav-items
  "Primary SPA navigation routes for Easy CV."
  [{:nav/route :archive
    :nav/label "Fact Archive"
    :nav/icon (nav-svg
               [:rect {:x "3" :y "4" :width "18" :height "4" :rx "1"}]
               [:path {:d "M5 8v10a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8"}]
               [:path {:d "M10 12h4"}])}
   {:nav/route :solver
    :nav/label "CV Solver"
    :nav/icon (nav-svg
               [:line {:x1 "4" :y1 "6" :x2 "20" :y2 "6"}]
               [:line {:x1 "4" :y1 "12" :x2 "20" :y2 "12"}]
               [:line {:x1 "4" :y1 "18" :x2 "20" :y2 "18"}]
               [:circle {:cx "9" :cy "6" :r "2"}]
               [:circle {:cx "15" :cy "12" :r "2"}]
               [:circle {:cx "11" :cy "18" :r "2"}])}
   {:nav/route :styles
    :nav/label "Styles"
    :nav/icon (nav-svg
               [:circle {:cx "12" :cy "12" :r "9"}]
               [:circle {:cx "9" :cy "10" :r "1"}]
               [:circle {:cx "12" :cy "8" :r "1"}]
               [:circle {:cx "15" :cy "10" :r "1"}]
               [:path {:d (str "M15 14a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2"
                               "h-1a4 4 0 0 1-4-4")}])}
   {:nav/route :preview
    :nav/label "Preview & Export"
    :nav/icon (nav-svg
               [:path {:d (str "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 "
                               "2 2h12a2 2 0 0 0 2-2V8z")}]
               [:polyline {:points "14 2 14 8 20 8"}]
               [:line {:x1 "8" :y1 "13" :x2 "16" :y2 "13"}]
               [:line {:x1 "8" :y1 "17" :x2 "13" :y2 "17"}])}
   {:nav/route :editor
    :nav/label "Code Editor"
    :nav/icon (nav-svg
               [:polyline {:points "16 18 22 12 16 6"}]
               [:polyline {:points "8 6 2 12 8 18"}])}
   {:nav/route :io
    :nav/label "Import / Export"
    :nav/icon (nav-svg
               [:path {:d "M12 3v12"}]
               [:polyline {:points "7 8 12 3 17 8"}]
               [:path {:d "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"}])}
   {:nav/route :ai
    :nav/label "AI Assistant"
    :nav/icon (nav-svg
               [:path {:d "M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z"}]
               [:path {:d "M19 15l.9 2.1L22 18l-2.1.9L19 21l-.9-2.1L16 18l2.1-.9L19 15z"}])}])

(defn- normalize-route
  [route]
  (if (or (nil? route) (= :home route))
    :archive
    route))

(defn- safe-href
  [route]
  (try
    (or (rfe/href route) (str "#/" (name route)))
    (catch :default _
      (str "#/" (name route)))))

(rf/reg-event-db
 ::set-top-bar-ref
 (fn [db [_ el]]
   (assoc-in db [:ui :navigation :top-bar-ref] el)))

(rf/reg-sub
 ::top-bar-ref
 (fn [db _]
   (get-in db [:ui :navigation :top-bar-ref])))

(rf/reg-event-db
 ::toggle-drawer
 (fn [db _]
   (update-in db [:ui :navigation :drawer-open?] not)))

(rf/reg-event-db
 ::close-drawer
 (fn [db _]
   (assoc-in db [:ui :navigation :drawer-open?] false)))

(rf/reg-sub
 ::drawer-open?
 (fn [db _]
   (boolean (get-in db [:ui :navigation :drawer-open?] false))))

(defn- drawer-scrim
  []
  [:div {:data-testid "m3-drawer-scrim"
         :aria-hidden "true"
         :class (cls "fixed inset-0 z-40 bg-black/35 transition-opacity"
                     "m3-scrim-enter")
         :on-click #(rf/dispatch [::close-drawer])}])

(defn- close-icon
  []
  (nav-svg
   [:line {:x1 "18" :y1 "6" :x2 "6" :y2 "18"}]
   [:line {:x1 "6" :y1 "6" :x2 "18" :y2 "18"}]))

(defn- drawer-header
  []
  [:div {:class (cls "flex items-center justify-between px-4 h-14 border-b"
                     "shrink-0" t/md-outline-variant)}
   [:div {:class (cls "flex items-center gap-2 font-bold text-base"
                      "tracking-tight" t/text-accent)}
    [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current"
            :aria-hidden "true"}]
    "Easy CV"]
   [:button {:type "button"
             :data-testid "close-drawer-btn"
             :aria-label "Close navigation drawer"
             :title "Close"
             :class (cls "w-9 h-9 rounded-full flex items-center"
                         "justify-center text-sm font-bold"
                         "hover:bg-[var(--md-state-hover)]"
                         "m3-interactive" t/text-secondary)
             :on-click #(rf/dispatch [::close-drawer])}
    [close-icon]]])

(defn- drawer-item
  [active-route {:nav/keys [route label icon]}]
  (let [active? (= route (normalize-route active-route))]
    [:a (cond-> {:href (safe-href route)
                 :class (cls "flex items-center gap-3 min-h-11 px-4 py-2.5"
                             "rounded-full text-sm font-medium"
                             "transition-colors m3-interactive"
                             (if active?
                               (cls t/md-secondary-container
                                    t/md-on-secondary-container
                                    "font-semibold")
                               (cls "hover:bg-[var(--md-state-hover)]"
                                    t/text-primary)))
                 :on-click #(rf/dispatch [::close-drawer])}
          active? (assoc :aria-current "page"))
     icon
     label]))

(defn- drawer-panel
  [active-route drawer-footer]
  [:aside {:id "mobile-nav-drawer"
           :data-testid "m3-navigation-drawer"
           :role "dialog" :aria-modal "true" :aria-label "Navigation Drawer"
           :class (cls "relative z-50 w-72 max-w-[85vw] h-full rounded-r-2xl"
                       "border-r flex flex-col m3-drawer-enter"
                       t/md-surface-container t/md-outline-variant)}
   [drawer-header]
   [:nav {:aria-label "Primary Navigation"
          :class "flex-1 overflow-y-auto p-3 flex flex-col gap-1"}
    (for [item nav-items]
      ^{:key (name (:nav/route item))}
      [drawer-item active-route item])]
   (when drawer-footer
     [:div {:class (cls "shrink-0 border-t p-3 lg:hidden" t/md-outline-variant)}
      drawer-footer])])

(defn- escape-key-listener
  "Zero-DOM lifecycle component that invokes `on-close` when Escape is pressed."
  [on-close]
  (let [on-close-ref (atom on-close)
        on-keydown (fn [^js e]
                     (when (= "Escape" (.-key e))
                       (when-let [close-fn @on-close-ref]
                         (close-fn))))]
    (r/create-class
     {:display-name "NavDrawerEscapeKeyListener"
      :component-did-mount
      (fn [_]
        (when (exists? js/window)
          (.addEventListener js/window "keydown" on-keydown)))
      :component-will-unmount
      (fn [_]
        (when (exists? js/window)
          (.removeEventListener js/window "keydown" on-keydown)))
      :reagent-render
      (fn [close-fn]
        (reset! on-close-ref close-fn)
        nil)})))

(defn nav-drawer
  "Renders the M3 left-side modal navigation drawer when open."
  ([active-route] (nav-drawer active-route nil))
  ([active-route drawer-footer]
   (when @(rf/subscribe [::drawer-open?])
     [:div {:class "fixed inset-0 z-50 flex"
            :data-testid "mobile-nav-drawer"
            :role "presentation"}
      [escape-key-listener #(rf/dispatch [::close-drawer])]
      [drawer-scrim]
      [drawer-panel active-route drawer-footer]])))

(defn- menu-icon
  []
  [:span {:class "flex flex-col gap-1 w-4" :aria-hidden "true"}
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-3 rounded-full bg-current"}]])

(defn menu-button
  "Renders an MD3 navigation drawer trigger button."
  ([] (menu-button {}))
  ([{:keys [class]}]
   (let [open? @(rf/subscribe [::drawer-open?])]
     [:div {:class (cls "relative shrink-0" class)}
      [:button {:type "button"
                :class (cls "w-9 h-9 rounded-full flex items-center"
                            "justify-center m3-interactive"
                            "hover:bg-[var(--md-state-hover)]"
                            t/text-primary)
                :on-click #(rf/dispatch [::toggle-drawer])
                :aria-expanded open?
                :aria-controls "mobile-nav-drawer"
                :aria-label "Navigation"
                :title "Navigation"}
       [menu-icon]]])))

(defn portal-to-top-bar
  "Renders children into the top-bar portal mount node."
  [& children]
  (when-let [el @(rf/subscribe [::top-bar-ref])]
    (rdom/createPortal
     (r/as-element
      (into [:div {:class "h-full flex items-center shrink-0"}] children))
     el)))

(defn- desktop-nav-link
  [current {:nav/keys [route label icon]}]
  (let [active? (= route current)]
    ^{:key (name route)}
    [:a (cond-> {:href (safe-href route)
                 :class (cls "inline-flex items-center gap-1.5 px-3 py-1.5"
                             "rounded-full text-xs xl:text-sm whitespace-nowrap"
                             "transition-colors m3-interactive"
                             (if active?
                               (cls t/md-secondary-container
                                    t/md-on-secondary-container
                                    "font-semibold")
                               (cls "font-medium"
                                    "hover:bg-[var(--md-state-hover)]"
                                    t/text-primary)))}
          active? (assoc :aria-current "page"))
     icon
     [:span label]]))

(defn- desktop-nav
  [active-route]
  (let [current (normalize-route active-route)]
    [:nav {:aria-label "Primary"
           :class "hidden lg:flex items-center gap-1 min-w-0 overflow-x-auto"}
     (for [item nav-items]
       (desktop-nav-link current item))]))

(defn- top-bar-brand
  [active-label]
  [:div {:class (cls "flex items-center gap-2 font-bold text-base lg:text-lg"
                     "tracking-tight min-w-0 shrink lg:shrink-0"
                     t/text-accent)}
   [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current shrink-0"
           :aria-hidden "true"}]
   [:span {:class "truncate lg:hidden"} (or active-label "Easy CV")]
   [:span {:class "hidden lg:inline whitespace-nowrap"} "Easy CV"]])

(defn top-bar
  "Renders MD3 top bar with desktop nav, modal drawer, and portal."
  [{:keys [active-route active-label help-href drawer-footer]}]
  [:div {:class (cls "flex items-center gap-2 lg:gap-3 w-full h-14 px-3"
                     "lg:px-4 border-b m3-tonal-surface shrink-0"
                     t/md-outline-variant t/bg-toolbar)}
   [menu-button {}]
   [nav-drawer active-route drawer-footer]
   [top-bar-brand active-label]
   [desktop-nav active-route]
   [:div {:id "top-bar-portal-target"
          :class (cls "ml-auto h-full flex items-center justify-end gap-2"
                      "shrink-0")
          :ref #(rf/dispatch [::set-top-bar-ref %])}
    (when help-href
      [common/help-button
       {:href help-href :title "Documentation" :class "ml-2"}])]])
