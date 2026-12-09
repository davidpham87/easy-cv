(ns easy-cv.ui.styles-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [easy-cv.ui.styles :as styles]
            [malli.core :as m]
            #?@(:cljs [[day8.re-frame.test :as rf-test]
                       [easy-cv.ui.components.common :as common]
                       [easy-cv.ui.components.layout :as layout]
                       [easy-cv.ui.components.navigation :as nav]
                       [easy-cv.ui.theme :as theme]
                       [easy-cv.ui.views.preview :as preview]
                       [easy-cv.ui.views.preview-style :as preview-style]
                       [re-frame.core :as rf]
                       [re-frame.db :as rf-db]])))

(def ^:private hex-gen
  (gen/fmap #(apply str "#" %)
            (gen/vector (gen/elements (seq "0123456789abcdef")) 6)))

(defspec all-style-preset-combinations-resolve-test 60
  (testing "Every design, layout, font, density, and chip combo resolves"
    (prop/for-all
     [design (gen/elements (keys styles/design-presets))
      layout-k (gen/elements (keys styles/layout-presets))
      font (gen/elements (keys styles/font-presets))
      density (gen/elements (keys styles/density-presets))
      chip-style (gen/elements (keys styles/chip-presets))
      palette (gen/elements (keys styles/color-palettes))]
     (let [cfg {:design design
                :layout layout-k
                :font font
                :density density
                :chip-style chip-style
                :palette palette}
           resolved (styles/resolve-cv-classes cfg)]
       (and (m/validate styles/StyleConfig cfg)
            (styles/valid-resolved-classes? resolved)
            (= (get styles/chip-presets chip-style) (:badge resolved))
            (every? #(not (str/blank? %)) (vals resolved)))))))

(defspec color-palette-and-custom-colors-resolve-test 50
  (testing "Custom hex colors override palette defaults cleanly"
    (prop/for-all
     [design (gen/elements (keys styles/design-presets))
      palette (gen/elements (keys styles/color-palettes))
      hdr-bg hex-gen
      chip-bg hex-gen
      accent hex-gen]
     (let [colors {:header-bg hdr-bg :chip-bg chip-bg :accent accent}
           cfg {:design design :palette palette :colors colors}
           resolved (styles/resolve-cv-colors cfg)]
       (and (m/validate styles/StyleConfig cfg)
            (m/validate styles/ColorMap resolved)
            (= hdr-bg (:header-bg resolved))
            (= chip-bg (:chip-bg resolved))
            (= accent (:accent resolved))
            (every? #(contains? resolved %)
                    [:sheet-bg :text :muted :item-title :header-fg :accent
                     :chip-bg :chip-fg :chip-border]))))))

(deftest design-colors-fallback-and-compact-grid-print-test
  (testing "When :palette is nil, resolve-cv-colors falls back to design->colors"
    (doseq [d (keys styles/design-presets)]
      (let [resolved (styles/resolve-cv-colors {:design d})]
        (is (contains? styles/design->colors d))
        (is (m/validate styles/ColorMap resolved))
        (is (= (get-in styles/design->colors [d :accent]) (:accent resolved)))
        (is (= (get-in styles/design->colors [d :sheet-bg]) (:sheet-bg resolved)))))
    (is (= "#3f3f3f" (:sheet-bg (styles/resolve-cv-colors {:design :zenburn-cv}))))
    (is (= "#eef2ff" (:header-bg (styles/resolve-cv-colors {:design :material-tonal}))))
    (is (= "#4f46e5" (:top-border (styles/resolve-cv-colors {:design :modern}))))
    (is (= "#dc2626" (:top-border (styles/resolve-cv-colors {:design :swiss-editorial})))))
  (testing ":zenburn-cv badge uses high-contrast #f0dfaf text on #4f4f4f"
    (is (= "#f0dfaf" (:chip-fg (styles/resolve-cv-colors {:design :zenburn-cv}))))
    (is (str/includes? (get-in styles/design-presets [:zenburn-cv :badge])
                       "text-[#f0dfaf]")))
  (testing "Layout presets use Tailwind v4 container variants (@2xl:) and preserve print:"
    (let [tc (:two-col styles/layout-presets)
          sb (:sidebar styles/layout-presets)
          cg (:compact-grid styles/layout-presets)]
      (is (str/includes? (:body tc) "@2xl:grid-cols-12"))
      (is (str/includes? (:main-col tc) "@2xl:col-span-7"))
      (is (str/includes? (:side-col tc) "@2xl:col-span-5"))
      (is (str/includes? (:body sb) "@2xl:grid-cols-3"))
      (is (str/includes? (:body cg) "@2xl:grid-cols-3"))
      (is (str/includes? (:body cg) "print:grid-cols-3"))
      (is (str/includes? (:main-col cg) "print:col-span-2"))
      (is (str/includes? (:main-col cg) "min-w-0"))
      (is (str/includes? (:side-col cg) "print:col-span-1"))
      (is (str/includes? (:side-col cg) "min-w-0"))
      (is (str/includes? (:side-col cg) "print:border-t-0"))
      (is (str/includes? (:side-col cg) "print:border-l"))
      (is (str/includes? (:side-col cg) "print:pl-4"))))
  (testing "Headings use text-balance and body items use text-pretty"
    (doseq [[_ d] styles/design-presets]
      (is (str/includes? (:title d) "text-balance"))
      (is (str/includes? (:section-title d) "text-balance")))
    (doseq [[_ sp] styles/density-presets]
      (is (str/includes? (:item sp) "text-pretty")))))

(deftest style-bundles-and-overrides-test
  (testing "Predefined bundles, preset counts, and overrides resolve cleanly"
    (is (= 8 (count styles/design-presets)))
    (is (= 5 (count styles/layout-presets)))
    (is (= 5 (count styles/font-presets)))
    (is (= 5 (count styles/chip-presets)))
    (is (= 6 (count styles/color-palettes)))
    (doseq [[_ bundle] styles/style-bundles]
      (let [resolved (styles/resolve-cv-classes
                      (assoc bundle :class-overrides {:title "tracking-wide"}))]
        (is (styles/valid-resolved-classes? resolved))
        (is (str/includes? (:title resolved) "tracking-wide"))))))

#?(:cljs
   (deftest theme-slice-isolation-test
     (testing "Setting theme updates only [:ui :theme] without cross-slice leak"
       (rf-test/run-test-sync
        (rf/reg-event-db
         ::seed-db
         (fn [_ _]
           {:archive {:fact/count 3}
            :solver {:cv/active :academic}
            :editor {:editor/mode :edn}
            :ui {:theme :light}}))
        (rf/dispatch [::seed-db])
        (let [sub (rf/subscribe [:easy-cv.ui.theme/current-theme])]
          (is (every? #(contains? theme/theme-presets %)
                      [:light :dark :paper]))
          (is (= :light @sub))
          (rf/dispatch [:easy-cv.ui.theme/set-theme :dark])
          (is (= :dark @sub))
          (rf/dispatch [:easy-cv.ui.theme/set-theme :paper])
          (is (= :paper @sub))
          (is (= {:fact/count 3} (:archive @rf-db/app-db)))
          (is (= {:cv/active :academic} (:solver @rf-db/app-db)))
          (is (= {:editor/mode :edn} (:editor @rf-db/app-db))))))))

#?(:cljs
   (deftest ui-components-hiccup-smoke-test
     (testing "Common, layout, and navigation primitives produce valid hiccup"
       (let [btn (common/button {:variant :primary :size :sm} "Save")
             bdg (common/badge {} "Clojure")
             split (layout/split-view {:ratio :1-2} [:div "L"] [:div "R"])
             bar (nav/top-bar {:active-label "CV Solver"})]
         (is (= :button (first btn)))
         (is (= :span (first bdg)))
         (is (= :div (first split)))
         (is (= :header (first bar)))))))

#?(:cljs
   (defn- expand-hiccup
     [node]
     (cond
       (and (vector? node) (fn? (first node)))
       (expand-hiccup (apply (first node) (rest node)))
       (vector? node) (mapv expand-hiccup node)
       (seq? node) (map expand-hiccup node)
       :else node)))

#?(:cljs
   (defn- find-select-by-testid
     [node testid]
     (cond
       (and (vector? node)
            (= :select (first node))
            (= testid (:data-testid (second node))))
       node
       (sequential? node)
       (some #(find-select-by-testid % testid) node)
       :else nil)))

#?(:cljs
   (defn- collect-options
     [node]
     (cond
       (and (vector? node) (= :option (first node))) [node]
       (sequential? node) (mapcat collect-options node)
       :else nil)))

#?(:cljs
   (deftest title-order-preview-style-test
     (testing "Default :title-order and toggle via apply-style-to-canonical"
       (let [base-cv {:cv/id :test :cv/style {:theme :academic}}
             def-cv (preview/apply-style-to-canonical base-cv {})
             pos-cv (preview/apply-style-to-canonical
                     base-cv {:title-order :position-first})]
         (is (= :institution-first (:title-order preview/default-style)))
         (is (= :institution-first (get-in def-cv [:cv/style :title-order])))
         (is (= :position-first (get-in pos-cv [:cv/style :title-order])))))
     (testing "Re-frame set-style-opt updates :title-order subscription"
       (rf-test/run-test-sync
        (let [sub (rf/subscribe [:easy-cv.ui.views.preview/style-config])
              evt :easy-cv.ui.views.preview/set-style-opt]
          (is (= :institution-first (:title-order @sub)))
          (rf/dispatch [evt :title-order :position-first])
          (is (= :position-first (:title-order @sub)))
          (rf/dispatch [evt :title-order :institution-first])
          (is (= :institution-first (:title-order @sub))))))))

#?(:cljs
   (deftest style-customizer-title-order-hiccup-test
     (testing "Style customizer renders title-order select & handles change"
       (rf-test/run-test-sync
        (let [sub (rf/subscribe [:easy-cv.ui.views.preview/style-config])
              h1 (expand-hiccup (preview-style/style-customizer-panel {}))
              s1 (find-select-by-testid h1 "cv-title-order-select")
              opts (map #(:value (second %)) (collect-options s1))
              h2 (expand-hiccup (preview-style/style-customizer-panel
                                 {:title-order :position-first}))
              s2 (find-select-by-testid h2 "cv-title-order-select")]
          (is (some? s1))
          (is (= "institution-first" (:value (second s1))))
          (is (= ["institution-first" "position-first"] opts))
          (is (= "position-first" (:value (second s2))))
          ((:on-change (second s1))
           #js {:target #js {:value "position-first"}})
          (is (= :position-first (:title-order @sub))))))))
