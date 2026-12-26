(ns easy-cv.cli
  "Headless CLI for Easy CV runnable on JVM Clojure and Babashka.
   Pure non-DataScript commands run natively in both runtimes; solve and
   list-cvs resolve easy-cv.core.db and solver lazily on JVM."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as jio]
            [clojure.string :as str]
            [easy-cv.core.honeysql :as hsql]
            [easy-cv.core.importer-guide :as guide]
            [easy-cv.core.io :as io]
            [easy-cv.core.render :as render]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-profiles :as wp]))

(def ^:private jvm-only-commands
  #{"solve" "list-cvs"})

(defn- bb-runtime?
  []
  (some? (System/getProperty "babashka.version")))

(defn parse-args
  "Parse [cmd & flags] into {:cmd str :opts {kw val}}."
  [args]
  (let [cmd (or (first args) "help")]
    (loop [xs (rest args) opts {}]
      (if-let [tok (first xs)]
        (if (str/starts-with? tok "--")
          (let [k (keyword (subs tok 2))
                nxt (second xs)]
            (if (and nxt (not (str/starts-with? nxt "--")))
              (recur (nnext xs) (assoc opts k nxt))
              (recur (next xs) (assoc opts k true))))
          (recur (next xs) (update opts :_args (fnil conj []) tok)))
        {:cmd cmd :opts opts}))))

(defn- parse-kw
  [v default]
  (if (and (string? v) (not (str/blank? v)))
    (keyword (str/replace v #"^:" ""))
    default))

(defn- read-input-text
  [opts]
  (if-let [path (:file opts)]
    (slurp path)
    (slurp *in*)))

(defn- write-output!
  [opts text]
  (if-let [path (:out opts)]
    (do (when-let [p (.getParentFile (jio/file path))]
          (.mkdirs p))
        (spit path text)
        {:ok? true :out path :bytes (count text)})
    {:ok? true :output text}))

(defn- write-files-dir!
  [dir file-map]
  (let [root (jio/file dir)]
    (.mkdirs root)
    (doseq [[fname content] file-map]
      (spit (jio/file root fname) content))
    {:ok? true :out dir :files (vec (sort (keys file-map)))}))

(def ^:private uuid-pattern
  #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

(defn- parse-cv-id
  [raw]
  (cond
    (nil? raw) nil
    (uuid? raw) raw
    (str/starts-with? raw ":") (keyword (subs raw 1))
    (re-matches uuid-pattern raw) (java.util.UUID/fromString raw)
    :else (keyword raw)))

(defn- format-rendered
  [fmt rendered opts]
  (case fmt
    :latex (if-let [dir (:out opts)]
             (write-files-dir! dir {"cv.tex" (:tex rendered)
                                    "refs.bib" (:bib rendered)})
             {:ok? true :output (:tex rendered)})
    :site (if-let [dir (:out opts)]
            (write-files-dir! dir rendered)
            {:ok? true :output (pr-str rendered)})
    :web-cv (let [txt (if (= "edn" (:as opts))
                        (:web/config-edn rendered)
                        (:web/config-json rendered))]
              (write-output! opts txt))
    (write-output! opts rendered)))

(defn- load-tx-data
  [text]
  (let [data (edn/read-string text)]
    (cond
      (and (map? data) (contains? data :archive/tx-data))
      (:archive/tx-data data)
      (sequential? data) (vec data)
      :else (throw (ex-info "Expected archive map or fact vector" {})))))

(defn- require-jvm-db!
  [cmd]
  (when (bb-runtime?)
    (throw (ex-info (str "Command '" cmd "' requires DataScript on JVM; "
                         "run via 'bb cli " cmd "' or 'clojure -M:cli "
                         cmd "'.")
                    {:cmd cmd :runtime :bb})))
  {:create-db (requiring-resolve 'easy-cv.core.db/create-db)
   :list-cfgs (requiring-resolve 'easy-cv.core.db/list-cv-configs)
   :solve-cv (requiring-resolve 'easy-cv.core.solver/solve-cv)})

(def ^:private usage-lines
  ["Easy CV CLI (supports both `bb cli` and `clojure -M:cli`)"
   ""
   "Commands (native on both Babashka and JVM Clojure):"
   "  help"
   "  validate      --format <fmt> [--file <path>] [--target <facts|cv>]"
   "  convert       --from <fmt> --to <fmt> [--file <path>] [--out <path>]"
   "  render        --format <fmt> [--from <fmt>] [--file <path>] [--out <p>]"
   "  export-schema [--format <edn|json>] [--out <path>]"
   "  export-sql    [--out <path>]"
   "  prompt        [--kind <pdf-to-cv|format-guide>] [--target-format <f>]"
   "  profile       --tier <tier> [--seed <n>] [--out <path>]"
   ""
   "Commands (DataScript / JVM; `bb cli` delegates to `clojure -M:cli`):"
   "  list-cvs      --file <archive.edn>"
   "  solve         --file <archive.edn> [--cv-id <id>] [--format <fmt>]"
   ""
   "Formats: edn, yaml, json-ld, bibtex, csl-json, web-cv"
   "Render:  html, site, latex, markdown, json-ld, web-cv"])

(defn- usage-text
  []
  (str/join "\n"
            (conj usage-lines
                  (str "Tiers:   " (str/join ", " (map name wp/web-tiers))))))

(defn- target->schema-opts
  [target]
  (case target
    :cv {:schema schema/CanonicalCV}
    :config {:schema schema/CVConfig}
    :person {:schema schema/Person}
    :facts {:target :facts :schema [:vector :map]}
    (cond-> {} target (assoc :target target))))

(defn- cmd-validate
  [opts]
  (let [fmt (parse-kw (:format opts) :edn)
        target (some-> (:target opts) (parse-kw nil))
        res (io/parse-input fmt (read-input-text opts)
                            (target->schema-opts target))]
    (if (:ok? res)
      {:ok? true :output (pr-str {:ok? true
                                  :format fmt
                                  :count (let [d (:io/data res)]
                                           (if (sequential? d) (count d) 1))})}
      {:ok? false :errors (:errors res)})))

(defn- cmd-convert
  [opts]
  (let [from (parse-kw (:from opts) :edn)
        to (parse-kw (:to opts) :json-ld)
        target (some-> (:target opts) (parse-kw nil))
        res (io/parse-input from (read-input-text opts)
                            (cond-> {} target (assoc :target target)))]
    (if (:ok? res)
      (write-output! opts (io/export-output to (:io/data res)))
      {:ok? false :errors (:errors res)})))

(defn- cmd-render
  [opts]
  (let [from (parse-kw (:from opts) :edn)
        fmt (parse-kw (:format opts) :markdown)
        res (io/parse-input from (read-input-text opts) {})]
    (if (:ok? res)
      (format-rendered fmt (render/render fmt (:io/data res) {}) opts)
      {:ok? false :errors (:errors res)})))

(defn- cmd-export-schema
  [opts]
  (let [bundle (guide/exposed-schema-spec)
        fmt (parse-kw (:format opts) :json)
        txt (if (= :edn fmt)
              (:schema/edn-spec bundle)
              (guide/export-json-schema-str bundle))]
    (write-output! opts txt)))

(defn- cmd-export-sql
  [opts]
  (let [sqls (mapv first (hsql/ddl-statements))]
    (write-output! opts (str/join ";\n\n" sqls))))

(defn- cmd-prompt
  [opts]
  (let [kind (parse-kw (:kind opts) :pdf-to-cv)]
    (if (= :format-guide kind)
      (let [fmt (parse-kw (:format opts) :edn)]
        (write-output! opts (pr-str (guide/format-guide fmt))))
      (let [tf (parse-kw (:target-format opts) :json-ld)
            p {:prompt/target-format tf
               :prompt/role-focus (:role-focus opts)
               :prompt/extra-notes (:extra-notes opts)}]
        (write-output! opts (guide/build-llm-cv-prompt p))))))

(defn- cmd-profile
  [opts]
  (let [tier (parse-kw (:tier opts) :staff-multi-role)
        seed (if-let [s (:seed opts)] (Long/parseLong s) 42)
        archive (wp/generate-web-archive tier {:seed seed})]
    (write-output! opts (pr-str archive))))

(defn- cmd-list-cvs
  [opts]
  (let [{:keys [create-db list-cfgs]} (require-jvm-db! "list-cvs")
        db (create-db (load-tx-data (read-input-text opts)))
        summary (mapv #(select-keys % [:cv/id :cv/title]) (list-cfgs db))]
    {:ok? true :output (pr-str summary)}))

(defn- cmd-solve
  [opts]
  (let [{:keys [create-db list-cfgs solve-cv]} (require-jvm-db! "solve")
        db (create-db (load-tx-data (read-input-text opts)))
        cv-id (or (parse-cv-id (:cv-id opts))
                  (:cv/id (first (list-cfgs db))))
        canonical (solve-cv db cv-id)
        fmt (parse-kw (:format opts) :edn)]
    (if (= :edn fmt)
      (write-output! opts (pr-str canonical))
      (format-rendered fmt (render/render fmt canonical {}) opts))))

(defn dispatch
  "Pure/effectful command dispatcher returning {:ok? bool ...}."
  [{:keys [cmd opts]}]
  (try
    (case cmd
      "help" {:ok? true :output (usage-text)}
      "validate" (cmd-validate opts)
      "convert" (cmd-convert opts)
      "render" (cmd-render opts)
      "export-schema" (cmd-export-schema opts)
      "export-sql" (cmd-export-sql opts)
      "prompt" (cmd-prompt opts)
      "profile" (cmd-profile opts)
      "list-cvs" (cmd-list-cvs opts)
      "solve" (cmd-solve opts)
      {:ok? false :errors [(str "Unknown command: " cmd) (usage-text)]})
    (catch Exception e
      {:ok? false :errors [(or (ex-message e) (str e))]})))

(defn jvm-only-command?
  "Return true when command name requires JVM DataScript."
  [cmd]
  (contains? jvm-only-commands cmd))

(defn -main
  "CLI entrypoint printing output to stdout or errors to stderr."
  [& args]
  (let [res (dispatch (parse-args args))]
    (if (:ok? res)
      (do (when-let [out (:output res)]
            (println out))
          (when (and (not (:output res)) (:out res))
            (println (pr-str (dissoc res :ok?))))
          (when-not (bb-runtime?)
            (shutdown-agents)))
      (do (binding [*out* *err*]
            (doseq [e (:errors res)] (println e)))
          (System/exit 1)))))
