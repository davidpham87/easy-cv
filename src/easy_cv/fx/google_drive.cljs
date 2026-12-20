(ns easy-cv.fx.google-drive
  "Backend-less OAuth implicit redirect and Drive v3 Re-frame effects."
  (:require [clojure.string :as str]
            [easy-cv.core.drive :as drive]
            [re-frame.core :as rf]))

(def oauth-scope
  "Per-file Drive scope; no broad Drive read or write access is requested."
  "https://www.googleapis.com/auth/drive.file")

(def authorization-root
  "Google OAuth endpoint; public to support deterministic handoff tests."
  "https://accounts.google.com/o/oauth2/v2/auth")

(def ^:private drive-api-root
  "https://www.googleapis.com/drive/v3")

(def ^:private drive-upload-root
  "https://www.googleapis.com/upload/drive/v3")

(def ^:private file-fields
  "id,name,modifiedTime,webViewLink,appProperties")

(defonce ^:private oauth-state
  (atom {:token nil :expires-at 0 :client-id nil}))

(defonce ^:private oauth-pending
  (atom nil))

(defn- channel-name
  [state]
  (str "easy-cv-drive-oauth-" state))

(defn- random-state!
  []
  (if-not (and (exists? js/crypto)
               (fn? (.-getRandomValues js/crypto)))
    (throw (js/Error. "Secure browser crypto is required for Google OAuth"))
    (let [values (js/Uint8Array. 32)]
      (.getRandomValues js/crypto values)
      (str/join
       (map #(.padStart (.toString % 16) 2 "0") (js/Array.from values))))))

(defn parse-authorization-fragment
  "Parse known OAuth response fields from a URL fragment."
  [fragment]
  (let [params (js/URLSearchParams.
                (str/replace (str (or fragment "")) #"^#" ""))]
    (into {}
          (keep (fn [k]
                  (when (.has params (name k))
                    [k (.get params (name k))])))
          [:access_token :expires_in :scope :state :error :error_description])))

(defn validate-authorization-response
  "Validate OAuth error, state, token, and granted scope before storing a token."
  [response expected-state]
  (let [{:keys [access_token expires_in scope state error error_description]}
        response
        expires (js/parseInt (or expires_in "3600") 10)]
    (cond
      (not (str/blank? error))
      {:ok? false :message (or error_description error)}

      (str/blank? expected-state)
      {:ok? false :message "The OAuth session is missing or has expired"}

      (not= state expected-state)
      {:ok? false :message "OAuth state validation failed; please reconnect"}

      (str/blank? access_token)
      {:ok? false :message "Google did not return an access token"}

      (not (contains? (set (str/split (str scope) #"\s+")) oauth-scope))
      {:ok? false :message "The Google Drive file scope was not granted"}

      :else
      {:ok? true
       :access-token access_token
       :expires-in (if (and (number? expires)
                            (not (js/Number.isNaN expires))
                            (pos? expires))
                     expires
                     3600)})))

(defn- encode-query
  [value]
  (js/encodeURIComponent (str value)))

(defn- with-query
  [base params]
  (str base "?"
       (str/join "&"
                 (map (fn [[k v]]
                        (str (name k) "=" (encode-query v)))
                      params))))

(defn- cleanup-pending!
  []
  (when-let [{:keys [channel timer]} @oauth-pending]
    (.close channel)
    (js/clearTimeout timer))
  (reset! oauth-pending nil))

(defn disconnect!
  "Discard credentials and cancel any in-progress OAuth handoff."
  []
  (let [{:keys [reject]} @oauth-pending]
    (cleanup-pending!)
    (reset! oauth-state {:token nil :expires-at 0 :client-id nil})
    (when reject
      (reject (js/Error. "Google OAuth was disconnected")))))

(defn request-token!
  "Open Google OAuth in a new tab and receive its response over BroadcastChannel."
  ([client-id] (request-token! client-id ""))
  ([client-id prompt]
   (if-not (and (exists? js/BroadcastChannel)
                (exists? js/crypto)
                (exists? js/location)
                (exists? js/window))
     (js/Promise.reject
      (js/Error. "This browser does not support secure Google OAuth handoff"))
     (try
       (let [state (random-state!)
             redirect-url (js/URL. (.-href js/location))
             _ (set! (.-hash redirect-url) "")
             params (cond-> {:client_id client-id
                             :redirect_uri (str redirect-url)
                             :response_type "token"
                             :scope oauth-scope
                             :include_granted_scopes "true"
                             :state state}
                      (not (str/blank? prompt)) (assoc :prompt prompt))
             auth-url (with-query authorization-root params)]
         (js/Promise.
          (fn [resolve reject]
            (let [channel (js/BroadcastChannel. (channel-name state))
                  timer (js/setTimeout
                         (fn []
                           (cleanup-pending!)
                           (reject (js/Error.
                                    "Google OAuth timed out; please reconnect")))
                         300000)]
              (reset! oauth-pending {:state state
                                     :client-id client-id
                                     :channel channel
                                     :timer timer
                                     :reject reject})
              (set! (.-onmessage channel)
                    (fn [^js event]
                      (let [response (js->clj (.-data event) :keywordize-keys true)
                            result (validate-authorization-response response state)]
                        (cleanup-pending!)
                        (if (:ok? result)
                          (let [expires-at (+ (js/Date.now)
                                              (* 1000 (:expires-in result)))]
                            (swap! oauth-state assoc
                                   :token (:access-token result)
                                   :expires-at expires-at
                                   :client-id client-id)
                            (resolve {:connected? true :expires-at expires-at}))
                          (reject (js/Error. (:message result)))))))
              (let [^js child (.open js/window "about:blank" "_blank")]
                (if-not child
                  (do
                    (cleanup-pending!)
                    (reject (js/Error.
                             "Allow pop-ups for Easy CV to connect Google Drive")))
                  (do
                    (set! (.-opener child) nil)
                    (set! (.-href (.-location child)) auth-url))))))))
       (catch :default e
         (cleanup-pending!)
         (js/Promise.reject e))))))

(defn handle-authorization-return!
  "Forward an OAuth response from the returning tab without storing its token."
  []
  (when (and (exists? js/location) (exists? js/history))
    (let [response (parse-authorization-fragment (.-hash js/location))]
      (when (seq response)
        (let [state (:state response)
              return-url (let [url (js/URL. (.-href js/location))]
                           (set! (.-hash url) "")
                           (str url))]
          (.replaceState js/history nil "" return-url)
          (if (and (string? state)
                   (re-matches #"^[a-f0-9]{64}$" state)
                   (exists? js/BroadcastChannel))
            (let [channel (js/BroadcastChannel. (channel-name state))]
              (.postMessage channel (clj->js response))
              {:handoff? true :channel channel})
            {:ok? false :message "Invalid OAuth response state"}))))))

(defn- cached-token
  [client-id]
  (let [{:keys [token expires-at] state-client-id :client-id} @oauth-state]
    (when (and token
               (= client-id state-client-id)
               (> expires-at (+ (js/Date.now) 60000)))
      token)))

(defn- token-for!
  [client-id]
  (if-let [token (cached-token client-id)]
    (js/Promise.resolve token)
    (-> (request-token! client-id "")
        (.then (fn [_] (or (cached-token client-id)
                           (throw (js/Error. "Google did not return an access token"))))))))

(defn error-message
  "Return a user-safe error message without credentials or auth headers."
  [^js error]
  (or (ex-message error)
      (.-message error)
      (str error)))

(defn- dispatch-error!
  [on-error error]
  (let [data (ex-data error)]
    (when (= 401 (:status data))
      (swap! oauth-state assoc :token nil :expires-at 0))
    (when on-error
      (rf/dispatch (conj on-error {:message (error-message error)
                                   :status (:status data)})))))

(defn- parse-response!
  [^js response]
  (-> (.text response)
      (.then
       (fn [text]
         (let [json (when-not (str/blank? text)
                      (try
                        (js/JSON.parse text)
                        (catch :default _ nil)))
               body (when json (js->clj json :keywordize-keys true))]
           (if (.-ok response)
             {:status (.-status response) :body body :text text}
             (throw
              (ex-info
               (or (get-in body [:error :message])
                   (when-not (str/blank? text) text)
                   (str "Google Drive request failed with HTTP "
                        (.-status response)))
               {:status (.-status response)}))))))))

(defn- request!
  [method url token {:keys [body content-type]}]
  (let [headers (js-obj "Authorization" (str "Bearer " token))
        options (js-obj "method" method "headers" headers)]
    (when content-type
      (aset headers "Content-Type" content-type))
    (when body
      (set! (.-body options) body))
    (-> (js/fetch url options)
        (.then parse-response!))))

(defn- find-file!
  [token name]
  (let [url (with-query (str drive-api-root "/files")
              {:q (drive/file-query name)
               :spaces "drive"
               :pageSize 1
               :orderBy "modifiedTime desc"
               :fields (str "files(" file-fields ")")})]
    (-> (request! "GET" url token {})
        (.then (fn [{:keys [body]}]
                 (first (:files body)))))))

(defn- upload-content!
  [token file-id content]
  (let [url (with-query (str drive-upload-root "/files/" (encode-query file-id))
              {:uploadType "media" :fields file-fields})]
    (-> (request! "PATCH" url token
                  {:body content
                   :content-type (str drive/mime-type ";charset=UTF-8")})
        (.then (fn [{:keys [body]}] body)))))

(defn- create-file!
  [token name content]
  (let [url (with-query (str drive-api-root "/files") {:fields file-fields})
        metadata (js/JSON.stringify
                  (clj->js {:name name
                            :mimeType drive/mime-type
                            :appProperties {drive/app-property-key
                                            drive/app-property-value}}))]
    (-> (request! "POST" url token
                  {:body metadata :content-type "application/json;charset=UTF-8"})
        (.then (fn [{:keys [body]}]
                 (when-not (:id body)
                   (throw (js/Error. "Google Drive did not return a file id")))
                 (upload-content! token (:id body) content))))))

(defn save-file!
  "Create or update the user's app-tagged Easy CV Drive file."
  [token content name file-id]
  (if file-id
    (upload-content! token file-id content)
    (-> (find-file! token name)
        (.then (fn [file]
                 (if-let [id (:id file)]
                   (upload-content! token id content)
                   (create-file! token name content)))))))

(defn load-file!
  "Download the latest app-tagged Easy CV Drive file as text."
  [token name]
  (-> (find-file! token name)
      (.then
       (fn [file]
         (if-let [id (:id file)]
           (let [url (with-query (str drive-api-root "/files/"
                                      (encode-query id))
                       {:alt "media"})]
             (-> (request! "GET" url token {})
                 (.then (fn [{:keys [text]}]
                          {:content text :file file}))))
           (throw (js/Error.
                   (str "No " name " file was found in this Google Drive"))))))))

(defn- dispatch-result!
  [on-success value]
  (when on-success
    (rf/dispatch (conj on-success value))))

(rf/reg-fx
 :google-drive/connect
 (fn [{:keys [client-id on-success on-error]}]
   (-> (request-token! client-id "consent")
       (.then #(dispatch-result! on-success %))
       (.catch #(dispatch-error! on-error %)))))

(rf/reg-fx
 :google-drive/save
 (fn [{:keys [client-id content name file-id on-success on-error]}]
   (-> (token-for! client-id)
       (.then (fn [token]
                (save-file! token content (or name drive/file-name) file-id)))
       (.then #(dispatch-result! on-success %))
       (.catch #(dispatch-error! on-error %)))))

(rf/reg-fx
 :google-drive/load
 (fn [{:keys [client-id name on-success on-error]}]
   (-> (token-for! client-id)
       (.then (fn [token] (load-file! token (or name drive/file-name))))
       (.then #(dispatch-result! on-success %))
       (.catch #(dispatch-error! on-error %)))))

(rf/reg-fx
 :google-drive/disconnect
 (fn [_] (disconnect!)))
