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

(defn- desktop-nav-and-split-mode-flow!
  "Verifies desktop inline primary nav to CV Solver and split-view mode toggle."
  [^js page url]
  (let [^js primary-nav (.locator page "nav[aria-label='Primary']")
        ^js solver-link (.getByRole primary-nav "link" #js {:name "CV Solver"})
        ^js heading (.getByText page "Multi-CV Solver")
        ^js right-pane-heading (.locator page "text=Solved:")
        ^js mode-bar (.locator page "[data-testid='split-view-desktop-mode']")
        ^js btn-split (.locator page "[data-testid='split-view-mode-split']")
        ^js btn-left (.locator page "[data-testid='split-view-mode-left']")
        ^js btn-right (.locator page "[data-testid='split-view-mode-right']")]
    (-> (.setViewportSize page #js {:width 1280 :height 720})
        (.then #(.goto page url #js {:waitUntil "domcontentloaded"}))
        (.then #(.waitFor solver-link #js {:timeout 8000}))
        (.then #(.click solver-link))
        (.then #(.waitFor heading #js {:timeout 5000}))
        (.then #(.waitFor mode-bar #js {:timeout 5000}))
        (.then (fn []
                 (js/Promise.all
                  #js [(.isVisible heading)
                       (.isVisible right-pane-heading)
                       (.getAttribute btn-split "aria-pressed")])))
        (.then (fn [init-state]
                 (-> (.click btn-right)
                     (.then #(.waitFor heading #js {:state "hidden" :timeout 5000}))
                     (.then (fn []
                              (js/Promise.all
                               #js [(.getAttribute btn-right "aria-pressed")
                                    (.isVisible right-pane-heading)])))
                     (.then (fn [right-state]
                              (-> (.click btn-left)
                                  (.then #(.waitFor heading #js {:state "visible" :timeout 5000}))
                                  (.then #(.waitFor right-pane-heading #js {:state "hidden" :timeout 5000}))
                                  (.then #(.getAttribute btn-left "aria-pressed"))
                                  (.then (fn [left-pressed]
                                           (-> (.click btn-split)
                                               (.then #(.waitFor right-pane-heading #js {:state "visible" :timeout 5000}))
                                               (.then #(.getAttribute btn-split "aria-pressed"))
                                               (.then (fn [split-pressed]
                                                        {:init (vec init-state)
                                                         :right (vec right-state)
                                                         :left-pressed left-pressed
                                                         :split-pressed split-pressed}))))))))))))))

(deftest click-desktop-nav-and-split-mode-e2e-test
  (testing "Desktop inline primary nav navigates to CV Solver and split-view switcher works"
    (async done
           (-> (support/with-app-page
                 (fn [page url errors]
                   (-> (desktop-nav-and-split-mode-flow! page url)
                       (.then (fn [{:keys [init right left-pressed split-pressed]}]
                                (is (= [true true "true"] init))
                                (is (= ["true" true] right))
                                (is (= "true" left-pressed))
                                (is (= "true" split-pressed))
                                (is (empty? @errors)))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(defn- mobile-drawer-and-tabs-flow!
  "Verifies mobile nav drawer navigation and split-view mobile tab switching."
  [^js page url]
  (let [^js nav-btn (.locator page "[title='Navigation']")
        ^js drawer (.locator page "[data-testid='mobile-nav-drawer']")
        ^js solver-link (.getByRole drawer "link" #js {:name "CV Solver"})
        ^js heading (.getByText page "Multi-CV Solver")
        ^js right-pane-heading (.locator page "text=Solved:")
        ^js tab-bar (.locator page "[data-testid='split-view-tabs']")
        ^js tab-left (.locator page "[data-testid='split-view-tab-left']")
        ^js tab-right (.locator page "[data-testid='split-view-tab-right']")]
    (-> (.setViewportSize page #js {:width 390 :height 844})
        (.then #(.goto page url #js {:waitUntil "domcontentloaded"}))
        (.then #(.waitFor nav-btn #js {:timeout 8000}))
        (.then #(.click nav-btn))
        (.then #(.waitFor drawer #js {:state "visible" :timeout 5000}))
        (.then #(.click solver-link))
        (.then #(.waitFor drawer #js {:state "hidden" :timeout 5000}))
        (.then #(.waitFor heading #js {:state "visible" :timeout 5000}))
        (.then #(.waitFor tab-bar #js {:state "visible" :timeout 5000}))
        (.then (fn []
                 (js/Promise.all
                  #js [(.isVisible heading)
                       (.isHidden drawer)
                       (.getAttribute tab-left "aria-selected")
                       (.getAttribute tab-right "aria-selected")])))
        (.then (fn [init-state]
                 (-> (.click tab-right)
                     (.then #(.waitFor right-pane-heading #js {:state "visible" :timeout 5000}))
                     (.then #(.waitFor heading #js {:state "hidden" :timeout 5000}))
                     (.then (fn []
                              (js/Promise.all
                               #js [(.getAttribute tab-left "aria-selected")
                                    (.getAttribute tab-right "aria-selected")
                                    (.isVisible right-pane-heading)])))
                     (.then (fn [right-state]
                              (-> (.click tab-left)
                                  (.then #(.waitFor heading #js {:state "visible" :timeout 5000}))
                                  (.then #(.waitFor right-pane-heading #js {:state "hidden" :timeout 5000}))
                                  (.then (fn []
                                           (js/Promise.all
                                            #js [(.getAttribute tab-left "aria-selected")
                                                 (.getAttribute tab-right "aria-selected")
                                                 (.isVisible heading)])))
                                  (.then (fn [left-state]
                                           {:init (vec init-state)
                                            :right (vec right-state)
                                            :left (vec left-state)})))))))))))

(deftest click-mobile-drawer-and-tabs-e2e-test
  (testing "Mobile drawer navigates to CV Solver, closes, and split-view tabs switch cleanly"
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
