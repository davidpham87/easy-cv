(ns easy-cv.core.web-cv
  "Declarative Malli schemas, compiled JSON codecs, and referential
   validation bridging Easy CV and davidpham87.github.io (cv.config.json,
   cv.generated.json, and embedding-map.json)."
  (:require #?(:clj [clojure.edn :as edn]
               :cljs [cljs.reader :as reader])
            [easy-cv.core.schema :as schema]
            [malli.core :as m]
            [malli.json-schema :as mjs]
            [malli.transform :as mt]
            #?(:clj [babashka.json :as json])))

(def web-schema-version
  "Canonical schema version for cv.config.edn / cv.config.json interop."
  1)

(def default-themes
  "Ordered theme identifiers supported by davidpham87.github.io."
  ["gemini" "apple" "cyberpunk" "mono" "sunset"])

(def default-embedding-config
  "Default EmbeddingGemma 2 + 3D cosine UMAP settings for cv/embedding."
  {:model "google/embeddinggemma-2"
   :onnx-model "onnx-community/embeddinggemma-2-ONNX"
   :dimension 256
   :dtype "int8"
   :quantization "symmetric-per-vector"
   :projection "umap"
   :autoload true
   :umap {:n-components 3
          :n-neighbors 8
          :n-epochs 300
          :min-dist 0.15
          :spread 1
          :metric "cosine"
          :random-state 42}})

(def ^:private NonBlankStr
  [:string {:min 1}])

(def ^:private NumVal
  [:or :int :double])

(def ^:private WebTagColl
  [:or
   [:set :keyword]
   [:vector :keyword]])

(def PersonLink
  "Structured social/contact link object used by the CV website."
  [:map
   [:label NonBlankStr]
   [:url NonBlankStr]
   [:icon {:optional true} [:maybe :string]]])

(def WebPerson
  "Open Malli schema for cv/person in davidpham87.github.io."
  [:map
   [:item/uuid {:optional true} :uuid]
   [:person/name NonBlankStr]
   [:person/job-title {:optional true} [:maybe :string]]
   [:person/email NonBlankStr]
   [:person/phone {:optional true} [:maybe :string]]
   [:person/website {:optional true} [:maybe :string]]
   [:person/summary {:optional true} [:maybe :string]]
   [:person/location {:optional true} [:maybe :string]]
   [:person/links {:optional true} [:vector [:or NonBlankStr PersonLink]]]])

(def WebStyle
  "Open Malli schema for cv/style including available-themes."
  [:map
   [:theme NonBlankStr]
   [:layout NonBlankStr]
   [:font [:map
           [:heading NonBlankStr]
           [:body NonBlankStr]
           [:mono NonBlankStr]]]
   [:available-themes [:vector NonBlankStr]]])

(def MediaAssetSpec
  "Declarative spec for an inline SVG or Three.js animated media asset."
  [:map
   [:media/id :keyword]
   [:media/kind [:enum :svg-inline :threejs-scene :svg-logo]]
   [:media/slot NonBlankStr]
   [:media/aspect-ratio NonBlankStr]
   [:media/theme-vars {:optional true} [:vector NonBlankStr]]
   [:media/animation-classes {:optional true} [:vector NonBlankStr]]
   [:media/stage-3d? {:optional true} :boolean]
   [:media/reduced-motion? {:optional true} :boolean]
   [:media/prompt NonBlankStr]
   [:media/negative-constraints {:optional true} [:vector NonBlankStr]]])

(def WebHero
  "Open Malli schema for cv/hero banner content and optional media spec."
  [:map
   [:greeting {:optional true} [:maybe :string]]
   [:title {:optional true} [:maybe :string]]
   [:photo {:optional true} [:maybe :string]]
   [:photo-badge {:optional true} [:maybe :string]]
   [:primary-cta {:optional true} [:maybe :string]]
   [:secondary-cta {:optional true} [:maybe :string]]
   [:media {:optional true} [:maybe MediaAssetSpec]]])

(def WebOrganization
  "Open Malli schema for cv/organizations entries."
  [:map
   [:item/uuid :uuid]
   [:org/id {:optional true} [:maybe :string]]
   [:org/name NonBlankStr]
   [:org/short-name {:optional true} [:maybe :string]]
   [:org/type NonBlankStr]
   [:org/location {:optional true} [:maybe :string]]
   [:org/url {:optional true} [:maybe :string]]
   [:org/logo {:optional true} [:maybe :string]]
   [:org/image {:optional true} [:maybe :string]]])

(def WebHighlight
  "Highlight entry: unbounded markdown string or HistoryHighlight map."
  [:or NonBlankStr schema/HistoryHighlight])

(def WebHistoryItem
  "Open Malli schema for cv/history (work, education, credential)."
  [:map
   [:item/uuid :uuid]
   [:history/id {:optional true} [:maybe :string]]
   [:history/type [:enum :work :education :credential :volunteer]]
   [:history/organization :uuid]
   [:history/title NonBlankStr]
   [:history/subtitle {:optional true} [:maybe :string]]
   [:history/start-date schema/DateISO]
   [:history/end-date {:optional true} [:maybe schema/DateISO]]
   [:history/description {:optional true} [:maybe :string]]
   [:history/highlights {:optional true} [:vector WebHighlight]]
   [:history/location {:optional true} [:maybe :string]]
   [:history/skills {:optional true} [:vector :string]]
   [:history/gpa {:optional true} [:maybe :string]]
   [:history/grades {:optional true} [:vector :string]]
   [:history/image {:optional true} [:maybe :string]]
   [:history/platform {:optional true} [:maybe :string]]
   [:history/website {:optional true} [:maybe :string]]
   [:history/verification-url {:optional true} [:maybe :string]]
   [:item/tags {:optional true} WebTagColl]])

(def WebSkillCategory
  "Open Malli schema for cv/skill-categories values."
  [:map
   [:skill-category/title NonBlankStr]
   [:skill-category/subheader {:optional true} [:maybe :string]]])

(def WebSkill
  "Open Malli schema for cv/skills (expertise, programming, competency)."
  [:map
   [:item/uuid :uuid]
   [:skill/id {:optional true} [:maybe :string]]
   [:skill/name NonBlankStr]
   [:skill/category NonBlankStr]
   [:skill/kind {:optional true}
    [:enum :expertise :programming :competency]]
   [:skill/group {:optional true} [:maybe :string]]
   [:skill/level {:optional true} [:maybe [:or :string NumVal]]]
   [:skill/years {:optional true} [:maybe NumVal]]
   [:skill/value {:optional true} [:maybe NumVal]]
   [:skill/packages {:optional true} [:maybe :string]]
   [:skill/projects {:optional true} [:maybe :string]]
   [:skill/url {:optional true} [:maybe :string]]
   [:skill/description :string]
   [:item/tags {:optional true} WebTagColl]])

(def WebSectionMeta
  "Open Malli schema for cv/sections metadata items."
  [:map
   [:item/uuid :uuid]
   [:section/id NonBlankStr]
   [:section/eyebrow {:optional true} [:maybe :string]]
   [:section/title NonBlankStr]
   [:section/subtitle {:optional true} [:maybe :string]]
   [:section/nav-label {:optional true} [:maybe :string]]])

(def EmbeddingUmap
  "Open Malli schema for 3D cosine UMAP projection parameters."
  [:map
   [:n-components [:= 3]]
   [:n-neighbors {:optional true} pos-int?]
   [:n-epochs {:optional true} pos-int?]
   [:min-dist {:optional true} NumVal]
   [:spread {:optional true} NumVal]
   [:metric [:= "cosine"]]
   [:random-state :int]])

(def EmbeddingConfig
  "Open Malli schema for cv/embedding matching scripts/cv-schema.mjs."
  [:map
   [:model {:optional true} NonBlankStr]
   [:onnx-model {:optional true} NonBlankStr]
   [:dimension [:= 256]]
   [:dtype [:= "int8"]]
   [:quantization {:optional true} NonBlankStr]
   [:projection [:= "umap"]]
   [:autoload :boolean]
   [:umap EmbeddingUmap]])

(def WebCVConfig
  "Open Malli contract for davidpham87.github.io data/cv.config.edn."
  [:map
   [:cv/id [:or :uuid NonBlankStr]]
   [:cv/title NonBlankStr]
   [:cv/schema-version pos-int?]
   [:cv/style WebStyle]
   [:cv/person WebPerson]
   [:cv/hero {:optional true} WebHero]
   [:cv/organizations [:vector WebOrganization]]
   [:cv/history [:vector WebHistoryItem]]
   [:cv/skill-categories {:optional true}
    [:map-of [:or :keyword NonBlankStr] WebSkillCategory]]
   [:cv/skills [:vector WebSkill]]
   [:cv/sections [:vector WebSectionMeta]]
   [:cv/section-order [:vector NonBlankStr]]
   [:cv/overrides {:optional true} :map]
   [:cv/embedding EmbeddingConfig]
   [:cv/media {:optional true} [:vector MediaAssetSpec]]])

(def WebGeneratedCV
  "Open Malli contract for davidpham87.github.io data/cv.generated.edn."
  [:map
   [:person :map]
   [:hero :map]
   [:work-xp [:vector :map]]
   [:work-desc [:vector :map]]
   [:companies :map]
   [:formal-edu [:vector :map]]
   [:continuing-edu [:vector :map]]
   [:skills-data :map]
   [:prog-skills [:map [:nodes [:vector :map]]]]
   [:hard-skills [:vector :map]]
   [:sections :map]
   [:section-order [:vector NonBlankStr]]
   [:style WebStyle]
   [:embedding EmbeddingConfig]
   [:config {:optional true} WebCVConfig]])

(def EmbeddingNode
  "Open Malli schema for one unit-sphere node in data/embedding-map.edn."
  [:map
   [:id NonBlankStr]
   [:label NonBlankStr]
   [:type [:enum :company :education :skill]]
   [:group NonBlankStr]
   [:description :string]
   [:position [:tuple NumVal NumVal NumVal]]
   [:embedding-hash [:re #"^[a-f0-9]{64}$"]]
   [:url {:optional true} [:maybe :string]]
   [:logo {:optional true} [:maybe :string]]
   [:image {:optional true} [:maybe :string]]
   [:full-name {:optional true} [:maybe :string]]
   [:verification-url {:optional true} [:maybe :string]]
   [:level {:optional true} [:maybe NumVal]]])

(def EmbeddingLink
  "Open Malli schema for one semantic link in data/embedding-map.edn."
  [:map
   [:source NonBlankStr]
   [:target NonBlankStr]
   [:similarity [:and NumVal [:>= -1] [:<= 1]]]])

(def EmbeddingMap
  "Open Malli contract for davidpham87.github.io data/embedding-map.edn."
  [:map
   [:version [:= 2]]
   [:model NonBlankStr]
   [:model-id NonBlankStr]
   [:onnx-model-id NonBlankStr]
   [:dimension [:= 256]]
   [:dtype [:= "int8"]]
   [:quantization NonBlankStr]
   [:projection NonBlankStr]
   [:umap EmbeddingUmap]
   [:autoload :boolean]
   [:nodes [:vector EmbeddingNode]]
   [:links [:vector EmbeddingLink]]])

(defn kw->str-key
  "Convert keyword key to full string preserving namespace."
  [k]
  (if (keyword? k) (subs (str k) 1) k))

(defn str->kw-key
  "Convert string map key to keyword preserving namespace."
  [k]
  (if (string? k) (keyword k) k))

(def web-key-transformer
  "Malli key transformer preserving qualified keyword namespaces."
  (mt/key-transformer {:encode kw->str-key :decode str->kw-key}))

(def web-json-transformer
  "Declarative Malli JSON codec transformer for WebCVConfig.
   Decode runs key-transformer first so json-transformer sees keyword keys;
   encode reverses order so values serialize before keys stringify."
  (mt/transformer web-key-transformer (mt/json-transformer)))

(def encode-web-config
  "Compiled Malli encoder: Clojure WebCVConfig -> JSON-ready map."
  (m/encoder WebCVConfig web-json-transformer))

(def decode-web-config
  "Compiled Malli decoder: JSON-parsed map -> Clojure WebCVConfig."
  (m/decoder WebCVConfig web-json-transformer))

(def encode-generated-cv
  "Compiled Malli encoder: WebGeneratedCV -> JSON-ready map."
  (m/encoder WebGeneratedCV web-json-transformer))

(def decode-generated-cv
  "Compiled Malli decoder: JSON-parsed map -> Clojure WebGeneratedCV."
  (m/decoder WebGeneratedCV web-json-transformer))

(def encode-embedding-map
  "Compiled Malli encoder: EmbeddingMap -> JSON-ready map."
  (m/encoder EmbeddingMap web-json-transformer))

(def decode-embedding-map
  "Compiled Malli decoder: JSON-parsed map -> Clojure EmbeddingMap."
  (m/decoder EmbeddingMap web-json-transformer))

(defn web-config-json-schema
  "Transform WebCVConfig Malli schema into a JSON Schema map."
  []
  (mjs/transform WebCVConfig))

(defn- duplicate-uuids
  "Return duplicate :item/uuid values across keyed website collections."
  [config]
  (let [colls [:cv/organizations :cv/history :cv/skills :cv/sections]
        uuids (->> colls (mapcat #(get config %)) (keep :item/uuid))]
    (->> (frequencies uuids)
         (filter (fn [[_ n]] (> n 1)))
         (mapv first))))

(defn- section-ref-errors
  "Check section-order references and duplicates against cv/sections."
  [config]
  (let [sec-ids (into #{} (keep :section/id) (:cv/sections config))
        order (:cv/section-order config)
        bad (keep #(when-not (contains? sec-ids %)
                     (str "Unknown section-order id: " %))
                  order)
        dups (when (not= (count order) (count (distinct order)))
               ["Duplicate entries in cv/section-order"])]
    (vec (concat bad dups))))

(defn- theme-ref-error
  "Return error message when default theme is absent from available-themes."
  [style]
  (let [theme (:theme style)
        avail (set (:available-themes style))]
    (when (and theme (not (contains? avail theme)))
      (str "Default theme missing from available-themes: " theme))))

(defn- ref-errors
  "Collect referential integrity errors mirroring scripts/cv-schema.mjs."
  [config]
  (let [org-ids (into #{} (keep :item/uuid) (:cv/organizations config))
        dups (duplicate-uuids config)
        bad-orgs (keep #(when-not (contains? org-ids (:history/organization %))
                          (str "Unknown org ref: " (:history/organization %)))
                       (:cv/history config))
        t-err (theme-ref-error (:cv/style config))]
    (cond-> (vec (concat bad-orgs (section-ref-errors config)))
      (seq dups) (conj (str "Duplicate item/uuid values: " (pr-str dups)))
      t-err (conj t-err))))

(defn validate-web-config
  "Validate Malli schema and referential integrity for WebCVConfig."
  [config]
  (let [malli-errs (schema/explain-human WebCVConfig config)
        refs (when (map? config) (ref-errors config))]
    (if (and (nil? malli-errs) (empty? refs))
      {:schema/valid? true :schema/value config}
      {:schema/valid? false
       :schema/errors (cond-> {}
                        malli-errs (assoc :malli malli-errs)
                        (seq refs) (assoc :references refs))})))

(defn- parse-json-str
  "Parse JSON string into raw Clojure data with string keys."
  [text]
  #?(:clj (json/read-str text {:key-fn identity})
     :cljs (js->clj (js/JSON.parse text))))

(defn- write-json-str
  "Serialize JSON-ready Clojure data into a formatted JSON string."
  [payload]
  #?(:clj (json/write-str payload)
     :cljs (js/JSON.stringify (clj->js payload) nil 2)))

(defn parse-web-config-json
  "Decode and validate a cv.config.json string into {:ok? ...}."
  [text]
  (try
    (let [decoded (decode-web-config (parse-json-str text))
          res (validate-web-config decoded)]
      (if (:schema/valid? res)
        {:ok? true :io/data decoded}
        {:ok? false :errors (:schema/errors res)}))
    (catch #?(:clj Exception :cljs :default) e
      {:ok? false :errors [(or (ex-message e) "Invalid JSON")]})))

(defn export-web-config-json
  "Validate and encode WebCVConfig to a cv.config.json string."
  [config]
  (let [res (validate-web-config config)]
    (when-not (:schema/valid? res)
      (throw (ex-info "Invalid WebCVConfig" (:schema/errors res))))
    (write-json-str (encode-web-config config))))

(defn- read-edn-str
  "Parse EDN string in CLJ or CLJS."
  [text]
  #?(:clj (edn/read-string text)
     :cljs (reader/read-string text)))

(defn parse-web-config-edn
  "Decode and validate a cv.config.edn string into {:ok? ...}."
  [text]
  (try
    (let [decoded (decode-web-config (read-edn-str text))
          res (validate-web-config decoded)]
      (if (:schema/valid? res)
        {:ok? true :io/data decoded}
        {:ok? false :errors (:schema/errors res)}))
    (catch #?(:clj Exception :cljs :default) e
      {:ok? false :errors [(or (ex-message e) "Invalid EDN")]})))

(defn export-web-config-edn
  "Validate and serialize WebCVConfig to a cv.config.edn string."
  [config]
  (let [res (validate-web-config config)]
    (when-not (:schema/valid? res)
      (throw (ex-info "Invalid WebCVConfig" (:schema/errors res))))
    (pr-str config)))
