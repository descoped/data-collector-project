---
title: "The operator UI"
description: "Write a specification step by step against real answers, keep it on the server, run it and read what it collected, from a browser."
order: 14
---

# The operator UI

The operator UI is a browser interface for Data Collector (`dc`). It does three things first: it helps an author
write a [specification](../glossary.md#specification) step by step, each step checked against a real answer of the
source; it keeps specifications on the server, where they are listed, read and run; and it shows what a
[topic](../glossary.md#topic) holds while a [task](../glossary.md#task) runs and after it. Beside those it has what an
operator needs to watch tasks, hosts and the server. Calling the endpoints from a shell or a script is in
[The REST API](rest-api.md), and running the server in production is in [Running dc](operations.md).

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
to dc on the same origin.

Read the server's bearer token from the file the stack created:

```sh
cat data-collector-server/local/secrets/bearer-token
```

Stop the stack with `just down acme ui`. Run `just clean acme ui` to remove its volumes and topics as well.

## Connect to dc

Open `http://localhost:9995/ui/` in a browser (opening `http://localhost:9995/` redirects to `/ui/`). The Connect
screen fills the server address with the page's own origin and asks for the server's bearer token
([The server's token](security.md#the-servers-token)).

Because nginx serves both the UI and the API on one origin, CORS stays off on dc
([CORS and JMX](security.md#cors-and-jmx)). Entering a different server origin fails in the browser unless the operator
sets `data.collector.server.cors.allow.origin` for the UI's origin.

The Connect screen keeps your bearer token under strict storage and transport rules:

- **Memory by default:** the token lives in JavaScript memory and clears when you reload the tab or click Disconnect.
- **Per-tab opt-in:** check "Remember token for this tab" to keep the token in `sessionStorage` until you close the
  tab.
- **No persistent storage:** the UI never writes the token to `localStorage`, cookies or a URL.
- **Origin and transport checks:** the UI sends `Authorization: Bearer` only to the configured origin and refuses plain
  `http://` outside loopback (`localhost`, `127.0.0.1`, `[::1]`).
- **Automatic clear:** any `401` answer clears the token and returns you to Connect.

Not finished: the UI signs in with the server's one shared bearer token, with no per-person login or read-only role.

## Screens

The rail on the left has two groups. **Work** is what an author does: Author, Specifications, Content. **Operate** is
what an operator watches: Tasks, Hosts, Server.

| Screen | Path | What you do there |
|---|---|---|
| Author | `/ui/` | Choose how the source gives its data, or open a worked example, a stored specification or a `.dc` file. |
| Workbench | `/ui/author` | Write the text, by steps or by hand, with the server's check, a real answer, a trial of one page and the start of a task beside it. |
| Draft | `/ui/author/draft` | Give an OpenAPI or OData document, choose its resources and get a draft with its warnings. |
| Specifications | `/ui/specifications` | List what the server stores, read what one does, open it in the workbench, download or delete it. |
| Content | `/ui/content` | Choose a topic and read its stream: each position, what it holds, and the page topic beside it. |
| Tasks | `/ui/tasks` | Watch the tasks that run, stop one, and read how the last 25 ended. |
| Hosts | `/ui/hosts` | Watch the host limiter: caps, spacing, pauses, blocks and budgets, and clear a block. |
| Server | `/ui/server` | Read the server's health, its modules and the names its credentials are bound to; check and recover a topic. |

### Write a specification step by step

Author starts with one question: how does the source give its data? Each answer is a way to start.

| Way | When |
|---|---|
| Pages of an API | The API gives its entries a page at a time: a page number, a cursor or a link to the next page. |
| One answer with a list | One request answers with every entry, small enough to read whole. |
| One large file | An export or a bulk file: one JSON array of any size, read as a stream. |
| A web site | Pages and documents of a site, found from its sitemaps and its links. |
| A job to wait for, or a login first | The source wants a request that starts an export, a wait, or a login in a browser. |
| From an API document | You have the OpenAPI or OData document of the API, and dc drafts the text. |

The first four open the workbench with steps on the left. A step asks one thing (the source, the request, the entries,
the next page, what to store) and writes it into the text in the middle. The text is the specification: once you
change it by hand, the steps stop writing it, until you ask for the text of the steps again. The last two ways start
from a text: a worked example for a job or a login, a draft for an API document
([Drafting from an API document](drafts.md)).

The right side of the workbench is the evidence, in four tabs:

- **Problems** is what the server's check says of the text. The workbench sends the text to
  `POST /specifications/validate` shortly after you stop typing and marks each
  [diagnostic](../glossary.md#diagnostic) at its line and column.
- **Sample** is a real answer of the source. *Fetch one answer* sends the one request of the function you work on, or
  the first page of a feed, through `POST /specifications/probe`
  ([Fetch one answer](rest-api.md#fetch-one-answer)): with the function's login, the host limiter and every guard of
  a task, once, and nothing is stored. The answer is shown as a tree. In a step that chooses something in the answer
  (the entries, what tells them apart, the next page), click the place in the tree and the step writes its query. You
  can also paste an answer you already have. A crawl, a journey and a connector send more than one request, so one
  answer cannot be fetched for them: start a task with a small `limit` and read the topic in Content.
- **Try a page** runs the function's steps on a sample with `POST /specifications/dry-run`
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)). Nothing is sent and nothing is
  stored. It shows the request dc would make, each [position](../glossary.md#position) the page gives with what it
  would store, and the next page.
- **Run** starts a task from the text with its task settings (`limit`, `read-ahead`, `debug`, and `previous` for a
  crawl) and a value for each `parameter` of the text.

So a specification is built a step at a time: fetch one answer, choose the entries in it, try the page, then fetch the
next page with the value the trial gave. *Format* writes the text in the language's layout
(`POST /specifications/format`). *Save* keeps it on the server under a name.

### Keep and run stored specifications

A server with `data.collector.specifications.directory` set keeps specifications as files
([Stored specifications](rest-api.md#stored-specifications)); the local stack sets it. Specifications lists them by
name. Choosing one shows what it does, read from its text: how it reads the source, its functions, the parameters a
task may give, the topic it writes to. From there you open it in the workbench, download it or delete it.

Saving a specification you opened is conditional: if someone stored another text under the name meanwhile, the server
refuses the save and the workbench says so, so no one's text is overwritten without being seen. A server that stores
no specifications says which key its operator sets, and the workbench offers a download instead.

### Read what a topic holds

Content lists the server's topics and marks the ones a task writes to now. Choosing a topic shows its stream, oldest
first or from a time you give, a part at a time (`GET /topics/<topic>/messages`,
[Topics](rest-api.md#topics)). Each position lists what it holds with its type and size; choosing one shows the
content: JSON and XML as a tree, other text as text, and anything else by its first bytes with a download. The page
topic, where dc keeps what a task needs to resume, is shown beside the stream.

Three things decide what you see:

- While a task runs, an entry shows once the storage has written it out, which in the local stack takes up to a
  minute.
- A server that keeps its topics in memory (`rawdata.client.provider=memory`, the image's default) has nothing to
  read.
- A server that stores its content encrypted lists the positions and their sizes and gives no content, unless its
  operator sets `data.collector.content.browse.encrypted=true`. The same rule holds for *Fetch one answer*.

### Watch tasks, hosts and the server

The UI polls the server's REST API rather than holding a push connection. Tasks shows the running tasks with their
durations and the last 25 that ended, a failed one with its cause; the history is the server's and is lost when it
restarts. While a task runs, Hosts polls `GET /limits` every second, so a short pause after a `429` and a block show
as they happen ([Being gentle with hosts](limits.md)). When the server uses a shared store such as PostgreSQL, Hosts
also shows instance counts, shares, allotments and fallback warnings.

Server shows the health sections, the modules, the store of host state and the names of the credential bindings, never
a value. Its *Topic maintenance* runs an integrity check and a recovery
([Integrity check and recovery](operations.md#integrity-check-and-recovery)).

An action that changes the server's state asks first in a dialog that names its target: stopping a task, clearing a
host's block or budget hold, deleting a stored specification, and starting a recovery. Before an integrity check, the
UI warns that checking the server's dumped topic stops file dumping until the server restarts.

Not finished: the workbench reads the functions and parameters of a text with a reader of its own, which can differ
from the server's in a text with errors; the server's check in Problems is the one that decides.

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
on the same origin. When the sidecar is not started, the UI hides all AI controls cleanly without errors.

- **Grounded on the dc plugin skills & live server:** embeds the full `specify` (DCL) skill from `claude-plugin/dc`
  (plus `composing`, `run`, `operate`, and `start` on demand), reads `/language` and `/language/<feature>/<version>`
  from the running server, validates every specification via `POST /specifications/validate`, formats with
  `POST /specifications/format`, drafts from an uploaded API document with `POST /specifications/draft`, and runs
  `POST /specifications/dry-run` on sample answers.
- **Live workbench control:** docks beside the workbench on desktop (`Cmd+Shift+I` / `Ctrl+Shift+I`) so you can watch
  and edit alongside it. The assistant can read the state of the UI (the route, the text, the cursor and selection,
  the diagnostics, the trial of a page and the task settings), write a checked specification into the editor (undone
  with `Cmd+Z` / `Ctrl+Z`, or with *Undo edit* and *View diff* in the chat), jump to a line, load a worked example,
  try a page, set the task settings, move between the screens, and list, open and save stored specifications. It
  saves under a new name, or the specification that is open; it never replaces another stored text. It also opens
  from a failing diagnostic (*Fix with AI*), a failed trial of a page (*Fix queries with AI*), a failed task
  (*Diagnose with AI*) and a restricted host (*Explain with AI*).
- **Safety boundary & secret isolation:** LLM API keys stay strictly inside the sidecar (never in the browser, never in
  `dc` Java), every `/ai/*` request verifies the operator's `dc` bearer token via `GET /ping`, chat history stays in
  memory only, and the assistant sends nothing to a source by itself: it proposes a task or a fetch of one answer,
  and your click on the proposal is what sends it. Destructive server actions (stopping a task, clearing a host
  block, recovering a topic) always remain behind dc's named confirmation dialogs.

## Security guarantees

The operator UI enforces dc's security boundaries in the browser and the reverse proxy:

- **Same origin, no CORS:** nginx serves the UI under `/ui/` and proxies the API on the same origin without adding CORS
  headers.
- **Strict Content-Security-Policy:** nginx sends `default-src 'self'` and `script-src 'self'` with no
  `'unsafe-inline'` for scripts, no `'unsafe-eval'` and no WebAssembly. Fonts, editor workers and grammars bundle
  locally, so the UI makes zero requests to external origins and sends no analytics.
- **No secret values:** apart from the bearer token you type on Connect, the UI never asks for or shows a secret value.
  Configuration entries on Server display `****` as returned by dc, credential bindings list bound names only, and the
  build excludes `acme-client-secret`.
- **Plain-text content rendering:** collected content, a source's answer, dry-run `stored` text, manifests, failure
  causes and thread dumps render as text, never as HTML. The server gives the content of a topic only as a download
  type, so a source's HTML never runs on the UI's origin.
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
build command, `ui/scripts/sync-assets.mjs` reads the Acme specifications and saved answers from
`examples/compose/acme/` (excluding `acme-client-secret`) and the TextMate grammars from `docs/language/` and
`plugins/*/docs/` into the gitignored `ui/src/generated/` folder so nothing is committed twice.
