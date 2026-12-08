(ns easy-cv.ui.views-app-test
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [datascript.core :as d]
            [day8.re-frame.test :as rf-test]
            [easy-cv.core.db :as db]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.router :as fx-router]
            [easy-cv.ui.core :as ui-core]
            [easy-cv.ui.theme :as theme]
            [easy-cv.ui.views.editor :as editor]
            [easy-cv.ui.views.preview :as preview]
            [re-frame.core :as rf]
            [re-frame.db :as rf-db]))

(defn- reset-demo-conn!
  []
  (d/reset-conn! fx-ds/conn (db/create-db))
  (fx-ds/seed-demo-archive! {:tier :student :seed 11 :size 10}))

(defspec editor-and-style-pure-property-test 15
  (testing "Editor parser rejects blank text and style merge preserves keys"
    (prop/for-all [design (gen/elements [:academic :minimal :modern :classic])
                   layout (gen/elements [:single-col :two-col :sidebar])
                   skill-str (gen/not-empty gen/string-alphanumeric)]
                  (let [edn-txt (pr-str [{:item/uuid (random-uuid)
                                          :skill/name skill-str}])
                        parsed (editor/parse-editor-source :edn edn-txt)
                        blank (editor/parse-editor-source :edn "   ")
                        styled (preview/apply-style-to-canonical
                                {:cv/style {:theme :academic}}
                                {:design design :layout layout})]
                    (and (:editor/ok? parsed)
                         (not (:editor/ok? blank))
                         (= design (get-in styled [:cv/style :theme]))
                         (= layout (get-in styled [:cv/style :layout])))))))

(defn- seed-app-slices!
  [slices]
  (rf/reg-event-db ::seed-slices (fn [_ _] slices))
  (rf/dispatch [::seed-slices]))

(deftest editor-slice-isolation-and-import-test
  (testing "Editor events isolate [:editor] and transact valid facts"
    (reset-demo-conn!)
    (rf-test/run-test-sync
     (seed-app-slices! {:archive {:filter :all} :render {:source-tab :html}})
     (let [before-cnt (count (db/all-facts @fx-ds/conn))
           skill-edn (pr-str [{:item/uuid (random-uuid)
                               :skill/name "ClojureScript-Test"}])]
       (rf/dispatch [::editor/set-format :edn])
       (rf/dispatch [::editor/set-text "{:broken"])
       (is (seq @(rf/subscribe [::editor/diagnostics])))
       (rf/dispatch [::editor/set-text skill-edn])
       (is (empty? @(rf/subscribe [::editor/diagnostics])))
       (rf/dispatch [::editor/apply-import])
       (is (= (inc before-cnt) (count (db/all-facts @fx-ds/conn))))
       (is (= {:filter :all} (:archive @rf-db/app-db)))
       (is (= {:source-tab :html} (:render @rf-db/app-db)))))))

(deftest render-slice-isolation-and-export-test
  (testing "Preview events isolate [:render], persist CVStyle, and render active source tabs"
    (reset-demo-conn!)
    (let [sent (atom [])]
      (rf-test/run-test-sync
       (rf/reg-cofx :now-ms (fn [c _] (assoc c :now-ms 1700000002222)))
       (rf/reg-fx :worker/send #(swap! sent conj %))
       (seed-app-slices! {:archive {:filter :skills}
                          :editor {:format :yaml}
                          :ui {:persistence {:persistence/ok true}}})
       (rf/dispatch [::preview/apply-bundle :exec-brief])
       (rf/dispatch [::preview/set-style-opt :design :modern])
       (rf/dispatch [::preview/set-preview-mode :source])
       (is (= :modern (:design @(rf/subscribe [::preview/style-config]))))
       (is (= [:persistence/upsert-cv-config :persistence/upsert-cv-config]
              (mapv :worker/op @sent)))
       (is (= 1700000002222 (get-in @sent [1 :worker/payload :cv/updated-at])))
       (doseq [tab [:html :latex :markdown :json-ld :site]]
         (rf/dispatch [::preview/set-source-tab tab])
         (is (seq @(rf/subscribe [::preview/active-source-text]))))
       (is (= {:filter :skills} (:archive @rf-db/app-db)))
       (is (= {:format :yaml} (:editor @rf-db/app-db)))))))

(deftest app-shell-render-smoke-test
  (testing "App shell dispatches views, themes, and router slices cleanly"
    (reset-demo-conn!)
    (ui-core/init-malli-registry!)
    (rf-test/run-test-sync
     (rf/dispatch [::ui-core/boot])
     (rf/dispatch [::theme/set-theme :dark])
     (rf/dispatch [::fx-router/navigated (fx-router/match-path "/editor")])
     (is (true? (get-in @rf-db/app-db [:ui :booted?])))
     (is (= :dark @(rf/subscribe [::theme/current-theme])))
     (is (= :editor @(rf/subscribe [::fx-router/route-name])))
     (is (vector? (ui-core/root-view)))
     (is (vector? (ui-core/view :archive)))
     (is (vector? (ui-core/view :solver)))
     (is (vector? (ui-core/view :editor)))
     (is (vector? (ui-core/view :preview))))))

(deftest pdf-req-id-and-persistence-event-test
  (testing "Stale/nil PDF replies are ignored and revoked; compile errors revoke stale URLs"
    (reset-demo-conn!)
    (let [revoked (atom [])]
      (rf-test/run-test-sync
       (rf/reg-fx :react-pdf/compile (fn [_] nil))
       (rf/reg-fx :browser/revoke-object-url #(swap! revoked conj %))
       (rf/dispatch [::preview/compile-react-pdf {:cv/id :a} {}])
       (rf/dispatch [::preview/compile-react-pdf {:cv/id :b} {}])
       ;; Stale req-id 1 and nil req-id replies should be ignored and their URLs revoked
       (rf/dispatch [::preview/latex-compile-ok
                     {:req-id 1
                      :pdf-url "blob:stale"
                      :outcome {:success true :pdf-bytes 10 :log "stale"}}])
       (rf/dispatch [::preview/latex-compile-ok
                     {:req-id nil
                      :pdf-url "blob:nil-req"
                      :outcome {:success true :pdf-bytes 11 :log "nil"}}])
       (is (= :compiling (:latex/status @(rf/subscribe [::preview/latex-wasm]))))
       (is (= ["blob:stale" "blob:nil-req"] @revoked))
       ;; Current req-id 2 reply commits
       (rf/dispatch [::preview/latex-compile-ok
                     {:req-id 2
                      :pdf-url "blob:fresh"
                      :outcome {:success true :pdf-bytes 42 :log "ok"}}])
       (is (= :ready (:latex/status @(rf/subscribe [::preview/latex-wasm]))))
       (is (= "blob:fresh" (:pdf-url @(rf/subscribe [::preview/latex-wasm]))))
       ;; Next compile commit revokes previous URL after commit
       (rf/dispatch [::preview/compile-react-pdf {:cv/id :c} {}])
       (rf/dispatch [::preview/latex-compile-ok
                     {:req-id 3
                      :pdf-url "blob:newer"
                      :outcome {:success true :pdf-bytes 99 :log "ok2"}}])
       (is (= ["blob:stale" "blob:nil-req" "blob:fresh"] @revoked))
       ;; Compile error on active req-id revokes and clears stale :pdf-url / :pdf-uint8
       (rf/dispatch [::preview/compile-react-pdf {:cv/id :d} {}])
       (rf/dispatch [::preview/latex-compile-err
                     {:req-id 4 :error "TeX failed" :log "fatal"}])
       (is (= :error (:latex/status @(rf/subscribe [::preview/latex-wasm]))))
       (is (nil? (:pdf-url @(rf/subscribe [::preview/latex-wasm]))))
       (is (nil? (:pdf-uint8 @(rf/subscribe [::preview/latex-wasm]))))
       (is (= ["blob:stale" "blob:nil-req" "blob:fresh" "blob:newer"] @revoked))
       ;; Persistence init error captured in [:ui :persistence]
       (rf/dispatch [::ui-core/persistence-event
                     {:msg/op :persistence/init-error
                      :msg/payload {:error/message "OPFS denied"}}])
       (is (= {:persistence/ok false
               :persistence/error-op :persistence/init-error
               :error/message "OPFS denied"}
              (get-in @rf-db/app-db [:ui :persistence])))))))

(deftest persistence-hydration-and-initial-route-test
  (testing "Persistence ready triggers load-all and hydrates non-empty SQLite state"
    (reset-demo-conn!)
    (let [sent (atom [])
          demo-cnt (count (db/all-facts @fx-ds/conn))
          snap-u (uuid "99999999-9999-9999-9999-999999999999")
          fact-u (uuid "88888888-8888-8888-8888-888888888888")
          snap (db/capture-snapshot @fx-ds/conn
                                    {:snapshot/id snap-u
                                     :snapshot/label "Persisted Epoch"
                                     :snapshot/created-at 1700000005000})
          snap-payload (fx-ds/snapshot->persistence-payload snap)
          fact-payload (fx-ds/fact->persistence-payload
                        {:item/uuid fact-u :skill/name "HydratedSkill"}
                        :skill 1700000006000)]
      (rf-test/run-test-sync
       (rf/reg-fx :worker/send #(swap! sent conj %))
       (rf/dispatch [::ui-core/persistence-ready {:storage/tier :opfs}])
       (is (= :persistence/load-all (:worker/op (first @sent))))
       (is (true? (fx-ds/persistence-ready? @rf-db/app-db)))
       ;; Empty load-all leaves seeded demo archive intact
       (rf/dispatch [::ui-core/persistence-loaded
                     {:facts [] :cv_configs [] :snapshots []}])
       (is (= demo-cnt (count (db/all-facts @fx-ds/conn))))
       (is (true? (get-in @rf-db/app-db [:ui :persistence :persistence/hydrated?])))
       ;; Non-empty load-all hydrates DataScript + snapshots + current-snapshot-id
       (rf/dispatch [::ui-core/persistence-loaded
                     {:facts [{:uuid (str fact-u)
                               :entity_type "skill"
                               :attrs_transit (:fact/attrs-transit fact-payload)
                               :updated_at 1700000006000
                               :archived 0}]
                      :cv_configs []
                      :snapshots [{:id (str snap-u)
                                   :parent_id nil
                                   :label "Persisted Epoch"
                                   :schema_version 1
                                   :db_transit (:snapshot/db-transit snap-payload)
                                   :created_at 1700000005000}]}])
       (is (= (inc demo-cnt) (count (db/all-facts @fx-ds/conn))))
       (is (= snap-u (get-in @rf-db/app-db [:archive :archive/current-snapshot-id])))
       (is (= 1 (count (get-in @rf-db/app-db [:archive :snapshots])))))))
  (testing "initial-fragment-path parses hash fragments cleanly for sync routing"
    (is (= "/" (ui-core/initial-fragment-path "")))
    (is (= "/" (ui-core/initial-fragment-path "#")))
    (is (= "/" (ui-core/initial-fragment-path "#/")))
    (is (= "/editor" (ui-core/initial-fragment-path "#/editor")))
    (is (= "/preview" (ui-core/initial-fragment-path "#/preview?mode=source")))
    (is (= "/solver" (ui-core/initial-fragment-path "solver")))))
