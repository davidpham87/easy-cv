(ns easy-cv.core.latex-wasm
  "Pure .cljc schemas and payload helpers for BusyTeX LaTeX WASM compilation."
  (:require [clojure.string :as str]
            [easy-cv.core.pdf :as pdf]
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
  pdf/CompileOutcome)

(defn initial-state
  "Pure initial Re-frame state map stored at [:render :latex-wasm]."
  []
  (pdf/initial-state))

(defn normalize-engine
  "Normalize engine keyword to a valid EngineKey, defaulting to :pdflatex."
  [engine]
  (if (m/validate EngineKey engine) engine :pdflatex))

(defn has-bibliography?
  "Return true when TeX source invokes \\bibliography or \\addbibresource."
  [tex]
  (boolean
   (re-find #"\\(bibliography|addbibresource)\{" (or tex ""))))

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
        run-bib? (boolean (or bibtex?
                              (and (seq files)
                                   (has-bibliography? clean-tex))))]
    {:driver (normalize-engine engine)
     :input clean-tex
     :main-tex-path (or main-tex-path "main.tex")
     :bibtex run-bib?
     :additional-files files}))

(def pdf-header?
  "Return true if sequential/indexed byte collection begins with %PDF-."
  pdf/pdf-header?)

(def summarize-result
  "Normalize raw compile outcome map into a CompileOutcome value."
  pdf/summarize-result)
