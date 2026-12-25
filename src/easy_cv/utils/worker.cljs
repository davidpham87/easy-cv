(ns easy-cv.utils.worker
  "Transit JSON codec + compatibility facade over cljs-worker."
  (:require [cljs-worker.async :as wa]
            [cljs-worker.browser :as wb]
            [cljs-worker.protocol :as proto]
            [clojure.core.async :as a]
            [cognitect.transit :as t]))

(def ^:private default-timeout-ms 10000)
(def ^:private transit-writer (t/writer :json))
(def ^:private transit-reader (t/reader :json))

(defn transit-encode
  "Encodes Clojure data into a Transit JSON string."
  [x]
  (t/write transit-writer x))

(defn transit-decode
  "Decodes a Transit JSON string into Clojure data."
  [s]
  (t/read transit-reader s))

(def transit-codec
  "Shared Transit JSON codec reusing single reader/writer instances."
  {:encode transit-encode
   :decode transit-decode})

(defn make-envelope
  "Creates a correlated RPC request envelope."
  ([op payload]
   (make-envelope (str (random-uuid)) op payload))
  ([msg-id op payload]
   (proto/request-msg msg-id op payload)))

(defn reply-envelope
  "Creates a correlated RPC response envelope."
  [reply-to op payload]
  (proto/reply-msg reply-to op payload))

(defn- normalize-reply-op
  [msg]
  (if-let [code (get-in msg [:msg/error :error/code])]
    (assoc msg :msg/op code)
    msg))

(defn create-worker!
  "Spawns a Web Worker from url (or custom :worker/factory) with Transit."
  ([url]
   (create-worker! url {}))
  ([url {:worker/keys [factory on-message on-error module?]}]
   (let [source (if factory
                  {:source/type :factory :source/fn factory}
                  {:source/type :url :source/url url})
         opts   (cond-> {:worker/source source
                         :worker/codec  transit-codec
                         :worker/module? (boolean module?)}
                  on-message (assoc :worker/on-event on-message)
                  on-error   (assoc :worker/on-status
                                    (fn [st err]
                                      (when (= st :error) (on-error err)))))]
     (if on-message
       (let [h (wb/spawn-worker! opts)]
         (assoc h :worker/handle h))
       (let [h (wa/spawn-worker-chan! (assoc opts :worker/event-buf 16))]
         (assoc h :worker/handle h :worker/out-chan (:worker/event-chan h)))))))

(defn post-message!
  "Posts a Transit-encoded message (supporting Transferables) to the worker."
  [w message]
  (let [target (if (:worker/ctx w)
                 (get-in w [:worker/ctx :instance])
                 (:worker/instance w))]
    (wb/post-frame! target transit-codec message)))

(defn create-rpc-bus!
  "Creates a correlated RPC bus wrapping a Web Worker via cljs-worker."
  [url {:worker/keys [factory on-event module?]}]
  (let [source (if factory
                 {:source/type :factory :source/fn factory}
                 {:source/type :url :source/url url})
        h      (wb/spawn-worker!
                {:worker/source   source
                 :worker/codec    transit-codec
                 :worker/module?  (boolean module?)
                 :worker/on-event on-event})]
    (assoc h :worker/handle h)))

(defn request!
  "Sends an RPC request and returns a core.async channel for the reply."
  ([bus op payload]
   (request! bus op payload default-timeout-ms))
  ([bus op payload timeout-ms]
   (let [ch  (a/chan 1)
         h   (or (:worker/handle bus) bus)]
     (wb/send! h {:op         op
                  :payload    payload
                  :timeout-ms timeout-ms
                  :on-done    (fn [msg]
                                (a/put! ch (normalize-reply-op msg))
                                (a/close! ch))})
     ch)))

(defn cancel!
  "Cancels an in-flight RPC request and notifies the worker."
  [bus msg-id]
  (wb/cancel! (or (:worker/handle bus) bus) msg-id))

(defn terminate!
  "Terminates the worker and fails all pending RPC channels."
  [bus]
  (wb/terminate! (or (:worker/handle bus) bus)))
