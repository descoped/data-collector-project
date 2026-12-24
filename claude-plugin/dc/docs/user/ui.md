---
title: "The operator UI"
description: >-
  Write a specification step by step against real responses, store it on the server, run it and read what it
  collected, from a browser.
order: 14
---

# The operator UI

The operator UI is a browser interface for Data Collector (`dc`). It has three main jobs: it helps an author write a
[specification](../glossary.md#specification) step by step, each step tested against a real response from the
source. It stores specifications on the server, where you list, read and run them. It also shows what a
[topic](../glossary.md#topic), a stream of collected messages, contains while a [task](../glossary.md#task), one run
on the server, runs and after it. Finally, it has the screens an operator needs to monitor tasks, hosts and the
server.

To call the endpoints from a shell or a script, see [The REST API](rest-api.md). To run the server in production, see
[Running dc](operations.md).

## Start the UI beside Acme

You can run the UI locally beside dc and the Acme stand-in
([How the examples were run](getting-started.md#how-the-examples-were-run)). From the root of the repository, start the
`acme` and `ui` setups together:

```sh
just up acme ui
```

The setup [`data-collector-server/compose.ui.yaml`](https://github.com/descoped/data-collector-project/blob/master/data-collector-server/compose.ui.yaml) starts an nginx
reverse proxy on `http://localhost:9995/ui/` (`127.0.0.1:9995`). Set `DC_UI_PORT` to use another port, for example
`DC_UI_PORT=9996 just up acme ui`. The server stays on port `9990`, and nginx forwards the eight API path prefixes
the UI uses (`/tasks`, `/specifications`, `/topics`, `/limits`, `/health`, `/ping`, `/check-integrity`, `/recovery`)
to dc on the same origin, which is the scheme, host and port of a URL.

Read the server's bearer token from the file the stack created:

```sh
cat data-collector-server/local/secrets/bearer-token
```

Stop the stack with `just down acme ui`. Run `just clean acme ui` to remove its volumes and topics as well.

## Connect to dc

Open `http://localhost:9995/ui/` in a browser (opening `http://localhost:9995/` redirects to `/ui/`). The Connect
screen prefills the server address with the page's own origin and asks for the server's bearer token
([The server's token](security.md#the-servers-token)).

Because nginx serves both the UI and the API on one origin, CORS stays off on dc
([CORS and JMX](security.md#cors-and-jmx)). A different server origin fails in the browser unless the operator
sets `data.collector.server.cors.allow.origin` to the UI's origin.

The Connect screen stores and sends your bearer token under strict rules:

- **Memory by default:** the token is held in JavaScript memory and is cleared when you reload the tab or click
  Disconnect.
- **Per-tab opt-in:** check "Remember token for this tab" to keep the token in `sessionStorage` until you close the
  tab.
- **No persistent storage:** the UI never writes the token to `localStorage`, cookies or a URL.
- **Origin and transport checks:** the UI sends `Authorization: Bearer` only to the configured origin and refuses plain
  `http://` outside loopback (`localhost`, `127.0.0.1`, `[::1]`).
- **Automatic clear:** any `401` response clears the token and returns you to Connect.

Not finished: the UI signs in with the server's one shared bearer token, with no per-person login or read-only role.

## Screens

The rail on the left has two groups. **Work** contains the author's screens: Author, Specifications, Content.
**Operate** contains the operator's screens: Tasks, Hosts, Server.

| Screen | Path | What you do there |
|---|---|---|
| Author | `/ui/` | Choose how the source provides its data, or open a worked example, a stored specification or a `.dc` file. |
| Workbench | `/ui/author` | Edit the specification, by steps or manually, alongside server validation, a real response, a dry run of one page and task start. |
| Draft | `/ui/author/draft` | Supply an OpenAPI or OData document, choose its resources and get a draft with its warnings. |
| Specifications | `/ui/specifications` | List the stored specifications, read what one does, open it in the workbench, download or delete it. |
| Content | `/ui/content` | Choose a topic and read its stream: each position, what it contains, and the page topic beside it. |
| Tasks | `/ui/tasks` | Monitor running tasks, stop one, and read how the last 25 ended. |
| Hosts | `/ui/hosts` | Monitor the host limiter: caps, spacing, pauses, blocks and budgets, and clear a block. |
| Server | `/ui/server` | Read the server's health, its modules and the names of its credential bindings; check and recover a topic. |

### Write a specification step by step

Author starts with one question: how does the source provide its data? Each choice is a way to start.

| Way | When |
|---|---|
| Pages of an API | The API returns its entries one page at a time: a page number, a cursor or a link to the next page. |
| One response with a list | One request returns every entry, in a response small enough to read whole. |
| One large file | An export or a bulk file: one JSON array of any size, read as a stream. |
| A web site | Pages and documents of a site, found from its sitemaps and its links. |
| An asynchronous job, or a login first | The source requires a request that starts an export, a wait, or a login in a browser. |
| From an API document | You have the OpenAPI or OData document of the API, and dc drafts the specification. |

The first four open the workbench with steps on the left. A step asks for one thing (the source, the request, the
entries, the next page, what to store) and writes it into the source text in the middle. The source text is the
specification: once you edit it manually, the steps stop writing it, until you ask the steps to generate it again.
The last two ways start from an existing text: a worked example for a job or a login, a draft for an API document
([Drafting from an API document](drafts.md)).

The right side of the workbench shows feedback on the specification, in four tabs:

- **Problems** shows the server's validation result. The workbench sends the source text to
  `POST /specifications/validate` shortly after you stop typing and marks each
  [diagnostic](../glossary.md#diagnostic), an error or a warning, at its line and column.
- **Sample** shows a real response from the source. *Fetch one response* sends the one request of the function you are
  editing, of the first page of a feed, or of one page of a crawl, through `POST /specifications/probe`
  ([Fetch one response](rest-api.md#fetch-one-response)): with the function's login, the host limiter and every guard of
  a task, once, and nothing is stored. The response is shown as a tree. In a step that selects something in the
  response (the entries, their unique key, the next page), click the node in the tree and the step writes its query.
  You can also paste a response you already have. For a crawl dc reads `robots.txt` first and fetches the start page, or
  the `url` argument set under Dry run. A journey and a connector take several requests to reach a response, so dc
  cannot fetch a single one for them: start a task with a small `limit` and read the topic in Content.
- **Dry run** runs the function's steps on a sample with `POST /specifications/dry-run`
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)). Nothing is sent and nothing is
  stored. It shows the request dc would send, each [position](../glossary.md#position), an entry's identifier, on the
  page with what it would store, and the next page.
- **Run** starts a task from the specification with its task settings (`limit`, `read-ahead`, `debug`, and `previous`
  for a crawl) and a value for each `parameter` of the specification.

You therefore build a specification one step at a time: fetch one response, choose its entries, dry run the page, then
fetch the next page with the value the dry run returned. *Format* reformats the source text in the language's layout
(`POST /specifications/format`). *Save* stores it on the server under a name.

### Manage stored specifications

A server with `data.collector.specifications.directory` set stores specifications as files
([Stored specifications](rest-api.md#stored-specifications)); the local stack sets it. The Specifications screen lists
them by name. When you select one, it shows what the specification does, read by the server
([Outline a specification](rest-api.md#outline-a-specification)): how it reads the source,
its functions, the parameters a task may set, the topic it writes to. From there you open it in the workbench, download
it or delete it.

Saving a specification you opened is conditional: if someone else saved a different version under the name meanwhile,
the server refuses the save and the workbench reports it, so no one's changes are overwritten unnoticed. Saving under a
new name that is already in use is refused too, and the dialog offers to replace the specification stored there. A
server without specification storage names the configuration key its operator must set, and the workbench offers a
download instead.

### Browse a topic

The Content screen lists the server's topics, the ones a task is writing to first and marked *live*. A list of more than
10 topics has a filter by name. When you select a topic, it shows its stream, oldest first or from a time you enter, one
batch at a time (`GET /topics/<topic>/messages`, [Topics](rest-api.md#topics)). Each position lists its contents with
their type and size. When you select one, it shows the content: JSON and XML as a tree, other text as text, and anything
else as its first bytes with a download. The page topic, where dc stores what a task needs to resume, is shown beside
the stream.

Three things determine what you see:

- While a task runs, an entry appears once the storage has flushed it, which in the local stack takes up to a minute.
- A server that keeps its topics in memory (`rawdata.client.provider=memory`, the image's default) has nothing to
  read.
- A server that encrypts its stored content lists the positions and their sizes and returns no content, unless its
  operator sets `data.collector.content.browse.encrypted=true`. The same rule applies to *Fetch one response*.

### Monitor tasks, hosts and the server

The UI polls the server's REST API rather than holding a push connection. The Tasks screen shows the running tasks with
their durations and the last 25 that ended, a failed one with its cause. The server keeps the history, which is lost
when it restarts. While a task runs, the Hosts screen polls `GET /limits` every second, so a short pause after a `429`
and a block appear as they happen ([Rate limits per host](limits.md)). When the server uses a shared store such as
PostgreSQL, the screen also shows instance counts, shares, allotments and fallback warnings.

The Server screen shows the health sections, the modules, the host state store and the names of the credential
bindings, never a value. Its *Topic maintenance* runs an integrity check and a recovery
([Integrity check and recovery](operations.md#integrity-check-and-recovery)).

An action that changes the server's state first asks for confirmation in a dialog that names its target: stopping a
task, clearing a host's block or budget hold, deleting a stored specification, and starting a recovery. Before an
integrity check, the UI warns that checking the server's dumped topic stops file dumping until the server restarts.

Not finished: the workbench parses the functions and parameters of a specification with its own parser, which can
differ from the server's for a specification with errors. The server's validation in Problems is authoritative.

### AI Assistant (optional sidecar)

To enable the in-browser AI Assistant beside the operator UI, store your provider key files outside the repository
under `~/.config/dc/secrets/` (`anthropic-api-key`, `openai-api-key`, or `gemini-api-key`, mode `600`, overridable
with `DC_AI_SECRETS_DIR`) or export `ANTHROPIC_API_KEY` / `OPENAI_API_KEY`, then include the `ai` setup
([`data-collector-server/compose.ai.yaml`](https://github.com/descoped/data-collector-project/blob/master/data-collector-server/compose.ai.yaml)):

```sh
mkdir -p ~/.config/dc/secrets && chmod 700 ~/.config/dc/secrets
# Add anthropic-api-key or openai-api-key (chmod 600), or export *_API_KEY:
just up acme ui ai
```

The `ai` setup starts a Node sidecar (`ui/ai-assistant/`, powered by `@descoped/llm-client`) behind nginx under `/ai/`
on the same origin. When the sidecar is not started, the UI hides all AI controls without errors.

- **Grounded on the dc plugin skills and the live server:** embeds the full `specify` (DCL) skill from
  `claude-plugin/dc` (plus `composing`, `run`, `operate`, and `start` on demand), reads `/language` and
  `/language/<feature>/<version>` from the running server, validates every specification through
  `POST /specifications/validate`, formats with `POST /specifications/format`, drafts from an uploaded API document
  with `POST /specifications/draft`, and runs `POST /specifications/dry-run` on sample responses.
- **Live workbench control:** docks beside the workbench on desktop (`Cmd+Shift+I` / `Ctrl+Shift+I`) so you can watch
  and edit alongside it. The assistant can read the state of the UI (the route, the source text, the cursor and
  selection, the diagnostics, the dry run of a page and the task settings), write a validated specification into the
  editor (undone with `Cmd+Z` / `Ctrl+Z`, or with *Undo edit* and *View diff* in the chat), jump to a line, load a
  worked example, run a dry run, set the task settings, navigate between the screens, and list, open and save stored
  specifications. It saves under a new name, or the specification that is open. It never replaces another stored text.
  It also opens from a failing diagnostic (*Fix with AI*), a failed dry run of a page (*Fix queries with AI*), a
  failed task (*Diagnose with AI*) and a restricted host (*Explain with AI*).
- **Rate limits of the model vendor:** each call to a vendor is admitted by dc's [host limiter](limits.md), which the
  Hosts page shows. The `ai` setup declares the hosts of Anthropic, OpenAI and Gemini without limits of their own, so
  dc adapts to their responses. Set the caps and the token budget of your account with
  `data.collector.limits.admission.<name>.limits` ([Limits for clients outside
  dc](limits.md#limits-for-clients-outside-dc)); a cost line reads `.usage.input_tokens`, `.usage.output_tokens` and
  `.usage.cached_tokens` for every vendor. The assistant does not send a call that dc refuses. A host that is not
  declared, such as a local model, has no admission.
- **Analyzes a sample without the model:** a program in the sidecar analyzes a JSON response of the workbench. It lists
  the arrays, the fields that can be a key or a time, and the fields that can lead to the next page. The model receives
  these names, types and counts without the values, and dry runs its queries on the response by reference. An object
  whose names are data, such as one entry for each customer id, is listed without its names. The model can also read
  the response itself; see *What the model vendor receives*.
- **Shows what was tested:** the card of a proposed specification reports what the dry run of exactly that text gave for
  each function: the number of entries and the next page, the failure, or why dc cannot dry run it. A text that no dry
  run read a page with says *Not tried on a response*. When the same error comes back in four checks in a row, the
  assistant stops repairing and reports the error.
- **What the model vendor receives:** your messages and the documents you attach, and what the assistant reads to answer
  them: the specification text, its diagnostics, the task settings, the dry run with the saved response it ran on, the
  stored specifications it opens, and the health and limits reports of the server, with the causes of failed tasks. A
  saved response is real data from the source, which may include personal data. Start the `ai` setup only where your
  organization allows such data to reach the vendor whose key you configured.
- **Safety boundary and secret isolation:** LLM API keys stay only inside the sidecar (never in the browser, never in
  `dc` Java), every `/ai/*` request verifies the operator's `dc` bearer token through `GET /ping`, chat history stays
  in memory only, and the assistant sends nothing to a source on its own: it proposes a task or a fetch of one
  response, and your click on the proposal sends it. Destructive server actions (stopping a task, clearing a host
  block, recovering a topic) always remain behind dc's named confirmation dialogs.

## Security guarantees

The operator UI enforces dc's security boundaries in the browser and the reverse proxy:

- **Same origin, no CORS:** nginx serves the UI under `/ui/` and proxies the API on the same origin without adding CORS
  headers.
- **Strict Content-Security-Policy:** nginx sends `default-src 'self'` and `script-src 'self'` with no
  `'unsafe-inline'` for scripts, no `'unsafe-eval'` and no WebAssembly. Fonts, editor workers and grammars are bundled
  locally, so the UI makes zero requests to external origins and sends no analytics.
- **No secret values:** apart from the bearer token you type on Connect, the UI never asks for or shows a secret value.
  Configuration entries on Server display `****` as returned by dc, credential bindings list bound names only, and the
  build excludes `acme-client-secret`.
- **Plain-text content rendering:** collected content, a source's response, dry-run `stored` text, manifests, failure
  causes and thread dumps render as text, never as HTML. The server returns the content of a topic only with a download
  content type, so a source's HTML never runs on the UI's origin.
- **No specification storage:** specification text stays in memory and is never written to `localStorage` or
  `sessionStorage`.

## Development

Developing the UI requires Node 26 and pnpm (`pnpm@12.28.0`). Start a dc server first (for example `just up acme`),
then start the Vite development server from `ui/`:

```sh
cd ui
pnpm install --frozen-lockfile
pnpm dev
```

Vite serves the UI on `http://127.0.0.1:5173/ui/` and proxies the eight dc API prefixes to `http://127.0.0.1:9990`
(plus `/ai` to `http://127.0.0.1:9996`). Set `DC_PROXY_TARGET` or `DC_AI_PROXY_TARGET` to point the dev proxy at
another local server.

Run the lint, type-check, unit test and production build checks from `ui/`:

```sh
pnpm lint
pnpm typecheck
pnpm test
pnpm build
```

With `just up acme ui` running, run the Playwright end-to-end suite with `pnpm test:e2e`. Before every dev, test and
build command, `ui/scripts/sync-assets.mjs` reads the Acme specifications and saved responses from
`examples/compose/acme/` (excluding `acme-client-secret`) and the TextMate grammars from `docs/language/` and
`plugins/*/docs/` into the gitignored `ui/src/generated/` folder so nothing is committed twice.
