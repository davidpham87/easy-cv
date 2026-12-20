(ns easy-cv.ui.views.editor
  "Code Editor and multi-format I/O view with isolated [:editor] slice."
  (:require [clojure.string :as str]
            [easy-cv.core.db :as db]
            [easy-cv.core.drive :as drive]
            [easy-cv.core.importer-guide :as guide]
            [easy-cv.core.io :as io]
            [easy-cv.core.render :as render]
            [easy-cv.core.solver :as solver]
            [easy-cv.fx.datascript :as fx-ds]
            [easy-cv.fx.google-drive :as fx-drive]
            [easy-cv.ui.components.code-colors :as code-colors]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.editor :as editor-comp]
            [easy-cv.ui.components.google-drive :as drive-ui]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.editor-helpers :as helpers]
            [re-frame.core :as rf]))

(def editor-formats
  "Supported editor formats including CSL-JSON and LaTeX preview."
  [{:fmt/key :edn :fmt/label "EDN"}
   {:fmt/key :yaml :fmt/label "YAML"}
   {:fmt/key :json-ld :fmt/label "JSON-LD"}
   {:fmt/key :bibtex :fmt/label "BibTeX"}
   {:fmt/key :csl-json :fmt/label "CSL-JSON"}
   {:fmt/key :latex :fmt/label "LaTeX"}])

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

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
  (cond
    (str/blank? text)
    {:editor/ok? false
     :editor/diagnostics [{:diag/severity :warning
                           :diag/message "Editor buffer is empty"}]}
    (= fmt :latex)
    {:editor/ok? false
     :editor/diagnostics [{:diag/severity :warning
                           :diag/message "LaTeX is export-only"}]}
    :else (parse-via-io fmt text)))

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
    (let [facts (vec (db/all-facts dval))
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

(rf/reg-fx
 :editor/copy-clipboard
 (fn [{:keys [text on-done on-error]}]
   (let [clip (when (exists? js/navigator) (.-clipboard js/navigator))]
     (if (and clip (fn? (.-writeText clip)))
       (-> (.writeText clip (or text ""))
           (.then #(when on-done (rf/dispatch on-done)))
           (.catch (fn [_]
                     (when on-error (rf/dispatch on-error)))))
       (when on-error (rf/dispatch on-error))))))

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

(rf/reg-event-fx
 ::apply-import
 (fn [{:keys [db]} _]
   (let [fmt (get-in db [:editor :format] :edn)
         text (get-in db [:editor :text] "")
         res (parse-editor-source fmt text)]
     (if (:editor/ok? res)
       (let [tx-data (parsed->tx-data (:editor/data res))]
         {:db (assoc-in db [:editor :import-msg]
                        (str "Imported " (count tx-data) " item(s)"))
          :ds/transact tx-data})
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
   {:editor/copy-clipboard
    {:text text
     :on-done [::set-copy-msg (str "Copied " label)]
     :on-error [::set-copy-msg (str "Could not copy " label " to clipboard")]}}))

(rf/reg-event-fx
 ::download-file
 (fn [_ [_ filename mime-type content]]
   {:io/download-file {:io/content content
                       :io/filename filename
                       :io/mime-type mime-type}}))

(def ^:private default-drive-state
  {:client-id "" :status nil :error? false :busy? false
   :connected? false :file nil})

(defn- iso-now []
  (.toISOString (js/Date.)))

(defn- set-drive-state
  [db state]
  (update-in db [:editor :drive] merge state))

(defn- drive-error-db
  [db message]
  (set-drive-state db {:busy? false :error? true :status message}))

(rf/reg-cofx ::ds-db (fn [cofx _] (assoc cofx :ds-db @fx-ds/conn)))

(defn- save-drive-fx
  [db facts label]
  (let [client-id (get-in db [:editor :drive :client-id])
        file-id (get-in db [:editor :drive :file :id])
        fact-count (count facts)]
    (cond
      (str/blank? client-id)
      {:db (drive-error-db db "Enter a Web OAuth client ID first")}

      (zero? fact-count)
      {:db (drive-error-db db "There are no importable facts to save")}

      :else
      (try
        (let [content (drive/encode-archive facts (iso-now))]
          {:db (set-drive-state
                db {:busy? true :error? false
                    :status (str "Saving " fact-count " " label "…")})
           :google-drive/save
           {:client-id client-id
            :content content
            :name drive/file-name
            :file-id file-id
            :on-success [::drive-saved fact-count label]
            :on-error [::drive-failed]}})
        (catch :default e
          {:db (drive-error-db db (fx-drive/error-message e))})))))

(rf/reg-event-fx
 ::set-drive-client-id
 (fn [db [_ client-id]]
   {:db (set-drive-state db {:client-id client-id :connected? false
                             :file nil :status nil :error? false})
    :google-drive/disconnect {}}))

(rf/reg-event-fx
 ::connect-drive
 (fn [{:keys [db]} _]
   (let [client-id (get-in db [:editor :drive :client-id])]
     (if (str/blank? client-id)
       {:db (drive-error-db db "Enter a Web OAuth client ID first")}
       {:db (set-drive-state db {:busy? true :error? false
                                 :status "Connecting to Google…"})
        :google-drive/connect {:client-id client-id
                               :on-success [::drive-connected]
                               :on-error [::drive-failed]}}))))

(rf/reg-event-db
 ::drive-connected
 (fn [db _]
   (set-drive-state db {:busy? false :connected? true :error? false
                        :status "Connected to Google Drive."})))

(rf/reg-event-db
 ::drive-restored
 (fn [db [_ {:keys [ok? client-id message]}]]
   (if ok?
     (set-drive-state db {:client-id (or client-id
                                          (get-in db [:editor :drive :client-id]))
                          :busy? false :connected? true :error? false
                          :status "Connected to Google Drive. Choose Save or Load to continue."})
     (-> db
         (set-drive-state {:client-id (or client-id
                                          (get-in db [:editor :drive :client-id]))
                           :busy? false :connected? false})
         (drive-error-db (str "Google Drive: " message))))))

(rf/reg-event-db
 ::drive-failed
 (fn [db [_ {:keys [message status]}]]
   (cond-> (drive-error-db db (str "Google Drive: " message))
     (contains? #{401 403} status)
     (set-drive-state {:connected? false}))))

(rf/reg-event-fx
 ::disconnect-drive
 (fn [db _]
   {:db (set-drive-state db {:busy? false :connected? false :error? false
                             :status "Disconnected from Google Drive." :file nil})
    :google-drive/disconnect {}}))

(rf/reg-event-fx
 ::save-parsed-data
 (fn [{:keys [db]} _]
   (let [fmt (get-in db [:editor :format] :edn)
         text (get-in db [:editor :text] "")
         res (parse-editor-source fmt text)]
     (if (:editor/ok? res)
       (save-drive-fx db (parsed->tx-data (:editor/data res)) "parsed facts")
       {:db (drive-error-db db "Fix editor validation errors before saving")}))))

(rf/reg-event-fx
 ::save-archive
 [(rf/inject-cofx ::ds-db)]
 (fn [{:keys [db ds-db]} _]
   (save-drive-fx db (db/archive-entities ds-db) "archive facts")))

(rf/reg-event-db
 ::drive-saved
 (fn [db [_ fact-count label file]]
   (set-drive-state db {:busy? false :connected? true :error? false :file file
                        :status (str "Saved " fact-count " " label " to "
                                     drive/file-name ".")})))

(rf/reg-event-fx
 ::load-drive
 (fn [{:keys [db]} _]
   (let [client-id (get-in db [:editor :drive :client-id])]
     (if (str/blank? client-id)
       {:db (drive-error-db db "Enter a Web OAuth client ID first")}
       {:db (set-drive-state db {:busy? true :error? false
                                 :status "Loading Easy CV data from Drive…"})
        :google-drive/load {:client-id client-id
                            :name drive/file-name
                            :on-success [::drive-loaded]
                            :on-error [::drive-failed]}}))))

(rf/reg-event-db
 ::drive-loaded
 (fn [db [_ {:keys [content file]}]]
   (let [res (drive/decode-archive content)]
     (if (:ok? res)
       (let [facts (:facts res)
             text (pr-str facts)
             parsed (parse-editor-source :edn text)]
         (-> db
             (update :editor merge
                     {:format :edn
                      :text text
                      :diagnostics (:editor/diagnostics parsed)
                      :errors (:editor/errors parsed)
                      :import-msg (str "Loaded " (count facts)
                                       " fact(s); review and choose Import to Archive")})
             (set-drive-state {:busy? false :connected? true :error? false
                               :file file
                               :status (str "Loaded " (count facts)
                                            " facts into the editor.")})))
       (-> db
           (set-drive-state {:file file})
           (drive-error-db (str "Could not load Drive data: "
                                (str/join "; " (:errors res)))))))))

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
(rf/reg-sub ::drive-state
            (fn [db _]
              (merge default-drive-state (get-in db [:editor :drive]))))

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
  [:div {:class "cv-toolbar"}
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
  [:div {:class (cls "cv-header-row pb-3 border-b" t/border-subtle)}
   [:div {:class "cv-chip-row"}
    (for [{:fmt/keys [key label]} editor-formats]
      ^{:key key}
      [common/button
       {:size :xs
        :aria-pressed (= active-fmt key)
        :variant (when (= active-fmt key) :primary)
        :on-click #(rf/dispatch [::set-format key])}
       label])]
   [source-load-buttons archive-src cv-src]])

(defn- malli-error-card
  [errors import-msg]
  [common/card {:class "mt-4 rounded-2xl transition-all duration-200"}
   [:div {:class "cv-header-row mb-2"}
    [:h3 {:class "text-sm font-semibold"} "Validation & Import Status"]
    [:div {:role "status" :aria-live "polite"}
     (when import-msg
       [common/badge {} import-msg])]]
   (if errors
     [code-colors/code-editor-box
      {:format :edn :value (pr-str errors) :read-only? true
       :testid "editor-errors-viewer" :expanded? true
       :min-h-cls "min-h-20"}]
     [:p {:class (cls "text-xs" t/text-muted)}
      "No Malli validation errors."])])

(defn- editor-body
  [fmt text diags]
  [:div {:class "mt-4"}
   [editor-comp/editor-panel
    {:editor/format fmt
     :editor/text text
     :editor/diagnostics diags
     :editor/read-only? (= fmt :latex)
     :editor/on-format-change #(rf/dispatch [::set-format %])
     :editor/on-change #(rf/dispatch [::set-text %])
     :editor/on-apply #(rf/dispatch [::apply-import])
     :editor/apply-label "Import to Archive"}]])

(defn- drive-panel
  []
  (let [{:keys [client-id status error? busy? connected? file]}
        @(rf/subscribe [::drive-state])]
    [drive-ui/card
     {:client-id client-id
      :status status
      :error? error?
      :busy? busy?
      :connected? connected?
      :file file
      :on-client-id-change #(rf/dispatch [::set-drive-client-id %])
      :on-connect #(rf/dispatch [::connect-drive])
      :on-save-parsed #(rf/dispatch [::save-parsed-data])
      :on-save-archive #(rf/dispatch [::save-archive])
      :on-load #(rf/dispatch [::load-drive])
      :on-disconnect #(rf/dispatch [::disconnect-drive])}]))

(defn- editor-left-pane
  [fmt text diags errors import-msg archive-src cv-src]
  [:div {:class "cv-page"}
   [layout/header {}
    [:h2 {:class "text-xl font-bold"} "Code Editor & I/O"]
    [:p {:class (cls "text-sm mt-1" t/text-muted)}
     "Edit EDN, YAML, JSON-LD, BibTeX, or CSL-JSON with live checks."]]
   [format-selector-bar fmt archive-src cv-src]
   [editor-body fmt text diags]
   [malli-error-card errors import-msg]
   [drive-panel]])

(defn- editor-right-pane
  [fmt]
  [:div {:class "cv-page"}
   [helpers/helper-workspace-panel fmt]])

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
