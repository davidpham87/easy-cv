(ns easy-cv.core.ai.heuristic
  "Pure offline zero-model regex fallback extractor for pasted/uploaded
   resume text when Gemma 4 is not yet downloaded."
  (:require [clojure.string :as str]
            [easy-cv.core.ai.catalog :as catalog]
            [easy-cv.core.schema :as schema]))

(def ^:private date-range-re
  #"((?:19|20)\d{2}(?:-\d{2})?)\s*(?:-|–|—|to)\s*((?:19|20)\d{2}(?:-\d{2})?|[Pp]resent|[Cc]urrent|[Nn]ow)")

(def ^:private edu-re
  #"(b\.?s\.?|b\.?a\.?|m\.?s\.?|m\.?sc\.?|ph\.?d\.?|university|college|institute|bachelor|master|degree)")

(def ^:private skill-header-re
  #"^(?:technical\s+)?skills?\s*[:\-]?\s*(.*)$")

(def ^:private section-break-re
  #"^(?:experience|work|education|projects?|publications?|hobbies|interests|summary)\b")

(def ^:private after-colon-re
  #"^[^:\-]+[:\-]\s*(.+)$")

(defn- extract-email
  [text]
  (second (re-find #"([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})" text)))

(defn- extract-phone
  [text]
  (when-let [m (re-find #"(\+?\d[\d\s().-]{7,18}\d)" text)]
    (str/trim (first m))))

(defn- extract-url
  [text]
  (re-find #"https?://[^\s,)>]+" text))

(defn- extract-name
  [lines]
  (->> lines
       (map str/trim)
       (remove str/blank?)
       (remove #(or (str/includes? % "@")
                    (str/includes? % "http")
                    (re-find #"^\+?\d" %)
                    (re-find #"^(resume|curriculum vitae|cv|summary|experience|skills|education)\b"
                             (str/lower-case %))))
       (filter #(and (>= (count %) 3)
                     (<= (count %) 60)
                     (<= (count (str/split % #"\s+")) 5)))
       first))

(defn- extract-skills
  [lines]
  (loop [remaining lines
         in-skills? false
         found []]
    (if (empty? remaining)
      (->> found
           (map str/trim)
           (remove #(or (str/blank? %) (> (count %) 60)))
           distinct
           vec)
      (let [line (str/trim (first remaining))
            lower (str/lower-case line)]
        (cond
          (str/blank? line)
          (recur (rest remaining) false found)

          (re-find skill-header-re lower)
          (let [match (re-find after-colon-re line)
                after (str/trim (or (second match) ""))
                items (if-not (str/blank? after)
                        (str/split after #"[,;|•·]+")
                        [])]
            (recur (rest remaining) true (into found items)))

          (and in-skills? (re-find section-break-re lower))
          (recur (rest remaining) false found)

          in-skills?
          (let [cleaned (str/replace line #"^[\-\*•·]\s*" "")
                parts (str/split cleaned #"[,;|•·]+")]
            (recur (rest remaining) true (into found parts)))

          :else
          (recur (rest remaining) false found))))))

(defn- parse-history-line
  [line]
  (when-let [m (re-find date-range-re line)]
    (let [start-d (nth m 1)
          raw-end (str/lower-case (nth m 2))
          end-d (when-not (#{"present" "current" "now"} raw-end) raw-end)
          title (-> line
                    (str/replace date-range-re "")
                    (str/replace #"[\(\)\[\]|–—\-]+$" "")
                    (str/replace #"^[\-\*•·\s]+" "")
                    str/trim)
          clean-title (if (str/blank? title) "Experience" title)
          htype (if (re-find edu-re (str/lower-case line)) :education :work)]
      (cond-> {:history/type htype
               :history/title (subs clean-title 0 (min (count clean-title) 120))
               :history/start-date start-d}
        end-d (assoc :history/end-date end-d)))))

(defn- extract-history-entries
  [lines]
  (->> lines
       (map str/trim)
       (remove str/blank?)
       (keep parse-history-line)
       vec))

(defn- build-person-fact
  [raw lines gen-uuid]
  (let [email (extract-email raw)
        phone (extract-phone raw)
        website (extract-url raw)
        pname (extract-name lines)]
    (when (or email pname)
      (let [p (cond-> {:item/uuid (gen-uuid)
                       :item/type :person
                       :output/display? true
                       :person/name (or pname "Candidate")
                       :person/email (or email "candidate@example.com")}
                phone (assoc :person/phone phone)
                website (assoc :person/website website))]
        (when (schema/valid? schema/Person p) p)))))

(defn- build-skill-facts
  [lines gen-uuid]
  (->> (extract-skills lines)
       (keep (fn [sname]
               (let [f {:item/uuid (gen-uuid)
                        :item/type :skill
                        :output/display? true
                        :skill/name sname}]
                 (when (schema/valid? schema/Skill f) f))))
       vec))

(defn- build-history-facts
  [lines gen-uuid]
  (->> (extract-history-entries lines)
       (keep (fn [h]
               (let [f (assoc h
                              :item/uuid (gen-uuid)
                              :item/type :history
                              :output/display? true)]
                 (when (schema/valid? schema/HistoryItem f) f))))
       vec))

(defn heuristic-extract-facts
  "Pure offline fallback parser that extracts basic contact (:person), :skill,
   and :history facts from pasted/uploaded resume text when Gemma 4 is not
   yet downloaded. Returns {:facts [...] :tool-calls [...] :summary \"...\"}."
  ([text] (heuristic-extract-facts text {}))
  ([text {:keys [uuid-fn]}]
   (let [gen-uuid (or uuid-fn random-uuid)
         raw (str (or text ""))
         lines (str/split-lines raw)
         person-fact (build-person-fact raw lines gen-uuid)
         skill-facts (build-skill-facts lines gen-uuid)
         history-facts (build-history-facts lines gen-uuid)
         facts (vec (concat (when person-fact [person-fact])
                            history-facts
                            skill-facts))
         tool-calls (mapv (fn [f]
                            {:tool :create-fact
                             :args {:kind (catalog/fact-kind f)
                                    :fact f}})
                          facts)]
     {:facts facts
      :tool-calls tool-calls
      :summary (str "Heuristically extracted " (count facts) " facts ("
                    (if person-fact 1 0) " person, "
                    (count history-facts) " history, "
                    (count skill-facts) " skills).")})))
