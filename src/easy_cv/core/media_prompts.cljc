(ns easy-cv.core.media-prompts
  "Optimal SVG and Three.js media prompt catalog and builder for the CV site."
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
   "No hard-coded opaque white/black backgrounds that break dark themes"
   "No text clipped near edges; keep >=10% safe padding"
   "Avoid gratuitous filter blur bloat that slows scroll repaints"])

(def ^:private three-negatives
  ["No barrel import from 'three'; import only 'three/src/*'"
   "No external HDR/texture downloads or network fetches"
   "No unthrottled animation when prefers-reduced-motion: reduce"
   "No memory leaks: dispose geometries, materials, textures, listeners"
   "No DPR > 2.0 on high-density displays"])

(def media-specs
  "Canonical catalog of SVG and Three.js media specs replacing raster assets."
  [{:media/id :hero-emblem
    :media/kind :threejs-scene
    :media/slot "hero-photo-wrapper (256x256px, 1:1 rounded square)"
    :media/aspect-ratio "1:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Create a compact procedural Three.js hero centerpiece inside a "
         "1:1 rounded container replacing a static portrait photo. Compose "
         "a nested geodesic polyhedron core (IcosahedronGeometry detail 1) "
         "wrapped by two tilted toroidal data rings (TorusGeometry) and a "
         "subtle 120-point spherical particle halo using additive blending. "
         "Drive slow harmonic rotation and pointer-parallax damping; bind "
         "all colors to CSS vars (--color-primary, --color-accent) and "
         "refresh on the cv:themechange event. Render a crisp static SVG "
         "fallback when WebGL is unavailable or prefers-reduced-motion is "
         "enabled.")
    :media/negative-constraints three-negatives}
   {:media/id :ambient-background
    :media/kind :threejs-scene
    :media/slot "#bg-canvas (full-viewport 100vw x 100vh fixed backdrop)"
    :media/aspect-ratio "16:9"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Upgrade the full-viewport Three.js #bg-canvas backdrop into a "
         "depth-layered mathematical field: 24 low-opacity wireframe "
         "Platonic solids (icosahedron, octahedron, tetrahedron, torus, "
         "cube) plus a 200-particle BufferGeometry field bathed in "
         "FogExp2 matched to --color-bg. Add subtle sinusoidal breathing "
         "drift, horizontal wraparound, gentle camera Lissajous sway, and "
         "instant palette updates on cv:themechange across all 5 themes. "
         "Pause automatically when document.hidden is true.")
    :media/negative-constraints three-negatives}
   {:media/id :embedding-sphere
    :media/kind :threejs-scene
    :media/slot "#embedding-map (Cosmograph primary + Three.js fallback)"
    :media/aspect-ratio "4:3"
    :media/theme-vars ["--embedding-company" "--embedding-education"
                       "--embedding-skill" "--color-surface-sunken"]
    :media/reduced-motion? true
    :media/prompt
    (str "Design a GPU-friendly Three.js spherical embedding graph matching "
         "the 256d EmbeddingGemma 2 -> 3D cosine UMAP unit-sphere layout. "
         "Render a translucent latitude/longitude wireframe guide sphere, "
         "radial-gradient CanvasTexture glowing node sprites scaled by "
         "entity type (education > company > skill), and vertex-colored "
         "LineSegments weighted by cosine similarity. Support both :type "
         "and :spherical (longitude-hue/latitude-lightness) color modes, "
         "smooth orbit drag, raycast hover/click picking, ResizeObserver, "
         "and IntersectionObserver auto-pause off-screen.")
    :media/negative-constraints three-negatives}
   {:media/id :edu-ethz
    :media/kind :svg-inline
    :media/slot "edu-banner (ETH Zurich card, height 13rem, ~2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a detailed layered inline SVG architectural illustration "
         "(viewBox='0 0 800 400', preserveAspectRatio='xMidYMid slice') of "
         "an alpine neoclassical university cupola rising above stepped "
         "terraces and a subtle contour-plot / stochastic-grid sky, evoking "
         "applied mathematics and statistical research in Zurich. Reserve "
         "the bottom 32% with a soft dark scrim gradient for legible card "
         "title overlay. Use semantic layer groups (<g id='sky|grid|"
         "architecture|foreground'>) and CSS custom properties.")
    :media/negative-constraints svg-negatives}
   {:media/id :edu-udem
    :media/kind :svg-inline
    :media/slot "edu-banner (University of Montreal card, height 13rem, ~2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a detailed layered inline SVG architectural illustration "
         "(viewBox='0 0 800 400') depicting a modernist hillside tower "
         "framed by stylized maple foliage silhouettes and overlaid with "
         "subtle bivariate copula contour lines and tail-dependence scatter "
         "arcs in the sky. Keep the lower 32% calm and darkened via a "
         "vertical scrim for white caption legibility.")
    :media/negative-constraints svg-negatives}
   {:media/id :edu-epfl
    :media/kind :svg-inline
    :media/slot "edu-banner (EPFL Lausanne card, height 13rem, ~2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a detailed layered inline SVG architectural illustration "
         "(viewBox='0 0 800 400') capturing sweeping curved wave-roof "
         "arches over a lakeside alpine horizon, interwoven with a crisp "
         "finite-element triangular mesh and subtle PDE wave-equation "
         "isolines. Use CSS variables for full light/dark theme adaptation "
         "and a lower scrim for card title contrast.")
    :media/negative-constraints svg-negatives}
   {:media/id :trait-authentic
    :media/kind :svg-inline
    :media/slot "about-card-media (Authentic, height 11rem, 2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a high-craft geometric inline SVG (viewBox='0 0 400 200') "
         "symbolizing authenticity: a faceted optical glass prism splitting "
         "one crisp incoming ray into clean, aligned harmonic beams with "
         "exact internal refraction lines, concentric focal rings, and "
         "subtle micro-dust motes. Add optional gentle CSS opacity pulse "
         "disabled under prefers-reduced-motion.")
    :media/negative-constraints svg-negatives}
   {:media/id :trait-helpful
    :media/kind :svg-inline
    :media/slot "about-card-media (Helpful, height 11rem, 2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a high-craft geometric inline SVG (viewBox='0 0 400 200') "
         "symbolizing helpfulness and mentorship: two interlocking balanced "
         "forms at the center of an orbital collaboration graph with dashed "
         "meridian arcs, connected satellite nodes, and warm translucent "
         "depth layering driven purely by --color-primary and --color-accent.")
    :media/negative-constraints svg-negatives}
   {:media/id :trait-sound
    :media/kind :svg-inline
    :media/slot "about-card-media (Sound judgment, height 11rem, 2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a high-craft geometric inline SVG (viewBox='0 0 400 200') "
         "symbolizing sound judgment: a minimalist architectural lighthouse "
         "casting crisp dual sweeping beams over rhythmic Bezier sea waves "
         "and calibration horizon ticks, with delicate starfield vertices "
         "and layered beam gradients referencing CSS custom properties.")
    :media/negative-constraints svg-negatives}
   {:media/id :lang-banners
    :media/kind :svg-inline
    :media/slot "lang-card-media (French/English/German/Vietnamese, 2:1)"
    :media/aspect-ratio "2:1"
    :media/theme-vars shared-theme-vars
    :media/reduced-motion? true
    :media/prompt
    (str "Generate a cohesive 4-card inline SVG series (viewBox='0 0 400 "
         "200', height 9rem) pairing iconic architectural/cultural geometry "
         "with delicate typographic grid lines and muted theme-safe washes: "
         "(1) French: lattice spire & Seine arch curves, (2) English: clock "
         "tower dial & radial rays, (3) German: neoclassical six-column "
         "gate & harmonic waves, (4) Vietnamese: five-point golden star & "
         "layered lotus geometry. Bind structural strokes to --color-primary "
         "and keep accent washes <=22% opacity so all 5 themes stay legible.")
    :media/negative-constraints svg-negatives}
   {:media/id :org-logo-badge
    :media/kind :svg-logo
    :media/slot "company-logo (48x48px and 40x40px, 1:1 badge frame)"
    :media/aspect-ratio "1:1"
    :media/theme-vars ["--color-primary" "--color-primary-soft"
                       "--color-surface"]
    :media/reduced-motion? true
    :media/prompt
    (str "Provide a minimal geometric SVG monogram frame (viewBox='0 0 48 "
         "48') for organizations lacking an official vector mark, rendering "
         "crisp initials inside a rounded subtle-bordered badge with exact "
         "optical centering and high contrast in light and dark themes. "
         "Preserve official SVG marks (e.g. zkb.svg) unmodified where "
         "available.")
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
         neg-str (format-constraints spec)]
     (str "Target: " (name (:media/kind spec))
          " (" (:media/aspect-ratio spec) ") — " (:media/slot spec) "\n"
          "Reference theme (" theme "): primary=" (:primary pal)
          ", accent=" (:accent pal) ", bg=" (:bg pal) "\n"
          "Theme CSS vars: " vars-str "\n"
          "Reduced motion: " (if (:media/reduced-motion? spec)
                               "MANDATORY (prefers-reduced-motion: reduce)"
                               "Optional") "\n\n"
          "Prompt:\n" (:media/prompt spec) "\n\n"
          "Hard constraints:\n" neg-str))))

(defn prompt-by-id
  "Lookup a media spec by :media/id and render its optimal prompt."
  ([media-id] (prompt-by-id media-id {}))
  ([media-id opts]
   (when-let [spec (some #(when (= media-id (:media/id %)) %) media-specs)]
     (build-media-prompt spec opts))))
