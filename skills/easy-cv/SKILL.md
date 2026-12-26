---
name: easy-cv
description: >-
  Run, automate, validate, convert, solve, and render local-first CVs with
  davidpham87/easy-cv through its headless Babashka (`bb cli`) and JVM
  Clojure (`clojure -M:cli`) CLI. Covers EDN, YAML, JSON-LD, BibTeX,
  CSL-JSON, and web-cv interop, DataScript multi-CV solving, Malli/JSON
  Schema export, HoneySQL DDL, LLM extraction prompts, and test workflows.
---
# easy-cv

Headless CLI and agent workflow for `davidpham87/easy-cv`, a local-first
ClojureScript/Clojure CV fact archive and multi-format renderer.

## When to Activate

- Validating, converting, or rendering CV files (`edn`, `yaml`, `json-ld`,
  `bibtex`, `csl-json`, `web-cv`, `html`, `site`, `latex`, `markdown`).
- Generating sample multi-role CV archives (`profile`) or solving targeted
  CV views (`list-cvs`, `solve`) from a fact archive.
- Exporting Malli / JSON Schema specs, HoneySQL v2 DDL, format guides, or
  LLM PDF-to-CV extraction prompts.
- Running `easy-cv` unit, PBT, or Playwright E2E checks.

## 1. Runtime Split (Babashka vs JVM Clojure)

`src/easy_cv/cli.clj` shares one entrypoint across both runtimes:

- **Native on both `bb cli` and `clojure -M:cli`** (fast startup in `bb`):
  `help`, `validate`, `convert`, `render`, `export-schema`, `export-sql`,
  `prompt`, `profile`.
- **JVM Clojure / DataScript** (`bb cli` delegates automatically to
  `clojure -M:cli` because DataScript uses `deftype` patterns unsupported
  by Babashka/SCI):
  `list-cvs`, `solve`.

Never add `#?(:bb ...)` forks of DataScript inside `src/easy_cv/core/`.
Keep the boundary strictly inside `cli.clj` and `bb.edn`.

## 2. CLI Reference

Run commands from the `easy-cv` repository root using either `bb cli` or
`clojure -M:cli`:

| Command | Key Flags | Output | Runtime |
| --- | --- | --- | --- |
| `help` | — | Usage text | Native (`bb`/JVM) |
| `validate` | `--format <fmt> [--file <p>] [--target <t>]` | EDN status | Native |
| `convert` | `--from <fmt> --to <fmt> [--file <p>] [--out <p>]` | Target fmt | Native |
| `render` | `--format <r> [--from <fmt>] [--file <p>] [--out <p>]` | Rendered CV | Native |
| `export-schema` | `[--format <edn\|json>] [--out <p>]` | Schema bundle | Native |
| `export-sql` | `[--out <p>]` | SQLite DDL | Native |
| `prompt` | `[--kind <pdf-to-cv\|format-guide>] [--target-format <f>] [--role-focus <s>]` | Prompt/guide | Native |
| `profile` | `--tier <tier> [--seed <n>] [--out <p>]` | Archive EDN | Native |
| `list-cvs` | `--file <archive.edn>` | CV config list | JVM (`bb` delegates) |
| `solve` | `--file <archive.edn> [--cv-id <id>] [--format <r\|edn>] [--out <p>]` | Solved CV | JVM (`bb` delegates) |

Supported values:
- **Input/convert formats**: `edn`, `yaml`, `json-ld`, `bibtex`,
  `csl-json`, `web-cv`.
- **Render formats**: `html`, `site`, `latex`, `markdown`, `json-ld`,
  `web-cv`.
- **`validate --target`**: `cv` (`CanonicalCV`), `config` (`CVConfig`),
  `person` (`Person`), `facts` (`[:vector :map]`).
- **`profile --tier`**: `academic-prof`, `staff-multi-role`,
  `research-director`, `civil-engineer`, `investment-banker`,
  `aerospace-engineer`.
- **`--out` behavior**: directory for `site` (all site files) and `latex`
  (`cv.tex` + `refs.bib`); file path for single-string outputs. Omit
  `--file` to read from `stdin`. Omit `--out` to write to `stdout`.

## 3. Standard Agent Workflow

1. **Inspect schema or prompt** (when extracting from raw PDF/text):
   ```bash
   bb cli prompt --target-format edn --role-focus "Staff Engineer"
   bb cli export-schema --format edn
   ```
2. **Generate or load an archive**:
   ```bash
   bb cli profile --tier staff-multi-role --seed 42 --out archive.edn
   bb cli list-cvs --file archive.edn
   ```
3. **Solve and render targeted CV**:
   ```bash
   bb cli solve --file archive.edn --cv-id staff-architecture \
     --format edn --out cv.edn
   bb cli validate --format edn --target cv --file cv.edn
   bb cli render --format markdown --file cv.edn --out cv.md
   bb cli solve --file archive.edn --format latex --out out/tex
   ```
4. **Convert for downstream consumers**:
   ```bash
   bb cli convert --from edn --to json-ld --file cv.edn --out cv.jsonld
   bb cli convert --from edn --to yaml --file cv.edn --out cv.yaml
   clojure -M:cli render --format html --file cv.edn --out cv.html
   ```
5. **Compile PDF** (optional external step): run `pdflatex`/`tectonic` on
   `out/tex/cv.tex` when installed, or use the browser app's BusyTeX WASM
   or React-PDF renderer.

## 4. Verification & Pitfalls

- **Unit + PBT tests**:
  - Targeted CLI suite: `clojure -M:test -n easy-cv.cli-test`
  - Full Clojure suite: `clojure -M:test`
  - Full CLJ + CLJS suite: `bb test`
- **Browser E2E tests**: `npm run test:e2e` (requires `npm run latex:assets`
  for BusyTeX WASM tests).
- **Maven Central HTTP 429**: if `clojure` or `shadow-cljs` fails with
  `HTTP Status: 429`, configure an Aliyun mirror for `central` (not `*`) in
  `~/.m2/settings.xml`.
- **Archive input shape**: `list-cvs` and `solve` accept either an archive
  map containing `:archive/tx-data` or a plain vector of fact maps.
- **Line & function hygiene**: keep Markdown/code <= 80 chars/line and
  Clojure functions <= 20 lines.
