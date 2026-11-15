(ns e2e.latex-test
  "Playwright E2E tests verifying in-browser BusyTeX LaTeX WASM PDF builds."
  (:require [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [e2e.support :as support]
            [easy-cv.core.latex-wasm :as lw]
            [malli.core :as m]))

(defn- wait-compile-cycle!
  "Clicks compile button and awaits completion without stale status races."
  [^js page ^js compile-btn timeout-ms]
  (let [sel "[data-testid='compile-latex-pdf-btn']"
        busy-fn (fn [s]
                  (let [b (.querySelector js/document s)]
                    (boolean (and b (.-disabled b)))))
        done-fn (fn [s]
                  (let [b (.querySelector js/document s)]
                    (boolean (and b (not (.-disabled b))))))]
    (-> (.click compile-btn)
        (.then #(-> (.waitForFunction page busy-fn sel #js {:timeout 3000})
                    (.catch (fn [_] nil))))
        (.then #(.waitForFunction page done-fn sel #js {:timeout timeout-ms}))
        (.then #(support/wait-for-pdf-status! page timeout-ms)))))

(defn- read-compile-result!
  "Reads compiled status text, PDF blob info, and LaTeX log from page."
  [^js page]
  (let [^js status-el (.locator page "[data-testid='latex-compile-status']")
        ^js log-el (.locator page "[data-testid='compiled-pdf-pane'] pre")]
    (-> (.textContent status-el)
        (.then (fn [status-txt]
                 (-> (support/read-pdf-blob-info page)
                     (.then (fn [info]
                              (-> (.textContent log-el)
                                  (.catch (fn [_] ""))
                                  (.then (fn [log-txt]
                                           {:status-txt status-txt
                                            :src (.-src info)
                                            :head (.-head info)
                                            :bytes (.-bytes info)
                                            :log-txt log-txt})))))))))))

(defn- compile-with-engine!
  "Selects engine-name in Preview, compiles, and returns PDF/log details."
  [^js page engine-name]
  (let [^js sel (.locator page "[data-testid='latex-engine-select']")
        ^js btn (.locator page "[data-testid='compile-latex-pdf-btn']")]
    (-> (.waitFor sel #js {:timeout 10000})
        (.then #(.selectOption sel engine-name))
        (.then #(wait-compile-cycle! page btn 90000))
        (.then #(read-compile-result! page)))))

(defn- trigger-compile-flow!
  "Opens Preview view and clicks Compile PDF (BusyTeX), returning PDF info."
  [^js page url]
  (let [^js compile-btn (.locator page "[data-testid='compile-latex-pdf-btn']")]
    (-> (.goto page (str url "#/preview") #js {:waitUntil "domcontentloaded"})
        (.then #(.waitFor compile-btn #js {:timeout 10000}))
        (.then #(wait-compile-cycle! page compile-btn 90000))
        (.then #(read-compile-result! page)))))

(defn- load-tier-and-open-preview!
  "Loads tier-name on Archive view and navigates to Preview view."
  [^js page url tier-name]
  (let [^js sel (.locator page "[data-testid='tier-select']")
        ^js load-btn (.locator page "[data-testid='load-tier-btn']")
        ^js compile-btn (.locator page "[data-testid='compile-latex-pdf-btn']")]
    (-> (.goto page (str url "#/archive") #js {:waitUntil "domcontentloaded"})
        (.then #(.waitFor sel #js {:timeout 10000}))
        (.then #(.selectOption sel tier-name))
        (.then #(.click load-btn))
        (.then #(.waitForTimeout page 400))
        (.then #(.evaluate page "window.location.hash = '#/preview'"))
        (.then #(.waitFor compile-btn #js {:timeout 10000})))))

(defn- assert-valid-pdf-result!
  "Asserts BusyTeX result has %PDF- header, bytes > 1000, and clean log."
  [{:keys [status-txt src head bytes log-txt]} engine-label]
  (is (str/includes? status-txt "Compiled PDF") engine-label)
  (is (str/starts-with? (str src) "blob:") engine-label)
  (is (= "%PDF-" head) engine-label)
  (is (> bytes 1000) engine-label)
  (is (not (str/includes? (str log-txt) "Missing character:")) engine-label))

(deftest compile-cv-latex-to-pdf-e2e-test
  (testing "BusyTeX WASM compiles rendered Easy CV LaTeX into a valid PDF"
    (async done
           (-> (support/with-app-page
                 (fn [^js page url errors]
                   (let [tpl-sel "[data-testid='cv-latex-template-select']"
                         cmp-sel "[data-testid='compile-latex-pdf-btn']"
                         ^js tsel (.locator page tpl-sel)
                         ^js btn (.locator page cmp-sel)]
                     (-> (trigger-compile-flow! page url)
                         (.then (fn [res]
                                  (assert-valid-pdf-result!
                                   res "editorial-two-col")
                                  (.selectOption tsel "moderncv-banking")))
                         (.then #(wait-compile-cycle! page btn 90000))
                         (.then #(read-compile-result! page))
                         (.then (fn [res]
                                  (assert-valid-pdf-result!
                                   res "moderncv-banking")
                                  (is (empty? @errors))))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(deftest compile-academic-profile-all-engines-e2e-test
  (testing "BusyTeX compiles academic-prof with Unicode & bib across engines"
    (async done
           (-> (support/with-app-page
                 (fn [page url errors]
                   (-> (load-tier-and-open-preview! page url "academic-prof")
                       (.then #(compile-with-engine! page "pdflatex"))
                       (.then (fn [res]
                                (assert-valid-pdf-result! res "pdflatex")
                                (compile-with-engine! page "xelatex")))
                       (.then (fn [res]
                                (assert-valid-pdf-result! res "xelatex")
                                (compile-with-engine! page "lualatex")))
                       (.then (fn [res]
                                (assert-valid-pdf-result! res "lualatex")
                                (is (empty? @errors)))))))
               (.catch (fn [err] (is (nil? err))))
               (.finally done)))))

(defspec compiled-outcome-satisfies-schema-pbt 40
  (prop/for-all [ok? gen/boolean
                 bytes (gen/choose 0 500000)
                 log gen/string-ascii]
                (m/validate
                 lw/CompileOutcome
                 (lw/summarize-result
                  {:success ok? :pdf-bytes bytes :log log}))))
