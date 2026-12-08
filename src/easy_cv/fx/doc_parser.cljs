(ns easy-cv.fx.doc-parser
  "Re-frame effect handler for extracting plain text from uploaded
   .pdf, .docx, .txt, .md, .json, and .edn documents in the browser."
  (:require ["mammoth/mammoth.browser.min.js" :as mammoth]
            [clojure.string :as str]
            [re-frame.core :as rf]))

(def ^:private pdfjs-cdn-url
  "https://cdn.jsdelivr.net/npm/pdfjs-dist@4/build/pdf.min.mjs")

(def ^:private pdfjs-worker-url
  "https://cdn.jsdelivr.net/npm/pdfjs-dist@4/build/pdf.worker.min.mjs")

(def ^:private plain-text-exts
  #{"txt" "md" "markdown" "json" "edn"})

(def ^:private docx-mime
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document")

(defonce ^:private pdfjs-atom (atom nil))

(defn- dynamic-import
  "Invoke native ESM dynamic import without static bundler resolution."
  [url]
  (let [importer (js/Function. "u" "return import(u)")]
    (importer url)))

(defn- load-pdfjs!
  "Lazily load and cache pdfjs-dist v4 ESM module from jsDelivr."
  []
  (if-let [p @pdfjs-atom]
    p
    (let [p (-> (dynamic-import pdfjs-cdn-url)
                (.then (fn [^js mod]
                         (let [^js pdfjs (or (.-default mod) mod)]
                           (when-let [^js opts (.-GlobalWorkerOptions pdfjs)]
                             (set! (.-workerSrc opts) pdfjs-worker-url))
                           pdfjs)))
                (.catch (fn [err]
                          (reset! pdfjs-atom nil)
                          (throw err))))]
      (reset! pdfjs-atom p)
      p)))

(defn file-extension
  "Return lowercase file extension without leading dot, or nil."
  [filename]
  (when (and (string? filename) (str/includes? filename "."))
    (-> filename
        (str/split #"\.")
        last
        str/lower-case
        str/trim)))

(defn- detect-format
  "Classify a js/File into :pdf, :docx, :text, or :unsupported."
  [^js file]
  (let [ext (file-extension (.-name file))
        mime (str/lower-case (or (.-type file) ""))]
    (cond
      (or (= ext "pdf") (= mime "application/pdf"))
      :pdf

      (or (= ext "docx") (= mime docx-mime))
      :docx

      (or (contains? plain-text-exts ext)
          (str/starts-with? mime "text/")
          (= mime "application/json"))
      :text

      :else
      :unsupported)))

(defn- read-array-buffer!
  [^js file]
  (if (fn? (.-arrayBuffer file))
    (.arrayBuffer file)
    (js/Promise.
     (fn [resolve reject]
       (let [^js reader (js/FileReader.)]
         (set! (.-onload reader) #(resolve (.-result reader)))
         (set! (.-onerror reader) #(reject (.-error reader)))
         (.readAsArrayBuffer reader file))))))

(defn- read-text!
  [^js file]
  (if (fn? (.-text file))
    (.text file)
    (js/Promise.
     (fn [resolve reject]
       (let [^js reader (js/FileReader.)]
         (set! (.-onload reader) #(resolve (.-result reader)))
         (set! (.-onerror reader) #(reject (.-error reader)))
         (.readAsText reader file "utf-8"))))))

(defn- extract-page-text!
  [^js pdf page-num]
  (-> (.getPage pdf page-num)
      (.then (fn [^js page] (.getTextContent page)))
      (.then (fn [^js content]
               (let [^js items (.-items content)]
                 (->> (array-seq items)
                      (map (fn [^js item]
                             (let [s (or (.-str item) "")]
                               (if (.-hasEOL item)
                                 (str s "\n")
                                 (str s " ")))))
                      (apply str)
                      str/trim))))))

(defn- parse-pdf!
  [^js file]
  (-> (js/Promise.all #js [(load-pdfjs!) (read-array-buffer! file)])
      (.then (fn [^js pair]
               (let [^js pdfjs (aget pair 0)
                     ^js ab (aget pair 1)
                     ^js task (.getDocument pdfjs #js {"data" (js/Uint8Array. ab)})]
                 (.-promise task))))
      (.then (fn [^js pdf]
               (let [n (.-numPages pdf)
                     page-promises (mapv #(extract-page-text! pdf %)
                                         (range 1 (inc n)))]
                 (-> (js/Promise.all (clj->js page-promises))
                     (.then (fn [^js pages]
                              (->> (array-seq pages)
                                   (remove str/blank?)
                                   (str/join "\n\n"))))))))))

(defn- parse-docx!
  [^js file]
  (-> (read-array-buffer! file)
      (.then (fn [ab]
               (.extractRawText mammoth #js {"arrayBuffer" ab})))
      (.then (fn [^js res]
               (str/trim (or (.-value res) ""))))))

(defn parse-document!
  "Extract plain text from a browser js/File (.pdf, .docx, .txt, .md, .json, .edn).
   Returns a Promise resolving to {:filename :ext :mime-type :text :char-count}."
  [^js file]
  (if-not file
    (js/Promise.reject (js/Error. "No file provided to :ai/parse-document."))
    (let [filename (or (.-name file) "untitled")
          ext (file-extension filename)
          mime (or (.-type file) "")
          fmt (detect-format file)
          text-promise (case fmt
                         :pdf (parse-pdf! file)
                         :docx (parse-docx! file)
                         :text (read-text! file)
                         (js/Promise.reject
                          (js/Error.
                           (str "Unsupported document format: "
                                (or ext mime "unknown")
                                ". Supported: .pdf, .docx, .txt, .md, .json, .edn"))))]
      (.then text-promise
             (fn [text]
               (let [s (or text "")]
                 {:filename filename
                  :ext ext
                  :mime-type mime
                  :text s
                  :char-count (count s)}))))))

(defn parse-document-fx!
  "Effect handler for :ai/parse-document."
  [{:keys [file on-success on-error]}]
  (let [filename (when file (.-name ^js file))]
    (-> (parse-document! file)
        (.then (fn [res]
                 (rf/dispatch (conj (or on-success [:ai/document-parsed]) res))))
        (.catch (fn [^js err]
                  (rf/dispatch
                   (conj (or on-error [:ai/document-parse-error])
                         {:filename filename
                          :error (or (.-message err) (str err))})))))))

(rf/reg-fx :ai/parse-document parse-document-fx!)
