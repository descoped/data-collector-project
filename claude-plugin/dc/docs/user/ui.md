---
title: "The operator UI"
description: "Run, inspect and author dc specifications from a browser behind a same-origin reverse proxy."
order: 14
---

# The operator UI

The operator UI is a browser interface for Data Collector (`dc`). It is for operators who run and monitor tasks and
for authors who write, check and dry-run specifications. Calling the endpoints from a shell or a script is in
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
`DC_UI_PORT=9996 just up acme ui`. The server stays on port `9990`, and nginx forwards all nine API path prefixes
(`/tasks`, `/specifications`, `/language`, `/limits`, `/health`, `/ping`, `/metrics`, `/check-integrity`, `/recovery`)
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

Once connected, the navigation bar gives access to ten screens. This table lists each screen, its path under `/ui/` and
what you do there.

| Screen | Path | What you do there |
|---|---|---|
| Overview | `/ui/` | See server status (`UP`, alive, ready), running tasks, host-state status and quick links. |
| Tasks | `/ui/tasks` | Watch running tasks with live durations, open details, stop a task and inspect recent history. |
| Editor | `/ui/editor` | Write specifications with highlighting, live diagnostics, dry runs and Acme examples. |
| Draft | `/ui/draft` | Upload an OpenAPI or OData document, or pick an Acme sample, to draft a specification. |
| Language | `/ui/language` | Browse features, blocks, words and codes on this server, and insert `uses` lines. |
| Hosts | `/ui/hosts` | Watch host limiter caps, spacing, pauses, blocks, budgets and shared state, and clear blocks. |
| Metrics | `/ui/metrics` | Read local charts of task, request, page, stream and host metrics over ten minutes. |
| Topics | `/ui/topics` | Run integrity checks, inspect duplicate positions, recover a topic and check content status. |
| Server | `/ui/server` | Inspect the host-state store, modules, deep health sections and credential binding names. |
| Acme demo | `/ui/demo` | Follow a ten-step walkthrough against Acme with links and live step completion tracking. |

### Author, check and dry-run specifications

The Editor colours `dc` specifications using the bundled TextMate grammars from `docs/language` and the repository's
plug-ins. After one second without typing, it sends the text to `POST /specifications/validate` and underlines any
[diagnostic](../glossary.md#diagnostic) at its line and column. Clicking a diagnostic jumps the cursor to that line,
and clicking a diagnostic code opens that code in the Language reference.

The Acme gallery bundles every specification of [`examples/compose/acme`](../../assets/acme/README.md) with
its saved answers. Among them is `acme-slow.dc`, which limits requests to two pages a minute so you can watch a
[task](../glossary.md#task) run, stop it, and press "Run again" to resume without repeating a
[position](../glossary.md#position). You can also keep named drafts in the session library and download them as `.dc`
files; closing the tab clears that in-memory list.

To try one page without sending a request or storing data, open the Dry run panel and pick a function and a saved
answer ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)). The panel displays the built
request, extracted items, stored parts, next paging value and host limits. It disables the run with an explanation for
a journey, a connector or a `process` step, which dry runs refuse.

To start a task from the Editor, fill in the task settings (`limit`, `read-ahead`, `debug`, and `previous` when the
text contains a crawl) and any `parameter` fields read from the text. The UI tracks the started task across running
tasks and recent history, even when a fast task ends in under a second.

Not finished: the server does not yet expose a draft HTTP endpoint, so Draft shows an absent-state notice with the
equivalent `just draft` command ([Drafting from an API document](drafts.md)). Task history holds at most 25 ended
tasks in memory until the server restarts, and the Topics Content tab notes that dry-run `stored` previews and the
file dump ([A topic as files](operations.md#a-topic-as-files)) remain the current ways to inspect entries until the
server adds topic reading.

### Watch tasks, hosts and topics

The UI polls the server's REST API rather than holding a push connection. While any task runs, the Hosts screen polls
`GET /limits` every second so short pauses from `429` `Retry-After` answers and `451` blocks appear live
([Being gentle with hosts](limits.md)). When the server uses a shared store such as PostgreSQL, Hosts also shows
instance counts, shares, allotments and fallback warnings.

Actions that change server state require a confirmation dialog that names the target: stopping a running task, clearing
a host block or budget hold, and starting a topic recovery. Before starting an integrity check on any
[topic](../glossary.md#topic), the UI warns that checking the server's dumped topic stops file dumping until the server
restarts ([Integrity check and recovery](operations.md#integrity-check-and-recovery)).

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
  from the running server, validates every specification via `POST /specifications/validate`, and runs
  `POST /specifications/dry-run` on sample answers.
- **Live workbench control:** docks beside the workbench on desktop (`Cmd+Shift+I` / `Ctrl+Shift+I`) so you can watch
  and edit alongside it. The assistant can read live UI state (route, editor text, cursor/selection, diagnostics,
  Dry Run, and Start Task forms), write validated specifications directly into Monaco (undo-safe via `Cmd+Z` /
  `Ctrl+Z` plus inline *Undo edit* and *View diff*), jump to lines, load Acme gallery examples, run Dry Run live in
  the panel, manage session drafts, configure task settings, and navigate views. Contextual triggers also open it from
  failing diagnostics (*Fix with AI*), dry-run failures (*Fix queries with AI*), uploaded OpenAPI/OData/AsciiDoc/Markdown
  docs (*Draft with AI*), failed tasks (*Diagnose with AI*), and restricted hosts (*Explain with AI*).
- **Safety boundary & secret isolation:** LLM API keys stay strictly inside the sidecar (never in the browser, never in
  `dc` Java), every `/ai/*` request verifies the operator's `dc` bearer token via `GET /ping`, chat history stays in
  memory only, starting a task requires a one-click confirmation, and destructive server actions (stopping a task,
  clearing a host block, recovering a topic) always remain behind dc's named confirmation dialogs.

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
- **Plain-text content rendering:** collected bodies, dry-run `stored` text, manifests, failure causes and thread dumps
  render as plain text, never as HTML.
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

Vite serves the UI on `http://127.0.0.1:5173/ui/` and proxies all nine dc API prefixes to `http://127.0.0.1:9990`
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
