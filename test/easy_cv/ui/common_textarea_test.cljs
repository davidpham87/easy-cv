(ns easy-cv.ui.common-textarea-test
  "Contract tests for common/textarea cljs-components controller integration."
  (:require [cljs-components.headless.text-input :as cc-ti]
            [cljs-components.style.core :as cc-style]
            [cljs-components.style.unstyled]
            [cljs-components.ui.text-input :as cc-in]
            [clojure.test :refer [deftest is testing]]
            [easy-cv.ui.components.common :as common]))

(deftest textarea-preserves-dom-and-slot-attrs-test
  (testing "textarea wrapper preserves id, testid, describedby, style, rows"
    (let [props {:id "ai-chat-input"
                 :name "chat-input"
                 :data-testid "ai-chat-input"
                 :aria-describedby "ai-chat-input-hint"
                 :style {:field-sizing "content"}
                 :rows 2
                 :placeholder "Ask..."
                 :value "hello"
                 :input/clear-on-escape? true
                 :rf/id "chat-rf"
                 :class "!p-2.5 !rounded-2xl"}
          ctrl (common/textarea-ctrl-props props "cv-field !p-2.5")
          extra (common/textarea-extra-attrs props)
          st (cc-ti/init-state ctrl)
          slots (cc-style/resolve-slots ctrl :textarea st)
          s-attrs (cc-style/slot-attrs slots :root
                                       (cc-ti/build-slot-state st ctrl))
          attrs (cc-in/make-ctrl-attrs st ctrl {} s-attrs extra)]
      (is (= :unstyled (:skin ctrl)))
      (is (= :replace (:slot-mode ctrl)))
      (is (= true (:input/clear-on-escape? ctrl)))
      (is (nil? (:input/clear-on-escape? extra)))
      (is (nil? (:rf/id extra)))
      (is (= "ai-chat-input" (:id attrs)))
      (is (= "chat-input" (:name attrs)))
      (is (= "ai-chat-input" (:data-testid attrs)))
      (is (= "ai-chat-input-hint" (:aria-describedby attrs)))
      (is (= {:field-sizing "content"} (:style attrs)))
      (is (= 2 (:rows attrs)))
      (is (= "hello" (:value attrs)))
      (is (= "cv-field !p-2.5" (:class attrs)))
      (is (= "root" (:data-slot attrs)))
      (is (= "idle" (:data-state attrs))))))

(deftest textarea-composes-key-down-before-internal-test
  (testing "caller :on-key-down runs first; preventDefault skips internal"
    (let [calls (atom [])
          user-kd (fn [^js e]
                    (swap! calls conj :user)
                    (.preventDefault e))
          internal-kd (fn [_] (swap! calls conj :internal))
          ctrl (common/textarea-ctrl-props {:id "t1" :on-key-down user-kd} "c")
          extra (common/textarea-extra-attrs {:id "t1" :on-key-down user-kd})
          st (cc-ti/init-state ctrl)
          attrs (cc-in/make-ctrl-attrs st ctrl {:on-key-down internal-kd}
                                       {} extra)
          prev (atom false)
          evt #js {:key "Enter" :ctrlKey true :defaultPrevented false}]
      (set! (.-preventDefault evt)
            (fn []
              (reset! prev true)
              (set! (.-defaultPrevented evt) true)))
      ((:on-key-down attrs) evt)
      (is (true? @prev))
      (is (= [:user] @calls)))))

(deftest textarea-flag-precedence-test
  (testing "camelCase readOnly/maxLength override kebab-case flags cleanly"
    (let [ctrl (common/textarea-ctrl-props
                {:readOnly false :read-only true
                 :maxLength 50 :max-length 10
                 :disabled true :required true}
                "cv-field")]
      (is (false? (:input/read-only? ctrl)))
      (is (= 50 (:input/max-length ctrl)))
      (is (true? (:input/disabled? ctrl)))
      (is (true? (:input/required? ctrl))))))
