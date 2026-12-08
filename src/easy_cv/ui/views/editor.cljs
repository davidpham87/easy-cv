(ns easy-cv.ui.views.editor
  "Code Editor and multi-format I/O view with isolated [:editor] slice."
  (:require [clojure.string :as str]
            [easy-cv.core.archive-graph :as ag]
            [easy-cv.core.db :as db]
            [easy-cv.core.importer-guide :as guide]
            [easy-cv.core.io :as io]
            [easy-cv.core.render :as render]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.browser]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.editor :as editor-comp]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.editor-helpers :as helpers]
            [re-frame.core :as rf]))

(def editor-formats
  "Supported editor formats from the unified core/io format registry."
  io/editor-formats)

(defn- flatten-errors
  "Turns Malli humanized errors or strings into diagnostic entries."
  [errs]
  (cond
    (nil? errs) []
    (string? errs) [{:diag/severity :error :diag/message errs}]
    (sequential? errs) (vec (mapcat flatten-errors errs))
    (map? errs)
    (vec (mapcat (fn [[k v]]
                   (for [d (flatten-errors v)]
                     (update d :diag/message #(str (pr-str k) ": " %))))
                 errs))
    :else [{:diag/severity :error :diag/message (pr-str errs)}]))

(defn- parse-via-io
  [fmt text]
  (let [opts (if (= fmt :json-ld) {:target :facts} {})
        res (io/parse-input fmt text opts)]
    (if (:ok? res)
      {:editor/ok? true
       :editor/data (:io/data res)
       :editor/diagnostics []}
      {:editor/ok? false
       :editor/errors (:errors res)
       :editor/diagnostics (flatten-errors (:errors res))})))

(defn parse-editor-source
  "Purely parses and validates source text in the selected format."
  [fmt text]
  (let [meta-info (io/format-meta fmt)]
    (cond
      (str/blank? text)
      {:editor/ok? false
       :editor/diagnostics [{:diag/severity :warning
                             :diag/message "Editor buffer is empty"}]}
      (and meta-info (not (:fmt/importable? meta-info)))
      {:editor/ok? false
       :editor/diagnostics [{:diag/severity :warning
                             :diag/message (str (:fmt/label meta-info)
                                                " is export-only")}]}
      :else (parse-via-io fmt text))))

(defn- canonical->tx-items
  [canonical]
  (let [person (:cv/person canonical)
        items (mapcat :section/items (:cv/sections canonical))]
    (vec (keep identity (cons person items)))))

(defn parsed->tx-data
  "Normalizes parsed I/O payload into DataScript transaction vector."
  [payload]
  (cond
    (vector? payload) payload
    (and (map? payload) (contains? payload :cv/sections))
    (canonical->tx-items payload)
    (map? payload) [payload]
    :else []))

(defn serialize-archive-source
  "Serializes current archive facts or solved CV into the target format."
  [dval fmt target cv-id]
  (when dval
    (let [facts (db/all-facts dval)
          canonical (when cv-id
                      (try (solver/solve-cv dval cv-id)
                           (catch :default _ nil)))]
      (case fmt
        (:edn :yaml) (io/export-output
                      fmt (if (= target :cv) (or canonical facts) facts))
        :json-ld (if canonical (io/export-output :json-ld canonical) "{}")
        :bibtex (io/export-output
                 :bibtex (filterv #(= :document (:item/type %)) facts))
        :csl-json (io/export-output
                   :csl-json (filterv #(= :document (:item/type %)) facts))
        :latex (if canonical
                 (:tex (render/render-cv :latex canonical {}))
                 "% No CVConfig available")
        ""))))

(defn- apply-text-to-db
  [db fmt text import-msg]
  (let [res (parse-editor-source fmt text)]
    (update db :editor merge
            {:text text
             :diagnostics (:editor/diagnostics res)
             :errors (:editor/errors res)
             :import-msg import-msg})))

(rf/reg-event-db
 ::set-format
 (fn [db [_ fmt]]
   (let [text (get-in db [:editor :text] "")
         res (parse-editor-source fmt text)]
     (update db :editor merge
             {:format fmt
              :diagnostics (:editor/diagnostics res)
              :errors (:editor/errors res)
              :import-msg nil}))))

(rf/reg-event-db
 ::set-text
 (fn [db [_ text]]
   (apply-text-to-db db (get-in db [:editor :format] :edn) text nil)))

(rf/reg-event-db
 ::load-starter-example
 (fn [db _]
   (let [fmt (get-in db [:editor :format] :edn)
         ex (guide/example-payload fmt)]
     (apply-text-to-db db fmt ex "Loaded starter example"))))

(defn- persistence-fx-for-tx
  [ds-db tx-data now-ms]
  (into []
        (keep (fn [item]
                (when (and (map? item) (:item/uuid item))
                  (if (:cv/id item)
                    [:worker/send
                     {:worker/op :persistence/upsert-cv-config
                      :worker/payload (fx-ds/cv-config->persistence-payload
                                       ds-db item now-ms)}]
                    [:worker/send
                     {:worker/op :persistence/upsert-fact
                      :worker/payload (fx-ds/fact->persistence-payload
                                       ds-db item (ag/fact-kind item) now-ms)}]))))
        tx-data))

(rf/reg-event-fx
 ::apply-import
 [(rf/inject-cofx :ds/db)
  (rf/inject-cofx :now-ms)]
 (fn [{:keys [db now-ms] ds-db :ds/db} _]
   (let [fmt (get-in db [:editor :format] :edn)
         text (get-in db [:editor :text] "")
         res (parse-editor-source fmt text)]
     (if (:editor/ok? res)
       (let [tx-data (parsed->tx-data (:editor/data res))
             persist-fx (when (fx-ds/persistence-ready? db)
                          (persistence-fx-for-tx ds-db tx-data now-ms))]
         (cond-> {:db (assoc-in db [:editor :import-msg]
                                (str "Imported " (count tx-data) " item(s)"))
                  :ds/transact tx-data}
           (seq persist-fx) (assoc :fx persist-fx)))
       {:db (update db :editor merge
                    {:diagnostics (:editor/diagnostics res)
                     :errors (:editor/errors res)
                     :import-msg "Fix validation errors before importing"})}))))

(rf/reg-event-db
 ::set-guide-tab
 (fn [db [_ tab]]
   (assoc-in db [:editor :guide-tab] tab)))

(rf/reg-event-db
 ::set-schema-mode
 (fn [db [_ mode]]
   (assoc-in db [:editor :schema-mode] mode)))

(rf/reg-event-db
 ::set-prompt-format
 (fn [db [_ fmt]]
   (assoc-in db [:editor :prompt-format] fmt)))

(rf/reg-event-db
 ::set-prompt-role
 (fn [db [_ role]]
   (assoc-in db [:editor :prompt-role] role)))

(rf/reg-event-db
 ::set-prompt-notes
 (fn [db [_ notes]]
   (assoc-in db [:editor :prompt-notes] notes)))

(rf/reg-event-db
 ::set-copy-msg
 (fn [db [_ msg]]
   (assoc-in db [:editor :copy-msg] msg)))

(rf/reg-event-fx
 ::copy-text
 (fn [_ [_ text label]]
   {:browser/copy-clipboard
    {:text text
     :on-done [::set-copy-msg (str "Copied " label)]
     :on-error [::set-copy-msg (str "Copy failed for " label)]}}))

(rf/reg-event-fx
 ::download-file
 (fn [_ [_ filename mime-type content]]
   {:io/download-file {:io/content content
                       :io/filename filename
                       :io/mime-type mime-type}}))

(rf/reg-sub ::format (fn [db _] (get-in db [:editor :format] :edn)))
(rf/reg-sub ::text (fn [db _] (get-in db [:editor :text] "")))
(rf/reg-sub ::diagnostics (fn [db _] (get-in db [:editor :diagnostics] [])))
(rf/reg-sub ::errors (fn [db _] (get-in db [:editor :errors])))
(rf/reg-sub ::import-msg (fn [db _] (get-in db [:editor :import-msg])))
(rf/reg-sub ::guide-tab (fn [db _] (get-in db [:editor :guide-tab] :guide)))
(rf/reg-sub ::schema-mode
            (fn [db _] (get-in db [:editor :schema-mode] :json-schema)))
(rf/reg-sub ::prompt-format
            (fn [db _] (get-in db [:editor :prompt-format] :json-ld)))
(rf/reg-sub ::prompt-role (fn [db _] (get-in db [:editor :prompt-role] "")))
(rf/reg-sub ::prompt-notes (fn [db _] (get-in db [:editor :prompt-notes] "")))
(rf/reg-sub ::copy-msg (fn [db _] (get-in db [:editor :copy-msg])))

(rf/reg-sub
 ::llm-prompt
 :<- [::prompt-format]
 :<- [::prompt-role]
 :<- [::prompt-notes]
 (fn [[fmt role notes] _]
   (guide/build-llm-cv-prompt {:prompt/target-format fmt
                               :prompt/role-focus role
                               :prompt/extra-notes notes})))

(rf/reg-sub
 ::active-cv-id
 (fn [db _]
   (get-in db [:solver :active-cv-id])))

(rf/reg-sub
 ::serialized-source
 :<- [::fx-ds/db]
 :<- [::format]
 :<- [::active-cv-id]
 (fn [[dval fmt active-id] [_ target]]
   (let [cv-id (or active-id
                   (when dval (:cv/id (first (db/list-cv-configs dval)))))]
     (serialize-archive-source dval fmt target cv-id))))

(defn- source-load-buttons
  [archive-src cv-src]
  [:div {:class "flex flex-wrap gap-2"}
   [common/button
    {:size :sm
     :on-click #(rf/dispatch [::set-text (or archive-src "")])}
    "Load Archive"]
   [common/button
    {:size :sm
     :on-click #(rf/dispatch [::set-text (or cv-src "")])}
    "Load Active CV"]])

(defn- format-selector-bar
  [active-fmt archive-src cv-src]
  [:div {:class (t/cls "flex flex-wrap items-center justify-between gap-2"
                       "pb-3 border-b" t/border-subtle)}
   [:div {:class "flex flex-wrap gap-1.5"}
    (for [{:fmt/keys [key label]} editor-formats]
      ^{:key key}
      [common/button
       {:size :xs
        :variant (when (= active-fmt key) :primary)
        :on-click #(rf/dispatch [::set-format key])}
       label])]
   [source-load-buttons archive-src cv-src]])

(defn- malli-error-card
  [errors import-msg]
  [common/card {:class "mt-4 rounded-2xl transition-all duration-200"}
   [:div {:class "flex flex-wrap items-center justify-between gap-2 mb-2"}
    [:h3 {:class "text-sm font-semibold"} "Validation & Import Status"]
    (when import-msg
      [common/badge {} import-msg])]
   (if errors
     [common/pre-block {:content (pr-str errors)}]
     [:p {:class (t/cls "text-xs" t/text-muted)}
      "No Malli validation errors."])])

(defn- editor-body
  [fmt text diags]
  [:div {:class "mt-4"}
   [editor-comp/editor-panel
    {:editor/format fmt
     :editor/formats editor-formats
     :editor/text text
     :editor/diagnostics diags
     :editor/read-only? (not (:fmt/importable? (io/format-meta fmt)))
     :editor/on-format-change #(rf/dispatch [::set-format %])
     :editor/on-change #(rf/dispatch [::set-text %])
     :editor/on-apply #(rf/dispatch [::apply-import])
     :editor/apply-label "Import to Archive"}]])

(defn- editor-left-pane
  [fmt text diags errors import-msg archive-src cv-src]
  [:div {:class "p-4 lg:p-6 min-w-0"}
   [layout/header {}
    [:h2 {:class "text-xl font-bold"} "Code Editor & I/O"]
    [:p {:class (t/cls "text-sm mt-1" t/text-muted)}
     "Edit EDN, YAML, JSON-LD, BibTeX, or CSL-JSON with live checks."]]
   [format-selector-bar fmt archive-src cv-src]
   [editor-body fmt text diags]
   [malli-error-card errors import-msg]])

(defn- editor-right-pane
  [fmt]
  (let [active-tab @(rf/subscribe [::guide-tab])
        copy-msg @(rf/subscribe [::copy-msg])
        schema-mode @(rf/subscribe [::schema-mode])
        prompt-format @(rf/subscribe [::prompt-format])
        prompt-role @(rf/subscribe [::prompt-role])
        prompt-notes @(rf/subscribe [::prompt-notes])
        llm-prompt @(rf/subscribe [::llm-prompt])]
    [:div {:class "p-4 lg:p-6 min-w-0"}
     [helpers/helper-workspace-panel
      {:fmt fmt
       :active-tab active-tab
       :copy-msg copy-msg
       :schema-mode schema-mode
       :prompt-format prompt-format
       :prompt-role prompt-role
       :prompt-notes prompt-notes
       :llm-prompt llm-prompt}
      {:on-load-example #(rf/dispatch [::load-starter-example])
       :on-copy-text #(rf/dispatch [::copy-text %1 %2])
       :on-download #(rf/dispatch [::download-file %1 %2 %3])
       :on-set-schema-mode #(rf/dispatch [::set-schema-mode %])
       :on-set-prompt-format #(rf/dispatch [::set-prompt-format %])
       :on-set-guide-tab #(rf/dispatch [::set-guide-tab %])
       :on-set-prompt-role #(rf/dispatch [::set-prompt-role %])
       :on-set-prompt-notes #(rf/dispatch [::set-prompt-notes %])}]]))

(defn view
  "Code Editor and multi-format I/O view."
  []
  (let [fmt @(rf/subscribe [::format])
        text @(rf/subscribe [::text])
        diags @(rf/subscribe [::diagnostics])
        errors @(rf/subscribe [::errors])
        import-msg @(rf/subscribe [::import-msg])
        archive-src @(rf/subscribe [::serialized-source :archive])
        cv-src @(rf/subscribe [::serialized-source :cv])]
    [layout/split-view {:ratio :2-1
                        :left-label "Code Editor"
                        :right-label "Guide, Schema & Prompt"}
     [editor-left-pane fmt text diags errors import-msg archive-src cv-src]
     [editor-right-pane fmt]]))
