(ns easy-cv.core.media-prompts
  "Optimal SVG and Three.js media prompt catalog aligned with
   davidpham87.github.io (PR #17: Three.js-only graph, enlarged backdrop,
   3D perspective media cards, and animated inline SVG logos)."
  (:require [clojure.string :as str]
            [easy-cv.core.schema :as schema]
            [easy-cv.core.web-cv :as web-cv]))

(def theme-palettes
  "Exact CSS custom-property palettes extracted from css/modern.css."
  {"gemini"    {:primary "#0b57d0" :accent "#9b72cb" :bg "#f8fafd"
                :surface "#ffffff" :sunken "#f0f4f9"
                :embedding {:company "#4285f4" :education "#9b72cb"
                            :skill "#188038"}}
   "apple"     {:primary "#0071e3" :accent "#6e6e73" :bg "#f5f5f7"
                :surface "#ffffff" :sunken "#f5f5f7"
                :embedding {:company "#0071e3" :education "#8944ab"
                            :skill "#248a3d"}}
   "cyberpunk" {:primary "#00f0ff" :accent "#ff2a6d" :bg "#0a0a0f"
                :surface "#12121a" :sunken "#08080c"
                :embedding {:company "#00f0ff" :education "#ff2a6d"
                            :skill "#f9f871"}}
   "mono"      {:primary "#000000" :accent "#000000" :bg "#ffffff"
                :surface "#ffffff" :sunken "#f0f0f0"
                :embedding {:company "#000000" :education "#555555"
                            :skill "#999999"}}
   "sunset"    {:primary "#ff6b35" :accent "#c44dff" :bg "#1a0f1e"
                :surface "#251530" :sunken "#120a15"
                :embedding {:company "#ff6b35" :education "#c44dff"
                            :skill "#ffd166"}}})

(def ^:private shared-theme-vars
  ["--color-primary" "--color-primary-soft" "--color-accent"
   "--color-bg" "--color-surface" "--color-surface-sunken"
   "--color-text"])

(def ^:private svg-negatives
  ["No raster images or embedded base64 data URIs"
   "No external font/CDN URLs or <script> tags"
   "No text clipped near edges; keep >=10% safe padding"
   "Gate all CSS keyframe animations inside prefers-reduced-motion: no-pref"
   "Avoid hard-coded opaque bg rects that fight dark/mono themes"])

(def ^:private three-negatives
  ["No barrel import from 'three'; import only 'three/src/*'"
   "No Cosmograph dependency; Three.js is the sole 3D renderer"
   "No external HDR/texture downloads or network fetches"
   "No unthrottled animation when prefers-reduced-motion: reduce"
   "Dispose geometries, materials, textures, observers, and listeners"
   "Cap devicePixelRatio <= 2.0"])

(def media-specs
  "Canonical catalog of SVG and Three.js media specs (PR #17 aligned)."
  [{:media/id :hero-emblem
    :media/kind :threejs-scene
    :media/slot "hero-photo-wrapper (256x256px, 1:1 rounded square)"
    :media/aspect-ratio "1:1"
    :media/theme-vars shared-theme-vars
    :media/stage-3d? true
    :media/reduced-motion? true
    :media/prompt
    (str "Create a compact procedural Three.js centerpiece inside a 1:1 "
         "rounded container replacing a static portrait photo. Compose a "
         "nested geodesic polyhedron core (IcosahedronGeometry detail 1), "
         "two tilted toroidal data rings (TorusGeometry), and a 120-point "
         "spherical particle halo with AdditiveBlending. Refresh colors "
         "on cv:themechange and render a static inline SVG fallback when "
         "WebGL is unavailable or prefers-reduced-motion is enabled.")
    :media/negative-constraints three-negatives}
   {:media/id :ambient-background
    :media/kind :threejs-scene
    :media/slot "#bg-canvas (full-viewport 100vw x 100vh fixed backdrop)"
    :media/aspect-ratio "16:9"
    :media/theme-vars shared-theme-vars
    :media/stage-3d? false
    :media/reduced-motion? true
    :media/prompt
    (str "Render the full-viewport Three.js #bg-canvas backdrop matching "
         "PR #17: 28 low-opacity wireframe Platonic solids (icosahedron, "
         "octahedron, tetrahedron, torus, cube; scale 1.8..6.2; opacity "
         "0.12..0.26; spread 95x70x42; wrap X at +/-56; float amp 4.2) "
         "plus 240 vertex-colored particles (size 0.38, opacity 0.55) "
         "in FogExp2 matched to --color-bg. Pause on document.hidden and "
         "update palette on cv:themechange across all 5 themes.")
    :media/negative-constraints three-negatives}
   {:media/id :embedding-sphere
    :media/kind :threejs-scene
    :media/slot "#embedding-map (Three.js sole spherical graph renderer)"
    :media/aspect-ratio "4:3"
    :media/theme-vars ["--embedding-company" "--embedding-education"
                       "--embedding-skill" "--color-surface-sunken"]
    :media/stage-3d? true
    :media/reduced-motion? true
    :media/prompt
    (str "Render the 256d EmbeddingGemma 2 -> 3D cosine UMAP centered "
         "unit-sphere graph directly in Three.js (no Cosmograph). Draw a "
         "translucent wireframe guide sphere, radial-gradient CanvasTexture "
         "glowing Sprites sized by type (education > company > skill), and "
         "vertex-colored LineSegments weighted by cosine similarity. Support "
         "orbit drag, scroll/pinch/button/keyboard zoom (radius 2.4..22.0), "
         "reset/focus camera, :type vs :spherical hue coloring, raycast "
         "hover/click picking, ResizeObserver, and IntersectionObserver.")
    :media/negative-constraints three-negatives}
   {:media/id :skill-category-logos
    :media/kind :svg-logo
    :media/slot "skill-logo (48x48px cards in src/cv/logos.cljs)"
    :media/aspect-ratio "1:1"
    :media/theme-vars shared-theme-vars
    :media/animation-classes ["logo-bar-1" "logo-bar-2" "logo-bar-3"
                              "logo-pulse" "logo-bracket-l" "logo-bracket-r"
                              "logo-meridian" "logo-heartbeat"
                              "logo-spin-slow"]
    :media/stage-3d? false
    :media/reduced-motion? true
    :media/prompt
    (str "Generate 4 crisp animated inline SVG badges (viewBox='0 0 48 48', "
         "rx=12): data-analysis (ascending gradient bars + trendline), "
         "software-engineering (animated code brackets + slash), languages "
         "(globe meridian + pulsing beacon), and personality (heart + slow "
         "orbiting nodes). Hook motion to .logo-* CSS classes with "
         "transform-box: fill-box and hover scale elevation.")
    :media/negative-constraints svg-negatives}
   {:media/id :prog-lang-logos
    :media/kind :svg-logo
    :media/slot "prog-identity (40x40px badges in src/cv/logos.cljs)"
    :media/aspect-ratio "1:1"
    :media/theme-vars shared-theme-vars
    :media/animation-classes ["logo-float" "logo-float-rev"]
    :media/stage-3d? false
    :media/reduced-motion? true
    :media/prompt
    (str "Generate 9 compact inline SVG badges (viewBox='0 0 40 40', rx=10) "
         "for programming languages (R, Python, VBA/Excel, C++, JavaScript, "
         "SQL, LaTeX, Clojure(Script), Matlab) using distinct multi-stop "
         "gradients, crisp geometric glyphs, and subtle .logo-float "
         "keyframe bobbing paused under prefers-reduced-motion.")
    :media/negative-constraints svg-negatives}
   {:media/id :trait-cards-3d
    :media/kind :svg-inline
    :media/slot "about-card-media (Authentic/Helpful/Sound, 400x200, 11rem)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/animation-classes ["ill-prism-3d" "ill-ray-pulse" "ill-pulse-glow"
                              "ill-orbit-a" "ill-orbit-b" "ill-heart-l"
                              "ill-heart-r" "ill-beacon-swing" "ill-wave-a"
                              "ill-wave-b" "ill-tower-3d" "ill-twinkle"]
    :media/stage-3d? true
    :media/reduced-motion? true
    :media/prompt
    (str "Generate 3 layered inline SVG banners (viewBox='0 0 400 200', "
         "preserveAspectRatio='xMidYMid slice') mounted inside 3D CSS "
         "stage frames (.card-media-stage, .card-media-ring-3d, "
         ".card-media-shine): Authentic (refracting glass prism + spectrum "
         "rays), Helpful (interlocking hearts + dual orbital rings), and "
         "Sound (lighthouse beacon + rhythmic wave layers). Prefer CSS "
         "custom properties or dual-tone theme palettes with high contrast "
         "in all 5 themes.")
    :media/negative-constraints svg-negatives}
   {:media/id :lang-banners-3d
    :media/kind :svg-inline
    :media/slot "lang-card-media (FR/EN/DE/VI, 400x200, 9rem)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/animation-classes ["ill-twinkle" "ill-pulse-glow"]
    :media/stage-3d? true
    :media/reduced-motion? true
    :media/prompt
    (str "Generate 4 cohesive 3D-framed inline SVG banners (viewBox='0 0 "
         "400 200') for French (spire + curved tricolor bands), English "
         "(clock tower + radial rays), German (six-column neoclassical gate "
         "+ horizon waves), and Vietnamese (five-point golden star + lotus "
         "petals). Wrap inside .card-media-stage with subtle hover shine "
         "and motion disabled under prefers-reduced-motion.")
    :media/negative-constraints svg-negatives}
   {:media/id :edu-banners
    :media/kind :svg-inline
    :media/slot "edu-banner (ETH Zurich/UdeM/EPFL, 800x400, 13rem)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/stage-3d? true
    :media/reduced-motion? true
    :media/prompt
    (str "Generate 3 layered architectural inline SVG banners (viewBox="
         "'0 0 800 400') replacing raster campus photos: ETH Zurich "
         "(neoclassical cupola + stochastic grid sky), UdeM (hillside "
         "tower + bivariate copula contours), and EPFL (wave-roof arches "
         "+ finite-element mesh). Reserve lower 32% with a dark scrim "
         "gradient for legible white title overlays.")
    :media/negative-constraints svg-negatives}
   {:media/id :org-logo-badge
    :media/kind :svg-logo
    :media/slot "company-logo (48x48px and 40x40px, 1:1 badge frame)"
    :media/aspect-ratio "1:1"
    :media/theme-vars ["--color-primary" "--color-primary-soft"
                       "--color-surface"]
    :media/stage-3d? false
    :media/reduced-motion? true
    :media/prompt
    (str "Provide a minimal geometric SVG monogram frame (viewBox='0 0 48 "
         "48') for organizations lacking an official SVG mark, preserving "
         "official vector logos (e.g. zkb.svg) unmodified where available.")
    :media/negative-constraints svg-negatives}])

(defn validate-media-spec
  "Validate one MediaAssetSpec map via Malli."
  [spec]
  (schema/validate web-cv/MediaAssetSpec spec))

(defn valid-media-specs?
  "Return true when all entries in media-specs conform to MediaAssetSpec."
  []
  (every? #(schema/valid? web-cv/MediaAssetSpec %) media-specs))

(defn format-constraints
  "Render bullet lines for SVG or Three.js negative constraints."
  [spec]
  (->> (:media/negative-constraints spec)
       (map #(str "- " %))
       (str/join "\n")))

(defn build-media-prompt
  "Build an optimal generation prompt string for a MediaAssetSpec entry."
  ([spec] (build-media-prompt spec {}))
  ([spec {:keys [theme] :or {theme "gemini"}}]
   (let [pal (get theme-palettes theme (get theme-palettes "gemini"))
         vars-str (str/join ", " (:media/theme-vars spec))
         anim-str (when (seq (:media/animation-classes spec))
                    (str "Animation classes: "
                         (str/join ", " (:media/animation-classes spec))
                         "\n"))]
     (str "Target: " (name (:media/kind spec))
          " (" (:media/aspect-ratio spec) ") — " (:media/slot spec) "\n"
          "Reference theme (" theme "): primary=" (:primary pal)
          ", accent=" (:accent pal) ", bg=" (:bg pal) "\n"
          "Theme CSS vars: " vars-str "\n"
          anim-str
          "3D card stage: " (boolean (:media/stage-3d? spec)) "\n"
          "Reduced motion: MANDATORY (prefers-reduced-motion: reduce)\n\n"
          "Prompt:\n" (:media/prompt spec) "\n\n"
          "Hard constraints:\n" (format-constraints spec)))))

(defn prompt-by-id
  "Lookup a media spec by :media/id and render its optimal prompt."
  ([media-id] (prompt-by-id media-id {}))
  ([media-id opts]
   (when-let [spec (some #(when (= media-id (:media/id %)) %) media-specs)]
     (build-media-prompt spec opts))))
