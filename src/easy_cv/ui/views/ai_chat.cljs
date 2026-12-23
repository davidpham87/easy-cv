(ns easy-cv.ui.views.ai-chat
  "Gemini-inspired MD3 AI Studio chat, document extraction, and job-tailoring view."
  (:require [cljs-components.ui.text-input :as cc-in]
            [clojure.string :as str]
            [easy-cv.core.ai-assistant :as ai]
            [easy-cv.fx.router :as fx-router]
            [easy-cv.ui.components.common :as common]
            [easy-cv.ui.components.cv-blocks :as cv-blocks]
            [easy-cv.ui.components.layout :as layout]
            [easy-cv.ui.theme :as t]
            [easy-cv.ui.views.ai-chat-events :as ev]
            [re-frame.core :as rf]))

;; ---------------------------------------------------------------------------
;; Formatting & Style Helpers
;; ---------------------------------------------------------------------------

(defn- cls
  [& parts]
  (str/join " " (remove str/blank? parts)))

(def ^:private llm-display-labels
  {:gemma-4-e2b "Gemma 4 E2B (WebGPU)"
   :gemma-4-e4b "Gemma 4 E4B (WebGPU)"
   :smollm2-360m "SmolLM2 360M (Mobile-Safe)"
   :smollm2-135m "SmolLM2 135M (Ultra-Light Mobile)"
   :chrome-builtin "Chrome Built-in AI (Gemini Nano)"})

(defn- ios-device?
  []
  (when (exists? js/navigator)
    (let [ua (or (.-userAgent js/navigator) "")
          platform (or (.-platform js/navigator) "")
          touch (or (.-maxTouchPoints js/navigator) 0)]
      (boolean
       (or (re-find #"(?i)iPhone|iPad|iPod" ua)
           (and (= platform "MacIntel") (> touch 1)))))))

(def ^:private starter-prompts
  ["Extract facts from pasted text"
   "Tailor CV to job offer"
   "List & clean up my skills"])

(defn- format-pct
  [x]
  (if (number? x)
    (str (js/Math.round (* 100 (double x))) "%")
    "—"))

(defn- format-progress-pct
  [p]
  (when (number? p)
    (let [n (if (<= p 1.0) (* 100.0 p) (double p))]
      (js/Math.max 0 (js/Math.min 100 (js/Math.round n))))))

(defn- format-mb-label
  [mb]
  (when (and (number? mb) (pos? mb))
    (if (>= mb 10.0)
      (str (js/Math.round mb) " MB")
      (str mb " MB"))))

(defn- cached-badge-text
  [{:keys [mb]}]
  (if-let [size-str (format-mb-label mb)]
    (str "Cached locally (" size-str ")")
    "Cached locally"))

(defn- cached-decision-info
  [model-cache]
  (let [models (:models model-cache)]
    (some (fn [{:model/keys [id]}]
            (let [entry (get models id)]
              (when (:cached? entry) entry)))
          (ai/decision-models))))

(defn- status-badge-cls
  [status]
  (case status
    :ready "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"
    :loading "!border-blue-500/40 !text-blue-600 dark:!text-blue-400"
    :error "!border-red-500/40 !text-red-600 dark:!text-red-400"
    ""))

(defn- initializing-phase?
  [{:keys [phase status]}]
  (or (= "initializing" phase) (= "initializing" status)))

(defn- llm-status-label
  [status device progress cached?]
  (case status
    :loading (cond
               (initializing-phase? progress) "Initializing runtime..."
               (= "fallback" (:phase progress)) "Switching backend..."
               :else "Downloading...")
    :ready (cond
             (= device "chrome-builtin") "Ready (Chrome AI)"
             cached? (str "Ready (Cached · " (str/upper-case (or device "WebGPU")) ")")
             :else (str "Ready (" (str/upper-case (or device "WebGPU")) ")"))
    :error "Error"
    "Idle"))

(defn- chrome-availability-info
  [availability]
  (case availability
    "available"
    {:badge "Ready"
     :cls "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"
     :hint "Gemini Nano is ready in Chrome — click Load to start instantly without downloading ONNX weights."}
    "downloadable"
    {:badge "Ready to download via Chrome"
     :cls "!border-blue-500/40 !text-blue-600 dark:!text-blue-400"
     :hint "Chrome supports Built-in AI and will download Gemini Nano when you click Load."}
    "downloading"
    {:badge "Downloading via Chrome"
     :cls "!border-blue-500/40 !text-blue-600 dark:!text-blue-400"
     :hint "Chrome is downloading Gemini Nano in the background."}
    "unavailable"
    {:badge "Not available in this browser"
     :cls "!border-amber-500/40 !text-amber-600 dark:!text-amber-400"
     :hint "Requires desktop Chrome 138+/148+ with Gemini Nano Prompt API enabled. Choose Gemma 4 or SmolLM2 instead."}
    {:badge "Checking..."
     :cls ""
     :hint "Probing window.LanguageModel availability in this browser..."}))

(defn- chrome-builtin-hint
  [selected-llm-id availability]
  (when (= selected-llm-id :chrome-builtin)
    (let [{:keys [badge hint] badge-cls :cls} (chrome-availability-info availability)]
      [:div {:data-testid "ai-chrome-builtin-hint"
             :class (cls "flex flex-wrap items-center gap-2 rounded-xl border px-2.5 py-1.5 text-[11px]"
                         t/md-surface-container-high t/text-secondary t/md-outline-variant)}
       [common/badge {:data-testid "ai-chrome-availability-badge"
                      :class badge-cls}
        badge]
       [:span hint]])))

(defn- llm-load-button-label
  [selected-llm-id llm-status cached?]
  (if (= selected-llm-id :chrome-builtin)
    (case llm-status
      :loading "Loading Chrome AI..."
      :ready "Reload Chrome AI"
      "Load Chrome Built-in AI")
    (case llm-status
      :loading "Loading Model..."
      :ready "Reload Model"
      (if cached? "Load from Cache" "Download & Load"))))

(defn- decision-status-label
  [status engine progress]
  (case status
    :loading (if (initializing-phase? progress)
               "Initializing runtime..."
               "Downloading...")
    :ready (if (= engine "onnx")
             "Ready (ONNX Fallback)"
             "Ready (MediaPipe GPU)")
    :error "Error"
    "Local BM25 Ready"))

;; ---------------------------------------------------------------------------
;; Model & Decision Bar Subcomponents
;; ---------------------------------------------------------------------------

(defn- progress-label
  [{:keys [file status phase]}]
  (cond
    (initializing-phase? {:phase phase :status status})
    "Cached in browser. Initializing runtime..."
    (= "fallback" phase)
    (or file "Switching backend...")
    (not (str/blank? (str file)))
    (str "Downloading " file)
    :else
    (or status "Downloading model...")))

(defn- progress-bar
  [{:keys [progress] :as info}]
  (let [pct (or (format-progress-pct progress) 0)
        init? (initializing-phase? info)
        lbl (progress-label info)]
    [:div {:class "mt-2 space-y-1"}
     [:div {:class (cls "flex items-center justify-between text-[11px]" t/text-muted)}
      [:span {:class "truncate max-w-[75%]"} lbl]
      [:span {:class "font-mono font-semibold"} (if init? "Init..." (str pct "%"))]]
     [:progress (cond-> {:class (cls "w-full h-1.5 rounded-full overflow-hidden"
                                     "accent-[var(--bg-button-primary)]"
                                     t/md-surface-container-high
                                     (when init? "animate-pulse motion-reduce:animate-none"))
                         :max 100
                         :aria-label lbl}
                  (not init?) (assoc :value pct))]]))

(defn- ios-mobile-hint
  [selected-llm-id]
  (when (ios-device?)
    [:div {:data-testid "ai-ios-hint"
           :class (cls "flex flex-wrap items-center justify-between gap-2 rounded-xl border px-2.5 py-1.5 text-[11px]"
                       t/md-secondary-container t/md-on-secondary-container t/md-outline-variant)}
     [:span
      "iOS Safari limits tab RAM (~1.5–2 GB). Use "
      [:strong "SmolLM2 135M (~137 MB)"]
      " or "
      [:strong "SmolLM2 360M"]
      " instead of 3–5 GB Gemma 4 E2B/E4B."]
     (when-not (#{:smollm2-135m :smollm2-360m} selected-llm-id)
       [common/button
        {:size :xs
         :variant :tonal
         :on-click #(rf/dispatch [::ev/set-selected-llm :smollm2-135m])}
        "Use SmolLM2 135M"])]))

(defn- cache-ready-hint
  [selected-llm-id llm-status llm-cache-info]
  (when (and (:cached? llm-cache-info)
             (= llm-status :idle)
             (not= selected-llm-id :chrome-builtin))
    (let [size-str (format-mb-label (:mb llm-cache-info))]
      [:div {:data-testid "ai-cache-ready-hint"
             :class (cls "flex flex-wrap items-center gap-2 rounded-xl border px-2.5 py-1.5 text-[11px]"
                         t/md-surface-container-high t/text-secondary t/md-outline-variant)}
       [:span
        (str "Model files are already cached in your browser"
             (when size-str (str " (" size-str ")"))
             " — click Load from Cache to initialize without re-downloading.")]])))

(defn- llm-cache-controls
  [selected-llm-id llm-status llm-cache-info model-cache]
  (let [cached? (boolean (:cached? llm-cache-info))
        has-any-cache? (or cached?
                           (:partial? llm-cache-info)
                           (pos? (or (:total-bytes model-cache) 0)))
        clear-target (if (or cached? (:partial? llm-cache-info))
                       selected-llm-id
                       :all)]
    [:<>
     (when (and cached? (not= selected-llm-id :chrome-builtin))
       [common/badge {:data-testid "ai-llm-cache-badge"
                      :class "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"}
        (cached-badge-text llm-cache-info)])
     (when (and has-any-cache? (not= llm-status :loading))
       [common/button
        {:data-testid "ai-clear-cache-btn"
         :size :xs
         :variant :default
         :on-click #(rf/dispatch [::ev/clear-model-cache clear-target])}
        "Clear Cache"])]))

(defn- llm-controls-row
  [{:keys [selected-llm-id llm-status llm-device llm-progress llm-error
           chrome-llm-availability model-cache]}]
  (let [llm-cache-info (get-in model-cache [:models selected-llm-id])
        cached? (boolean (:cached? llm-cache-info))]
    [:div {:class "space-y-2"}
     [:div {:class "flex flex-wrap items-center gap-2"}
      [common/select
       {:data-testid "ai-llm-select"
        :aria-label "Select Local LLM Model"
        :class "text-xs !py-1.5 !px-2.5 font-medium"
        :value (name (or selected-llm-id ai/default-llm-id))
        :on-change-event [::ev/set-selected-llm]}
       (for [{:model/keys [id name]} (ai/llm-models)]
         ^{:key (clojure.core/name id)}
         [:option {:value (clojure.core/name id)}
          (get llm-display-labels id name)])]
      [common/button
       {:data-testid "ai-load-llm-btn"
        :size :xs
        :variant (if (= llm-status :ready) :tonal :primary)
        :disabled (= llm-status :loading)
        :on-click #(rf/dispatch [::ev/load-llm])}
       (llm-load-button-label selected-llm-id llm-status cached?)]
      [common/badge {:data-testid "ai-llm-status"
                     :class (status-badge-cls llm-status)}
       (llm-status-label llm-status llm-device llm-progress cached?)]
      [llm-cache-controls selected-llm-id llm-status llm-cache-info model-cache]]
     [chrome-builtin-hint selected-llm-id chrome-llm-availability]
     [cache-ready-hint selected-llm-id llm-status llm-cache-info]
     (when (= llm-status :loading)
       [progress-bar llm-progress])
     (when llm-error
       [:div {:role "alert" :class (cls "text-xs" t/text-danger)} llm-error])]))

(defn- decision-controls-row
  [{:keys [decision-status decision-engine decision-progress decision-error model-cache]}]
  (let [dec-cache (cached-decision-info model-cache)
        dec-cached? (boolean (:cached? dec-cache))]
    [:div {:class "space-y-2 pt-1 border-t border-dashed border-[var(--md-outline-variant)]"}
     [:div {:class "flex flex-wrap items-center gap-2"}
      [common/button
       {:data-testid "ai-load-decision-btn"
        :size :xs
        :variant (if (= decision-status :ready) :tonal :default)
        :disabled (= decision-status :loading)
        :on-click #(rf/dispatch [::ev/load-decision-model])}
       (case decision-status
         :loading "Loading Decision Model..."
         :ready "Reload Decision Model"
         (if dec-cached?
           "Load Decision Model from Cache"
           "Load Decision Model (EmbeddingGemma 2)"))]
      [common/badge {:data-testid "ai-decision-status"
                     :class (status-badge-cls decision-status)}
       (decision-status-label decision-status decision-engine decision-progress)]
      (when dec-cached?
        [common/badge {:data-testid "ai-decision-cache-badge"
                       :class "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"}
         (cached-badge-text dec-cache)])
      [:span {:class (cls "text-[11px]" t/text-muted)}
       "Instant local BM25 scoring works immediately before download."]]
     (when (= decision-status :loading)
       [progress-bar decision-progress])
     (when decision-error
       [:div {:role "alert" :class (cls "text-xs" t/text-danger)} decision-error])]))

(defn- model-decision-bar
  [slice]
  [:div {:class (cls "p-3 border-b space-y-2.5 shrink-0"
                     t/md-surface-container t/md-outline-variant)}
   [ios-mobile-hint (:selected-llm-id slice)]
   [llm-controls-row slice]
   [decision-controls-row slice]])

;; ---------------------------------------------------------------------------
;; Document Upload & Job Offer Subcomponents
;; ---------------------------------------------------------------------------

(defn- file-upload-pill
  [{:keys [id label test-id class-extra on-file-event]}]
  (let [input-id (or id test-id)]
    [:label {:for input-id
             :class (cls "inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full"
                         "text-xs font-medium border cursor-pointer m3-interactive"
                         "focus-within:outline focus-within:outline-2 focus-within:outline-offset-2"
                         class-extra t/md-outline-variant)}
     [:span label]
     [:input {:id input-id
              :type "file"
              :data-testid test-id
              :accept ".pdf,.docx,.txt,.md,.json,.edn"
              :class "sr-only"
              :on-change (fn [^js e]
                           (when-let [f (aget (.. e -target -files) 0)]
                             (rf/dispatch [on-file-event f])
                             (set! (.. e -target -value) "")))}]]))

(defn- uploaded-doc-preview
  [uploaded-doc]
  (when uploaded-doc
    (let [txt (or (:text uploaded-doc) "")]
      [:div {:class (cls "rounded-xl border p-2.5 text-xs space-y-1"
                         t/md-surface-container t/md-outline-variant)}
       [:div {:class "flex items-center justify-between gap-2"}
        [:span {:class (cls "font-semibold truncate" t/text-accent)}
         (str "Parsed: " (:filename uploaded-doc) " (" (:char-count uploaded-doc) " chars)")]
        [common/button {:size :xs
                        :on-click #(rf/dispatch [::ev/clear-uploaded-doc])}
         "Dismiss"]]
       [:pre {:class (cls "max-h-20 overflow-y-auto whitespace-pre-wrap font-mono text-[11px]"
                          t/text-secondary)}
        (if (> (count txt) 400) (str (subs txt 0 400) "...") txt)]])))

(defn- job-offer-bar
  [job-offer-text job-scoring?]
  [:div {:class "flex flex-col sm:flex-row gap-2 items-stretch sm:items-end"}
   [:div {:class "flex-1"}
    [:label {:for "ai-job-offer-input" :class "sr-only"}
     "Job description"]
    [common/textarea
     {:id "ai-job-offer-input"
      :name "job-offer"
      :data-testid "ai-job-offer-input"
      :rows 2
      :class "!p-2.5 !text-xs !font-sans !rounded-xl resize-y"
      :placeholder "Paste a job description here (or upload above) to rank facts & tailor your CV..."
      :value job-offer-text
      :on-change-event [::ev/set-job-offer-text]}]]
   [common/button
    {:data-testid "ai-tailor-job-btn"
     :size :sm
     :variant :primary
     :disabled job-scoring?
     :class "shrink-0 whitespace-nowrap"
     :on-click #(rf/dispatch [::ev/tailor-to-job])}
    (if job-scoring? "Scoring..." "Tailor CV to Job")]])

(defn- upload-and-job-strip
  [{:keys [uploaded-doc doc-error job-offer-text job-offer-filename job-scoring?]}]
  [:div {:class (cls "p-3 border-b space-y-2.5 shrink-0"
                     t/bg-page t/md-outline-variant)}
   [:div {:class "flex flex-wrap items-center gap-2"}
    [file-upload-pill {:id "ai-doc-upload-input"
                       :label "Upload Resume / Doc (PDF, DOCX, TXT, MD)"
                       :test-id "ai-doc-upload"
                       :class-extra (cls t/md-secondary-container t/md-on-secondary-container)
                       :on-file-event ::ev/upload-resume-doc}]
    [file-upload-pill {:id "ai-job-upload-input"
                       :label "Upload Job Offer"
                       :test-id "ai-job-upload"
                       :class-extra (cls t/bg-button t/text-button)
                       :on-file-event ::ev/upload-job-doc}]
    (when job-offer-filename
      [common/badge {} (str "Job: " job-offer-filename)])]
   [uploaded-doc-preview uploaded-doc]
   (when doc-error
     [:div {:role "alert" :class (cls "text-xs" t/text-danger)} doc-error])
   [job-offer-bar job-offer-text job-scoring?]])

;; ---------------------------------------------------------------------------
;; Chat Thread & Composer Subcomponents
;; ---------------------------------------------------------------------------

(defn- tool-result-badge
  [{:keys [tool ok?]}]
  (let [[icon label color-cls]
        (if-not ok?
          ["!" "Error" "!text-red-600 !border-red-500/40"]
          (case tool
            :create-fact ["+" "Created" "!text-emerald-600 !border-emerald-500/40"]
            :edit-fact ["✎" "Edited" "!text-blue-600 !border-blue-500/40"]
            :remove-fact ["×" "Removed" "!text-amber-600 !border-amber-500/40"]
            :select-cv-facts ["✓" "Updated CV" "!text-indigo-600 !border-indigo-500/40"]
            ["•" (name (or tool :tool)) ""]))]
    [common/badge {:class (cls "gap-1 shrink-0" color-cls)}
     [:span {:class "font-bold"} icon]
     [:span label]]))

(defn- tool-call-action-cards
  [results]
  (when (seq results)
    [:div {:class "mt-2 space-y-1.5"}
     (for [[idx res] (map-indexed vector results)]
       ^{:key idx}
       [:div {:data-testid "ai-tool-action-card"
              :class (cls "flex items-start gap-2 rounded-xl border px-2.5 py-1.5 text-xs"
                          t/md-surface-container t/md-outline-variant)}
        [tool-result-badge res]
        [:div {:class "min-w-0 flex-1"}
         [:div {:class (cls "font-medium" t/text-primary)} (:summary res)]
         (when (and (not (:ok? res)) (seq (:errors res)))
           [:div {:class (cls "text-[11px] mt-0.5" t/text-danger)}
            (pr-str (:errors res))])]])]))

(defn- chat-bubble
  [{:keys [role text tool-results]}]
  (let [user? (= role :user)
        sys? (= role :system)]
    [:div {:class (cls "flex" (if user? "justify-end" "justify-start"))}
     [:div {:class (cls "max-w-[90%] rounded-2xl px-3.5 py-2.5 text-sm border"
                        (cond
                          user? (cls t/md-secondary-container t/md-on-secondary-container
                                     "border-transparent rounded-br-sm")
                          sys? (cls t/md-surface-container t/text-muted t/md-outline-variant
                                    "text-xs")
                          :else (cls t/bg-card t/text-primary t/md-outline-variant
                                     "rounded-bl-sm")))}
      [:div {:class "whitespace-pre-wrap break-words leading-relaxed"} text]
      [tool-call-action-cards tool-results]]]))

(defn- chat-thread
  [{:keys [messages generating? streaming-text]}]
  [:div {:data-testid "ai-chat-messages"
         :class "flex-1 min-h-0 overflow-y-auto p-3.5 space-y-3"}
   [:div {:role "log"
          :aria-label "Chat messages"
          :aria-live "polite"
          :aria-relevant "additions"
          :class "space-y-3"}
    (if (and (empty? messages) (not generating?))
      [:div {:class (cls "rounded-2xl border p-5 text-center space-y-2 my-4"
                         t/md-surface-container t/md-outline-variant)}
       [:h3 {:class (cls "text-base font-semibold" t/text-accent)}
        "Easy CV Local AI Studio"]
       [:p {:class (cls "text-xs max-w-md mx-auto leading-relaxed" t/text-secondary)}
        "Chat with local Gemma 4 (WebGPU/WASM), upload a PDF/DOCX resume to extract facts, "
        "or paste a job offer to rank and tailor your CV using MediaPipe DecisionMaker / EmbeddingGemma 2. "
        "All contact info (:person) is deterministically locked, and every change persists directly to your archive."]]
      (for [m messages]
        ^{:key (:id m)}
        [chat-bubble m]))]
   (when generating?
     [:div {:class "flex justify-start"}
      [:div {:class (cls "max-w-[90%] rounded-2xl rounded-bl-sm px-3.5 py-2.5 text-sm border"
                         t/bg-card t/text-primary t/md-outline-variant)}
       [:div {:class "flex items-center gap-2 text-xs font-medium mb-1 text-[var(--text-accent)]"}
        [:span {:aria-hidden "true"
                :class "inline-block w-2 h-2 rounded-full bg-current animate-pulse motion-reduce:animate-none"}]
        "Gemma 4 is generating..."]
       [:div {:class "whitespace-pre-wrap break-words leading-relaxed"}
        (if (str/blank? streaming-text) "..." streaming-text)]]])])

(defn- starter-prompt-chips
  []
  [:div {:class "flex flex-wrap gap-1.5"}
   (for [chip starter-prompts]
     ^{:key chip}
     [:button {:type "button"
               :class (cls "px-2.5 py-1 rounded-full text-[11px] font-medium border m3-interactive"
                           t/bg-card t/text-secondary t/md-outline-variant
                           "hover:border-[var(--border-focus)]")
               :on-click #(rf/dispatch [::ev/set-chat-input chip])}
      chip])])

(defn- chat-composer
  [{:keys [chat-input generating?]}]
  [:div {:class (cls "p-3 border-t space-y-2 shrink-0"
                     t/md-surface-container t/md-outline-variant)}
   [starter-prompt-chips]
   [:form {:class "flex gap-2 items-end"
           :on-submit (fn [^js e]
                        (.preventDefault e)
                        (when-not (or generating? (str/blank? chat-input))
                          (rf/dispatch [::ev/send-chat])))}
    [:div {:class "flex-1"}
     [:label {:for "ai-chat-input" :class "sr-only"}
      "Chat message"]
     [common/textarea
      {:id "ai-chat-input"
       :name "chat-input"
       :aria-describedby "ai-chat-input-hint"
       :data-testid "ai-chat-input"
       :rows 2
       :style {:field-sizing "content"}
       :class "!p-2.5 !text-sm !font-sans !rounded-2xl resize-none min-h-[2lh] max-h-[10lh]"
       :placeholder "Ask Gemma 4 to create, edit, remove facts, or paste resume content..."
       :value chat-input
       :on-change-event [::ev/set-chat-input]
       :on-key-down (fn [^js e]
                      (let [ke (cc-in/dom-key-event e)]
                        (when (and (= "Enter" (:key ke))
                                   (or (:meta? ke) (:ctrl? ke))
                                   (not (:is-composing? ke))
                                   (not= 229 (:key-code ke)))
                          (.preventDefault e)
                          (when-not (or generating? (str/blank? chat-input))
                            (rf/dispatch [::ev/send-chat])))))}]
     [:p {:id "ai-chat-input-hint"
          :class (cls "text-[11px] mt-1 px-1" t/text-muted)}
      "Cmd/Ctrl+Enter to send"]]
    (if generating?
      [common/button
       {:data-testid "ai-chat-stop-btn"
        :size :sm
        :variant :danger
        :on-click #(rf/dispatch [::ev/abort-generation])}
       "Stop"]
      [common/button
       {:type "submit"
        :data-testid "ai-chat-send-btn"
        :size :sm
        :variant :primary
        :disabled (str/blank? chat-input)}
       "Send"])]])

(defn- left-chat-pane
  [slice]
  [:div {:class "flex flex-col h-full min-h-0 overflow-hidden"}
   [model-decision-bar slice]
   [upload-and-job-strip slice]
   [chat-thread slice]
   [chat-composer slice]])

;; ---------------------------------------------------------------------------
;; Right Pane: Job Match Table & Live CV Preview
;; ---------------------------------------------------------------------------

(defn- match-status-badge
  [item]
  (cond
    (:mandatory? item)
    [common/badge {:class "!border-indigo-500/40 !text-indigo-600 dark:!text-indigo-400"}
     "Mandatory Contact"]
    (:selected? item)
    [common/badge {:class "!border-emerald-500/40 !text-emerald-600 dark:!text-emerald-400"}
     "Included"]
    :else
    [common/badge {} "Excluded"]))

(defn- job-match-row
  [item]
  [common/tr {}
   [common/td {:class "!whitespace-normal max-w-[220px] font-medium"}
    (:fact/label item)]
   [common/td {}
    [common/badge {} (name (or (:fact/kind item) :fact))]]
   [common/td {:class "font-mono text-xs"}
    (format-pct (:score item))]
   [common/td {:class "font-mono text-xs"}
    (if (number? (:confidence item)) (format-pct (:confidence item)) "—")]
   [common/td {} [match-status-badge item]]
   [common/td {:class "!whitespace-normal text-xs max-w-[180px]"}
    (if (seq (:matched-terms item))
      (str/join ", " (take 6 (:matched-terms item)))
      "—")]])

(defn- job-match-table
  [ranked-facts ranking-engine]
  [:div {:class "p-4 space-y-3"}
   [:div {:class "flex flex-wrap items-center justify-between gap-2"}
    [:div
     [:h4 {:class (cls "text-sm font-semibold" t/text-accent)}
      "Job Match Decision Breakdown"]
     [:p {:class (cls "text-xs" t/text-muted)}
      (str "Engine: " (case ranking-engine
                        :mediapipe "MediaPipe DecisionMaker (EmbeddingGemma 2)"
                        :onnx "EmbeddingGemma 2 ONNX"
                        :bm25-tfidf "Instant Local BM25 / TF-IDF"
                        "Not run yet"))]]
    [common/badge {} (str (count (filter :selected? ranked-facts))
                          " / " (count ranked-facts) " selected")]]
   (if (empty? ranked-facts)
     [:div {:class (cls "rounded-2xl border p-6 text-center text-xs"
                        t/md-surface-container t/text-muted t/md-outline-variant)}
      "Paste or upload a job offer and click \"Tailor CV to Job\" to inspect relevance scores, confidence, and matched terms."]
     [common/table-container {}
      [common/table {}
       [:caption {:class "sr-only"} "Job match decision breakdown"]
       [common/thead {}
        [common/tr {}
         [common/th {:scope "col"} "Fact"]
         [common/th {:scope "col"} "Type"]
         [common/th {:scope "col"} "Score"]
         [common/th {:scope "col"} "Confidence"]
         [common/th {:scope "col"} "Status"]
         [common/th {:scope "col"} "Matched Terms"]]]
       [common/tbody {}
        (for [item ranked-facts]
          ^{:key (str (:item/uuid item))}
          [job-match-row item])]]])])

(defn- right-cv-toolbar
  [right-tab ranked-facts solved-cv fact-count]
  [:div {:class (cls "flex flex-wrap items-center justify-between gap-2 px-4 py-2.5"
                     "border-b shrink-0" t/md-surface-container t/md-outline-variant)}
   [:div {:class "flex items-center gap-2 min-w-0"}
    [:h3 {:class (cls "text-sm font-semibold truncate" t/text-accent)}
     (or (:cv/title solved-cv) "Live Adapted CV")]
    [common/badge {} (str fact-count " facts")]]
   [:div {:class "flex items-center gap-1.5"}
    [:div {:role "tablist"
           :aria-label "CV output views"
           :class "flex items-center gap-1.5"}
     [common/button
      {:role "tab"
       :aria-selected (= right-tab :cv)
       :size :xs
       :variant (if (= right-tab :cv) :tonal :default)
       :on-click #(rf/dispatch [::ev/set-right-tab :cv])}
      "Live CV"]
     [common/button
      {:role "tab"
       :aria-selected (= right-tab :ranking)
       :size :xs
       :variant (if (= right-tab :ranking) :tonal :default)
       :on-click #(rf/dispatch [::ev/set-right-tab :ranking])}
      (str "Job Match" (when (seq ranked-facts) (str " (" (count ranked-facts) ")")))]]
    [:a {:href "#/preview"
         :class (cls "text-xs px-3 py-1 rounded-full font-medium m3-interactive"
                     t/bg-button-primary t/bg-button-primary-hover t/text-button-primary)
         :on-click #(rf/dispatch [::fx-router/navigate :preview])}
     "Preview & Export"]]])

(defn- right-cv-pane
  [{:keys [right-tab ranked-facts ranking-engine]} solved-cv fact-count]
  [:div {:class "flex flex-col h-full min-h-0 overflow-hidden"}
   [right-cv-toolbar right-tab ranked-facts solved-cv fact-count]
   [:div {:class "flex-1 min-h-0 overflow-y-auto"}
    (if (= right-tab :ranking)
      [job-match-table ranked-facts ranking-engine]
      [:div {:class "p-4 space-y-2"}
       [:div {:class (cls "text-[11px] flex items-center justify-between px-1" t/text-muted)}
        [:span "Rendered deterministically by Easy CV's Clojure solver from structured tool-call facts."]
        (when (seq ranked-facts)
          [:button {:type "button"
                    :class (cls "underline font-medium" t/text-accent)
                    :on-click #(rf/dispatch [::ev/set-right-tab :ranking])}
           "View Job Match breakdown"])]
       [:div {:data-testid "ai-live-cv-preview"
              :class "rounded-2xl overflow-hidden"}
        [cv-blocks/cv-preview solved-cv]]])]])

;; ---------------------------------------------------------------------------
;; Root View Component
;; ---------------------------------------------------------------------------

(defn- ai-chat-panel
  []
  (let [slice @(rf/subscribe [::ev/slice])
        solved-cv @(rf/subscribe [::ev/solved-cv])
        fact-count @(rf/subscribe [::ev/fact-count])]
    [layout/split-view
     {:ratio :1-1
      :left-label "AI Chat & Documents"
      :right-label "Live Adapted CV"
      :default-mobile-tab :left}
     [left-chat-pane slice]
     [right-cv-pane slice solved-cv fact-count]]))

(def view
  "AI Assistant Studio split-view panel."
  (layout/create-panel
   {:display-name "AiChatView"
    :init-event [::ev/init]
    :render-fn ai-chat-panel}))
