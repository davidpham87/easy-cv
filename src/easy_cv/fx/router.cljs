(ns easy-cv.fx.router
  "Reitit fragment routing and isolated [:router] Re-frame slice."
  (:require [re-frame.core :as rf]
            [reitit.frontend :as rfront]
            [reitit.frontend.easy :as rfe]))

(defn- route-node
  [path route-kw]
  [path (hash-map :name route-kw)])

(def routes
  "SPA route table supporting fragment navigation."
  ["/"
   (route-node "" :home)
   (route-node "archive" :archive)
   (route-node "solver" :solver)
   (route-node "styles" :styles)
   (route-node "preview" :preview)
   (route-node "editor" :editor)
   (route-node "io" :io)
   (route-node "ai" :ai)])

(def router
  "Compiled Reitit frontend router."
  (rfront/router routes))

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

(def ^:private route-titles
  {:home    "Archive | Easy CV"
   :archive "Archive | Easy CV"
   :solver  "Solver | Easy CV"
   :styles  "Styles | Easy CV"
   :preview "Preview | Easy CV"
   :editor  "Editor | Easy CV"
   :io      "Import / Export | Easy CV"
   :ai      "AI Assistant | Easy CV"})

(defn route-title
  "Returns the document title for a Reitit route match."
  [match]
  (let [kw (get-in match [:data :name])]
    (get route-titles kw "Easy CV")))

(rf/reg-event-fx
 ::navigated
 (fn [{:keys [db]} [_ match]]
   {:db (assoc-in db [:router :current-route] match)
    :router/set-title (route-title match)}))

(rf/reg-fx
 :router/set-title
 (fn [title]
   (when (exists? js/document)
     (set! (.-title js/document) title))))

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
   (let [kw (get-in match [:data :name])]
     (if (or (nil? kw) (= kw :home))
       :archive
       kw))))
