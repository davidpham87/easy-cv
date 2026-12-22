(ns easy-cv.core.cv-targets-test
  "Unit & Re-frame tests for new person CV creation and default configs."
  (:require [clojure.test :refer [deftest is testing]]
            [easy-cv.core.cv-targets :as cv-targets]
            [easy-cv.core.db :as db]
            [easy-cv.core.solver :as solver]
            #?(:cljs [easy-cv.fx.datascript :as fx-ds])
            #?(:cljs [easy-cv.ui.views.solver :as solver-ui])
            #?(:cljs [re-frame.core :as rf])))

(deftest default-config-empty-db-test
  (testing "Creates default CVConfig and fallback person when db is empty"
    (let [empty-db (db/create-db)
          r1 (cv-targets/build-default-config-tx empty-db {})
          db1 (db/transact-facts empty-db (:tx r1))
          solved1 (solver/solve-cv db1 (:cv/id r1))
          r2 (cv-targets/build-default-config-tx db1 {})
          db2 (db/transact-facts db1 (:tx r2))]
      (is (= :default-cv (:cv/id r1)))
      (is (= "Default CV" (:cv/title solved1)))
      (is (some? (:person/name (:cv/person solved1))))
      (is (= :default-cv-2 (:cv/id r2)))
      (is (= 2 (count (db/list-cv-configs db2)))))))

(deftest new-person-cv-creation-test
  (testing "New person CV points specifically to the newly created person"
    (let [p1 (cv-targets/build-person-entity
              {:person/name "Existing One" :person/email "one@example.com"})
          db0 (db/transact-facts (db/create-db) [p1])
          res (cv-targets/build-new-person-cv-tx
               db0 {:name "Dr. Ada Lovelace"
                    :location "London, UK"
                    :summary "Analytical Engine Pioneer"})
          db1 (db/transact-facts db0 (:tx res))
          solved (solver/solve-cv db1 (:cv/id res))]
      (is (= :dr-ada-lovelace-cv (:cv/id res)))
      (is (= "Dr. Ada Lovelace CV" (:cv/title solved)))
      (is (= "Dr. Ada Lovelace" (get-in solved [:cv/person :person/name])))
      (is (= "London, UK" (get-in solved [:cv/person :person/location]))))))

(deftest quick-fact-person-test
  (testing "build-quick-fact supports :person with email or location detail"
    (let [p-mail (cv-targets/build-quick-fact
                  {:fact/kind :person :fact/title "Marie Curie"
                   :fact/detail "marie@radium.org"})
          p-loc (cv-targets/build-quick-fact
                 {:fact/kind :person :fact/title "Alan Turing"
                  :fact/detail "Bletchley Park"})]
      (is (= :person (:item/type p-mail)))
      (is (= "marie@radium.org" (:person/email p-mail)))
      (is (= "Alan Turing" (:person/name p-loc)))
      (is (= "Bletchley Park" (:person/location p-loc)))
      (is (string? (:person/email p-loc))))))

(deftest quick-fact-project-test
  (testing "Quick Add builds described projects with safe links and highlights"
    (let [project (cv-targets/build-quick-fact
                   {:fact/kind :project
                    :fact/title "Easy CV"
                    :fact/detail "Local-first CV facts"
                    :fact/link "github.com/davidpham87/easy-cv"
                    :fact/highlights-text "Reusable EDN\nClickable links"})]
      (is (= "Easy CV" (:project/name project)))
      (is (= "Local-first CV facts" (:project/description project)))
      (is (= "https://github.com/davidpham87/easy-cv" (:project/url project)))
      (is (= ["Reusable EDN" "Clickable links"]
             (mapv :highlight/text (:project/highlights project))))
      (is (thrown-with-msg?
           #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
           #"HTTP\(S\)"
           (cv-targets/build-quick-fact
            {:fact/kind :project :fact/title "Unsafe"
             :fact/link "javascript:alert(1)"}))))))

#?(:cljs
   (deftest re-frame-person-and-default-config-events-test
     (testing "Solver events create default config & new person+CV on empty db"
       (let [snap (db/capture-snapshot @fx-ds/conn)
             ev #(keyword "easy-cv.ui.views.solver" %)]
         (try
           (is (fn? solver-ui/view))
           (fx-ds/restore-snapshot-fx! (db/capture-snapshot (db/create-db)))
           (rf/dispatch-sync [(ev "init")])
           (is (empty? @(rf/subscribe [(ev "configs")])))
           (rf/dispatch-sync [(ev "create-default-config")])
           (is (= 1 (count @(rf/subscribe [(ev "configs")]))))
           (rf/dispatch-sync [(ev "set-person-draft") :name "Grace Hopper"])
           (rf/dispatch-sync [(ev "set-person-draft") :cv-title "Grace CV"])
           (rf/dispatch-sync [(ev "create-person-and-cv")])
           (is (= :grace-cv @(rf/subscribe [(ev "active-cv-id")])))
           (is (= "Grace Hopper"
                  (get-in @(rf/subscribe [(ev "solved-cv")])
                          [:cv/person :person/name])))
           (finally
             (fx-ds/restore-snapshot-fx! snap)))))))
