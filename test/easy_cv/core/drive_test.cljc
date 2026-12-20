(ns easy-cv.core.drive-test
  "Portable Drive envelope, project, query, and DataScript round-trip tests."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.properties :as prop]
            [easy-cv.core.db :as db]
            [easy-cv.core.drive :as drive]
            [easy-cv.core.generators :as gens]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.solver :as solver]
            [malli.core :as m]))

(def ^:private skill-id
  #uuid "44444444-4444-4444-8444-444444444444")

(def ^:private project-id
  #uuid "55555555-5555-4555-8555-555555555555")

(defn- project-facts
  []
  [{:item/uuid skill-id
    :item/type :skill
    :skill/name "Clojure"}
   {:item/uuid project-id
    :item/type :project
    :item/tags #{:clojure :local-first}
    :project/name "Easy CV"
    :project/description "Reusable local-first facts"
    :project/url "https://github.com/davidpham87/easy-cv"
    :project/start-date "2024-01"
    :project/skills [skill-id]
    :project/highlights ["Browser-only storage"
                         {:highlight/text "Hidden draft"
                          :output/display? false}]
    :project/links ["https://github.com/davidpham87/easy-cv"
                    {:link/label "Documentation"
                     :link/url "https://davidpham87.github.io/easy-cv/"}]}])

(deftest envelope-round-trip-preserves-clojure-data-test
  (testing "EDN envelopes preserve identities, refs, projects, links, and visibility"
    (let [saved-at "2026-01-15T10:30:00Z"
          encoded (drive/encode-archive (project-facts) saved-at)
          decoded (drive/decode-archive encoded)
          project (second (:facts decoded))]
      (is (:ok? decoded))
      (is (= saved-at (:saved-at decoded)))
      (is (= 2 (count (:facts decoded))))
      (is (= project-id (:item/uuid project)))
      (is (= [skill-id] (:project/skills project)))
      (is (= #{:clojure :local-first} (:item/tags project)))
      (is (every? map? (:project/highlights project)))
      (is (= ["Browser-only storage"] (schema/visible-highlights project)))
      (is (= ["https://github.com/davidpham87/easy-cv"
              "https://davidpham87.github.io/easy-cv/"]
             (mapv :link/url (schema/project-links project))))
      (is (= "Documentation"
             (:link/label (second (schema/project-links project)))))
      (is (= (:facts decoded)
             (:facts (drive/decode-archive
                      (drive/encode-archive (:facts decoded) saved-at))))))))

(deftest legacy-vector-and-invalid-boundaries-test
  (testing "Legacy vectors load and malformed or unsafe payloads fail closed"
    (let [legacy (drive/decode-archive (pr-str (project-facts)))
          future (pr-str {:easy-cv/format drive/archive-format
                          :easy-cv/schema-version 99
                          :easy-cv/saved-at "2026-01-15T10:30:00Z"
                          :easy-cv/facts []})
          unsafe (assoc-in (project-facts) [1 :project/url]
                           "javascript:alert(1)")]
      (is (:ok? legacy))
      (is (= 2 (count (:facts legacy))))
      (doseq [result [(drive/decode-archive "")
                      (drive/decode-archive "{:unclosed")
                      (drive/decode-archive "{}")
                      (drive/decode-archive future)
                      (drive/decode-archive (pr-str unsafe))]]
        (is (false? (:ok? result)))
        (is (seq (:errors result))))
      (is (thrown-with-msg?
           #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
           #"Invalid project fact"
           (drive/encode-archive unsafe "2026-01-15T10:30:00Z"))))))

(deftest drive-query-escaping-test
  (testing "Drive literals escape quotes and backslashes and include app isolation"
    (is (= "a\\'b\\\\c" (drive/escape-query-value "a'b\\c")))
    (let [query (drive/file-query "easy'cv.edn")]
      (is (str/includes? query "name = 'easy\\'cv.edn'"))
      (is (str/includes? query "trashed = false"))
      (is (str/includes? query drive/app-property-key))
      (is (str/includes? query drive/app-property-value)))))

(defn- generated-round-trip?
  [archive]
  (let [source (db/create-db (:archive/tx-data archive))
        entities (db/archive-entities source)
        decoded (drive/decode-archive
                 (drive/encode-archive entities "2026-01-15T10:30:00Z"))]
    (and (:ok? decoded)
         (= (count entities) (count (:facts decoded)))
         (not (str/includes? (pr-str (:facts decoded)) ":db/id"))
         (every? (fn [project]
                   (every? uuid? (:project/skills project)))
                 (filter #(contains? % :project/name) (:facts decoded))))))

(defspec generated-archive-round-trip-pbt 20
  (prop/for-all [archive (gens/gen-archive :junior)]
                (generated-round-trip? archive)))

(deftest restored-archive-reuses-existing-solver-test
  (testing "Drive facts restore into DataScript and solve through the existing app path"
    (let [archive (gens/generate-archive :student {:seed 42 :size 5})
          source (db/create-db (:archive/tx-data archive))
          config (first (db/list-cv-configs source))
          decoded (drive/decode-archive
                   (drive/encode-archive (db/archive-entities source)
                                         "2026-01-15T10:30:00Z"))
          restored (db/create-db (:facts decoded))
          solved (solver/solve-cv restored (:cv/id config))]
      (is (:ok? decoded))
      (is (= (count (db/all-entities source)) (count (db/all-entities restored))))
      (is (m/validate schema/CanonicalCV solved))
      (is (= (get-in (solver/solve-cv source (:cv/id config))
                     [:cv/person :item/uuid])
             (get-in solved [:cv/person :item/uuid])))
      (is (some #(= :projects (:section/id %)) (:cv/sections solved))))))
