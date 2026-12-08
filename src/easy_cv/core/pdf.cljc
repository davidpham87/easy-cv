(ns easy-cv.core.pdf
  "Backend-neutral pure .cljc schemas and helpers for PDF compilation outcomes.")

(def CompileOutcome
  "Malli schema for normalized PDF compilation status reported back to Re-frame."
  [:map
   [:success :boolean]
   [:exit-code :int]
   [:log :string]
   [:pdf-bytes {:optional true} :int]
   [:error {:optional true} :string]])

(defn initial-state
  "Pure initial Re-frame state map stored at [:render :latex-wasm]."
  []
  {:engine :pdflatex
   :latex/status :idle
   :req-id 0})

(def ^:private pdf-magic
  "Leading ASCII byte values for %PDF- header validation."
  [37 80 68 70 45])

(defn pdf-header?
  "Return true if sequential/indexed byte collection begins with %PDF-."
  [bs]
  (and (>= (count bs) 5)
       (= pdf-magic (mapv #(bit-and (int %) 0xff) (take 5 bs)))))

(defn summarize-result
  "Normalize raw compile outcome map into a CompileOutcome value."
  [{:keys [success exit-code log pdf-bytes error]}]
  (cond-> {:success (boolean success)
           :exit-code (int (or exit-code (if success 0 1)))
           :log (str (or log ""))}
    (some? pdf-bytes) (assoc :pdf-bytes (int pdf-bytes))
    (some? error) (assoc :error (str error))))
