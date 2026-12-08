(ns easy-cv.fx.browser
  "Consolidated browser Re-frame effect handlers (print, clipboard, object URLs)."
  (:require [re-frame.core :as rf]))

(defn print-window!
  "Invoke browser window.print when available."
  [_]
  (when (exists? js/window)
    (.print js/window)))

(defn copy-clipboard!
  "Copy text via navigator.clipboard.writeText and dispatch on-done / on-error after settlement."
  [{:keys [text on-done on-error]}]
  (let [dispatch-err (fn [err]
                       (when on-error
                         (rf/dispatch
                          (conj on-error (or (.-message err) (str err))))))]
    (if (and (exists? js/navigator) (.-clipboard js/navigator))
      (-> (.writeText (.-clipboard js/navigator) (str (or text "")))
          (.then (fn [_]
                   (when on-done (rf/dispatch on-done))))
          (.catch dispatch-err))
      (dispatch-err (js/Error. "Clipboard API unavailable")))))

(defn revoke-object-url!
  "Revoke a browser Blob object URL if present."
  [url]
  (when (and url (exists? js/URL))
    (js/URL.revokeObjectURL url)))

(rf/reg-fx :browser/print! print-window!)
(rf/reg-fx :browser/copy-clipboard copy-clipboard!)
(rf/reg-fx :browser/revoke-object-url revoke-object-url!)
