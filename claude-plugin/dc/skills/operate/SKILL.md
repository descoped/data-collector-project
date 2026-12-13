---
name: operate
description: >-
  Operates a Data Collector (dc) server: configuration keys and how to set them (environment variables, properties
  files, settings), secrets and the origins and issuers an operator binds them to, the bearer token, limits per host
  (caps, quotas, blocks, how to see and clear them), health and metrics, logs, the topics (content store, PostgreSQL,
  topic as files), the integrity check and recovery of a topic, plug-ins, browsers for crawls and journeys, the
  image and its variables, security rules, and what to do when a run is refused for a secret, a host, an address or
  a limit. Use this whenever the user configures, secures, monitors, debugs, tunes or repairs dc, asks what a
  data.collector.* key does, why dc refuses to send a credential, why a host is blocked or slow, how to bind a secret,
  how to see the server's state, or how to deploy dc beyond a local try-out, even if they do not say "operate".
compatibility: dc 4.0 (not yet released); Claude Code; a running dc (dc:start)
metadata:
  docs: https://dc.descoped.io/docs/user/operations/
---

# Operate dc

dc's operator decides what a specification may reach and what it may use: which origins a secret goes to, which
addresses are allowed, how hard a host is asked, where topics are kept. A specification (`dc:specify`) says what to
collect; the operator's configuration says what is allowed. This skill answers the operator's questions from dc's
documents, which are bundled with the plug-in.

`<plugin>` is `${CLAUDE_PLUGIN_ROOT}`; `<folder>` is the folder `dc-up.sh` was given; `dc-api.sh` is
`sh <plugin>/scripts/dc-api.sh <folder>`.

## Where to read first

| The question | Read |
|---|---|
| What is running, and where is what (the image, folders, user, ports, variables) | [Running dc](../../docs/user/operations.md): *The parts*, *The image*, *The stack* |
| What does a `data.collector.*` key do | [Configuration](../../docs/user/configuration.md): every key, its default and meaning, in a table for each concern |
| Why is a secret, login, address or redirect refused | [Security](../../docs/user/security.md) and [Logins](../../docs/user/logins.md) |
| Why is a host slow, blocked, or out of budget | [Being gentle with hosts](../../docs/user/limits.md) |
| What is the state of the server, its tasks and hosts | [REST API](../../docs/user/rest-api.md): `/health`, `/limits`, `/metrics`; operations.md *Health*, *Metrics*, *Logs* |
| A topic is damaged or has duplicates | operations.md *Integrity check and recovery* |
| Add a plug-in of your own (a query language, a fetcher, a content store) | operations.md *Adding plug-ins*; the plug-in developer's guide is in dc's repository |
| What can be collected, and the language | `dc:specify` |

## Configuration

Every key starts with `data.collector.` (the topics' client keeps its own `rawdata.*` names). The server reads its
configuration once, when it starts: a change needs `docker compose -f ... restart dc` (the files `dc-up.sh` used are in
`<folder>/.dc-files`). A key that nothing reads is not refused: **a misspelt key changes nothing and says nothing**, so
check it: `dc-api.sh health config` lists every key the server got, with each value shown as `****`.

Where to put a key in the stack `dc:start` makes:

- `<folder>/local/conf/application.properties` (mounted at `/conf`, read when present): `data.collector.http.max-body-bytes=...`.
  A key set as an environment variable of the compose file wins over the file.
- An environment variable `DC_<key exactly as written>`, such as `DC_data.collector.task.limit=100` (dots stay dots).
  `DC_HTTP_PORT` sets a different key, `HTTP_PORT`, which nothing reads.
- A **setting** a specification reads with `setting 'acme.tenant'`: `data.collector.settings.acme.tenant=...`. It is masked
  in logs and answers. A password or a token is never a setting.

## Secrets and what they may reach

A `secret 'name'` in a specification is read by dc's secrets client into guarded memory, only from the secret store the
operator names, and sent only where the operator bound it. A run that names a secret with no binding is refused before
it sends anything, which is the intended behaviour: it keeps a text from sending a credential to a host the operator
never approved.

1. Choose the store: `data.collector.secrets.provider=mounted` and `data.collector.secrets.mounted.directory=/secrets` read
   one file per secret from a folder (in the stack: `<folder>/local/secrets/specs`, mounted at `/secrets`; the file's name is
   the secret's name). Google Secret Manager and AWS Secrets Manager are other providers
   ([Secret stores](../../docs/user/security.md#secret-stores)).
2. Bind each credential: `data.collector.credentials.<name>.origins=https://api.example.com` (a `secret`, or a signer's key,
   may go there) and, for an `oauth` login's client credentials, `data.collector.credentials.<name>.issuers=https://login...`.
   A secret bound to no origin, or to issuers only, refuses the run.
3. Never put a secret's value into configuration, the compose file, a specification or this conversation. Create the file
   with the user's own tools (`umask 077; pbpaste > <folder>/local/secrets/specs/<name>`), and never print it.
4. The server's own bearer token is separate: `<folder>/local/secrets/bearer-token`. Every endpoint requires it. Rotate by
   writing a new value and restarting dc.

## Limits per host

dc spaces, caps and budgets every request per host (`limits` blocks in a text, `data.collector.limits.*` keys for the
operator). `dc-api.sh limits` lists what the host limiter holds (each host's caps, pauses, blocks and budgets);
`dc-api.sh limits <host>` shows one. A host that blocked dc (the text's `blocked when` signals, or a 429/503 answer) fails
the run's requests to it until its cool-down ends; the operator can end a block with `dc-api.sh delete /limits/<host>`.
Use this only when the source's owner agrees, and read why it blocked first.
[Being gentle with hosts](../../docs/user/limits.md) is the guide; with several instances sharing a budget, the store
`postgres` divides it ([Several instances](../../docs/user/operations.md#several-instances-postgres)).

## Health, metrics, logs

`dc-api.sh health` is the report (tasks that run, `worker-history` of those that ended, each host); `dc-api.sh health all` adds
the configuration, runtime and threads. `/health/ready` and `/health/alive` answer probes (200 or not). `/metrics` gives
Prometheus text; the setup `metrics` of dc's repository starts Prometheus and Grafana beside it. Logs go to the container's
output: `docker compose -f <folder>/compose.yaml logs dc`. Secrets, `Authorization` headers and a login's values never
reach a log or an answer; `debug=true` on a task logs bodies with secrets masked, so do not use it on a source with
personal data you cannot log.

## Topics: keeping, repairing

The topics are Avro files in `<folder>/local/rawdata/store` (each closed every minute) or PostgreSQL (`dc-up.sh <folder>
postgres`). `PUT /check-integrity/<topic>` checks that every position is there once and in order; `PUT /recovery/<topic>`
rebuilds a topic from its index into a new topic that holds nothing yet. Both take a while on a large topic and one runs at a time
per topic. [Integrity check and recovery](../../docs/user/operations.md#integrity-check-and-recovery) has the steps and the reports. Encryption of
content (`data.collector.content.rawdata.encryption.*`) and the full disk case are in the same guide.

## Going beyond a local try-out

The compose files are for development: every port is on 127.0.0.1, the PostgreSQL password is written in the file, and dc is
reached over plain HTTP with a bearer token. For a deployment: put dc behind TLS you terminate (it opens a plain HTTP
listener), keep the token and every secret in the platform's secret store (Docker secrets, Kubernetes secrets, a cloud's
secret manager), run the browsers behind an egress filter ([The browsers](../../docs/user/operations.md#the-browsers)), keep the
default address guard (`data.collector.http.allowed-addresses` only for hosts you own), and bind every credential to
the narrowest origins. [Security](../../docs/user/security.md) is the checklist, and the image's variables and the folders it
writes (`/var/lib/dc`, `/rawdata`; `/opt/dc` is read-only to the server) are in operations.md *The image*.
