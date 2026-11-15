(ns easy-cv.ui.components.navigation
  "MD3 top navigation bar, modal navigation drawer, and top-bar portal."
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

(def nav-items
  "Primary SPA navigation routes for Easy CV."
  [{:nav/route :archive :nav/label "Fact Archive"}
   {:nav/route :solver :nav/label "CV Solver"}
   {:nav/route :styles :nav/label "Styles"}
   {:nav/route :preview :nav/label "Preview & Export"}
   {:nav/route :editor :nav/label "Code Editor"}
   {:nav/route :io :nav/label "Import / Export"}])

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

(defn- drawer-header
  []
  [:div {:class (cls "flex items-center justify-between px-4 h-14 border-b"
                     t/md-outline-variant)}
   [:div {:class (cls "flex items-center gap-2 font-bold text-base"
                      "tracking-tight" t/text-accent)}
    [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current"}]
    "Easy CV"]
   [:button {:type "button"
             :data-testid "close-drawer-btn"
             :aria-label "Close navigation drawer"
             :title "Close"
             :class (cls "w-8 h-8 rounded-full flex items-center"
                         "justify-center text-sm font-bold"
                         "hover:bg-[var(--md-state-hover)]"
                         "m3-interactive" t/text-secondary)
             :on-click #(rf/dispatch [::close-drawer])}
    "x"]])

(defn- drawer-item
  [active-route {:nav/keys [route label]}]
  (let [active? (= route active-route)]
    [:a {:href (safe-href route)
         :aria-current (when active? "page")
         :class (cls "flex items-center px-4 py-2.5 rounded-full text-sm"
                     "font-medium transition-colors m3-interactive"
                     (if active?
                       (cls t/md-secondary-container
                            t/md-on-secondary-container "font-semibold")
                       (cls "hover:bg-[var(--md-state-hover)]"
                            t/text-primary)))
         :on-click #(rf/dispatch [::close-drawer])}
     label]))

(defn nav-drawer
  "Renders the M3 left-side modal navigation drawer when open."
  [active-route]
  (when @(rf/subscribe [::drawer-open?])
    [:<>
     [drawer-scrim]
     [:aside {:data-testid "m3-navigation-drawer"
              :role "dialog"
              :aria-modal "true"
              :aria-label "Navigation Drawer"
              :class (cls "fixed inset-y-0 left-0 z-50 w-72 rounded-r-2xl"
                          "border-r flex flex-col m3-drawer-enter"
                          t/md-surface-container t/md-outline-variant)}
      [drawer-header]
      [:nav {:aria-label "Primary Navigation"
             :class "flex-1 overflow-y-auto p-3 flex flex-col gap-1"}
       (for [item nav-items]
         ^{:key (name (:nav/route item))}
         [drawer-item active-route item])]]]))

(defn- menu-icon
  []
  [:span {:class "flex flex-col gap-1 w-4" :aria-hidden "true"}
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-3 rounded-full bg-current"}]])

(defn menu-button
  "Renders an MD3 navigation drawer trigger button."
  []
  (let [open? @(rf/subscribe [::drawer-open?])]
    [:div {:class "relative"}
     [:button {:class (cls "w-9 h-9 rounded-full flex items-center"
                           "justify-center m3-interactive"
                           "hover:bg-[var(--md-state-hover)]"
                           t/text-primary)
               :on-click #(rf/dispatch [::toggle-drawer])
               :aria-expanded open?
               :aria-label "Navigation"
               :title "Navigation"}
      [menu-icon]]]))

(defn portal-to-top-bar
  "Renders children into the top-bar portal mount node."
  [& children]
  (when-let [el @(rf/subscribe [::top-bar-ref])]
    (rdom/createPortal
     (r/as-element
      (into [:div {:class "h-full flex items-center"}] children))
     el)))

(defn top-bar
  "Renders the MD3 top application bar with navigation drawer and help."
  [{:keys [active-label active-route help-href]}]
  [:div {:class (cls "flex items-center w-full h-14 px-4 border-b"
                     "m3-tonal-surface shrink-0"
                     t/md-outline-variant t/bg-toolbar)}
   [menu-button]
   [nav-drawer active-route]
   [:div {:class (cls "ml-3 flex items-center gap-2 font-bold text-lg"
                      "tracking-tight" t/text-accent)}
    [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current"}]
    (or active-label "Easy CV")]
   [:div {:class "flex-grow h-full flex items-center justify-end gap-2"
          :ref #(rf/dispatch [::set-top-bar-ref %])}
    (when help-href
      [common/help-button
       {:href help-href
        :title "Documentation"
        :class "ml-2"}])]])
