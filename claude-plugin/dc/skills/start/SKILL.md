---
name: start
description: >-
  Gets Data Collector (dc) running on the user's machine with Docker Compose and checks that it answers: starts the
  server and the browser it uses for crawls, optionally beside the Acme stand-in (a made-up orders API, web site and
  login the examples collect from) or with PostgreSQL for the topics; makes the bearer token; waits until dc is
  ready; stops it, or removes what it stored. Use this whenever the user wants to try, install, run, start, stop,
  restart or reset dc or the Data Collector, test a specification locally, set up docker compose for dc, find the
  token, change the port, or when dc does not start, never becomes healthy or does not answer, even if they do not
  say "docker" or "compose". Also for "spin up dc", "is dc running", "run the Acme example".
compatibility: dc 4.0 (not yet released); Claude Code; needs Docker with compose and openssl
metadata:
  docs: https://dc.descoped.io/docs/user/getting-started/
---

# Start dc

dc is a server that runs *specifications*: texts in dc's language that say what to ask a source for (an API, a web
site, a login journey, a connector) and what to keep. It publishes what it collects as *positions* on a *topic*, and
a run that stops goes on where it stopped. This skill gets the server running on the user's machine. What comes next
belongs to the other skills of the plug-in: `dc:specify` (write a specification), `dc:run` (run it and read what it
collected), `dc:operate` (limits, configuration, security, the stack).

`<plugin>` below is the plug-in's folder, `${CLAUDE_PLUGIN_ROOT}`. It holds `scripts/` (`dc-up.sh`, `dc-down.sh`,
`dc-api.sh`, `check.sh`, `draft.sh`), `assets/` (the compose files and the Acme stand-in), `docs/` (dc's own
documentation) and `skills/`. Everything in `docs/` and `assets/` is a copy of dc's repository, made by a script:
read it, never edit it.

## The image

dc is run from its image, `descoped/data-collector`. **Not finished: dc 4.0.0 is not released, so the image is not on
Docker Hub yet.** Until it is, the user builds it from a checkout of
https://github.com/descoped/data-collector-project (JDK 27 and `just` are needed): `just image` makes
`data-collector:regular`, and `DC_IMAGE=data-collector:regular` points the scripts at it. Ask which they have before
you start, and look first: `docker images --format '{{.Repository}}:{{.Tag}}' | grep data-collector`. Once the image
is released, `DC_IMAGE` can stay unset (the default is `descoped/data-collector:latest`) and this paragraph goes.

## Workflow

1. **Ask one question, with a suggested answer.** What does the user want to try: a first run against the Acme
   stand-in (recommended: nothing to set up, every example runs), their own specifications against their own source,
   or the topics kept in PostgreSQL? Their own source needs no setup of dc, only the specification (`dc:specify`).
2. **Check the tools:** `docker version` (the engine answers), `docker compose version`, `openssl version`. Without
   Docker: Docker Desktop (macOS, Windows) or Docker Engine (Linux).
3. **Look for a dc that runs already**, so two do not fight over port 9990: `docker ps --format '{{.Names}}
   {{.Ports}}' | grep 9990`. If one answers, ask whether to use it (`dc-api.sh` takes `DC_PORT`).
4. **Start it** in a folder of the user's own (it keeps the token, the topics and the compose files there; the
   default is `./dc`):
   ```sh
   sh <plugin>/scripts/dc-up.sh dc acme          # dc, its browser and the Acme stand-in
   sh <plugin>/scripts/dc-up.sh dc               # dc and its browser only
   sh <plugin>/scripts/dc-up.sh dc acme postgres # the topics in PostgreSQL 18, with adminer on 8980
   ```
   `dc-up.sh` copies the compose files into the folder, makes `local/secrets/bearer-token` (every endpoint of dc
   requires it) and the folders the stack mounts, runs `docker compose up --detach --wait`, and prints where dc
   answers. A port that is taken is moved with `DC_PORT`, `ACME_PORT`, `ACME_WWW_PORT`, `ACME_LOGIN_PORT` or
   `ADMINER_PORT`; set `DC_PORT` again for every later `dc-api.sh`.
5. **Show that it works:** `sh <plugin>/scripts/dc-api.sh dc ready` prints `200`; `dc-api.sh dc health` reports the
   server. With the Acme setup, check one specification and run it:
   ```sh
   sh <plugin>/scripts/dc-api.sh dc validate <plugin>/assets/acme/acme-orders.dc
   sh <plugin>/scripts/dc-api.sh dc run <plugin>/assets/acme/acme-orders.dc
   ls dc/local/rawdata/dump/acme-orders        # A-1001 ... A-1012: one folder for each order
   ```
6. **Tell the user** in a few lines: where dc answers, where the token is (never print it), that what dc collected
   is in `<folder>/local/rawdata`, and how to stop it. Then offer `dc:specify` to write a specification of their own.

## Stop and start over

```sh
sh <plugin>/scripts/dc-down.sh dc            # stop; the topics stay, a later task goes on from them
sh <plugin>/scripts/dc-down.sh dc --clean    # stop and remove the volumes and the topics: start from nothing
```

## What the stack is

`assets/compose.yaml` starts `dc` (the server on 127.0.0.1:9990, the topics as Avro files in `local/rawdata`) and
`browser` (Lightpanda, which renders the pages of crawls that ask for it; its port is published nowhere). The setup
`acme` (`assets/compose.acme.yaml`) adds nginx serving the made-up Acme API, web site and OAuth issuer at
`api.example.com`, `www.example.com` and `login.example.com`: dc's configuration maps those three origins to the
stand-in, so the specifications of the documentation run unchanged and the manifests keep the URLs the text asked for.
It also writes the topic `acme-orders` as plain files to `local/rawdata/dump`. The setup `postgres` keeps the topics
in PostgreSQL. [The stack](../../docs/user/operations.md#the-stack) in the operations guide says where each file is,
what the server's folders are for, and the other setups (encrypted topics, metrics with Prometheus and Grafana, topics
in Google Cloud Storage or Amazon S3: they need dc's repository).

For development only: every port is on 127.0.0.1, and the PostgreSQL password is written in the compose file.

## When it does not start

`docker compose -f <folder>/compose.yaml logs dc` (add `-f <folder>/compose.acme.yaml` etc. as `dc-up.sh` did; they
are in `<folder>/.dc-files`). The usual causes: the image is not there (`pull access denied` or `not found`: see
[The image](#the-image)); a port is taken (`DC_PORT=19990`); the folder's files belong to root from an earlier run
(`sudo chown -R "$(id -u)" <folder>/local`); the browser is not healthy (`docker compose ... ps`). The configuration
keys the server refuses are named in its log; [Configuration](../../docs/user/configuration.md) lists them all.
