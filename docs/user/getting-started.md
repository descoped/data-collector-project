---
title: "Getting started"
description: >-
  From nothing to a first topic: build the image, start the server with its token, check and run a specification
  against Enhetsregisteret, follow the task, read what was stored, stop.
order: 1
section: Start
---

# Getting started with Data Collector

This guide takes you from nothing to a first topic in Data Collector (dc). You build the image, start the server,
check a specification, run it against the public API of Enhetsregisteret, follow the task while it runs, read what it
stored, and stop the server. It is for people who run dc and have not run it before.

dc is a server that collects data from HTTP sources. A [specification](../glossary.md#specification) is a text that
says what to ask a source for and what to keep. The server runs a specification as a [task](../glossary.md#task), and
the task publishes each thing it collects as a [position](../glossary.md#position) on a
[topic](../glossary.md#topic). The guide shows this at work; [Concepts](concepts.md) explains the ideas.

```mermaid
flowchart LR
    spec["enhetsregisteret-test-spec.dc"] -->|"PUT /tasks"| server["dc server"]
    server -->|"GET /enheter/?page=..."| brreg["data.brreg.no"]
    server --> topic["topic enhetsregister"]
    server --> pages["topic enhetsregister-pages"]
    topic --> disk["data-collector-server/local/rawdata/store"]
    pages --> disk
```

## What is needed

- A copy of the dc repository. The commands of this guide start in its root unless they say otherwise.
- JDK 27, to build the server. `./mvnw` is in the repository and fetches Maven itself.
- Docker with `docker compose`, to build the image and run it.
- [`just`](https://just.systems), which runs the tasks of the repository's `justfile`, and `curl` and `openssl`.
  `just` makes the server's token with `openssl`.
- `jq`, to read the JSON that dc stores. It is optional.
- Access from the server to `https://data.brreg.no`, the public API of Enhetsregisteret, the Norwegian register of
  legal entities.

`just` with no arguments lists every task.

## Start the server

dc is not released yet. The published image will be `descoped/data-collector` on Docker Hub; until then you build the
image yourself. One command builds the server with Maven, builds its image, starts it with a browser for crawls, and
waits until the server is ready:

```sh
just up
```

`just up` runs these commands:

```sh
rm -rf data-collector-server/target/dependency data-collector-server/target/classpath
./mvnw -pl data-collector-server -am package -DskipTests
just token
DC_USER="$(id -u):0" docker compose --project-directory data-collector-server \
  -f data-collector-server/compose.yaml up --build --detach --wait
```

The image is the regular variant, tagged `data-collector:dev`. [Operations](operations.md) tells the three variants
apart. The compose file, `data-collector-server/compose.yaml`, starts two containers: the server, and Lightpanda, the
browser that crawls which render their pages use. It mounts four folders of `data-collector-server/local/`, which
git ignores, in the server's container:

| Folder in `data-collector-server/local/` | In the container | What it holds |
|---|---|---|
| `rawdata` | `/rawdata` | the topics the server writes, as Avro files |
| `conf` | `/conf`, read-only | configuration of your own, `application.properties`; empty here |
| `certs` | `/certs`, read-only | client certificates, one folder for each; empty here |
| `secrets/specs` | `/secrets`, read-only | the secrets of specifications, one file for each; empty here, and read only when the configuration names it ([Operations](operations.md#the-stack)) |

The compose file sets where the topics go as environment variables. A variable that starts with `DC_` sets the key
after the prefix. These are its main lines:

```yaml
DC_rawdata.client.provider: filesystem
DC_filesystem.storage-folder: /rawdata/store
DC_local-temp-folder: /rawdata/temp
```

The server writes topics with the rawdata client (`data.collector.content.store=rawdata`, the image's default).
`rawdata.client.provider=filesystem` makes the rawdata client keep them as files, in `filesystem.storage-folder`. The
image's own default is `memory`, which keeps topics only while the server runs. The compose file also names the folder
of client certificates (`data.collector.certs.directory`) and the browser (`data.collector.browser.endpoints`).
[Configuration](configuration.md) has every key.

The server runs as your user, in group 0, so the files it writes in `local/rawdata` are yours. Follow its log with
`just logs`, and stop following with Ctrl-C. The server has started when the log has these lines:

```
01:38:09.444 [main] INFO  UndertowApplication - Started Data Collector. PID 1
01:38:09.444 [main] INFO  UndertowApplication - Listening on 0.0.0.0:9990
01:38:09.444 [main] INFO  Server - Server started in 1884ms..
```

### The bearer token

Every endpoint of the server requires a bearer token in the header `Authorization`. The server does not start without
one. The token is a [secret](../glossary.md#secret), never a value of the configuration: the server reads it with the
secrets client. The first time, `just token`, which `just up` runs, makes a token of 64 random hexadecimal characters
as the file `data-collector-server/local/secrets/bearer-token`, readable by you alone. It also makes the folders of
the table above, and the content key of the setup `encrypted` ([Operations](operations.md#the-stack)). A token of your
own in that file replaces it. The server does not start with a token shorter than 32 bytes.

The compose file gives the file to the server as a compose secret, in `/run/secrets`, and names it with three keys:

```yaml
DC_data.collector.server.authentication.secrets.provider: mounted
DC_data.collector.server.authentication.secrets.mounted.directory: /run/secrets
DC_data.collector.server.authentication.bearer.secret: bearer-token
```

The secrets provider `mounted` reads a secret as a file in its folder, and
`data.collector.server.authentication.bearer.secret` names the file. [Security](security.md) tells more about the
token and the secret stores.

The commands below send the token from the variable `DC_TOKEN`, to the address in the variable `DC`. Set both in the
shell you use, in the root of the repository:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

`just tasks`, `just health` and `just run` send the token themselves.

### Another port

The compose file publishes the server's port 9990, and 9992 for JMX, on the loopback address of your machine only. If
another program uses port 9990, give the server another port with `DC_PORT`, and set `DC` to match:

```sh
DC_PORT=19967 just up
export DC=http://localhost:19967
```

The answers in this guide come from the debug image of the repository, started with the keys and folders of the
compose file, on a port of its own. Ids, times and positions differ from one run to the next.

### Check that the server answers

Without the token the server answers `401 Unauthorized`, and names the scheme it takes:

```console
$ curl -i "$DC/ping"
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0
```

With the token, `/ping` answers `200 OK` with no body, and `/health/ready` answers `200 OK` when the server is ready:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" "$DC/ping"
HTTP/1.1 200 OK
Content-Length: 0

$ curl -i -H "Authorization: Bearer $DC_TOKEN" "$DC/health/ready"
HTTP/1.1 200 OK
Content-Length: 0
```

The answers in this guide show the status line and the body; most headers are left out.
[Operations](operations.md#health) tells what the health addresses answer.

## The example specification

The specification of this guide is `collectors/brreg/specs/enhetsregisteret-test-spec.dc`, of the Brreg
[collector](../../collectors/brreg/README.md). It asks Enhetsregisteret for its
organisations, twenty to a page, and keeps each organisation:

```dc
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header accept = "application/json"
  }

  feed enheter "/enheter/?page=${page}&size=20" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
}
```

- `specification Enhetsregisteret "Collect enhetsregiseret"` gives the specification its id and a description.
- The [uses line](../glossary.md#uses-line) names the [features](../glossary.md#feature) of the language the text
  uses, each with its version: `api 1`, to collect from an API, and `jq 1`, the query language jq.
- `topic "enhetsregister"` names the topic the task writes to.
- `source` gives the URL that every path of the text is relative to, and the headers sent with every request.
- `feed enheter` is a [function](../glossary.md#function) that asks for a source page by page. Its URL reads the
  paging value `${page}`, which starts at 0 (`start page = 0`). After each page, `next page` reads the page's number
  from the answer and adds one.
- `items` finds the organisations of a page with a jq query. Each one is an item, and its `organisasjonsnummer`, the
  organisation number, is its position on the topic.
- `store enhet` stores the item under the name `enhet`.

[Writing a specification](specifications.md) tells how to write one of your own, and
[api 1](../language/api.md) has the rules of each word.

## Check a specification

`POST /specifications/validate` checks a specification without running it. It sends nothing to the source and writes
nothing. The body is the text of the specification. `--data-binary` sends the file as it is:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X POST "$DC/specifications/validate" \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @collectors/brreg/specs/enhetsregisteret-test-spec.dc
HTTP/1.1 200 OK
Content-Type: application/json
```

```http
{
  "valid" : true,
  "diagnostics" : [ ]
}
```

A text with a mistake is answered `200 OK` too, with `"valid": false` and a
[diagnostic](../glossary.md#diagnostic) for each mistake. Here the uses line is `uses api 1`, without `jq 1`:

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "spec.not-in-uses",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 277,
      "end" : 279
    },
    "line" : 11,
    "column" : 11,
    "message" : "a query in jq is a query of the feature jq, which the uses line does not name: a text names every feature it uses there, such as uses jq 1"
  } ]
}
```

The code says what kind of mistake it is, `line` and `column` say where it starts, and `range` gives its place as
offsets in the text. [The REST API](rest-api.md#the-diagnostic-object) describes the diagnostic object.

The image can also check a specification file without a server. It checks the file as the server would, prints the
result and runs nothing:

```console
$ docker run --rm --volume "$PWD/collectors/brreg/specs/enhetsregisteret-test-spec.dc:/spec.dc:ro" \
         --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc
/spec.dc: valid
```

`just check collectors/brreg/specs/enhetsregisteret-test-spec.dc` builds the image and does the same, and takes
several files.

It ends with the exit code 1 when the file has a mistake, and prints each diagnostic on a line of its own. Here
`enheter-without-jq.dc` is the example with `uses api 1` as its uses line:

```console
$ docker run --rm --volume "$PWD/enheter-without-jq.dc:/spec.dc:ro" \
         --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc
/spec.dc: ERROR spec.not-in-uses (specification) [277-279] at /spec.dc:11:11: a query in jq is a query of the feature jq, which the uses line does not name: a text names every feature it uses there, such as uses jq 1
```

## Run the specification

`PUT /tasks` checks the specification as `/specifications/validate` does, and starts a task when it is valid. The
query parameters are [task settings](../glossary.md#task-settings):

- `limit=499` ends the task early. The count starts at -1 and adds one for each page and one for each item, so this
  task asks for 24 pages and keeps 476 organisations. Without a limit, the task collects until the source ends.
- `read-ahead=30` lets the feed ask for its next page while fewer than 30 positions are waiting to be written.

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT "$DC/tasks?limit=499&read-ahead=30" \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @collectors/brreg/specs/enhetsregisteret-test-spec.dc
HTTP/1.1 201 Created
Content-Length: 0
```

`just run collectors/brreg/specs/enhetsregisteret-test-spec.dc limit=499 read-ahead=30` sends the same request. The
answer has no body and does not give the id of the task. A specification that is not valid starts no task: the answer
is `400 Bad Request`, with its diagnostics.

A topic has one writer, so the server runs one task on a topic at a time. The same request while the task runs is
answered `409 Conflict`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT "$DC/tasks?limit=499&read-ahead=30" \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @collectors/brreg/specs/enhetsregisteret-test-spec.dc
HTTP/1.1 409 Conflict
Content-Length: 0
```

## Follow the task

`GET /tasks` lists the running tasks:

```console
$ curl -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
```

```http
[ {
  "task-id" : "01a26d0d-39b4-7684-9013-f1bf1c6f1b77",
  "specification-id" : "Enhetsregisteret",
  "description" : "Collect enhetsregiseret"
} ]
```

`GET /health` reports on each running task under `worker-<task-id>`: how many requests it has sent, its topic and the
positions it has published. When a task ends, it leaves `GET /tasks`, and its last report moves to the list
`worker-history`, the newest first, which keeps the latest 25 while the server runs. This task ended in less than
two seconds.
Its report, trimmed:

```console
$ curl -H "Authorization: Bearer $DC_TOKEN" "$DC/health"
```

```http
{
  "status" : "UP",
  "worker-history" : [ {
    "status" : "COMPLETED",
    "worker-id" : "01a26d0d-39b4-7684-9013-f1bf1c6f1b77",
    "specificationId" : "Enhetsregisteret",
    "name" : "Collect enhetsregiseret",
    "started" : "2026-12-13T01:38:33.016Z",
    "ended" : "2026-12-13T01:38:34.620Z",
    "request-info" : {
      "request-count" : 24,
      "retry-on-failure-count" : 0
    },
    "content-stream" : {
      "topic" : "enhetsregister",
      "start-position" : "916627939",
      "last-position" : "927370743",
      "page-document-count" : 24,
      "page-entry-count" : 476,
      "published-position-count" : 476
    }
  } ],
  "host-limits" : [ {
    "host" : "data.brreg.no",
    "limit" : 26,
    "inFlight" : 0,
    "waiting" : 0,
    "block" : null
  } ]
}
```

`COMPLETED` says that the task ended as it should. A task that fails ends `FAILED`, and the server's log says why.
`host-limits` shows the [host limiter](../glossary.md#host-limiter), which decides how many requests dc sends to a
host at once; [Concepts](concepts.md#limits-per-host) tells how.

A task without a limit runs until the source ends. To stop a task before it ends, cancel it with its id from
`GET /tasks`. The server answers `200 OK`, and the task ends `CANCELED`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X DELETE "$DC/tasks/01a26d0d-81ae-7f0f-9718-003a5cb63efa"
HTTP/1.1 200 OK
```

An id that no running task has is answered `400 Bad Request`. `just stop <task-id>` sends the same request.

## See what was stored

### The topic on disk

The task wrote two topics: `enhetsregister`, with one position for each organisation, and `enhetsregister-pages`, with
a record of each [page](../glossary.md#page) it completed. The compose file keeps them under
`data-collector-server/local/rawdata`:

```console
$ find data-collector-server/local/rawdata -type f
data-collector-server/local/rawdata/store/.rawdata-store
data-collector-server/local/rawdata/store/enhetsregister-pages/segments/0000000000000000000.avro
data-collector-server/local/rawdata/store/enhetsregister/segments/0000000000000000000.avro
data-collector-server/local/rawdata/temp/enhetsregister-pages/.lock
data-collector-server/local/rawdata/temp/enhetsregister/.lock
```

Each topic is a folder of segments, Avro files of the rawdata client, on your machine where any reader of Avro opens
them. The server reads them back when a task resumes.

### Check the topic

The [integrity check](../glossary.md#integrity-check) reads a topic from its first position to its last and counts
the positions that are on it more than once. Start it with `PUT`, and read its result with `GET`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT "$DC/check-integrity/enhetsregister"
HTTP/1.1 201 Created

$ curl -H "Authorization: Bearer $DC_TOKEN" "$DC/check-integrity/enhetsregister"
```

```http
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-12-13T01:44:07.154Z",
  "ended" : "2026-12-13T01:44:07.214Z",
  "since" : "0 days, 0 hours, 0 minutes, 0 seconds, 60 millis",
  "firstPosition" : "916627939",
  "lastPosition" : "927370743",
  "currentPosition" : "927370743",
  "checkedPositions" : 476,
  "averageCheckedPositionsPerSecond" : 7933.34,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
```

The positions are what the source gives, so yours differ. `status` is `RUNNING` while the check reads, and `CLOSED`
when it is done. [Operations](operations.md#integrity-check-and-recovery) tells more about the integrity check.

### Read the messages

The server can write the messages of one topic as plain files, one folder for each position. Three keys turn this on.
The server reads keys of your own from `/conf/application.properties`, which is the file
`data-collector-server/local/conf/application.properties`. Write it with these lines:

```properties
data.collector.dump.enabled=true
data.collector.dump.topic=enhetsregister
data.collector.dump.directory=/rawdata/dump
```

The server reads the keys when it starts, so restart it:

```sh
just restart
```

The log then has the line `Starting rawdata exporter!`. The server writes every message of the topic, from its first
position, and goes on with those a later task adds while the server runs. Each position is a folder under
`data-collector-server/local/rawdata/dump/enhetsregister`, with one file for each part of the message:

```console
$ ls data-collector-server/local/rawdata/dump/enhetsregister | wc -l
     476
$ ls data-collector-server/local/rawdata/dump/enhetsregister/916627939
enhet.json
manifest.json
```

Not finished: the integrity check and the dump read a topic through one reader. A check of the topic the dump writes
counts no position, ends `CLOSED` after `data.collector.integrity-check.timeout` (15 seconds), and stops the dump until
the server restarts. Check a topic while the dump writes another one, or with the dump off.

`enhet.json` is the organisation, as Enhetsregisteret gave it. Here a few of its fields:

```console
$ jq '{organisasjonsnummer, navn, organisasjonsform: .organisasjonsform.beskrivelse}' \
     data-collector-server/local/rawdata/dump/enhetsregister/916627939/enhet.json
```

```json
{
  "organisasjonsnummer": "916627939",
  "navn": "- P A L M E R A -",
  "organisasjonsform": "Forening/lag/innretning"
}
```

`manifest.json` tells what dc stored and how it got it: the URL of the page, the topic and the position, the name of
the content (`enhet`), its type and length, and the headers of the request and of the answer. dc masks the values of
headers such as `set-cookie`. Trimmed:

```json
[
  {
    "metadata": {
      "resource-type": "entry",
      "correlation-id": "",
      "url": "https://data.brreg.no/enhetsregisteret/api/enheter/?page=0&size=20",
      "topic": "enhetsregister",
      "position": "916627939",
      "content-key": "enhet",
      "content-type": "application/json",
      "content-length": 1756,
      "request-duration-nano-time": 281216625
    },
    "http-info": {
      "statusCode": 200,
      "request-headers": {
        "accept": "application/json",
        "Accept-Encoding": "gzip, deflate",
        "User-Agent": "data-collector/<version>"
      },
      "response-headers": {
        "content-type": "application/json",
        "set-cookie": "****,****"
      }
    }
  }
]
```

dc adds `Accept-Encoding` and `User-Agent` itself, where the specification sets none. The `User-Agent` names dc and
its version. An item that `items` splits from a page has no size or SHA-256 of its own in the manifest; a document
stored as the source gave it, such as the answer of a request for each item, has them
([Concepts](concepts.md#topic-position-and-the-content-stream)).

## Run it again

Run the same request again, when the first task has ended. The new task does not start from the first page. It
[resumes](../glossary.md#resume): it reads the last record of `enhetsregister-pages`, which holds the feed's last
[page mark](../glossary.md#page-mark), and goes on from there. The limit had cut the 24th page, so the task asks for
that page again, `page=23`, and does not write again the 16 organisations of it that are on the topic. Its report,
trimmed:

```http
{
  "status" : "COMPLETED",
  "request-info" : {
    "request-count" : 24
  },
  "content-stream" : {
    "topic" : "enhetsregister",
    "start-position" : "821066212",
    "last-position" : "920152201",
    "page-entry-count" : 460,
    "published-position-count" : 460
  }
}
```

The 16 organisations it skipped count against its limit, so it published 460. The dump goes on with them while the
server runs, and its folder now has a folder for each of the 936 positions of the two tasks:

```console
$ ls data-collector-server/local/rawdata/dump/enhetsregister | wc -l
     936
```

A topic holds each position once. [What the stream guarantees](concepts.md#what-the-stream-guarantees) tells how the
stream keeps this.

## Stop the server

```sh
just down
```

This runs `docker compose --project-directory data-collector-server -f data-collector-server/compose.yaml down`, which
stops the server and the browser and removes their containers. The server asks its running tasks to stop, and waits
for them at most 30 seconds (`data.collector.worker.stop-timeout`, `PT30S`) before it closes its topics, but
`compose.yaml` sets no `stop_grace_period`, so Docker stops the container after its default of 10 seconds.

The topics stay in `data-collector-server/local/rawdata`, and the token in `data-collector-server/local/secrets`.
`just clean` stops the server too and removes `local/rawdata`, to start again from nothing. What the server keeps in
the container, among it the index of the integrity check and what the host limiter learned of each host, is under
`/var/lib/dc` and goes with the container.

To start the image without `just` and compose, as a server of your own, [Operations](operations.md#starting) gives
the `docker run` command and what the server does when it starts.

## Where to go next

- [Concepts](concepts.md): what a specification, a task, a topic, a position and a page are, what the stream
  guarantees, and the ways dc collects.
- [Writing a specification](specifications.md): a specification of your own, step by step, with a dry run of one page.
- [Crawling a site](crawling.md), [Connectors](connectors.md) and [Logins](logins.md): a crawl of a web site, a
  connector that walks one product, and sources that need a login.
- [Drafting from an API document](drafts.md): a first specification from an OData `$metadata` or an OpenAPI document.
- [The specification language](../language/README.md): the rules of every word.
- [The REST API](rest-api.md): every endpoint, its parameters and its answers.
- [Configuration](configuration.md): every key, and how to set it.
- [Operations](operations.md): the image, the other setups of the stack (PostgreSQL, encryption, metrics, buckets),
  plug-ins, health and metrics.
- [Security](security.md): the token, secrets and where credentials may go.
