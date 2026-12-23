# dc operator UI

Browser UI for Data Collector (`dc`): write a specification step by step against real answers of the source, keep it on the server, run it, and read what a topic holds. It talks only to the server's REST API, served from the same origin behind a reverse proxy under `/ui/`. The guide is [docs/user/ui.md](../docs/user/ui.md).

## Running with the local stack

From the repository root:

```sh
just up acme ui
```

Open `http://127.0.0.1:9995/ui/` and sign in with the bearer token from `data-collector-server/local/secrets/bearer-token`. Change the port with `DC_UI_PORT=9996 just up acme ui`.

Stop the stack:

```sh
just down acme ui
```

## Development

Requires Node 26 and pnpm (`pnpm@12.28.0`). Start `dc` (for example `just up acme`), then from `ui/`:

```sh
pnpm install --frozen-lockfile
pnpm dev
```

Vite serves the UI on `http://127.0.0.1:5173/ui/` and proxies the `dc` API prefixes (`/tasks`, `/specifications`, `/topics`, `/limits`, `/health`, `/ping`, `/check-integrity`, `/recovery`) to `http://127.0.0.1:9990` (override with `DC_PROXY_TARGET`).

## Checks and tests

```sh
pnpm lint
pnpm typecheck
pnpm test
pnpm build
```

End-to-end tests (against a running `just up acme ui` stack):

```sh
pnpm test:e2e
```

## Build-time assets

`scripts/sync-assets.mjs` reads the Acme specifications and saved answers from `../examples/compose/acme/` (excluding `acme-client-secret`) and the TextMate grammars from `../docs/language/dc.tmLanguage.json` and `../plugins/*/docs/*.tmLanguage.json` into the gitignored `src/generated/` directory before dev, test, lint, typecheck, and build.
