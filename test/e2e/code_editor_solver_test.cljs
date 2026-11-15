(ns e2e.code-editor-solver-test
  "Playwright E2E tests for code coloring, >21-row editors, formats, & solver."
  (:require [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]
            [e2e.support :as support]))

(defn- tid
  "Returns Playwright locator for [data-testid='id']."
  [^js page id]
  (.locator page (str "[data-testid='" id "']")))

(defn- p-steps
  "Runs zero-arg promise thunks sequentially, returning final value."
  [& thunks]
  (reduce (fn [p f] (.then p (fn [_] (f)))) (js/Promise.resolve nil) thunks))

(defn- save!
  "Stores promise result into atom a under key k."
  [p a k]
  (.then p (fn [v] (swap! a assoc k v))))

(defn- goto!
  "Navigates page to url+hash and waits for wait-sel."
  [^js page url hash-path wait-sel]
  (p-steps
   #(.goto page (str url hash-path) #js {:waitUntil "domcontentloaded"})
   #(.waitFor (.locator page wait-sel) #js {:timeout 8000})))

(defn- wait-dom!
  "Waits until selector sel matches pred-fn against arg in page."
  [^js page f arg]
  (.waitForFunction page f arg #js {:timeout 5000}))

(defn- check-preview-source!
  "Opens #/preview Source Inspector and reads colored highlight tokens."
  [^js page url res]
  (let [ed (tid page "source-inspector-editor")
        pre (tid page "code-highlight-layer")
        exp (tid page "code-editor-expand-btn")
        q "[data-testid='code-editor-expand-btn']"]
    (p-steps
     #(goto! page url "#/preview" "[data-testid='preview-mode-source']")
     #(.click (tid page "preview-mode-source"))
     #(.waitFor ed #js {:timeout 5000})
     #(save! (.count pre) res :src-pre-cnt)
     #(save! (.count (.locator pre "span[data-token='tag']")) res :src-tags)
     #(save! (.textContent exp) res :src-exp-before)
     #(.click exp)
     #(wait-dom! page (fn [s] (= "Compact"
                                 (some-> (.querySelector js/document s)
                                         .-textContent))) q)
     #(save! (.textContent exp) res :src-exp-after))))

(defn- wait-attr!
  [^js page sel attr expected]
  (wait-dom! page (fn [[q a v]]
                    (= v (some-> (.querySelector js/document q)
                                 (.getAttribute a))))
             #js [sel attr expected]))

(defn- check-archive-yaml-inspector!
  "Opens #/archive, clicks a node, switches Live Inspector to YAML."
  [^js page url res]
  (let [node (.first (.locator page "[data-testid^='graph-node-']"))
        yml-btn (tid page "inspector-fmt-yaml")
        ed (tid page "inspector-code-editor")]
    (p-steps
     #(goto! page url "#/archive" "[data-testid='archive-network-graph']")
     #(.click node)
     #(.waitFor yml-btn #js {:timeout 5000})
     #(.click yml-btn)
     #(wait-attr! page "[data-testid='inspector-code-editor']"
                  "data-syntax-format" "text-kv")
     #(save! (.inputValue ed) res :arch-yaml)
     #(save! (.getAttribute ed "data-syntax-format") res :arch-fmt)
     #(save! (.count (tid page "code-highlight-layer")) res :arch-pre-cnt))))

(defn- select-and-wait!
  [^js page testid v]
  (let [q (str "[data-testid='" testid "']")]
    (p-steps
     #(.selectOption (tid page testid) v)
     #(wait-dom! page (fn [[s x]]
                        (= x (.-value (.querySelector js/document s))))
                 #js [q v]))))

(defn- open-solver-yaml-editor!
  "Selects Person root, tests 'All rows', and opens YAML in Node Editor."
  [^js page url res]
  (let [rows (.locator page "table tbody tr")
        ed (tid page "solver-node-editor")]
    (p-steps
     #(goto! page url "#/solver" "[data-testid='solver-root-node-select']")
     #(save! (.count rows) res :cnt-all)
     #(.click (tid page "solver-root-person-btn"))
     #(.waitFor (tid page "solver-clear-root-btn") #js {:timeout 5000})
     #(save! (.count rows) res :cnt-person)
     #(select-and-wait! page "solver-max-nodes-select" "10000")
     #(save! (.inputValue (tid page "solver-max-nodes-select")) res :max-sel)
     #(.click (.first (.getByRole page "button" #js {:name "Edit"})))
     #(.waitFor ed #js {:timeout 5000})
     #(save! (.textContent (tid page "editor-toggle-expand-btn")) res :ed-exp)
     #(select-and-wait! page "editor-format-select" "yaml")
     #(save! (.inputValue (tid page "editor-format-select")) res :ed-fmt)
     #(save! (.count (.locator ed "[data-testid='code-highlight-layer']"))
             res :ed-pre-cnt))))

(defn- assert-code-editor-solver!
  [r errs]
  (is (pos? (:src-pre-cnt r)))
  (is (pos? (:src-tags r)))
  (is (= ["Expand All" "Compact"] [(:src-exp-before r) (:src-exp-after r)]))
  (is (= "text-kv" (:arch-fmt r)))
  (is (str/includes? (str (:arch-yaml r)) ": "))
  (is (pos? (:arch-pre-cnt r)))
  (is (and (pos? (:cnt-all r)) (> (:cnt-person r) 0)
           (<= (:cnt-person r) (:cnt-all r))))
  (is (= "10000" (:max-sel r)))
  (is (= "Compact (21L)" (:ed-exp r)))
  (is (= "yaml" (:ed-fmt r)))
  (is (pos? (:ed-pre-cnt r)))
  (is (empty? errs)))

(deftest code-coloring-formats-rows-and-root-filter-e2e-test
  (testing "Syntax coloring, >21 rows, YAML format, and Person root filter"
    (async done
           (let [res (atom {})]
             (-> (support/with-app-page
                   (fn [^js page url errors]
                     (p-steps
                      #(check-preview-source! page url res)
                      #(check-archive-yaml-inspector! page url res)
                      #(open-solver-yaml-editor! page url res)
                      #(assert-code-editor-solver! @res @errors))))
                 (.catch (fn [err] (is (nil? err))))
                 (.finally done))))))
