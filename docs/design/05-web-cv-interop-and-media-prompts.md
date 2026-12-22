# 05: CV Website Interop Contract & SVG / Three.js Media Prompts

This document defines the exact data requirements, bidirectional Malli
schemas (`easy-cv.core.web-cv`), and SVG/Three.js media prompt catalog
(`easy-cv.core.media-prompts`) bridging **Easy CV** and the personal CV
website (**davidpham87.github.io**).

## 1. Bidirectional Data Flow

```text
+-----------------------+                        +--------------------------+
|       Easy CV         |                        |  davidpham87.github.io   |
|  DataScript + Malli   |                        |  scripts/generate-cv.mjs |
+-----------------------+                        +--------------------------+
|  CanonicalCV (IR)     |-- canonical->web ----->|  data/cv.config.json     |
|  DataScript Facts     |<-- config->facts ------|  (single source of truth)|
|  Schema.org JSON-LD   |<== cv.jsonld =========>|  data/cv.generated.json  |
+-----------------------+                        |  data/embedding-map.json |
                                                 +--------------------------+
```

## 2. CV Website Input Data (`data/cv.config.json`)

The website generator (`scripts/generate-cv.mjs` + `scripts/cv-schema.mjs`)
reads a single JSON config and outputs `data/cv.generated.json` (runtime
view model) and `data/cv.jsonld` (Schema.org `Person` graph). Embeddings
are generated offline by `scripts/generate-embeddings.mjs` into
`data/embedding-cache.json` and `data/embedding-map.json`.

| Key | Type | Notes |
| --- | --- | --- |
| `cv/id` | UUID string / slug | Required; unique target id |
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

### Contract Differences Resolved by `easy-cv.core.web-cv`

1. **History types**: website adds `:credential` (mapped to `:education` +
   `:credential` tag in `config->facts`).
2. **Person links**: website uses `{:label :url :icon}` maps; Easy CV uses
   URL strings (`web-link->str` normalizes on import).
3. **Highlights**: website stores markdown strings up to >160 chars; Easy CV
   stores `HistoryHighlight` maps (`clip-highlight` preserves 160-char rule).
4. **Skill levels & years**: website mixes strings, `nil`, ints (`0..100`),
   and floats (`0.5`, `0.8`).
5. **Sections**: website `cv/sections` holds display metadata, distinct from
   `CanonicalCV`'s item-container sections.
6. **Nullable JSON keys**: `end-date`, `nav-label`, `verification-url`,
   `packages`, `projects`, and `url` accept explicit `null` (`:maybe`).

## 3. Website Visual Layout & Media Slots (SVG / Three.js)

```text
+------------------------------------------------------------------------+
| NAV: Brand  | Experience  Education  Skills  3D map  About | Settings  |
+------------------------------------------------------------------------+
| HERO (1fr / auto)                       +----------------------------+ |
| [greeting pill]   Name Accent           | [:hero-emblem]  256x256    | |
| Headline & Summary                      | Three.js geodesic + rings  | |
| [Primary CTA] [Secondary CTA]           | (1:1 rounded, SVG fallback)| |
+-----------------------------------------+----------------------------+-+
| BACKDROP: #bg-canvas  [:ambient-background]                            |
| Fixed full-viewport Three.js (24 wireframes + 200 pts, FogExp2)        |
+------------------------------------------------------------------------+
| ABOUT / HOW I WORK (carousel)    | LANGUAGES (carousel)                |
| +------------------------------+ | +---------------------------------+ |
| | [:trait-authentic/helpful/   | | | [:lang-banners]  400x200 (2:1)  | |
| |  sound]  400x200 (2:1, 11rem)| | | French/English/German/Vietnamese| |
| +------------------------------+ | +---------------------------------+ |
+----------------------------------+-------------------------------------+
| EXPERIENCE timeline: [:org-logo-badge] 48x48px (1:1) SVG/official mark |
+------------------------------------------------------------------------+
| EDUCATION carousel:  [:edu-ethz / :edu-udem / :edu-epfl] 800x400 (2:1) |
+------------------------------------------------------------------------+
| EMBEDDING MAP: [:embedding-sphere] Cosmograph + Three.js 3D unit sphere|
+------------------------------------------------------------------------+
```

## 4. Optimal Media Prompt Principles

All media prompts live in `src/easy_cv/core/media_prompts.cljc` and replace
static raster images with lightweight, theme-reactive code assets:

- **Inline SVG** (`:svg-inline`, `:svg-logo`): bind fills/strokes to CSS
  custom properties (`--color-primary`, `--color-primary-soft`,
  `--color-accent`, `--color-surface`, `--color-surface-sunken`,
  `--color-text`), use semantic `<g>` layers, keep `>=10%` safe padding,
  and avoid raster data URIs or external CDN URLs.
- **Three.js WebGL** (`:threejs-scene`): import only `three/src/*`, cap
  DPR `<= 2.0`, react to `cv:themechange`, honor
  `prefers-reduced-motion: reduce`, pause when `document.hidden`, and
  dispose all GPU buffers/listeners on unmount.
- **Five themes**: `gemini`, `apple`, `cyberpunk`, `mono`, and `sunset`
  (palettes extracted from `davidpham87.github.io/css/modern.css`).
