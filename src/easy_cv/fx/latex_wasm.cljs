(ns easy-cv.fx.latex-wasm
  "Re-frame effect handler wrapping texlyre-busytex for in-browser LaTeX WASM."
  (:require ["texlyre-busytex" :refer [BusyTexRunner LuaLatex PdfLatex XeLatex]]
            [clojure.string :as str]
            [easy-cv.core.latex-wasm :as lw]
            [re-frame.core :as rf]))

(defonce ^:private runner-atom (atom nil))

(defn resolve-asset-url
  "Resolve a relative asset path against document.baseURI when available."
  [rel-path]
  (if (and (exists? js/document)
           (not-empty (.-baseURI js/document))
           (exists? js/URL))
    (.-href (js/URL. rel-path (.-baseURI js/document)))
    rel-path))

(defn- default-base-path
  []
  (resolve-asset-url "core/busytex"))

(defn- default-preload-packages
  []
  #js [(resolve-asset-url "core/busytex/texlive-recommended.js")])

(defn- resolve-base-path
  "Resolve BusyTeX asset base path cleanly for root or subpath hosting."
  [base-path]
  (or base-path (default-base-path)))

(defn- resolve-preload-pkgs
  "Resolve preload TeX data package URLs under resolved base-path."
  [bp preload-pkgs]
  (or preload-pkgs
      (if (= bp (default-base-path))
        (default-preload-packages)
        #js [(str bp "/texlive-recommended.js")])))

(defn- make-runner
  "Instantiate BusyTexRunner configured to load assets under base-path."
  [base-path preload-pkgs]
  (let [bp (resolve-base-path base-path)
        pkgs (resolve-preload-pkgs bp preload-pkgs)]
    (BusyTexRunner.
     #js {"busytexBasePath" bp
          "verbose" false
          "engineMode" "combined"
          "preloadDataPackages" pkgs
          "catalogDataPackages" pkgs})))

(defn- init-runner-with-fallback!
  "Try Web Worker BusyTeX first; fall back to direct script mode if blocked."
  [base-path preload-pkgs]
  (let [^js w-runner (make-runner base-path preload-pkgs)]
    (-> (.initialize w-runner true)
        (.then (fn [_] w-runner))
        (.catch (fn [^js err]
                  (when (exists? js/console)
                    (js/console.warn
                     "[latex-wasm] Web Worker initialization failed; falling back to main-thread WASM compilation (UI may pause during compilation):"
                     (or (when err (.-message err)) err)))
                  (when (.-terminate w-runner) (.terminate w-runner))
                  (let [^js d-runner (make-runner base-path preload-pkgs)]
                    (-> (.initialize d-runner false)
                        (.then (fn [_] d-runner)))))))))

(defn ensure-runner!
  "Lazily initialize and cache a BusyTexRunner Promise (worker or direct)."
  ([] (ensure-runner! nil nil))
  ([base-path preload-pkgs]
   (if-let [p @runner-atom]
     p
     (let [p (-> (init-runner-with-fallback! base-path preload-pkgs)
                 (.catch (fn [^js err]
                           (reset! runner-atom nil)
                           (throw err))))]
       (reset! runner-atom p)
       p))))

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
  (clj->js
   (mapv (fn [{:keys [path content]}]
           #js {"path" path "content" content})
         files)))

(defn- replace-pdf-url!
  "Revoke previous blob URL if present and return a fresh PDF blob URL."
  [pdf-bytes prev-url]
  (when (and prev-url (exists? js/URL))
    (js/URL.revokeObjectURL prev-url))
  (when (and pdf-bytes (exists? js/Blob) (exists? js/URL))
    (let [blob (js/Blob. #js [pdf-bytes] #js {"type" "application/pdf"})]
      (js/URL.createObjectURL blob))))

(defn- collect-stderr
  "Collect non-empty stderr strings across BusyTeX LogEntry array."
  [^js res]
  (when-let [^js entries (.-logs res)]
    (->> (js->clj entries :keywordize-keys true)
         (keep :stderr)
         (remove str/blank?)
         (str/join "\n"))))

(defn- valid-pdf-bytes?
  "Return true when BusyTeX result produced a non-empty %PDF- byte array."
  [^js res ^js pdf]
  (let [code (.-exitCode res)]
    (and (boolean (.-success res))
         (zero? (or code 0))
         pdf
         (pos? (.-length pdf))
         (lw/pdf-header? (js/Array.from (.slice pdf 0 5))))))

(defn- normalize-js-result
  "Convert BusyTeX JS CompileResult into a CLJS map with valid PDF check."
  [^js res prev-url]
  (let [^js pdf (.-pdf res)
        valid-pdf? (valid-pdf-bytes? res pdf)
        pdf-url (replace-pdf-url! (when valid-pdf? pdf) prev-url)
        raw-log (or (not-empty (.-log res))
                    (str (js/JSON.stringify (.-logs res))))
        raw-code (.-exitCode res)
        code (if valid-pdf? 0 (if (and raw-code (not (zero? raw-code)))
                                raw-code 1))
        outcome (lw/summarize-result
                 {:success valid-pdf? :exit-code code :log raw-log
                  :stderr (collect-stderr res)
                  :pdf-bytes (when pdf (.-length pdf))})]
    {:outcome outcome :pdf-url pdf-url
     :pdf-uint8 (when valid-pdf? pdf)}))

(defn compile-latex!
  "Run BusyTeX compilation and resolve with {:outcome :pdf-url :pdf-uint8}."
  [req]
  (let [payload (lw/build-compile-payload req)
        {:keys [driver input main-tex-path bibtex additional-files]} payload
        opts #js {"input" input
                  "mainTexPath" main-tex-path
                  "bibtex" bibtex
                  "rerun" true
                  "additionalFiles" (clj->additional-files additional-files)}]
    (-> (ensure-runner! (:base-path req) (:preload-pkgs req))
        (.then (fn [^js runner]
                 (let [^js eng (make-engine runner driver)]
                   (.compile eng opts))))
        (.then (fn [res]
                 (normalize-js-result res (:prev-url req)))))))

(defn- dispatch-compile-fx!
  "Effect handler for :latex/compile dispatches."
  [{:keys [on-success on-error] :as req}]
  (-> (compile-latex! req)
      (.then (fn [{:keys [outcome] :as res}]
               (if (:success outcome)
                 (when on-success (rf/dispatch (conj on-success res)))
                 (when on-error (rf/dispatch (conj on-error outcome))))))
      (.catch (fn [^js err]
                (when on-error
                  (rf/dispatch
                   (conj on-error
                         (lw/summarize-result
                          {:success false
                           :exit-code 1
                           :log (or (.-message err) (str err))
                           :error (or (.-message err) (str err))}))))))))

(defn terminate-runner!
  "Terminate cached BusyTeX worker instance if active."
  [_]
  (when-let [p @runner-atom]
    (reset! runner-atom nil)
    (.then p (fn [^js runner] (when runner (.terminate runner))))))

(rf/reg-fx :latex/compile dispatch-compile-fx!)
(rf/reg-fx :latex/terminate terminate-runner!)
