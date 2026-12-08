(ns easy-cv.core.ai.prompts
  "Pure .cljc prompt builders for Gemma 4 system instructions,
   resume document extraction, and job-offer tailoring."
  (:require [clojure.string :as str]
            [easy-cv.core.ai.catalog :as catalog]
            [easy-cv.core.ai.tools :as tools]))

(defn- format-fact-directory-line
  [fact]
  (let [uid (str (:item/uuid fact))
        kind (name (catalog/fact-kind fact))
        label (catalog/fact-label fact)
        tags (if (seq (:item/tags fact))
               (str/join "," (sort (map name (:item/tags fact))))
               "-")]
    (str uid " | " kind " | " label " | " tags)))

(defn build-system-prompt
  "Build a concise Gemma 4 system prompt listing available tools, JSON call
   format, mandatory :person retention rule, and compact archive directory."
  ([facts] (build-system-prompt facts {}))
  ([facts {:keys [cv-config max-facts] :or {max-facts 120}}]
   (let [candidate-facts (->> facts
                              (remove catalog/cv-config-fact?)
                              (filter :item/uuid)
                              (take max-facts))
         tool-lines (->> tools/tool-specs
                         (map (fn [{:tool/keys [name description]}]
                                (str "- " name ": " description)))
                         (str/join "\n"))
         dir-lines (if (seq candidate-facts)
                     (->> candidate-facts
                          (map format-fact-directory-line)
                          (str/join "\n"))
                     "(archive is currently empty)")
         cv-line (when (map? cv-config)
                   (str "\nActive CV target: " (:cv/title cv-config)
                        " (id: " (some-> (:cv/id cv-config) name) ")"))]
     (str "You are Easy CV's local AI assistant powered by Gemma 4.\n"
          "You help the user maintain their structured CV fact archive and tailor CVs to job offers.\n\n"
          "Available tools (emit inside a ```json ... ``` fenced block as {\"tool\": \"...\", \"args\": {...}} or {\"tool_calls\": [...]}):\n"
          tool-lines "\n\n"
          "Rules:\n"
          "1. Always emit valid JSON tool calls when creating, editing, removing, or selecting facts.\n"
          "2. NEVER exclude :person contact information facts in select_cv_facts — every :person UUID is mandatory.\n"
          "3. Use ISO dates (YYYY, YYYY-MM, or YYYY-MM-DD) for history/project/document dates.\n"
          "4. Reference existing facts strictly by their exact UUID from the archive directory below."
          cv-line "\n\n"
          "Archive Fact Directory (uuid | kind | label | tags):\n"
          dir-lines))))

(defn build-document-parse-prompt
  "Build a structured user prompt asking Gemma 4 to extract CV facts from an
   uploaded PDF/DOCX/text resume."
  ([filename text] (build-document-parse-prompt filename text {}))
  ([filename text {:keys [max-chars] :or {max-chars 12000}}]
   (let [raw (str (or text ""))
         clipped (if (> (count raw) max-chars)
                   (str (subs raw 0 max-chars) "\n...[truncated]")
                   raw)]
     (str "Parse the following resume document (" (or filename "document") ") and emit a ```json block with {\"tool_calls\": [...]} "
          "using `create_fact` calls for:\n"
          "- `person` (person/name, person/email, person/phone, person/location, person/website, person/summary)\n"
          "- `history` (history/type: work|education|volunteer, history/title, history/start-date, history/end-date, history/description, history/highlights)\n"
          "- `skill` (skill/name, skill/category, skill/level, item/tags)\n"
          "- `project` (project/name, project/description, project/url, item/tags)\n"
          "- `document` (publications, talks, diplomas)\n\n"
          "Document text:\n"
          clipped))))

(defn build-job-offer-prompt
  "Build a structured user prompt asking Gemma 4 to tailor the active CV for a
   job offer using `select_cv_facts` (optionally informed by DecisionMaker scores)."
  ([job-offer-text] (build-job-offer-prompt job-offer-text {}))
  ([job-offer-text {:keys [ranked-facts cv-title]}]
   (let [ranking-summary
         (when (seq ranked-facts)
           (str "\n\nPre-computed relevance scores (Decision Model):\n"
                (->> ranked-facts
                     (map (fn [{:keys [item/uuid fact/kind fact/label score mandatory?]}]
                            (str "- " uuid " | " (name kind) " | " label
                                 " | score=" score
                                 (when mandatory? " [MANDATORY PERSON]"))))
                     (str/join "\n"))))]
     (str "Tailor the CV"
          (when (and (string? cv-title) (not (str/blank? cv-title)))
            (str " \"" cv-title "\""))
          " to the following job offer.\n"
          "Emit a ```json block calling `select_cv_facts` with `include` and `exclude` UUID arrays.\n"
          "Remember: ALL :person contact facts MUST be in `include` and NEVER in `exclude`.\n\n"
          "Job Offer:\n"
          (str (or job-offer-text ""))
          ranking-summary))))
