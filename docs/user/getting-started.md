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
    topic --> disk["examples/target/avro/rawdata-store"]
    pages --> disk
```

## What is needed

- A copy of the dc repository. The commands of this guide start in its root unless they say otherwise.
- JDK 27, to build the server. `./mvnw` is in the repository and fetches Maven itself.
- Docker with `docker compose`, to build the image and run it.
- `curl`, `make` and `openssl`. The examples' `Makefile` makes the server's token with `openssl`.
- `jq`, to read the JSON that dc stores. It is optional.
- Access from the server to `https://data.brreg.no`, the public API of Enhetsregisteret, the Norwegian register of
  legal entities.

## Build the image

dc is not released yet. The published image will be `descoped/data-collector` on Docker Hub; until then you build the
image yourself. One script builds the server with Maven and then the debug variant of the image, tagged
`data-collector:dev`:

```sh
cd data-collector-server
./build-dev.sh
```

The script runs these two commands:

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
docker build -t data-collector:dev --target debug data-collector-server
```

`make build-data-collector-dev-image`, in `examples/`, does the same. The debug image is the regular image with the
diagnostic tools of the JDK added, none of them on. [Operations](operations.md) tells the three variants of the image
apart.

Check that the image is there:

```console
$ docker images data-collector:dev
IMAGE                ID             DISK USAGE   CONTENT SIZE   EXTRA
data-collector:dev   bcb7967a873e        383MB          114MB
```

## Start the server

The folder `examples/` has a `Makefile`, compose files and configuration profiles. The profile `filesystem` makes the
server write each topic as files under `examples/target`. Start the server with that profile and the image you built:

```sh
cd examples
make start-filesystem-dev
```

This runs `docker compose -f docker-compose-filesystem.yml up -d` with the image `data-collector:dev`. The compose
file mounts four folders of `examples/` in the container:

| Folder in `examples/` | In the container | What it holds |
|---|---|---|
| `profile/filesystem/conf` | `/conf` | the configuration, `application.properties`, and the log configuration |
| `.dc-secrets` | `/dc-secrets`, read-only | the server's token |
| `certs` | `/certs` | client certificates; empty here |
| `target` | `/target` | the topics the server writes |

The profile's `application.properties` chooses where the topics go. These are its main lines:

```properties
content.stream.connector=rawdata
rawdata.client.provider=filesystem
filesystem.storage-folder=/target/avro/rawdata-store
local-temp-folder=/target/avro/temp
```

`content.stream.connector` names the [content store](../glossary.md#content-store) the server writes topics with:
`rawdata` writes them with the rawdata client. `rawdata.client.provider=filesystem` makes the rawdata client keep them
as files, in `filesystem.storage-folder`. The image's own default is `memory`, which keeps topics only while the
server runs. [Configuration](configuration.md) has every key.

Follow the server's log with `make tail-filesystem-dev`, and stop following with Ctrl-C. The server has started when
the log has these lines:

```
22:46:26.802 [main] INFO  UndertowApplication - Started Data Collector. PID 1
22:46:26.802 [main] INFO  UndertowApplication - Listening on 0.0.0.0:9990
22:46:26.802 [main] INFO  Server - Server started in 1168ms..
```

The container runs as the user 10001. On Docker Desktop the mounted folders are writable from the container. On Linux,
`examples/target` must be writable for that user, or the server cannot write its topics.

### The bearer token

Every endpoint of the server requires a bearer token in the header `Authorization`. The server does not start without
one. The token is a [secret](../glossary.md#secret), never a value of the configuration: the server reads it with the
secrets client. The first time `make` runs in `examples/`, it makes a token of 64 random hexadecimal characters as the
file `examples/.dc-secrets/bearer-token`, which git ignores. A token of your own in that file replaces it. The server
does not start with a token shorter than 32 bytes. The file is readable by every user of the machine, as the
container's user must read it, so on a shared machine write a token of your own elsewhere and mount that.

The compose file gives the server three keys as environment variables. A variable that starts with `DC_` sets the key
after the prefix:

```yaml
environment:
  - DC_http.authentication.secrets.provider=mounted
  - DC_http.authentication.secrets.mounted.directory=/dc-secrets
  - DC_http.authentication.bearer.secret=bearer-token
```

The secrets provider `mounted` reads a secret as a file in its folder, and `http.authentication.bearer.secret` names
the file. [Security](security.md) tells more about the token and the secret stores.

The commands below send the token from the variable `DC_TOKEN`. Set it in the shell you use, in `examples/`:

```sh
export DC_TOKEN="$(cat .dc-secrets/bearer-token)"
```

### Another port

The compose file publishes the server's port 9990, and 9992 for JMX, on the loopback address of your machine only. If
another program uses port 9990, give the server another port with a compose file of your own that replaces the ports.
This one, `ports.yml`, publishes the server on port 19967 of the loopback address:

```yaml
services:
  data-collector-filesystem:
    ports: !override
      - 127.0.0.1:19967:9990
```

Start the server with both files, and a project name of your own:

```sh
WORKDIR="$PWD" PROFILE=filesystem DC_IMAGE=data-collector:dev \
  docker compose -p dc-getting-started -f docker-compose-filesystem.yml -f ports.yml up -d
```

The answers in this guide come from a server started this way, on port 19967. With `make start-filesystem-dev` the
port is 9990: use that port in every address below.

### Check that the server answers

Without the token the server answers `401 Unauthorized`, and names the scheme it takes:

```console
$ curl -i 'http://localhost:19967/ping'
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0
```

With the token, `/ping` answers `200 OK` with no body, and `/health/ready` answers `200 OK` when the server is ready:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:19967/ping'
HTTP/1.1 200 OK
Content-Length: 0

$ curl -i -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:19967/health/ready'
HTTP/1.1 200 OK
Content-Length: 0
```

The answers in this guide show the status line and the body; most headers are left out.
[Operations](operations.md) tells what the health addresses answer.

## The example specification

The specification of this guide is `examples/specs/enhetsregisteret-test-spec.dc`. It asks Enhetsregisteret for its
organisations, twenty to a page, and keeps each organisation:

```text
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
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X POST 'http://localhost:19967/specifications/validate' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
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
offsets in the text. [The REST API](rest-api.md) describes the diagnostic object.

The image can also check a specification file without a server. It checks the file as the server would, prints the
result and runs nothing:

```console
$ docker run --rm --volume "$PWD/specs/enhetsregisteret-test-spec.dc:/spec.dc:ro" \
         --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc
/spec.dc: valid
```

It ends with the exit code 1 when the file has a mistake, and prints each diagnostic on a line of its own.

## Run the specification

`PUT /tasks` checks the specification as `/specifications/validate` does, and starts a task when it is valid. The
query parameters are [task settings](../glossary.md#task-settings):

- `limit=499` ends the task early. The count adds one for each page and one for each item, so this task asks for 24
  pages and keeps 476 organisations. Without a limit, the task collects until the source ends.
- `read-ahead=30` lets the feed ask for its next page while fewer than 30 positions are waiting to be written.

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT 'http://localhost:19967/tasks?limit=499&read-ahead=30' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
HTTP/1.1 201 Created
Content-Length: 0
```

`make collect-enheter-test` sends the same request, to port 9990. The answer has no body and does not give the id of
the task. A specification that is not valid starts no task: the answer is `400 Bad Request`, with its diagnostics.

A topic has one writer, so the server runs one task on a topic at a time. The same request while the task runs is
answered `409 Conflict`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT 'http://localhost:19967/tasks?limit=499&read-ahead=30' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
HTTP/1.1 409 Conflict
Content-Length: 0
```

## Follow the task

`GET /tasks` lists the running tasks:

```console
$ curl -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:19967/tasks'
```

```http
[ {
  "task-id" : "01a257d6-a760-7088-88a8-08c651c4051e",
  "specification-id" : "Enhetsregisteret",
  "description" : "Collect enhetsregiseret"
} ]
```

`GET /health` reports on each running task under `worker-<task-id>`: how many requests it has sent, its topic and the
positions it has published. When a task ends, it leaves `GET /tasks`, and its last report moves to the list
`worker-history`, the newest first. This task ended in less than two seconds. Its report, trimmed:

```console
$ curl -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:19967/health'
```

```http
{
  "status" : "UP",
  "worker-history" : [ {
    "status" : "COMPLETED",
    "worker-id" : "01a257d6-a760-7088-88a8-08c651c4051e",
    "specificationId" : "Enhetsregisteret",
    "name" : "Collect enhetsregiseret",
    "started" : "2026-12-08T22:46:55.076Z",
    "ended" : "2026-12-08T22:46:56.763Z",
    "request-info" : {
      "request-count" : 24,
      "retry-on-failure-count" : 0
    },
    "content-stream" : {
      "topic" : "enhetsregister",
      "start-position" : "916627939",
      "last-position" : "933741958",
      "page-document-count" : 23,
      "page-entry-count" : 476,
      "published-position-count" : 476
    }
  } ],
  "host-limits" : [ {
    "host" : "data.brreg.no",
    "limit" : 20,
    "inFlight" : 0,
    "block" : null
  } ]
}
```

`COMPLETED` says that the task ended as it should. A task that fails ends `FAILED`, and the server's log says why.
`host-limits` shows the [host limiter](../glossary.md#host-limiter), which decides how many requests dc sends to a
host at once; [Concepts](concepts.md) tells how.

A task without a limit runs until the source ends. To stop a task before it ends, cancel it with its id from
`GET /tasks`. The server answers `200 OK`, and the task ends `CANCELED`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X DELETE \
       'http://localhost:19967/tasks/01a257da-30f2-79d6-bd48-337f37d86ac5'
HTTP/1.1 200 OK
```

An id that no running task has is answered `400 Bad Request`.

## See what was stored

### The topic on disk

The task wrote two topics: `enhetsregister`, with one position for each organisation, and `enhetsregister-pages`,
with each [page](../glossary.md#page) it completed. The profile keeps them under `examples/target/avro`:

```console
$ find target/avro -type f
target/avro/temp/enhetsregister-pages/.lock
target/avro/temp/enhetsregister/.lock
target/avro/rawdata-store/enhetsregister-pages/segments/0000000000000000000.avro
target/avro/rawdata-store/enhetsregister/segments/0000000000000000000.avro
```

Each topic is a folder of segments, Avro files of the rawdata client. The server reads them back; they are not meant
to be read by hand.

### Read the messages

The server can write the messages of one topic as plain files, one folder for each position. Three keys turn this on.
A file `application-override.properties` beside `application.properties` adds keys to the profile, and git ignores
it. Write it as `examples/profile/filesystem/conf/application-override.properties`:

```properties
data.collector.rawdata.dump.enabled=true
data.collector.rawdata.dump.topic=enhetsregister
data.collector.rawdata.dump.location=/target/dump
```

The server reads the keys when it starts, so restart it:

```sh
docker compose -p dc-getting-started restart
```

With `make start-filesystem-dev`, the project name is `examples`, the name of the folder. The log then has the line
`Starting rawdata exporter!`. The server writes every message of the topic, from its first position, and goes on with
those a later task adds while the server runs. Each position is a folder under `target/dump/enhetsregister`, with one
file for each part of the message:

```console
$ ls target/dump/enhetsregister | wc -l
     476
$ ls target/dump/enhetsregister/916627939
enhet.json
manifest.json
```

`enhet.json` is the organisation, as Enhetsregisteret gave it. Here a few of its fields:

```console
$ jq '{organisasjonsnummer, navn, organisasjonsform: .organisasjonsform.beskrivelse}' \
     target/dump/enhetsregister/916627939/enhet.json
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
      "request-duration-nano-time": 279711583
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
its version.

### Check the topic

The integrity check reads a topic from its first position to its last and counts the positions that are on it more
than once. Start it with `PUT`, and read its result with `GET`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT 'http://localhost:19967/check-integrity/enhetsregister'
HTTP/1.1 201 Created

$ curl -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:19967/check-integrity/enhetsregister'
```

```http
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-12-08T22:47:23.961Z",
  "ended" : "2026-12-08T22:47:23.990Z",
  "since" : "0 days, 0 hours, 0 minutes, 3 seconds, 37 millis",
  "firstPosition" : "916627939",
  "lastPosition" : "933741958",
  "currentPosition" : "933741958",
  "checkedPositions" : 476,
  "averageCheckedPositionsPerSecond" : 158.67,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
```

The positions are what the source gives, so yours differ. `status` is `RUNNING` while the check reads, and `CLOSED`
when it is done. [Operations](operations.md) tells more about
the integrity check.

## Run it again

Run the same request again, when the first task has ended. The new task does not start from the first page. It
[resumes](../glossary.md#resume): it reads the last [page mark](../glossary.md#page-mark) of `enhetsregister-pages`
and goes on from there. The limit had cut the 24th page, so the task asks for that page again and writes only the
organisations that are not on the topic yet. Its report, trimmed:

```http
{
  "status" : "COMPLETED",
  "request-info" : {
    "request-count" : 24
  },
  "content-stream" : {
    "topic" : "enhetsregister",
    "start-position" : "837274192",
    "last-position" : "920152201",
    "page-entry-count" : 476,
    "published-position-count" : 460
  }
}
```

The task read 476 organisations and published 460: the 16 others were on the topic from the first task. A topic holds
each position once. [Concepts](concepts.md) tells how the stream keeps this.

## Stop the server

```sh
make stop-filesystem-dev
```

This runs `docker compose -f docker-compose-filesystem.yml down -v`, which stops the server and removes its container.
The server asks its running tasks to stop, and waits for them at most 30 seconds
(`data.collector.worker.stop.timeoutInSeconds`) before it closes its topics. A server started with
`-p dc-getting-started` is stopped with the same name:

```sh
docker compose -p dc-getting-started down -v
```

The topics stay in `examples/target`, and the token in `examples/.dc-secrets`. Remove `examples/target` to start
again from nothing. What the server keeps in the container, among it the index of the integrity check and what the
host limiter learned of each host, is under `/var/lib/dc` and goes with the container.

## Where to go next

- [Concepts](concepts.md): what a specification, a task, a topic, a position and a page are, and what the stream
  guarantees.
- [Writing a specification](specifications.md): a specification of your own, step by step, with a dry run of one page.
- [Crawling a web site](crawling.md) and [Logins](logins.md): the other kinds of source, and sources that need a login.
- [The specification language](../language/README.md): the rules of every word.
- [The REST API](rest-api.md): every endpoint, its parameters and its answers.
- [Configuration](configuration.md): every key, and how to set it.
- [Operations](operations.md): the image, the other compose setups of `examples/`, plug-ins, health and metrics.
- [Security](security.md): the token, secrets and where credentials may go.
