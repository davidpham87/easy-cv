(ns easy-cv.fx.latex-wasm
  "Re-frame effect handler wrapping texlyre-busytex for in-browser LaTeX WASM."
  (:require ["texlyre-busytex" :refer [BusyTexRunner LuaLatex PdfLatex XeLatex]]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.pdf :as pdf-core]
            [easy-cv.fx.assets :as assets]
            [re-frame.core :as rf]))

(def ^:private default-timeout-ms 60000)

(defonce ^:private runner-atom (atom {}))

(defn- default-base-path
  []
  (assets/resolve-asset-url "core/busytex"))

(defn- default-preload-packages
  []
  [(assets/resolve-asset-url "core/busytex/texlive-recommended.js")])

(defn- normalize-preload-pkgs
  [preload-pkgs]
  (cond
    (nil? preload-pkgs) (default-preload-packages)
    (array? preload-pkgs) (vec preload-pkgs)
    (sequential? preload-pkgs) (vec preload-pkgs)
    :else [preload-pkgs]))

(defn- evict-runner!
  "Remove cache-key from runner-atom and terminate the wedged BusyTexRunner."
  [cache-key ^js runner]
  (swap! runner-atom dissoc cache-key)
  (when runner
    (try (.terminate runner) (catch :default _ nil))))

(defn- with-timeout
  "Race promise p against a timeout in ms, clearing the timer on settlement.
   When on-timeout is provided, invokes it before rejecting."
  ([p timeout-ms label]
   (with-timeout p timeout-ms label nil))
  ([p timeout-ms label on-timeout]
   (if (and (pos? (or timeout-ms 0)) (exists? js/setTimeout))
     (let [timer-id (atom nil)
           timeout-p (js/Promise.
                      (fn [_ reject]
                        (reset! timer-id
                                (js/setTimeout
                                 (fn []
                                   (when on-timeout
                                     (try (on-timeout) (catch :default _ nil)))
                                   (reject (js/Error.
                                            (str label " timed out after "
                                                 timeout-ms "ms"))))
                                 timeout-ms))))
           clear! (fn []
                    (when-let [id @timer-id]
                      (js/clearTimeout id)
                      (reset! timer-id nil)))]
       (-> (js/Promise.race #js [p timeout-p])
           (.then (fn [v] (clear!) v)
                  (fn [err] (clear!) (throw err)))))
     p)))

(defn- make-runner
  "Instantiate BusyTexRunner configured to load assets under core/busytex."
  [base-path preload-pkgs]
  (BusyTexRunner.
   #js {"busytexBasePath" base-path
        "verbose" false
        "preloadDataPackages" (into-array preload-pkgs)}))

(defn ensure-runner!
  "Lazily initialize and cache a Web Worker BusyTexRunner Promise keyed by [base-path preload-pkgs]."
  ([] (ensure-runner! (default-base-path) (default-preload-packages) default-timeout-ms))
  ([base-path preload-pkgs]
   (ensure-runner! base-path preload-pkgs default-timeout-ms))
  ([base-path preload-pkgs timeout-ms]
   (let [bp (or base-path (default-base-path))
         pkgs (normalize-preload-pkgs preload-pkgs)
         cache-key [bp pkgs]]
     (if-let [p (get @runner-atom cache-key)]
       p
       (let [^js runner (make-runner bp pkgs)
             p (-> (with-timeout (.initialize runner true)
                                 timeout-ms
                                 "BusyTeX initialization"
                                 #(evict-runner! cache-key runner))
                   (.then (fn [_] runner))
                   (.catch (fn [^js err]
                             (evict-runner! cache-key runner)
                             (throw err))))]
         (swap! runner-atom assoc cache-key p)
         p)))))

(defn- make-engine
  "Instantiate PdfLatex, XeLatex, or LuaLatex wrapper for driver keyword."
  [runner driver]
  (case driver
    :xelatex (XeLatex. runner)
    :lualatex (LuaLatex. runner)
    (PdfLatex. runner)))

(defn- clj->additional-files
  "Convert Clojure {:path :content} maps into BusyTeX JS file entries."
  [files]
  (into-array
   (map (fn [{:keys [path content]}]
          #js {"path" path "content" content})
        files)))

(defn- create-pdf-url!
  "Mint a fresh PDF blob URL without revoking any previous URL."
  [pdf-bytes]
  (when (and pdf-bytes (exists? js/Blob) (exists? js/URL))
    (let [blob (js/Blob. #js [pdf-bytes] #js {"type" "application/pdf"})]
      (js/URL.createObjectURL blob))))

(defn- normalize-js-result
  "Convert BusyTeX JS CompileResult into a CLJS map with valid PDF check."
  [^js res]
  (let [success? (boolean (.-success res))
        ^js pdf (.-pdf res)
        valid-pdf? (and success? pdf (pos? (.-length pdf))
                        (pdf-core/pdf-header? (js/Array.from (.slice pdf 0 5))))
        pdf-url (when valid-pdf? (create-pdf-url! pdf))
        raw-log (or (not-empty (.-log res))
                    (str (js/JSON.stringify (.-logs res))))
        outcome (pdf-core/summarize-result
                 {:success valid-pdf?
                  :exit-code (or (.-exitCode res) (if valid-pdf? 0 1))
                  :log raw-log
                  :pdf-bytes (when pdf (.-length pdf))})]
    {:outcome outcome
     :pdf-url pdf-url
     :pdf-uint8 (when valid-pdf? pdf)}))

(defn compile-latex!
  "Run BusyTeX compilation and resolve with {:outcome :pdf-url :pdf-uint8}."
  [req]
  (let [payload (lw/build-compile-payload req)
        {:keys [driver input main-tex-path bibtex additional-files]} payload
        timeout-ms (or (:timeout-ms req) default-timeout-ms)
        bp (or (:base-path req) (default-base-path))
        pkgs (normalize-preload-pkgs (:preload-pkgs req))
        cache-key [bp pkgs]
        opts #js {"input" input
                  "mainTexPath" main-tex-path
                  "bibtex" bibtex
                  "rerun" bibtex
                  "additionalFiles" (clj->additional-files additional-files)}]
    (-> (ensure-runner! bp pkgs timeout-ms)
        (.then (fn [^js runner]
                 (let [^js eng (make-engine runner driver)]
                   (with-timeout (.compile eng opts)
                                 timeout-ms
                                 "BusyTeX compilation"
                                 #(evict-runner! cache-key runner)))))
        (.then normalize-js-result))))

(defn- dispatch-compile-fx!
  "Effect handler for :latex/compile dispatches."
  [{:keys [on-success on-error req-id] :as req}]
  (-> (compile-latex! req)
      (.then (fn [{:keys [outcome] :as res}]
               (if (:success outcome)
                 (when on-success
                   (rf/dispatch (conj on-success (assoc res :req-id req-id))))
                 (when on-error
                   (rf/dispatch (conj on-error (assoc outcome :req-id req-id)))))))
      (.catch (fn [^js err]
                (when on-error
                  (rf/dispatch
                   (conj on-error
                         (assoc (pdf-core/summarize-result
                                 {:success false
                                  :exit-code 1
                                  :log (or (.-message err) (str err))
                                  :error (or (.-message err) (str err))})
                                :req-id req-id))))))))

(defn terminate-runner!
  "Terminate all cached BusyTeX worker instances if active."
  [_]
  (let [[prev _] (swap-vals! runner-atom (constantly {}))]
    (doseq [[_ p] prev]
      (.then p (fn [^js runner] (when runner (.terminate runner)))
             (fn [_] nil)))))

(rf/reg-fx :latex/compile dispatch-compile-fx!)
(rf/reg-fx :latex/terminate terminate-runner!)
