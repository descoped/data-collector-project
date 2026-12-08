# REST API

The Data Collector server answers HTTP on one port (`http.port`, 9990 in the image). This page lists every endpoint the
server registers, with the parameters, bodies and status codes the code gives them.

- [Overview](#overview)
- [Authentication and CORS](#authentication-and-cors)
- [Routing and errors](#routing-and-errors)
- [Submitting and running a task](#submitting-and-running-a-task)
- [Tasks](#tasks)
- [Specifications](#specifications)
- [Language](#language)
- [Health](#health)
- [Ping](#ping)
- [Metrics](#metrics)
- [Integrity check](#integrity-check)
- [Recovery](#recovery)
- [Test facility: the mock data API](#test-facility-the-mock-data-api)

## Overview

| Method | Path | Purpose | Module |
|---|---|---|---|
| `PUT` | `/tasks` | Start a task from a specification | data-collector-server |
| `GET` | `/tasks` | List running tasks | data-collector-server |
| `DELETE` | `/tasks/{taskId}` | Cancel a running task | data-collector-server |
| `POST` | `/specifications/validate` | Check a specification without running it | data-collector-server |
| `POST` | `/specifications/dry-run?function={id}` | Try one page of a specification against a saved response | data-collector-server |
| `GET` | `/language` | List the features of the specification language the server has | data-collector-server |
| `GET` | `/language/{feature}/{version}` | The JSON document of one feature, for tools | data-collector-server |
| `GET` | `/limits` | Each host the host limiter holds, with its state | data-collector-server |
| `GET` | `/limits/{host}` | The state of one host | data-collector-server |
| `DELETE` | `/limits/{host}` | Clear the block in force of a host | data-collector-server |
| `GET` | `/health` | Health report | data-collector-server-base |
| `GET` | `/health/alive` | Liveness | data-collector-server-base |
| `GET` | `/health/ready` | Readiness | data-collector-server-base |
| any | `/ping` | Answers 200 | data-collector-server-base |
| `GET` | `/metrics` | Prometheus metrics | data-collector-server-base |
| `GET` | `/metrics/-/healthy` | Exporter check | data-collector-server-base |
| `PUT` | `/check-integrity/{topic}` | Start an integrity check of a topic | data-collector-server |
| `GET` | `/check-integrity` | List integrity checks | data-collector-server |
| `GET` | `/check-integrity/{topic}` | Summary of a check | data-collector-server |
| `GET` | `/check-integrity/{topic}/full` | Summary with the duplicate positions | data-collector-server |
| `DELETE` | `/check-integrity/{topic}` | Stop a running check | data-collector-server |
| `PUT` | `/recovery/{topic}?toTopic={target}` | Copy an indexed topic to a new topic | data-collector-server |
| `GET` | `/recovery` | List topics that have an index | data-collector-server |
| `GET` | `/recovery/{topic}` | Summary of a recovery | data-collector-server |
| `DELETE` | `/recovery/{topic}` | Stop a running recovery | data-collector-server |

A `{topic}` (and `toTopic`) is a rawdata topic name: 1 to 100 letters `A-Z a-z`, digits and `_ . -`, starting with a
letter or digit. The integrity check and recovery endpoints answer `400 Bad Request` to any other name, before it reaches
a path on disk.

Controllers are found at start-up from the `META-INF/services/io.descoped.dc.application.spi.Controller` files of the
jars on the module path and class path.
The server logs each one (`Registered controller: /tasks -> ...`), and `GET /health?contexts` lists them.

JSON responses are pretty-printed by Jackson.

## Authentication and CORS

**Authentication.** Every endpoint requires authentication, `/ping`, `/health/alive`, `/health/ready` and `/metrics`
included: a Kubernetes probe and Prometheus send the header too (`httpHeaders` of a probe, `authorization` of a scrape
configuration). A request that is not authenticated gets `401 Unauthorized` with a `WWW-Authenticate` challenge and an
empty body, before it reaches an endpoint.

The authenticator is a provider chosen by `http.authentication.provider` ([configuration
reference](administration.md#http-server-and-cors)). The built-in one, `bearer` (the default), accepts a request whose
`Authorization` header is `Bearer <token>` with the server's token, compared by its SHA-256 in constant time; it
answers `WWW-Authenticate: Bearer realm="data-collector"`. The token is a secret, which
`http.authentication.bearer.secret` names and the server reads with the secrets client ([The server's
token](administration.md#the-servers-token)). The server does not start without it, with a token shorter than 32
bytes, or when no provider has the configured name. Other schemes are added as providers of
`io.descoped.dc.application.spi.Authenticator` (see [Extending the server](developer-guide.md#extending-the-server)).

**CORS** is off by default: without `http.cors.allow.origin`, the server sends no CORS headers and answers no
preflight. Setting it turns on a CORS handler in front of the authentication, configured with the `http.cors.allow.*`
keys:

| Key | Default |
|---|---|
| `http.cors.allow.origin` | not set: CORS is off |
| `http.cors.allow.methods` | `POST,GET,PUT,DELETE,HEAD` |
| `http.cors.allow.header` | `Content-Type,Authorization` |
| `http.cors.allow.credentials` | `false` |
| `http.cors.allow.max-age` | `900` |

`http.cors.allow.origin` is a comma-separated list of regular expressions; an `Origin` matches when one of them matches
it in full. A preflight carries no credentials, so the handler answers it before authentication; every other request is
authenticated. The handler works like this:

- A request without an `Origin` header, or whose `Origin` does not match, goes to the endpoint unchanged, without CORS
  headers. It is not rejected.
- A request with a matching `Origin` that is not `OPTIONS` goes to the endpoint, and the response gets
  `Access-Control-Allow-Origin: <the request's Origin>`, `Vary: Origin`, and `Access-Control-Expose-Headers` with the
  allowed headers. With `http.cors.allow.credentials=true` it also gets `Access-Control-Allow-Credentials: true`.
- A preflight (`OPTIONS` with a matching `Origin`, one `Access-Control-Request-Method` in the allowed methods, and
  every name in `Access-Control-Request-Headers` in the allowed headers) is answered by the handler with
  `204 No Content`, `Access-Control-Allow-Origin`, `Vary: Origin`, `Access-Control-Max-Age`,
  `Access-Control-Allow-Methods` and `Access-Control-Allow-Headers`. A preflight that fails one of these checks is an
  ordinary `OPTIONS` request: it is authenticated, and every endpoint except `/ping` answers it with `400`.

```sh
# with http.cors.allow.origin=https://console\.example\.org
curl -i -X OPTIONS localhost:9990/tasks \
  -H 'Origin: https://console.example.org' \
  -H 'Access-Control-Request-Method: PUT' \
  -H 'Access-Control-Request-Headers: Content-Type'
```

```http
HTTP/1.1 204 No Content
Access-Control-Allow-Origin: https://console.example.org
Vary: Origin
Access-Control-Max-Age: 900
Access-Control-Allow-Methods: POST,GET,PUT,DELETE,HEAD
Access-Control-Allow-Headers: Content-Type,Authorization
```

Headers that do not concern CORS are left out above. The order of the names in the two `Allow` lists may differ: they
are kept in a set.

## Routing and errors

`/ping` and the paths under it are answered by the ping endpoint, whatever the method. Any other request is routed
by its first path segment to the controller whose context path is `/<segment>`. Each controller then matches the
method and the full path itself.

| Situation | Response |
|---|---|
| No controller has the first segment as its context path (for example `/`, `/api` or `/abc` in the image) | `404`, empty body |
| A controller gets a method or path it does not handle | `400`, empty body |
| A specification sent to `PUT /tasks` is refused | `400` with the diagnostics as JSON ([PUT /tasks](#put-tasks)) |
| The body of `PUT /tasks`, `POST /specifications/validate` or `POST /specifications/dry-run` is larger than `http.max-body-bytes` (16 MiB when not set) | `413` with `{"message":"The body is larger than the server reads for a specification"}`; the body is not read further, and nothing of it is in the answer or the log |
| An exception escapes the task, specification, language, health, metrics or integrity check controller | Undertow's handling of an unhandled exception: `500` when the response has not started |
| An exception in the recovery controller, including a path or method it has no binding for | `400`, empty body; the error is logged |

## Submitting and running a task

`PUT /tasks` returns as soon as the worker is built and started. The worker runs asynchronously, its pages and
entries on virtual threads, at most `data.collector.worker.threads` entries at once, and reports to the health report
while it runs.

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant U as Undertow (authentication, dispatcher)
    participant T as TaskController
    participant S as WorkerService
    participant W as Worker
    participant H as Health resources
    participant A as Source API
    participant R as Content store (rawdata)

    C->>U: PUT /tasks (specification)
    U->>T: dispatch by first path segment
    T->>T: read the text into the model; check and compile it
    alt the text has a mistake, or the check finds an error
        T-->>C: 400 Bad Request (diagnostics, each with its place)
    end
    T->>S: createOrRejectTask(model, settings and parameters)
    S->>S: build the worker, fill in its topic, look for a running task on the topic
    alt a task on this topic is running
        S-->>T: rejected
        T-->>C: 409 Conflict
    else
        S->>W: build: the same check, processors, certificates, client, content store
        alt a name the server does not have
            W-->>S: refused, nothing started
            S-->>T: refused with diagnostics
            T-->>C: 400 Bad Request (diagnostics)
        end
        S->>W: runAsync()
        S-->>T: task id
        T-->>C: 201 Created (no body)
    end
    W->>S: onStart
    S->>H: add worker-#lt;taskId#gt;, its monitor hears the task's events
    loop pages and entries
        W->>A: HTTP request
        A-->>W: response
        W->>R: buffer content, publish positions to the topic
    end
    W->>S: onFinish (COMPLETED, CANCELED or FAILED)
    S->>S: remove task from GET /tasks
    S->>H: move worker-#lt;taskId#gt; to worker-history
    C->>U: GET /tasks, GET /health
```

## Tasks

A task runs one specification, with the values the request gives its parameters. A topic has one writer: the
server runs at most one task on a topic at a time, so one text runs for two topics at once when its topic reads a
parameter (`topic "sirius-person-${event}"`). Task ids are UUIDv7 values.

### PUT /tasks

Start a task.

| | |
|---|---|
| Path parameters | none |
| Query parameters | each at most once, each optional: the task's settings, `limit`, `read-ahead`, `debug` and `previous`, and the values of the specification's parameters, every other name (below) |
| Headers | none are read; `Content-Type: text/plain; charset=utf-8` is customary |
| Request body | the text of a specification, in the [specification language](language/README.md), read as UTF-8 whatever the request says. Send a file with `curl --data-binary`, which keeps its line ends; `-d` drops them, and a `//` comment then runs to the end of the body. |
| Response body | none, except for a refused specification: the diagnostics, as JSON |

| Status | When |
|---|---|
| `201 Created` | The worker was built and started. The response does not carry the task id; use `GET /tasks`. |
| `409 Conflict` | A running task writes to the task's topic, filled with the parameters' values, or its page topic (`<topic>-pages`): a topic has one writer. A running recrawl holds the topic its `previous` names, and that topic's page topic, as if it wrote them, so no task writes them while it reads them: a task is also refused when its topic, or its `previous`, is one a running task writes or compares with. This is looked at before anything of the worker is built: no HTTP client and no certificate factory. |
| `400 Bad Request` | The specification is refused: the answer is `Content-Type: application/json`, `{"diagnostics":[...]}`, with one [diagnostic](#the-diagnostic-object) for each problem, in the order they were found, and the warnings of the check with them. No task is created, no topic is opened and no request is sent. The codes are in the table below. |
| `400 Bad Request` | A query parameter is given twice, or a setting has a value it does not take: `{"message":"..."}`, which names the setting or the parameter and what a setting takes. The body is not read, and no task is created. |
| `400 Bad Request` | The default of a parameter of the specification cannot be evaluated, or the topic the values fill in holds a null or is not a topic name: `{"message":"..."}`, which names the parameter or the topic and shows no value. No topic is opened. |
| `400 Bad Request` | `previous` is given and the specification is not a crawl, or it is not a topic name or is the task's own topic: `{"message":"..."}`. No topic is opened. |
| `400 Bad Request` | The path is not exactly `/tasks`. Empty body. |
| `500 Internal Server Error` | The worker cannot be built for a reason that is not the specification's, for example the certificates cannot be read from the secret manager, or a `data.collector.http.*` value is wrong. The controller does not catch these exceptions. |

**The task's settings** are how the task runs, not what it collects, so they are not lines of the text. A setting
the request does not give is the server's default ([Administration](administration.md#task-settings)).

**The specification's parameters.** Every query parameter that is not a setting gives a value for a parameter of the
specification (`parameter event = "utkast"`): `PUT /tasks?event=fastsatt`. The value is text, read as the type of
the parameter's default: a whole number, `true` or `false`, or any text; it is never evaluated, so a `${` in it is
text. A name the specification has no parameter of refuses the task (`variable.unknown-parameter`), and so does a
value its type does not take (`variable.parameter-type`), with a message that names the type, never the value. A
specification cannot have a parameter named `limit`, `read-ahead`, `debug` or `previous` (`check.reserved-name`), so a
name is either a setting or a parameter, never both. A parameter the request does not give is its default.

| Setting | Takes | Meaning |
|---|---|---|
| `limit` | a whole number from 1 | The entry limit: the stream ends early, once the count of entries started and of `items` steps after the first reaches it, so a limit of 26 on pages of 10 writes 24 entries. The page it cuts is not kept, and a later task writes the rest of it. Default `data.collector.task.limit`, none. |
| `read-ahead` | a whole number from 0 | How many positions a feed reads ahead of what is published. 0 asks for the next page once a page is complete. Default `data.collector.task.read-ahead`, 0. |
| `debug` | `true` or `false` | Whether the task logs, at `INFO`, each response it fetches: its status and URL (masked), the names its step sees (secret values masked) and the document. Default `data.collector.task.debug`, `false`. |
| `previous` | a topic name | Of a crawl only: the topic of an earlier, ended crawl of the same name, which this one compares with and stores only what changed since ([A recrawl](language/crawl.md#a-recrawl)). A task whose earlier topic holds no such crawl is created and fails before it sends anything. Default none. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i 'localhost:9990/tasks?limit=499&read-ahead=30' \
  -H 'content-type: text/plain; charset=utf-8' \
  --data-binary @examples/specs/enhetsregisteret-test-spec.dc

curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i 'localhost:9990/tasks?read-ahead=150&event=fastsatt' \
  -H 'content-type: text/plain; charset=utf-8' \
  --data-binary @examples/specs/ske-sirius-person-spec.dc
```

The server reads the body in steps, and each step runs only when the ones before it found no error:

1. A body that is empty or holds only white space is one error, `specification.empty`.
2. The text is read into the model. A mistake of the text is answered with the reader's diagnostics alone: those of
   the parser (`syntax.*`) or, when the parser found none, what the model cannot hold (`model.*`).
3. The model is checked ([Specification language](language/api.md#checks-on-the-model)) and compiled
   ([the check of a specification](architecture.md#the-check-of-a-specification)), the check of
   `POST /specifications/validate`. The answer holds every diagnostic of the check, errors and warnings; the limits
   of dc are looked at only when the checks found no error, and the texts and queries only when the limits found
   none. A warning alone does not stop a task.
   The values the request gives the parameters are checked here too.
4. The parameters are evaluated and the topic filled in, which must be a topic name; a running task that writes to
   it is `409`.
5. The worker is built: a processor or a certificate bundle the server does not have refuses the specification.

A specification is refused for:

| Code | When |
|---|---|
| `specification.empty` | The body is empty or holds only white space. |
| `syntax.*` | The text does not parse: [the parser's mistakes](language/core.md#mistakes). |
| `spec.*` | The text does not conform to its `uses` line: no `uses` line first, a word of a feature the line does not name, or a feature or a version the server does not have (`spec.unknown-feature`, `spec.unknown-version`, whose messages name the features the server has): [core and features](language/README.md). |
| `model.*` | The text parses, but the model cannot hold it, for example a name written twice: [what the model cannot hold](developer-guide.md#reading-a-text-into-the-model). |
| `check.*` | The records of the model do not fit together: a call of a function the specification does not have, a cycle of calls, a `store` outside `items`, and the others of [the checks on the model](language/api.md#checks-on-the-model). A function no call reaches and two header names that differ only in case are warnings. |
| `auth.*` | A login does not hold together: an `oauth` login without its client id or its client certificate, or with two, a claim twice or one dc sets itself, an issuer that is not one, or logins that use each other in a ring, or a login from a name that is not a journey ([auth 1](language/auth.md#checks-on-the-model)). |
| `limits.*` | The limits of the source do not fit together: a `start with` above its cap, a status both busy and blocked, a status dc reads itself (2xx, 3xx, 401, 404, 410; 429 and 503 as busy), a `limits for` that is not for an origin, or is for the source's host or another block's ([Limits](language/api.md#limits)). |
| `crawl.*` | A crawl does not hold together: beside another function, a `within` or `except` that is not a prefix of a URL, its URL, a sitemap or a `robots allow` outside its scope, a kind dc does not tell, or a value that reads a secret, a setting or a call ([crawl 1](language/crawl.md#checks-on-the-model)). |
| `journey.*` | A journey does not hold together: not the start of its specification, a selector of a step in the browser that is not one query of `css`, a URL, an option or a text that reads a secret, a setting or a call, or a fetcher that offers no browser sessions ([journey 1](language/journey.md#checks-on-the-model)). A run of a journey fails with `journey.origin-not-allowed`, `journey.not-encrypted`, `journey.timeout` or `journey.no-session` (a login left no cookie for its origins). |
| `lower.*` | The engine cannot run what the model says, for example a regular expression without the query before it, or a body on a `get` ([the limits of dc](architecture.md#the-check-of-a-specification)). |
| `function.*`, `signer.*`, `fetch.*`, `query.*` | A value or a query a run evaluates is wrong: a call of a function its provider does not give (`function.unknown`) or with another number of arguments than it takes (`function.arguments`), a signer its provider does not give (`signer.unknown`) or with an argument it lacks or does not take (`signer.arguments`), a fetcher dc does not have or `http` named (`fetch.unknown`), its options wrong (`fetch.options`), a request through it with a login, a signer or a secret header (`fetch.credentials`), a query that does not compile, a `${` in a query, a split of `items` or `each` that gives one value (`query.not-a-split`) ([the check of a specification](architecture.md#the-check-of-a-specification)). |
| `variable.*` | A name is read where it is not seen: `variable.unset`, at the text, the binding, the name, or the `start`, `next` or `stop` of a feed that reads it; a feed whose URL does not read its paging value: `variable.paging-unread`; a value given for a name the specification has no parameter of: `variable.unknown-parameter`; a value its parameter's type does not take: `variable.parameter-type` ([a variable that is not set](language/api.md#a-variable-that-is-not-set)). |
| `process.unknown-processor` | A `process` step names a processor that no provider on the server gives. |
| `security.unknown-bundle` | The specification names a certificate bundle the server has not loaded, or the server has no `data.collector.certs.directory` and no `data.collector.sslBundle.secrets.provider`. A bundle in the directory that the server could not load is skipped with a warning in its log, and is not loaded either: the code does not tell the two apart. |

`specification.empty`, `process.unknown-processor` and `security.unknown-bundle` have no address, no field and no
place. The log of a refusal names the codes only. The answer goes to the caller who sent the text, and a message
can show a little of it: a mistake of the text shows the word, the number or the duration where the mistake is (at
most 40 characters), never the text of a string or a raw literal; a diagnostic of the compile shows a query that
does not compile, as the specification has it. So a credential does not belong in the text of a specification: it
comes from the server's configuration, which a specification reads as a setting (`setting 'name'`).

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i localhost:9990/tasks \
  -H 'content-type: text/plain; charset=utf-8' \
  --data-binary @examples/specs/enhetsregisteret-test-spec.dc
```

A text with a mistake: an `items` line without its block, in a specification whose closing brace is missing. The
reader stops there, and the text is not checked:

```text
specification Enhetsregisteret "Collect enhetsregisteret" {
  uses api 1, jq 1
  topic "enhetsregister"

  get enheter-page "https://data.brreg.no/enhetsregisteret/api/enheter/?page=${page}" {
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer'
  }
}
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```json
{
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "syntax.expected",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 261,
      "end" : 262
    },
    "line" : 7,
    "column" : 3,
    "message" : "expected '{' to open the items block, found '}'"
  }, {
    "severity" : "ERROR",
    "code" : "syntax.unclosed-block",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 265,
      "end" : 265
    },
    "line" : 9,
    "column" : 1,
    "message" : "expected '}' to close the specification opened at 1:59, found the end of the file"
  } ]
}
```

A diagnostic of the checks on the model: the `items` block calls `enhet()`, a function the specification does not
have. The place is the name after `call`, on line 8:

```json
{
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "check.unknown-function",
    "address" : "enheter-page#0.1",
    "field" : "target",
    "range" : null,
    "line" : 8,
    "column" : 12,
    "message" : "The call names the function enhet, which the specification does not have"
  } ]
}
```

A diagnostic of the compile, with a warning of the checks, in a server whose provider of functions `sign` gives the
function `hmac` only, and a text whose `uses` line is `uses api 1, jq 1, sign 1`: the function `unused` on line 11 is
never called, and the URL of `enheter-page`, the function on line 5,
`"https://data.brreg.no/enhetsregisteret/api/enheter/?page=${page}&sig=${sign.md5(page)}"`, calls a function the
provider does not give. The compile names the part of the model that holds the value (the
function's `url`); the place is that of the URL, and the range that of the call's `${...}` in the URL's text:

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```json
{
  "diagnostics" : [ {
    "severity" : "WARNING",
    "code" : "check.unreachable-function",
    "address" : "unused",
    "field" : null,
    "range" : null,
    "line" : 11,
    "column" : 3,
    "message" : "No call path from the start function enheter-page reaches the function unused, so it never runs"
  }, {
    "severity" : "ERROR",
    "code" : "function.unknown",
    "address" : "enheter-page",
    "field" : "url",
    "range" : {
      "start" : 96,
      "end" : 113
    },
    "line" : 5,
    "column" : 20,
    "message" : "The call sign.md5 names a function the provider sign does not give: it has hmac"
  } ]
}
```

Every task gets the whole server configuration, its own limit of items worked on at once (`data.collector.worker.threads`) and an HTTP
client configured from the `data.collector.http.*` keys. Certificates come from `data.collector.certs.directory`, or
from the secrets provider in `data.collector.sslBundle.secrets.provider` when it is set. See
[Administration](administration.md#configuration-reference).

### GET /tasks

List the running tasks. A task leaves the list when it completes, fails or is canceled.

| | |
|---|---|
| Parameters | none |
| Response | `200 OK`, `Content-Type: application/json`: an array of tasks, `[ ]` when none runs |

| Field | Meaning |
|---|---|
| `task-id` | the worker id (UUIDv7) |
| `specification-id` | the specification's `id` |
| `description` | the specification's `name` |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/tasks
```

```json
[ {
  "task-id" : "019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60",
  "specification-id" : "Enhetsregisteret",
  "description" : "Collect enhetsregiseret"
} ]
```

### DELETE /tasks/{taskId}

Ask a running task to stop. The worker stops asynchronously and ends with status `CANCELED` in `worker-history`.

| Parameter | In | Meaning |
|---|---|---|
| `taskId` | path | the `task-id` from `GET /tasks` |

| Status | When |
|---|---|
| `200 OK` | The task was found and asked to stop. Empty body. |
| `400 Bad Request` | No running task has this id (it may have finished), or the path is not `/tasks/{taskId}`. |
| `500 Internal Server Error` | `taskId` is not a UUID. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X DELETE -i localhost:9990/tasks/019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60
```

## Specifications

### POST /specifications/validate

Check a specification without running it: read the text of the body as `PUT /tasks` does, then check and compile
its model, the steps 1 to 3 that `PUT /tasks` runs before it starts a task (see [PUT /tasks](#put-tasks)).
It creates no task, opens no topic and sends no request to a source. The body is received off the I/O thread as for
`PUT /tasks`, with the same limits. What only a run on this server needs is not looked at: a processor and a
certificate bundle, which `PUT /tasks` refuses with their own codes. The server image runs the same check on files, without a server, and prints each
diagnostic as a line of text ([Administration: checking a specification file](administration.md#checking-a-specification-file)).

| | |
|---|---|
| Path parameters | none |
| Query parameters | read as `PUT /tasks` reads them: `limit`, `read-ahead` and `debug` are settings, each checked, `previous` is a setting too, which validation does not use, and every other name a value of a parameter of the specification, checked as a task's is; each at most once |
| Request body | the text of a specification, as for `PUT /tasks` |
| Response | `200 OK`, `Content-Type: application/json`: `{"valid":...,"diagnostics":[...]}` |

| Field | Meaning |
|---|---|
| `valid` | `true` when no diagnostic is an error: `PUT /tasks` does not refuse the specification for a diagnostic of the check |
| `diagnostics` | the [diagnostics](#the-diagnostic-object) of the check, in the order they were found; `[ ]` when it has none. A text with a mistake gives `valid: false` and the reader's diagnostics only. |

| Status | When |
|---|---|
| `200 OK` | The request was understood, whether the specification is valid or not, and whether the text reads or not. |
| `400 Bad Request` | A query parameter is given twice, or a setting has a value it does not take: `{"message":"..."}`, as for `PUT /tasks`. The body is not read. |
| `400 Bad Request` | Another method, or another path under `/specifications`. Empty body. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X POST localhost:9990/specifications/validate \
  -H 'content-type: text/plain; charset=utf-8' \
  --data-binary @examples/specs/enhetsregisteret-test-spec.dc
```

```json
{
  "valid" : true,
  "diagnostics" : [ ]
}
```

An empty body:

```json
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "specification.empty",
    "address" : null,
    "field" : null,
    "range" : null,
    "line" : null,
    "column" : null,
    "message" : "The text is empty"
  } ]
}
```

### POST /specifications/dry-run

Try one request function of a specification, one page of a feed, or one entry of a crawl, against a response saved
from its source, with nothing sent and nothing stored, and see what a run would do with that response: the request the function sends, its
items with their positions and what each would store, the calls its steps make, and for a feed its next paging value,
whether the feed ends at the page, and the page mark the page would be kept under. The engine runs the function's own steps, so what a dry run says a page gives is what a run gives for it. How
an author uses it, and what it cannot do, is in
[Specification language](language/api.md#a-dry-run-of-one-page).

| | |
|---|---|
| Path parameters | none |
| Query parameters | `function`: the id of the request function, the feed or the crawl to try, once |
| Headers | none are read; `Content-Type: application/json` is customary |
| Request body | one JSON object, read as UTF-8 whatever the request says: the text of the specification, the saved response, the values of the specification's parameters and the arguments of the function (below) |
| Response | `Content-Type: application/json`: what the page would do, or its diagnostics, or a message |

The body is one JSON object, so the text of the specification and the response it is tried against arrive in one
request, received off the I/O thread as for `PUT /tasks`, with the same limits, and kept in memory: no multipart
parser and no temporary file. Its fields:

| Field | Meaning |
|---|---|
| `specification` | the text of the specification, as for `PUT /tasks` |
| `response.status` | the status code, 100 to 599; 200 when it is left out |
| `response.headers` | an object of header names, each value a text or a list of texts; the names may have any case. The content type a store writes comes from `Content-Type` |
| `response.body` | the body, a text sent as UTF-8; or `response.bodyBase64`, the bytes in base64, for a body that is not text, such as a gzip file. Neither: an empty body. It is the body as dc reads it, decoded: a dry run decodes no `Content-Encoding` ([The body of an answer](language/api.md#the-body-of-an-answer)) |
| `parameters` | optional: an object of the values of the specification's parameters, each a text, a whole number or a boolean, read as `PUT /tasks` reads its query parameters: as text, of the type of the parameter's default, never evaluated |
| `arguments` | optional: an object of the function's arguments, as a call gives them, each a text, a number, a boolean or `null`: every parameter the function takes, and nothing else; for a feed, also its paging value under its name, to try a later page; for a crawl, `url`, the entry's URL instead of the crawl's, and `depth`, a whole number from 0 ([A dry run of a crawl](language/crawl.md#a-dry-run-of-a-crawl)) |

The server reads the body in steps, each only when the ones before it found no error: the JSON object; the text of
the specification, read and checked as `PUT /tasks` reads and checks it (steps 1 to 3 of
[PUT /tasks](#put-tasks)); then the dry run. A dry run sees none of the server's configuration as a setting, so that
no configuration value reaches its answer through a text: a setting is not set, and a parameter whose default reads one
is given as a parameter of the dry run. The server's `data.collector.secret-headers` are masked as in a
run. The headers dc adds to every request are the server's (`data.collector.http.user-agent`,
`data.collector.http.contact`, `data.collector.http.accept-language`), as it sends them to every host. Nothing is logged of the body, the text, a parameter's or an argument's value.

| Status | When |
|---|---|
| `200 OK` | The function ran on the saved response: the answer is what the page would do (below), also when a step of the page failed. |
| `400 Bad Request` | The text of the specification is refused: `{"diagnostics":[...]}`, the [diagnostics](#the-diagnostic-object) as `PUT /tasks` gives them, each with its line and column in the text of `specification`. |
| `400 Bad Request` | `{"message":"..."}`: the query parameter `function` is missing or given twice, the body is not the JSON object above, or the dry run cannot try the function (it is not a function of the specification, it takes a parameter no argument gives, or an argument it does not take is given, it is a feed whose start is a request and whose paging value the arguments do not give, a parameter's default cannot be had, it has a `process` step, it signs its body or calls a function that does, or the saved status is the one its `retry while` sends the request again for). The message names fields and ids only, never a part of the body. |
| `400 Bad Request` | Another method, or another path under `/specifications`. Empty body. |

The answer of a page:

| Field | Meaning |
|---|---|
| `function` | the id of the function tried |
| `request` | the function's request, which the saved response answered: `method`, `url` (filled in, with each name that is secret, each setting and each call written as `****`), `headers` (those the text gives, secret values `****`), `auth`, the name of the login the request uses, or `null`, and `defaultHeaders`, the headers a run would [add](language/api.md#the-headers-dc-adds), each with its value; `null` when it was not made, as when a value it reads is `null`. A dry run runs no login: each header of the request's login is `****` |
| `items` | the items, in the page's order, each with its `position`, what it would store at it (`stored`), and the `calls` its steps made; of a crawl, its one entry. A stored content has its `key`, its `resourceType` (`entry`, the item itself with its `state`; `document`, a response stored under the item; `record`, a crawl's record, which dc writes, with no `contentType`), the `contentType` a store would write, its `size` in bytes, its `sha256`, and its `text` when it is UTF-8 and at most 4096 bytes, else `null` |
| `calls` | the calls of steps outside the items. A call is told and not followed: its `function`, its own `arguments` as they were read, and the `request` the called function would send first (its own, or that of a feed's first page) |
| `next` | the next paging value of a feed, with its type: a text is a string, a number a number, a boolean a boolean and `null` is `null`; any other value is its text; `****` when the paging value's name is secret. `null` for a request function. The `arguments` of a call are written the same way |
| `endOfStream` | `true` when the page found no items, which ends the stream |
| `ends` | whether the feed ends at the page: its `next` is `null`, or its `stop when` holds; `null` for a request function, or when the page ended the stream or failed |
| `keptPage` | the page mark the page's document would be kept under in `<topic>-pages` ([Page documents](language/api.md#page-documents)), its `page` and `next` `****` when the paging value's name is secret, or `null` |
| `failure` | the failure that ended the steps, its message and those of its causes, one per line, as a run reports them; `null` when none. What the steps did before it is in the other fields |
| `redirect` | the origin the saved response redirects to (a `301`, `302`, `303`, `307` or `308` with a `Location` that the request's `accept` does not take), which a run would follow ([Redirects](language/api.md#redirects)) and a dry run does not: the steps do not run, and `failure` says `redirect.dry-run`; `null` when the saved response is no such redirect |
| `crawl` | what a crawl would do with its entry, or `null` for another function or when the dry run failed before the entry was fetched: its `url` and `depth`, its `outcome`, the `status` of the saved response, its `kind`, a `code` (a redirect not followed: `redirect.dry-run`), whether its page says `noindex` and `nofollow`, whether the override lifted a directive (`overridden`), `links`, how many links its page has (`null` when none were read), `listed`, the first 4096 with their `url` and `fate`, and `robots`, which says that a dry run reads no `robots.txt` |
| `limits` | the limits that would hold for the host of the function's request if a run sent it now ([Limits](language/api.md#limits)), or `null` when the request was not made: `host` (`****` when the URL as shown masks it); `atOnce` and `spacingMillis`, the caps of the text's block for the host combined with those of the tasks running on it, the strictest of each (`atOnce` at most the threads of them together), `null` for none; `start`, where the limiter would start the host, or `null` when it holds the host already; `busyWhen` and `blockedWhen`, the statuses the text reads as busy (besides `429` and `503`) and as a block; `blockedUnderBytes`, the size under which a `2xx` answer is a block page, or `null`; `state`, the host as [`GET /limits/{host}`](#get-limitshost) shows it, or `null` when the limiter holds nothing for it or the host is masked |
| `diagnostics` | the warnings of the check |

A value whose name is secret (a header, an argument of a call, the next paging value, a value of a state; the names of
[Masking](administration.md#secrets-in-logs-messages-and-health)) is `****`.

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X POST 'localhost:9990/specifications/dry-run?function=enheter' \
  -H 'content-type: application/json' \
  --data-binary "$(jq -n --rawfile spec examples/specs/enhetsregisteret-test-spec.dc --rawfile page page-0.json \
     '{specification: $spec, response: {status: 200, headers: {"Content-Type": "application/json"}, body: $page}}')"
```

```json
{
  "function" : "enheter",
  "request" : {
    "method" : "GET",
    "url" : "https://data.brreg.no/enhetsregisteret/api/enheter/?page=0&size=20",
    "headers" : {
      "accept" : [ "application/json" ]
    },
    "auth" : null,
    "defaultHeaders" : {
      "User-Agent" : "data-collector/4.0.0",
      "Accept-Encoding" : "gzip, deflate"
    }
  },
  "items" : [ {
    "position" : "916627939",
    "stored" : [ {
      "key" : "enhet",
      "resourceType" : "entry",
      "contentType" : "application/json",
      "size" : 642,
      "sha256" : "181da7346fb6a5e00393e4bce5121f209e4aa894a7894ae24453ac9065783eeb",
      "text" : "{\"organisasjonsnummer\":\"916627939\",...}",
      "state" : { }
    } ],
    "calls" : [ ]
  } ],
  "calls" : [ ],
  "next" : 1,
  "endOfStream" : false,
  "ends" : false,
  "keptPage" : "{\"feed\":\"enheter\",\"values\":\"eb5f171d84bbe62d\",\"page\":0,\"next\":1}",
  "failure" : null,
  "redirect" : null,
  "crawl" : null,
  "limits" : {
    "host" : "data.brreg.no",
    "atOnce" : 6,
    "spacingMillis" : null,
    "start" : 6,
    "busyWhen" : [ ],
    "blockedWhen" : [ ],
    "blockedUnderBytes" : null,
    "state" : null
  },
  "diagnostics" : [ ]
}
```

(The answer is shortened: the page has 20 items.)

### The diagnostic object

`PUT /tasks`, `POST /specifications/validate` and `POST /specifications/dry-run` give a diagnostic as an object with these properties, all of them
always present:

| Property | Value |
|---|---|
| `severity` | `ERROR` (the specification does not run) or `WARNING` (it runs, but probably not as its author meant) |
| `code` | a short, stable text that names the kind of problem, such as `query.syntax` |
| `address` | the address of the step, as text, or `null` when the diagnostic is about the whole specification, its topic, its source or one of its parameters, or a text with a mistake. Every address is in the model's terms: the function's id, `#` and the index path of the step through the steps of its function and of the `items` and `each` blocks it is in and the parts down to what is wrong, as in `list#1.0:split:input`; a finding that depends on the call path from the start function names the calls on it, as in `list#1/document#0`. |
| `field` | the field the diagnostic is about, or `null`: the component of the model's record (`target`, `key`, `url`, `text`); for the topic, the source or a parameter of the specification, `topic`, `source.url`, its name in a map (`source.headers[Accept]`, `parameters[from]`) |
| `range` | `{"start": ..., "end": ...}`, the end after the last character, or `null`. For a mistake of the text (`syntax.*`, `model.*`), the offsets in the body; for a diagnostic of a query (`query.*`), the offsets in the field's text, or `null` when it is about the whole field; a diagnostic of the checks or the limits has none |
| `line`, `column` | where in the body the diagnostic is, both from 1 (the column counts UTF-16 units), or both `null` when that is not known. A mistake of the text is at its own place. A diagnostic of the model is at the part its address and field name in the text, or else at the step or the function its address names; a diagnostic of a text or a query is at that text (a wrong URL at the URL, a wrong key of a store at the key); one with a call path in its address is at its place in the last function of the path. `specification.empty`, a diagnostic without an address, and the server's own `process.unknown-processor` and `security.unknown-bundle` have none |
| `message` | the message, for people. A mistake of the text shows the word, the number or the duration where the mistake is (at most 40 characters), never the text of a string or a raw literal; a diagnostic of the compile shows a query that does not compile, as the specification has it, never a value. |

## Language

The features of the [specification language](language/README.md) the server has, for tools: an editor, a language
server or a web form reads what each word of each feature is, and checks a text with
[`POST /specifications/validate`](#post-specificationsvalidate). The server has the core and `api`, the query
languages it loaded (`jq`, `xpath` and `regex` in data-collector-core, `css` in data-collector-query-css, which the
image ships), the providers of functions and of signers a deployment added, and the fetchers: `browser`, which the
image ships, and any other a deployment added. Neither endpoint shows anything a request sends.

### GET /language

List the features the server has, each with its version and the path of its document: dc's own and those of the
installed [plug-ins](sdk.md#installing-a-plug-in).

| | |
|---|---|
| Path parameters | none |
| Query parameters | none |
| Response | `200 OK`, `Content-Type: application/json`: `{"features":[...]}`, the core and `api` first, then the query languages by name, then the providers of functions by name, then the providers of signers by name, then the fetchers by name |

| Field of a feature | Meaning |
|---|---|
| `feature` | its name, as a `uses` line names it |
| `version` | its version, as a `uses` line writes it: `1`, or `1.2` when the minor is not 0 |
| `kind` | `core`, `domain`, `query-language`, `functions`, `signers` or `fetcher` |
| `title` | its title, for people |
| `document` | the path of its document, `/language/{feature}/{version}` |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/language
```

```json
{
  "features" : [ {
    "feature" : "core",
    "version" : "1",
    "kind" : "core",
    "title" : "The core",
    "document" : "/language/core/1"
  }, {
    "feature" : "api",
    "version" : "1",
    "kind" : "domain",
    "title" : "Collecting from an API",
    "document" : "/language/api/1"
  }, {
    "feature" : "auth",
    "version" : "1",
    "kind" : "domain",
    "title" : "Logins",
    "document" : "/language/auth/1"
  }, {
    "feature" : "css",
    "version" : "1",
    "kind" : "query-language",
    "title" : "CSS query",
    "document" : "/language/css/1"
  } ]
}
```

(The answer is shortened: the image also has `jq`, `regex` and `xpath`.)

### GET /language/{feature}/{version}

The JSON document of one feature in one version: its blocks, kinds of slot and words, each word with the block it
stands in, its place in the order, what follows it, whether it is required, may repeat or excludes another, its
default, its meaning and its codes; for a query language what its queries read and give; for a provider of functions
its functions; for a provider of signers its signers, their arguments and the headers each adds; for a fetcher its
options, their types and which are required; and its codes. Its form is the JSON Schema
[`docs/language/feature.schema.json`](language/feature.schema.json), and the documents of dc's own features are
published beside it ([The JSON documents](language/README.md#the-json-documents)).

| | |
|---|---|
| Path parameters | `feature`, a name the list gives; `version`, the version a text's `uses` line writes, `1` or `1.0` alike |
| Query parameters | none |
| Response | `200 OK`, `Content-Type: application/json`: the document |

| Status | When |
|---|---|
| `200 OK` | The server has the feature in a version that reads the one asked for: the same major, and the same or a later minor ([conformance](language/core.md#the-uses-line-and-conformance)). The document is the one of the version the server has: on a server with `jq 1.2`, `/language/jq/1`, `/language/jq/1.0` and `/language/jq/1.2` give the `1.2` document, whose `version` says `1.2`. |
| `404 Not Found` | The server has no feature of that name, or has it in a version that does not read the one asked for (a later minor, `/language/jq/1.3` on a server with `jq 1.2`, or another major, `/language/jq/2`), or the path is not `/language/{feature}/{version}`: `{"features":[...],"message":"..."}`, the list of `GET /language` and a message that says so. The rule is the one of conformance: a version the server refuses on a `uses` line is 404 here. |
| `400 Bad Request` | Another method than `GET`. Empty body. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/language/api/1
```

## Limits

The state of dc's host limiter, which the server's tasks share ([Limits](language/api.md#limits)): one entry per
host a task reaches, by its name alone, and one per host the store of host state keeps that the limiter holds no gate
for in memory. A block and what the limiter learned of a host outlive a restart of the server in that store
([Administration](administration.md#the-store-of-host-state)). Every answer holds host names and numbers only, never a
URL, a header or a body.

### GET /limits

| | |
|---|---|
| Response | `200 OK`, `{"hosts": [...]}`: each host the limiter holds, and each host its store keeps that it holds no gate for, by name, as below |
| | `400 Bad Request`: another method than `GET` and `DELETE`, or a path below a host. Empty body. |

A host:

| Field | Meaning |
|---|---|
| `host` | the host's name, in lower case |
| `limit` | the most requests in flight at once now |
| `inFlight` | the requests in flight |
| `waiting` | the requests waiting for a place or a start time |
| `spacingMillis` | the time between two starts |
| `pauseMillis` | how long the host is still paused, as a `Retry-After` asked; `0` when it is not |
| `block` | `null`, or the block in force: `why` (`BLOCKED` for a block page or a status the text says is a block, `REFUSED` for refusals), `endsInMillis` and `count`, the how many-th block of the host |
| `tasks` | the tasks that use the host |
| `tasksEnded` | those whose work on the host its blocks ended (`data.collector.limits.blocks-per-run`): each of their requests to it fails at once |
| `ceiling` | `null`, or the most requests at once a block left (half the limit at the block); it rises again `data.collector.limits.forget` after the last block |
| `stored` | `true` when the limiter holds no gate for the host and this is what its store keeps: `limit`, `block` and `ceiling` as kept, nothing in flight or waiting, no task; `false` for a host in memory |
| `share` | with a store several instances share ([Several instances of dc on one host](administration.md#several-instances-of-dc-on-one-host)): the requests at once of the host's budget this instance holds by its lease (`0` while it holds none), or `null` when it holds the whole budget (nothing is divided, the store is not shared, or the host is stored) |
| `instances` | the instances holding a lease on the host's budget at this instance's last renewal, itself counted; `1` when the store is not shared (this instance alone), `0` for a stored host |
| `fallback` | `true` while the store cannot be reached and the host is held to the safe share: one request at once |

A host no task uses is dropped from memory after `data.collector.limits.idle`, and shown from then as stored. The
health section `host-limits` holds the same.

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/limits
```

### GET /limits/{host}

| | |
|---|---|
| Response | `200 OK`, the host as above |
| | `404 Not Found`, `{"message": ...}`: the limiter holds nothing for the host, and its store keeps nothing of it |

### DELETE /limits/{host}

Clears the block in force of a host now, as its cool-down would: the next attempt to the host probes it, one at
once. The limit the block set stays, and a task whose work on the host its blocks ended stays ended. A block the store
of host state keeps is cleared there too, also for a host the limiter holds no gate for, so it does not come back
after a restart. The server logs it at INFO, by the host's name.

| | |
|---|---|
| Response | `200 OK`, the host as above, without its block |
| | `409 Conflict`, `{"message": ...}`: the host has no block in force |
| | `404 Not Found`, `{"message": ...}`: the limiter holds nothing for the host, and its store keeps nothing of it |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X DELETE -i localhost:9990/limits/www.example.no
```

## Health

### GET /health

The health report, as JSON. It is always answered with `200 OK`; the field `status` is `UP` or `DOWN`.

Query parameters are flags: only their presence counts, not their value.

| Parameter | Adds |
|---|---|
| `config` | `configuration`: every configuration key and value. Values of keys whose name contains `pass`, `pwd`, `secret`, `credential`, `token` or `encryption` (any case) are shown as `************`. |
| `contexts` | `contexts`: the registered controllers, their context paths and methods |
| `runtime` | `runtime`: available processors, free, max and total memory in MB |
| `threads` | `thread-info`: every thread by thread group, with state and stack trace |
| `all` | all of the above |

The sections, in the order they are written:

| Field | Shown | Content |
|---|---|---|
| `status` | always | `UP` when every resource that reports a state is up: the application is `RUNNING` and no running task's content stream is closed; else `DOWN` |
| `application` | always | `status` (`INITIALIZING`, `INITIALIZED`, `RUNNING`, `SHUTTING_DOWN`, `SHUTDOWN`), `host`, `port`, `since`, `now`, `uptime` |
| `worker-<taskId>` | one per running task | `status` (`RUNNING`), `worker-id`, `specificationId`, `name`, `started`, `duration`, `start-function`, `start-function-id`, `security`, `request-info`, `content-stream`, `thread-pool` |
| `worker-history` | always | the reports of finished tasks, newest first, with `status` `COMPLETED`, `CANCELED` or `FAILED` and `ended`; a `FAILED` report also has `failure-cause` (the stack trace) and `thread-dump`. The latest 25 reports are kept; once the list is full, the oldest is dropped. |
| `modules` | always | the `io.descoped*` modules on the module path with Maven group, artifact and version |
| `host-limits` | always | each host the tasks reach, by its name alone, as the host limiter holds it: `host`, `limit` (the most requests at once), `inFlight`, `waiting` (requests waiting for a place or a start time), `spacingMillis` (the time between two starts), `pauseMillis` (how long it is still paused, as its `Retry-After` asked; `0` when it is not), `block` (`null`, or the block in force: `why`, `BLOCKED` for a challenge page or `REFUSED` for refusals, `endsInMillis` and `count`), `tasks` (the tasks that use it), `tasksEnded` (those whose work on the host its blocks ended, `data.collector.limits.blocks-per-run`: each of their requests to it fails at once), `ceiling` (`null`, or the most at once a block left) and `stored` (`true` for a host the store of host state keeps that the limiter holds no gate for). No URL, no header and no body. A host no task uses is dropped from memory after `data.collector.limits.idle`. |
| `host-state-store` | always | the store of host state: `store` (`local`, the server's LMDB, or the name of a shared store such as `postgres`), `hosts` (the hosts it keeps; `-1` when they cannot be counted), `failures` (its reads and writes that failed since the server started, each logged at WARN; the limiter went on in memory), `shared` (`true` when several instances share it, each with a lease on a host's budget), `reachable` (`false` from a failed read or write of a shared store until one succeeds again), `fallback` (the hosts held to the safe share, one request at once, because the shared store cannot be reached) and `egress` (`data.collector.limits.egress`, empty when not set) |
| `configuration` | `config`, `all` | see above |
| `contexts` | `contexts`, `all` | see above |
| `runtime` | `runtime`, `all` | see above |
| `thread-info` | `threads`, `all` | see above |

A task's report (`worker-<taskId>`, and its copy in `worker-history`) is built from the events the engine sends
while the task runs, by an engine observer of that task only; the `content-stream` counts come from the content
store itself ([Architecture: health](architecture.md#health)).

`request-info.request-headers` lists the request headers the specification sets globally, with the values of secret
headers masked (see [Administration](administration.md#secrets-in-logs-messages-and-health)). `configuration` lists
every configuration key, each value masked.

| Status | When |
|---|---|
| `200 OK` | `GET /health` |
| `400 Bad Request` | Another method, or a path under `/health` other than `/health`, `/health/alive` and `/health/ready`. Empty body. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" 'localhost:9990/health'
curl -H "Authorization: Bearer $DC_TOKEN" 'localhost:9990/health?config&runtime'
curl -H "Authorization: Bearer $DC_TOKEN" 'localhost:9990/health?all'
```

Example while the Enhetsregisteret specification runs (abbreviated: `content-stream` and `modules` are shortened):

```json
{
  "status" : "UP",
  "application" : {
    "status" : "RUNNING",
    "host" : "0.0.0.0",
    "port" : 9990,
    "since" : "2026-11-20T09:12:03.512Z",
    "now" : "2026-11-20T09:13:41.077Z",
    "uptime" : "0 days, 0 hours, 1 minutes, 37 seconds, 565 millis"
  },
  "worker-019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60" : {
    "status" : "RUNNING",
    "worker-id" : "019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60",
    "specificationId" : "Enhetsregisteret",
    "name" : "Collect enhetsregiseret",
    "started" : "2026-11-20T09:13:02.441Z",
    "duration" : "0 days, 0 hours, 0 minutes, 38 seconds, 636 millis",
    "start-function" : "Feed",
    "start-function-id" : "enheter",
    "security" : {
      "ssl-bundle-name" : null
    },
    "request-info" : {
      "http-client-timeout-seconds" : 3600,
      "http-request-timeout-seconds" : 3600,
      "request-headers" : {
        "accept" : [ "application/json" ]
      },
      "request-count" : 212,
      "avg-requests-per-second" : 5.58,
      "last-request-duration-millis" : 143,
      "avg-request-duration-millis" : 151,
      "retry-on-failure-count" : 0,
      "prefetch-threshold" : 30,
      "prefetch-count" : 12,
      "expected-count" : 4240,
      "completed-count" : 4220
    },
    "content-stream" : {
      "topic" : "enhetsregister",
      "start-position" : "810034882",
      "last-position" : "923609016",
      "last-seen" : "2026-11-20T09:13:41.002Z",
      "published-position-count" : 4220
    },
    "thread-pool" : {
      "core-pool-size" : 20,
      "maximum-pool-size" : 20
    }
  },
  "worker-history" : [ ],
  "modules" : [ {
    "moduleName" : "io.descoped.dc.api",
    "groupId" : "io.descoped.dc",
    "artifactId" : "data-collector-api",
    "version" : "4.0.0"
  } ],
  "host-limits" : [ {
    "host" : "data.brreg.no",
    "limit" : 6,
    "inFlight" : 6,
    "waiting" : 9,
    "spacingMillis" : 24,
    "pauseMillis" : 0,
    "block" : null,
    "tasks" : 1,
    "tasksEnded" : 0,
    "ceiling" : null,
    "stored" : false,
    "share" : null,
    "instances" : 1,
    "fallback" : false
  } ],
  "host-state-store" : {
    "store" : "local",
    "hosts" : 1,
    "failures" : 0,
    "shared" : false,
    "reachable" : true,
    "fallback" : 0,
    "egress" : ""
  }
}
```

### GET /health/alive

| | |
|---|---|
| Parameters | none |
| Response | `200 OK`, empty body, whenever the server answers |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/health/alive
```

### GET /health/ready

| | |
|---|---|
| Parameters | none |
| Response | empty body |

| Status | When |
|---|---|
| `200 OK` | Every resource that reports a state is up: the application is `RUNNING`, and no running task's content stream is closed. |
| `503 Service Unavailable` | Otherwise. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/health/ready
```

## Ping

### /ping

Any request whose path starts with `/ping` is answered with `200 OK` and an empty body, whatever the method. It does
not touch any other part of the server.

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/ping
```

## Metrics

### GET /metrics

The Prometheus text format, version 0.0.4, from the default Prometheus `PrometheusRegistry`. The controller serves every
`GET` path that starts with `/metrics`.

| Parameter | In | Meaning |
|---|---|---|
| `name[]` | query, repeatable | Return only these metrics, named by the metric (`dc_client_request_duration`) or by one of its samples as written in the output (`dc_client_request_started_total`, `dc_client_request_duration_count`); a match returns the whole metric. Without it, everything is returned. |

| | |
|---|---|
| Response | `200 OK`, `Content-Type: text/plain; version=0.0.4; charset=utf-8` |
| Other methods | `400 Bad Request` |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/metrics
curl -H "Authorization: Bearer $DC_TOKEN" -g 'localhost:9990/metrics?name[]=dc_client_request_started_total&name[]=dc_client_request_duration_count'
```

The metric families are listed in [Administration: metrics and profiling](administration.md#metrics-and-profiling).

### GET /metrics/-/healthy

`200 OK` with the body `Exporter is Healthy.` and the same content type.

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/metrics/-/healthy
```

## Integrity check

An integrity check reads a topic from its first message until it reaches the topic's last message, found by its id (or
until no message arrives for `data.collector.integrityCheck.consumer.timeoutInSeconds`, 15 by default). It writes
every message id and position to an LMDB index in `<data.collector.integrityCheck.database.location>/<topic>`, then
reports the positions that occur more than once. One check per topic runs at a time. See
[Administration: integrity check and recovery](administration.md#integrity-check-and-recovery).

The topic is the path segment as given; it is used as a directory name under the LMDB location.

A check's summary:

| Field | Meaning |
|---|---|
| `topic` | the topic |
| `status` | `RUNNING` or `CLOSED` |
| `started` | when the check started |
| `ended` | when it ended; `1970-01-01T00:00:00Z` while it runs |
| `since` | time since `started` |
| `firstPosition` | the first position read |
| `lastPosition` | the topic's last position when the check started (or the last position read, when the topic reported none) |
| `currentPosition` | the last position read so far |
| `checkedPositions` | messages read |
| `averageCheckedPositionsPerSecond` | `checkedPositions` divided by the seconds since `started` |
| `duplicatePositions` | the number of messages at positions that occur more than once |
| `affectedPositions` | the number of positions that occur more than once |

### PUT /check-integrity/{topic}

Start a check. A previous index of the topic is deleted first.

| Status | When |
|---|---|
| `201 Created` | The check started. Empty body. |
| `409 Conflict` | A check of this topic is starting or running, or a recovery reads or writes the topic. |
| `400 Bad Request` | The path is not `/check-integrity/{topic}`, or the topic is not a topic name. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i localhost:9990/check-integrity/enhetsregister
```

### GET /check-integrity

List the checks: those held in memory since the server started, with their status, and one entry with status
`CLOSED` for every index directory under the LMDB location.

| | |
|---|---|
| Response | `200 OK`, `Content-Type: application/json`; `500` while the LMDB location does not exist (before the first check) |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/check-integrity
```

```json
[ {
  "topic" : "enhetsregister",
  "status" : "CLOSED"
} ]
```

### GET /check-integrity/{topic}

The summary of a check. A check held in memory (started since the server started) gives its live summary. For a
check known only from its index directory, the server tries to read `<LMDB location>/<topic>/report/summary.json`;
the summary class has no constructor Jackson can use, so reading it fails and the request ends with `500`.

| Status | When |
|---|---|
| `200 OK` | The summary of a check held in memory, as JSON. |
| `400 Bad Request` | No check of this topic is known, in memory or on disk. |
| `404 Not Found` | The check is known only on disk, and its directory has no `report/summary.json`. |
| `500 Internal Server Error` | The check is known only on disk, and `report/summary.json` exists (see above), or the LMDB location does not exist yet. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/check-integrity/enhetsregister
```

```json
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-11-20T09:20:11.204Z",
  "ended" : "2026-11-20T09:20:14.870Z",
  "since" : "0 days, 0 hours, 0 minutes, 9 seconds, 112 millis",
  "firstPosition" : "810034882",
  "lastPosition" : "999999999",
  "currentPosition" : "999999999",
  "checkedPositions" : 9980,
  "averageCheckedPositionsPerSecond" : 1108.89,
  "duplicatePositions" : 2,
  "affectedPositions" : 1
}
```

### GET /check-integrity/{topic}/full

The summary followed by `duplicates`: an array with one object per duplicated position, mapping the position to the
ids of its messages in time order. The server writes this document once to `<LMDB location>/<topic>/report/<topic>.json`
and streams that file on later requests.

| Status | When |
|---|---|
| `200 OK` | `Content-Type: application/json`. |
| `400 Bad Request` | No check of this topic is known, or the path is not `/check-integrity/{topic}/full`. |
| `500 Internal Server Error` | The check is still running (its report does not exist yet), or it is known only on disk (the summary cannot be read back, as for `GET /check-integrity/{topic}`), or the LMDB location does not exist yet. |

`GET` paths under `/check-integrity/` that end in `full` are handled here, so a topic whose name ends in `full` cannot
be read with `GET /check-integrity/{topic}`.

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/check-integrity/enhetsregister/full
```

```json
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-11-20T09:20:11.204Z",
  "ended" : "2026-11-20T09:20:14.870Z",
  "since" : "0 days, 0 hours, 0 minutes, 9 seconds, 112 millis",
  "firstPosition" : "810034882",
  "lastPosition" : "999999999",
  "currentPosition" : "999999999",
  "checkedPositions" : 9980,
  "averageCheckedPositionsPerSecond" : 1108.89,
  "duplicatePositions" : 2,
  "affectedPositions" : 1
 ,"duplicates" : [ {
      "915933149" : [ "019aa1d3-0b52-7c11-8a3e-2f4b6d8e1a90", "019aa1d4-5e71-7f02-9b44-7c1d2e3f4a5b" ]
    } ]
}
```

The layout (the comma before `duplicates`, the indentation) is as the server writes it.

### DELETE /check-integrity/{topic}

Stop a running check. The check stops reading, writes its report and summary, and ends as `CLOSED`.

| Status | When |
|---|---|
| `200 OK` | The check was asked to stop; one that is still starting stops as soon as it has started. Empty body. |
| `400 Bad Request` | No check of this topic is running. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X DELETE -i localhost:9990/check-integrity/enhetsregister
```

## Recovery

Recovery copies a topic to a new topic, using the index an integrity check built for the source topic. It reads the
source topic from its first message and copies each message, unchanged, to the target topic, publishing in batches of
1 000 positions. It stops after one message, the stop message, which it finds in the index: it walks the duplicated
positions in index key order, takes the first message (oldest id) of each, keeps the oldest found so far, and ends the
walk at the first position whose first message is not older. Afterwards recovery reads the target topic from the time of
the last copied message and writes the positions it finds to `<LMDB location>/<target>/report/tail-report.json` (the
post-check).

The index must hold at least one duplicated position. Without one there is no stop message, and recovery fails before
it copies anything (`IllegalStateException`: the index has no duplicate position to recover to); the failure is
logged and the summary shows `FAILED` with no copied positions.

The target topic is written through a second content store with the same configuration, except that every
`rawdata.encryption.*` key is removed, so already encrypted content is not encrypted twice, and `local-temp-folder` gets the suffix `-recovery`. See
[Administration: integrity check and recovery](administration.md#integrity-check-and-recovery).

The path parameters are used as given.

### PUT /recovery/{topic}?toTopic={target}

Start a recovery of `topic` into `target`.

| Parameter | In | Meaning |
|---|---|---|
| `topic` | path | the source topic; it must have an index from an integrity check |
| `toTopic` | query, required | the target topic |

| Status | When |
|---|---|
| `201 Created` | The recovery started. Empty body. |
| `409 Conflict` | A recovery of this source topic is starting or running, or an integrity check or another recovery has the source or the target topic. |
| `400 Bad Request` | `toTopic` is missing, either topic is not a topic name, the LMDB location does not exist, or the request fails otherwise. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i 'localhost:9990/recovery/enhetsregister?toTopic=enhetsregister-recovered'
```

### GET /recovery

The names of the index directories under the LMDB location, that is the topics that can be recovered (and targets of
earlier recoveries, which get a `report` directory there).

| Status | When |
|---|---|
| `200 OK` | `Content-Type: application/json`, an array of names. |
| `400 Bad Request` | The LMDB location cannot be listed. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/recovery
```

```json
[ "enhetsregister" ]
```

### GET /recovery/{topic}

The summary of the recovery of `topic` started since the server started.

| Status | When |
|---|---|
| `200 OK` | `Content-Type: application/json`, the summary. |
| `400 Bad Request` | No recovery of this topic is known. |

| Field | Meaning |
|---|---|
| `status` | `RUNNING`, `COMPLETED`, or `FAILED` when the recovery ended with a failure |
| `started`, `ended`, `since` | start, end (`1970-01-01T00:00:00Z` while running) and time since start |
| `startPosition`, `lastPosition` | the first position in the index, and the position the copy stops after |
| `currentPosition` | the last position read |
| `indexDatabasePath` | the index directory of the source topic, as a `file:` URI |
| `sourceTopic`, `targetTopic` | the topics |
| `bufferedPositions` | positions copied but not yet published |
| `copiedPositions` | positions published to the target topic |
| `averageCopiedPositionsPerSecond` | `copiedPositions` divided by the seconds since `started` |
| `postCheckFromTimestamp`, `postCheckStartPosition`, `postCheckLastPosition`, `postCheckCheckedPositions` | the post-check of the target topic |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/recovery/enhetsregister
```

```json
{
  "status" : "COMPLETED",
  "started" : "2026-11-20T09:31:05.017Z",
  "ended" : "2026-11-20T09:31:07.388Z",
  "since" : "0 days, 0 hours, 0 minutes, 4 seconds, 902 millis",
  "startPosition" : "810034882",
  "currentPosition" : "915933149",
  "lastPosition" : "915933149",
  "indexDatabasePath" : "file:///opt/dc/lmdb/enhetsregister/",
  "sourceTopic" : "enhetsregister",
  "targetTopic" : "enhetsregister-recovered",
  "bufferedPositions" : 0,
  "copiedPositions" : 6120,
  "averageCopiedPositionsPerSecond" : 1530.0,
  "postCheckFromTimestamp" : "2026-11-20T09:13:22.817Z",
  "postCheckStartPosition" : "915933149",
  "postCheckLastPosition" : "915933149",
  "postCheckCheckedPositions" : 1
}
```

### DELETE /recovery/{topic}

Stop a running recovery.

| Status | When |
|---|---|
| `200 OK` | The recovery was asked to stop; one that is still starting stops as soon as it has started. Empty body. |
| `404 Not Found` | No recovery of this topic is running. |

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X DELETE -i localhost:9990/recovery/enhetsregister
```

## Test facility: the mock data API

`data-collector-testutils` has a controller with the context path `/api` that serves generated feed data (for example
`/api/events`) to tests. It is registered only when testutils is on the class path, as in the embedded test servers of
the module tests. It is not in the server image, where `/api` is answered with `404`.
