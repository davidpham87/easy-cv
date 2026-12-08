(ns e2e.button-test
  "Playwright E2E tests exercising real UI button clicks in Easy CV."
  (:require [cljs.test :refer [async deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [e2e.support :as support]))

(defn- root-bg-var
  "Reads --bg-page CSS custom property from documentElement."
  [^js page]
  (.evaluate page
             (fn []
               (.. js/document -documentElement -style
                   (getPropertyValue "--bg-page")))))

(defn- wait-for-dark-bg!
  "Waits until Re-frame flushes --bg-page to the dark palette hex."
  [^js page]
  (.waitForFunction page
                    (fn []
                      (= "#2e3440"
                         (.. js/document -documentElement -style
                             (getPropertyValue "--bg-page"))))
                    nil
                    #js {:timeout 5000}))

(defn- click-theme-flow!
  "Navigates to app at desktop size, clicks Dark theme button, returns state."
  [^js page url]
  (let [^js btn (.getByRole page "button" #js {:name "Dark"})]
    (-> (.setViewportSize page #js {:width 1280 :height 720})
        (.then #(.goto page url #js {:waitUntil "domcontentloaded"}))
        (.then #(.waitFor btn #js {:timeout 8000}))
        (.then #(root-bg-var page))
        (.then (fn [before]
                 (-> (.click btn)
                     (.then #(wait-for-dark-bg! page))
                     (.then #(root-bg-var page))
                     (.then (fn [after]
                              {:before before :after after}))))))))

(deftest click-dark-theme-button-e2e-test
  (testing "Clicking the Dark button in top bar updates the active theme"
    (async done
           (-> (support/with-app-page
                 (fn [page url errors]
                   (-> (click-theme-flow! page url)
                       (.then (fn [res]
                                (is (support/valid-page-result? res))
                                (is (= "#2e3440" (:after res)))
                                (is (not= (:before res) (:after res)))
                                (is (empty? @errors)))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(defn- wait-state
  "Waits until locator reaches visibility state within timeout ms."
  [^js loc state timeout]
  (.waitFor loc #js {:state state :timeout timeout}))

(defn- open-at-size!
  "Sets viewport size, loads url, and waits for target locator."
  [^js page w h url ^js target]
  (-> (.setViewportSize page #js {:width w :height h})
      (.then #(.goto page url #js {:waitUntil "domcontentloaded"}))
      (.then #(.waitFor target #js {:timeout 8000}))))

(defn- click-and-wait-pair!
  "Clicks btn and waits for show-loc visible and hide-loc hidden."
  [^js btn ^js show-loc ^js hide-loc]
  (-> (.click btn)
      (.then #(wait-state show-loc "visible" 5000))
      (.then #(wait-state hide-loc "hidden" 5000))))

(defn- then-assoc
  "Runs promise-fn and assoc's its resolved value onto m under k."
  [m k promise-fn]
  (.then (promise-fn) #(assoc m k %)))

(defn- desktop-locs
  "Builds Playwright locators for desktop nav and split-view controls."
  [^js page]
  (let [^js nav (.locator page "nav[aria-label='Primary']")]
    {:solver-link (.getByRole nav "link" #js {:name "CV Solver"})
     :heading (.getByText page "Multi-CV Solver")
     :right-heading (.locator page "text=Solved:")
     :mode-bar (.locator page "[data-testid='split-view-desktop-mode']")
     :btn-split (.locator page "[data-testid='split-view-mode-split']")
     :btn-left (.locator page "[data-testid='split-view-mode-left']")
     :btn-right (.locator page "[data-testid='split-view-mode-right']")}))

(defn- open-desktop-solver!
  "Navigates to CV Solver on desktop and reads initial split-view state."
  [^js page url locs]
  (let [^js solver-link (:solver-link locs)
        ^js heading (:heading locs)
        ^js right-heading (:right-heading locs)
        ^js mode-bar (:mode-bar locs)
        ^js btn-split (:btn-split locs)]
    (-> (open-at-size! page 1280 720 url solver-link)
        (.then #(.click solver-link))
        (.then #(.waitFor heading #js {:timeout 5000}))
        (.then #(.waitFor mode-bar #js {:timeout 5000}))
        (.then #(js/Promise.all
                 #js [(.isVisible heading)
                      (.isVisible right-heading)
                      (.getAttribute btn-split "aria-pressed")]))
        (.then vec))))

(defn- check-desktop-right!
  "Switches split view to right-only mode and reads right-pane state."
  [locs]
  (let [^js btn-right (:btn-right locs)
        ^js heading (:heading locs)
        ^js right-heading (:right-heading locs)]
    (-> (.click btn-right)
        (.then #(wait-state heading "hidden" 5000))
        (.then #(js/Promise.all
                 #js [(.getAttribute btn-right "aria-pressed")
                      (.isVisible right-heading)]))
        (.then vec))))

(defn- check-desktop-left!
  "Switches split view to left-only mode and reads aria-pressed."
  [locs]
  (let [^js btn-left (:btn-left locs)
        ^js heading (:heading locs)
        ^js right-heading (:right-heading locs)]
    (-> (click-and-wait-pair! btn-left heading right-heading)
        (.then #(.getAttribute btn-left "aria-pressed")))))

(defn- check-desktop-split!
  "Switches split view back to split mode and reads aria-pressed."
  [locs]
  (let [^js btn-split (:btn-split locs)
        ^js right-heading (:right-heading locs)]
    (-> (.click btn-split)
        (.then #(wait-state right-heading "visible" 5000))
        (.then #(.getAttribute btn-split "aria-pressed")))))

(defn- desktop-nav-and-split-mode-flow!
  "Verifies desktop inline primary nav to CV Solver and split mode toggle."
  [^js page url]
  (let [locs (desktop-locs page)]
    (-> (open-desktop-solver! page url locs)
        (.then (fn [init] {:init init}))
        (.then #(then-assoc % :right (fn [] (check-desktop-right! locs))))
        (.then #(then-assoc % :left-pressed
                            (fn [] (check-desktop-left! locs))))
        (.then #(then-assoc % :split-pressed
                            (fn [] (check-desktop-split! locs)))))))

(deftest click-desktop-nav-and-split-mode-e2e-test
  (testing "Desktop nav reaches CV Solver and split-view switcher works"
    (async done
           (-> (support/with-app-page
                 (fn [page url errors]
                   (-> (desktop-nav-and-split-mode-flow! page url)
                       (.then
                        (fn [{:keys [init right left-pressed split-pressed]}]
                          (is (= [true true "true"] init))
                          (is (= ["true" true] right))
                          (is (= "true" left-pressed))
                          (is (= "true" split-pressed))
                          (is (empty? @errors)))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(defn- mobile-locs
  "Builds Playwright locators for mobile drawer and split-view tabs."
  [^js page]
  (let [^js drawer (.locator page "[data-testid='mobile-nav-drawer']")]
    {:nav-btn (.locator page "[title='Navigation']")
     :drawer drawer
     :solver-link (.getByRole drawer "link" #js {:name "CV Solver"})
     :heading (.getByText page "Multi-CV Solver")
     :right-heading (.locator page "text=Solved:")
     :tab-bar (.locator page "[data-testid='split-view-tabs']")
     :tab-left (.locator page "[data-testid='split-view-tab-left']")
     :tab-right (.locator page "[data-testid='split-view-tab-right']")}))

(defn- open-mobile-drawer!
  "Opens app at mobile viewport and clicks the navigation drawer button."
  [^js page url locs]
  (let [^js nav-btn (:nav-btn locs)
        ^js drawer (:drawer locs)]
    (-> (open-at-size! page 390 844 url nav-btn)
        (.then #(.click nav-btn))
        (.then #(wait-state drawer "visible" 5000)))))

(defn- read-mobile-init-state
  "Reads initial heading, drawer, and tab aria-selected state."
  [locs]
  (let [^js heading (:heading locs)
        ^js drawer (:drawer locs)
        ^js tab-left (:tab-left locs)
        ^js tab-right (:tab-right locs)]
    (js/Promise.all
     #js [(.isVisible heading)
          (.isHidden drawer)
          (.getAttribute tab-left "aria-selected")
          (.getAttribute tab-right "aria-selected")])))

(defn- open-mobile-solver!
  "Opens CV Solver via mobile drawer and returns initial tab state."
  [^js page url locs]
  (let [^js solver-link (:solver-link locs)
        ^js drawer (:drawer locs)
        ^js heading (:heading locs)
        ^js tab-bar (:tab-bar locs)]
    (-> (open-mobile-drawer! page url locs)
        (.then #(.click solver-link))
        (.then #(wait-state drawer "hidden" 5000))
        (.then #(wait-state heading "visible" 5000))
        (.then #(wait-state tab-bar "visible" 5000))
        (.then #(read-mobile-init-state locs))
        (.then vec))))

(defn- switch-mobile-tab!
  "Clicks tab btn, waits for show/hide, and returns tab state vector."
  [locs ^js btn ^js show-loc ^js hide-loc]
  (let [^js tab-left (:tab-left locs)
        ^js tab-right (:tab-right locs)]
    (-> (click-and-wait-pair! btn show-loc hide-loc)
        (.then #(js/Promise.all
                 #js [(.getAttribute tab-left "aria-selected")
                      (.getAttribute tab-right "aria-selected")
                      (.isVisible show-loc)]))
        (.then vec))))

(defn- mobile-drawer-and-tabs-flow!
  "Verifies mobile nav drawer navigation and split-view tab switching."
  [^js page url]
  (let [{:keys [tab-right tab-left heading right-heading] :as locs}
        (mobile-locs page)]
    (-> (open-mobile-solver! page url locs)
        (.then (fn [init] {:init init}))
        (.then #(then-assoc
                 % :right
                 (fn [] (switch-mobile-tab!
                         locs tab-right right-heading heading))))
        (.then #(then-assoc
                 % :left
                 (fn [] (switch-mobile-tab!
                         locs tab-left heading right-heading)))))))

(deftest click-mobile-drawer-and-tabs-e2e-test
  (testing "Mobile drawer navigates to CV Solver and split-view tabs switch"
    (async done
           (-> (support/with-app-page
                 (fn [page url errors]
                   (-> (mobile-drawer-and-tabs-flow! page url)
                       (.then (fn [{:keys [init right left]}]
                                (is (= [true true "true" "false"] init))
                                (is (= ["false" "true" true] right))
                                (is (= ["true" "false" true] left))
                                (is (empty? @errors)))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(defspec e2e-page-result-contract-pbt 30
  (prop/for-all [before (gen/elements ["#f8fafc" "#fdf6e3"])
                 after (gen/elements ["#2e3440"])]
                (let [res {:before before :after after}]
                  (and (support/valid-page-result? res)
                       (not= (:before res) (:after res))))))
