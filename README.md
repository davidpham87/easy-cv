# Easy CV: your CV as a collection of facts

[![Live Demo](https://img.shields.io/badge/Live%20Demo-GitHub%20Pages-2563eb?style=for-the-badge&logo=github)](https://davidpham87.github.io/easy-cv/)
[![Local-First](https://img.shields.io/badge/Privacy-100%25%20Local--First-059669?style=for-the-badge)](https://davidpham87.github.io/easy-cv/)

> **Try it live in your browser:** [https://davidpham87.github.io/easy-cv/](https://davidpham87.github.io/easy-cv/) — no backend, local by default, with optional user-owned Google Drive backups.

## Visual Tour

### End-to-End Desktop Workflow
*Archive Graph inspection → Multi-CV Solver → Live Sheet color & style personalization → Local-First AI Studio job tailoring*

![Easy CV Desktop Workflow](docs/assets/demo-workflow.gif)

### Feature Gallery

#### 1. Fact Archive & Knowledge Network Graph
Explore your entire professional history as structured, tagged facts with an interactive Knowledge Network Graph and Live EDN/JSON/YAML Inspector.

![Fact Archive and Knowledge Network Graph](docs/assets/archive-graph.gif)

#### 2. Multi-CV Solver
Maintain multiple targeted CVs from a single source of truth with deterministic include/exclude rules, section ordering, and per-CV overrides.

![Multi-CV Solver Workspace](docs/assets/solver-workspace.gif)

#### 3. Preview, Live Sheet & Colored Exports
Customize design presets, layouts, typography, and color palettes in real time — then print the Live Sheet, export standalone printable HTML, generate colored PDFs via `@react-pdf/renderer`, or compile LaTeX to PDF in-browser with BusyTeX WASM.

![Preview and Live Sheet with Color Palettes](docs/assets/preview-livesheet.gif)

#### 4. Local-First AI Studio (Chrome Built-in AI, Gemma 4 & EmbeddingGemma 2)
Tailor your CV to a pasted or uploaded job offer completely offline in your browser using **Chrome Built-in AI (Gemini Nano)**, Gemma 4 (WebGPU/WASM), SmolLM2 (mobile-safe), MediaPipe DecisionMaker / EmbeddingGemma 2, and instant local BM25 scoring — with deterministic tool calls and a side-by-side Live Adapted CV.

![Local-First AI Studio](docs/assets/ai-studio.gif)

#### 5. Mobile-Responsive Experience
Full mobile layout (`390×844` and up) with a Material 3 slide-over navigation drawer, quick theme switcher, and segmented tabbed panels.

| Mobile Walkthrough | Responsive Split Tabs |
| :---: | :---: |
| ![Mobile Navigation and Tabs Walkthrough](docs/assets/demo-mobile.gif) | ![Mobile Responsive Split Tabs](docs/assets/mobile-responsive.gif) |

---

## Key Features

- **Fact Archive + Knowledge Network Graph**: Model education, work experience, projects, skills, publications (BibTeX), organizations, and hobbies as structured facts in an in-browser DataScript database persisted locally via SQLite WASM / OPFS. Inspect and edit facts live in EDN, JSON, or YAML, filter by tags, and capture epochal snapshots.
- **Reusable Projects + Optional Google Drive Storage**: Describe projects with highlights, primary and labeled HTTP(S) links, dates, and skills. Save parsed facts or the full archive as versioned EDN in your own Drive, then load it into the editor for review and reuse—without a backend or stored client secret. See the [Drive persistence design](docs/design/05-google-drive-persistence.md).
- **Multi-CV Solver**: Define multiple CV targets (e.g., *Staff Backend CV*, *Academic CV*, *CS Student & Intern CV*) over the same archive. Toggle facts on/off, reorder sections, and apply per-CV text overrides without duplicating your history.
- **Live Sheet, Printable HTML, Colored React-PDF & BusyTeX LaTeX WASM**:
  - One-click style bundles (`material-pro`, `zenburn-dev`, `academic-cv`, `exec-brief`, `student-tech`, `minimal-cv`), curated color palettes, and custom hex color pickers.
  - **Live Sheet** action bar for direct printing (`Print Live Sheet`), standalone `Export Printable HTML`, and vector `Export Colored PDF` (`@react-pdf/renderer`).
  - Built-in **LaTeX Studio** with in-browser **BusyTeX WASM** compilation to PDF, plus Markdown, HTML, EDN, JSON, and YAML exports.
- **Local-First AI Studio (`#/ai`)**:
  - Supports **Chrome Built-in AI (Gemini Nano)** via the browser Prompt API alongside **Gemma 4** (WebGPU/WASM), **SmolLM2 360M** (mobile-safe), and **MediaPipe DecisionMaker / EmbeddingGemma 2** in a Web Worker — zero data leaves your browser.
  - Instant local BM25 / TF-IDF job-offer scoring works immediately before downloading any model weights, with deterministic tool calls that keep contact facts locked and update the Live Adapted CV side-by-side.
  - Upload resumes (PDF, DOCX, TXT, MD) or job descriptions to extract structured facts and tailor CVs.
- **Mobile-Responsive UI**: Adaptive desktop split panes and mobile segmented tabs, Material 3 slide-over navigation drawer, and Light / Dark / Paper / Zenburn themes.

---

## Why?

Writing a good CV is time-consuming.

The should be

* concise, but show you have the experience and the skills for a job
* be visually appealing, but standard to pass automatic CV screening
* personal but spotless

After spending way too much time writing my own CVs, I realize authoring a CV merges three responsibilities

1. Gathering your experience, education, skillset, and hobbies.
2. Select which facts are relevant for a job.
3. Styling your CV.

At each modification, we introduce a risk of making a mistake, placing a high burden on our minds.

However, what happens if we separate the three tasks?

1. We can invest time archiving our professional life and annotating facts such as education, hobbies, employers, skills or projects
2. Have a match between jobs and CV
3. Generate the structure of the CV with the facts, with predefined but configurable presets in multiple formats?

## Enter easy cv

This tool aims to make authoring CV *fun* and *fast* by helping you with step 1 and step 3.

Step 1 is the most time-consuming. This is why I decided to use the fastest method for entering data: a text editor and structured data.

Step 2 would require some form of LLMs, but it is out of scope for this open-source project (using LLMs requires either networking or compute power).

Given the choice of step 2, we can create a dynamic CV, and you can then have an interactive process of selecting which facts should be included or not.

Once you are happy, you can play with the style.

We include: LaTeX, HTML, PDF, Markdown, data

We guarantee;

* Your privacy, I don't collect any data.
* You are in control; data stays in your browser by default. Optional Google Drive backup goes only to your own Drive after your explicit authorization, and you should still keep independent copies.

## But AI?

You should use LLMs to help you provide the data!

I even wrote prompts to help LLMs to convert your CV into the relevant format for us, and you can use LLMs to choose which facts are relevant for a specific job.

*(Easy CV also now ships an optional, 100% browser-local AI Studio powered by Chrome Built-in AI (Gemini Nano), Gemma 4, SmolLM2, and EmbeddingGemma 2 / local BM25 so you can extract facts and tailor CVs to job offers without ever sending your data to a remote server.)*

## No Word/Doc format?!

First of all, learn LaTeX, this will save you time. Second, if you are dead set on Word or Docs, then you will have to rely on LLMs as Word and Docs do not provide an api to fill template.

---

## Development, Testing & Deployment

### Prerequisites

- **Java 21+** and **Clojure CLI** (`clojure`)
- **Node.js 20+** and **npm**

### Setup & Local Development

```bash
# Install Node dependencies (also copies SQLite WASM & runtime assets)
npm install

# Build Tailwind CSS (or run `npm run css:watch` in a second terminal)
npm run css:build

# Optional: download BusyTeX LaTeX WASM assets (~150 MB) for in-browser PDF compilation
npm run latex:assets

# Start shadow-cljs dev server with hot reload
npm run dev
```

### Testing

```bash
# Run Clojure (JVM) unit & property tests
clojure -X:test

# Compile and run ClojureScript (Node) tests
npx shadow-cljs compile test

# Compile Playwright browser E2E test suite
npm run test:e2e
```

### Production Build & Deployment

```bash
# Build optimized release bundle into public/
npm run release
```

GitHub Actions automatically runs CI (`.github/workflows/ci.yml`) on `main`/`master`/`release` and deploys `public/` (including BusyTeX LaTeX WASM assets) to **GitHub Pages** (`.github/workflows/deploy-pages.yml`) on pushes to the `release` branch or manual `workflow_dispatch`.
