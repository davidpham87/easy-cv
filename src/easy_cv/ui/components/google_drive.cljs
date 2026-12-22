(ns easy-cv.ui.components.google-drive
  "Google Drive connection and reusable archive actions for the editor."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.theme :as t]))

(defn card
  "Render backend-less Google Drive save and load controls."
  [{:keys [client-id status error? busy? connected? file
           on-client-id-change on-connect on-save-parsed on-save-archive
           on-load on-disconnect]}]
  (let [missing-client? (str/blank? client-id)
        disabled? (or busy? missing-client?)
        file-url (:webViewLink file)]
    [common/card {:class "mt-4 !shadow-none"
                  :data-testid "google-drive-card"}
     [:div {:class "cv-header-row mb-2"}
      [:div
       [:h3 {:class "text-sm font-semibold"} "Google Drive Storage"]
       [:p {:class (str "text-xs mt-0.5 " t/text-muted)}
        "Save reusable EDN facts in your own Drive; no backend required."]]
      (when connected?
        [common/badge {} "Connected"])]
     [:div
      [common/label {:for "google-drive-client-id"} "Web OAuth Client ID"]
      [common/input
       {:id "google-drive-client-id"
        :data-testid "google-drive-client-id"
        :type "text"
        :auto-complete "off"
        :spell-check false
        :placeholder "xxxx.apps.googleusercontent.com"
        :value (or client-id "")
        :on-change #(on-client-id-change (.. % -target -value))}]]
     [:p {:class (str "text-xs mt-2 " t/text-muted)}
      "Use a Google Cloud Web OAuth client with this app's exact origin and redirect URI, plus the Drive file scope. Sign-in opens in a new tab. The client ID is public; never enter a client secret."]
     [:div {:class "cv-toolbar mt-3"}
      [common/button
       {:size :sm :variant :tonal :disabled disabled?
        :data-testid "google-drive-connect"
        :on-click on-connect}
       (if busy? "Working…" "Connect")]
      [common/button
       {:size :sm :variant :primary :disabled disabled?
        :data-testid "google-drive-save-parsed"
        :on-click on-save-parsed}
       "Save Parsed Data"]
      [common/button
       {:size :sm :disabled disabled?
        :data-testid "google-drive-save-archive"
        :on-click on-save-archive}
       "Save Archive"]
      [common/button
       {:size :sm :disabled disabled?
        :data-testid "google-drive-load"
        :on-click on-load}
       "Load to Editor"]
      (when connected?
        [common/button
         {:size :sm :disabled busy? :on-click on-disconnect}
         "Disconnect"])]
     [:div {:class "mt-2 space-y-1"}
      (when-not (str/blank? status)
        [:p {:role (if error? "alert" "status")
             :aria-live "polite"
             :data-testid "google-drive-status"
             :class (str "text-xs " (if error? "text-red-600" t/text-muted))}
         status])
      (when (schema/safe-http-url? file-url)
        [:a {:href file-url
             :target "_blank"
             :rel "noopener noreferrer"
             :class "text-xs underline underline-offset-2"}
         "Open saved file in Google Drive"])
      [:a {:href "https://console.cloud.google.com/apis/credentials"
           :target "_blank"
           :rel "noopener noreferrer"
           :class (str "inline-block text-xs underline underline-offset-2 "
                       t/text-muted)}
       "Create or configure an OAuth client ID"]]]))
