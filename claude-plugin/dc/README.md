# dc, a plug-in for Claude Code

Skills that help anyone who has not used Data Collector (dc) run it, write specifications in its language, run them and
operate the server. dc is a specification-driven HTTP crawler: a specification says what to ask a source for (an API, a
web site, a login journey, a connector) and what to keep, dc checks it before it runs, and a run that stops goes on where
it stopped.

## Install

```sh
claude plugin marketplace add descoped/data-collector-project
claude plugin install dc@dc
```

Docker with compose and `openssl` are needed to run dc. dc 4.0 is not released yet, so its image is not on Docker Hub:
build it from a checkout of the repository (`just image`, which needs JDK 27) and set `DC_IMAGE=data-collector:regular`.
Once the image is released the default, `descoped/data-collector:latest`, works.

## The skills

| Skill | For |
|---|---|
| `dc:start` | Start dc and its browser with Docker Compose, with the Acme stand-in (a made-up API, web site and login the examples collect from) or PostgreSQL; stop it; reset it. |
| `dc:specify` | Write, fix and explain a specification: the grammar and rules of every feature (`api`, `crawl`, `journey`, `auth`, `jq`, `xpath`, `regex`, `css`, `browser`, `sharepoint`), a check with dc before it runs, a dry run of one page, a draft from an OpenAPI or OData document. |
| `dc:run` | Run a specification as a task, with its settings; read how it ended and what it stored; go on after a stop; recrawl. |
| `dc:operate` | Configuration, secrets and the origins they are bound to, limits per host, health and metrics, the integrity check and recovery of a topic, security. |

## What is in the plug-in

| Folder | Holds |
|---|---|
| `skills/` | The four skills. |
| `scripts/` | `dc-up.sh`, `dc-down.sh` (the stack), `dc-api.sh` (calls the server with its token), `check.sh` (checks a `.dc` file in dc's image, no server), `draft.sh` (a draft from an API document). |
| `docs/` | dc's documentation: the language (`language/`, the grammar of every feature), the guides (`user/`), the extension languages. |
| `assets/` | The compose files, the Acme stand-in and its ten example specifications, two more examples (a crawl through a browser, a journey). |

`docs/` and `assets/` are copies of the repository's own files, made by `claude-plugin/sync.py` in the repository and checked
by CI: read them, never edit them there. The documents are also at https://dc.descoped.io.

## Try it

Acme is a made-up company: its API, web site and login are a stand-in that runs beside dc, so that every example
works on a machine with nothing else. dc itself is for any source: the skills teach how a source hands over its
entries (in one answer, in pages, as a large file, as changes, after a job, as the pages of a site) and which
mode of the language fits, and Acme is only where the examples run.

```sh
sh scripts/dc-up.sh dc acme                                  # dc, its browser and the Acme stand-in, in ./dc
sh scripts/dc-api.sh dc run assets/acme/acme-orders.dc       # collect every order of the made-up Acme API
sh scripts/dc-api.sh dc last                                 # COMPLETED, 3 requests, 12 positions published
ls dc/local/rawdata/dump/acme-orders                         # one folder for each order
sh scripts/dc-down.sh dc                                     # stop
```

Or ask Claude: "start dc and collect the Acme orders", "write a specification that collects the pages of this API", "why
did my run fail".
