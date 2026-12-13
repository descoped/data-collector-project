# The structure of dc's docs

Which pages exist, in what order a reader meets them, and which page is the home of each topic. The order is built so
that a reader never needs a page they have not reached yet: the model first, then one result, then the tasks, then the
reference.

Every page of Using dc below exists, in this order (its `order` 0 to 13). The dossier's `docs-audit-2026-12-13.md`
says how far each page was from it before the upgrade. A page may be added, merged or renamed when the dry run
shows the need; record that change here.

## Contents

- [The sections and their pages](#the-sections-and-their-pages)
- [The collection modes, early](#the-collection-modes-early)
- [Collectors, on their own](#collectors-on-their-own)
- [The developer's path](#the-developers-path)
- [Homes of the topics](#homes-of-the-topics)

## The sections and their pages

The sidebar's groups, in order. The page kind comes from [authoring.md](authoring.md#know-the-pages-kind).

### Start here (the root of `docs/`)

| Page | Kind | What it holds |
|---|---|---|
| `README.md`, Documentation | index | What dc is in three sentences, then a map of the docs by reader, with "Start here" pointing to What dc can do and Getting started. |
| `whats-new.md` | reference | What each release changed. The one document that names dc's versions. |
| `roadmap.md` | concept | What comes next. The one document about the future. |
| `glossary.md` | reference | One or two sentences for each term, with a link to its home. Never a second explanation. |
| `releasing.md` | guide | How a release is made (for the owner). |

### Using dc (`docs/user/`)

In reading order:

| Page | Kind | What it holds |
|---|---|---|
| `overview.md`, What dc can do | concept | Every capability of dc, by area: one bold name, one sentence and a link each. The page the landing page summarises. |
| `concepts.md`, Key concepts | concept | The model of dc. It starts with what dc is, then the collection modes, then the rest of the ideas, each with an example or a figure. |
| `getting-started.md` | tutorial | One run of the Acme orders specification against the local stand-in: start, check, run, read the stream, run again. |
| `specifications.md`, Collecting from an API | guide | The api mode: requests, feeds and paging, items and keys, carried values, later runs, checking and dry runs. |
| `crawling.md`, Crawling a site | guide | The crawl mode: scope, robots and sitemaps, links, kinds of documents, pages that need a browser, recrawls. |
| `journeys.md`, Walking a journey | guide | The journey mode: a journey by requests (an export job) and a journey in a browser (a person's login). |
| `connectors.md`, Collecting with a connector | guide | The connector mode: what every connector shares, with a fictional example, then links to the connectors' references. |
| `logins.md` | guide | Logins by requests, OAuth (each grant and proof), from a journey; branching at the top by kind of login. |
| `limits.md`, Being gentle with hosts | guide | Caps, budgets and costs, busy and blocked signals, shared budgets across servers. |
| `drafts.md`, Drafting from an API document | guide | The OData reader and the OpenAPI reader, the draft command, and reading a draft's comments. |
| `operations.md`, Running dc | guide | The image, storage, several servers, plug-ins, health and metrics, the integrity check and recovery. |
| `security.md` | concept | Where credentials and secrets may go, the address guard, encryption, certificates. |
| `configuration.md` | reference | Every configuration key, grouped by area. |
| `rest-api.md`, The REST API | reference | Every endpoint, its fields and its answers. |

### The specification language (`docs/language/`)

`README.md` (what a feature is, how the language is governed), then `core.md`, `api.md`, `crawl.md`, `journey.md`,
`auth.md`, `jq.md`, `xpath.md`, `regex.md`. Reference pages: their tables are generated, their prose is short, and
each example is fictional and checked. Each has the shape of [a page of a feature](#a-page-of-a-feature).

### Extension languages (`docs/extensions/README.md` and `plugins/*/docs/*.md`)

What an extension language is, then each plug-in's reference (today `browser 1`, `css 1`, `sharepoint 1`), shown
from the plug-in's own folder. A reference of a product-bound plug-in, such as SharePoint, may name the product's
real hosts. Its examples still use a fictional tenant. Each reference has the shape of
[a page of a feature](#a-page-of-a-feature), and so has the plug-in template's (`examples/plugin-template/docs`).

### A page of a feature

Every page of a feature of the language, built-in or an extension, has one shape (owner's decision, 2026-12-13: "each
language dcl must have example of use, and grammar must be documented. Consistently."):

1. **The title** (`# <feature> <version>: <what it is>`), the generated table `about`, and a short opening: what the
   feature is, when to use it, and the `uses` line that names it.
2. **`## An example`**, the first section: a whole specification that uses the feature, as a reader would write it,
   on the Acme hosts (`api.example.com`, `www.example.com`, `login.example.com`; a product-bound plug-in's real
   service with a made-up tenant). A query language's example is a text whose queries are in that language. Then a
   few sentences on what it does. A page may show its output from the Acme stand-in (`just up acme`), and says where a
   text that the stand-in cannot run is run instead. A page whose example is a file of `examples/compose/acme/` or a
   module's `specs/` names the file.
3. **`## Grammar`**, the second section: the feature's productions in the notation of the core's grammar
   (`docs/language/core.md#grammar`), in an `ebnf` block, then what the names in them are and which feature owns
   each. The grammar of a query language, a fetcher or a connector writes each of its words, and each word it takes,
   as one alternative, token for token as the "Written" column of its generated words table.
4. **Then the page's other sections:** its rules, what it does when a text runs, its mistakes, and at the end its
   generated tables of words and codes.

The test kit's `FeatureDocuments.assertPage` holds the shape of every page of a feature (core's `LanguageDocumentsTest`
for `docs/language`, each plug-in's documents test for its `docs`, the template's too): the first two `##` headings are
`An example`, with a `dc` block, and `Grammar`. For a query language, a fetcher or a connector it also holds the grammar
to the words table: a word the tables change fails the test until the grammar is changed with it. `DocsExamplesTest`
checks the example as every `dc` block is checked.

### Collectors (`collectors/README.md` and `collectors/<name>/README.md`)

The real specifications dc's repository keeps. See [Collectors, on their own](#collectors-on-their-own).

### Developing with dc (`docs/developer/`)

| Page | Kind | What it holds |
|---|---|---|
| `README.md`, Developing with dc | index | dc in code in five sentences with one figure, the code side of the modes, and "pick your path". New page. |
| `sdk.md` | reference | The SDK's artifacts, depending on them, stability. |
| `plugins.md`, Writing plug-ins | guide | Starting from the template, then one section per kind with the same headings. |
| `embedding.md` | guide | Read, check, build, run, dry run and print a specification from Java. |
| `testkit.md`, The test kit | guide | A first case, sources, golden files, contracts. |
| `collectors.md`, Writing a collector | guide | How a collector is made. The catalogue of collectors is in the Collectors section. |
| `architecture.md` | concept | The modules and their layers, the path of a specification, the rules a change keeps. |
| `engine.md` | concept | The engine by mode, then the shared parts. |
| `language.md`, The language in code | concept | The parser, the tables, adding a word or a feature. |
| `server.md` | concept | The server and its image. |
| `build.md` | guide | The reactor, test tiers, CI. |

## The collection modes, early

The four modes are how a reader understands what dc can collect. They come in Concepts right after "what dc is", as
one table and one figure, before any other idea. Every guide of a mode links back to this table.

The table has these columns, short cells, and a fictional example per row:

| Mode | Use it when | What decides the next request | Example |
|---|---|---|---|
| api | an API lists its data in pages | the text: each request, and the next page it reads from the answer | the Acme orders API at `api.example.com` |
| crawl | the data is a web site | the links and sitemaps of the pages already fetched, within a scope | the Acme web site at `www.example.com` |
| journey | steps must happen in order before there is data: an export job, a person's login | the steps of the journey, in order | an export job at `api.example.com/exports` |
| connector | a product that a plug-in knows walks itself | the connector, in the product's own terms | a connector of the deployment |

Below it, the choice in four questions, in this order: is it one product a connector knows; is it a web site found
by links and sitemaps; must steps happen first; otherwise it is the api mode. The figure shows the four flows side by
side: what starts each, what it reads, and that each ends in the same stream.

Modes combine at one place only: a journey can hand its result, or a login, to the api steps or to a crawl. Say so
once, in Concepts, with the example of a login before a crawl.

## Collectors, on their own

The collectors are dc's real specifications for real sources. They prove the feature set and teach by example, but
they are not the docs' teaching examples. That keeps the general docs about dc, not about one country's register or
one vendor.

- `collectors/README.md` is the section's home: what a collector is, the catalogue (one row each: the source, what
  it collects, what it proves, active or kept for reference), and how to run one.
- Each `collectors/<name>/README.md` is the page of one collector: what it collects, how to run it, its open
  questions. Real hosts and organisations are named here.
- The site shows them as the section Collectors, read from `collectors/` at build (as `site/extensions.ts` reads
  `plugins/`). Each README gets front matter (`title`, `description`, `order`).
- A general page that wants to say "dc runs this for real" names the collector in one sentence and links to its
  page. It does not show its specification.
- Real issuers such as Maskinporten are named where dc meets their rules, for example "the JWT bearer grant, as
  Maskinporten uses it", in one sentence. The worked login with its keys and claims lives in the collector that uses
  it.

## The developer's path

A developer who builds on dc reads: Developing with dc (the home), then the SDK, then one of Writing plug-ins,
Embedding or The test kit, then Writing a collector. A developer who changes dc goes on to Architecture, Engine, The
language in code, Server and Build. The home page says this as four short paths ("I want to write a plug-in", "embed
dc", "test a specification", "change dc").

The developer pages explain code and may name classes, packages and modules. They link to the user pages for what a
user sees, and never re-explain it.

## Homes of the topics

Each topic has one home. Any other page gives it one sentence and a link. Topics found in more than one place in the
audit of 2026-12-13 are listed first.

| Topic | Home | Others |
|---|---|---|
| The collection modes | `user/concepts.md`, as the table above | glossary one line each; `developer/README.md` the code side, linking back |
| What dc can do | `user/overview.md` | landing page summarises; README and docs home link; What's new keeps only changes per release |
| The worked example (Acme orders) | `user/getting-started.md`, held as a file a test runs | other pages show fragments of it and link |
| "How the examples were run" | `user/getting-started.md`, one short section | every other page links to it, no preamble of its own |
| The stream's guarantees and resume | `user/concepts.md` | the record layout and page marks in `developer/engine.md` |
| What a position stores, the manifest | `user/concepts.md`, with one fictional manifest | `rest-api.md` only its fields if an endpoint returns them |
| Later runs: carry, delta, recrawl | `user/concepts.md` for the idea | the words in `language/api.md` and `language/crawl.md`; how to in the guides |
| Limits per host, budgets and signals | `user/limits.md` (how several servers share too) | the words in `language/api.md`; setting up the store in `operations.md`; keys in `configuration.md`; the classes in `developer/engine.md` |
| Where credentials and secrets go, redirects | `user/security.md` | each reference states its rule in one line and links |
| Settings and secrets in a specification | `language/core.md` (the words) | the operator's bindings in `security.md`; Concepts five lines |
| Task settings and starting a task | `user/rest-api.md` | keys in `configuration.md` |
| Checking a specification, diagnostics | `user/specifications.md` (how) | `rest-api.md` the diagnostic object; `language/core.md` the codes |
| Dry run of one page | `user/specifications.md` (how) | `rest-api.md` the fields; `developer/embedding.md` the Java API; `developer/engine.md` its internals |
| How a run ends | `user/specifications.md` | Concepts links |
| Drafts from API documents | `user/drafts.md` | Concepts three lines; Operations links |
| Plug-ins: kinds, and what the image ships | `user/operations.md` (what ships, adding one) | Concepts one table of kinds; `developer/plugins.md` writing one |
| How the server loads a plug-in | `developer/plugins.md` (the author's rules) | `developer/server.md` one paragraph; `operations.md` the operator's steps |
| Connectors | `user/connectors.md` (what every connector shares) | each connector's own reference for its words; the language README the rule that a connector is a feature |
| Journey by requests | `language/journey.md` (the words, with the tested example) | `user/journeys.md` how to use it, with the same text |
| Browser engines (Lightpanda, Chromium) | `plugins/fetcher-browser/docs/browser.md` | `operations.md` running the containers; guides link |
| Integrity check and recovery | `user/operations.md` | `rest-api.md` the endpoints' fields |
| The headers dc adds | `language/api.md` | Concepts and guides link |
| `GET /language` | `user/rest-api.md` | `developer/language.md` links |
| Configuration keys | `user/configuration.md` | guides name a key and link |
| The modules and their roles | `developer/architecture.md` | README links; `build.md` only the reactor order |
| Depending on the SDK | `developer/sdk.md` | `build.md` how CI publishes; `releasing.md` how a release is made |
| JVM flags (`--enable-preview`, native access) | `developer/embedding.md` | `build.md` the POM's settings |
| The rules a change keeps | `developer/architecture.md`, one line each | others link |
| Golden runs and golden files | `developer/testkit.md` (mechanism) | `build.md` which run in which tier |
| Feature documents written from tables | `developer/language.md` | `plugins.md` three lines and a link |
| The image's build, jlink, JDK modules | `developer/server.md` | `sdk.md` the list of modules a plug-in may use |
| Secrets in memory | `developer/architecture.md` (the table) | `security.md` where secrets go, for users |
| Stability of the SDK | `developer/sdk.md` | others link |
| The catalogue of collectors | `collectors/README.md` | `developer/collectors.md` writing one |
| Simulators of closed sources | `collectors/README.md`, one section | `developer/testkit.md` links |
| The documentation site | `site/README.md` | `build.md` one line |
| The VS Code extension | `editors/vscode/README.md` | `specifications.md` (Editing in VS Code) the user's view |
| Releases | `releasing.md` | others link |
