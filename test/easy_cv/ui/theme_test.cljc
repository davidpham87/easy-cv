(ns easy-cv.ui.theme-test
  "Unit, property-based, and Hiccup tests for MD3 themes and UI shell."
  (:require [clojure.test :refer [deftest is testing]]
            #?@(:cljs [[clojure.string :as str]
                       [clojure.test.check.clojure-test :refer [defspec]]
                       [clojure.test.check.generators :as gen]
                       [clojure.test.check.properties :as prop]
                       [day8.re-frame.test :as rf-test]
                       [easy-cv.ui.components.common :as common]
                       [easy-cv.ui.components.layout :as layout]
                       [easy-cv.ui.components.navigation :as nav]
                       [easy-cv.ui.core :as ui-core]
                       [easy-cv.ui.theme :as theme]
                       [re-frame.core :as rf]
                       [re-frame.db :as rf-db]])))

(def expected-themes
  "All 12 required chrome theme keywords."
  #{:light :dark :paper :zenburn :nord :nord-light :solarized-dark
    :solarized-light :material-ui :zerodark :gruvbox :catppuccin})

(deftest expected-theme-count-test
  (testing "Catalog defines all 12 expected theme keywords"
    (is (= 12 (count expected-themes)))
    (is (every? expected-themes [:light :dark :paper :zenburn]))))

#?(:cljs
   (defn- expand-hiccup
     "Recursively expands Reagent component vectors for Hiccup inspection."
     [node]
     (cond
       (and (vector? node) (fn? (first node)))
       (let [res (apply (first node) (rest node))]
         (expand-hiccup (if (fn? res) (res) res)))
       (vector? node) (mapv expand-hiccup node)
       (seq? node) (doall (map expand-hiccup node))
       :else node)))

#?(:cljs
   (defn- collect-tags
     "Collects all Hiccup element vectors matching tag keyword."
     [node tag]
     (cond
       (vector? node)
       (let [here (when (= tag (first node)) [node])]
         (into (vec here) (mapcat #(collect-tags % tag) (rest node))))
       (seq? node)
       (vec (mapcat #(collect-tags % tag) node))
       :else [])))

#?(:cljs
   (defn- find-by-testid
     "Finds the first Hiccup element matching :data-testid."
     [node testid]
     (cond
       (and (vector? node) (map? (second node))
            (= testid (:data-testid (second node))))
       node
       (vector? node) (some #(find-by-testid % testid) (rest node))
       (seq? node) (some #(find-by-testid % testid) node)
       :else nil)))

(def expected-catalog-themes
  "All 13 catalog options (12 palettes + :system)."
  (conj expected-themes :system))

#?(:cljs
   (deftest all-twelve-themes-and-dark-bg-test
     (testing "All 12 palettes + :system exist and :dark preserves #2e3440 bg"
       (is (= expected-themes (set (keys theme/theme-presets))))
       (is (= expected-catalog-themes (set (map :theme/key theme/theme-catalog))))
       (is (every? #(contains? #{:light :dark :system} (:theme/scheme %))
                   theme/theme-catalog))
       (is (= "light dark" (theme/color-scheme-value :system)))
       (is (= "light" (theme/color-scheme-value :light)))
       (is (= "dark" (theme/color-scheme-value :dark)))
       (let [dark (theme/theme-by-id :dark)
             dark-vars (theme/resolve-theme-colors dark)
             light-vars (theme/resolve-theme-colors (theme/theme-by-id :light))
             gruvbox (theme/theme-by-id :gruvbox)
             sol-light (theme/theme-by-id :solarized-light)
             sol-dark-vars (theme/resolve-theme-colors (theme/theme-by-id :solarized-dark))
             nord-light (theme/theme-by-id :nord-light)
             zenburn (theme/theme-by-id :zenburn)]
         (is (= "#2e3440" (:portal.colors/background dark)))
         (is (= "#2e3440" (get dark-vars "--bg-page")))
         (is (= "#0b0e14" (get dark-vars "--text-button-primary")))
         (is (= "#00141a" (get sol-dark-vars "--text-button-primary")))
         (is (= "#718096" (get light-vars "--border-default")))
         (is (= "#fb4934" (:portal.colors/exception gruvbox)))
         (is (= "#50656c" (:portal.colors/text sol-light)))
         (is (= "#8a5a10" (:portal.colors/tag nord-light)))
         (is (= "#4c6473" (:portal.colors/namespace nord-light)))
         (is (= "#9ab8b8" (:portal.colors/namespace zenburn)))
         (is (str/includes? (get dark-vars "--md-surface-container-high") "in oklab"))
         (is (not (str/includes? (get dark-vars "--md-surface-container-high") "in srgb")))))))

#?(:cljs
   (defspec all-themes-resolve-md3-vars-pbt 36
     (testing "Every theme resolves standard and flat MD3 CSS vars cleanly"
       (prop/for-all
        [k (gen/elements (vec expected-catalog-themes))]
        (let [palette (theme/theme-by-id k)
              vars (theme/resolve-theme-colors palette)
              req ["--bg-page" "--bg-card" "--text-primary" "--md-surface"
                   "--md-surface-container" "--md-surface-container-high"
                   "--md-primary" "--md-on-primary" "--md-secondary-container"
                   "--md-outline"]]
          (and (map? palette)
               (= "none" (get vars "--md-elevation-1"))
               (= "none" (get vars "--md-elevation-2"))
               (= "none" (get vars "--md-elevation-3"))
               (every? #(not (str/blank? (get vars %))) req)))))))

#?(:cljs
   (deftest theme-reframe-switching-and-fallback-test
     (testing "Theme dispatch switches all themes including :system and isolates [:ui :theme]"
       (rf-test/run-test-sync
        (rf/reg-event-db ::seed (fn [_ _] {:archive {:ok true}}))
        (rf/dispatch [::seed])
        (let [sub (rf/subscribe [:easy-cv.ui.theme/current-theme])]
          (doseq [k [:system :zenburn :catppuccin :nord :gruvbox :dark]]
            (rf/dispatch [:easy-cv.ui.theme/set-theme k])
            (is (= k @sub)))
          (rf/dispatch [:easy-cv.ui.theme/set-theme :unknown-theme])
          (is (= :light @sub))
          (is (= {:ok true} (:archive @rf-db/app-db))))))))

#?(:cljs
   (deftest theme-switcher-controls-render-test
     (testing "Top bar theme-toggle renders 4 quick buttons and 13 options"
       (rf-test/run-test-sync
        (rf/dispatch [:easy-cv.ui.theme/set-theme :zenburn])
        (let [tree (expand-hiccup [ui-core/theme-toggle])
              btns (collect-tags tree :button)
              opts (collect-tags tree :option)
              btn-labels (set (map last btns))]
          (is (= #{"Light" "Dark" "Paper" "Zenburn"} btn-labels))
          (is (= 13 (count opts)))
          (is (= expected-catalog-themes
                 (set (map #(keyword (get-in % [1 :value])) opts)))))))))

#?(:cljs
   (deftest md3-primitives-and-e2e-selectors-test
     (testing "Flat MD3 surfaces and E2E navigation selectors preserved"
       (let [btn (common/button {:variant :primary :size :sm} "Save")
             card (common/card {} "Body")
             bar (expand-hiccup [nav/top-bar {:active-label "Easy CV"
                                              :active-route :archive}])
             menu (expand-hiccup [nav/menu-button])
             nav-btn (first (collect-tags menu :button))
             split (layout/split-view {:ratio :1-2} [:div "L"] [:div "R"])]
         (is (str/includes? (get-in btn [1 :class]) "rounded-full"))
         (is (not (str/includes? (get-in btn [1 :class]) "shadow-")))
         (is (str/includes? (get-in card [1 :class]) "rounded-2xl"))
         (is (str/includes? (get-in split [1 :class]) theme/bg-page))
         (is (= :header (first bar)))
         (is (= :div (first split)))
         (is (= "Navigation" (get-in nav-btn [1 :title])))
         (is (some #(= "CV Solver" (:nav/label %)) nav/nav-items))))))

#?(:cljs
   (deftest m3-drawer-reframe-isolation-test
     (testing "Drawer toggle/close isolates [:ui :navigation :drawer-open?]"
       (rf-test/run-test-sync
        (rf/reg-event-db ::seed-nav
                         (fn [_ _] {:archive {:ok true}
                                    :ui {:theme :dark}}))
        (rf/dispatch [::seed-nav])
        (let [open-sub (rf/subscribe
                        [:easy-cv.ui.components.navigation/drawer-open?])]
          (is (false? @open-sub))
          (rf/dispatch [:easy-cv.ui.components.navigation/toggle-drawer])
          (is (true? @open-sub))
          (is (= {:ok true} (:archive @rf-db/app-db)))
          (is (= :dark (get-in @rf-db/app-db [:ui :theme])))
          (rf/dispatch [:easy-cv.ui.components.navigation/close-drawer])
          (is (false? @open-sub)))))))

#?(:cljs
   (deftest m3-drawer-hiccup-and-active-pill-test
     (testing "Native <dialog> drawer stays mounted with close btn and active pill"
       (rf-test/run-test-sync
        (let [closed (expand-hiccup [nav/top-bar {:active-route :solver}])
              closed-drawer (find-by-testid closed "m3-navigation-drawer")]
          (is (= :dialog (first closed-drawer)))
          (rf/dispatch [:easy-cv.ui.components.navigation/toggle-drawer])
          (let [open (expand-hiccup [nav/top-bar {:active-route :solver}])
                drawer (find-by-testid open "m3-navigation-drawer")
                close-b (find-by-testid open "close-drawer-btn")
                links (collect-tags drawer :a)
                solver-a (first (filter #(= "CV Solver" (last %)) links))]
            (is (= :dialog (first drawer)))
            (is (some? close-b))
            (is (str/includes? (get-in drawer [1 :class]) "w-72"))
            (is (not (str/includes? (get-in drawer [1 :class]) "shadow-")))
            (is (= "page" (get-in solver-a [1 :aria-current])))
            (is (str/includes? (get-in solver-a [1 :class])
                               theme/md-secondary-container))
            ((get-in drawer [1 :on-close]) nil)
            (let [sub (rf/subscribe
                       [:easy-cv.ui.components.navigation/drawer-open?])]
              (is (false? @sub)))))))))
