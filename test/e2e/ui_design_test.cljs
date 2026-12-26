(ns e2e.ui-design-test
  "Playwright E2E and PBT tests for themes, archive, editor, preview, solver."
  (:require [cljs.reader :as reader]
            [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [e2e.support :as support]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.ui.styles :as styles]
            [easy-cv.ui.theme :as theme]))

(defn- tid
  "Returns Playwright locator for [data-testid='id']."
  [^js page id]
  (.locator page (str "[data-testid='" id "']")))

(defn- click-tid!
  "Clicks element matching [data-testid='id']."
  [^js page id]
  (.click (tid page id)))

(defn- p-steps
  "Runs zero-arg promise thunks sequentially, returning final value."
  [& thunks]
  (reduce (fn [p f] (.then p (fn [_] (f)))) (js/Promise.resolve nil) thunks))

(defn- save!
  "Stores promise result into atom a under key k."
  [p a k]
  (.then p (fn [v] (swap! a assoc k v))))

(defn- txt!
  "Saves [data-testid='id'] textContent into atom a under k."
  [^js page id a k]
  (save! (.textContent (tid page id)) a k))

(defn- val!
  "Saves [data-testid='id'] inputValue into atom a under k."
  [^js page id a k]
  (save! (.inputValue (tid page id)) a k))

(defn- run-e2e!
  "Runs async Playwright flow with result atom and invokes check!."
  [done flow! check!]
  (-> (support/with-app-page
        (fn [page url errors]
          (let [res (atom {})]
            (.then (flow! page url res) #(check! @res @errors)))))
      (.catch (fn [err] (is (nil? err))))
      (.finally done)))

(defn- goto!
  "Navigates page to url+hash and waits for wait-sel."
  [^js page url hash-path wait-sel]
  (p-steps
   #(.goto page (str url hash-path) #js {:waitUntil "domcontentloaded"})
   #(.waitFor (.locator page wait-sel) #js {:timeout 8000})))

(defn- wait-fn!
  "Waits up to 5s for in-page predicate f with optional arg."
  ([^js page f] (wait-fn! page f nil))
  ([^js page f arg] (.waitForFunction page f arg #js {:timeout 5000})))

(defn- wait-text!
  "Waits until DOM selector textContent includes needle."
  [^js page sel needle]
  (wait-fn! page
            (fn [[q s]]
              (let [el (.querySelector js/document q)]
                (boolean (and el (>= (.indexOf (.-textContent el) s) 0)))))
            #js [sel needle]))

(defn- save-bg!
  "Awaits --bg-page hex and stores it into res[k]."
  [^js page hex res k]
  (p-steps #(wait-fn! page
                      (fn [h] (= h (.. js/document -documentElement -style
                                       (getPropertyValue "--bg-page"))))
                      hex)
           #(save! (.evaluate page
                              (fn [] (.. js/document -documentElement -style
                                         (getPropertyValue "--bg-page"))))
                   res k)))

(defn- switch-theme!
  "Selects theme-val in theme-select, awaits hex, and stores in res[k]."
  [^js page theme-val hex res k]
  (p-steps #(.selectOption (tid page "theme-select") theme-val)
           #(save-bg! page hex res k)))

(defn- run-themes-flow!
  "Tests Zenburn quick pill and Gruvbox/Catppuccin select themes."
  [^js page url res]
  (p-steps #(goto! page url "" "header button:has-text('Zenburn')")
           #(.click (.locator page "header button:has-text('Zenburn')"))
           #(save-bg! page "#383838" res :zenburn)
           #(switch-theme! page "gruvbox" "#282828" res :gruvbox)
           #(switch-theme! page "catppuccin" "#1e1e2e" res :catppuccin)))

(deftest zenburn-and-bb-themes-e2e-test
  (testing "Zenburn button and theme-select switch CSS --bg-page vars"
    (async done
           (run-e2e! done run-themes-flow!
                     (fn [res errs]
                       (is (= ["#383838" "#282828" "#1e1e2e"]
                              (mapv res [:zenburn :gruvbox :catppuccin])))
                       (is (empty? errs)))))))

(defn- wait-ed!
  "Waits until inspector-code-editor holds JSON (true) or contains substr."
  [^js page target]
  (wait-fn! page
            (fn [t]
              (let [el (.querySelector
                        js/document "[data-testid='inspector-code-editor']")
                    txt (when el (.trim (.-value el)))]
                (boolean (and txt (if (= t true)
                                    (and (= 123 (.charCodeAt txt 0))
                                         (>= (.indexOf txt "\":") 0))
                                    (>= (.indexOf txt t) 0))))))
            target))

(defn- append-e2e-label
  "Appends E2E suffix to the primary label key of an entity EDN string."
  [edn-txt]
  (let [m (reader/read-string edn-txt)
        ks [:skill/name :org/name :project/name :history/title
            :person/name :document/name :hobby/name :cv/title]
        k (first (filter #(contains? m %) ks))]
    (pr-str (if k (update m k str " E2E") m))))

(defn- edit-reset-save-fact!
  "Selects education row, tests reset, edits & saves EDN in inspector."
  [^js page res]
  (let [^js ed (tid page "inspector-code-editor")
        row (.first (.locator page "table tbody tr:has-text('education')"))]
    (p-steps #(.click row)
             #(click-tid! page "inspector-fmt-edn")
             #(wait-ed! page ":history/title")
             #(val! page "inspector-code-editor" res :row-edn)
             #(.fill ed (append-e2e-label (:row-edn @res)))
             #(click-tid! page "inspector-reset-btn")
             #(wait-text! page "[data-testid='inspector-status']" "Ready")
             #(txt! page "inspector-status" res :rst-st)
             #(.fill ed (append-e2e-label (:row-edn @res)))
             #(click-tid! page "inspector-save-btn")
             #(wait-text! page "[data-testid='inspector-status']" "Saved")
             #(wait-text! page "table tbody" "E2E")
             #(txt! page "inspector-status" res :sav-st))))

(defn- inspect-and-remove-fact!
  "Clicks graph node, reads EDN/JSON, edits/saves row, removes via btn."
  [^js page res]
  (let [nsel "[data-testid='archive-network-graph'] g.graph-node"
        ^js rows (.locator page "table tbody tr")]
    (p-steps #(.waitFor (.first (.locator page nsel)) #js {:timeout 8000})
             #(.click (.first (.locator page nsel)))
             #(.waitFor (tid page "inspector-code-editor") #js {:timeout 5000})
             #(val! page "inspector-code-editor" res :edn)
             #(click-tid! page "inspector-fmt-json")
             #(wait-ed! page true)
             #(val! page "inspector-code-editor" res :json)
             #(edit-reset-save-fact! page res)
             #(save! (.count rows) res :cnt0)
             #(click-tid! page "inspector-remove-btn")
             #(wait-fn! page
                        (fn [n] (= n (.-length (.querySelectorAll
                                                js/document "table tbody tr"))))
                        (dec (:cnt0 @res)))
             #(save! (.count rows) res :cnt1))))

(defn- run-archive-flow!
  "Navigates to #/archive and tests sort, filter, graph, edit, save, remove."
  [^js page url res]
  (let [^js chip (.first (.locator page
                                   "[data-testid='tag-facet-chips'] button"))
        ^js rows (.locator page "table tbody tr")]
    (p-steps #(goto! page url "#/archive"
                     "[data-testid='archive-network-graph']")
             #(click-tid! page "sort-by-kind")
             #(click-tid! page "sort-dir-toggle")
             #(wait-text! page "[data-testid='sort-dir-toggle']" "Desc")
             #(txt! page "sort-dir-toggle" res :dir-txt)
             #(save! (.count rows) res :before)
             #(.click chip)
             #(save! (.count rows) res :after)
             #(.click chip)
             #(save! (.textContent (.first rows)) res :row)
             #(inspect-and-remove-fact! page res))))

(deftest archive-graph-and-inspector-e2e-test
  (testing "Archive sort, filter, graph click, live edit, save & remove"
    (async done
           (run-e2e! done run-archive-flow!
                     (fn [{:keys [dir-txt before after row edn json
                                  rst-st sav-st cnt0 cnt1]} errs]
                       (is (= "Desc ↓" dir-txt))
                       (is (and (> before 0) (<= after before)
                                (not (str/blank? row))))
                       (is (str/includes? edn ":"))
                       (is (object? (js/JSON.parse json)))
                       (is (= ["Ready" "Saved" (dec cnt0)]
                              [rst-st sav-st cnt1]))
                       (is (empty? errs)))))))

(defn- read-editor-tabs!
  "Inspects Schema Spec and LLM PDF->CV Prompt tabs in #/editor."
  [^js page res]
  (let [^js sch (tid page "schema-spec-panel")
        ^js prm (tid page "llm-prompt-output")
        ^js edn-btn (.last (.getByRole page "button"
                                       #js {:name "EDN" :exact true}))]
    (p-steps #(.click (.getByRole page "tab"
                                  #js {:name "Schema Spec (Export)"}))
             #(.waitFor sch #js {:timeout 5000})
             #(save! (.textContent sch) res :schema)
             #(.click (.getByRole page "tab"
                                  #js {:name "LLM PDF->CV Prompt"}))
             #(.waitFor prm #js {:timeout 5000})
             #(save! (.textContent prm) res :json-ld-prompt)
             #(.click edn-btn)
             #(wait-text! page "[data-testid='llm-prompt-output']"
                          ":person/name")
             #(save! (.textContent prm) res :edn-prompt))))

(defn- run-editor-flow!
  "Navigates to #/editor and exercises starter example, schema, and prompt."
  [^js page url res]
  (let [^js val-el (.getByText page "No Malli validation errors.")]
    (p-steps #(goto! page url "#/editor" "[data-testid='load-example-btn']")
             #(click-tid! page "load-example-btn")
             #(wait-fn! page
                        (fn []
                          (let [t (.querySelector js/document "textarea")]
                            (boolean (and t (pos? (.-length
                                                   (.trim (.-value t)))))))))
             #(save! (.inputValue (.first (.locator page "textarea"))) res :buf)
             #(save! (.isVisible val-el) res :valid?)
             #(read-editor-tabs! page res))))

(deftest editor-guide-schema-and-llm-prompt-e2e-test
  (testing "Editor loads example, renders Schema Spec and LLM PDF->CV Prompt"
    (async done
           (run-e2e! done run-editor-flow!
                     (fn [{:keys [buf valid? schema json-ld-prompt edn-prompt]}
                          errs]
                       (is (and (not (str/blank? buf)) (true? valid?)))
                       (is (every? #(str/includes? schema %)
                                   ["Schema.org" "JSON Schema"]))
                       (is (every? #(str/includes? json-ld-prompt %)
                                   ["JSON-LD" "YYYY-MM"]))
                       (is (str/includes? edn-prompt ":person/name"))
                       (is (empty? errs)))))))

(defn- wait-sheet-bg!
  "Waits until #cv-sheet selector computed backgroundColor matches rgb-str."
  [^js page sel rgb-str]
  (wait-fn! page
            (fn [[q expected]]
              (let [el (.querySelector js/document q)]
                (boolean (and el (= expected (.-backgroundColor
                                              (js/getComputedStyle el)))))))
            #js [sel rgb-str]))

(defn- read-sheet-colors
  "Reads computed header and chip backgroundColor from #cv-sheet."
  [^js page]
  (.evaluate page
             #(let [h (.querySelector js/document "#cv-sheet header")
                    c (.querySelector js/document
                                      "#cv-sheet article span[style]")]
                #js {:hdrBg (.-backgroundColor (js/getComputedStyle h))
                     :chipBg (.-backgroundColor (js/getComputedStyle c))})))

(defn- read-edu-heading!
  "Reads first Education article h3 and subtitle text from #cv-sheet."
  [^js page]
  (.evaluate (.first (.locator page "#cv-sheet section"
                               #js {:hasText "Education"}))
             (fn [s]
               (let [art (.querySelector s "article")]
                 #js {:h3 (.-textContent (.querySelector art "h3"))
                      :sub (.-textContent (aget (.-children art) 1))}))))

(defn- wait-edu-chg!
  "Waits until Education article h3 differs from prev-h3."
  [^js page prev-h3]
  (wait-fn!
   page
   (fn [old]
     (let [secs (.querySelectorAll js/document "#cv-sheet section")
           edu (.find (js/Array.from secs)
                      #(= "Education"
                          (some-> (.querySelector % "h2") .-textContent)))
           h3 (when edu (.querySelector edu "article h3"))]
       (boolean (and h3 (not= old (.-textContent h3))))))
   prev-h3))

(defn- toggle-title-order!
  "Tests cv-title-order-select toggling institution-first <-> position-first."
  [^js page res]
  (let [^js sel (tid page "cv-title-order-select")]
    (p-steps #(val! page "cv-title-order-select" res :def-ord)
             #(save! (read-edu-heading! page) res :r1)
             #(.selectOption sel "position-first")
             #(wait-edu-chg! page (.-h3 ^js (:r1 @res)))
             #(save! (read-edu-heading! page) res :r2)
             #(.selectOption sel "institution-first")
             #(wait-edu-chg! page (.-h3 ^js (:r2 @res)))
             #(save! (read-edu-heading! page) res :r3))))

(defn- run-preview-flow!
  "Tests CV colors, Title Order toggle on #cv-sheet, and React-PDF build."
  [^js page url res]
  (p-steps #(goto! page url "#/preview" "[data-testid='cv-palette-zenburn']")
           #(click-tid! page "cv-palette-zenburn")
           #(wait-sheet-bg! page "#cv-sheet header" "rgb(63, 63, 63)")
           #(.fill (tid page "cv-color-chip-bg") "#123456")
           #(wait-sheet-bg! page "#cv-sheet article span[style]"
                            "rgb(18, 52, 86)")
           #(save! (read-sheet-colors page) res :cols)
           #(toggle-title-order! page res)
           #(click-tid! page "compile-react-pdf-btn")
           #(support/wait-for-pdf-status! page 20000)
           #(txt! page "latex-compile-status" res :status-txt)
           #(save! (support/read-pdf-blob-info page) res :pdf)))

(deftest preview-style-personalization-and-pdf-e2e-test
  (testing "CV style, title-order toggle, #cv-sheet, and React-PDF build"
    (async done
           (run-e2e! done run-preview-flow!
                     (fn [{:keys [^js cols def-ord ^js r1 ^js r2 ^js r3
                                  status-txt ^js pdf]} errs]
                       (is (= ["rgb(63, 63, 63)" "rgb(18, 52, 86)"
                               "institution-first"]
                              [(.-hdrBg cols) (.-chipBg cols) def-ord]))
                       (is (and (not= (.-h3 r1) (.-h3 r2))
                                (str/includes? (.-sub r1) (.-h3 r2))
                                (str/includes? (.-sub r2) (.-h3 r1))
                                (= (.-h3 r1) (.-h3 r3))))
                       (is (and (str/includes? status-txt "Compiled PDF")
                                (str/starts-with? (str (.-src pdf)) "blob:")
                                (= "%PDF-" (.-head pdf))
                                (> (.-bytes pdf) 500)))
                       (is (empty? errs)))))))

(defn- read-shadows
  "Reads computed boxShadow of drawer and fact-inspector card."
  [^js page]
  (.evaluate page
             #(let [s (fn [id]
                        (.-boxShadow (js/getComputedStyle
                                      (.querySelector
                                       js/document
                                       (str "[data-testid='" id "']")))))]
                #js {:drawer (s "m3-navigation-drawer")
                     :card (s "fact-inspector")})))

(defn- run-drawer-flow!
  "Opens M3 <dialog> drawer, checks flat box-shadow, closes via button and Escape."
  [^js page url res]
  (let [^js nav (.locator page "button[aria-label='Navigation']")
        ^js drw (tid page "m3-navigation-drawer")]
    (p-steps #(goto! page url "#/archive" "button[aria-label='Navigation']")
             #(.click nav)
             #(.waitFor drw #js {:state "visible" :timeout 5000})
             #(save! (read-shadows page) res :sh)
             #(click-tid! page "close-drawer-btn")
             #(.waitFor drw #js {:state "hidden" :timeout 5000})
             #(save! (.evaluate drw (fn [^js el] (if (.-open el) 1 0)))
                     res :after-btn)
             #(.click nav)
             #(.waitFor drw #js {:state "visible" :timeout 5000})
             #(.press (.-keyboard page) "Escape")
             #(.waitFor drw #js {:state "hidden" :timeout 5000})
             #(save! (.evaluate drw (fn [^js el] (if (.-open el) 1 0)))
                     res :after-scrim))))

(defn- flat-shadow?
  "True when computed boxShadow is 'none' or zero-px layers."
  [s]
  (or (= s "none")
      (every? #(zero? (js/parseFloat %))
              (re-seq #"\d+(?:\.\d+)?(?=px)" (str s)))))

(deftest m3-drawer-and-flat-ui-e2e-test
  (testing "M3 Navigation Drawer opens/closes via button+Escape with flat UI"
    (async done
           (run-e2e! done run-drawer-flow!
                     (fn [{:keys [^js sh after-btn after-scrim]} errs]
                       (is (every? flat-shadow? [(.-drawer sh) (.-card sh)]))
                       (is (zero? (+ after-btn after-scrim)))
                       (is (empty? errs)))))))

(defn- run-web-profiles-flow!
  "Checks web profile tiers in tier-select and loads academic-prof."
  [^js page url res]
  (p-steps #(goto! page url "#/archive" "[data-testid='tier-select']")
           #(save! (.evaluate (tid page "tier-select")
                              (fn [s]
                                (js/Array.from (.-options s)
                                               (fn [o] (.-value o)))))
                   res :opts)
           #(.selectOption (tid page "tier-select") "academic-prof")
           #(click-tid! page "load-tier-btn")
           #(wait-text! page "table tbody"
                        "Full Professor of Distributed Systems")
           #(save! (.textContent (.locator page "table tbody")) res :tbody)))

(deftest archive-web-profiles-e2e-test
  (testing "Archive tier-select exposes web profiles and loads multi-role"
    (async done
           (run-e2e! done run-web-profiles-flow!
                     (fn [{:keys [opts tbody]} errs]
                       (let [os (set (js->clj opts))]
                         (is (every? os ["academic-prof" "civil-engineer"
                                         "investment-banker"
                                         "aerospace-engineer"])))
                       (is (every? #(str/includes? tbody %)
                                   ["Full Professor of Distributed Systems"
                                    "Associate Professor (Tenure Track)"
                                    "Assistant Professor" "ETH Zurich"]))
                       (is (empty? errs)))))))

(defn- edit-solver-node!
  "Opens first education Edit editor, toggles display/hl, applies override."
  [^js page res]
  (let [^js ed (tid page "solver-node-editor")
        ^js st (tid page "solver-node-editor-status")]
    (p-steps #(click-tid! page "solver-type-pill-education")
             #(.click (.first (.getByRole page "button" #js {:name "Edit"})))
             #(.waitFor ed #js {:timeout 5000})
             #(click-tid! page "solver-toggle-hl-0")
             #(wait-text! page "[data-testid='solver-toggle-hl-0']" "[Hidden]")
             #(click-tid! page "solver-toggle-item-display-btn")
             #(wait-text! page "[data-testid='solver-toggle-item-display-btn']"
                          "Show Fact")
             #(click-tid! page "solver-apply-override-btn")
             #(.waitFor st #js {:timeout 5000})
             #(txt! page "solver-node-editor-status" res :status)
             #(click-tid! page "solver-close-editor-btn")
             #(.waitFor ed #js {:state "detached" :timeout 5000})
             #(save! (.count ed) res :ed-cnt))))

(defn- run-solver-flow!
  "Navigates to #/solver and tests grouping, bounds, and node+hl editor."
  [^js page url res]
  (let [q "[data-testid='solver-max-nodes-select']"]
    (p-steps #(goto! page url "#/solver" "[data-testid='solver-type-nav']")
             #(txt! page "solver-count-banner" res :banner)
             #(.selectOption (tid page "solver-max-nodes-select") "24")
             #(wait-fn! page (fn [[sel v]]
                               (= v (.-value (.querySelector js/document sel))))
                        #js [q "24"])
             #(val! page "solver-max-nodes-select" res :max-val)
             #(edit-solver-node! page res))))

(deftest solver-grouped-and-node-editor-e2e-test
  (testing "Solver groups facts, bounds nodes, and applies node+hl overrides"
    (async done
           (run-e2e! done run-solver-flow!
                     (fn [{:keys [banner max-val status ed-cnt]} errs]
                       (is (str/starts-with? banner "Showing "))
                       (is (= "24" max-val))
                       (is (str/includes? status "Override"))
                       (is (zero? ed-cnt))
                       (is (empty? errs)))))))

(defspec theme-resolve-colors-pbt 30
  (prop/for-all [item (gen/elements theme/theme-catalog)]
                (let [pal (theme/theme-by-id (:theme/key item))
                      vars (theme/resolve-theme-colors pal)]
                  (and (string? (get vars "--bg-page"))
                       (string? (get vars "--md-surface"))
                       (= (get vars "--bg-page")
                          (:portal.colors/background pal))))))

(defspec archive-sort-and-inspect-pbt 30
  (prop/for-all [sname (gen/not-empty gen/string-alphanumeric)
                 sort-k (gen/elements [:kind :label :date :tags-count])
                 sort-d (gen/elements [:asc :desc])]
                (let [f1 {:item/uuid (random-uuid) :skill/name sname
                          :item/tags #{:clojure}}
                      f2 {:item/uuid (random-uuid) :project/name "EasyCV"}
                      insp (ag/inspect-entity->formats f1)]
                  (and (= 2 (count (ag/sort-facts [f1 f2] sort-k sort-d)))
                       (not (str/blank? (:edn insp)))
                       (object? (js/JSON.parse (:json insp)))))))

(defspec cv-style-personalization-pbt 30
  (prop/for-all [pal-k (gen/elements (keys styles/color-palettes))
                 des-k (gen/elements (keys styles/design-presets))
                 lay-k (gen/elements (keys styles/layout-presets))]
                (and (= "#123456" (:chip-bg (styles/resolve-cv-colors
                                             {:palette pal-k
                                              :colors {:chip-bg "#123456"}})))
                     (styles/valid-resolved-classes?
                      (styles/resolve-cv-classes
                       {:design des-k :layout lay-k})))))
