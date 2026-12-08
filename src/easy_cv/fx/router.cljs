(ns easy-cv.fx.router
  "Reitit fragment routing and isolated [:router] Re-frame slice."
  (:require [re-frame.core :as rf]
            [reitit.frontend :as rfront]
            [reitit.frontend.easy :as rfe]))

(def route-table
  "Single canonical SPA route table with route key, path segment, and label."
  [{:route/key :home    :route/path ""        :route/label "Fact Archive"     :route/nav? false}
   {:route/key :archive :route/path "archive" :route/label "Fact Archive"     :route/nav? true}
   {:route/key :solver  :route/path "solver"  :route/label "CV Solver"        :route/nav? true}
   {:route/key :styles  :route/path "styles"  :route/label "Styles"           :route/nav? true}
   {:route/key :preview :route/path "preview" :route/label "Preview & Export" :route/nav? true}
   {:route/key :editor  :route/path "editor"  :route/label "Code Editor"      :route/nav? true}
   {:route/key :io      :route/path "io"      :route/label "Import / Export"  :route/nav? true}])

(def routes
  "SPA route table supporting fragment navigation."
  (into ["/"]
        (map (fn [{:route/keys [path key]}]
               [path {:name key}])
             route-table)))

(def router
  "Compiled Reitit frontend router."
  (rfront/router routes))

(defn normalize-route
  "Normalizes nil or :home route keywords to the canonical :archive route."
  [route-kw]
  (if (or (nil? route-kw) (= :home route-kw))
    :archive
    route-kw))

(defn route-label
  "Returns the display label for a route keyword from route-table."
  [route-kw]
  (let [k (normalize-route route-kw)]
    (or (some #(when (= k (:route/key %)) (:route/label %)) route-table)
        "Easy CV")))

(defn href-for
  "Returns the fragment href for route-kw via Reitit, with safe fallback."
  ([route-kw] (href-for route-kw nil nil))
  ([route-kw params] (href-for route-kw params nil))
  ([route-kw params query]
   (let [k (normalize-route route-kw)]
     (try
       (or (rfe/href k params query) (str "#/" (name k)))
       (catch :default _
         (str "#/" (name k)))))))

(defn match-path
  "Purely matches a URL path string against the SPA router."
  [path]
  (rfront/match-by-path router path))

(defn on-navigate
  "Dispatches ::navigated when browser URL fragment changes."
  [match _]
  (rf/dispatch [::navigated match]))

(defn init-routes!
  "Starts Reitit fragment history listener in browser environments."
  []
  (when (exists? js/window)
    (rfe/start! router on-navigate {:use-fragment true})))

(rf/reg-event-db
 ::navigated
 (fn [db [_ match]]
   (assoc-in db [:router :current-route] match)))

(rf/reg-event-fx
 ::navigate
 (fn [_ [_ route-name params query]]
   {:router/navigate [route-name params query]}))

(rf/reg-fx
 :router/navigate
 (fn [[route-name params query]]
   (when (exists? js/window)
     (rfe/push-state route-name params query))))

(rf/reg-sub
 ::current-route
 (fn [db _]
   (get-in db [:router :current-route])))

(rf/reg-sub
 ::route-name
 :<- [::current-route]
 (fn [match _]
   (normalize-route (get-in match [:data :name]))))
