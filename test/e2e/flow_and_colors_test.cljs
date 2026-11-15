(ns e2e.flow-and-colors-test
  "Playwright E2E checks for syntax code colors & new person/config flows."
  (:require [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]
            [e2e.support :as support]))

(defn- tid [^js page id] (.locator page (str "[data-testid='" id "']")))
(defn- p-steps [& thunks]
  (reduce (fn [p f] (.then p (fn [_] (f)))) (js/Promise.resolve nil) thunks))

(defn- run-e2e! [done flow! check!]
  (-> (support/with-app-page
        (fn [page url errors]
          (let [res (atom {})]
            (.then (flow! page url res) (fn [_] (check! @res @errors))))))
      (.catch (fn [err] (is (nil? err))))
      (.finally done)))

(defn- goto! [^js page url hash-path wait-sel]
  (p-steps #(.goto page (str url hash-path) #js {:waitUntil "domcontentloaded"})
           #(.waitFor (.first (.locator page wait-sel)) #js {:timeout 8000})))

(defn- token-info! [^js page tok]
  (.evaluate page
             (fn [t]
               (let [sel (str "[data-testid='code-highlight-layer'] "
                              "span[data-token='" t "']")
                     els (.querySelectorAll js/document sel)
                     fst (when (pos? (.-length els)) (aget els 0))
                     col (when fst (.-color (.getComputedStyle js/window fst)))]
                 #js {:cnt (.-length els) :color col}))
             tok))

(defn- check-syntax-flow! [^js page url res]
  (p-steps
   #(goto! page url "#/editor" "[data-testid='code-highlight-layer']")
   #(.click (.getByRole page "button" #js {:name "Load Archive"}))
   #(.waitFor (.first (.locator page "span[data-token='keyword']"))
              #js {:timeout 5000})
   #(-> (token-info! page "keyword")
        (.then (fn [^js v] (swap! res assoc :edn-cnt (.-cnt v)
                                  :edn-col (.-color v)))))
   #(.click (.getByRole page "button" #js {:name "JSON-LD"}))
   #(.click (.getByRole page "button" #js {:name "Load Active CV"}))
   #(.waitFor (.first (.locator page "span[data-token='key']"))
              #js {:timeout 5000})
   #(-> (token-info! page "key")
        (.then (fn [^js v] (swap! res assoc :json-cnt (.-cnt v)
                                  :json-col (.-color v)))))))

(deftest syntax-code-colors-e2e-test
  (testing "Code editor highlights EDN keywords and JSON keys with CSS colors"
    (async done
           (run-e2e! done check-syntax-flow!
                     (fn [{:keys [edn-cnt edn-col json-cnt json-col]} errs]
                       (is (pos? edn-cnt))
                       (is (pos? json-cnt))
                       (is (string? edn-col))
                       (is (not= "rgba(0, 0, 0, 0)" edn-col))
                       (is (string? json-col))
                       (is (not= "rgba(0, 0, 0, 0)" json-col))
                       (is (empty? errs)))))))

(defn- remove-all-visible-rows! [^js page]
  (let [btns (.locator page "[data-testid^='remove-fact-']")]
    (letfn [(rm-next []
              (.then (.count btns)
                     (fn [n]
                       (when (pos? n)
                         (p-steps
                          #(.click (.first btns) #js {:force true})
                          #(.waitForTimeout page 100)
                          rm-next)))))]
      (.then (.waitForTimeout page 150) rm-next))))

(defn- create-person-cv-flow! [^js page url res]
  (let [sel "[data-testid='solver-active-cv-select']"]
    (p-steps
     #(goto! page url "#/solver" "[data-testid='toggle-new-person-btn']")
     #(.click (tid page "toggle-new-person-btn"))
     #(.fill (tid page "new-person-name") "Dr. Grace Hopper")
     #(.fill (tid page "new-person-location") "Arlington, VA")
     #(.click (tid page "create-person-cv-btn"))
     #(.waitForFunction page
                        (fn [q] (= ":dr-grace-hopper-cv"
                                   (.-value (.querySelector js/document q))))
                        sel #js {:timeout 5000})
     #(-> (.inputValue (tid page "solver-active-cv-select"))
          (.then (fn [v] (swap! res assoc :new-cv-id v))))
     #(goto! page url "#/preview" "#cv-sheet")
     #(-> (.textContent (.locator page "#cv-sheet"))
          (.then (fn [v] (swap! res assoc :preview-text v)))))))

(defn- recover-empty-config-flow! [^js page url res]
  (p-steps
   #(goto! page url "#/archive" "[data-testid='archive-filter-type']")
   #(.selectOption (tid page "archive-filter-type") "cv/config")
   #(remove-all-visible-rows! page)
   #(goto! page url "#/solver" "[data-testid='no-config-empty-state']")
   #(.click (tid page "empty-create-default-config-btn"))
   #(.waitFor (tid page "solver-type-nav") #js {:timeout 5000})
   #(-> (.inputValue (tid page "solver-active-cv-select"))
        (.then (fn [v] (swap! res assoc :default-cv-id v))))))

(defn- create-person-and-recover-flow! [^js page url res]
  (p-steps #(create-person-cv-flow! page url res)
           #(recover-empty-config-flow! page url res)))

(deftest new-person-and-default-config-e2e-test
  (testing "Users can create CVs from new people and recover empty configs"
    (async done
           (run-e2e! done create-person-and-recover-flow!
                     (fn [{:keys [new-cv-id preview-text default-cv-id]} errs]
                       (is (= ":dr-grace-hopper-cv" new-cv-id))
                       (is (str/includes? preview-text "Dr. Grace Hopper"))
                       (is (= ":default-cv" default-cv-id))
                       (is (empty? errs)))))))

(defn- open-popup-and-read! [^js page res]
  (let [^js pop-p (.waitForEvent (.context page) "page" #js {:timeout 8000})]
    (-> (.click (tid page "open-html-window-btn"))
        (.then (fn [] pop-p))
        (.then (fn [^js pop]
                 (-> (.waitForLoadState pop)
                     (.then (fn [] (.content pop)))
                     (.then (fn [html]
                              (swap! res assoc :popup-html html)
                              (.close pop)))))))))

(defn- html-frame-and-popup-flow! [^js page url res]
  (p-steps
   #(goto! page url "#/preview" "[data-testid='preview-mode-html-frame']")
   #(.click (tid page "preview-mode-html-frame"))
   #(.waitFor (tid page "html-print-frame") #js {:timeout 5000})
   #(-> (.getAttribute (tid page "html-print-frame") "srcdoc")
        (.then (fn [v] (swap! res assoc :srcdoc v))))
   #(open-popup-and-read! page res)))

(deftest html-frame-and-print-window-e2e-test
  (testing "Two-col HTML opens in frame/window with title/sub-period lines"
    (async done
           (run-e2e! done html-frame-and-popup-flow!
                     (fn [{:keys [srcdoc popup-html]} errs]
                       (is (str/includes? srcdoc "@page{size:A4;margin:0}"))
                       (is (str/includes? srcdoc "padding:0;max-width:none"))
                       (is (str/includes? srcdoc "class=\"cv-columns\""))
                       (is (str/includes? srcdoc "class=\"cv-item-title\""))
                       (is (str/includes? srcdoc "class=\"cv-item-sub\""))
                       (is (str/includes? popup-html "id=\"cv-sheet\""))
                       (is (empty? errs)))))))
