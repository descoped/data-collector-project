---
title: "The REST API"
description: "Every endpoint of the server: what it does, its request, its answers and status codes, with an example of each."
order: 13
---

# The REST API

This page is the reference of the dc server's HTTP endpoints. For each endpoint it gives what it does, its request,
its answers with their status codes, and one example. It is for people who call the server from a shell, a script or
a tool. How to write, check and try a specification is in [Collecting from an API](specifications.md), and how to
run the server is in [Running dc](operations.md).

## Calling the server

The server answers HTTP on one port, `data.collector.server.port` (9990 in the image). Every path starts at the root.
The examples set the address and the token in two variables, as [Getting started](getting-started.md) does:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

The examples ran against the Acme stand-in, started with `just up acme`
([How the examples were run](getting-started.md#how-the-examples-were-run)). Each answer shows the status line, the
headers and the body as the server sent them, without `Date` and `Connection`. Where a command trims an answer, it
does so with `jq` in the command.

### A task that runs long enough to watch

A task of `acme-orders.dc` ends within a second. The examples of a running task use this copy of it, which asks for
at most two pages a minute, writes to its own topic, and starts at the page its parameter `first` gives. Save it as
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

Every endpoint requires the server's token, `/ping` and `/health` too. A request is let through when its
`Authorization` header is `Bearer` followed by the token. The word `Bearer` may be written in any case. Any other
request is answered `401` with a challenge and no body:

```console
$ curl -si "$DC/ping"
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0

$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/ping"
HTTP/1.1 200 OK
Content-Length: 0
```

The server reads the token at start from a secret store. [The server's token](security.md#the-servers-token) tells
how it is made, stored and changed.

### Paths and methods

The first segment of a path chooses the endpoint. A first segment that no endpoint has is answered `404` with no
body, and so is `/`. A method that an endpoint does not take, or a path below it that it does not know, is answered
`400` with no body:

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/nosuch"
HTTP/1.1 404 Not Found
Content-Length: 0

$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
HTTP/1.1 400 Bad Request
Content-Length: 0
```

A `{topic}` in a path is a topic name: a letter or a digit, then letters, digits, `_`, `.` and `-`, at most 100
characters. A path with another name is answered `400`.

### Errors

The server answers an error in one of three forms:

| Form | When |
|---|---|
| a status, no body | an unknown path (`404`), a method or path the endpoint does not take (`400`), no token (`401`), and others this page lists |
| `{"message": "..."}` | a query parameter, a name or a body the endpoint cannot read, and the answers of `/limits`, `/language`, `/specifications` and `/topics` that find nothing |
| `{"diagnostics": [...]}` | a specification that `PUT /tasks` or the dry run refuses, with one [diagnostic](#the-diagnostic-object) for each finding |

A message names what is wrong, never a value that was sent. A failure of the server itself is answered `500` with no
body, and logged. The endpoints of stored specifications, drafts and topics answer `500` with a message that names
the class of the failure and nothing else.

The body of `PUT /tasks`, `PUT /specifications/{name}` and each `POST` under `/specifications` is at most
`data.collector.server.max-body-bytes`, 16 MiB by default. A larger body is not read. The server answers `413`, closes
the connection, and writes the message on one line:

```console
$ head -c 17000000 /dev/zero \
    | curl -si -X POST "$DC/specifications/validate" \
        -H "Authorization: Bearer $DC_TOKEN" --data-binary @-
HTTP/1.1 413 Request Entity Too Large
Content-Type: application/json
Content-Length: 74

{"message":"The body is larger than the server reads for a specification"}
```

### CORS

CORS is off unless `data.collector.server.cors.allow.origin` is set. With it on, a preflight from an allowed origin is
answered `204` without the token, and every other request still needs it.
[CORS and JMX](security.md#cors-and-jmx) has the keys and the rules.

## Endpoints

The endpoints that run and check specifications:

| Path | Method | What it does |
|---|---|---|
| `/tasks` | `PUT` | [Starts a task](#start-a-task) from a specification. |
| `/tasks` | `GET` | [Lists the running tasks](#list-the-running-tasks). |
| `/tasks/{task-id}` | `DELETE` | [Stops a task](#stop-a-task). |
| `/specifications/validate` | `POST` | [Checks a specification](#check-a-specification) without running it. |
| `/specifications/dry-run` | `POST` | [Tries one page](#try-one-page) of a specification against a saved answer. |
| `/specifications/probe` | `POST` | [Fetches one answer](#fetch-one-answer) of a source, for one function. |
| `/specifications/format` | `POST` | [Formats a specification](#format-a-specification) in the one layout of the language. |
| `/specifications/draft` | `GET` | [Lists the readers](#draft-from-an-api-document) of API documents. |
| `/specifications/draft` | `POST` | [Drafts a specification](#draft-from-an-api-document) from an API document. |

The endpoints of the stored specifications and of what topics hold:

| Path | Method | What it does |
|---|---|---|
| `/specifications` | `GET` | [Lists the stored specifications](#stored-specifications). |
| `/specifications/{name}` | `GET`, `PUT`, `DELETE` | [Reads, writes and deletes](#stored-specifications) one. |
| `/topics` | `GET` | [Lists the topics](#list-the-topics) the server knows. |
| `/topics/{topic}/messages` | `GET` | [Lists the messages](#list-the-messages) of a topic. |
| `/topics/{topic}/messages/{id}/content/{key}` | `GET` | [Gives the bytes](#read-one-content) of one content. |

The endpoints that tell what the server has and holds:

| Path | Method | What it does |
|---|---|---|
| `/language` | `GET` | [Lists the features](#list-the-features) of the language the server has. |
| `/language/{feature}/{version}` | `GET` | [Gives one feature's document](#one-features-document), for tools. |
| `/limits` | `GET` | [Lists the hosts](#read-the-limits) the host limiter holds. |
| `/limits/{host}` | `GET` | [Gives one host's state](#read-the-limits). |
| `/limits/{host}` | `DELETE` | [Ends a block](#end-a-block) of a host, or a hold of its budgets. |
| `/health` | `GET` | [Reports the server](#the-health-report), its tasks and its hosts. |
| `/health/alive`, `/health/ready` | `GET` | [Answer probes](#liveness-and-readiness). |
| `/ping` | any | [Answers 200](#ping). |
| `/metrics` | `GET` | [Gives the metrics](#metrics) in the Prometheus text format. |

The endpoints that check and repair a topic:

| Path | Method | What it does |
|---|---|---|
| `/check-integrity/{topic}` | `PUT` | [Starts an integrity check](#start-a-check) of a topic. |
| `/check-integrity` | `GET` | [Lists the checks](#list-the-checks). |
| `/check-integrity/{topic}` | `GET` | [Gives a check's summary](#read-a-checks-summary). |
| `/check-integrity/{topic}/full` | `GET` | [Gives the summary with the duplicates](#read-the-duplicates). |
| `/check-integrity/{topic}` | `DELETE` | [Stops a check](#stop-a-check). |
| `/recovery/{topic}` | `PUT` | [Starts a recovery](#start-a-recovery) of a topic. |
| `/recovery` | `GET` | [Lists the indexes](#list-the-indexes) a recovery can read. |
| `/recovery/{topic}` | `GET` | [Gives a recovery's summary](#read-a-recoverys-summary). |
| `/recovery/{topic}` | `DELETE` | [Stops a recovery](#stop-a-recovery). |

The dump of a topic to files has no endpoint. It is turned on in the configuration
([A topic as files](operations.md#a-topic-as-files)).

## Tasks

A [task](../glossary.md#task) is one run of a specification on the server. A task writes to one topic, the one its
`topic` names with the values of its parameters filled in. No other running task may write to that topic or compare
with it, so one specification can run as two tasks for two topics at once. How a run ends is in
[How a run ends](specifications.md#how-a-run-ends).

### Task settings

The query parameters of `PUT /tasks` are of two kinds. Four names are the
[task settings](../glossary.md#task-settings), which say how the run goes. Every other name gives the value of a
parameter of the specification. This table lists them:

| Name | Takes | What it does |
|---|---|---|
| `limit` | a whole number from 1 | Ends the stream early, once the run's count reaches it. |
| `read-ahead` | a whole number from 0 | How many positions a feed may count and not yet write while it asks for its next page. |
| `debug` | `true` or `false` | Logs each answer the run fetches, at `INFO`, with secret values masked. |
| `previous` | a topic name of the content store, with a page topic that is one too (with `rawdata`, at most 94 characters) | Of a crawl only: the topic of an earlier crawl to compare with, which makes the run a [recrawl](../glossary.md#recrawl). |
| any other name | text | The value of the specification's parameter of that name. |

A setting the task does not give takes the server's default: `data.collector.task.limit` (no limit when it is not
set), `data.collector.task.read-ahead` (0) and `data.collector.task.debug` (`false`). `previous` has no default, and a
parameter that is not given keeps the default its text gives.

The rules of the settings:

- **`limit`** is the [entry limit](../glossary.md#entry-limit). The count starts at -1 and adds one for each `items`
  step that runs and one for each item started that the run writes, never one an earlier run wrote and this run skips.
  No item starts once the count has reached the limit, so a limit of 26 on pages of 10 writes 24 entries. The page the limit cuts is not kept, and a later run writes the rest of it. A walk
  of a [connector](connectors.md) ends at the limit without ending its pass.
- **`read-ahead`** of 0 asks for the next page once a page is complete. A higher value lets pages be fetched while
  items run.
- **`debug`** logs each answer's status, its URL, the values of the run and the body
  ([What never reaches a log or an answer](security.md#what-never-reaches-a-log-or-an-answer)).
- **`previous`** names an ended crawl of the same specification. [Crawling a site](crawling.md) tells what a recrawl
  compares.
- **A parameter's value** is read as the type of the parameter's default. A name the specification has no parameter
  of is refused (`variable.unknown-parameter`). A specification cannot name a parameter as a setting
  (`check.reserved-name`).
- **Each query parameter** is given once.

[Tasks](configuration.md#tasks) has the configuration keys.

### Start a task

`PUT /tasks` checks a specification and starts it as a task.

- **Query:** the [task settings](#task-settings) and the values of the specification's parameters.
- **Body:** the text of the specification, read as UTF-8 whatever the `Content-Type` says.

The server checks the text as [Check a specification](#check-a-specification) does, with the values given. Then it
fills in the topic and checks that no running task holds it. Then it finds what only the server has: the processor of
a `process` step and a certificate bundle. A task that is refused opens no topic and sends no request.

| Status | Body | When |
|---|---|---|
| `201` | none | The task is started. The answer has no `Location`: `GET /tasks` gives the task's id. |
| `400` | `{"message": ...}` | A setting has a value it does not take, a name is given twice, `previous` does not fit, or the parameters give no topic name: a task's topic is a topic name the content store takes, and so is its page topic, six characters more (with `rawdata`, a topic has at most 94 characters). |
| `400` | `{"diagnostics": [...]}` | The text does not read or does not pass the check, or it names a processor or certificate bundle the server does not have. |
| `409` | none | A running task, an integrity check or a recovery works on the topic or on its page topic, or on the topic `previous` names. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

A task that starts can still fail at the start of its run, for example for a credential the operator has not bound.
The health report's `worker-history` tells how each task ended ([The health report](#the-health-report)).

The slow copy starts, and a second `PUT` of it, while the first runs, is refused:

```console
$ curl -si -X PUT "$DC/tasks" \
    -H "Authorization: Bearer $DC_TOKEN" \
    -H "Content-Type: text/plain; charset=utf-8" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 201 Created
Content-Length: 0

$ curl -si -X PUT "$DC/tasks" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 409 Conflict
Content-Length: 0
```

A setting with a value it does not take is refused before the body is read:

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

The other messages of the settings:

| Query | Message |
|---|---|
| `limit=0` | `The setting limit takes a whole number from 1` |
| `limit=abc` | `The setting limit takes a whole number from 1` |
| `debug=yes` | `The setting debug takes true or false` |
| `limit=2&limit=3` | `The setting limit is given more than once` |
| `first=1&first=2` | `The parameter first is given more than once` |
| `previous=older` | `The setting previous is a crawl's: the specification crawls nothing` |

A name that is not a parameter of the specification is refused by the check:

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

A value of a parameter goes in the query. Once no task runs on the topic, `first=2` starts the slow copy at page 2,
and it writes the eight orders of pages 2 and 3:

```console
$ curl -si -X PUT "$DC/tasks?first=2" \
    -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @data-collector-server/local/acme-slow.dc
HTTP/1.1 201 Created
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

`GET /tasks` lists the tasks that run now. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | a JSON array | Always. A task that has ended is not listed. |

Each task is an object of three fields:

| Field | What it holds |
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

`DELETE /tasks/{task-id}` asks a running task to stop, and answers at once. The task ends its work and closes its
topic after the answer. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | none | The task was running and is asked to stop. |
| `400` | none | No running task has the id: it has ended or never ran. |

This stops the task `GET /tasks` listed. A second stop of it is refused, and the health report's `worker-history`
shows the task with the status `CANCELED`:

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

Not finished: an id that is not a UUID (`DELETE /tasks/abc`) is answered `500` with no body, and the server logs the
failure. It should be `400`.

## Specifications

The endpoints under `/specifications` work on a specification without running it, and keep its text. None starts a
task or opens a topic, and none logs the text. Only [`probe`](#fetch-one-answer) sends a request to a source.

### Check a specification

`POST /specifications/validate` checks a specification as `PUT /tasks` checks it, and runs nothing.
[Check a specification](specifications.md#check-a-specification) shows how to use it.

- **Query:** the query parameters of [`PUT /tasks`](#task-settings). A setting changes nothing in the check, and
  every other name is a value of a parameter, checked as a task checks it.
- **Body:** the text of the specification, read as UTF-8.

The check runs in three steps, each only when the one before found no error:

1. A text that is empty, or holds only white space, is one error, `specification.empty`.
2. The text is read. Its mistakes of syntax (`syntax.*`) and of what a specification cannot hold (`model.*`) are the
   diagnostics.
3. The specification is checked: whether its parts fit together, the limits of dc, its queries and texts, its
   parameters and their values, its `uses` line, and a connector's words.

The check does not look for what only a running server has: a processor, a certificate bundle, or a topic a running
task holds. `PUT /tasks` finds those.

| Status | Body | When |
|---|---|---|
| `200` | `{"valid": ..., "diagnostics": [...]}` | The body was read, whatever the text holds. |
| `400` | `{"message": ...}` | A setting has a value it does not take, or a name is given twice. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

`valid` is `true` when no diagnostic is an error, so a text with only warnings is valid. `diagnostics` lists every
error and warning in the order they were found:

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

A text that does not read gives the mistakes of its syntax, each with its place:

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

Not finished: the check passes a text whose topic, source URL or query binding reads a secret, which `PUT /tasks` or
the run then refuses ([Secrets in a specification](security.md#secrets-in-a-specification)).

The image checks specification files without a server, with the same check
([Checking a specification file](operations.md#checking-a-specification-file)).

### The diagnostic object

A [diagnostic](../glossary.md#diagnostic) is one finding of the check. The check, a refused `PUT /tasks` and a
refused dry run give each one as an object with these fields, always all of them, in this order:

| Field | What it holds |
|---|---|
| `severity` | `ERROR`: the specification does not run. `WARNING`: it runs, but likely not as meant. |
| `code` | A stable name of the finding, such as `query.syntax`. The part before the first `.` names the step that found it. |
| `address` | Where in the specification it is, by function and step (`orders#0:split`), or `null` for the whole text. |
| `field` | The part of the step or the specification it is about, such as `text` or `parameters`, or `null`. |
| `range` | `start` and `end`, offsets from 0 in the field's text, or in the body when there is no field; else `null`. |
| `line` | The line in the text, from 1, or `null` when it is not known. |
| `column` | The column in the text, from 1, or `null` when it is not known. |
| `message` | What is wrong, for people. It shows no value of the run, no setting and no secret. |

The codes of each word are in its document under [The specification language](../language/README.md), and
[Mistakes](../language/core.md#mistakes) lists the steps.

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

`line` and `column` are where the query starts in the text. `range` is the place in the query, the end of its text.

### Try one page

`POST /specifications/dry-run` tries one function of a specification against an answer saved from its source: the
[dry run](../glossary.md#dry-run). Nothing is sent and nothing is stored. The answer tells what a run would do with
the saved answer: its request, what each item would store, its calls, its next page and the limits of its host.
[Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run) shows how to use it, and
[A dry run of one page](../language/api.md#a-dry-run-of-one-page) tells what a dry run does and does not do.

- **Query:** `function`, the id of a request function, a feed or a crawl, given once. Other names are ignored.
- **Body:** one JSON object, with the fields below.

| Field | Required | What it holds |
|---|---|---|
| `specification` | yes | The text of the specification, as a JSON string. |
| `response` | yes | The saved answer, an object of the fields below. |
| `parameters` | no | The values of the specification's parameters, each a text, a whole number or a boolean. |
| `arguments` | no | The function's arguments, as a `call` gives them; a feed's paging value goes under its name. |

The fields of `response`:

| Field | What it holds |
|---|---|
| `status` | A whole number from 100 to 599, `200` when it is left out. |
| `headers` | An object of header names, each with a text or a list of texts. |
| `body` | The body as text, sent as UTF-8. |
| `bodyBase64` | The body's bytes in base64, for a body that is not text, in place of `body`. |

A crawl takes the arguments `url`, the entry to fetch (its start when left out), and `depth`, a whole number from 0.
A field the dry run does not read, at the top or in `response`, is refused.

| Status | Body | When |
|---|---|---|
| `200` | the answer below | The function was tried. A step that failed is in `failure`. |
| `400` | `{"diagnostics": [...]}` | The specification has an error, each diagnostic placed in the text of `specification`. |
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

The answer, with the first item only and without the `User-Agent`, which names dc's version:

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

The fields of the answer that tell the request and the page:

| Field | What it holds |
|---|---|
| `function` | The id of the function tried. |
| `request` | The request: `method`, `url`, `headers` of the text, `auth` (its login, or `null`) and `defaultHeaders` a run would add. |
| `items` | The page's items in order, each with its `position`, what it would `store` and the `calls` its steps made. |
| `calls` | The calls of steps outside the items, each with `function`, `arguments` and the first `request` it would send. |
| `next` | The paging value of the feed's next page, or `null`. |
| `endOfStream` | `true` when the page found no items, which ends the stream. |
| `ends` | Whether the feed ends at this page; `null` for no feed, or when the page ended the stream or failed. |

The fields that tell what a run would keep, what stopped the steps, and what holds for the host:

| Field | What it holds |
|---|---|
| `keptPage` | The [page mark](../glossary.md#page-mark) the page would be kept with, as a JSON text, or `null`. |
| `failure` | What ended the steps, with the messages of its causes, or `null`. |
| `redirect` | The origin a saved redirect leads to, which a run would follow, or `null`. |
| `crawl` | What a crawl would do with its entry, or `null` for no crawl. |
| `limits` | The limits that would hold for the request's host, or `null` when no request was made. |
| `diagnostics` | The warnings of the check. |

Every value under a secret name is written `****`: a header of a request, an argument of a call, a paging value and a
value of an item's state. In a URL each secret name, setting and call is written `****`.

#### What an item stores

Each element of an item's `stored` is one content the item would store:

| Field | What it holds |
|---|---|
| `key` | The content key, the name the `store` step gives. |
| `resourceType` | `entry` for the item, `document` for a document fetched under it, `record` for dc's own record. |
| `contentType` | The content type the manifest would hold, or `null` for a record. |
| `size` | The size of the content in bytes. |
| `sha256` | The content's SHA-256, in hex. |
| `text` | The content as text when it is UTF-8 and at most 4096 bytes, else `null`. |
| `state` | The values stored with an entry; empty for a document. |

#### The limits of the host

`limits` tells what the [host limiter](../glossary.md#host-limiter) would do for the request
([Limits per host](limits.md)):

| Field | What it holds |
|---|---|
| `host` | The request's host, or `****` when a secret hides it. |
| `atOnce` | The most requests in flight at once, from the caps of the text and of the running tasks. |
| `spacingMillis` | The least time between two starts, or `null` for none. |
| `start` | Where a new gate of the host starts, or `null` when the limiter holds the host already. |
| `busyWhen` | The statuses the text says are busy, besides `429` and `503`. |
| `blockedWhen` | The statuses the text says are a block. |
| `blockedUnderBytes` | The size under which a `2xx` answer is a block page, or `null`. |
| `cost` | The units of the host's budgets the request would spend, or `null` without a budget. |
| `state` | The host's state as [`GET /limits/{host}`](#read-the-limits) gives it, or `null`. |

The dry run reads none of the server's configuration but the secret headers and the headers dc adds. So the places of
its run are the default, the processors plus two, and not the server's `data.collector.worker.threads`.

The slow copy has `at most 2 per minute`, so its `limits` give a start every 30 seconds:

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

| Field | What it holds |
|---|---|
| `url` | The entry's canonical URL. |
| `depth` | The entry's depth. |
| `outcome` | `stored`, `not-kept`, `noindex`, `gone`, `refused`, `failed`, `too-large` or `redirect`. |
| `status` | The status of the saved answer. |
| `kind` | The kind of the document, such as `html`. |
| `code` | The code of a redirect not followed or a body refused, or `null`. |
| `noindex` | Whether the page says `noindex`. |
| `nofollow` | Whether the page says `nofollow`. |
| `overridden` | Whether the override lifted one of them, on a host the operator lists. |
| `links` | How many links the page has, or `null` when they were not read. |
| `listed` | The first 4096 links, each with its `url` and its `fate`. |
| `robots` | A text that says `robots.txt` is not read in a dry run. |

A link's `fate` is `followed`, `seen`, `out-of-scope`, `excepted`, `too-deep`, `nofollow`, `cut` or `not-a-url`.
[Crawling a site](crawling.md) tells what each outcome and fate means, and shows a dry run of a crawl.

#### Requests the dry run refuses

Each of these requests, sent with the body above changed as the first column says, is answered `400`
with the message beside it:

| Request | Message |
|---|---|
| no `function` | `Give the id of the function to try, once, as the query parameter 'function'` |
| `function=nosuch` | `The specification has no function 'nosuch'` |
| `"arguments": {"x": 1}` | `The function 'orders' takes no parameter x: it takes page` |
| a field `extra` | `The dry run reads no field of that name in the body; it reads arguments, parameters, response, specification` |
| `"status": 700` | `'response.status' is not a whole number from 100 to 599` |
| `body` and `bodyBase64` | `'response' has both 'body' and 'bodyBase64': give one` |
| no `specification` | `'specification' is missing, or is not a text` |
| a body that is not JSON | `The body is not JSON` |

It also refuses a function with a `process` step, a journey, the function of a connector, a saved status that a
`retry while` sends again, and a feed whose start is a request and whose paging value the arguments do not give.

Not finished: the `failure` of a dry run names the classes of the failure and its causes, which mean nothing to a
reader of the answer.

### Fetch one answer

`POST /specifications/probe` sends the one request of a function to its source and gives what the source answered.
It is the other half of a [dry run](#try-one-page): a dry run tries the steps on a saved answer and sends nothing, and
a probe fetches an answer to save. With the two, a specification is written one step at a time: write the request,
fetch its answer, write the queries against it, and try them.

The request is sent as a task of the server would send it. The secrets and credentials are checked against what the
operator bound them to, the function's login runs, the request waits at the gate of its
[host](limits.md) with the running tasks, and it goes through the address guard and the redirects. It differs from a
run in this:

- It sends one request, once. A failed attempt is not sent again, and a `retry while` is not followed, so the answer
  it would wait out is given as it is. A login's requests, a feed's `start` request and redirects are sent besides,
  as the request needs them.
- No step runs, no task is made, no topic is opened and nothing is stored.
- It ends after 60 seconds, its login and its wait at the gate included.

- **Query:** `function`, the id of a request function or a feed, given once. A feed's first page is fetched.
- **Body:** one JSON object, with the fields below.

| Field | Required | What it holds |
|---|---|---|
| `specification` | yes | The text of the specification, as a JSON string. |
| `parameters` | no | The values of the specification's parameters, each a text, a whole number or a boolean. |
| `arguments` | no | The function's arguments, as a `call` gives them; a feed's paging value goes under its name. |

| Status | Body | When |
|---|---|---|
| `200` | the answer below | The probe was made. A request that failed is in `failure`. |
| `400` | `{"diagnostics": [...]}` | The specification has an error, each diagnostic placed in the text of `specification`. |
| `400` | `{"message": ...}` | The function cannot be probed, or the body is not as above. |
| `403` | `{"message": ...}` | The content store encrypts, and the server does not give out content. |
| `413` | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

The fields of the answer:

| Field | What it holds |
|---|---|
| `function` | The id of the function. |
| `request` | The request sent: `method`, `url` and `headers`, as a manifest shows them, each secret value `****`. `null` when the probe failed. |
| `response` | The answer, an object of the fields below, or `null` when the probe failed. |
| `failure` | Why there is no answer, or `null`. |
| `diagnostics` | The warnings of the check. |

The fields of `response`:

| Field | What it holds |
|---|---|
| `status` | The status of the answer. |
| `finalUrl` | The URL the answer is from, at the end of its redirects. |
| `redirects` | How many redirects dc followed. |
| `headers` | The headers of the answer, each a list of texts, each secret value `****`. |
| `contentType` | The content type, or `null`. |
| `bytes` | The size of the whole body, decoded. |
| `truncated` | Whether the body here is cut. At most 1 MiB of it is given. |
| `body` | The body as text when it is UTF-8, else `null`. |
| `bodyBase64` | The body's bytes in base64 when it is not text, else `null`. |

This body fetches page 2 of the feed `orders` of `acme-orders.dc`. Without `arguments` it would fetch the feed's first
page:

```console
$ jq -n --rawfile spec examples/compose/acme/acme-orders.dc \
    '{specification: $spec, arguments: {page: 2}}' \
    > data-collector-server/local/probe.json
```

The answer, without the `User-Agent`, with the `Content-Type` alone of the answer's headers and the first 74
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

A probe refuses a crawl, a journey and the function of a connector, which are more than one request. To see what one
of those collects, start a task with a small `limit` and [read its topic](#topics). It refuses a missing argument and
an argument the function does not take, with the messages of a dry run. A function whose login comes from a journey
has no session in a probe, and fails.

The answer of a source is what a task would store. A server whose content store encrypts answers `403` unless
`data.collector.content.browse.encrypted` is `true`, as for [the content of a topic](#read-one-content).

### Format a specification

`POST /specifications/format` writes a specification in the one layout of the language. The body is the text. It is
formatted, not checked: [`validate`](#check-a-specification) says whether it can run.

| Status | Body | When |
|---|---|---|
| `200` | `{"text": "...", "diagnostics": []}` | The text reads: `text` is the text in the formatter's layout. |
| `200` | `{"text": null, "diagnostics": [...]}` | It does not: the [diagnostics](#the-diagnostic-object) say why. |
| `413` | `{"message": "..."}` | The body is larger than the server reads. |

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

### Draft from an API document

`/specifications/draft` drafts a specification from an API document, as the image's command
[`draft`](drafts.md) does. The draft is for a person to review before it runs. Nothing the document names is fetched.

`GET /specifications/draft` lists the readers of API documents, by name:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/specifications/draft" | jq -c .
{"readers":[{"name":"odata","title":"OData CSDL XML 4.0 and 4.01 ($metadata)"},{"name":"openapi","title":"OpenAPI 3.0 and 3.1, JSON or YAML"}]}
```

`POST /specifications/draft` takes the document as its body and these query parameters:

| Name | What it does |
|---|---|
| `reader` | The reader of the document. Without it, the one reader that knows the document by its first bytes. |
| `resource` | A resource to draft; give it once for each. Without any, the answer lists the document's resources. |
| `service` | The service the document describes, for a document that does not name it. |
| `id` | The specification's id, `DRAFT` when not given. |
| `topic` | The topic; the id in lower case when not given. |

| Status | Body | When |
|---|---|---|
| `200` | `{"reader": "...", "resources": [...]}` | No `resource` is given. |
| `200` | `{"reader": "...", "text": "...", "warnings": [...], "diagnostics": [...]}` | The draft. `warnings` is what a person must act on, `diagnostics` the check of the text, both as [diagnostic objects](#the-diagnostic-object). |
| `400` | `{"message": "..."}` | A parameter is not one of these or is wrong, no reader or more than one knows the document, or the reader refuses it. |
| `413` | `{"message": "..."}` | The body is larger than the server reads. |

With `things.json` an OpenAPI file of one resource:

```console
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/specifications/draft" --data-binary @things.json | jq -c .
{"reader":"openapi","resources":["/things"]}
```

## Stored specifications

The server keeps specifications as files `<name>.dc` in the folder
[`data.collector.specifications.directory`](configuration.md#stored-specifications-and-topic-content-datacollector)
names, which an operator can read, mount, copy and version. A name is an ASCII letter or digit, then letters, digits,
`.`, `_` and `-`, at most 100 characters, not ending in `.`, and none of `validate`, `dry-run`, `draft`, `format` and
`probe`. Any text is stored, a draft in progress too: storing checks nothing and starts nothing.

| Request | Answers |
|---|---|
| `GET /specifications` | `200` `{"specifications": [...]}`, an entry for each, by name. |
| `GET /specifications/{name}` | `200` with the text as `text/plain; charset=utf-8`, `ETag` and `Last-Modified`; `404` when there is none. |
| `PUT /specifications/{name}` | `200` with the entry and its `ETag`; `412` when `If-Match` names another text than the stored one, and nothing is written; `413` when the body is too large. |
| `DELETE /specifications/{name}` | `204`; `404` when there is none. |

A name that is none is answered `400`. Without the folder, each of these is answered `404` with a message that names
the key. An entry has the `name`, the length in `bytes`, when it was `modified`, and the `etag`: the SHA-256 of the
text in hex, in double quotes. A `PUT` with `If-Match: <etag>` replaces only that text, and `If-Match: *` only a text
that is there. A text is replaced whole.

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

`/topics` shows what topics hold. The server reads them with a content store of its own, so a read does not disturb a
running task. While a task runs, a topic shows the messages the storage has made readable, which with the `filesystem`,
`gcs` and `s3` providers is those of the files that are closed. With `rawdata.client.provider=memory`, the default of
the image, each store has its own memory and there is nothing to read here.

### List the topics

`GET /topics` answers `{"topics": [{"name": "..."}]}`, by name. dc keeps no register of topics, so the list is:

- the topics of the tasks the server has started since it started;
- the topics of the [stored specifications](#stored-specifications), with their parameters' defaults, that hold a
  message;
- the topics an [integrity check](#integrity-check) has an index of.

A topic that is none of these is not listed, and its messages are read all the same when you give its name. The
[page topic](../glossary.md#page-topic) of a topic is `<topic>-pages`.

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/topics" | jq -c .
{"topics":[{"name":"acme-orders"}]}
```

### List the messages

`GET /topics/{topic}/messages` lists messages in the topic's order. It never waits for one to be written.

| Name | What it does |
|---|---|
| `after` | The id of a message: the list starts after it. Without it, at the first message. |
| `since` | An instant, such as `2026-12-23T10:15:00Z`: the list starts at the first message written then or later. |
| `limit` | The most messages, from 1 to 200; 50 when not given. |

The answer has the `topic`, its `messages`, `end`, `last` and `encrypted`. Each message has its `id`, `position`,
`timestamp` and `contents`, and each content its `key`, `type` (`null` when it has none) and length in `bytes`. `end`
is `true` when the list reached the message that was the last one when the read started, which `last` gives (`null`
for an empty topic); give the id of the last message of the list as `after` for the next one. `encrypted` says whether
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

`GET /topics/{topic}/messages/{id}/content/{key}` gives the bytes of one content. `?bytes=4096` gives at most that
many of the first ones. The bytes are what the source sent, which may be HTML with a script of anybody's, so the
answer is always a download a browser does not run at the server's address:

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

The content's own type is in the list of messages only.

| Status | Body | When |
|---|---|---|
| `200` | the bytes | |
| `400` | `{"message": "..."}` | The topic name, the id or a parameter is wrong. |
| `403` | `{"message": "..."}` | The content store [encrypts its content](security.md#encryption-of-content) and `data.collector.content.browse.encrypted` is not `true`. |
| `404` | `{"message": "..."}` | The topic has no such message with such a content. |

An encrypted topic is listed as any other. Its content is given out only when the operator sets the key, since what is
encrypted on disk, a journey's login session among it, would else leave the server as plain text.

## The language

The specification language is a core and versioned features
([The uses line and features](concepts.md#the-uses-line-and-features)). These two endpoints tell what this server has,
for tools such as an editor. Neither takes a query parameter or a body.

### List the features

`GET /language` lists the features the server has: the core, the domains, every query language, and every provider of
functions, signers, a fetcher or a connector it loaded, the plug-ins among them.

| Status | Body | When |
|---|---|---|
| `200` | `{"features": [...]}` | Always. |

Each feature is an object of five fields:

| Field | What it holds |
|---|---|
| `feature` | The name a `uses` line writes; the core is never named there. |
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

`GET /language/{feature}/{version}` gives the document of a feature: its blocks, slots and words, and the codes each
word can give, in the form `docs/language/feature.schema.json` describes. They are the documents
`docs/language/*-1.json` and those each plug-in keeps in its `docs` folder. The server gives the version it has when
that version reads a text written for the one asked for: the same major, and the same or a later minor.

| Status | Body | When |
|---|---|---|
| `200` | the feature's document | The server has the feature in a version that reads the one asked for. |
| `404` | `{"features": [...], "message": ...}` | It has not: the list of `GET /language`, and a message. |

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
"This server has no feature of that name in a version that reads the one asked for: the features it has are listed, each with the path of its document"
```

## Limits per host

The [host limiter](../glossary.md#host-limiter) decides how many requests go to a host at once and how far apart, and
pauses or blocks a host from its answers. Every running task shares it.
[Limits per host](limits.md) explains it, and [Limits](../language/api.md#limits) has its words. These
endpoints show what it holds and end a block. An answer holds host names and numbers only, never a URL, a header or a
body.

### Read the limits

`GET /limits` lists each host the limiter holds a gate for, and each host the
[store of host state](../glossary.md#store-of-host-state) keeps. `GET /limits/{host}` gives one host. Neither takes a
query parameter or a body. A host stays in the list after its tasks have ended, until its gate is dropped.

| Status | Body | When |
|---|---|---|
| `200` | `{"hosts": [...]}`, or one host | Always for the list; for one host when the limiter or its store holds it. |
| `404` | `{"message": ...}` | The limiter and its store hold nothing for the host. |

While the slow copy runs, the limiter holds `api.example.com`. Its `spacingMillis` is at least the 30 seconds that
`at most 2 per minute` sets, since the limiter never passes a cap:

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
Content-Length: 64

{
  "message" : "The host limiter holds nothing for that host"
}
```

The fields of a host:

| Field | What it holds |
|---|---|
| `host` | The host's name. |
| `limit` | The most requests at once the limiter lets go to the host now. |
| `inFlight` | The requests in flight. |
| `waiting` | The requests waiting for a place or a time to start. |
| `spacingMillis` | The time between two starts, in milliseconds. |
| `pauseMillis` | How long the host is still paused after a `429` or `503` with `Retry-After`; 0 when it is not. |
| `block` | The [block](../glossary.md#block) in force, or `null`: `why`, `endsInMillis` and `count`. |
| `tasks` | The running tasks that use the host. |
| `tasksEnded` | Those of them whose work on the host its blocks ended. |
| `ceiling` | The most requests at once a block left, until it rises again, or `null`. |
| `stored` | `true` when the host is only in the store: no gate, nothing in flight, no task. |
| `budgets` | The [budgets](../language/api.md#budgets-and-costs) the running tasks declare of the host. |

`block.why` is `BLOCKED` (a challenge or a stub page) or `REFUSED`. `block.count` is which block of the host this is.
`tasksEnded` counts against `data.collector.limits.blocks-per-run`, and `ceiling` rises after
`data.collector.limits.forget`.

The fields of a budget:

| Field | What it holds |
|---|---|
| `window` | The budget's window, such as `1h`. |
| `fixed` | Whether the window is fixed. |
| `units` | The units of the window. |
| `spent` | The units that count in the window now. |
| `left` | The units less what was spent and what the requests in flight hold back. |
| `renewsInMillis` | How long until units of it come free next, or `null`. |
| `sourceLeft` | What the source last said is left, less what was spent since, or `null`. |
| `heldForMillis` | How long a `Retry-After` still holds it, or `null`. |
| `allotment` | This instance's part, when the store is shared; else `null`. |
| `store` | What the shared store keeps of the window; else `null`. |

#### A budget on a shared store

When servers share a store of host state, they share each host's requests at once and its budgets. Each instance
then spends a budget only from its [allotment](../glossary.md#allotment).
[Why an instance waits for units](limits.md#why-an-instance-waits-for-units) tells how to read these fields when an
instance waits. The fields of a host that tell the sharing:

| Field | What it holds |
|---|---|
| `share` | This instance's share of the requests at once, `0` while it holds no part, or `null` when it holds the whole. |
| `instances` | The instances that hold a lease on the host, this one included; 0 for a host only stored. |
| `fallback` | `true` when this instance could not renew its lease and holds one request at once. |
| `shared` | `true` when the store of host state is shared by instances of dc. |
| `egress` | This instance's `data.collector.limits.egress` when the store is shared and it sets one, else `null`. |
| `storeRead` | Whether each budget's `store` was read for the host; `null` when nothing was to be read. |

A budget's `left` does not subtract the allotments, so it can be above `allotment.left`, the units this instance may
start on. The fields of `allotment`, from this instance's memory:

| Field | What it holds |
|---|---|
| `granted` | The units the last renewal granted this instance, `0` before the first. |
| `spent` | The units spent of them since, the requests in flight included. |
| `left` | The units a request may still start on; `0` when spent or once the lease ended. |
| `renewedAgoMillis` | How long ago the last renewal was, or `null` before the first. |
| `expiresInMillis` | How long until they end unless renewed, `0` once ended, or `null` before the first renewal. |

The fields of `store`, read with one read of the host's units, which renews, grants and counts nothing:

| Field | What it holds |
|---|---|
| `counted` | The units every instance spent that count in the window now, before the allotments. |
| `ended` | The units of allotments whose lease ended, which the next renewal counts as spent. |
| `others` | The live allotments of the other instances. |
| `othersGranted` | The units those allotments hold together. |
| `unallotted` | `units` less `counted`, `ended` and every live allotment, never below 0. A renewal grants from it only up to two lease periods of the budget's rate for all servers together. |

A store that cannot be read gives `"storeRead": false`, each `store` as `null`, and the `allotment` this instance
still holds. The answer is still `200`.

### End a block

`DELETE /limits/{host}` ends the block in force of a host, as its cool-down would, and the next request probes the
host at one at once. It also ends a hold of the host's budgets, which a `Retry-After` longer than
`data.collector.http.retry-after.max` sets. It ends them in memory and in the store of host state, and the server
logs it. It takes no query parameter and no body.

| Status | Body | When |
|---|---|---|
| `200` | the host, as `GET /limits/{host}` gives it | A block or a hold was in force and is ended. |
| `404` | `{"message": ...}` | The limiter and its store hold nothing for the host. |
| `409` | `{"message": ...}` | The host has no block, and no hold of its budgets, in force. |

```console
$ curl -si -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/limits/api.example.com"
HTTP/1.1 409 Conflict
Content-Type: application/json
Content-Length: 58

{
  "message" : "The host has no block or hold in force"
}
```

## Health

The health endpoints tell whether the server runs and what it does.
[Health](operations.md#health) tells how to use them in a deployment.

### The health report

`GET /health` reports the server, its tasks and its hosts. It takes no body.

| Status | Body | When |
|---|---|---|
| `200` | a JSON report | Always. |

The report's `status` is `UP` when the server runs and the content stream of every running task is up, and `DOWN`
otherwise. Its sections, in the order the server writes them:

| Section | What it holds |
|---|---|
| `application` | The server's `status`, `host` and `port`, when it started (`since`), the time `now` and its `uptime`. |
| `worker-<task-id>` | One for each running task: its status, specification, requests, retries and content stream. |
| `worker-history` | The last 25 tasks that ended, the latest first, each with its `ended` time and its `status`. |
| `modules` | Each module of the server and the libraries it runs on, with its group, artifact and version. |
| `host-limits` | The hosts, as `GET /limits` gives them, with `sharing` in place of `shared`, `egress` and `storeRead`. |
| `host-state-store` | The store of host state: its name, the hosts it keeps, its failures, and whether it is shared and reached. |

A task's `status` is `RUNNING`, or in `worker-history` `COMPLETED`, `CANCELED` or `FAILED`. A failed task has
`failure-cause`, the failure with its causes, and `thread-dump`, the JVM's threads when it failed. A task's
`request-info` gives its run's HTTP timeouts as ISO-8601 durations, `null` before its run starts.

Query parameters add sections, and `all` adds them all:

| Name | Adds |
|---|---|
| `config` | `configuration`: every key of the configuration, each value written `****`. |
| `contexts` | `contexts`: each path of the server with its methods. |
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
section `thread-pool`, whose sizes are the most items its run works on at once, though a run works on virtual
threads. The section `host-limits` gives a host's sharing in another form than `GET /limits` does.

### Liveness and readiness

`GET /health/alive` answers `200` with no body while the server answers. `GET /health/ready` answers `200` with no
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

`/ping`, and any path below it, is answered `200` with no body, whatever the method. It needs the token as every
endpoint does.

```console
$ curl -si -X POST -H "Authorization: Bearer $DC_TOKEN" "$DC/ping/any"
HTTP/1.1 200 OK
Content-Length: 0
```

## Metrics

`GET /metrics` gives every metric of the server in the Prometheus text format: dc's (`dc_*`) and those of the JVM and
the process. [Metrics](operations.md#metrics) lists them.

- **Query:** `name[]`, once or more, keeps only the metrics of those names.
- **Path:** `/metrics/-/healthy` answers the text `Exporter is Healthy.`. Any other path below `/metrics` gives the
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

Prometheus sends the token too. The stack's setup `metrics` gives it in a file
(`authorization.credentials_file` in `data-collector-server/compose/prometheus.yml`).

## Integrity check

An integrity check reads a topic from its first message to its last, and finds each
[position](../glossary.md#position) the topic holds more than once. It writes an index of the topic's positions and
message ids under `data.collector.lmdb.directory`, with a summary and a report of the duplicates, which a
[recovery](#recovery) reads. [Integrity check and recovery](operations.md#integrity-check-and-recovery) tells when to
run one. None of these endpoints takes a query parameter or a body.

The examples check `acme-orders-from`, the topic of the slow copy, after the runs of the examples above. dc wrote
each of its positions once, so the check finds no duplicate.

### Start a check

`PUT /check-integrity/{topic}` starts a check of a topic. A new check replaces the topic's earlier index. A check reads
until the topic's last message, or until no message comes for `data.collector.integrity-check.timeout` (`PT15S` by
default).

| Status | Body | When |
|---|---|---|
| `201` | none | The check starts. |
| `400` | none | The name is not a topic name. |
| `409` | none | A check of the topic runs, or a recovery or a task holds the topic. |

```console
$ curl -si -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-orders-from"
HTTP/1.1 201 Created
Content-Length: 0
```

Not finished: the check and the server's files of a topic read a topic through one reader. A check of the topic the
server writes as files counts no position, ends after `data.collector.integrity-check.timeout`, and stops the files
until the server restarts.

### List the checks

`GET /check-integrity` lists the checks: those that run and those whose index is on disk.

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

`GET /check-integrity/{topic}` gives the summary of the topic's check.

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

| Field | What it holds |
|---|---|
| `topic` | The topic. |
| `status` | `RUNNING`, `CLOSED`, or `FAILED` when the check ended before it indexed the topic's last message or could not write its report: its counts are of what it indexed, and the topic can be checked again. |
| `started` | When the check started. |
| `ended` | When it ended. |
| `since` | The time it ran, to its end or to now. |
| `firstPosition` | The first position of the topic. |
| `lastPosition` | The last position of the topic. |
| `currentPosition` | The position the check has reached. |
| `checkedPositions` | The messages checked. |
| `averageCheckedPositionsPerSecond` | How many a second, over the time it ran. |
| `duplicatePositions` | The messages whose position the topic holds more than once. |
| `affectedPositions` | The positions the topic holds more than once. |

A field without a value is left out.

Not finished: while a check runs, its summary gives `ended` as `1970-01-01T00:00:00Z`, and `GET /check-integrity`
lists its topic twice, once `RUNNING` and once `CLOSED`. A `GET` whose path ends in `full` is read as the full summary,
so the summary of a topic whose name ends in `full`, such as `carefull`, cannot be read.

### Read the duplicates

`GET /check-integrity/{topic}/full` gives the summary and `duplicates`: for each position held more than once, the ids
of its messages.

| Status | Body | When |
|---|---|---|
| `200` | the full summary | The topic's check has ended. |
| `400` | none | The topic has no check, or the name is not a topic name. |
| `500` | none | The check still runs, or its summary is not on disk. |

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

Not finished: the full summary is sent as the file it is written to, so its JSON is not indented as the other answers
are.

### Stop a check

`DELETE /check-integrity/{topic}` asks the running check of a topic to stop.

| Status | Body | When |
|---|---|---|
| `200` | none | The check is asked to stop. |
| `400` | none | No check of the topic runs, or the name is not a topic name. |

## Recovery

A recovery copies a topic that holds a position more than once to a new topic, up to the first duplicate. It reads the
index of an [integrity check](#integrity-check) of the source topic, which must have found a duplicate. It copies the
messages in their order and stops after the oldest message whose position the topic holds again later. Then it reads
the target topic from its last message and lists what it finds in a tail report beside the index. The target topic is
written through the content store that `data.collector.content.store` names, as a task writes.

### Start a recovery

`PUT /recovery/{topic}?toTopic={target}` starts the recovery of `{topic}` to the topic `{target}`. It takes no body.

| Status | Body | When |
|---|---|---|
| `201` | none | The recovery starts. |
| `400` | none | `toTopic` is missing, a name is not a topic name, or `toTopic` is the topic itself. |
| `409` | none | A recovery of the topic runs, a check, a task or another recovery holds one of the two topics, or the target topic holds messages: a recovery copies to a new topic, so run one that was stopped again to another target. |

```console
$ curl -si -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/recovery/acme-orders-from?toTopic=acme-orders-copy"
HTTP/1.1 201 Created
Content-Length: 0
```

### Read a recovery's summary

`GET /recovery/{topic}` gives the summary of the topic's recovery.

| Status | Body | When |
|---|---|---|
| `200` | the summary | The topic has a recovery since the server started. |
| `400` | none | It has none, or the name is not a topic name. |

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/recovery/acme-orders-from"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 651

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
  "postCheckFromTimestamp" : "1970-01-01T00:00:00Z",
  "postCheckStartPosition" : null,
  "postCheckLastPosition" : null,
  "postCheckCheckedPositions" : 0
}
```

The fields of the summary that tell its state and its topics:

| Field | What it holds |
|---|---|
| `status` | `RUNNING`, `COMPLETED` or `FAILED`; a topic with no index, or no duplicate in it, fails. |
| `started` | When it started. |
| `ended` | When it ended. |
| `since` | The time from its start to now. |
| `startPosition` | The lowest position of the index. |
| `currentPosition` | The position of the last message copied. |
| `lastPosition` | The position of the message the copy stops after. |
| `indexDatabasePath` | Where the index it reads is. |
| `sourceTopic` | The topic copied from. |
| `targetTopic` | The topic copied to. |

The fields that count the copy and tell the tail check:

| Field | What it holds |
|---|---|
| `bufferedPositions` | The messages read and not yet written. |
| `copiedPositions` | The messages written. |
| `averageCopiedPositionsPerSecond` | How many a second since the start. |
| `postCheckFromTimestamp` | The time the tail check read the target topic from. |
| `postCheckStartPosition` | The first position the tail check found. |
| `postCheckLastPosition` | The last position it found. |
| `postCheckCheckedPositions` | How many messages it found. |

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

`DELETE /recovery/{topic}` asks the running recovery of a topic to stop.

| Status | Body | When |
|---|---|---|
| `200` | none | The recovery is asked to stop. |
| `400` | none | The name is not a topic name. |
| `404` | none | No recovery of the topic runs. |
