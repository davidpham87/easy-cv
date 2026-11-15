(ns easy-cv.core.latex-wasm
  "Pure .cljc schemas and payload helpers for BusyTeX LaTeX WASM compilation."
  (:require [clojure.string :as str]
            [malli.core :as m]))

(def EngineKey
  "Malli schema for supported BusyTeX TeX engines."
  [:enum :pdflatex :xelatex :lualatex])

(def engine-labels
  "Ordered vector of engine choices for UI selectors."
  [{:engine/key :pdflatex :engine/label "PdfLaTeX"}
   {:engine/key :xelatex :engine/label "XeLaTeX"}
   {:engine/key :lualatex :engine/label "LuaLaTeX"}])

(def AdditionalFile
  "Malli schema for extra virtual filesystem files passed to BusyTeX."
  [:map
   [:path :string]
   [:content :string]])

(def CompileRequest
  "Malli schema for an incoming LaTeX compilation request."
  [:map
   [:tex :string]
   [:engine {:optional true} EngineKey]
   [:bib {:optional true} [:maybe :string]]
   [:bibtex? {:optional true} :boolean]
   [:main-tex-path {:optional true} :string]])

(def BusyTexPayload
  "Malli schema for normalized arguments passed to BusyTeX runner."
  [:map
   [:driver EngineKey]
   [:input :string]
   [:main-tex-path :string]
   [:bibtex :boolean]
   [:additional-files [:vector AdditionalFile]]])

(def CompileOutcome
  "Malli schema for normalized compilation status reported back to Re-frame."
  [:map
   [:success :boolean]
   [:exit-code :int]
   [:log :string]
   [:pdf-bytes {:optional true} :int]
   [:error {:optional true} [:maybe :string]]])

(defn initial-state
  "Pure initial Re-frame state map stored at [:render :latex-wasm]."
  []
  {:engine :pdflatex
   :latex/status :idle
   :log nil
   :error nil
   :pdf-url nil
   :pdf-bytes nil})

(defn normalize-engine
  "Normalize engine keyword to a valid EngineKey, defaulting to :pdflatex."
  [engine]
  (if (m/validate EngineKey engine) engine :pdflatex))

(defn has-bibliography?
  "Return true when active TeX invokes \\bibliography or \\addbibresource."
  [tex]
  (boolean
   (re-find #"(?m)^[^%\n]*\\(?:bibliography|addbibresource)\s*\{"
            (or tex ""))))

(defn- bib-additional-files
  "Attach references.bib virtual file when non-blank BibTeX text exists."
  [bib]
  (if (str/blank? bib)
    []
    [{:path "references.bib" :content bib}]))

(defn build-compile-payload
  "Build a BusyTexPayload map from {:tex :bib :engine :main-tex-path}."
  [req]
  (let [{:keys [tex bib engine bibtex? main-tex-path]} req
        clean-tex (str (or tex ""))
        files (bib-additional-files bib)
        run-bib? (boolean (and (seq files)
                               (has-bibliography? clean-tex)
                               (not (false? bibtex?))))]
    {:driver (normalize-engine engine)
     :input clean-tex
     :main-tex-path (or main-tex-path "main.tex")
     :bibtex run-bib?
     :additional-files files}))

(def ^:private pdf-magic
  "Leading ASCII byte values for %PDF- header validation."
  [37 80 68 70 45])

(defn pdf-header?
  "Return true if sequential/indexed byte collection begins with %PDF-."
  [bs]
  (and (>= (count bs) 5)
       (= pdf-magic (mapv #(bit-and (int %) 0xff) (take 5 bs)))))

(def ^:private error-line-re
  (re-pattern
   (str "(?i)^!|fatal error|emergency stop|"
        "engine mismatch|i found no|no pages of output")))

(defn- emscripten-noise?
  "Return true for harmless Emscripten keepRuntimeAlive stderr lines."
  [line]
  (let [s (str/trim (or line ""))]
    (or (str/blank? s)
        (str/includes? s "keepRuntimeAlive() is set")
        (str/includes? s "stdio streams had content"))))

(defn extract-error-summary
  "Extract concise TeX/stderr error lines from BusyTeX compile logs."
  [{:keys [exit-code log stderr error]}]
  (or (not-empty (str/trim (str (or error ""))))
      (let [err-lines (->> (str/split-lines (str (or stderr "")))
                           (remove emscripten-noise?))
            log-lines (->> (str/split-lines (str (or log "")))
                           (filter #(re-find error-line-re %))
                           (map str/trim))
            picks (take 4 (distinct (concat log-lines err-lines)))]
        (if (seq picks)
          (str/join " | " picks)
          (str "LaTeX compilation failed (exit code "
               (or exit-code 1) ")")))))

(defn summarize-result
  "Normalize raw compile outcome map into a CompileOutcome value."
  [{:keys [success exit-code log pdf-bytes error stderr]}]
  (let [ok? (boolean success)
        code (int (or exit-code (if ok? 0 1)))
        log-str (str (or log ""))
        err-str (when-not ok?
                  (extract-error-summary
                   {:exit-code code :log log-str
                    :stderr stderr :error error}))]
    (cond-> {:success ok? :exit-code code :log log-str}
      (some? pdf-bytes) (assoc :pdf-bytes (int pdf-bytes))
      (some? err-str) (assoc :error err-str))))

(def default-autocompile-ms
  "Debounce buffer (5 seconds) before auto-compiling changed LaTeX input."
  5000)

(defn effective-latex-source
  "Resolve active .tex: manual editor override when active, else generated."
  [generated-tex custom-tex manual-override?]
  (if (and manual-override? (string? custom-tex))
    custom-tex
    (str (or generated-tex ""))))

(defn autocompile-due?
  "Return true iff auto-compile is enabled, idle, and tex changed."
  [{:keys [enabled? tex last-compiled-tex status]}]
  (boolean (and enabled?
                (not= :compiling status)
                (not (str/blank? tex))
                (not= tex last-compiled-tex))))
