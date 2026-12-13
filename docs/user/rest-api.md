---
title: "The REST API"
description: "Every endpoint of the server: its method, parameters, body, answers and status codes."
order: 8
section: Reference
---

# The REST API

This document is the reference for the REST API of the Data Collector (dc) server: every address the server answers,
its method and query parameters, the body of each request, the status codes and what each answer holds. It is for
people who run the server and call it over HTTP: to start and stop [tasks](../glossary.md#task), to check and try a
[specification](../glossary.md#specification) before it runs, to read the features of the language, to see and clear
what the [host limiter](../glossary.md#host-limiter) holds, and to check and repair a [topic](../glossary.md#topic).
The ideas behind the API are explained in [Concepts](concepts.md), and [Getting started](getting-started.md) shows how
to start the server.

## About the examples

Every request in this document was run against the server image built from this repository, started as
[Operations](operations.md#starting) starts it: the bearer token read from a file in a mounted directory, and the
content store `rawdata` on its filesystem provider, as the stack of the repository sets it
(`data-collector-server/compose.yaml`). A section that needs another start says so. Most specifications of the
examples are those of the Brreg collector (`collectors/brreg/specs`), and the tasks read Enhetsregisteret, the public
register of Norwegian businesses at `data.brreg.no`.

In the examples `$DC` is the address of the server and `$AUTH` is the header that carries the server's token. With the
port and the token file of that start:

```sh
DC=http://localhost:9990
AUTH="Authorization: Bearer $(cat secrets/bearer-token)"
```

An answer is shown as the server sent it: the status line, the headers, an empty line and the body. The headers
`Connection`, `Content-Length` and `Date` are left out. The server writes its JSON indented; here it is shown indented
with two spaces, with the fields in the order the server sent them. A text too long for a line is cut, and `...`
marks the cut. Ids of tasks and messages, times and counts differ from run to run. Where an answer names the version
of dc, it is written `<version>` here.

## Addresses

The server answers HTTP on one port, `data.collector.server.port` (9990 in the image), on the address
`data.collector.server.host` (see [Configuration](configuration.md)). It has no prefix, so each address starts at the
root.

| Method | Address | What it does |
|---|---|---|
| `PUT` | `/tasks` | Starts a task from a specification. See [Start a task](#start-a-task). |
| `GET` | `/tasks` | Lists the running tasks. See [List the running tasks](#list-the-running-tasks). |
| `DELETE` | `/tasks/{task-id}` | Stops a running task. See [Stop a task](#stop-a-task). |
| `POST` | `/specifications/validate` | Checks a specification without running it. See [Check a specification](#check-a-specification). |
| `POST` | `/specifications/dry-run?function={id}` | Tries one function of a specification against a saved response. See [Try one page](#try-one-page). |
| `GET` | `/language` | Lists the features of the language the server has. See [The language](#the-language). |
| `GET` | `/language/{feature}/{version}` | The document of one feature, for tools. See [The language](#the-language). |
| `GET` | `/limits` | Each host the host limiter holds, with its state. See [Limits per host](#limits-per-host). |
| `GET` | `/limits/{host}` | The state of one host. See [Limits per host](#limits-per-host). |
| `DELETE` | `/limits/{host}` | Ends the block, and a hold of the budgets, in force of a host. See [End a block](#end-a-block). |
| `GET` | `/health`, `/health/alive`, `/health/ready` | Health. See [Health](#health). |
| any | `/ping` | Answers 200. See [Ping](#ping). |
| `GET` | `/metrics`, `/metrics/-/healthy` | Metrics in the Prometheus text format. See [Metrics](#metrics). |
| `PUT`, `GET`, `DELETE` | `/check-integrity`, `/check-integrity/{topic}`, `/check-integrity/{topic}/full` | The integrity check of a topic. See [Integrity check](#integrity-check). |
| `PUT`, `GET`, `DELETE` | `/recovery`, `/recovery/{topic}` | The recovery of a topic. See [Recovery](#recovery). |

The rules for an address:

- The first segment of the path chooses the endpoint, letter by letter. A first segment that no endpoint has is
  answered 404 with no body, and so is `/`.
- A method that an endpoint does not take, or a path below it that it does not know, is answered 400 with no body.
  `POST /tasks`, `HEAD /tasks`, `GET /specifications/validate` and `GET /limits/a/b` are examples.
- `{topic}` is a topic name: a letter or a digit, then letters, digits, `_`, `.` and `-`, at most 100 characters in
  all. A path that names anything else is answered 400.

```console
$ curl -i -H "$AUTH" $DC/nosuch
HTTP/1.1 404 Not Found

$ curl -i -H "$AUTH" -X POST $DC/tasks
HTTP/1.1 400 Bad Request

```

The dump of a topic to files has no address. It is turned on in the configuration, as
[Configuration](configuration.md#the-servers-databases-the-integrity-check-recovery-and-the-dump) tells.

## Authentication

Every address of the server requires authentication, `/ping` and the health addresses too. A request is let through
when its `Authorization` header is `Bearer` and the server's token. Any other request is answered 401, with a
challenge and no body:

```console
$ curl -i $DC/ping
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"

$ curl -i -H "Authorization: Bearer wrong" $DC/tasks
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"

$ curl -i -H "$AUTH" $DC/ping
HTTP/1.1 200 OK

```

The word `Bearer` may be written in any case, and spaces around the token are ignored. The token is a
[secret](../glossary.md#secret). The server reads it at start with the secrets client, from the secret that
`data.collector.server.authentication.bearer.secret` names, and does not start without one, or with one shorter than
32 bytes. One line break at the end of the file that holds it is left out. How the token is made, stored and named is
told in [Security](security.md).

## CORS

CORS is off by default. The server then sends no CORS header, and a browser on another origin cannot read its
answers. It is turned on by `data.collector.server.cors.allow.origin`, a comma-separated list of regular expressions,
each matched against the whole `Origin` header of a request. The other keys of CORS
(`data.collector.server.cors.allow.methods`, `data.collector.server.cors.allow.headers`,
`data.collector.server.cors.allow.credentials` and `data.collector.server.cors.allow.max-age`) are in
[Configuration](configuration.md).

With CORS on:

- A preflight, an `OPTIONS` request with an allowed `Origin`, an allowed `Access-Control-Request-Method` and only
  allowed `Access-Control-Request-Headers`, is answered 204 without authentication. A browser sends no
  `Authorization` header in a preflight.
- Any other request with an allowed `Origin` gets the CORS headers in its answer, and needs authentication as every
  request does.
- A request whose `Origin` is not allowed gets no CORS header. A preflight from such an origin, or for a method or a
  header that is not allowed, is a request like any other, and is answered 401.

These requests ran on a server started with `data.collector.server.cors.allow.origin=https://console\.example\.org`:

```console
$ curl -i -X OPTIONS $DC/tasks -H 'Origin: https://console.example.org' \
    -H 'Access-Control-Request-Method: PUT' -H 'Access-Control-Request-Headers: authorization, content-type'
HTTP/1.1 204 No Content
Access-Control-Allow-Origin: https://console.example.org
Vary: Origin
Access-Control-Allow-Headers: Authorization,Content-Type
Access-Control-Max-Age: 900
Access-Control-Allow-Methods: HEAD,PUT,GET,DELETE,POST

$ curl -i -X OPTIONS $DC/tasks -H 'Origin: https://other.example.org' -H 'Access-Control-Request-Method: PUT'
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"

```

```console
$ curl -i -H "$AUTH" -H 'Origin: https://console.example.org' $DC/tasks
```

```http
HTTP/1.1 200 OK
Access-Control-Allow-Origin: https://console.example.org
Vary: Origin
Access-Control-Expose-Headers: Authorization,Content-Type
Content-Type: application/json

[]
```

The order of the names in `Access-Control-Allow-Headers` and `Access-Control-Allow-Methods` may differ from start to
start.

## Errors

The server answers an error in one of three ways:

- A status and no body: an address no endpoint has (404), a method or path an endpoint does not take (400), a
  request that is not authenticated (401), and the answers this document lists as having no body.
- A status and `{"message": "..."}`, `application/json`: a query parameter or a body that the endpoint cannot read,
  a task whose parameters give no topic, and the answers of `/limits` and `/language` that find nothing or nothing to
  end. The message names what is wrong by its name, never by the value that was sent.
- A status and `{"diagnostics": [...]}`, `application/json`: a specification that `PUT /tasks` or the dry run refuses.
  Each diagnostic is an object, described in [The diagnostic object](#the-diagnostic-object).

The body of `PUT /tasks`, `POST /specifications/validate` and `POST /specifications/dry-run` is at most
`data.collector.server.max-body-bytes`, 16 MiB by default. A larger body is not read. The answer is 413, the server
closes the connection, and the message is written on one line:

```http
HTTP/1.1 413 Request Entity Too Large
Connection: close
Content-Type: application/json

{"message":"The body is larger than the server reads for a specification"}
```

A failure of the server itself is answered 500 with no body, and logged.

## Tasks

A task is one run of a specification. The server runs each task on a thread of its own, and a task writes to one
topic, which no other running task may write to or read. The topic is the one the specification's `topic` names,
filled in with the values of its parameters, so the same specification can run as two tasks for two topics at once.
A running task holds its topic and its page topic, `<topic>-pages`, where its [page marks](../glossary.md#page-mark)
are kept.

### Start a task

`PUT /tasks`. The body is the text of a specification, in the specification language (see
[The specification language](../language/README.md)). The server reads the body as UTF-8, whatever its
`Content-Type` says; `text/plain; charset=utf-8` is a good one to send.

The query parameters are of two kinds. Four names are the [settings of the task](../glossary.md#task-settings):

| Query parameter | Takes | Meaning | Default |
|---|---|---|---|
| `limit` | a whole number from 1 | The [entry limit](../glossary.md#entry-limit). The run counts one for each page and one for each entry, and ends the stream once the count reaches the limit. The page it ends in is not kept, so a later run writes the rest of it. A walk of a [connector](connectors.md) ends at the limit without ending its pass. | `data.collector.task.limit`, or no limit |
| `read-ahead` | a whole number from 0 | A feed asks for its next page while fewer positions than this are counted and not yet written, so that pages are fetched while items run. 0 asks for the next page once a page is complete. | `data.collector.task.read-ahead`, or 0 |
| `debug` | `true` or `false` | Whether the run logs each response it fetches, at `INFO`: its status and URL, the values of the run with secret ones masked, and the body ([what reaches a log](security.md#what-never-reaches-a-log-or-an-answer)). | `data.collector.task.debug`, or `false` |
| `previous` | a topic name | Of a crawl only: the topic of an earlier crawl of the same specification, which this run compares with. The run is a [recrawl](../glossary.md#recrawl). See [Crawling](crawling.md). | none |

Every other name gives the value of a parameter of the specification, as text. The check reads the value as the type
of the parameter's default, and refuses a name the specification has no parameter of. A specification cannot have a
parameter with the name of a setting. Each query parameter is given once.

The server checks the specification before it starts anything, as
[Check a specification](#check-a-specification) does, with the values given for its parameters. Then it fills in the
topic and checks that no running task holds it. Then it resolves what the specification names that the server must
have (a processor of a `process` step, a certificate bundle), and starts the task. A task that is refused opens no
topic and sends no request.

| Status | Body | When |
|---|---|---|
| 201 Created | none | The task is started. |
| 400 Bad Request | `{"message": ...}` | A setting has a value it does not take, a query parameter is given twice, `previous` is given for a specification that crawls nothing or names no topic or the task's own topic, a default of a parameter cannot be evaluated, or the values of the parameters give no topic name. The body is not read when a setting is wrong. |
| 400 Bad Request | `{"diagnostics": [...]}` | The specification does not read, does not check, or names a processor (`process.unknown-processor`) or a certificate bundle (`security.unknown-bundle`) the server does not have. The diagnostics are the errors and the warnings of the check. |
| 409 Conflict | none | A running task holds the topic (it writes to it, or reads it as its `previous`), or the topic that `previous` names is held by a running task. |
| 413 Request Entity Too Large | `{"message": ...}` | The body is larger than `data.collector.server.max-body-bytes`. |

The answer 201 has no body and no `Location` header. The task's id is found with `GET /tasks`, and the run is
followed in [Health](#health). A task that is started can still fail at the start of its run, for a credential the
operator has not bound among others; how it ended is in the health section `worker-history`.

```console
$ curl -i -H "$AUTH" -X PUT "$DC/tasks?limit=4000&read-ahead=2" \
    -H 'Content-Type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
HTTP/1.1 201 Created

$ curl -i -H "$AUTH" -X PUT "$DC/tasks?limit=40" --data-binary @specs/enhetsregisteret-test-spec.dc
HTTP/1.1 409 Conflict

```

The second request names the topic of the first, `enhetsregister`, which the running task writes to.

A value of a parameter is given in the query. `enhetsregisteret-updates-spec.dc` has the parameter `since`:

```dc
specification ENHETSREGISTERET-UPDATE "Collect Enhetsregiseret Updates" {
  uses api 1, jq 1
  topic "enhetsregister-update"
  parameter since = "2021-03-11T00:00:00.000Z"
  ...
}
```

```console
$ curl -i -H "$AUTH" -X PUT "$DC/tasks?limit=3&since=2026-12-01T00:00:00.000Z" \
    --data-binary @specs/enhetsregisteret-updates-spec.dc
HTTP/1.1 201 Created

$ curl -i -H "$AUTH" -X PUT "$DC/tasks?limit=3&nosuch=1" --data-binary @specs/enhetsregisteret-updates-spec.dc
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "variable.unknown-parameter",
      "address": null,
      "field": "parameters",
      "range": null,
      "line": null,
      "column": null,
      "message": "The value nosuch is given, and the specification has no parameter of that name: it has since"
    }
  ]
}
```

Settings that are refused:

```console
$ curl -i -H "$AUTH" -X PUT "$DC/tasks?read-ahead=-1" --data-binary @specs/enhetsregisteret-updates-spec.dc
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "message": "The setting read-ahead takes a whole number from 0"
}
```

| Query | Message |
|---|---|
| `limit=0`, `limit=abc` | `The setting limit takes a whole number from 1` |
| `debug=yes` | `The setting debug takes true or false` |
| `limit=2&limit=3` | `The setting limit is given more than once` |
| `since=a&since=b` | `The parameter since is given more than once` |
| `previous=older-crawl`, with a specification of `api` | `The setting previous is a crawl's: the specification crawls nothing` |

### List the running tasks

`GET /tasks`. The answer is 200 with a JSON array of the tasks that run now, one object each:

| Field | Meaning |
|---|---|
| `task-id` | The task's id, a UUIDv7. |
| `specification-id` | The id of the specification, the name after `specification`. |
| `description` | The name of the specification, the text after its id. |

```console
$ curl -i -H "$AUTH" $DC/tasks
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

[
  {
    "task-id": "01a26d0f-dd1e-7407-bdd7-cf9ae2995198",
    "specification-id": "Enhetsregisteret",
    "description": "Collect enhetsregiseret"
  }
]
```

A task that has ended is not listed. The last runs, with how each ended, are in the health section `worker-history`
(see [Health](#health)).

### Stop a task

`DELETE /tasks/{task-id}`. The server asks the task to stop and answers at once; the task ends its work and closes its
topic after the answer. A stopped task is listed in `worker-history` with the status `CANCELED`.

| Status | When |
|---|---|
| 200 OK | The task was running and is asked to stop. |
| 400 Bad Request | No running task has the id: it has ended, or it never ran. Also a path with more segments. |

No answer has a body.

```console
$ curl -i -H "$AUTH" -X DELETE $DC/tasks/01a26d16-b807-7ede-9543-06a15d421dfc
HTTP/1.1 200 OK

$ curl -i -H "$AUTH" -X DELETE $DC/tasks/01a26d16-b807-7ede-9543-06a15d421dfc
HTTP/1.1 400 Bad Request

```

Not finished: an id that is not a UUID (`DELETE /tasks/abc`) is answered 500 with no body, and the server logs the
failure with its stack trace. It should be 400. A plain stop is also logged at `ERROR`, with the stack trace of the
stop.

## Specifications

The two endpoints under `/specifications` work on a specification without running it. Neither starts a task, opens a
topic or sends a request to a source, and neither logs the body or the text of the specification.

### Check a specification

`POST /specifications/validate`. The body is the text of a specification, read as UTF-8, as `PUT /tasks` reads it. The
query parameters are those of `PUT /tasks`: a setting with a value it does not take, or a name given twice, is answered
400 with a message, and every name that is not a setting is a value of a parameter of the specification, checked as a
task checks it. A setting that is read changes nothing in the check.

The check runs in three steps, each only when the one before found no error:

1. A text that is empty, or holds only white space, is one error, `specification.empty`.
2. The text is read. Its mistakes of syntax (`syntax.*`) and of what a specification cannot hold (`model.*`) are the
   diagnostics.
3. The specification is checked: whether its parts fit together, the limits of dc, the queries and texts, the
   parameters and the values given for them, the features of its `uses` line, and the words of a connector. Each
   diagnostic gets its place in the text where one is known.

The check is the one `PUT /tasks` runs. It does not resolve what only a running server has. A processor of a
`process` step or a certificate bundle that the server does not have is found by `PUT /tasks`, not here, and so is a
topic that a running task holds.

Not finished: the check passes a text whose topic, source URL or query binding reads a secret, which `PUT /tasks` or
the run then refuses ([Secrets in a specification](security.md#secrets-in-a-specification)).

The answer is 200 whenever the body was read, also for a text that does not read. It is a JSON object of two fields:

| Field | Meaning |
|---|---|
| `valid` | `true` when no diagnostic is an error. A specification with warnings only is valid. |
| `diagnostics` | Every error and warning, in the order they were found. See [The diagnostic object](#the-diagnostic-object). |

```console
$ curl -i -H "$AUTH" -X POST $DC/specifications/validate \
    -H 'Content-Type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": true,
  "diagnostics": []
}
```

This specification has a `store` step outside any `items`, which is an error, and a function that nothing calls,
which is a warning:

```dc
specification Unreached "A function no one calls" {
  uses api 1, jq 1
  topic "unreached"

  source "https://data.brreg.no/enhetsregisteret/api"

  get first "/enheter/974760673" {
    store enhet
  }

  get second "/enheter/923609016" {
    store enhet
  }
}
```

```console
$ curl -i -H "$AUTH" -X POST $DC/specifications/validate --data-binary @unreached.dc
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "check.store-outside-items",
      "address": "first#0",
      "field": null,
      "range": null,
      "line": 8,
      "column": 5,
      "message": "A store step is reached outside any items step on this call path, so it has no item to store for"
    },
    {
      "severity": "WARNING",
      "code": "check.unreachable-function",
      "address": "second",
      "field": null,
      "range": null,
      "line": 11,
      "column": 3,
      "message": "No call path from the start function first reaches the function second, so it never runs"
    }
  ]
}
```

A text that does not read gives the mistakes of its syntax, each with its place:

```console
$ curl -i -H "$AUTH" -X POST $DC/specifications/validate --data-binary 'specification X {'
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "syntax.missing",
      "address": null,
      "field": null,
      "range": {
        "start": 0,
        "end": 13
      },
      "line": 1,
      "column": 1,
      "message": "the specification has no 'topic' and function (get, post, put, delete, feed, crawl, journey, ..."
    },
    {
      "severity": "ERROR",
      "code": "syntax.expected",
      "address": null,
      "field": null,
      "range": {
        "start": 16,
        "end": 17
      },
      "line": 1,
      "column": 17,
      "message": "expected the name of the specification (a string) after its id, found '{'"
    },
    {
      "severity": "ERROR",
      "code": "syntax.unclosed-block",
      "address": null,
      "field": null,
      "range": {
        "start": 17,
        "end": 17
      },
      "line": 1,
      "column": 18,
      "message": "expected '}' to close the specification opened at 1:17, found the end of the file"
    }
  ]
}
```

The list of functions in the first message names the connectors the server has, such as `sharepoint`.

The image can also check specification files without a server, with the same check; see
[Operations](operations.md#checking-a-specification-file).

### The diagnostic object

A [diagnostic](../glossary.md#diagnostic) is one finding of the check. `POST /specifications/validate`, a refused
`PUT /tasks` and the dry run give them as JSON objects with these fields, always all of them, in this order:

| Field | Meaning |
|---|---|
| `severity` | `ERROR`: the specification does not run. `WARNING`: it runs, but probably not as its author meant. |
| `code` | A short, stable name of the kind of finding, such as `check.unreachable-function`. The part before the first `.` tells which step found it: `specification` (an empty text), `syntax`, `model`, `spec` (the `uses` line), `check`, `auth`, `limits`, `lower`, `variable`, `query`, `signer`, `crawl`, `journey`, `fetch`, `connector` and others, and a connector's own name for the problems it finds itself. The codes of each word of the language are listed in its document under [The specification language](../language/README.md). |
| `address` | Where in the specification it is, by the names of its functions and the places of its steps (`enheter#0:split` is the split of the first step of `enheter`), or `null` when the finding is about the whole specification or the text. |
| `field` | The part of the step, or of the specification, that the finding is about, such as `text` or `parameters`, or `null`. |
| `range` | `start` and `end`, offsets counted from 0: inside the field's text when the diagnostic has a field (the place in a query that does not compile), or in the body when it has none (a mistake of syntax). `null` when the finding is about the whole field. |
| `line`, `column` | Where in the text it is, each counted from 1, or `null` when that is not known. |
| `message` | What is wrong, for people. A message never shows a value of the run, a setting or a secret. The one text of the specification it may show is a query that does not compile, in whole. |

A query that does not compile:

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "query.syntax",
      "address": "enheter#0:split",
      "field": "text",
      "range": {
        "start": 19,
        "end": 19
      },
      "line": 9,
      "column": 14,
      "message": "The jq query \"._embedded.enheter[\" does not compile: Encountered \"<EOF>\" at line 1, column 19."
    }
  ]
}
```

This is the answer of `PUT /tasks` to a specification whose `items jq '._embedded.enheter['` lacks its `]`. Its `line`
and `column` are where the query is in the text; its `range` is the place in the query.

### Try one page

`POST /specifications/dry-run?function={id}` runs one [function](../glossary.md#function) of a specification against
a response saved from its source: the [dry run](../glossary.md#dry-run). The function's request is made and answered
with the saved response, and the function's steps run on it, the steps a run runs. Nothing is sent and nothing is
stored. The answer tells what a run would do with that response: the request it would send, what each item would
store, the calls it would make, the next page, and the limits that would hold for the host.

The query parameter `function` is the id of a request function, a feed or a crawl of the specification, given once.
Other query parameters are ignored.

The body is one JSON object:

| Field | Required | Meaning |
|---|---|---|
| `specification` | yes | The text of the specification, as a JSON string. |
| `response` | yes | The saved response, an object. `status` is a whole number from 100 to 599, 200 when it is left out. `headers` is an object of header names, each with a text or a list of texts. The body is `body`, a text sent as UTF-8, or `bodyBase64`, its bytes in base64, for a body that is not text (a gzip file); or neither, for an empty body. |
| `parameters` | no | The values of the specification's parameters, as a task gives them in its query. A value is a text, a whole number or a boolean, read as its text. |
| `arguments` | no | The arguments of the function tried, as a `call` gives them: the function's own parameters, and a feed's paging value under its name. A value is a text, a number, a boolean or `null`. A crawl takes `url` (a text, the entry to fetch, its start when left out) and `depth` (a whole number from 0, 0 when left out). |

A field the dry run does not read, at the top or in `response`, is refused.

The specification is checked first, as `PUT /tasks` checks it, with the values of `parameters`. A specification with an
error is answered 400 with its diagnostics, each placed in the text of `specification`. The warnings of a
specification that passes are in the answer's `diagnostics`.

A dry run differs from a run in these ways:

- No request leaves the server. The function's own request is answered once with the saved response. A `call` is
  told, with its arguments and the first request its function would send, and is not followed.
- A saved response that is a redirect a run would follow is told by the origin it leads to (`redirect`), and the
  steps do not run.
- An answer that `accept` refuses fails at once, with no second attempt.
- No login runs. A request that uses one is shown with each header of its login as `****`, and names its login.
- The entry limit does not apply, and no response is logged.
- The dry run reads none of the server's configuration but `data.collector.secret-headers` and the keys of the headers
  dc adds to a request (`data.collector.http.user-agent`, `data.collector.http.contact`,
  `data.collector.http.accept-language`). A `setting '...'` reads nothing in a dry run, and no configuration value
  can reach the answer.
- A crawl fetches its one entry, reads no `robots.txt` and no sitemap, and follows no link.

The dry run refuses, with 400 and a message:

- a function the specification does not have, and a `function` missing or given twice;
- an argument missing for a parameter of the function, or one it does not take, and a crawl's `url` that is not a
  text or `depth` that is not a whole number from 0;
- a feed whose start is a request and whose paging value the arguments do not give (a dry run has one answer, the
  page's);
- a function with a `process` step, since a processor is code that could send or store;
- a saved response whose status the `retry while` of a `get` answers by sending the request again;
- a journey, and the function of a connector;
- a default of a parameter that cannot be evaluated without a value;
- a body that is not the object above. The message names the field, never a value of the body.

Every value the answer shows under a secret name (a credential's header or name, a header that
`data.collector.secret-headers` adds, every header a login gives) is written `****`: a header of a request, an argument
of a call, the next paging value of a feed, the `page` and `next` of the kept page and a value of an item's state. In
the request's URL each secret name, each setting and each call of a function is written `****`. When that hides the
host of the URL, the host in `limits` is `****` too, and its `state` is `null`.

The answer, 200 and `application/json`, has these fields:

| Field | Meaning |
|---|---|
| `function` | The id of the function tried. |
| `request` | The function's request: `method`, `url` (filled in), `headers` (those the text gives), `auth` (the id of the login it uses, or `null`), and `defaultHeaders` (those a run would add, as the text gives none of their names: `User-Agent`, `Accept`, `Accept-Language` when the configuration names languages, and `Accept-Encoding`). `null` when the request was not made. |
| `items` | The items of the page, in its order. Each has its `position`, what it would `store` (see below) and the `calls` its steps made. |
| `calls` | The calls of steps outside the items, each with `function`, `arguments` and the `request` the called function would send first. |
| `next` | The paging value of the feed's next page, or `null` when there is none or the function is no feed. |
| `endOfStream` | `true` when the page found no items, which ends the stream. |
| `ends` | Whether the feed ends at this page (its next value is `null`, or its `stop when` holds); `null` when the function is no feed, or the page ended the stream or failed. |
| `keptPage` | The [page mark](../glossary.md#page-mark) the page would be kept with in the topic's page topic (its kind, key and fields, without the state), or `null`. |
| `failure` | What ended the steps, with the messages of its causes, or `null`. What the steps did before it is in the other fields. |
| `redirect` | The origin the saved response redirects to, which a run would follow, or `null`. |
| `crawl` | What a crawl would do with its entry, or `null` when the function is no crawl. See below. |
| `limits` | The limits that would hold for the host of the request now, or `null` when the request was not made. See below. |
| `diagnostics` | The warnings of the check. |

Each element of an item's `stored` is one content the item would store:

| Field | Meaning |
|---|---|
| `key` | The content key, the name the `store` step gives. |
| `resourceType` | `entry` for the item itself, `document` for a document fetched under the item, `record` for a record dc writes of its own (a crawl's record of its entry). |
| `contentType` | The content type the manifest would hold: the response's, or `application/octet-stream`; `null` for a record. |
| `size`, `sha256` | The size of the content in bytes, and its SHA-256 in hex. |
| `text` | The content as text, when it is UTF-8 and at most 4096 bytes, else `null`. |
| `state` | The values stored with an entry; empty for a document. |

`limits` has these fields, in this order:

| Field | Meaning |
|---|---|
| `host` | The host of the request, or `****`. |
| `atOnce` | The most requests in flight at once: the strictest cap of the text and of the tasks that run on the host now, and never more than the places of those tasks and of a run of this specification together. |
| `spacingMillis` | The least time between two starts, or `null` for none. |
| `start` | The limit at once a new gate of the host starts at, or `null` when the limiter holds the host already: its limit is then in `state`. |
| `busyWhen`, `blockedWhen` | The statuses the text says are busy or a block, besides 429 and 503. |
| `blockedUnderBytes` | The size under which a 2xx answer is a block page, or `null`. |
| `cost` | The units of the host's [budgets](../language/api.md#budgets-and-costs) the request would spend before it is sent (its `cost` line's, else 1), or `null` when the text gives the host no budget. |
| `state` | What the host limiter holds for the host now, in the form of [Limits per host](#limits-per-host), or `null`. |

Since the dry run reads none of the server's configuration, the places of a run of this specification are the default
number, the processors plus two, and not the server's `data.collector.worker.threads`.

The first page of the feed `enheter` of `enhetsregisteret-test-spec.dc`, with a saved response of two companies. The
body, `dry.json`:

```json
{
  "specification": "specification Enhetsregisteret \"Collect enhetsregiseret\" {\n  uses api 1, jq 1\n  ...",
  "response": {
    "status": 200,
    "headers": {
      "Content-Type": "application/json"
    },
    "body": "{\"_embedded\":{\"enheter\":[{\"organisasjonsnummer\":\"974760673\",\"navn\":\"REGISTERENHETEN I ..."
  },
  "arguments": {
    "page": 0
  }
}
```

This dry run ran while a task read the same host, so the limiter held a gate for it:

```console
$ curl -i -H "$AUTH" -X POST "$DC/specifications/dry-run?function=enheter" \
    -H 'Content-Type: application/json' --data-binary @dry.json
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "function": "enheter",
  "request": {
    "method": "GET",
    "url": "https://data.brreg.no/enhetsregisteret/api/enheter/?page=0&size=20",
    "headers": {
      "accept": [
        "application/json"
      ]
    },
    "auth": null,
    "defaultHeaders": {
      "User-Agent": "data-collector/<version>",
      "Accept-Encoding": "gzip, deflate"
    }
  },
  "items": [
    {
      "position": "974760673",
      "stored": [
        {
          "key": "enhet",
          "resourceType": "entry",
          "contentType": "application/json",
          "size": 76,
          "sha256": "fa02504014e56506b4ef08b829edb1bcb6449fbf3ff17db69690cc52bbee2ab0",
          "text": "{\"organisasjonsnummer\":\"974760673\",\"navn\":\"REGISTERENHETEN I BRØNNØYSUND\"}",
          "state": {}
        }
      ],
      "calls": []
    },
    {
      "position": "923609016",
      "stored": [
        ...
      ],
      "calls": []
    }
  ],
  "calls": [],
  "next": 1,
  "endOfStream": false,
  "ends": false,
  "keptPage": "{\"kind\":\"page\",\"key\":\"bc4b81da6435407d\",\"function\":\"enheter\",...",
  "failure": null,
  "redirect": null,
  "crawl": null,
  "limits": {
    "host": "data.brreg.no",
    "atOnce": 52,
    "spacingMillis": null,
    "start": null,
    "busyWhen": [],
    "blockedWhen": [],
    "blockedUnderBytes": null,
    "cost": null,
    "state": {
      "host": "data.brreg.no",
      "limit": 23,
      "inFlight": 1,
      ...
      "budgets": []
    }
  },
  "diagnostics": []
}
```

The text sets `accept`, so `defaultHeaders` has no `Accept`. The text sets no cap, so `atOnce` is the places of the
running task and of the dry run's own run together, 26 each on this machine. The same body with `"status": 503` gives
no items, `ends` as `null`, and a `failure` whose last cause names the status `[503] Service Unavailable`.

A text with a budget gives the cost of the request. With `budget 600 per 1m` and `cost 5 for get "/v1/search/**"` in
the `limits` of its source, a dry run of `get search "/v1/search/items"` gives:

```json
{
  "host": "api.example.org",
  "atOnce": 26,
  "spacingMillis": null,
  "start": 26,
  "busyWhen": [],
  "blockedWhen": [],
  "blockedUnderBytes": null,
  "cost": 5,
  "state": null
}
```

For a crawl, `crawl` has the entry's canonical `url` and its `depth`; its `outcome` (`stored`, `not-kept`, `noindex`,
`gone`, `refused`, `failed`, `too-large` or `redirect`); the `status` of the saved response; the `kind` of its
document; the `code` of a redirect not followed or a body refused; `noindex` and `nofollow`, whether the page says
so; `overridden`, whether the override lifted one of them on a host the operator lists; `links`, how many links the
page has, or `null` when they were not read; `listed`, the first 4096 links, each with its `fate` (`followed`, `seen`,
`out-of-scope`, `excepted`, `too-deep`, `nofollow`, `cut` or `not-a-url`, never `disallowed` in a dry run); and
`robots`, a text that says `robots.txt` is not read. The meaning of each outcome and fate is in
[Crawling](crawling.md). The entry of `site-crawl-spec.dc` (in `data-collector-core/src/test/specs`), a page with four
links, in `crawl.json`:

```console
$ curl -i -H "$AUTH" -X POST "$DC/specifications/dry-run?function=site" --data-binary @crawl.json
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "function": "site",
  "request": {
    "method": "GET",
    "url": "https://www.example.test/",
    "headers": {},
    "auth": null,
    "defaultHeaders": {
      "User-Agent": "data-collector/<version>",
      "Accept": "text/html, application/xhtml+xml;q=0.9, */*;q=0.8",
      "Accept-Encoding": "gzip, deflate"
    }
  },
  "items": [
    {
      "position": "bef177118cde10f3fec42d095898e10d",
      "stored": [
        {
          "key": "crawl",
          "resourceType": "record",
          "contentType": null,
          "size": 392,
          "sha256": "583c75a82a286983b6b5f788ae7e3e79e0150c3bc664894a9faf5f8ed0c9f211",
          "text": "{\"rule\":1,\"url\":\"https://www.example.test/\",\"found\":\"start\",\"depth\":0,...",
          "state": {}
        },
        {
          "key": "document",
          "resourceType": "document",
          "contentType": "text/html; charset=utf-8",
          "size": 237,
          "sha256": "f26793c3f088bc2ed404ee032838587e7ee9087313d16aae1e352de7993256f5",
          "text": "<html><head><title>Home</title></head><body><main><a href=\"/about\">About</a> ...",
          "state": {}
        }
      ],
      "calls": []
    }
  ],
  "calls": [],
  "next": null,
  "endOfStream": false,
  "ends": null,
  "keptPage": null,
  "failure": null,
  "redirect": null,
  "crawl": {
    "url": "https://www.example.test/",
    "depth": 0,
    "outcome": "stored",
    "status": 200,
    "kind": "html",
    "code": null,
    "noindex": false,
    "nofollow": false,
    "overridden": false,
    "links": 4,
    "listed": [
      {
        "url": "https://www.example.test/about",
        "fate": "followed"
      },
      {
        "url": "https://www.example.test/search?q=x",
        "fate": "excepted"
      },
      {
        "url": "https://elsewhere.test/",
        "fate": "out-of-scope"
      },
      {
        "url": "https://files.example.test/report.pdf",
        "fate": "followed"
      }
    ],
    "robots": "robots.txt is not read in a dry run: a run reads it first, fetches no URL it disallows, and ..."
  },
  "limits": {
    "host": "www.example.test",
    "atOnce": 2,
    "spacingMillis": null,
    "start": 2,
    "busyWhen": [],
    "blockedWhen": [],
    "blockedUnderBytes": 1024,
    "cost": null,
    "state": null
  },
  "diagnostics": []
}
```

The `limits` are those the text writes for its source: `at most 2 at once` and `blocked when body under 1 KB`.

Requests the dry run refuses:

| Request | Answer |
|---|---|
| no `function` | 400, `Give the id of the function to try, once, as the query parameter 'function'` |
| `function=nosuch` | 400, `The specification has no function 'nosuch'` |
| `arguments` of `{"x": 1}` for the feed `enheter` | 400, `The function 'enheter' takes no parameter x: it takes page` |
| a body that is not JSON | 400, `The body is not JSON` |
| a body with a field `extra` | 400, `The dry run reads no field of that name in the body; it reads arguments, parameters, response, specification` |
| `"status": 700` | 400, `'response.status' is not a whole number from 100 to 599` |
| the function of a connector | 400, `The function 'contoso' is of a connector, which dc does not run yet: a dry run tries no connector` |
| a specification with an error | 400, `{"diagnostics": [...]}` |

Not finished: the message for a connector says dc does not run one yet. dc runs connectors as tasks
([Connectors](connectors.md)); only the dry run tries none. The `failure` of a dry run names the classes of the
failure and its causes, which mean nothing to a reader of the answer.

## The language

The specification language is a core and versioned features, and each specification names those it uses on its
`uses` line (see [The specification language](../language/README.md)). These two endpoints tell what this server
has, for tools such as an editor. Both answer `application/json`.

`GET /language` lists the features: the core, the domains (`api`, `crawl`, `journey`, `auth`), every query language,
and every provider of functions, signers, a fetcher or a connector that the server loaded, the plug-ins among them.
Each feature has its `feature` (the name a `uses` line writes; the core is never named there), its `version`, its
`kind` (`core`, `domain`, `query-language`, `functions`, `signers`, `fetcher` or `connector`), its `title` and the
address of its `document`.

```console
$ curl -i -H "$AUTH" $DC/language
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "features": [
    {
      "feature": "core",
      "version": "1",
      "kind": "core",
      "title": "The core",
      "document": "/language/core/1"
    },
    {
      "feature": "api",
      "version": "1",
      "kind": "domain",
      "title": "Collecting from an API",
      "document": "/language/api/1"
    },
    ...
    {
      "feature": "jq",
      "version": "1",
      "kind": "query-language",
      "title": "jq query",
      "document": "/language/jq/1"
    },
    ...
    {
      "feature": "sharepoint",
      "version": "1",
      "kind": "connector",
      "title": "SharePoint",
      "document": "/language/sharepoint/1"
    }
  ]
}
```

The image lists `core`, `api`, `crawl`, `journey`, `auth`, `css`, `jq`, `regex`, `xpath`, `browser` and `sharepoint`,
each in version 1. A plug-in added to `/opt/dc/plugins` adds its feature to the list.

`GET /language/{feature}/{version}` gives the document of a feature: its words, blocks and slots, and the codes of
the diagnostics each word can give, in the form that `docs/language/feature.schema.json` describes. These are the
documents `docs/language/*-1.json` of the repository, and those each plug-in keeps in its `docs` folder. The server
gives the version it has when that version reads a text written for the one asked for, which holds when the two have
the same major and the server's minor is the same or later. `/language/jq/1` on a server with `jq 1.2` gives the
`1.2` document.

```console
$ curl -i -H "$AUTH" $DC/language/jq/1
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "feature": "jq",
  "version": "1",
  "kind": "query-language",
  "title": "jq query",
  "meaning": "A jq program, as jackson-jq reads it with the function set of jq 1.6, that reads the JSON document ...",
  "blocks": [],
  "slots": [],
  "words": [
    {
      "word": "jq",
      "in": "query",
      ...
    }
  ]
}
```

A feature the server does not have, or a version it does not read (`/language/jq/2`, `/language/nosuch`), is answered
404 with the list of `GET /language` and a `message`:

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "features": [
    ...
  ],
  "message": "This server has no feature of that name in a version that reads the one asked for: the features ..."
}
```

## Limits per host

The [host limiter](../glossary.md#host-limiter) decides how many requests go to a host at once and how far apart, and
pauses or blocks a host from its answers; every running task shares it. How it works is told in
[Concepts](concepts.md#limits-per-host). These endpoints show what it holds, by host name, and end a block. An answer
holds host names and numbers only, never a URL, a header or a body.

### Read the limits

`GET /limits` answers 200 with `{"hosts": [...]}`: each host the limiter holds a gate for, and each host the
[store of host state](../glossary.md#store-of-host-state) keeps that it holds no gate for. `GET /limits/{host}` answers
200 with one host, or 404 with a message when the limiter and its store hold nothing for it. A host stays in the list
after its tasks have ended, until its gate is dropped.

```console
$ curl -i -H "$AUTH" $DC/limits/data.brreg.no
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "host": "data.brreg.no",
  "limit": 26,
  "inFlight": 1,
  "waiting": 0,
  "spacingMillis": 1,
  "pauseMillis": 0,
  "block": null,
  "tasks": 1,
  "tasksEnded": 0,
  "ceiling": null,
  "stored": false,
  "share": null,
  "instances": 1,
  "fallback": false,
  "shared": false,
  "egress": null,
  "storeRead": null,
  "budgets": []
}
```

| Field | Meaning |
|---|---|
| `host` | The host's name. |
| `limit` | The most requests at once the limiter lets go to the host now. |
| `inFlight` | The requests in flight. |
| `waiting` | The requests waiting for a place or a time to start. |
| `spacingMillis` | The time between two starts, in milliseconds. |
| `pauseMillis` | How long the host is still paused, in milliseconds, after a 429 or 503 with `Retry-After`; 0 when it is not. |
| `block` | The [block](../glossary.md#block) in force, or `null`: `why` (`BLOCKED`, a challenge or a stub page, or `REFUSED`), `endsInMillis` (how long until its cool-down ends) and `count` (which block of the host this is). |
| `tasks` | The running tasks that use the host. |
| `tasksEnded` | Those of them whose work on the host its blocks ended (`data.collector.limits.blocks-per-run`). Every request of theirs to the host fails at once. |
| `ceiling` | The most requests at once a block left, until it rises again after `data.collector.limits.forget`, or `null`. |
| `stored` | `true` when the host is only kept in the store: no gate, nothing in flight, no task. |
| `share` | When instances of dc share a store of host state: this instance's share of the requests at once, `0` while it holds no part. `null` when it holds the whole. |
| `instances` | The instances of dc that hold a lease on the host, this one included: 1 alone, 0 for a host only stored. |
| `fallback` | `true` when this instance could not renew its lease and holds the safe share, one request at once. |
| `shared` | `true` when the store of host state is shared by instances of dc: then the host's requests at once, and its [budgets](../language/api.md#budgets-and-costs) of units, are divided among the instances. `false` when this instance holds each budget whole. |
| `egress` | This instance's `data.collector.limits.egress` when the store is shared and it sets one, else `null`. |
| `storeRead` | `true` when each budget's `store` section was read from the shared store for this host. `false` when the store could not be read for the host: the answer still holds everything this instance holds, and the `store` sections are `null`. `null` when nothing was read: the store is not shared, or the host has no budget. |
| `budgets` | The [budgets](../language/api.md#budgets-and-costs) the running tasks declare of the host, each with its `window` (such as `1h`), `fixed`, `units`, `spent` (the units that count in its window now), `left` (the units less what was spent and what the requests in flight hold back), `renewsInMillis` (until units of it come free next, or `null`), `sourceLeft` (what the source last said is left, less what was spent since, or `null`), `heldForMillis` (how long a `Retry-After` still holds it, or `null`), `allotment` and `store`. The last two are `null` unless the store is shared, and are told below. Empty when no task declares a budget. |

#### A budget on a shared store

When instances of dc share a store of host state, each instance spends a budget only from its
[allotment](../glossary.md#allotment) of it, and a request whose allotment is spent waits for the next renewal.
[Why an instance waits for units](operations.md#why-an-instance-waits-for-units) tells how the allotments are shared.
Each budget then holds two more sections, which tell why an instance waits for units. `allotment` is what this instance
holds, from its memory; `store` is what the store keeps of the budget's window, read with one read of the host's units
for the whole host, which renews, grants and counts nothing.

| Field | Meaning |
|---|---|
| `left` (of the budget) | It does not subtract the allotments: with the instances' allotments in force it can be above `allotment.left`, the units this instance may start on. |
| `allotment.granted` | The units the last renewal granted this instance, `0` before the first. At least its floor, when the budget has units that no other instance holds. |
| `allotment.spent` | The units spent of them since, the requests in flight included. |
| `allotment.left` | The units a request may still start on: `0` when they are spent, and once the lease ended. |
| `allotment.renewedAgoMillis` | How long ago the last renewal granted them, in milliseconds, or `null` before the first. |
| `allotment.expiresInMillis` | How long until they end unless the lease is renewed (`0` once ended), or `null` before the first renewal. A lease lasts three lease periods (`data.collector.limits.lease`). |
| `store.counted` | The units every instance spent that count in the window now, before the allotments. What this instance spent since its last renewal is not in it yet. |
| `store.ended` | The units of allotments whose lease ended: the next renewal of any instance counts them as spent, as an instance that crashed may have spent them. |
| `store.others` | The live allotments of the other instances (one for each instance that holds one). |
| `store.othersGranted` | The units those allotments hold together. Their instances are not named. |
| `store.unallotted` | `units`, less `store.counted`, `store.ended` and every live allotment, this instance's included, and never below 0: what a renewal may still grant, before the cap of the budget's rate. |

This is the form of the answer on an instance that waits for units of a `1m` budget of 600, which the instances spent
400 of in the minute, with this instance's floor of 10 spent and another instance holding 190:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "host": "api.example.org",
  "limit": 8,
  "inFlight": 0,
  "waiting": 1,
  "spacingMillis": 0,
  "pauseMillis": 0,
  "block": null,
  "tasks": 1,
  "tasksEnded": 0,
  "ceiling": null,
  "stored": false,
  "share": null,
  "instances": 2,
  "fallback": false,
  "shared": true,
  "egress": "nat-east",
  "storeRead": true,
  "budgets": [
    {
      "window": "1m",
      "fixed": false,
      "units": 600,
      "spent": 410,
      "left": 190,
      "renewsInMillis": 4200,
      "sourceLeft": null,
      "heldForMillis": null,
      "allotment": {
        "granted": 10,
        "spent": 10,
        "left": 0,
        "renewedAgoMillis": 640,
        "expiresInMillis": 29360
      },
      "store": {
        "counted": 400,
        "ended": 0,
        "others": 1,
        "othersGranted": 190,
        "unallotted": 0
      }
    }
  ]
}
```

A host that has no budget in force shows `"storeRead": null` and no budgets. A store that cannot be reached shows
`"storeRead": false`, each budget's `store` as `null`, and the `allotment` this instance still holds; the answer is
still 200. The read is for display only: what the limiter does does not change.
[Operations](operations.md#why-an-instance-waits-for-units) tells how to read it when an instance waits.

```console
$ curl -i -H "$AUTH" $DC/limits/example.org
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "message": "The host limiter holds nothing for that host"
}
```

### End a block

`DELETE /limits/{host}` ends the block in force of a host now, as its cool-down would. The next request probes the
host at one at once. It also ends a hold of the host's [budgets](../language/api.md#budgets-and-costs) (a `Retry-After`
longer than `data.collector.http.retry-after.max`), so the next request probes whether the quota is still spent. The
block and the hold are ended in memory and in the store of host state, and the server logs it at `INFO`.

| Status | Body | When |
|---|---|---|
| 200 OK | the host's state, as `GET /limits/{host}` gives it, the [shares of a shared store](#a-budget-on-a-shared-store) (`shared`, `egress`, `storeRead`, and each budget's `allotment` and `store`) too | A block or a hold was in force and is ended. |
| 404 Not Found | `{"message": "The host limiter holds nothing for that host"}` | The limiter and its store hold nothing for the host. |
| 409 Conflict | `{"message": "The host has no block or hold in force"}` | The host has no block, and no hold of its budgets, in force. |

```console
$ curl -i -H "$AUTH" -X DELETE $DC/limits/data.brreg.no
```

```http
HTTP/1.1 409 Conflict
Content-Type: application/json

{
  "message": "The host has no block or hold in force"
}
```

What the limiter learned of a host, and a block, outlive a restart of the server in its store of host state. The
store is set up as [Operations](operations.md#the-store-of-host-state) tells.

## Health

| Address | Answer |
|---|---|
| `GET /health` | 200 with a JSON report of the server, its tasks and its hosts. |
| `GET /health/alive` | 200 with no body, while the server answers. |
| `GET /health/ready` | 200 with no body when the report's `status` is `UP`, 503 when it is `DOWN`. |

The report's `status` is `UP` when the server runs and the content stream of every running task is up, and `DOWN`
otherwise. Its sections, in the order the server writes them:

| Section | What it holds |
|---|---|
| `application` | The server's `status` (`RUNNING` once it has started), its `host` and `port`, when it started (`since`), the time now and its `uptime`. |
| `worker-<task-id>` | One for each running task: its status, specification, start function, timeouts and headers of its requests, counts of requests and retries, and its content stream: the task's topic, its first and last position, and the pages and entries this run wrote, their sizes and times. |
| `worker-history` | The tasks that have ended, the last first, each as above with its `ended` time and how it ended: `COMPLETED`, `CANCELED` or `FAILED`. It keeps the latest 25 tasks and drops the oldest first. A failed task has `failure-cause`, the failure and its causes with their stack traces, and `thread-dump`, the threads of the JVM when it failed. |
| `modules` | Each module of the server and the libraries it runs on, with its group, artifact and version. |
| `host-limits` | The hosts, as `GET /limits` gives them, in another form for sharing: in place of `shared`, `egress` and `storeRead` each host has `sharing`, `null` when the store is not shared, else `egress` (empty for none) and `read`, always `null`, since this section never reads the store. |
| `host-state-store` | The store of host state: `store`, its name (`local`, `memory`, or a provider's such as `postgres`); `hosts`, the hosts it keeps, or `-1` when it cannot count them; `failures`, the reads and writes of it that failed since the server started; `shared`, whether instances of dc share it; `reachable`, whether the last renewal of a lease reached it (`true` when it is not shared); `fallback`, how many hosts hold the safe share; `egress`, this instance's `data.collector.limits.egress`, empty for none. |

Four query parameters add a section each, and `all` adds them all:

| Query parameter | Adds |
|---|---|
| `config` | `configuration`: every key of the configuration, each value written `****`. |
| `contexts` | `contexts`: each address of the server with its methods. |
| `runtime` | `runtime`: the processors and memory of the JVM. |
| `threads` | `thread-info`: the threads of the JVM. |

A value of the configuration never reaches the report. A task's section is shown while it runs:

```console
$ curl -i -H "$AUTH" $DC/health
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "UP",
  "application": {
    "status": "RUNNING",
    "host": "0.0.0.0",
    "port": 9990,
    "since": "2026-12-13T01:41:13.116Z",
    "now": "2026-12-13T01:41:28.983Z",
    "uptime": "0 days, 0 hours, 0 minutes, 15 seconds, 867 millis"
  },
  "worker-01a26d0f-dd1e-7407-bdd7-cf9ae2995198": {
    "status": "RUNNING",
    "worker-id": "01a26d0f-dd1e-7407-bdd7-cf9ae2995198",
    "specificationId": "Enhetsregisteret",
    "name": "Collect enhetsregiseret",
    "started": "2026-12-13T01:41:25.924Z",
    "duration": "0 days, 0 hours, 0 minutes, 3 seconds, 61 millis",
    "start-function": "Feed",
    "start-function-id": "enheter",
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
      "request-count": 45,
      "avg-requests-per-second": 15.0,
      "last-request-duration-millis": 48,
      "avg-request-duration-millis": 58,
      "retry-on-failure-count": 0,
      "prefetch-threshold": 2,
      "prefetch-count": 1,
      "expected-count": 900,
      "completed-count": 900
    },
    "content-stream": {
      "topic": "enhetsregister",
      "start-position": "916627939",
      "last-position": "989348809",
      "last-seen": "2026-12-13T01:41:28.977Z",
      "page-document-count": 46,
      ...
      "page-entry-count": 900,
      ...
      "published-position-count": 900,
      ...
    },
    "thread-pool": {
      "core-pool-size": 26,
      "maximum-pool-size": 26
    }
  },
  "worker-history": [],
  "modules": [
    {
      "moduleName": "io.descoped.dc.api",
      "groupId": "io.descoped.dc",
      "artifactId": "data-collector-api",
      "version": "<version>"
    },
    ...
  ],
  "host-limits": [
    {
      "host": "data.brreg.no",
      "limit": 26,
      "inFlight": 1,
      ...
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

```console
$ curl -i -H "$AUTH" $DC/health/alive
HTTP/1.1 200 OK

$ curl -i -H "$AUTH" $DC/health/ready
HTTP/1.1 200 OK

```

A task's `request-info` shows the HTTP timeouts its run is set up with, as the ISO-8601 durations of
`data.collector.http.connect-timeout` and `data.collector.http.request-timeout` (`http-connect-timeout`,
`http-request-timeout`), and `null` for each in the moment before its run has started.

Not finished: the health report names fields in two styles (`worker-id` and `specificationId`). A running task has a
section `thread-pool`, whose sizes are the most items its run works on at once, though a run works on virtual
threads. The section `host-limits` gives a host's sharing in another form than `GET /limits` does.

Health is part of running the server; how to use it in a deployment is told in [Operations](operations.md#health).

## Ping

`/ping`, and any path below it, is answered 200 with no body, whatever the method. It needs authentication as every
address does.

```console
$ curl -i -H "$AUTH" -X POST $DC/ping
HTTP/1.1 200 OK

```

## Metrics

`GET /metrics` answers 200 with every metric of the server in the Prometheus text format,
`text/plain; version=0.0.4; charset=utf-8`: the metrics of dc (named `dc_*`: requests, content streams, pages,
tasks, the host limiter) and those of the JVM and the process. The query parameter `name[]`, given once or more, keeps
only the metrics of those names. `GET /metrics/-/healthy` answers 200 with the text `Exporter is Healthy.`. Any other
path below `/metrics` gives the metrics too.

```console
$ curl -i -g -H "$AUTH" "$DC/metrics?name[]=jvm_threads_current"
HTTP/1.1 200 OK
Content-Type: text/plain; version=0.0.4; charset=utf-8

# HELP jvm_threads_current Current thread count of a JVM
# TYPE jvm_threads_current gauge
jvm_threads_current 47.0

```

Prometheus needs the token too. The stack's setup `metrics` sends it from a file, with `authorization.credentials_file`
(`data-collector-server/compose/prometheus.yml`). The metrics of dc, and `data.collector.metrics.jvm.disabled`, which
leaves out those of the JVM, are described in [Operations](operations.md#metrics).

## Integrity check

An integrity check reads a topic from its first message to its last, and finds each
[position](../glossary.md#position) the topic holds more than once. It writes an index of the topic's positions and
message ids under `data.collector.lmdb.directory` (`/var/lib/dc/lmdb` in the image), with a summary
and a report of the duplicates, which a [recovery](#recovery) reads. One check runs for a topic at a time, and a check
does not start on a topic a recovery reads or writes.

| Method and address | Answer |
|---|---|
| `PUT /check-integrity/{topic}` | 201 with no body: the check starts. 409: a check of the topic runs, or a recovery holds the topic. 400: the name is not a topic name. A new check of a topic replaces its earlier index. |
| `GET /check-integrity` | 200 with a JSON array of the checks, running ones and those whose index is on disk, each with its `topic` and `status` (`RUNNING` or `CLOSED`). |
| `GET /check-integrity/{topic}` | 200 with the summary of the topic's check. 400: the topic has no check. 404: its summary is not on disk. |
| `GET /check-integrity/{topic}/full` | 200 with the summary and the list of the duplicates. 400: the topic has no check. 500: the check still runs, so its report is not written yet, or its summary is not on disk. |
| `DELETE /check-integrity/{topic}` | 200 with no body: the running check is asked to stop. 400: no check of the topic runs. |

A check reads until it reaches the topic's last message, or until no message comes for
`data.collector.integrity-check.timeout` (`PT15S` by default). A check of a topic that has no message ends
after that wait, with nothing checked.

The topic `firsts` of these examples holds one position twice: two tasks ran one specification for it, with two
values of a parameter its feed reads, and the second pass wrote a position the first had written.

```console
$ curl -i -H "$AUTH" -X PUT $DC/check-integrity/firsts
HTTP/1.1 201 Created

$ curl -i -H "$AUTH" $DC/check-integrity/firsts
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "topic": "firsts",
  "status": "CLOSED",
  "started": "2026-12-13T01:47:04.056Z",
  "ended": "2026-12-13T01:47:04.082Z",
  "since": "0 days, 0 hours, 0 minutes, 0 seconds, 26 millis",
  "firstPosition": "916627939",
  "lastPosition": "989061593",
  "currentPosition": "989061593",
  "checkedPositions": 11,
  "averageCheckedPositionsPerSecond": 423.08,
  "duplicatePositions": 2,
  "affectedPositions": 1
}
```

| Field | Meaning |
|---|---|
| `topic`, `status` | The topic, and `RUNNING` or `CLOSED`. |
| `started`, `ended` | When the check started and ended. |
| `since` | The time it ran: from its start to its end, or to now while it runs. |
| `firstPosition`, `lastPosition`, `currentPosition` | The first position of the topic, its last, and the one the check has reached. A field without a value is left out. |
| `checkedPositions`, `averageCheckedPositionsPerSecond` | The messages checked, and how many a second over the time it ran. |
| `duplicatePositions` | The messages whose position the topic holds more than once. |
| `affectedPositions` | The positions the topic holds more than once. |

The full summary adds `duplicates`: for each position held more than once, the ids of its messages.

```console
$ curl -i -H "$AUTH" $DC/check-integrity/firsts/full
```

```http
HTTP/1.1 200 OK
Transfer-Encoding: chunked
Content-Type: application/json

{
  "topic": "firsts",
  "status": "CLOSED",
  ...
  "duplicatePositions": 2,
  "affectedPositions": 1,
  "duplicates": [
    {
      "989061593": [
        "01a26d14-9ca3-7632-a7e6-cc4a324d2d9b",
        "01a26d14-ac4e-7a19-94a1-f221b46a84d8"
      ]
    }
  ]
}
```

Not finished: while a check runs, its summary gives `ended` as `1970-01-01T00:00:00Z`, and `GET /check-integrity`
lists its topic twice, once `RUNNING` and once `CLOSED`. The full summary is written as a file and sent as it is, so
its JSON is not indented as the other answers are. A `GET` whose address ends in `full` is read as a full summary, so
the summary of a topic whose name ends in `full`, such as `carefull`, is answered 400 and cannot be read.

Not finished: the check and the server's files of a topic read a topic through one reader. A check of the topic the
server writes as files counts no position, ends after `data.collector.integrity-check.timeout`, and stops the files
until the server restarts ([Integrity check and recovery](operations.md#integrity-check-and-recovery)).

## Recovery

A recovery copies a topic that holds a position more than once to a new topic, up to the first duplicate. It reads the
index of an [integrity check](#integrity-check) of the source topic, which must have been made first and must have
found a duplicate. It copies the source topic's messages in their order to the target topic and stops after the
oldest message whose position the topic holds again later; what follows is not copied. Then it reads the target topic
from its last message on and lists what it finds there in a tail report beside the index. The target topic is written
through the content store that `data.collector.content.store` names, as a task writes.

| Method and address | Answer |
|---|---|
| `PUT /recovery/{topic}?toTopic={target}` | 201 with no body: the recovery of `{topic}` to `{target}` starts. 409: a recovery of the topic runs, or an integrity check or another recovery holds one of the two topics. 400: `toTopic` is missing, or a name is not a topic name. |
| `GET /recovery` | 200 with a JSON array of the topics that have an index under `data.collector.lmdb.directory`: those an integrity check indexed, and the targets of recoveries. |
| `GET /recovery/{topic}` | 200 with the summary of the topic's recovery. 400: the topic has no recovery since the server started. |
| `DELETE /recovery/{topic}` | 200 with no body: the running recovery is asked to stop. 404: no recovery of the topic runs. |

```console
$ curl -i -H "$AUTH" -X PUT "$DC/recovery/firsts?toTopic=firsts-recovered"
HTTP/1.1 201 Created

$ curl -i -H "$AUTH" $DC/recovery/firsts
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "COMPLETED",
  "started": "2026-12-13T01:47:14.650Z",
  "ended": "2026-12-13T01:47:14.660Z",
  "since": "0 days, 0 hours, 0 minutes, 5 seconds, 38 millis",
  "startPosition": "826649992",
  "currentPosition": "989061593",
  "lastPosition": "989061593",
  "indexDatabasePath": "file:///var/lib/dc/lmdb/firsts/",
  "sourceTopic": "firsts",
  "targetTopic": "firsts-recovered",
  "bufferedPositions": 0,
  "copiedPositions": 5,
  "averageCopiedPositionsPerSecond": 1.0,
  "postCheckFromTimestamp": "2026-12-13T01:46:37.091Z",
  "postCheckStartPosition": "934551435",
  "postCheckLastPosition": "989061593",
  "postCheckCheckedPositions": 3
}
```

| Field | Meaning |
|---|---|
| `status` | `RUNNING`, `COMPLETED` or `FAILED`. A recovery of a topic with no index, or whose index has no duplicate, is `FAILED`. |
| `started`, `ended`, `since` | When it started and ended, and the time from its start to now. |
| `startPosition` | The lowest position of the index. |
| `currentPosition` | The position of the last message copied. |
| `lastPosition` | The position of the message the copy stops after. |
| `indexDatabasePath` | Where the index it reads is. |
| `sourceTopic`, `targetTopic` | The topic copied from and the topic copied to. |
| `bufferedPositions`, `copiedPositions`, `averageCopiedPositionsPerSecond` | The messages read and not yet written, those written, and how many a second since the start. |
| `postCheckFromTimestamp`, `postCheckStartPosition`, `postCheckLastPosition`, `postCheckCheckedPositions` | The tail check: the time it read the target topic from, the first and last position it found there, and how many messages. |

```console
$ curl -i -H "$AUTH" $DC/recovery
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

[
  "firsts-recovered",
  "enhetsregister",
  "firsts",
  "units"
]
```

When and why to run an integrity check and a recovery is told in
[Operations](operations.md#integrity-check-and-recovery).
