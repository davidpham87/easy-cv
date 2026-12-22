# 05: Google Drive Persistence and Reusable Project Data

## Problem

Easy CV already parses EDN, YAML, JSON-LD, BibTeX, and CSL-JSON into plain
Clojure data and imports that data into its DataScript fact archive. Users need
to save those parsed facts in their own Google Drive and load them back into the
editor without running an application backend. Projects also need richer,
reusable descriptions and links that survive storage and appear in CV output.

## Decisions

### Backend-less, user-owned storage

The browser communicates directly with the Google OAuth 2.0 implicit endpoint
and the Google Drive v3 REST API. Each user supplies a public **Web OAuth client
ID** from their own Google Cloud project. Easy CV never receives a client secret,
service-account key, refresh token, or copies of the user's Drive data.

The only OAuth scope is `https://www.googleapis.com/auth/drive.file`. It limits
access to files created or opened by the app instead of granting access to all of
Drive. Authorization opens in a new tab with a cryptographically random `state`
value. The original tab listens on a `BroadcastChannel` whose name is derived
from that state. The returning tab cleans its fragment with
`history.replaceState`, forwards the response through the channel, and closes;
the original tab validates state, token, and granted scope before storing the
token. This preserves unsaved editor state and avoids OAuth opener/COOP conflicts.
Access tokens remain in a module-local memory atom, are never written to app-db,
session storage, local storage, logs, or saved files, and are discarded on
disconnect or authentication failure.

Google Cloud setup requires the Drive API, an OAuth consent screen, a Web OAuth
client, the exact Easy CV origin as an authorized JavaScript origin, and the
current page URL without its fragment as an authorized redirect URI. Public
production deployments may also require Google OAuth verification.

### One portable EDN envelope

Drive stores UTF-8 EDN rather than JSON. EDN preserves UUIDs, keywords, sets,
ordered vectors, namespaced keys, and reference values, allowing loaded data to
reuse the existing `editor/parsed->tx-data` import path without a second mapping.

```clojure
{:easy-cv/format :easy-cv/archive
 :easy-cv/schema-version 1
 :easy-cv/saved-at "2026-01-15T10:30:00Z"
 :easy-cv/facts
 [{:item/uuid #uuid "55555555-5555-4555-8555-555555555555"
   :item/type :project
   :project/name "Easy CV"
   :project/description "Local-first CV archive and solver"
   :project/start-date "2024-01"
   :project/url "https://github.com/davidpham87/easy-cv"
   :project/highlights
   [{:highlight/text "Runs entirely in the browser" :output/display? true}]
   :project/links
   [{:link/label "Documentation"
     :link/url "https://davidpham87.github.io/easy-cv/"}]}]}
```

The default file is `easy-cv-archive.edn`, tagged with the app property
`easy-cv.format=archive-v1`. Saving again updates the matching app-created file;
it does not create duplicates. Loading also accepts a bare EDN fact vector so
existing Easy CV EDN exports remain reusable.

`easy-cv.core.drive` owns envelope construction, strict boundary validation,
project normalization, and Drive query construction. It is pure `.cljc` code.
`easy-cv.fx.google-drive` owns OAuth redirects, fragment validation, fetch, and
file I/O. Re-frame events own workflow state; no network or token logic enters
renderers or the DataScript store.

### Editor workflow

The Code Editor & I/O view gains a Google Drive card with four actions:

1. **Connect** opens Google OAuth in a new tab. The original tab receives the
   validated response and remains on the same editor route with its state intact.
2. **Save Parsed Data** validates the current editor buffer, converts it with the
   existing import normalization, and saves the resulting facts.
3. **Save Archive** saves the current DataScript entities, including CV configs.
4. **Load to Editor** downloads and validates the envelope, then places its fact
   vector in the EDN editor. The user reviews it and chooses **Import to Archive**;
   loading never silently mutates the archive.

Status and error messages stay in the editor slice. A successful load reports the
fact count and source file. Missing configuration, expired tokens, absent files,
invalid EDN, unsupported schema versions, and invalid project links produce
actionable errors.

### Additive project schema

Existing `:project/name`, `:project/description`, `:project/url`, dates, and
`:project/skills` remain unchanged. Two ordered vector values are added:

- `:project/highlights`: strings or highlight maps with `:highlight/text` and
  `:output/display?`.
- `:project/links`: HTTP(S) URL strings or maps with `:link/label` and
  `:link/url`.

These vectors are single DataScript values, not entity references. This preserves
order, avoids exposing link/highlight implementation entities as archive facts,
and keeps updates as simple value replacement. `schema/project-links` combines
the legacy primary URL with additional links, removes duplicates, and rejects
unsafe or non-HTTP(S) URLs at rendering boundaries.

Quick Add supports a project URL and one highlight per line. The live Reagent CV,
standalone HTML, Markdown, LaTeX, React-PDF model/renderer, and Schema.org JSON-LD
all emit project highlights and safe links. Links open separately with
`noopener noreferrer` where applicable.

### Browser policy

The Content Security Policy adds only `https://www.googleapis.com` to
`connect-src` for Drive REST calls. OAuth uses top-level navigation, so no Google
script or frame origins are required. OAuth uses a new top-level tab and a
same-origin `BroadcastChannel`, not `window.opener`. Cross-Origin-Opener-Policy
remains `same-origin` and Cross-Origin-Embedder-Policy remains `require-corp`,
preserving cross-origin isolation for SQLite WASM and OPFS. Relaxing COOP for a
popup-based flow was rejected because it would disable that isolation.

## Module Boundaries

```text
Editor buffer                 DataScript @conn
     |                              |
     v                              v
parse-editor-source           db/archive-entities
     |                              |
     +---------------+--------------+
                     v
          easy-cv.core.drive/encode-archive
                     |
                     v
        Re-frame :google-drive/save effect
                     |
       OAuth redirect + Drive REST
                     |
             User's Google Drive

User's Google Drive
       |
       v
Re-frame :google-drive/load effect
       |
       v
core.drive/decode-archive -> EDN editor -> existing Import to Archive
```

## Verification

- Pure CLJ/CLJS tests cover envelope round-trips, legacy vectors, malformed and
  future-version payloads, query escaping, project normalization, and unsafe
  links.
- DataScript tests prove projects, highlights, links, skills, people, and CV
  configs survive save/load normalization.
- Renderer tests assert safe hyperlinks and visible/hidden highlights in every
  output format.
- Re-frame tests cover parsed-data save validation and load-to-editor behavior
  with mocked Drive effects; OAuth tests cover fragment parsing, state mismatch,
  missing scopes, provider errors, and a mocked two-tab BroadcastChannel handoff
  without real credentials or network access.
- Compile Node tests, application code, and the production release. Real OAuth is
  a manual deployment check requiring the deployer's own client ID, authorized
  origin, and authorized redirect URI.
