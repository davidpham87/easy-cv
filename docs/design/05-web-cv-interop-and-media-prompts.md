# 05: CV Website Interop Contract & SVG / Three.js Media Prompts

This document defines the data requirements, declarative Malli schemas
(`easy-cv.core.web-cv`), lossless adapters (`easy-cv.core.web-cv-adapter`),
and PR #17-aligned media prompts (`easy-cv.core.media-prompts`) bridging
**Easy CV** and **davidpham87.github.io** (`4b6384e`).

## 1. Bidirectional Data Flow

```text
+-----------------------+                        +--------------------------+
|       Easy CV         |                        |  davidpham87.github.io   |
|  DataScript + Malli   |                        |  scripts/generate-cv.mjs |
+-----------------------+                        +--------------------------+
|  CanonicalCV (IR)     |-- :web-cv render ----->|  data/cv.config.json     |
|                       |-- compiled view ------>|  data/cv.generated.json  |
|  DataScript Facts     |<-- config->facts ------|  (lossless + :cv/config) |
|  Schema.org JSON-LD   |<== cv.jsonld =========>|  data/embedding-map.json |
+-----------------------+                        +--------------------------+
```

## 2. CV Website Inputs & Compiled Outputs

`scripts/generate-cv.mjs` validates `data/cv.config.json` and emits
`data/cv.generated.json` (runtime view model) and `data/cv.jsonld`.
`scripts/generate-embeddings.mjs` emits `data/embedding-cache.json` and
`data/embedding-map.json` (256d symmetric signed `int8`, 3D cosine UMAP).

| Key | Type | Notes |
| --- | --- | --- |
| `cv/id` | UUID / string | Required; unique target id |
| `cv/title` | String | Required page title |
| `cv/schema-version` | Positive int | Currently `1` |
| `cv/style` | Map | `theme`, `layout`, `font`, `available-themes` |
| `cv/person` | Map | Adds `person/job-title` and structured `links` |
| `cv/hero` | Map (optional) | `greeting`, `title`, `photo`, `photoBadge` |
| `cv/organizations` | Vector | `item/uuid`, `org/id`, `short-name`, `logo` |
| `cv/history` | Vector | `work`, `education`, `credential`; org UUID |
| `cv/skill-categories` | Map (optional) | `title`, `subheader` per category |
| `cv/skills` | Vector | `expertise`, `programming`, `competency` |
| `cv/sections` | Vector | Section metadata (`eyebrow`, `title`, `nav-label`) |
| `cv/section-order` | Vector | Unique ids matching `cv/sections` |
| `cv/embedding` | Map | `dimension=256`, `dtype=int8`, 3D cosine UMAP |
| `cv/media` | Vector (optional) | Accreted `MediaAssetSpec` entries |

## 3. Declarative Malli Codecs & Integration

- `easy-cv.core.web-cv`: defines open schemas (`WebCVConfig`,
  `WebGeneratedCV`, `EmbeddingMap`, `MediaAssetSpec`), compiles
  `encode-web-config` / `decode-web-config` via `m/encoder` + `m/decoder`
  over `mt/transformer` (`web-key-transformer` + `mt/json-transformer`),
  and exports `web-config-json-schema` via `malli.json-schema/transform`.
- `easy-cv.core.web-cv-adapter`:
  - `canonical->web-config` uses deterministic `.cljc` UUIDs (idempotent).
  - `config->facts` is lossless by default (no silent 160-char truncation,
    preserves all extended attributes, emits a `:cv/config` fact). Pass
    `{:clip-highlights? true}` when enforcing legacy 160-char limits.
  - `web-config->generated-view` compiles `WebCVConfig` directly into
    `WebGeneratedCV` (`data/cv.generated.json`, preserving `:plateform`).
- `easy-cv.core.io` & `easy-cv.core.render`: both support `:web-cv`.
- `easy-cv.core.schema/ds-schema`: accreted optional website attributes.

## 4. Website Visual Layout & PR #17 Media Slots

```text
+------------------------------------------------------------------------+
| NAV: Brand  | Experience  Education  Skills  3D map  About | Settings  |
+------------------------------------------------------------------------+
| HERO (1fr / auto)                       +----------------------------+ |
| [greeting pill]   Name Accent           | [:hero-emblem]  256x256    | |
| Headline & Summary                      | Three.js geodesic + rings  | |
+-----------------------------------------+----------------------------+-+
| BACKDROP: #bg-canvas [:ambient-background] 28 wireframes, 240 pts      |
+------------------------------------------------------------------------+
| ABOUT / HOW I WORK (3D stage)    | LANGUAGES (3D stage)                |
| [:trait-cards-3d] 400x200 SVG    | [:lang-banners-3d] 400x200 SVG      |
+----------------------------------+-------------------------------------+
| SKILLS: [:skill-category-logos] 4x 48x48 animated SVG (logos.cljs)     |
| PROG:   [:prog-lang-logos]      9x 40x40 animated SVG (logos.cljs)     |
+------------------------------------------------------------------------+
| EXPERIENCE: [:org-logo-badge]   48x48 SVG monogram / official mark     |
| EDUCATION:  [:edu-banners]      3x 800x400 (2:1) layered SVG banners   |
| MAP:        [:embedding-sphere] Three.js unit sphere (no Cosmograph)   |
+------------------------------------------------------------------------+
```

All media prompts in `src/easy_cv/core/media_prompts.cljc` enforce:
- Tree-shaken `three/src/*` imports (no Cosmograph, `DPR <= 2.0`),
  `FogExp2` synced to `--color-bg`, `cv:themechange` refresh, full GPU
  disposal, and `prefers-reduced-motion: reduce` fallback.
- Inline SVGs with CSS custom properties, `.logo-*` / `.ill-*` animation
  hooks gated on `prefers-reduced-motion`, `>=10%` safe padding, and zero
  raster data URIs or external CDN assets.
