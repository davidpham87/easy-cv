(ns easy-cv.fx.google-drive-test
  "OAuth redirect parsing and validation tests without network or credentials."
  (:require [clojure.string :as str]
            [clojure.test :refer [async deftest is testing]]
            [easy-cv.fx.google-drive :as fx-drive]))

(deftest authorization-fragment-validation-test
  (testing "OAuth responses require matching state, a token, and the Drive scope"
    (let [fragment (str "#access_token=test-token&expires_in=3600&state=expected-state"
                        "&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file")
          response (fx-drive/parse-authorization-fragment fragment)
          valid (fx-drive/validate-authorization-response
                 response "expected-state")
          wrong-state (fx-drive/validate-authorization-response
                       response "different-state")
          missing-scope (fx-drive/validate-authorization-response
                         (dissoc response :scope) "expected-state")]
      (is (= "test-token" (:access_token response)))
      (is (= "expected-state" (:state response)))
      (is (:ok? valid))
      (is (= 3600 (:expires-in valid)))
      (is (false? (:ok? wrong-state)))
      (is (not (contains? wrong-state :access-token)))
      (is (false? (:ok? missing-scope)))
      (is (re-find #"scope" (:message missing-scope))))))

(deftest authorization-error-and-route-fragment-test
  (testing "OAuth errors are readable and ordinary application routes are ignored"
    (let [error (fx-drive/parse-authorization-fragment
                 "#error=access_denied&error_description=Denied+by+user")
          result (fx-drive/validate-authorization-response error "state")]
      (is (= "access_denied" (:error error)))
      (is (= "Denied by user" (:error_description error)))
      (is (false? (:ok? result)))
      (is (= "Denied by user" (:message result))))
    (is (empty? (fx-drive/parse-authorization-fragment "#/editor")))))

(def ^:private browser-global-keys
  ["BroadcastChannel" "crypto" "location" "window" "history"
   "setTimeout" "clearTimeout"])

(defn- snapshot-globals
  []
  (into {}
        (map (fn [k]
               [k {:exists? (js/Reflect.has js/globalThis k)
                   :value (aget js/globalThis k)}]))
        browser-global-keys))

(defn- restore-globals!
  [snapshot]
  (doseq [k browser-global-keys
          :let [{:keys [exists? value]} (get snapshot k)]]
    (if exists?
      (aset js/globalThis k value)
      (js/Reflect.deleteProperty js/globalThis k))))

(defn- install-browser-mocks!
  []
  (let [registry (atom {})
        location (js-obj "href" "https://app.example.test/easy-cv/#/editor"
                         "hash" "#/editor")
        child (js-obj "opener" js/globalThis
                      "location" (js-obj "href" "about:blank"))
        window (js-obj "open" (fn [_ _] child))
        history (js-obj "replaceState"
                        (fn [_ _ url]
                          (aset location "href" url)
                          (aset location "hash" "")))]
    (aset js/globalThis "location" location)
    (aset js/globalThis "window" window)
    (aset js/globalThis "history" history)
    (aset js/globalThis "setTimeout" (fn [_ _] 1))
    (aset js/globalThis "clearTimeout" (fn [_]))
    (aset js/globalThis "crypto"
          (js-obj "getRandomValues"
                  (fn [values]
                    (dotimes [i (.-length values)]
                      (aset values i 1))
                    values)))
    (aset js/globalThis "BroadcastChannel"
          (fn [name]
            (let [channel (js-obj "name" name "onmessage" nil "closed" false)]
              (aset channel "postMessage"
                    (fn [data]
                      (doseq [destination (get @registry name)]
                        (when (and (not (identical? channel destination))
                                   (not (.-closed destination))
                                   (fn? (.-onmessage destination)))
                          ((.-onmessage destination) (js-obj "data" data))))))
              (aset channel "close" (fn [] (aset channel "closed" true)))
              (swap! registry update name (fnil conj []) channel)
              channel)))
    {:location location :child child}))

(deftest oauth-broadcast-handoff-test
  (async done
    (let [snapshot (snapshot-globals)
          {:keys [location child]} (install-browser-mocks!)]
      (try
        (with-redefs [fx-drive/authorization-root
                      "https://accounts.example.test/auth"]
          (let [promise (fx-drive/request-token! "client-id" "consent")
                auth-url (.. child -location -href)
                url (js/URL. auth-url)
                state (.. url -searchParams (get "state"))
                fragment (str "#access_token=test-token&expires_in=3600&state="
                              state "&scope="
                              (js/encodeURIComponent fx-drive/oauth-scope))
              handoff (do
                        (aset location "href"
                              (str "https://app.example.test/easy-cv/" fragment))
                        (aset location "hash" fragment)
                        (fx-drive/handle-authorization-return!))]
            (is (str/starts-with? auth-url "https://accounts.example.test/auth?"))
            (is (re-matches #"^[a-f0-9]{64}$" state))
            (is (nil? (.-opener child)))
            (is (:handoff? handoff))
            (is (not (contains? handoff :access-token)))
            (is (= "https://app.example.test/easy-cv/" (.-href location)))
            (-> promise
                (.then (fn [result]
                         (is (:connected? result))
                         (is (number? (:expires-at result)))))
                (.catch (fn [error]
                          (is false (fx-drive/error-message error))))
                (.finally
                  (fn []
                    (.close (:channel handoff))
                    (fx-drive/disconnect!)
                    (restore-globals! snapshot)
                    (done))))))
        (catch :default error
          (is false (fx-drive/error-message error))
          (fx-drive/disconnect!)
          (restore-globals! snapshot)
          (done))))))

(deftest oauth-disconnect-cancels-pending-test
  (async done
    (let [snapshot (snapshot-globals)]
      (install-browser-mocks!)
      (try
        (let [promise (fx-drive/request-token! "client-id" "consent")]
          (-> promise
              (.then (fn [_]
                       (is false "Pending OAuth unexpectedly resolved")))
              (.catch (fn [error]
                        (is (re-find #"disconnected"
                                     (fx-drive/error-message error)))))
              (.finally
                (fn []
                  (restore-globals! snapshot)
                  (done))))
          (fx-drive/disconnect!))
        (catch :default error
          (is false (fx-drive/error-message error))
          (restore-globals! snapshot)
          (done))))))
