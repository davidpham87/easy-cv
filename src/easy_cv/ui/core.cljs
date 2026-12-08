(ns easy-cv.ui.core
  "Root browser entrypoint, boot effects, and Re-frame MD3 shell."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.persistence]
            [easy-cv.fx.router :as fx-router]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.components.navigation :as nav]
            [easy-cv.ui.theme :as theme]
            [easy-cv.ui.views.archive :as archive]
            [easy-cv.ui.views.editor :as editor]
            [easy-cv.ui.views.preview :as preview]
            [easy-cv.ui.views.solver :as solver]
            [malli.core :as m]
            [malli.registry :as mr]
            [malli.util :as mu]
            [re-frame.core :as rf]
            [reagent.dom.client :as rdomc]))

(defonce ^:private root-atom (atom nil))

(def theme-options
  "All 12 available app chrome themes rendered in the top bar."
  theme/theme-catalog)

(def quick-theme-options
  "Quick-access chrome themes rendered as pill buttons."
  (filterv :theme/quick? theme-options))

(defn init-malli-registry!
  "Registers default, util, and attribute-first domain Malli schemas at boot."
  []
  (mr/set-default-registry!
   (mr/composite-registry (m/default-schemas)
                          (mu/schemas)
                          schema/attribute-registry)))

(rf/reg-event-fx
 ::persistence-ready
 (fn [{:keys [db]} [_ payload]]
   (let [info (merge {:persistence/ok true} payload)]
     {:db (assoc-in db [:ui :persistence] info)
      :worker/send {:worker/op :persistence/load-all
                    :worker/payload {:include-archived? false}
                    :worker/on-success [::persistence-loaded]
                    :worker/on-error [::persistence-load-error]}})))

(rf/reg-event-fx
 ::persistence-loaded
 (fn [{:keys [db]} [_ {:keys [facts cv_configs snapshots]}]]
   (let [decoded-facts (fx-ds/decode-persisted-facts facts)
         decoded-configs (fx-ds/decode-persisted-cv-configs cv_configs)
         decoded-snaps (fx-ds/decode-persisted-snapshots snapshots)
         has-data? (boolean (or (seq decoded-facts)
                                (seq decoded-configs)
                                (seq decoded-snaps)))
         db1 (assoc-in db [:ui :persistence :persistence/hydrated?] true)]
     (if-not has-data?
       {:db db1}
       {:db (if (seq decoded-snaps)
              (-> db1
                  (assoc-in [:archive :snapshots] decoded-snaps)
                  (assoc-in [:archive :archive/current-snapshot-id]
                            (:snapshot/id (last decoded-snaps))))
              db1)
        :ds/hydrate {:facts decoded-facts
                     :cv-configs decoded-configs
                     :latest-snapshot (last decoded-snaps)}}))))

(rf/reg-event-db
 ::persistence-load-error
 (fn [db [_ err]]
   (assoc-in db [:ui :persistence :persistence/load-error] err)))

(rf/reg-event-db
 ::persistence-event
 (fn [db [_ msg]]
   (let [op (:msg/op msg)]
     (if (contains? #{:persistence/init-error :worker/error :worker/decode-error} op)
       (assoc-in db [:ui :persistence]
                 (merge {:persistence/ok false :persistence/error-op op}
                        (:msg/payload msg)))
       db))))

(rf/reg-event-fx
 ::boot
 (fn [{:keys [db]} _]
   (let [theme-kw (get-in db [:ui :theme] :light)
         palette (theme/theme-by-id theme-kw)
         css-vars (theme/resolve-theme-colors palette)]
     (cond-> {:db (assoc-in db [:ui :booted?] true)
              :theme/apply {:theme/id theme-kw
                            :theme/palette palette
                            :theme/css-vars css-vars}}
       (exists? js/Worker)
       (assoc :persistence/init
              {:persistence/on-ready [::persistence-ready]
               :persistence/on-event [::persistence-event]})))))

(defmulti view
  "Route-dispatched primary workspace panel."
  identity)

(defmethod view :archive [_] [archive/view])
(defmethod view :solver [_] [solver/view])
(defmethod view :editor [_] [editor/view])
(defmethod view :io [_] [editor/view])
(defmethod view :preview [_] [preview/view])
(defmethod view :styles [_] [preview/view])
(defmethod view :default [_] [archive/view])

(defn- theme-select
  [current]
  [common/select
   (assoc {:class "text-xs !py-1 !px-2.5 !rounded-full font-medium"
           :aria-label "All Themes"
           :data-testid "theme-select"
           :on-change #(rf/dispatch
                        [::theme/set-theme (keyword (.. % -target -value))])}
          (keyword "value") (name (or current :light)))
   (for [{:theme/keys [key label]} theme-options]
     ^{:key (name key)}
     [:option (assoc {} (keyword "value") (name key)) label])])

(defn theme-toggle
  "Renders MD3 quick theme pills (xl:+) and a 12-theme select in the top bar."
  []
  (let [current @(rf/subscribe [::theme/current-theme])]
    [:div {:class (str "flex items-center gap-1.5 px-2 py-1 shrink-0 "
                       "rounded-full border m3-tonal-surface print:hidden "
                       theme/md-outline-variant)}
     [:div {:class "hidden xl:flex items-center gap-1.5"}
      (for [{:theme/keys [key label]} quick-theme-options]
        ^{:key (name key)}
        [common/button
         {:size :xs
          :variant (when (= current key) :primary)
          :on-click #(rf/dispatch [::theme/set-theme key])}
         label])]
     [theme-select current]]))

(defn- mobile-theme-controls
  "Compact quick-theme switcher rendered in the mobile navigation drawer footer."
  []
  (let [current @(rf/subscribe [::theme/current-theme])]
    [:div {:class "space-y-2"}
     [:div {:class (str "text-xs font-semibold uppercase tracking-wider "
                        theme/text-muted)}
      "Quick Theme"]
     [:div {:class "grid grid-cols-2 gap-1.5"}
      (for [{:theme/keys [key label]} quick-theme-options]
        ^{:key (name key)}
        [common/button
         {:size :sm
          :variant (when (= current key) :primary)
          :class "w-full justify-center"
          :on-click #(rf/dispatch [::theme/set-theme key])}
         label])]]))

(defn- route-label
  [route-kw]
  (or (some #(when (= route-kw (:nav/route %)) (:nav/label %)) nav/nav-items)
      "Easy CV"))

(defn root-view
  "Top-level Reagent MD3 application shell."
  []
  (let [route-kw @(rf/subscribe [::fx-router/route-name])
        active-route (if (or (nil? route-kw) (= :home route-kw))
                       :archive
                       route-kw)]
    [layout/page-container {}
     [layout/flex-col {:class "w-full h-full overflow-hidden"}
      [:div {:class "print:hidden"}
       [nav/top-bar {:active-route active-route
                     :active-label (route-label active-route)
                     :drawer-footer [mobile-theme-controls]
                     :right-slot [theme-toggle]}]]
      [layout/main {}
       [view route-kw]]]]))

(defn mount-root
  "Mounts or updates the Reagent root inside #app."
  []
  (when-let [el (js/document.querySelector "#app")]
    (let [root (or @root-atom (rdomc/create-root el))]
      (reset! root-atom root)
      (rdomc/render root [root-view]))))

(defn ^:dev/after-load reload!
  "Hot-reload hook invoked by shadow-cljs."
  []
  (mount-root))

(defn initial-fragment-path
  "Extracts the SPA route path from a browser hash string (e.g. \"#/editor\" -> \"/editor\")."
  [hash-str]
  (let [s (or hash-str "")
        trimmed (if (str/starts-with? s "#") (subs s 1) s)
        path (first (str/split trimmed #"\?" 2))]
    (cond
      (str/blank? path) "/"
      (str/starts-with? path "/") path
      :else (str "/" path))))

(defn- sync-initial-route!
  "Synchronously seeds [:router :current-route] from window.location.hash before first render."
  []
  (when (and (exists? js/window) (.-location js/window))
    (when-let [match (fx-router/match-path
                      (initial-fragment-path (.. js/window -location -hash)))]
      (rf/dispatch-sync [::fx-router/navigated match]))))

(defn ^:export init
  "Application entrypoint invoked on page load."
  []
  (init-malli-registry!)
  (fx-ds/seed-demo-archive!)
  (sync-initial-route!)
  (fx-router/init-routes!)
  (rf/dispatch-sync [::boot])
  (mount-root))
