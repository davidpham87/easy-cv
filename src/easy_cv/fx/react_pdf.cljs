(ns easy-cv.fx.react-pdf
  "Re-frame effect handler rendering CanonicalCV via @react-pdf/renderer."
  (:require ["@react-pdf/renderer"
             :refer [Document Link Page StyleSheet Text View pdf]]
            ["react" :as react]
            [clojure.string :as str]
            [easy-cv.core.latex-wasm :as lw]
            [easy-cv.core.react-pdf :as rp]
            [easy-cv.core.style-tokens :as tokens]
            [re-frame.core :as rf]))

(defn- chip-radius
  [chip-style]
  (get-in tokens/chip-radii [chip-style :pdf] 10))

(defn- header-style-map
  [{:pdf/keys [header-bg chip-border]}]
  (if header-bg
    #js {"marginBottom" 10 "padding" 12 "borderRadius" 5
         "backgroundColor" header-bg}
    #js {"marginBottom" 8 "paddingBottom" 6
         "borderBottomWidth" 1 "borderBottomColor" (or chip-border "#cbd5e1")}))

(defn- chip-style-map
  [{:pdf/keys [chip-bg chip-border chip-style]}]
  #js {"backgroundColor" (or chip-bg "#f1f5f9")
       "borderWidth" 0.75
       "borderColor" (or chip-border "#cbd5e1")
       "borderRadius" (chip-radius chip-style)
       "paddingHorizontal" 5
       "paddingVertical" 1.5
       "marginRight" 4
       "marginBottom" 3})

(defn- page-style-map
  [{:pdf/keys [font-family sheet-bg text-hex top-border-hex]}]
  (let [st #js {"paddingHorizontal" 28 "paddingVertical" 24
                "fontFamily" font-family "fontSize" 9.2
                "lineHeight" 1.32 "color" (or text-hex "#0f172a")
                "backgroundColor" (or sheet-bg "#ffffff")}]
    (when top-border-hex
      (set! (.-borderTopWidth st) 4)
      (set! (.-borderTopColor st) top-border-hex))
    st))

(defn- page-and-header-styles
  [{:pdf/keys [accent-hex section-hex header-bg header-fg text-hex muted-hex
               person-name]
    :as doc}]
  (let [{:keys [font-size line-height]} (rp/header-name-spec person-name)
        sec-col (or section-hex accent-hex)
        text-col (or text-hex "#0f172a")
        muted-col (or muted-hex "#475569")
        hdr-fg (or header-fg accent-hex)]
    #js {"page" (page-style-map doc)
         "header" (header-style-map doc)
         "name" #js {"fontSize" font-size "fontWeight" "bold"
                     "lineHeight" line-height "color" hdr-fg}
         "contact" #js {"fontSize" 8.5 "marginTop" 3 "lineHeight" 1.3
                        "color" (if header-bg hdr-fg muted-col)}
         "headerSummary" #js {"marginTop" 5 "fontSize" 8.8 "lineHeight" 1.35
                              "color" hdr-fg}
         "summary" #js {"marginBottom" 8 "fontSize" 9.2 "lineHeight" 1.35
                        "color" text-col}
         "secHead" #js {"fontSize" 10.5 "fontWeight" "bold" "color" sec-col
                        "marginTop" 8 "marginBottom" 4 "paddingBottom" 2
                        "borderBottomWidth" 0.75 "borderBottomColor" sec-col}}))

(defn- layout-and-item-styles
  [{:pdf/keys [accent-hex item-title-hex muted-hex layout chip-border]}]
  (let [title-col (or item-title-hex accent-hex)
        muted-col (or muted-hex "#475569")
        sidebar? (contains? #{:sidebar :compact-grid} layout)
        side-st (if sidebar?
                  #js {"width" "35%" "paddingLeft" 10
                       "borderLeftWidth" 0.75
                       "borderLeftColor" (or chip-border "#cbd5e1")}
                  #js {"width" "42%" "paddingLeft" 2})
        main-st (if sidebar?
                  #js {"width" "65%" "paddingRight" 12}
                  #js {"width" "58%" "paddingRight" 14})]
    #js {"colWrap" #js {"flexDirection" "row" "alignItems" "flex-start"}
         "mainCol" main-st
         "sideCol" side-st
         "item" #js {"marginBottom" 6}
         "row" #js {"flexDirection" "row" "justifyContent" "space-between"
                    "alignItems" "flex-start"}
         "subRow" #js {"marginTop" 1}
         "leftCol" #js {"flex" 1 "flexShrink" 1 "minWidth" 0 "paddingRight" 8}
         "title" #js {"fontWeight" "bold" "color" title-col}
         "subtitle" #js {"fontStyle" "italic" "color" muted-col}
         "meta" #js {"fontSize" 8.5 "fontWeight" "bold" "color" muted-col
                     "flexShrink" 0 "textAlign" "right"}
         "metaStacked" #js {"fontSize" 8.5 "fontWeight" "bold"
                            "color" muted-col "marginTop" 1}}))

(defn- detail-and-chip-styles
  [{:pdf/keys [accent-hex text-hex chip-fg] :as doc}]
  (let [text-col (or text-hex "#0f172a")]
    #js {"detail" #js {"marginTop" 1.5 "fontSize" 8.8 "lineHeight" 1.32
                       "color" text-col}
         "hlRow" #js {"flexDirection" "row" "alignItems" "flex-start"
                      "marginTop" 1.5 "paddingLeft" 4}
         "bullet" #js {"width" 8 "fontSize" 8.5 "color" accent-hex}
         "hlText" #js {"flex" 1 "flexShrink" 1 "minWidth" 0
                       "fontSize" 8.8 "lineHeight" 1.3 "color" text-col}
         "linkWrap" #js {"flexDirection" "row" "flexWrap" "wrap" "marginTop" 2}
         "link" #js {"color" accent-hex "fontSize" 8.3
                     "textDecoration" "underline" "marginRight" 8}
         "chipWrap" #js {"flexDirection" "row" "flexWrap" "wrap" "marginTop" 3}
         "chip" (chip-style-map doc)
         "chipText" #js {"fontSize" 8 "color" (or chip-fg "#1e293b")}}))

(defn- make-styles
  "Build @react-pdf/renderer StyleSheet from ReactPdfDoc styling values."
  [doc]
  (.create StyleSheet
           (js/Object.assign #js {}
                             (page-and-header-styles doc)
                             (layout-and-item-styles doc)
                             (detail-and-chip-styles doc))))

(defn- el
  "Create a React element with JS props and variadic children."
  [comp-type props & children]
  (apply react/createElement comp-type props children))

(defn- render-chip
  [^js styles key-str label]
  (el View #js {"key" key-str "style" (.-chip styles)}
      (el Text #js {"style" (.-chipText styles)} label)))

(defn- render-title-row
  [^js styles title meta {:keys [font-size stack-meta?]}]
  (let [t-st #js [(.-title styles)
                  #js {"fontSize" font-size "lineHeight" 1.25}]
        has-meta? (not (str/blank? meta))]
    (if (and has-meta? (not stack-meta?))
      (el View #js {"style" (.-row styles)}
          (el View #js {"style" (.-leftCol styles)}
              (el Text #js {"style" t-st} title))
          (el Text #js {"style" (.-meta styles)} meta))
      (el View nil
          (el Text #js {"style" t-st} title)
          (when has-meta?
            (el Text #js {"style" (.-metaStacked styles)} meta))))))

(defn- render-subtitle-row
  [^js styles subtitle {:keys [subtitle-font-size]}]
  (when-not (str/blank? subtitle)
    (let [s-st #js [(.-subtitle styles)
                    #js {"fontSize" subtitle-font-size "lineHeight" 1.25}]]
      (el View #js {"style" (.-subRow styles)}
          (el Text #js {"style" s-st} subtitle)))))

(defn- render-highlights
  [^js styles idx hls]
  (when (seq hls)
    (clj->js
     (map-indexed
      (fn [hidx hl]
        (el View #js {"key" (str "hl-" idx "-" hidx) "style" (.-hlRow styles)}
            (el Text #js {"style" (.-bullet styles)} "•")
            (el Text #js {"style" (.-hlText styles)} hl)))
      hls))))

(defn- render-links
  [^js styles idx links]
  (when (seq links)
    (el View #js {"style" (.-linkWrap styles)}
        (clj->js
         (map-indexed
          (fn [lidx {:pdf/keys [link-label link-url]}]
            (el Link #js {"key" (str "link-" idx "-" lidx)
                          "src" link-url
                          "style" (.-link styles)}
                link-label))
          links)))))

(defn- render-item-el
  "Render one PdfItemLine map into a @react-pdf View element."
  [^js styles layout idx {:pdf/keys [title subtitle meta detail
                                     highlights links tags]
                          :as item}]
  (let [spec (rp/title-layout-spec (assoc item :layout layout))]
    (el View #js {"key" (str "it-" idx) "style" (.-item styles)}
        (render-title-row styles title meta spec)
        (render-subtitle-row styles subtitle spec)
        (when-not (str/blank? detail)
          (el Text #js {"style" (.-detail styles)} detail))
        (render-highlights styles idx highlights)
        (render-links styles idx links)
        (when (seq tags)
          (el View #js {"style" (.-chipWrap styles)}
              (clj->js
               (map-indexed #(render-chip styles (str "t-" idx "-" %1) %2)
                            tags)))))))

(defn- render-skill-chips
  [^js styles items]
  (el View #js {"style" (.-chipWrap styles)}
      (clj->js
       (map-indexed
        (fn [idx {:pdf/keys [title meta]}]
          (render-chip styles (str "sk-" idx)
                       (if meta (str title " · " meta) title)))
        items))))

(defn- render-section-el
  "Render one PdfSection map into a @react-pdf View block."
  [^js styles layout {:pdf/keys [section-id heading items]}]
  (el View #js {"key" (name section-id)}
      (el Text #js {"style" (.-secHead styles)} heading)
      (if (= section-id :skills)
        (render-skill-chips styles items)
        (clj->js (map-indexed #(render-item-el styles layout %1 %2) items)))))

(defn- render-profile-block
  [^js styles summary]
  (when-not (str/blank? summary)
    (el View nil
        (el Text #js {"style" (.-secHead styles)} "Profile")
        (el Text #js {"style" (.-summary styles)} summary))))

(defn- render-body
  [^js styles layout sections]
  (let [{:keys [main side]} (rp/partition-pdf-sections layout sections)]
    (if (seq side)
      (el View #js {"style" (.-colWrap styles)}
          (el View #js {"style" (.-mainCol styles)}
              (clj->js (mapv #(render-section-el styles layout %) main)))
          (el View #js {"style" (.-sideCol styles)}
              (clj->js (mapv #(render-section-el styles layout %) side))))
      (clj->js (mapv #(render-section-el styles layout %) main)))))

(defn build-pdf-element
  "Construct root @react-pdf <Document> React element from ReactPdfDoc."
  [{:pdf/keys [page-size layout header-bg person-name contact-line summary
               sections]
    :as doc}]
  (let [^js styles (make-styles doc)
        ly (or layout :single-col)]
    (el Document #js {"title" person-name}
        (el Page #js {"size" page-size "style" (.-page styles)}
            (el View #js {"style" (.-header styles)}
                (el Text #js {"style" (.-name styles)} person-name)
                (when (seq contact-line)
                  (el Text #js {"style" (.-contact styles)} contact-line))
                (when (and header-bg (not (str/blank? summary)))
                  (el Text #js {"style" (.-headerSummary styles)} summary)))
            (when-not header-bg
              (render-profile-block styles summary))
            (render-body styles ly sections)))))

(defn- replace-pdf-url!
  "Revoke any previous object URL and mint a fresh PDF blob URL."
  [^js blob prev-url]
  (when (and prev-url (exists? js/URL))
    (js/URL.revokeObjectURL prev-url))
  (when (and blob (exists? js/URL))
    (js/URL.createObjectURL blob)))

(defn- blob->pdf-result
  "Read Uint8Array from PDF Blob and wrap validated result map."
  [^js blob prev-url]
  (-> (.arrayBuffer blob)
      (.then (fn [buf]
               (let [u8 (js/Uint8Array. buf)
                     valid? (lw/pdf-header?
                             (js/Array.from (.slice u8 0 5)))]
                 {:outcome (lw/summarize-result
                            {:success valid?
                             :pdf-bytes (.-length u8)
                             :log "React-PDF compiled"})
                  :pdf-url (when valid?
                             (replace-pdf-url! blob prev-url))
                  :pdf-uint8 (when valid? u8)})))))

(defn generate-react-pdf!
  "Generate PDF Blob + Uint8Array from CanonicalCV via @react-pdf/renderer."
  [{:keys [canonical style-cfg prev-url]}]
  (if-let [doc (rp/canonical->pdf-model canonical style-cfg)]
    (let [^js inst (pdf (build-pdf-element doc))]
      (-> (.toBlob inst)
          (.then #(blob->pdf-result % prev-url))))
    (js/Promise.reject (js/Error. "No CanonicalCV available"))))

(defn- dispatch-react-pdf-fx!
  "Effect handler for :react-pdf/compile dispatches."
  [{:keys [on-success on-error] :as req}]
  (-> (generate-react-pdf! req)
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

(rf/reg-fx :react-pdf/compile dispatch-react-pdf-fx!)
