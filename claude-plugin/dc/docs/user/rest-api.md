---
title: "The REST API"
description: "Every server endpoint: its purpose, request, responses and status codes, with an example of each."
order: 13
---

# The REST API

This page is the reference of the dc server's HTTP endpoints. For each endpoint it describes the purpose, the request
and the responses with their status codes, and shows one example. It is for people who call the server from a shell, a
script or a tool. To write, validate and dry run a specification, see [Collecting from an API](specifications.md). To
run the server, see [Running dc](operations.md).

## Calling the server

The server serves HTTP on one port, `data.collector.server.port` (9990 in the image). Every path starts at the root.
The examples set the base URL and the token in two variables, as [Getting started](getting-started.md) does:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

The examples ran against the Acme stand-in, started with `just up acme` ([How the examples were
run](getting-started.md#how-the-examples-were-run)). Each response shows the status line, the headers and the body as
the server sent them, without `Date` and `Connection`. Where a command trims a response, it does so with `jq` in the
command.

### A long-running task

A task of `acme-orders.dc` ends within a second. The examples of a running task use this copy of it. It requests at
most two pages a minute, writes to its own topic, and starts at the page set by its parameter `first`. Save it as
`data-collector-server/local/acme-slow.dc`:

```dc
specification AcmeOrdersFrom "Acme orders, two pages a minute" {
  uses api 1, jq 1
  topic "acme-orders-from"
  parameter first = 1

  source "https://api.example.com" {
    header accept = "application/json"

    limits {
      at most 2 per minute
    }
  }

  feed orders "/orders?page=${page}" {
    start page = "${first}"
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

### Authentication

Every endpoint requires the server's token, including `/ping` and `/health`. A request is authorized when its
`Authorization` header is `Bearer` followed by the token. The word `Bearer` is case-insensitive. Any other request
gets `401` with a challenge and no body:

```console
$ curl -si "$DC/ping"
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0

$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/ping"
HTTP/1.1 200 OK
Content-Length: 0
```

The server reads the token from a secret store at startup. [The server's token](security.md#the-servers-token)
describes how it is created, stored and changed.

### Paths and methods

The first segment of a path selects the endpoint. An unknown first segment returns `404` with no body, and so does
`/`. A method the endpoint does not support, or an unknown sub-path below it, returns `400` with no body:

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/nosuch"
HTTP/1.1 404 Not Found
Content-Length: 0

$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
HTTP/1.1 400 Bad Request
Content-Length: 0
```

A `{topic}` in a path is a topic name: a letter or a digit, then letters, digits, `_`, `.` and `-`, at most 100
characters. A path with an invalid name returns `400`.

### Errors

The server returns an error in one of three forms:

| Form | When |
|---|---|
| a status, no body | an unknown path (`404`), an unsupported method or path (`400`), a missing token (`401`), and other cases this page lists |
| `{"message": "..."}` | a query parameter, a name or a body the endpoint cannot parse, and the `/limits`, `/admissions`, `/language`, `/specifications` and `/topics` responses when nothing is found |
| `{"diagnostics": [...]}` | a specification that `PUT /tasks` or the dry run refuses, with one [diagnostic](#the-diagnostic-object) for each finding |

A message names what is wrong, never a value that was sent. An internal server error returns `500` with no body and is
logged. The endpoints of stored specifications, drafts and topics return `500` with a message that contains only the
failure's class name.

The body of `PUT /tasks`, `PUT /specifications/{name}` and each `POST` under `/specifications` is limited to
`data.collector.server.max-body-bytes`, 16 MiB by default. A larger body is not read. The server returns `413`, closes
the connection, and writes the message on one line:

```console
$ head -c 17000000 /dev/zero \
    | curl -si -X POST "$DC/specifications/validate" \
        -H "Authorization: Bearer $DC_TOKEN" --data-binary @-
HTTP/1.1 413 Request Entity Too Large
Content-Type: application/json
Content-Length: 76

{"message":"The body is larger than the server accepts"}
```

### CORS

CORS is disabled unless `data.collector.server.cors.allow.origin` is set. When it is enabled, a preflight request from
an allowed origin returns `204` without the token, and every other request still requires it. [CORS and
JMX](security.md#cors-and-jmx) lists the keys and the rules.

## Endpoints

The endpoints that run and validate specifications:

| Path | Method | Purpose |
|---|---|---|
| `/tasks` | `PUT` | [Starts a task](#start-a-task) from a specification. |
| `/tasks` | `GET` | [Lists the running tasks](#list-the-running-tasks). |
| `/tasks/{task-id}` | `DELETE` | [Stops a task](#stop-a-task). |
| `/specifications/validate` | `POST` | [Validates a specification](#check-a-specification) without running it. |
| `/specifications/dry-run` | `POST` | [Tries one page](#try-one-page) of a specification against a saved response. |
| `/specifications/probe` | `POST` | [Fetches one response](#fetch-one-response) from a source, for one function. |
| `/specifications/format` | `POST` | [Formats a specification](#format-a-specification) in the language's standard layout. |
| `/specifications/outline` | `POST` | [Outlines a specification](#outline-a-specification): its parameters and functions, with their lines. |
| `/specifications/draft` | `GET` | [Lists the API document readers](#draft-from-an-api-document). |
| `/specifications/draft` | `POST` | [Drafts a specification](#draft-from-an-api-document) from an API document. |

The endpoints of stored specifications and topic content:

| Path | Method | Purpose |
|---|---|---|
| `/specifications` | `GET` | [Lists the stored specifications](#stored-specifications). |
| `/specifications/{name}` | `GET`, `PUT`, `DELETE` | [Reads, writes and deletes](#stored-specifications) one. |
| `/topics` | `GET` | [Lists the topics](#list-the-topics) the server knows. |
| `/topics/{topic}/messages` | `GET` | [Lists the messages](#list-the-messages) of a topic. |
| `/topics/{topic}/messages/{id}/content/{key}` | `GET` | [Returns the bytes](#read-one-content) of one content. |

The endpoints that report the server's features and state:

| Path | Method | Purpose |
|---|---|---|
| `/language` | `GET` | [Lists the language features](#list-the-features) the server has. |
| `/language/{feature}/{version}` | `GET` | [Returns one feature's document](#one-features-document), for tools. |
| `/limits` | `GET` | [Lists the hosts](#read-the-limits) the host limiter tracks. |
| `/limits/{host}` | `GET` | [Returns one host's state](#read-the-limits). |
| `/limits/{host}` | `DELETE` | [Ends a block](#end-a-block) on a host, or a hold on its budgets. |
| `/admissions` | `POST` | [Waits for a permit](#admit-a-clients-request) for a request that the client sends itself. |
| `/admissions/{id}/answer` | `POST` | [Reports the response](#report-the-response) to that request, and releases the permit. |
| `/admissions/{id}` | `DELETE` | [Releases the permit](#release-a-permit-unused) of a request that was not sent. |
| `/health` | `GET` | [Reports the server](#the-health-report), its tasks and its hosts. |
| `/health/alive`, `/health/ready` | `GET` | [Liveness and readiness probes](#liveness-and-readiness). |
| `/ping` | any | [Returns 200](#ping). |
| `/metrics` | `GET` | [Returns the metrics](#metrics) in the Prometheus text format. |

The endpoints that check and repair a topic:

| Path | Method | Purpose |
|---|---|---|
| `/check-integrity/{topic}` | `PUT` | [Starts an integrity check](#start-a-check) of a topic. |
| `/check-integrity` | `GET` | [Lists the checks](#list-the-checks). |
| `/check-integrity/{topic}` | `GET` | [Returns a check's summary](#read-a-checks-summary). |
| `/check-integrity/{topic}/full` | `GET` | [Returns the summary with the duplicates](#read-the-duplicates). |
| `/check-integrity/{topic}` | `DELETE` | [Stops a check](#stop-a-check). |
| `/recovery/{topic}` | `PUT` | [Starts a recovery](#start-a-recovery) of a topic. |
| `/recovery` | `GET` | [Lists the indexes](#list-the-indexes) a recovery can read. |
| `/recovery/{topic}` | `GET` | [Returns a recovery's summary](#read-a-recoverys-summary). |
| `/recovery/{topic}` | `DELETE` | [Stops a recovery](#stop-a-recovery). |

Dumping a topic to files has no endpoint. It is enabled in the configuration ([A topic as
files](operations.md#a-topic-as-files)).

## Tasks

A [task](../glossary.md#task) is one run of a specification on the server. A task writes to one topic: the one named
by its `topic`, with the parameter values filled in. No other running task may write to that topic or compare with it,
so one specification can run as two tasks for two topics concurrently. [How a run
ends](specifications.md#how-a-run-ends) describes the end of a run.

### Task settings

The query parameters of `PUT /tasks` are of two kinds. Four names are [task settings](../glossary.md#task-settings),
which control the run. Every other name sets the value of a specification parameter. This table lists them:

| Name | Value | Description |
|---|---|---|
| `limit` | a whole number from 1 | Ends the stream early, once the run's count reaches it. |
| `read-ahead` | a whole number from 0 | The maximum number of positions a feed may have counted but not yet written while it fetches its next page. |
| `debug` | `true` or `false` | Logs each response the run fetches, at `INFO`, with secret values masked. |
| `previous` | a topic name of the content store, whose page topic name is also valid (with `rawdata`, at most 94 characters) | For a crawl only: the topic of an earlier crawl to compare with, which makes the run a [recrawl](../glossary.md#recrawl). |
| any other name | text | The value of the specification parameter with that name. |

A setting the task omits takes the server's default: `data.collector.task.limit` (no limit when it is not set),
`data.collector.task.read-ahead` (0) and `data.collector.task.debug` (`false`). `previous` has no default, and an
omitted parameter keeps the default declared in the specification.

The rules of the settings:

- **`limit`** is the [entry limit](../glossary.md#entry-limit). The count starts at -1 and adds one for each `items`
  step that runs and one for each started item that the run writes, never one an earlier run wrote and this run skips.
  No item starts once the count has reached the limit, so a limit of 26 on pages of 10 writes 24 entries. The page the
  limit cuts is not kept, and a later run writes the rest of it. A [connector](connectors.md) walk ends at the limit
  without ending its pass.
- **`read-ahead`** of 0 fetches the next page once a page is complete. A higher value lets the feed fetch pages while
  items run.
- **`debug`** logs each response's status, its URL, the run's values and the body ([Redaction in logs and
  responses](security.md#redaction-in-logs-and-responses)).
- **`previous`** names an ended crawl of the same specification. [Crawling a site](crawling.md) describes what a
  recrawl compares.
- **A parameter value** is parsed as the type of the parameter's default. A name that matches no specification
  parameter is refused (`variable.unknown-parameter`). A specification cannot give a parameter the name of a task
  setting (`check.reserved-name`).
- **Each query parameter** appears once.

[Tasks](configuration.md#tasks) lists the configuration keys.

### Start a task

`PUT /tasks` validates a specification and starts it as a task.

- **Query:** the [task settings](#task-settings) and the values of the specification's parameters.
- **Body:** the specification, read as UTF-8 regardless of the `Content-Type`.

The server validates the specification as [Check a specification](#check-a-specification) does, with the given
parameter values. Then it fills in the topic and verifies that no running task holds it. Then it resolves what only
the server has: the processor of a `process` step and a certificate bundle. A refused task opens no topic and sends no
request.

| Status | Body | When |
|---|---|---|
| `201` | none | The task is started. `Location` is `/tasks/{task-id}`, the path that [stops it](#stop-a-task). |
| `400` | `{"message": ...}` | A setting has an invalid value, a name is repeated, `previous` is not valid for the specification, or the parameters produce no valid topic name: a task's topic is a topic name the content store accepts, and so is its page topic, six characters longer (with `rawdata`, a topic has at most 94 characters). |
| `400` | `{"diagnostics": [...]}` | The specification fails to parse or fails validation, or it names a processor or certificate bundle the server does not have. |
| `409` | none | A running task, an integrity check or a recovery is using the topic or its page topic, or the topic `previous` names. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

A task that starts can still fail at the start of its run, such as for a credential the operator has not bound. The
health report's `worker-history` shows how each task ended ([The health report](#the-health-report)).

The slow copy starts, and a second `PUT` of it is refused while the first runs:

```console
$ curl -si -X PUT "$DC/tasks" \
    -H "Authorization: Bearer $DC_TOKEN" \
    -H "Content-Type: text/plain; charset=utf-8" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 201 Created
Location: /tasks/01a26f74-2408-7b03-bb83-a9144b4cb755
Content-Length: 0

$ curl -si -X PUT "$DC/tasks" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 409 Conflict
Content-Length: 0
```

A setting with an invalid value is refused before the body is read:

```console
$ curl -si -X PUT "$DC/tasks?read-ahead=-1" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 400 Bad Request
Content-Type: application/json
Content-Length: 70

{
  "message" : "The setting read-ahead takes a whole number from 0"
}
```

The other setting messages:

| Query | Message |
|---|---|
| `limit=0` | `The setting limit takes a whole number from 1` |
| `limit=abc` | `The setting limit takes a whole number from 1` |
| `debug=yes` | `The setting debug takes true or false` |
| `limit=2&limit=3` | `The setting limit is given more than once` |
| `first=1&first=2` | `The parameter first is given more than once` |
| `previous=older` | `The setting previous is a crawl's: the specification crawls nothing` |

Validation refuses a name that is not a specification parameter:

```console
$ curl -si -X PUT "$DC/tasks?nosuch=1" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 400 Bad Request
Content-Type: application/json
Content-Length: 321

{
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "variable.unknown-parameter",
    "address" : null,
    "field" : "parameters",
    "range" : null,
    "line" : null,
    "column" : null,
    "message" : "The value nosuch is given, and the specification has no parameter of that name: it has first"
  } ]
}
```

A parameter value goes in the query. Once no task runs on the topic, `first=2` starts the slow copy at page 2, and it
writes the eight orders of pages 2 and 3:

```console
$ curl -si -X PUT "$DC/tasks?first=2" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-e7d5-7064-8c12-2a1da6208103
Content-Length: 0

$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq '."worker-history"[0] | {status, specificationId,
          published: ."content-stream"."published-position-count"}'
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersFrom",
  "published": 8
}
```

### List the running tasks

`GET /tasks` lists the running tasks. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | a JSON array | Always. A task that has ended is not listed. |

Each task is an object with three fields:

| Field | Description |
|---|---|
| `task-id` | The task's id, a UUIDv7. |
| `specification-id` | The id of the specification, the name after `specification`. |
| `description` | The text after the id. |

While the slow copy runs:

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 154

[ {
  "task-id" : "01a26f74-2408-7b03-bb83-a9144b4cb755",
  "specification-id" : "AcmeOrdersFrom",
  "description" : "Acme orders, two pages a minute"
} ]
```

### Stop a task

`DELETE /tasks/{task-id}` requests a running task to stop, and returns immediately. The task finishes its work and
closes its topic after the response. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | none | The task was running and has been requested to stop. |
| `400` | none | No running task has the id: it has ended or never ran. |

This stops the task `GET /tasks` listed. A second stop is refused, and the health report's `worker-history` shows the
task with the status `CANCELED`:

```console
$ curl -si -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/tasks/01a26f74-2408-7b03-bb83-a9144b4cb755"
HTTP/1.1 200 OK
Content-Length: 0

$ curl -si -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/tasks/01a26f74-2408-7b03-bb83-a9144b4cb755"
HTTP/1.1 400 Bad Request
Content-Length: 0

$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq '."worker-history"[0] | {status, specificationId, started, ended}'
{
  "status": "CANCELED",
  "specificationId": "AcmeOrdersFrom",
  "started": "2026-12-13T12:50:12.106Z",
  "ended": "2026-12-13T12:50:12.299Z"
}
```

## Specifications

The endpoints under `/specifications` process a specification without running it, and store its source text. None
starts a task or opens a topic, and none logs the specification. Only [`probe`](#fetch-one-response) sends a request
to a source.

### Check a specification

`POST /specifications/validate` validates a specification as `PUT /tasks` does, and runs nothing. [Check a
specification](specifications.md#check-a-specification) shows how to use it.

- **Query:** the query parameters of [`PUT /tasks`](#task-settings). A setting has no effect on validation, and every
  other name is a parameter value, validated as a task validates it.
- **Body:** the specification, read as UTF-8.

Validation runs in three steps, each only when the previous one found no error:

1. An empty or white-space-only body is one error, `specification.empty`.
2. The specification is parsed. Its syntax errors (`syntax.*`) and model errors, what a specification cannot express
   (`model.*`), are the diagnostics.
3. The specification is checked: whether its parts fit together, dc's limits, its queries and texts, its parameters
   and their values, its `uses` line, and a connector's keywords.

Validation does not check what only a running server has: a processor, a certificate bundle, or a topic held by a
running task. `PUT /tasks` finds those.

| Status | Body | When |
|---|---|---|
| `200` | `{"valid": ..., "diagnostics": [...]}` | The body was read, whatever it contains. |
| `400` | `{"message": ...}` | A setting has an invalid value, or a name is repeated. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

`valid` is `true` when no diagnostic is an error, so a specification with only warnings is valid. `diagnostics` lists
every error and warning in the order they were found:

```console
$ curl -si -X POST "$DC/specifications/validate" \
    -H "Authorization: Bearer $DC_TOKEN" \
    -H "Content-Type: text/plain; charset=utf-8" \
    --data-binary @examples/compose/acme/acme-orders.dc
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 43

{
  "valid" : true,
  "diagnostics" : [ ]
}
```

A specification that fails to parse returns its syntax errors, each with its line and column:

```console
$ curl -s -X POST "$DC/specifications/validate" \
    -H "Authorization: Bearer $DC_TOKEN" --data-binary 'specification X {'
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "syntax.missing",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 0,
      "end" : 13
    },
    "line" : 1,
    "column" : 1,
    "message" : "the specification has no 'topic' and function (get, post, put, delete, feed, crawl, journey, sharepoint), which it must have"
  }, {
    "severity" : "ERROR",
    "code" : "syntax.expected",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 16,
      "end" : 17
    },
    "line" : 1,
    "column" : 17,
    "message" : "expected the name of the specification (a string) after its id, found '{'"
  }, {
    "severity" : "ERROR",
    "code" : "syntax.unclosed-block",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 17,
      "end" : 17
    },
    "line" : 1,
    "column" : 18,
    "message" : "expected '}' to close the specification opened at 1:17, found the end of the file"
  } ]
}
```

Not finished: validation passes a specification whose topic, source URL or query binding reads a secret, which
`PUT /tasks` or the run then refuses ([Secrets in a specification](security.md#secrets-in-a-specification)).

The image validates specification files without a server, with the same validation ([Checking a specification
file](operations.md#checking-a-specification-file)).

### The diagnostic object

A [diagnostic](../glossary.md#diagnostic) is one finding of validation. The validate endpoint, a refused `PUT /tasks`
and a refused dry run return each one as an object with these fields, always all of them, in this order:

| Field | Description |
|---|---|
| `severity` | `ERROR`: the specification does not run. `WARNING`: it runs, but likely not as meant. |
| `code` | A stable name of the finding, such as `query.syntax`. The part before the first `.` names the step that found it. |
| `address` | The finding's location in the specification, by function and step (`orders#0:split`), or `null` for the whole specification. |
| `field` | The part of the step or the specification it concerns, such as `text` or `parameters`, or `null`. |
| `range` | `start` and `end`, offsets from 0 in the field's text, or in the body when there is no field; else `null`. |
| `line` | The line in the specification, from 1, or `null` when it is unknown. |
| `column` | The column in the specification, from 1, or `null` when it is unknown. |
| `message` | What is wrong, in readable text. It shows no run value, setting or secret. |

The codes of each keyword are listed in its document under [The specification language](../language/README.md), and
[Diagnostics](../language/core.md#diagnostics) lists the steps.

A query that does not compile shows every field. This copy of `acme-orders.dc` lacks the `]` of its `items` query:

```console
$ sed "s/jq '.orders\[\]'/jq '.orders['/" \
    examples/compose/acme/acme-orders.dc \
    > data-collector-server/local/broken-query.dc
$ curl -si -X PUT "$DC/tasks" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/broken-query.dc
HTTP/1.1 400 Bad Request
Content-Type: application/json
Content-Length: 341

{
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "query.syntax",
    "address" : "orders#0:split",
    "field" : "text",
    "range" : {
      "start" : 8,
      "end" : 8
    },
    "line" : 11,
    "column" : 14,
    "message" : "The jq query \".orders[\" does not compile: Encountered \"<EOF>\" at line 1, column 8."
  } ]
}
```

`line` and `column` are where the query starts in the specification. `range` is the location in the query, here the
end of its text.

### Try one page

`POST /specifications/dry-run` tries one function of a specification against a saved response from its source: the
[dry run](../glossary.md#dry-run). Nothing is sent and nothing is stored. The response reports what a run would do
with the saved response: its request, what each item would store, its calls, its next page and its host's limits. [Try
one page with a dry run](specifications.md#try-one-page-with-a-dry-run) shows how to use it, and [A dry run of one
page](../language/api.md#a-dry-run-of-one-page) describes what a dry run does and does not do.

- **Query:** `function`, the id of a request function, a feed or a crawl, given once. Other names are ignored.
- **Body:** one JSON object, with the fields below.

| Field | Required | Description |
|---|---|---|
| `specification` | yes | The specification, as a JSON string. |
| `response` | yes | The saved response, an object with the fields below. |
| `parameters` | no | The values of the specification's parameters, each a string, a whole number or a boolean. |
| `arguments` | no | The function's arguments, as a `call` passes them; a feed's paging value goes under its name. |

The fields of `response`:

| Field | Description |
|---|---|
| `status` | A whole number from 100 to 599, `200` by default. |
| `headers` | An object of header names, each with a string or a list of strings. |
| `body` | The body as text, sent as UTF-8. |
| `bodyBase64` | The body's bytes in base64, for a binary body, in place of `body`. |

A crawl takes the arguments `url`, the entry to fetch (its start by default), and `depth`, a whole number from 0. A
field the dry run does not recognize, at the top level or in `response`, is refused.

| Status | Body | When |
|---|---|---|
| `200` | the response below | The function was tried. A failed step is reported in `failure`. |
| `400` | `{"diagnostics": [...]}` | The specification has an error, each diagnostic located in the text of `specification`. |
| `400` | `{"message": ...}` | The request cannot be tried. The messages are below. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

This body tries page 1 of the feed `orders` of `acme-orders.dc` with the stand-in's own page 1. `jq` builds it:

```console
$ jq -n --rawfile spec examples/compose/acme/acme-orders.dc \
    --rawfile body examples/compose/acme/api/orders/1.json \
    '{specification: $spec,
      response: {status: 200,
                 headers: {"Content-Type": "application/json"},
                 body: $body},
      arguments: {page: 1}}' \
    > data-collector-server/local/dry.json
```

The response, with only the first item and without the `User-Agent`, which names dc's version:

```console
$ curl -s -X POST "$DC/specifications/dry-run?function=orders" \
    -H "Authorization: Bearer $DC_TOKEN" \
    -H "Content-Type: application/json" \
    --data-binary @data-collector-server/local/dry.json \
    | jq '.items |= .[:1] | del(.request.defaultHeaders."User-Agent")'
{
  "function": "orders",
  "request": {
    "method": "GET",
    "url": "https://api.example.com/orders?page=1",
    "headers": {
      "accept": [
        "application/json"
      ]
    },
    "auth": null,
    "defaultHeaders": {
      "Accept-Encoding": "gzip, deflate"
    }
  },
  "items": [
    {
      "position": "A-1001",
      "stored": [
        {
          "key": "order",
          "resourceType": "entry",
          "contentType": "application/json",
          "size": 129,
          "sha256": "81aa8f44240e921c2383532ec2b6a93c32307764eb69d71cea9cebb2b84575b5",
          "text": "{\"id\":\"A-1001\",\"status\":\"paid\",\"customer\":\"C-101\",\"total\":{\"amount\":\"47.00\",\"currency\":\"EUR\"},\"updatedAt\":\"2026-11-01T09:13:00Z\"}",
          "state": {}
        }
      ],
      "calls": []
    }
  ],
  "calls": [],
  "next": 2,
  "endOfStream": false,
  "ends": false,
  "keptPage": "{\"kind\":\"page\",\"key\":\"dfaec56ec0b1ef81\",\"function\":\"orders\",\"values\":\"e3b0c44298fc1c14\",\"page\":1,\"next\":2}",
  "failure": null,
  "redirect": null,
  "crawl": null,
  "limits": {
    "host": "api.example.com",
    "atOnce": 26,
    "spacingMillis": null,
    "start": 26,
    "busyWhen": [],
    "blockedWhen": [],
    "blockedUnderBytes": null,
    "cost": null,
    "state": null
  },
  "diagnostics": []
}
```

The response fields that describe the request and the page:

| Field | Description |
|---|---|
| `function` | The id of the function tried. |
| `request` | The request: `method`, `url`, the specification's `headers`, `auth` (its login, or `null`) and the `defaultHeaders` a run would add. |
| `items` | The page's items in order, each with its `position`, what it would `store` and the `calls` its steps made. |
| `calls` | The calls made by steps outside the items, each with `function`, `arguments` and the first `request` it would send. |
| `next` | The paging value of the feed's next page, or `null`. |
| `endOfStream` | `true` when the page had no items, which ends the stream. |
| `ends` | Whether the feed ends at this page; `null` when the function is not a feed, or when the page ended the stream or failed. |

The fields that describe what a run would persist, what stopped the steps, and what applies to the host:

| Field | Description |
|---|---|
| `keptPage` | The [page mark](../glossary.md#page-mark) the page would be stored with, as a JSON string, or `null`. |
| `failure` | What ended the steps, with the messages of its causes, or `null`. |
| `redirect` | The origin a saved redirect points to, which a run would follow, or `null`. |
| `crawl` | What a crawl would do with its entry, or `null` when the function is not a crawl. |
| `limits` | The limits that would apply to the request's host, or `null` when no request was made. |
| `diagnostics` | The validation warnings. |

Every value under a secret name is written `****`: a request header, a call argument, a paging value and a value of an
item's state. In a URL each secret name, setting and call is written `****`.

#### What an item stores

Each element of an item's `stored` is one content the item would store:

| Field | Description |
|---|---|
| `key` | The content key, the name given by the `store` step. |
| `resourceType` | `entry` for the item, `document` for a document fetched under it, `record` for dc's own record. |
| `contentType` | The content type the manifest would record, or `null` for a record. |
| `size` | The size of the content in bytes. |
| `sha256` | The content's SHA-256, in hex. |
| `text` | The content as text when it is UTF-8 and at most 4096 bytes, else `null`. |
| `state` | The values stored with an entry; empty for a document. |

#### The host's limits

`limits` reports what the [host limiter](../glossary.md#host-limiter) would do for the request ([Limits per
host](limits.md)):

| Field | Description |
|---|---|
| `host` | The request's host, or `****` when a secret hides it. |
| `atOnce` | The maximum number of concurrent requests, from the specification's caps and those of the running tasks. |
| `spacingMillis` | The minimum interval between two request starts, or `null` for none. |
| `start` | The initial concurrency limit of a new gate for the host, or `null` when the limiter has a gate for the host already. |
| `busyWhen` | The status codes the specification declares as busy, besides `429` and `503`. |
| `blockedWhen` | The status codes the specification declares as a block. |
| `blockedUnderBytes` | The body size below which a `2xx` response is a block page, or `null`. |
| `cost` | The units of the host's budgets the request would spend, or `null` without a budget. |
| `state` | The host's state as [`GET /limits/{host}`](#read-the-limits) returns it, or `null`. |

The dry run reads none of the server's configuration but the secret headers and the headers dc adds. Its run therefore
has the default concurrency, the processors plus two, and not the server's `data.collector.worker.threads`.

The slow copy has `at most 2 per minute`, so its `limits` report one request start every 30 seconds:

```console
$ jq -n --rawfile spec data-collector-server/local/acme-slow.dc \
    --rawfile body examples/compose/acme/api/orders/1.json \
    '{specification: $spec, response: {body: $body}}' \
    | curl -s -X POST "$DC/specifications/dry-run?function=orders" \
        -H "Authorization: Bearer $DC_TOKEN" --data-binary @- \
    | jq .limits
{
  "host": "api.example.com",
  "atOnce": 26,
  "spacingMillis": 30000,
  "start": 26,
  "busyWhen": [],
  "blockedWhen": [],
  "blockedUnderBytes": null,
  "cost": null,
  "state": null
}
```

#### What a crawl does with its entry

For a crawl, `crawl` holds:

| Field | Description |
|---|---|
| `url` | The entry's canonical URL. |
| `depth` | The entry's depth. |
| `outcome` | `stored`, `not-kept`, `noindex`, `gone`, `refused`, `failed`, `too-large` or `redirect`. |
| `status` | The status code of the saved response. |
| `kind` | The kind of the document, such as `html`. |
| `code` | The code of a redirect that was not followed or a body that was refused, or `null`. |
| `noindex` | Whether the page says `noindex`. |
| `nofollow` | Whether the page says `nofollow`. |
| `overridden` | Whether the override lifted one of them, on a host the operator lists. |
| `links` | The number of links on the page, or `null` when they were not parsed. |
| `listed` | The first 4096 links, each with its `url` and its `fate`. |
| `robots` | A message stating that `robots.txt` is not read in a dry run. |

A link's `fate` is `followed`, `seen`, `out-of-scope`, `excepted`, `too-deep`, `nofollow`, `cut` or `not-a-url`.
[Crawling a site](crawling.md) describes each outcome and fate, and shows a dry run of a crawl.

#### Requests the dry run refuses

Each of these requests, sent with the body above changed as the first column specifies, returns `400` with the message
beside it:

| Request | Message |
|---|---|
| no `function` | `Give the id of the function to try, once, as the query parameter 'function'` |
| `function=nosuch` | `The specification has no function 'nosuch'` |
| `"arguments": {"x": 1}` | `The function 'orders' takes no parameter x: it takes page` |
| a field `extra` | `The dry run accepts no field with that name in the body; it accepts arguments, parameters, response, specification` |
| `"status": 700` | `'response.status' is not a whole number from 100 to 599` |
| `body` and `bodyBase64` | `'response' has both 'body' and 'bodyBase64': give one` |
| no `specification` | `'specification' is missing, or is not a string` |
| a body that is not JSON | `The body is not JSON` |

It also refuses a function with a `process` step, a journey, the function of a connector, a saved status that a
`retry while` retries, and a feed whose start is a request and whose paging value the arguments do not supply.

Not finished: the `failure` of a dry run names the classes of the failure and its causes, which mean nothing to a
reader of the response.

### Fetch one response

`POST /specifications/probe` sends the one request of a function to its source and returns the source's response. It
complements a [dry run](#try-one-page): a dry run tries the steps on a saved response and sends nothing, and a probe
fetches a response to save. With the two, you write a specification one step at a time: write the request, fetch its
response, write the queries against it, and try them.

The request is sent as a server task would send it. The secrets and credentials are checked against their operator
bindings, the function's login runs, the request is queued at its [host](limits.md)'s gate with the running tasks'
requests, and it goes through the address guard and the redirects. It differs from a run in these ways:

- It sends one request, once. A failed attempt is not retried, and a `retry while` is not applied, so a response it
  would have retried is returned as it is. A login's requests, a feed's `start` request and redirects are sent in
  addition, as the request needs them.
- For a crawl it first reads the `robots.txt` of each origin of the scope, and fetches the page only where a run would:
  a URL that `robots.txt` disallows (`crawl.disallowed`) or outside the scope (`crawl.out-of-scope`) is reported in
  `failure`. A crawl with `fetch with` also sends its `HEAD` first. Without `url` the page is the crawl's start. No
  sitemap is read and no link is followed.
- No step runs, no task is created, no topic is opened and nothing is stored.
- It times out after 60 seconds, including its login and its wait at the gate.

- **Query:** `function`, the id of a request function, a feed or a crawl, given once. A feed's first page is fetched,
  and one page of a crawl.
- **Body:** one JSON object, with the fields below.

| Field | Required | Description |
|---|---|---|
| `specification` | yes | The specification, as a JSON string. |
| `parameters` | no | The values of the specification's parameters, each a string, a whole number or a boolean. |
| `arguments` | no | The function's arguments, as a `call` passes them; a feed's paging value goes under its name, and the URL of a crawl's page under `url`. |

| Status | Body | When |
|---|---|---|
| `200` | the response below | The probe was made. A failed request is reported in `failure`. |
| `400` | `{"diagnostics": [...]}` | The specification has an error, each diagnostic located in the text of `specification`. |
| `400` | `{"message": ...}` | The function cannot be probed, or the body does not match the format above. |
| `403` | `{"message": ...}` | The content store encrypts, and the server does not expose content. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

The response fields:

| Field | Description |
|---|---|
| `function` | The id of the function. |
| `request` | The request sent: `method`, `url` and `headers`, as a manifest shows them, each secret value `****`. `null` when the probe failed. |
| `response` | The source's response, an object with the fields below, or `null` when the probe failed. |
| `failure` | Why there is no response, or `null`. |
| `diagnostics` | The validation warnings. |

The fields of `response`:

| Field | Description |
|---|---|
| `status` | The status code of the response. |
| `finalUrl` | The URL the response came from, after any redirects. |
| `redirects` | The number of redirects dc followed. |
| `headers` | The response headers, each a list of strings, each secret value `****`. |
| `contentType` | The content type, or `null`. |
| `bytes` | The size of the whole body, decoded. |
| `truncated` | Whether the body here is truncated. At most 1 MiB of it is returned. |
| `body` | The body as text when it is UTF-8, else `null`. |
| `bodyBase64` | The body's bytes in base64 when it is binary, else `null`. |

This body fetches page 2 of the feed `orders` of `acme-orders.dc`. Without `arguments` it would fetch the feed's first
page:

```console
$ jq -n --rawfile spec examples/compose/acme/acme-orders.dc \
    '{specification: $spec, arguments: {page: 2}}' \
    > data-collector-server/local/probe.json
```

The response, without the `User-Agent`, with only the `Content-Type` of the response headers and the first 74
characters of the body:

```console
$ curl -s -X POST "$DC/specifications/probe?function=orders" \
    -H "Authorization: Bearer $DC_TOKEN" \
    -H "Content-Type: application/json" \
    --data-binary @data-collector-server/local/probe.json \
    | jq 'del(.request.headers."User-Agent")
          | .response.headers |= {"content-type"}
          | .response.body |= .[:74]'
{
  "function": "orders",
  "request": {
    "method": "GET",
    "url": "https://api.example.com/orders?page=2",
    "headers": {
      "accept": [
        "application/json"
      ],
      "Accept-Encoding": [
        "gzip, deflate"
      ]
    }
  },
  "response": {
    "status": 200,
    "finalUrl": "https://api.example.com/orders?page=2",
    "redirects": 0,
    "headers": {
      "content-type": [
        "application/json"
      ]
    },
    "contentType": "application/json",
    "bytes": 878,
    "truncated": false,
    "body": "{\n  \"orders\": [\n    {\n      \"id\": \"A-1005\",\n      \"status\": \"paid\",\n      ",
    "bodyBase64": null
  },
  "failure": null,
  "diagnostics": []
}
```

The `body` or the `bodyBase64` goes into the `response` of a [dry run](#try-one-page) as it is, with the `status` and
the `Content-Type`.

A probe refuses a journey and the function of a connector, which each take several requests to reach a response. To see
what one of those collects, start a task with a small `limit` and [read its topic](#topics). It also refuses a
function whose login gets its session from a journey, since a probe runs no journey, and, with the dry run's messages, a
missing argument and an argument the function does not take.

A source's response is what a task would store. A server whose content store encrypts returns `403` unless
`data.collector.content.browse.encrypted` is `true`, as for [the content of a topic](#read-one-content).

### Format a specification

`POST /specifications/format` returns a specification in the language's standard layout. The body is the
specification. It is formatted, not validated: [`validate`](#check-a-specification) reports whether it can run.

| Status | Body | When |
|---|---|---|
| `200` | `{"text": "...", "diagnostics": []}` | The specification parses: `text` is the specification in the formatter's layout. |
| `200` | `{"text": null, "diagnostics": [...]}` | It fails to parse: the [diagnostics](#the-diagnostic-object) say why. |
| `413` | `{"message": "..."}` | The body exceeds the server's size limit. |

```console
$ printf 'specification F "f" {\nuses api 1\n    topic "f"\n  get list "https://api.example.com/orders" {\n}\n}\n' \
    | curl -s -X POST "$DC/specifications/format" \
        -H "Authorization: Bearer $DC_TOKEN" --data-binary @- \
    | jq -r .text
specification F "f" {
  uses api 1
  topic "f"

  get list "https://api.example.com/orders" {
  }
}
```

### Outline a specification

`POST /specifications/outline` returns what a specification declares, for an editor or a form beside its text. The body
is the specification. The outline is read from the syntax alone, so a specification that is still being written has the
outline of what could be read. It does not validate: [`validate`](#check-a-specification) reports whether the
specification can run.

| Status | Body | When |
|---|---|---|
| `200` | the outline | Always, for a body that is text. |
| `413` | `{"message": "..."}` | The body exceeds the server's size limit. |

| Field | Description |
|---|---|
| `complete` | `true` when the whole text parses; `false` when the outline covers only what could be read. |
| `id`, `name`, `topic` | The specification's id, name and topic, or `null`. |
| `uses` | The `feature` and `version` of each entry of the `uses` line. |
| `parameters` | The specification's parameters: `name`, `type`, `default` and `line`. |
| `functions` | The functions, in the order of the text; the next table lists their fields. |

The `type` of a parameter is `string`, `integer`, `boolean`, or `template` for a text with a placeholder. It is
`setting`, `secret` or `call` for a value that only a run reads: `default` is then the expression as written, never
its value. Both are `null` when the value is not written yet.

| Field of a function | Description |
|---|---|
| `id`, `line` | The function's name, and the line it starts on. |
| `kind` | `get`, `post`, `put`, `delete`, `feed`, `crawl`, `journey` or `connector`. |
| `connector` | The connector's feature, such as `sharepoint`, or `null`. |
| `parameters` | The names of the function's parameters. |
| `paging` | A feed's paging value: `name`, and the `type` and `default` of its start. The type is `request`, and `default` is `null`, when a request gives the start. Otherwise `null`. |
| `carries` | Whether a feed has a `carry` line, which keeps a value for a later run. |
| `items-file` | Whether the function reads its entries from one large file. |
| `process` | Whether the function has a `process` step. |

The specification below breaks off within its first function:

```console
$ printf 'specification F "f" {\n  uses api 1\n  topic "f"\n  parameter region = "no"\n  parameter key = secret %s\n  get list "https://api.example.com/orders" {' "'orders.key'" \
    | curl -s -X POST "$DC/specifications/outline" \
        -H "Authorization: Bearer $DC_TOKEN" --data-binary @- \
    | jq -c 'del(.functions), .functions[]'
{"complete":false,"id":"F","name":"f","topic":"f","uses":[{"feature":"api","version":"1"}],"parameters":[{"name":"region","type":"string","default":"no","line":4},{"name":"key","type":"secret","default":"secret 'orders.key'","line":5}]}
{"id":"list","kind":"get","connector":null,"parameters":[],"paging":null,"carries":false,"items-file":false,"process":false,"line":6}
```

### Draft from an API document

`/specifications/draft` drafts a specification from an API document, as the image's [`draft`](drafts.md) command does.
A person must review the draft before it runs. Nothing the document references is fetched.

`GET /specifications/draft` lists the API document readers, by name:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/specifications/draft" | jq -c .
{"readers":[{"name":"odata","title":"OData CSDL XML 4.0 and 4.01 ($metadata)"},{"name":"openapi","title":"OpenAPI 3.0 and 3.1, JSON or YAML"}]}
```

`POST /specifications/draft` takes the document as its body and these query parameters:

| Name | Description |
|---|---|
| `reader` | The document's reader. By default, the one reader that recognizes the document by its first bytes. |
| `resource` | A resource to draft; give it once for each. Without any, the response lists the document's resources. |
| `service` | The service the document describes, for a document that does not name it. |
| `id` | The specification's id, `DRAFT` by default. |
| `topic` | The topic; the id in lower case by default. |

| Status | Body | When |
|---|---|---|
| `200` | `{"reader": "...", "resources": [...]}` | No `resource` is given. |
| `200` | `{"reader": "...", "text": "...", "warnings": [...], "diagnostics": [...]}` | The draft. `warnings` is what a person must act on, `diagnostics` the validation of the specification, both as [diagnostic objects](#the-diagnostic-object). |
| `400` | `{"message": "..."}` | A parameter is unknown or invalid, no reader or more than one recognizes the document, or the reader refuses it. |
| `413` | `{"message": "..."}` | The body exceeds the server's size limit. |

With `things.json` an OpenAPI file of one resource:

```console
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/specifications/draft" --data-binary @things.json | jq -c .
{"reader":"openapi","resources":["/things"]}
```

## Stored specifications

The server stores specifications as files `<name>.dc` in the directory
[`data.collector.specifications.directory`](configuration.md#stored-specifications-and-topic-content-datacollector)
names, which an operator can read, mount, copy and version. A name is an ASCII letter or digit, then letters, digits,
`.`, `_` and `-`, at most 100 characters, not ending in `.`, and none of `validate`, `dry-run`, `draft`, `format`,
`outline` and `probe`. Any text is stored, including an unfinished draft: storing validates nothing and starts nothing.

| Request | Responses |
|---|---|
| `GET /specifications` | `200` `{"specifications": [...]}`, an entry for each, by name. |
| `GET /specifications/{name}` | `200` with the stored text as `text/plain; charset=utf-8`, `ETag` and `Last-Modified`; `404` when there is none. |
| `PUT /specifications/{name}` | `200` with the entry and its `ETag`; `412` when the precondition of `If-Match` or `If-None-Match` is not met, and nothing is written; `413` when the body is too large. |
| `DELETE /specifications/{name}` | `204`; `404` when there is none. |

An invalid name returns `400`. When the directory is not configured, each of these returns `404` with a message that
names the configuration key. An entry has the `name`, the length in `bytes`, the time it was `modified`, and the `etag`:
the SHA-256 of the text in hex, in double quotes. A `PUT` with `If-Match: <etag>` replaces only the text with that ETag,
and `If-Match: *` only an existing one. A `PUT` with `If-None-Match: *` stores the text only under a name that is not in
use. A replacement overwrites the whole text.

```console
$ curl -s -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/specifications/acme-orders" \
    --data-binary @examples/compose/acme/acme-orders.dc
{
  "name" : "acme-orders",
  "bytes" : 346,
  "modified" : "2026-12-23T21:22:18.405645911Z",
  "etag" : "\"68ada770be9b4e9c5b6906ef65df40f1a6814ea1c48472c46b32ba9499240181\""
}

$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/specifications" | jq -c .
{"specifications":[{"name":"acme-orders","bytes":346,"modified":"2026-12-23T21:22:18.405645911Z","etag":"\"68ada770be9b4e9c5b6906ef65df40f1a6814ea1c48472c46b32ba9499240181\""}]}
```

## Topics

`/topics` shows the content of topics. The server reads them with a dedicated content store, so a read does not
disturb a running task. While a task runs, a topic shows the messages the storage has made readable, which with the
`filesystem`, `gcs` and `s3` providers are those in closed files. With `rawdata.client.provider=memory`, the default
of the image, each store has its own memory and there is nothing to read here.

### List the topics

`GET /topics` returns `{"topics": [{"name": "..."}]}`, sorted by name. dc keeps no registry of topics, so the list is:

- the topics of the tasks the server has started since it started;
- the topics of the [stored specifications](#stored-specifications), with their parameters' defaults, that contain a
  message;
- the topics an [integrity check](#integrity-check) has an index of.

A topic that is none of these is not listed, but you can still read its messages by giving its name. The [page
topic](../glossary.md#page-topic) of a topic is `<topic>-pages`.

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/topics" | jq -c .
{"topics":[{"name":"acme-orders"}]}
```

### List the messages

`GET /topics/{topic}/messages` lists messages in the topic's order. It never waits for a message to be written.

| Name | Description |
|---|---|
| `after` | The id of a message: the list starts after it. Without it, the list starts at the first message. |
| `since` | An instant, such as `2026-12-23T10:15:00Z`: the list starts at the first message written then or later. |
| `limit` | The maximum number of messages, from 1 to 200; 50 by default. |

The response has the `topic`, its `messages`, `end`, `last` and `encrypted`. Each message has its `id`, `position`,
`timestamp` and `contents`, and each content its `key`, `type` (`null` when it has none) and length in `bytes`. `end`
is `true` when the list reached the message that was last when the read started, which `last` reports (`null` for an
empty topic); pass the id of the last message in the list as `after` to get the next ones. `encrypted` reports whether
the content store encrypts its content.

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/topics/acme-orders/messages?limit=1" | jq .
{
  "topic": "acme-orders",
  "messages": [
    {
      "id": "01a2a4c8-95c6-7ea5-a389-7becb13b37d1",
      "position": "A-1001",
      "timestamp": "2026-12-23T21:22:18.694Z",
      "contents": [
        {
          "key": "order",
          "type": "application/json",
          "bytes": 129
        }
      ]
    }
  ],
  "end": false,
  "last": {
    "id": "01a2a4c8-95d2-79ba-87aa-cf46d779980f",
    "position": "A-1012",
    "timestamp": "2026-12-23T21:22:18.706Z"
  },
  "encrypted": false
}
```

### Read one content

`GET /topics/{topic}/messages/{id}/content/{key}` returns the bytes of one content. `?bytes=4096` returns at most that
many of the first ones. The bytes are what the source sent, which may be untrusted HTML with a script, so the response
is always a download that a browser does not execute in the server's origin:

```console
$ ID=$(curl -s -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/topics/acme-orders/messages?limit=1" | jq -r '.messages[0].id')

$ curl -si -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/topics/acme-orders/messages/$ID/content/order"
HTTP/1.1 200 OK
X-Content-Type-Options: nosniff
Content-Type: application/octet-stream
Content-Length: 129
Content-Security-Policy: sandbox
Content-Disposition: attachment

{"id":"A-1001","status":"paid","customer":"C-101","total":{"amount":"47.00","currency":"EUR"},"updatedAt":"2026-11-01T09:13:00Z"}
```

The content's type appears only in the message list.

| Status | Body | When |
|---|---|---|
| `200` | the bytes | |
| `400` | `{"message": "..."}` | The topic name, the id or a parameter is invalid. |
| `403` | `{"message": "..."}` | The content store [encrypts its content](security.md#encryption-of-content) and `data.collector.content.browse.encrypted` is not `true`. |
| `404` | `{"message": "..."}` | The topic has no such message with such a content. |

An encrypted topic is listed like any other. Its content is returned only when the operator sets the key, since data
encrypted on disk, including a journey's login session, would otherwise leave the server as plain text.

## The language

The specification language is a core and versioned features ([The uses line and
features](concepts.md#the-uses-line-and-features)). These two endpoints report what this server has, for tools such as
an editor. Neither takes a query parameter or a body.

### List the features

`GET /language` lists the server's features: the core, the domains, every query language, and every loaded function
provider, signer provider, fetcher and connector, including those of plug-ins.

| Status | Body | When |
|---|---|---|
| `200` | `{"features": [...]}` | Always. |

Each feature is an object with five fields:

| Field | Description |
|---|---|
| `feature` | The name used in a `uses` line; the core is never named there. |
| `version` | The feature's version. |
| `kind` | `core`, `domain`, `query-language`, `functions`, `signers`, `fetcher` or `connector`. |
| `title` | The feature's title. |
| `document` | The path of its document. |

The image's features, one per line:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/language" \
    | jq -c '.features[]'
{"feature":"core","version":"1","kind":"core","title":"The core","document":"/language/core/1"}
{"feature":"api","version":"1","kind":"domain","title":"Collecting from an API","document":"/language/api/1"}
{"feature":"crawl","version":"1","kind":"domain","title":"Crawling a web site","document":"/language/crawl/1"}
{"feature":"journey","version":"1","kind":"domain","title":"A journey that prepares what api reads","document":"/language/journey/1"}
{"feature":"auth","version":"1","kind":"domain","title":"Logins","document":"/language/auth/1"}
{"feature":"css","version":"1","kind":"query-language","title":"CSS query","document":"/language/css/1"}
{"feature":"jq","version":"1","kind":"query-language","title":"jq query","document":"/language/jq/1"}
{"feature":"regex","version":"1","kind":"query-language","title":"regular expression","document":"/language/regex/1"}
{"feature":"xpath","version":"1","kind":"query-language","title":"XPath query","document":"/language/xpath/1"}
{"feature":"browser","version":"1","kind":"fetcher","title":"The fetcher browser","document":"/language/browser/1"}
{"feature":"sharepoint","version":"1","kind":"connector","title":"SharePoint","document":"/language/sharepoint/1"}
```

A plug-in added to `/opt/dc/plugins` adds its feature to the list ([Adding plug-ins](operations.md#adding-plug-ins)).

### One feature's document

`GET /language/{feature}/{version}` returns a feature's document: its blocks, slots and keywords, and the codes each
keyword can produce, in the format `docs/language/feature.schema.json` describes. They are the documents
`docs/language/*-1.json` and those each plug-in keeps in its `docs` folder. The server returns the version it has when
that version can parse a specification written for the requested one: the same major, and the same or a later minor.

| Status | Body | When |
|---|---|---|
| `200` | the feature's document | The server has the feature in a version compatible with the requested one. |
| `404` | `{"features": [...], "message": ...}` | It does not: the list of `GET /language`, and a message. |

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/language/jq/1" \
    | jq '{feature, version, kind, title,
          words: [.words[].word], codes: [.codes[].code]}'
{
  "feature": "jq",
  "version": "1",
  "kind": "query-language",
  "title": "jq query",
  "words": [
    "jq"
  ],
  "codes": [
    "query.syntax",
    "query.not-a-split",
    "query.template",
    "lower.input-not-taken",
    "query.binding-name",
    "query.binding-out-of-scope",
    "model.duplicate-binding"
  ]
}
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/language/jq/2" \
    | head -1
HTTP/1.1 404 Not Found
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/language/jq/2" \
    | jq .message
"This server has no feature with that name and a version compatible with the requested one: its features are listed, each with the path of its document"
```

## Limits per host

The [host limiter](../glossary.md#host-limiter) controls each host's request concurrency and minimum request interval,
and pauses or blocks a host based on its responses. Every running task shares it. [Limits per host](limits.md)
explains it, and [Limits](../language/api.md#limits) lists its keywords. These endpoints show its state and end a
block. A response contains only host names and numbers, never a URL, a header or a body.

### Read the limits

`GET /limits` lists each host the limiter has a gate for, and each host in the [host state
store](../glossary.md#host-state-store). `GET /limits/{host}` returns one host. Neither takes a query parameter or a
body. A host stays in the list after its tasks have ended, until its gate is dropped.

| Status | Body | When |
|---|---|---|
| `200` | `{"hosts": [...]}`, or one host | Always for the list; for one host when the limiter or its store has it. |
| `404` | `{"message": ...}` | The limiter and its store have nothing for the host. |

While the slow copy runs, the limiter tracks `api.example.com`. Its `spacingMillis` is at least the 30 seconds that
`at most 2 per minute` sets, since the limiter never exceeds a cap:

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/limits/api.example.com"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 363

{
  "host" : "api.example.com",
  "limit" : 26,
  "inFlight" : 1,
  "waiting" : 0,
  "spacingMillis" : 32461,
  "pauseMillis" : 0,
  "block" : null,
  "tasks" : 1,
  "tasksEnded" : 0,
  "ceiling" : null,
  "stored" : false,
  "share" : null,
  "instances" : 1,
  "fallback" : false,
  "shared" : false,
  "egress" : null,
  "storeRead" : null,
  "budgets" : [ ]
}
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/limits/www.example.com"
HTTP/1.1 404 Not Found
Content-Type: application/json
Content-Length: 63

{
  "message" : "The host limiter has no state for that host"
}
```

The fields of a host:

| Field | Description |
|---|---|
| `host` | The host's name. |
| `limit` | The limiter's current concurrency limit for the host. |
| `inFlight` | The number of in-flight requests. |
| `waiting` | The requests queued for a permit or a start time. |
| `spacingMillis` | The interval between two request starts, in milliseconds. |
| `pauseMillis` | The remaining pause of the host after a `429` or `503` with `Retry-After`; 0 when it is not paused. |
| `block` | The active [block](../glossary.md#block), or `null`: `why`, `endsInMillis` and `count`. |
| `tasks` | The number of running tasks that use the host. Admitted [clients](#admit-a-clients-request) of a declared host count too: 1 from the first request, and 1 for each open admission. |
| `tasksEnded` | The number of those tasks whose work on the host its blocks ended. |
| `ceiling` | The concurrency ceiling a block left, until it rises again, or `null`. |
| `stored` | `true` when the host is only in the store: no gate, nothing in flight, no task. |
| `budgets` | The [budgets](../language/api.md#budgets-and-costs) the running tasks, or the operator, declare for the host. |

`block.why` is `BLOCKED` (a challenge or a stub page) or `REFUSED`. `block.count` is the ordinal number of this block
of the host. `tasksEnded` counts against `data.collector.limits.blocks-per-run`, and `ceiling` rises after
`data.collector.limits.forget`.

The fields of a budget:

| Field | Description |
|---|---|
| `window` | The budget's window, such as `1h`. |
| `fixed` | Whether the window is fixed. |
| `units` | The units of the window. |
| `spent` | The units that count in the window now. |
| `left` | The units minus those spent and those reserved by in-flight requests. |
| `renewsInMillis` | The time until its next units are freed, or `null`. |
| `sourceLeft` | The remaining quota the source last reported, minus what has been spent since, or `null`. |
| `heldForMillis` | The remaining time a `Retry-After` holds it, or `null`. |
| `allotment` | This instance's share, when the store is shared; else `null`. |
| `store` | The shared store's record of the window; else `null`. |

#### A budget on a shared store

When servers share a host state store, they share each host's concurrency limit and budgets. Each instance then spends
a budget only from its [allotment](../glossary.md#allotment). [Why an instance waits for
units](limits.md#why-an-instance-waits-for-units) explains how to read these fields when an instance waits. The host
fields that describe the sharing:

| Field | Description |
|---|---|
| `share` | This instance's share of the concurrency limit, `0` while it has no share, or `null` when it has the whole limit. |
| `instances` | The number of instances that have a lease on the host, this one included; 0 for a host that is only stored. |
| `fallback` | `true` when this instance could not renew its lease and is limited to one concurrent request. |
| `shared` | `true` when the host state store is shared by dc instances. |
| `egress` | This instance's `data.collector.limits.egress` when the store is shared and it sets one, else `null`. |
| `storeRead` | Whether each budget's `store` was read for the host; `null` when there was nothing to read. |

A budget's `left` does not subtract the allotments, so it can be higher than `allotment.left`, the units this instance
may start requests with. The fields of `allotment`, from this instance's memory:

| Field | Description |
|---|---|
| `granted` | The units the last renewal granted this instance, `0` before the first. |
| `spent` | The units spent from them since, including in-flight requests. |
| `left` | The units a request may still start with; `0` when spent or once the lease has ended. |
| `renewedAgoMillis` | The time since the last renewal, or `null` before the first. |
| `expiresInMillis` | The time until they expire unless renewed, `0` once expired, or `null` before the first renewal. |

The fields of `store`, read with one read of the host's units, which renews, grants and counts nothing:

| Field | Description |
|---|---|
| `counted` | The units spent by all instances that count in the window now, before the allotments. |
| `ended` | The units of allotments whose lease ended, which the next renewal counts as spent. |
| `others` | The live allotments of the other instances. |
| `othersGranted` | The total units of those allotments. |
| `unallotted` | `units` minus `counted`, `ended` and every live allotment, never below 0. A renewal grants from it at most two lease periods' worth of the budget's rate for all servers combined. |

When the store cannot be read, the response has `"storeRead": false`, each `store` as `null`, and the `allotment` this
instance still has. The status is still `200`.

### End a block

`DELETE /limits/{host}` ends a host's active block, as its cool-down would, and the next request probes the host with
a concurrency limit of 1. It also ends a hold on the host's budgets, which a `Retry-After` longer than
`data.collector.http.retry-after.max` sets. It ends them in memory and in the host state store, and the server logs
it. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | the host, as `GET /limits/{host}` returns it | A block or a hold was active and has been ended. |
| `404` | `{"message": ...}` | The limiter and its store have nothing for the host. |
| `409` | `{"message": ...}` | The host has no active block and no active hold on its budgets. |

```console
$ curl -si -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/limits/api.example.com"
HTTP/1.1 409 Conflict
Content-Type: application/json
Content-Length: 56

{
  "message" : "The host has no active block or hold"
}
```

### Admit a client's request

A client outside dc that sends requests of its own can share the host limiter with the tasks: it requests a permit
before each request and reports the response after it. The operator declares the hosts that clients can be admitted to
([Limits for clients outside dc](limits.md#limits-for-clients-outside-dc)). The examples below use this declaration:

```properties
data.collector.limits.admission.llm.origin=https://llm.example.com
data.collector.limits.admission.llm.limits=\
  at most 2 at once\n\
  budget 400000 per 1m { left from header "x-ratelimit-remaining-tokens" }\n\
  cost 2000 or jq '.usage.input_tokens + .usage.output_tokens'
```

`POST /admissions` returns once the request may start. The client sends its request only after a `201`. The body is a
JSON object of at most 64 KiB:

| Field | Description |
|---|---|
| `url` | Required. The request's URL. Its host is the declared host, and its path selects the cost line. |
| `method` | The request's method, `GET` when absent. |
| `within` | The maximum wait, an ISO-8601 duration above zero and at most `PT1M`. `PT30S` when absent. |

| Status | Body | When |
|---|---|---|
| `201` | the admission, with its path in `Location` | The request may start now, and holds a permit. |
| `400` | `{"message": ...}` | The body does not have this form. |
| `404` | `{"reason": "undeclared", "message": ...}` | The operator has not declared the host. |
| `409` | `{"reason": ..., "message": ...}` | The limiter refused the request, which must not be sent. |

```console
$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/admissions" \
    -d '{"url": "https://llm.example.com/v1/messages", "method": "POST", "within": "PT30S"}'
HTTP/1.1 201 Created
Location: /admissions/01a2a57c-99d8-73fe-a6e0-67344d769e19
Content-Type: application/json
Content-Length: 103

{
  "id" : "01a2a57c-99d8-73fe-a6e0-67344d769e19",
  "readsBody" : true,
  "expiresInMillis" : 900000
}
```

`readsBody` is `true` when the host's cost line reads the response, so the client should report a `body`. An admission
expires after 15 minutes: the limiter then releases its permit, and the server logs a warning with the host's name.
A client that closes its connection while it waits holds no permit.

A refusal has one of these reasons:

| `reason` | Description |
|---|---|
| `late` | No permit, start time or units were available within `within`, or 256 admissions are open or waiting. |
| `blocked` | The host has an active [block](../glossary.md#block). |
| `budget-spent` | The units of a budget would not be free within `data.collector.limits.budget-wait`. |

After the response reported below, whose cost uses most of the budget's burst, a request that waits at most 0.1
seconds is refused:

```console
$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/admissions" \
    -d '{"url": "https://llm.example.com/v1/messages", "method": "POST", "within": "PT0.1S"}'
HTTP/1.1 409 Conflict
Content-Type: application/json
Content-Length: 125

{
  "reason" : "late",
  "message" : "A request to the host llm.example.com would not start within the time of the attempt"
}
```

#### Report the response

`POST /admissions/{id}/answer` reports how the request ended and releases its permit. The limiter handles the response
as it handles a task's: a `429` or `503` with `Retry-After` pauses the host, a `blocked when` line can block it, and
the budgets are charged. An empty object, `{}`, reports that no response was received.

| Field | Description |
|---|---|
| `status` | The response's status. |
| `headers` | The response headers the limiter reads: `Retry-After`, and those of the budget and cost lines. A value is a string, or an array of strings. |
| `body` | The JSON value that the cost line's query reads. Report only what it needs, never the whole response. |

```console
$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/admissions/01a2a57c-99d8-73fe-a6e0-67344d769e19/answer" \
    -d '{"status": 200, "headers": {"x-ratelimit-remaining-tokens": "380000"},
         "body": {"usage": {"input_tokens": 5200, "output_tokens": 900}}}'
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 23

{
  "blocked" : false
}
```

`blocked` is `true` when the limiter classified the response as a block. The host's budget now has 6,100 units spent
and a `sourceLeft` of 380,000 ([Read the limits](#read-the-limits)). A body that does not have this form returns `400`
and the admission stays open. An admission that has ended or expired returns `404`.

#### Release a permit unused

`DELETE /admissions/{id}` releases the permit of a request that was not sent. It returns `200`, or `404` when the
admission has ended or expired. The units charged at the start of the request stay spent.

## Health

The health endpoints report whether the server is running and what it is doing. [Health](operations.md#health)
describes how to use them in a deployment.

### The health report

`GET /health` reports the server, its tasks and its hosts. It takes no body.

| Status | Body | When |
|---|---|---|
| `200` | a JSON report | Always. |

The report's `status` is `UP` when the server is running and the content stream of every running task is up, and
`DOWN` otherwise. Its sections, in the order the server writes them:

| Section | Description |
|---|---|
| `application` | The server's `status`, `host` and `port`, its start time (`since`), the time `now` and its `uptime`. |
| `worker-<task-id>` | One for each running task: its status, specification, requests, retries and content stream. |
| `worker-history` | The last 25 ended tasks, newest first, each with its `ended` time and its `status`. |
| `modules` | Each module of the server and the libraries it runs on, with its group, artifact and version. |
| `host-limits` | The hosts, as `GET /limits` returns them, with `sharing` in place of `shared`, `egress` and `storeRead`. |
| `host-state-store` | The host state store: its name, the number of hosts it stores, its failures, and whether it is shared and reachable. |

A task's `status` is `RUNNING`, or in `worker-history` `COMPLETED`, `CANCELED` or `FAILED`. A failed task has
`failure-cause`, the failure with its causes, and `thread-dump`, the JVM's threads when it failed. A task's
`request-info` reports its run's HTTP timeouts as ISO-8601 durations, `null` before its run starts.

Query parameters add sections, and `all` adds them all:

| Name | Adds |
|---|---|
| `config` | `configuration`: every configuration key, each value written `****`. |
| `contexts` | `contexts`: each server path with its methods. |
| `runtime` | `runtime`: the processors and memory of the JVM. |
| `threads` | `thread-info`: the threads of the JVM. |

While the slow copy runs, without the list `modules`, which names the versions of dc's modules:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq 'del(.modules)'
{
  "status": "UP",
  "application": {
    "status": "RUNNING",
    "host": "0.0.0.0",
    "port": 9990,
    "since": "2026-12-13T12:50:10.814Z",
    "now": "2026-12-13T12:50:12.203Z",
    "uptime": "0 days, 0 hours, 0 minutes, 1 seconds, 389 millis"
  },
  "worker-01a26f74-2408-7b03-bb83-a9144b4cb755": {
    "status": "RUNNING",
    "worker-id": "01a26f74-2408-7b03-bb83-a9144b4cb755",
    "specificationId": "AcmeOrdersFrom",
    "name": "Acme orders, two pages a minute",
    "started": "2026-12-13T12:50:12.106Z",
    "duration": "0 days, 0 hours, 0 minutes, 0 seconds, 99 millis",
    "start-function": "Feed",
    "start-function-id": "orders",
    "security": {
      "ssl-bundle-name": null
    },
    "request-info": {
      "http-connect-timeout": "PT20S",
      "http-request-timeout": "PT15S",
      "request-headers": {
        "accept": [
          "application/json"
        ]
      },
      "request-count": 1,
      "avg-requests-per-second": 0.0,
      "last-request-duration-millis": 35,
      "avg-request-duration-millis": 35,
      "retry-on-failure-count": 0,
      "prefetch-threshold": 0,
      "prefetch-count": 1,
      "expected-count": 4,
      "completed-count": 4
    },
    "content-stream": {
      "topic": "acme-orders-from",
      "start-position": "A-1001",
      "last-position": "A-1004",
      "last-seen": "2026-12-13T12:50:12.188Z",
      "page-document-count": 2,
      "avg-page-document-size-bytes": 832,
      "last-page-document-write-duration-millis": 0,
      "avg-page-document-write-duration-millis": 12,
      "page-entry-count": 4,
      "avg-page-entry-size-bytes": 132,
      "entry-document-count": 0,
      "avg-entry-document-size-bytes": 0,
      "published-position-count": 4,
      "last-published-position-write-duration-millis": 0,
      "avg-published-position-write-duration-millis": 1
    },
    "thread-pool": {
      "core-pool-size": 26,
      "maximum-pool-size": 26
    }
  },
  "worker-history": [],
  "host-limits": [
    {
      "host": "api.example.com",
      "limit": 26,
      "inFlight": 0,
      "waiting": 1,
      "spacingMillis": 30000,
      "pauseMillis": 0,
      "block": null,
      "tasks": 1,
      "tasksEnded": 0,
      "ceiling": null,
      "stored": false,
      "share": null,
      "instances": 1,
      "fallback": false,
      "budgets": [],
      "sharing": null
    }
  ],
  "host-state-store": {
    "store": "local",
    "hosts": 1,
    "failures": 0,
    "shared": false,
    "reachable": true,
    "fallback": 0,
    "egress": ""
  }
}
```

Not finished: the health report names fields in two styles (`worker-id` and `specificationId`). A running task has a
section `thread-pool`, whose sizes are the maximum number of items its run processes concurrently, although a run uses
virtual threads. The section `host-limits` reports a host's sharing in a different format than `GET /limits` does.

### Liveness and readiness

`GET /health/alive` returns `200` with no body while the server responds. `GET /health/ready` returns `200` with no
body when the report's `status` is `UP`, and `503` when it is `DOWN`.

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/health/ready"
HTTP/1.1 200 OK
Content-Length: 0

$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/health/alive"
HTTP/1.1 200 OK
Content-Length: 0
```

## Ping

`/ping`, and any path below it, returns `200` with no body, for every method. It requires the token like every
endpoint.

```console
$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/ping/any"
HTTP/1.1 200 OK
Content-Length: 0
```

## Metrics

`GET /metrics` returns every metric of the server in the Prometheus text format: dc's (`dc_*`) and those of the JVM
and the process. [Metrics](operations.md#metrics) lists them.

- **Query:** `name[]`, once or more, returns only the metrics with those names.
- **Path:** `/metrics/-/healthy` returns the text `Exporter is Healthy.`. Any other path below `/metrics` returns the
  metrics.

| Status | Body | When |
|---|---|---|
| `200` | `text/plain; version=0.0.4` | Always. |

```console
$ curl -si -g -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/metrics?name[]=dc_worker_started"
HTTP/1.1 200 OK
Content-Type: text/plain; version=0.0.4; charset=utf-8
Content-Length: 146

# HELP dc_worker_started_total Started workers
# TYPE dc_worker_started_total counter
dc_worker_started_total{specification="AcmeOrdersFrom"} 1.0
```

Prometheus sends the token too. The stack's setup `metrics` provides it in a file (`authorization.credentials_file` in
`data-collector-server/compose/prometheus.yml`).

## Integrity check

An integrity check reads a topic from its first message to its last, and finds each
[position](../glossary.md#position) that occurs more than once in the topic. It writes an index of the topic's
positions and message ids under `data.collector.lmdb.directory`, with a summary and a report of the duplicates, which
a [recovery](#recovery) reads. [Integrity check and recovery](operations.md#integrity-check-and-recovery) describes
when to run one. None of these endpoints takes a query parameter or a body.

The examples check `acme-orders-from`, the topic of the slow copy, after the runs of the examples above. dc wrote each
of its positions once, so the check finds no duplicate.

### Start a check

`PUT /check-integrity/{topic}` starts a check of a topic. A new check replaces the topic's previous index. A check
reads until the topic's last message, or until no message arrives for `data.collector.integrity-check.timeout`
(`PT15S` by default).

| Status | Body | When |
|---|---|---|
| `201` | none | The check starts. |
| `400` | none | The name is not a topic name. |
| `409` | none | A check of the topic is running, or a recovery or a task holds the topic. |

```console
$ curl -si -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-orders-from"
HTTP/1.1 201 Created
Content-Length: 0
```

Not finished: the check and the server's dump of a topic to files share one reader. A check of a topic the server is
dumping to files counts no position, ends after `data.collector.integrity-check.timeout`, and stops the file dump
until the server restarts.

### List the checks

`GET /check-integrity` lists the checks: the running ones and those whose index is on disk.

| Status | Body | When |
|---|---|---|
| `200` | a JSON array | Always. Each check has its `topic` and its `status`, `RUNNING`, `CLOSED` or `FAILED`. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/check-integrity"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 61

[ {
  "topic" : "acme-orders-from",
  "status" : "CLOSED"
} ]
```

### Read a check's summary

`GET /check-integrity/{topic}` returns the summary of the topic's check.

| Status | Body | When |
|---|---|---|
| `200` | the summary | The topic has a check. |
| `400` | none | The topic has no check, or the name is not a topic name. |
| `404` | none | The check's summary is not on disk. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-orders-from"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 423

{
  "topic" : "acme-orders-from",
  "status" : "CLOSED",
  "started" : "2026-12-13T12:51:15.056Z",
  "ended" : "2026-12-13T12:51:15.063Z",
  "since" : "0 days, 0 hours, 0 minutes, 0 seconds, 7 millis",
  "firstPosition" : "A-1001",
  "lastPosition" : "A-1012",
  "currentPosition" : "A-1012",
  "checkedPositions" : 12,
  "averageCheckedPositionsPerSecond" : 1714.29,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
```

The fields of the summary:

| Field | Description |
|---|---|
| `topic` | The topic. |
| `status` | `RUNNING`, `CLOSED`, or `FAILED` when the check ended before it indexed the topic's last message or could not write its report: its counts cover what it indexed, and the topic can be checked again. |
| `started` | When the check started. |
| `ended` | When it ended. |
| `since` | The time it ran, until its end or until now. |
| `firstPosition` | The first position of the topic. |
| `lastPosition` | The last position of the topic. |
| `currentPosition` | The position the check has reached. |
| `checkedPositions` | The messages checked. |
| `averageCheckedPositionsPerSecond` | The average per second over the time it ran. |
| `duplicatePositions` | The messages whose position occurs more than once in the topic. |
| `affectedPositions` | The positions that occur more than once in the topic. |

A field without a value is left out.

### Read the duplicates

`GET /check-integrity/{topic}/full` returns the summary and `duplicates`: for each position that occurs more than
once, the ids of its messages.

| Status | Body | When |
|---|---|---|
| `200` | the full summary | The topic's check has ended. |
| `400` | none | The topic has no check, or the name is not a topic name. |
| `404` | none | The check failed before it wrote its report. |
| `409` | none | The check is still running. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-orders-from/full"
HTTP/1.1 200 OK
Transfer-Encoding: chunked
Content-Type: application/json

{
  "topic" : "acme-orders-from",
  "status" : "CLOSED",
  "started" : "2026-12-13T12:51:15.056Z",
  "ended" : "2026-12-13T12:51:15.063Z",
  "since" : "0 days, 0 hours, 0 minutes, 0 seconds, 7 millis",
  "firstPosition" : "A-1001",
  "lastPosition" : "A-1012",
  "currentPosition" : "A-1012",
  "checkedPositions" : 12,
  "averageCheckedPositionsPerSecond" : 1714.29,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
 ,"duplicates" : [ ]
}
```

Not finished: the full summary is sent as the file it is written to, so its JSON is not indented like the other
responses.

### Stop a check

`DELETE /check-integrity/{topic}` requests the running check of a topic to stop.

| Status | Body | When |
|---|---|---|
| `200` | none | The check has been requested to stop. |
| `400` | none | No check of the topic runs, or the name is not a topic name. |

## Recovery

A recovery copies a topic that contains a position more than once to a new topic, up to the first duplicate. It reads
the index of an [integrity check](#integrity-check) of the source topic, which must have found a duplicate. It copies
the messages in order and stops after the oldest message whose position occurs again later in the topic. Then it reads
the target topic from its last message and lists what it finds in a tail report beside the index. The target topic is
written through the content store that `data.collector.content.store` names, as a task writes.

### Start a recovery

`PUT /recovery/{topic}?toTopic={target}` starts the recovery of `{topic}` to the topic `{target}`. It takes no body.

| Status | Body | When |
|---|---|---|
| `201` | none | The recovery starts. |
| `400` | none | `toTopic` is missing, a name is not a topic name, or `toTopic` is the topic itself. |
| `409` | none | A recovery of the topic is running, a check, a task or another recovery holds one of the two topics, or the target topic contains messages: a recovery copies to a new topic, so to rerun a stopped recovery, use another target. |

```console
$ curl -si -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/recovery/acme-orders-from?toTopic=acme-orders-copy"
HTTP/1.1 201 Created
Content-Length: 0
```

### Read a recovery's summary

`GET /recovery/{topic}` returns the summary of the topic's recovery.

| Status | Body | When |
|---|---|---|
| `200` | the summary | The topic has had a recovery since the server started. |
| `400` | none | It has none, or the name is not a topic name. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/recovery/acme-orders-from"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 633

{
  "status" : "FAILED",
  "started" : "2026-12-13T12:51:17.135Z",
  "ended" : "2026-12-13T12:51:17.136Z",
  "since" : "0 days, 0 hours, 0 minutes, 3 seconds, 40 millis",
  "startPosition" : "A-1001",
  "currentPosition" : null,
  "lastPosition" : null,
  "indexDatabasePath" : "file:///var/lib/dc/lmdb/acme-orders-from/",
  "sourceTopic" : "acme-orders-from",
  "targetTopic" : "acme-orders-copy",
  "bufferedPositions" : 0,
  "copiedPositions" : 0,
  "averageCopiedPositionsPerSecond" : 0.0,
  "postCheckFromTimestamp" : null,
  "postCheckStartPosition" : null,
  "postCheckLastPosition" : null,
  "postCheckCheckedPositions" : 0
}
```

The summary fields that describe its state and its topics:

| Field | Description |
|---|---|
| `status` | `RUNNING`, `COMPLETED` or `FAILED`; a topic with no index, or no duplicate in it, fails. |
| `started` | When it started. |
| `ended` | When it ended, or `null` while it runs. |
| `since` | The time from its start to now. |
| `startPosition` | The lowest position of the index. |
| `currentPosition` | The position of the last message copied. |
| `lastPosition` | The position of the message the copy stops after. |
| `indexDatabasePath` | The location of the index it reads. |
| `sourceTopic` | The topic copied from. |
| `targetTopic` | The topic copied to. |

The fields that count the copy and describe the tail check:

| Field | Description |
|---|---|
| `bufferedPositions` | The messages read and not yet written. |
| `copiedPositions` | The messages written. |
| `averageCopiedPositionsPerSecond` | The average per second since the start. |
| `postCheckFromTimestamp` | The time the tail check read the target topic from. |
| `postCheckStartPosition` | The first position the tail check found. |
| `postCheckLastPosition` | The last position it found. |
| `postCheckCheckedPositions` | The number of messages it found. |

### List the indexes

`GET /recovery` lists the topics that have an index under `data.collector.lmdb.directory`: those a check indexed, and
the targets of recoveries.

| Status | Body | When |
|---|---|---|
| `200` | a JSON array of topic names | Always. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/recovery"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 22

[ "acme-orders-from" ]
```

### Stop a recovery

`DELETE /recovery/{topic}` requests the running recovery of a topic to stop.

| Status | Body | When |
|---|---|---|
| `200` | none | The recovery has been requested to stop. |
| `400` | none | The name is not a topic name. |
| `404` | none | No recovery of the topic is running. |
