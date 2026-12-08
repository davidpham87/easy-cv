(ns easy-cv.fx.assets
  "Shared browser asset URL resolution against document.baseURI.")

(defn resolve-asset-url
  "Resolve a relative asset path against document.baseURI when available."
  [rel-path]
  (if (and (exists? js/document)
           (not-empty (.-baseURI js/document))
           (exists? js/URL))
    (.-href (js/URL. rel-path (.-baseURI js/document)))
    rel-path))
