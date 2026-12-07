(ns easy-cv.ui.components.navigation
  "MD3 top navigation bar, desktop pill nav, mobile slide-over drawer, and top-bar portal."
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
               [:path {:d "M15 14a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2h-1a4 4 0 0 1-4-4"}])}
   {:nav/route :preview
    :nav/label "Preview & Export"
    :nav/icon (nav-svg
               [:path {:d "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"}]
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
               [:path {:d "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"}])}])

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

(defn- menu-icon
  []
  [:span {:class "flex flex-col gap-1 w-4" :aria-hidden "true"}
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-4 rounded-full bg-current"}]
   [:span {:class "block h-0.5 w-3 rounded-full bg-current"}]])

(defn- close-icon
  []
  (nav-svg
   [:line {:x1 "18" :y1 "6" :x2 "6" :y2 "18"}]
   [:line {:x1 "6" :y1 "6" :x2 "18" :y2 "18"}]))

(defn- nav-drawer
  [{:keys [active-route on-close drawer-footer]}]
  (let [key-handler (fn [e]
                      (when (= "Escape" (.-key e))
                        (on-close)))]
    (r/create-class
     {:display-name "MobileNavDrawer"
      :component-did-mount
      (fn [_]
        (when (exists? js/window)
          (.addEventListener js/window "keydown" key-handler)))
      :component-will-unmount
      (fn [_]
        (when (exists? js/window)
          (.removeEventListener js/window "keydown" key-handler)))
      :reagent-render
      (fn [{:keys [active-route on-close drawer-footer]}]
        (let [current (normalize-route active-route)]
          [:div {:class "fixed inset-0 z-50 flex lg:hidden"
                 :role "presentation"}
           [:div {:class "fixed inset-0 bg-black/45 transition-opacity"
                  :aria-hidden "true"
                  :on-click on-close}]
           [:aside {:id "mobile-nav-drawer"
                    :data-testid "mobile-nav-drawer"
                    :role "dialog"
                    :aria-modal "true"
                    :aria-label "Navigation menu"
                    :class (cls "relative z-10 flex flex-col w-72 max-w-[85vw] h-full"
                                "border-r m3-menu-surface m3-menu-enter shadow-xl"
                                t/md-outline-variant)}
            [:div {:class (cls "flex items-center justify-between h-14 px-4"
                               "border-b shrink-0"
                               t/md-outline-variant)}
             [:div {:class (cls "flex items-center gap-2 font-bold text-base"
                                "tracking-tight" t/text-accent)}
              [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current"
                      :aria-hidden "true"}]
              "Easy CV"]
             [:button {:type "button"
                       :class (cls "w-10 h-10 rounded-full flex items-center"
                                   "justify-center m3-interactive"
                                   "hover:bg-[var(--md-state-hover)]"
                                   t/text-primary)
                       :on-click on-close
                       :aria-label "Close navigation"
                       :title "Close navigation"}
              [close-icon]]]
            [:nav {:aria-label "Mobile Navigation"
                   :class "flex-1 overflow-y-auto p-3 space-y-1"}
             (for [{:nav/keys [route label icon]} nav-items
                   :let [active? (= route current)]]
               ^{:key (name route)}
               [:a (cond-> {:href (safe-href route)
                            :class (cls "flex items-center gap-3 min-h-11 px-3.5 py-2.5"
                                        "rounded-full text-sm transition-colors m3-interactive"
                                        (if active?
                                          (cls t/md-secondary-container
                                               t/md-on-secondary-container
                                               "font-semibold")
                                          (cls "font-medium hover:bg-[var(--md-state-hover)]"
                                               t/text-primary)))
                            :on-click on-close}
                     active? (assoc :aria-current "page"))
                icon
                [:span {:class "truncate"} label]])]
            (when drawer-footer
              [:div {:class (cls "shrink-0 border-t p-3" t/md-outline-variant)}
               drawer-footer])]]))})))

(defn menu-button
  "Renders an MD3 navigation menu button that toggles the mobile slide-over drawer."
  ([] (menu-button {}))
  ([initial-opts]
   (let [open? (r/atom false)
         close-fn #(reset! open? false)]
     (fn [& [render-opts]]
       (let [{:keys [active-route drawer-footer class]} (or render-opts initial-opts)]
         [:div {:class (cls "relative shrink-0" class)}
          [:button {:type "button"
                    :class (cls "w-10 h-10 rounded-full flex items-center"
                                "justify-center m3-interactive"
                                "hover:bg-[var(--md-state-hover)]"
                                t/text-primary)
                    :on-click #(swap! open? not)
                    :aria-expanded @open?
                    :aria-controls "mobile-nav-drawer"
                    :aria-label "Navigation"
                    :title "Navigation"}
           [menu-icon]]
          (when @open?
            [nav-drawer {:active-route active-route
                         :on-close close-fn
                         :drawer-footer drawer-footer}])])))))

(defn portal-to-top-bar
  "Renders children into the top-bar portal mount node."
  [& children]
  (when-let [el @(rf/subscribe [::top-bar-ref])]
    (rdom/createPortal
     (r/as-element
      (into [:div {:class "h-full flex items-center shrink-0"}] children))
     el)))

(defn- desktop-nav
  [active-route]
  (let [current (normalize-route active-route)]
    [:nav {:aria-label "Primary"
           :class "hidden lg:flex items-center gap-1 min-w-0 overflow-x-auto"}
     (for [{:nav/keys [route label icon]} nav-items
           :let [active? (= route current)]]
       ^{:key (name route)}
       [:a (cond-> {:href (safe-href route)
                    :class (cls "inline-flex items-center gap-1.5 px-3 py-1.5"
                                "rounded-full text-xs xl:text-sm whitespace-nowrap"
                                "transition-colors m3-interactive"
                                (if active?
                                  (cls t/md-secondary-container
                                       t/md-on-secondary-container
                                       "font-semibold")
                                  (cls "font-medium hover:bg-[var(--md-state-hover)]"
                                       t/text-primary)))}
             active? (assoc :aria-current "page"))
        icon
        [:span label]])]))

(defn top-bar
  "Renders the MD3 top application bar with desktop inline nav, mobile drawer, and portal."
  [{:keys [active-route active-label help-href drawer-footer]}]
  [:div {:class (cls "flex items-center gap-2 lg:gap-3 w-full h-14 px-3 lg:px-4"
                     "border-b m3-tonal-surface shrink-0"
                     t/md-outline-variant t/bg-toolbar)}
   [menu-button {:active-route active-route
                 :drawer-footer drawer-footer
                 :class "lg:hidden"}]
   [:div {:class (cls "flex items-center gap-2 font-bold text-base lg:text-lg"
                      "tracking-tight min-w-0 shrink lg:shrink-0" t/text-accent)}
    [:span {:class "inline-block w-2.5 h-2.5 rounded-full bg-current shrink-0"
            :aria-hidden "true"}]
    [:span {:class "truncate lg:hidden"} (or active-label "Easy CV")]
    [:span {:class "hidden lg:inline whitespace-nowrap"} "Easy CV"]]
   [desktop-nav active-route]
   [:div {:id "top-bar-portal-target"
          :class "ml-auto h-full flex items-center justify-end gap-2 shrink-0"
          :ref #(rf/dispatch [::set-top-bar-ref %])}
    (when help-href
      [common/help-button
       {:href help-href
        :title "Documentation"
        :class "ml-2"}])]])
