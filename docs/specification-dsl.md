# Specification DSL

A specification tells Data Collector (dc) how to page through an HTTP API and what to write to the content stream. It
is a tree of nodes: functions that make HTTP requests, steps that split and query the responses, and nodes that store
and publish content. A specification is written in JSON or YAML, or built in Java with the builders in
`io.descoped.dc.api.Builders`. This document is the reference for every node type, the expression language and position
handling, as the 3.0 code implements them.

Related documents: [architecture](architecture.md) (engine and content stream), [developer guide](developer-guide.md)
(embedding the engine, the HTTP client, content store connectors, extending the server),
[getting started](getting-started.md), [REST API](rest-api.md) (running a specification as a task with `PUT /tasks`)
and [administration](administration.md) (configuration keys, certificate bundles).

## Contents

- [Specification](#specification)
- [Serialization](#serialization)
- [How a specification runs](#how-a-specification-runs)
- [Node reference](#node-reference)
  - [Configuration nodes](#configuration-nodes)
  - [Function nodes](#function-nodes)
  - [Step nodes](#step-nodes)
  - [Conditions](#conditions)
  - [Response validators and retry](#response-validators-and-retry)
  - [Request bodies](#request-bodies)
  - [Queries](#queries)
- [Expression language](#expression-language)
- [Positions and the content stream](#positions-and-the-content-stream)
- [Configuration keys that affect a specification](#configuration-keys-that-affect-a-specification)
- [Worked example](#worked-example)
- [Further examples](#further-examples)

## Specification

A specification has an id, a name, the id of the function to start with, a list of configuration nodes and a map of
functions.

```json
{
  "type": "Specification",
  "id": "TEST",
  "name": "paging",
  "startFunctionId": "page-loop",
  "configure": [ { "type": "SpecificationContext" } ],
  "functions": { "page-loop": { "type": "Paginate", "id": "page-loop" } }
}
```

| Field | Required | Description |
|---|---|---|
| `type` | yes | `Specification`. |
| `id` | yes | Specification id. The server allows one running task per specification id. |
| `name` | yes | Display name. |
| `startFunctionId` | yes | Id of the function the worker runs first. If no function has this id, building the worker fails with a `PlanException` whose diagnostic has the code `specification.no-start-function`. |
| `configure` | no | List of configuration nodes: `SpecificationContext` and `Security`. |
| `functions` | yes | Map of function nodes (`Paginate`, `Get`, `Post`, `Put`, `Delete`). The node's `id` field is what identifies it; the map key is not read (`NodeBuilderDeserializer`). Use the id as the key. |

In Java, `Specification.start(id, name, startFunctionId)` returns a `SpecificationBuilder`:

| Method | Description |
|---|---|
| `configure(ConfigurationBuilder)` | Adds a configuration node (`context()` or `security()`). |
| `function(NodeWithIdBuilder)` | Adds a function, keyed by its id. |
| `end()` | Builds the `Specification`: configuration nodes first, then every function. An `Execute` that points to an id not in `functions`, and functions that execute each other in a cycle, are built as written; the compile refuses them when the start function reaches them (`execute.unknown-function`, `execute.cycle`, see [the plan](architecture.md#the-plan)). The built `Specification` is immutable: a run never writes to it, so one object can be run many times, also by several workers at once. |
| `get(String id)` | Returns the builder of a function. |
| `serialize()` / `serializeAsYaml()` | See [Serialization](#serialization). |

When a specification has no `SpecificationContext`, `end()` adds one with topic `topic`, and adds an empty
`Security`. When a `SpecificationContext` is present but sets no topic, and the worker sets none either
(`Worker.WorkerBuilder.topic`), building the worker fails with `Topic is NOT configured!`; the server refuses such a
specification with the diagnostic `specification.no-topic` ([REST API](rest-api.md#put-tasks)). A topic given to the worker
replaces the specification's for the whole run: the run reads its resume marks from it and publishes to it.

## Serialization

| Direction | Entry point | Format |
|---|---|---|
| Read | `Specification.deserialize(String source)` returns a `SpecificationBuilder` | JSON or YAML. The source is read with a Jackson YAML mapper and `NodeBuilderDeserializer`. |
| Read | `Specification.deserialize(String source, Class<R> builderClass)` | Same, for another builder class. |
| Write | `SpecificationBuilder.serialize()` | Pretty-printed JSON. |
| Write | `SpecificationBuilder.serializeAsYaml()` | YAML. |
| Write | `NodeBuilder.serialize()`, `LeafNodeBuilder.serialize()` | Pretty-printed JSON of a single node. |
| Write | `NodeBuilder.serializeAsYaml()` | YAML of a single node. |

The server reads the body of `PUT /tasks` and of `POST /specifications/validate` with `Specification.deserialize`
and `end()` (`SpecificationBody`); a body it cannot read is refused with the diagnostic `specification.unreadable`,
whose message never shows the body ([REST API](rest-api.md#put-tasks)). The test
`ExampleSpecificationsTest` reads and builds every file in `examples/specs` and the server's `page-test.json` the same
way.

Rules of the reader (`NodeBuilderDeserializer`):

- Every node has a `type`. The value is matched against `BuilderType` without regard to case. A missing `type` fails
  with `Error resolving node: <path>`; an unknown `type` fails with a `NullPointerException`.
- Only the fields listed in this document are read. Other fields are ignored.
- Values in `SpecificationContext.variables` may be integers, booleans, strings or `null`. Other JSON types (for
  example a decimal number or an integer too large for `int`) fail with `The context variable type is not supported`.
- Values in `SpecificationContext.globalState`, `Paginate.variables`, `JwtIdentity.headerClaims` and
  `JwtIdentity.claims` must be strings; any other value is read as `null`.
- Values in `AddContent.state` may be integers, booleans or strings.
- Header values in `requestHeaders` may be integers, booleans or strings; they are sent as text.

The JSON `type` names are: `Specification`, `SpecificationContext`, `Security`, `JwtIdentity`,
`JwtIdentityTokenBodyPublisherProducer`, `Paginate`, `ForEach`, `Sequence`, `NextPage`, `Parallel`, `Execute`,
`Process`, `QueryBody`, `QueryEval`, `QueryXPath`, `QueryJsonToken`, `QueryXmlToken`, `QueryJqPath`, `QueryRegEx`,
`ConditionWhenVariableIsNull`, `ConditionWhenExpressionIsTrue`, `AddContent`, `Publish`, `Get`, `Post`, `Put`,
`Delete`, `HttpStatusRetryWhile`, `HttpStatusValidation`, `BodyPublisher`, `StringBodyPublisherProducer`,
`HttpResponseBodyContains` and `Console`.

## How a specification runs

The `Worker` (`data-collector-core`) builds the specification, then runs the start function. Each node type has a
handler in `io.descoped.dc.core.handler`, found in the table of `Handlers`. Handlers pass an `ExecutionContext` to each
other. It holds:

- **variables**: named values that expressions read. They come from the `SpecificationContext`, from the worker
  (`Worker.WorkerBuilder.variable`), from `Paginate.variables`, from `NextPage` outputs, from `Parallel.variables`, from
  `Execute.inputVariables`, and from processors.
- **state**: internal values passed between handlers, such as the current `Response` and the current page entry.
- **global state**: values shared by the whole run, such as `global.topic`.

When the run starts, before the start function runs, the worker evaluates the variables the `SpecificationContext`
declares, once each, in the written order. A text that holds an expression becomes the value of its first `${...}`,
with its type (a number stays a number); any other value, text or not, is kept as it is. An expression reads the
variables written before it with their evaluated values (a later one reads an earlier one), the variables given to the
worker, `ENV`, the functions and `contentStream` on the run's topic. The evaluated values are the variables of the
run's first context, so every node sees the value, not the written text. A variable given to the worker
(`Worker.WorkerBuilder.variable`) is a value: it is used as it is and never evaluated, and it wins over the
specification's variable of the same name for the whole run, which is then not evaluated at all. An evaluation that
fails fails the run before any request, with an `EvaluationException` that names the variable and shows no value.

Flow node handlers (`AbstractNodeHandler`) first lay the `SpecificationContext` under their input: its global state is
added, and values already in the input win. Its headers are not laid: each HTTP request fills them
([Get](#get)). The specification itself is not written to.

An HTTP function (`Get`, `Post`, `Put`, `Delete`) makes one request, validates the response, then runs its `pipes` in
order on the response. Each step sees the variables produced by the steps before it. If a step throws, the function
fails there and the remaining steps are not run; an end of stream raised by `Sequence` is not a failure: it ends the
steps and marks the page as the last one (`OperationHandler.handleResponse`). The function returns every variable its steps
produced.

A typical specification has this shape:

```text
Paginate                      loops over pages
└── Execute → Get             fetches one page
    ├── Sequence              lists the positions on the page
    ├── NextPage              computes the variables for the next page
    └── Parallel              for each entry on the page, concurrently
        ├── AddContent        buffers the entry under its position
        ├── Execute → Get     fetches a related document
        │   └── AddContent    buffers that document under the same position
        └── Publish           publishes the position
```

## Node reference

The table lists every node type, its Java builder and where it may appear.

| JSON `type` | Java builder (`Builders.*` unless noted) | May appear in | Handler |
|---|---|---|---|
| `Specification` | `Specification.start(id, name, startFunctionId)` | root | `Worker` |
| `SpecificationContext` | `context()` | `configure` | none (configuration) |
| `Security` | `security()` | `configure` | none (configuration) |
| `JwtIdentity` | `jwt(id, headerClaims(), claims())` | `Security.identities` | none (read by `JwtTokenBodyPublisherProducerHandler`) |
| `Paginate` | `paginate(id)` | `functions` | `PaginateHandler` |
| `Get` | `get(id)` | `functions` | `GetHandler` |
| `Post` | `post(id)` | `functions` | `PostHandler` |
| `Put` | `put(id)` | `functions` | `PutHandler` |
| `Delete` | `delete(id)` | `functions` | `DeleteHandler` |
| `Execute` | `execute(functionId)` | `Paginate.iterate`, `pipes` | `ExecuteHandler` |
| `Sequence` | `sequence(splitQuery).expected(query)` | `pipes` of an HTTP function | `SequenceHandler` |
| `NextPage` | `nextPage()` | `pipes` of an HTTP function | `NextPageHandler` |
| `Parallel` | `parallel(splitQuery)` | `pipes` | `ParallelHandler` |
| `ForEach` | `forEach(splitQuery)` | `pipes` | `ForEachHandler` |
| `Process` | `process(String)`, `process(Class)` | `pipes` | `ProcessHandler` |
| `Console` | `console()` | `pipes` | `ConsoleHandler` |
| `AddContent` | `addContent(positionExpression, contentKey)` | `pipes` | `AddContentHandler` |
| `Publish` | `publish(positionExpression)` | `pipes` | `PublishHandler` |
| `ConditionWhenVariableIsNull` | `whenVariableIsNull(name)` | `Paginate.until` | `WhenVariableIsNullHandler` |
| `ConditionWhenExpressionIsTrue` | `whenExpressionIsTrue(expression)` | `Paginate.until` | `WhenExpressionIsNotTrueHandler` |
| `HttpStatusValidation` | `status()` | `responseValidators` | `HttpStatusValidationHandler` |
| `HttpResponseBodyContains` | `bodyContains(query, literal)` | `HttpStatusValidation.success` | `BodyContainsHandler` |
| `HttpStatusRetryWhile` | `statusCode().is(code, unit, amount)` | `Get.retryWhile` | `HttpStatusRetryWhileHandler` |
| `BodyPublisher` | `bodyPublisher()` | `Post.bodyPublisher`, `Put.bodyPublisher` | `BodyPublisherHandler` |
| `StringBodyPublisherProducer` | `bodyPublisher().plainText(String)` or `.urlEncoded(String)` | `BodyPublisher` | `StringBodyPublisherProducerHandler` |
| `JwtIdentityTokenBodyPublisherProducer` | `jwtToken()` | `BodyPublisher` | `JwtTokenBodyPublisherProducerHandler` |
| `QueryXPath` | `xpath(expression)`, `.bind(name)`, `.bind(name, variable)` | query positions | `XPathHandler` |
| `QueryJqPath` | `jqpath(expression)`, `.bind(name)`, `.bind(name, variable)` | query positions | `JqPathHandler` |
| `QueryRegEx` | `regex(query, expression)` | query positions | `RegExHandler` |
| `QueryEval` | `eval(expression)`, `eval(query, bindTo, expression)` | query positions | `EvalHandler` |
| `QueryBody` | `body()` | query positions | `BodyHandler` |
| `QueryJsonToken` | `jsonToken()` | `Sequence.splitQuery`, `Parallel.splitQuery` | `JsonTokenHandler` |
| `QueryXmlToken` | `new XmlTokenBuilder()` (no `Builders` method) | `Sequence.splitQuery`, `Parallel.splitQuery` | `XmlTokenHandler` |

There is no JSONPath node; JSON is queried with jq expressions (`QueryJqPath`).

### Configuration nodes

#### SpecificationContext

Global values for the whole specification (`SpecificationContextBuilder`).

| JSON field | Java method | Description |
|---|---|---|
| `variables` | `variable(name, value)` | Variables available to every node. String values that contain `${...}` are evaluated once, when the run starts, in the written order (see [How a specification runs](#how-a-specification-runs) and [Expression language](#expression-language)). A variable given to the worker of the same name wins and is not evaluated. |
| `globalState` | `globalState(key, value)` | Global state. The engine reads one key: `global.topic`, the name of the content stream topic. |
| (in `globalState`) | `topic(name)` | Sets `global.topic`. |
| `headers` | `header(name, value)` | Map of header name to a list of values. Sent with every HTTP request, before the function's own `requestHeaders`. Each value is a template, filled at each request in the request's scope, as a value of `requestHeaders` is. |

```json
{
  "type": "SpecificationContext",
  "variables": {
    "baseURL": "https://data.brreg.no/enhetsregisteret/api",
    "nextPosition": "${contentStream.lastOrInitialPosition(1)}"
  },
  "globalState": { "global.topic": "enhetsregister" },
  "headers": { "accept": [ "application/json" ] }
}
```

#### Security

Client certificate and identities (`SecurityBuilder`).

| JSON field | Java method | Description |
|---|---|---|
| `bundleName` | `sslBundleName(name)` | Name of the certificate bundle used for TLS client authentication (business certificate). The worker sets the HTTP client's SSL context and trust manager from this bundle. An unknown name fails with `Unable to resolve certificate bundle`. Bundles are loaded from directories that contain a `secret.properties` file, named after the directory, or from the business SSL resource; see [administration](administration.md). |
| `identities` | `identity(IdentityBuilder)` | List of identities. The only identity type is `JwtIdentity`. |

#### JwtIdentity

A JWT signing identity, used by `JwtIdentityTokenBodyPublisherProducer` to build a JWT grant, for example for
Maskinporten (`JwtIdentityBuilder`, `JwtHeaderClaims`, `JwtClaims`).

| JSON field | Java | Description |
|---|---|---|
| `id` | first argument of `jwt(...)` | Id that `JwtIdentityTokenBodyPublisherProducer.identityId` refers to. |
| `headerClaims.alg` | `headerClaims().alg("RS256")` | Written to the JWT header `alg`. |
| `headerClaims.sslBundleName` | `headerClaims().x509CertChain(bundleName)` | Certificate bundle that holds the signing key. |
| `claims.issuer` | `claims().issuer(...)` | JWT `iss`. Expressions are evaluated. |
| `claims.audience` | `claims().audience(...)` | JWT `aud`. Not evaluated. |
| `claims.timeToLiveInSeconds` | `claims().timeToLiveInSeconds(...)` | Seconds until `exp`. Expressions are evaluated. Required. |
| `claims.<name>` | `claims().claim(name, value)` | Any other claim, for example `scope` or `resource`. Not evaluated. |

What `JwtTokenBodyPublisherProducerHandler` does:

- It signs with RSA SHA-256 (`Algorithm.RSA256`) using the key pair of the bundle named in `sslBundleName`. The value of
  `alg` is only written to the header.
- The header has `alg` and `x5c`; `x5c` holds the bundle's certificates, which must be valid at signing time.
- It sets `iss`, `aud`, `iat` (now), `exp` (now plus `timeToLiveInSeconds`) and `jti` (a random UUID).
- It also adds every entry of `claims` as a claim with its literal value, including `issuer`, `audience` and
  `timeToLiveInSeconds`.
- It fills `issuer` and `timeToLiveInSeconds` as templates over the context's variables as they are, and evaluates no
  variable: a variable the `SpecificationContext` declares holds the value it was evaluated to when the run started,
  until the run gives it another (a response, an `Execute` input, a `Paginate`), and a variable given to the worker is
  its value as given.

```json
{
  "type": "Security",
  "identities": [ {
    "type": "JwtIdentity",
    "id": "maskinporten",
    "headerClaims": { "alg": "RS256", "sslBundleName": "ssb-test-certs" },
    "claims": {
      "audience": "https://ver2.maskinporten.no/",
      "issuer": "${clientId}",
      "scope": "altinn:serviceowner/instances.read",
      "timeToLiveInSeconds": "${jwtGrantTimeToLiveInSeconds}"
    }
  } ]
}
```

### Function nodes

Functions are the nodes in `functions`. They have an `id` and are the targets of `Execute`.

#### Paginate

Fetches pages until a condition holds, prefetching the next page while the current one is processed
(`PaginateHandler`, `PaginationLifecycle`, `PrefetchAlgorithm`).

| JSON field | Java method | Required | Description |
|---|---|---|---|
| `id` | `paginate(id)` | yes | Function id. |
| `variables` | `variable(name, expression)` | yes (may be `{}`) | Variables set on each page's input. See below. |
| `iterate` | `iterate(execute(...))` | yes | List of `Execute` nodes, run in order for each page. |
| `threshold` | `prefetchThreshold(int)` | yes | Prefetch threshold, in positions. See [Prefetch](#prefetch). |
| `until` | `until(condition)` | yes | Condition that ends the loop. |
| `addPageContent` | `addPageContent(positionVariable)` | no | When `true`, the whole response of each page request is written to the topic `<topic>-pages`. |
| `positionVariable` | (argument of `addPageContent`) | with `addPageContent` | Variable whose value is the position of the page document. |

At start, `PaginateHandler` does not evaluate the specification's variables, which were evaluated when the run
started. It fetches the first page and keeps fetching
pages until one of these happens:

- the `until` condition is true after a page;
- a `Sequence` finds no entries on a page (end of stream);
- the task is cancelled, or the worker's iteration limit (`Worker.WorkerBuilder.stopAtNumberOfIterations`) is reached.

For each page and each `iterate` target, the handler copies the input and, for each entry of `variables`:

- if the variable is not already set, sets it to the text of the entry;
- if the entry has the form `${name}` and `name` is a variable in the input, sets it to the value of `name`.

`Paginate` variables are therefore aliases, such as `"fromPosition": "${nextPosition}"`. A longer expression in this map
is not evaluated here.

The next page starts from the output of the previous page, which holds the variables that the page's `NextPage`
produced.

With `addPageContent`, the response body of the first request made by each `iterate` target is the page's document.
It is written to `<topic>-pages`, with content key `page`, at the position given by the value of `positionVariable`,
when the page is complete: every entry of it, and of every page before it, is published. A page that fails, has no
entries or is still in flight when the run stops is not written. If the variable has no value, the request fails with
`Unable to resolve position`.

#### Get

Makes an HTTP GET request (`GetBuilder`, `GetHandler`, `OperationHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `id` | `get(id)` | Function id. |
| `url` | `url(String)` | Request URL. Expressions are evaluated. Required. |
| `requestHeaders` | `header(name, value)` | Map of header name to a list of values. Expressions in the values are evaluated. |
| `retryWhile` | `retryWhile(statusCode().is(...))` | List of `HttpStatusRetryWhile`. Only the first entry is used. |
| `responseValidators` | `validate(status()...)` | List of `HttpStatusValidation`. When the list is empty, the builder adds `status().success(200)`. |
| `pipes` | `pipe(NodeBuilder)` | Steps run on the response, in order. |
| `returnVariables` | `returnVariables(String...)` | Names of the variables a page hands back to `Paginate`. See below. |

`returnVariables` names the variables that `PaginationLifecycle` uses to check the `until` condition after a page. Their
values are taken from the page's `NextPage` outputs. The list does not filter the function's output: all variables
produced by the steps are returned.

When a `Sequence` in `pipes` splits with `QueryJsonToken` or `QueryXmlToken`, `GetHandler` writes the response body to a
temporary file (`TempFileBodyHandler`) so that `Sequence` and `Parallel` can stream it. The file belongs to that
request: a request in its steps (an `Execute` from a `Parallel` entry) reads its own response.

Request handling, common to all HTTP functions (`OperationHandler`):

- The headers of the `SpecificationContext` are added first, then the function's `requestHeaders`. A header that both
  have is sent with both values, the specification's first. When the specification has no headers, the headers given
  to the worker (`Worker.WorkerBuilder.header`) are added instead: they are values, sent as written, and the two sets
  are not merged.
- The URL and the values of both sets of headers are evaluated as templates, in the request's scope.
- The request waits at most `data.collector.http.request.timeout.seconds` for a response (default 15).
- A request that fails, including a response that fails validation, is tried up to
  `data.collector.http.request.retryCount` times in all (default 3). If no attempt succeeds, the function fails with
  `No response received`, and the failure of the last attempt is its cause. This holds with `retryWhile` too: a
  response the rule no longer matches still has to pass validation.

#### Post and Put

Make an HTTP POST or PUT request (`PostBuilder`/`PutBuilder`, `PostHandler`/`PutHandler`). Fields as `Get`, without
`retryWhile`, plus:

| JSON field | Java method | Description |
|---|---|---|
| `bodyPublisher` | `data(bodyPublisher()...)` | Request body. Without it, the request has no body. See [Request bodies](#request-bodies). |

`requestHeaders` are read and sent for `Post`, `Put` and `Delete` as they are for `Get`, after the headers from the
`SpecificationContext`.

#### Delete

Makes an HTTP DELETE request (`DeleteBuilder`, `DeleteHandler`). Fields: `id`, `url`, `responseValidators`, `pipes`,
`returnVariables`. Java also has `header(name, value)`, with the same limit as `Post`.

### Step nodes

Steps appear in `pipes` (and `Execute` also in `Paginate.iterate`).

#### Execute

Runs another function (`ExecuteBuilder`, `ExecuteHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `executeId` | `execute(functionId)` | Id of the function to run. Required. |
| `inputVariables` | `inputVariable(name, query)` | Variables computed with a query before the call. |
| `requiredInputs` | `requiredInput(name)` | Variables that must be set when the function is called; otherwise the step fails with `Required input variable: '<name>' NOT found!`. |

Each input variable query is evaluated as a string. Inside `Parallel` or `ForEach` it runs on the current entry;
otherwise it runs on the current response body. The queries run in order, and each sees the variables set by the
previous ones. The target function gets a copy of the current context plus these variables, and its output is the
output of `Execute`.

#### Sequence

Lists the positions on a page (`SequenceBuilder`, `SequenceHandler`).

| JSON field | Java | Description |
|---|---|---|
| `splitQuery` | `sequence(query)` | Query that splits the response into entries. Required. |
| `expectedQuery` | `.expected(query)` | Query run on each entry; its string result is the entry's position. Required. |

The positions, in document order, are registered as expected positions with the worker's `BufferedReordering`, and
their number is reported to the prefetch algorithm. If the page has no entries, `Sequence` raises end of stream and the
page is the last one.

#### NextPage

Computes the variables for the next page (`NextPageBuilder`, `NextPageHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `outputs` | `output(name, query)` | Map of variable name to a query. Each query is evaluated as a string on the response body. Required. |

Each output becomes a variable in the function's output and a next-position value for `Paginate`. A `QueryJqPath` or
`QueryRegEx` that finds nothing gives `null`; a `QueryXPath` that matches nothing fails the step.

#### Parallel

Runs steps for each entry of the response, concurrently (`ParallelBuilder`, `ParallelHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `splitQuery` | `parallel(query)` | Query that splits the response into entries. Required. Must be `QueryXPath`, `QueryJqPath`, `QueryJsonToken` or `QueryXmlToken`. |
| `variables` | `variable(name, query)` | Variables computed with a query on each entry, as strings. Required (may be `{}`). |
| `pipes` | `pipe(NodeBuilder)` | Steps run for each entry, in order. |

For each entry the handler evaluates `variables`, then runs `pipes` as one task on the worker thread pool. Steps of one
entry run in order and see the variables produced by earlier steps. Different entries run concurrently. When an entry
fails, the page is marked as failed, entries that start after that do nothing, and the failure ends the run.

With `data.collector.parallel.queueBuffer.threshold` set to N, the handler waits for every N scheduled entries to
complete before it schedules more. With `QueryJsonToken` it streams entries from the temporary file and waits after
every 1000 entries.

#### ForEach

Runs steps for each item of a list inside the current entry or response, one item at a time (`ForEachBuilder`,
`ForEachHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `splitQuery` | `forEach(query)` | Query that splits the current entry (inside `Parallel`) or the response body into items. Required. |
| `pipes` | `pipe(NodeBuilder)` | Steps run for each item, in order. |

`ForEachHandler` treats the items as JSON nodes, so the split query must be `QueryJqPath`. The split query is evaluated
without the current variables, so a binding on it, or on a query under it, refuses the specification
(`query.binding-out-of-scope`, see [A wrong query](#a-wrong-query)). Steps run on the calling thread, and their output
is discarded: `ForEach` returns no variables.

#### Process

Runs a Java `io.descoped.dc.api.Processor` (`ProcessBuilder`, `ProcessHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `processor` | `process(String)`, `process(Class)` | The name of an `io.descoped.dc.api.ProcessorProvider`; in Java, from a class no provider registers, the class's qualified name. |
| `requiredOutputs` | `output(name)` | Variables the processor is expected to return. |

A `Process` node names its processor and holds no class: the reader refuses `processorClass`, and no class is
loaded by a name from a specification. A provider is a service (`provides io.descoped.dc.api.ProcessorProvider with
...` in its `module-info.java`, and `META-INF/services`) whose `name()` and `processorClass()` register a processor on
the server's module path or class path. In Java, `process(Class)` builds a node that names the class's provider when
a provider registers the class, and else the class's qualified name; a run finds that name only when the class is
registered on the worker with `WorkerBuilder.processor(Class)`. Such a specification is written as JSON only when a
provider registers the class. The worker resolves the name of every `Process` its start function reaches once, when
it is built, among the providers and the registered classes; a name that is neither fails the build
(`No processor is named '...': ...`, an `UnresolvedNameException` with the code `process.unknown-processor`, which the
server answers with that diagnostic). `ProcessHandler` creates the processor with
`ObjectCreator.newInstance`, which fills constructor parameters from the worker's services, and calls
`process(ExecutionContext)` with the current context and response. The step fails with `A variable is missing!` when
any of `requiredOutputs` is not among the processor's output variables; an empty list passes.

#### Console

Logs the current state (`ConsoleBuilder`, `ConsoleHandler`). No fields. At log level DEBUG it logs the response status
and URL (query values masked), all variables (the values of those whose names are secret masked, as for headers) and the
current body (the entry inside `Parallel`, else the response body).

#### AddContent

Buffers content in the content store under a position (`AddContentBuilder`, `AddContentHandler`).

| JSON field | Java | Description |
|---|---|---|
| `positionVariableExpression` | first argument of `addContent(...)` | Expression for the position, for example `${position}`. Evaluated as a single expression; the result must be a string. |
| `contentKey` | second argument of `addContent(...)` | Name of the content under the position, for example `entry`. Expressions are evaluated. |
| `state` | `storeState(key, value)` | Map stored in the content's metadata. Keys with `${...}` are evaluated as a single expression; string values are evaluated as templates. Used only when the content is the page entry. |

What is stored depends on where the step runs:

- Directly in `Parallel.pipes`: the current page entry, with its `state` (`bufferPaginationEntryDocument`).
- In the `pipes` of a function reached through an `Execute` in `Parallel`, or in `ForEach.pipes`: the body of the
  current response (`bufferDocument`); directly in `ForEach.pipes` that is the whole response, not the item. `state`
  is not stored.

`AddContent` needs one of these: outside them there is no entry to store and the step fails.

#### Publish

Publishes a position to the content stream (`PublishBuilder`, `PublishHandler`).

| JSON field | Java | Description |
|---|---|---|
| `positionVariableExpression` | `publish(positionExpression)` | Expression for the position. Evaluated as a single expression; the result must be a string. |

If the content store holds content for the position, the position is marked as completed. Positions are published in
the order `Sequence` expected them; see [Publishing order](#publishing-order). If no content was added for the
position, `Publish` does nothing.

### Conditions

Conditions end a `Paginate` loop. They are evaluated after each page, on the page's output, and again by
`PaginationLifecycle` with only the page's `returnVariables` set, each with its value from `NextPage`.

| JSON `type` | Java | Field | True when |
|---|---|---|---|
| `ConditionWhenVariableIsNull` | `whenVariableIsNull(name)` | `identifier`: a variable name | The variable is not set or is `null`. |
| `ConditionWhenExpressionIsTrue` | `whenExpressionIsTrue(expression)` | `identifier`: an expression | The expression evaluates to `true`. It must contain `${...}` and return a boolean. |

Because of the second check, the variable a condition reads must be listed in the page function's `returnVariables`
and set by its `NextPage`. If it is not listed, `ConditionWhenVariableIsNull` is true after the first page and the loop
stops.

```json
"until": { "type": "ConditionWhenVariableIsNull", "identifier": "nextPosition" }
```

```json
"until": { "type": "ConditionWhenExpressionIsTrue", "identifier": "${nextPage > totalPages}" }
```

### Response validators and retry

#### HttpStatusValidation

Decides whether a response is accepted (`HttpStatusValidationBuilder`, `HttpStatusValidationHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `success` | `success(Integer...)`, `success(from, to)`, `success(code, predicate)` | Object keyed by status code. Each value is a list of response predicates (`HttpResponseBodyContains`), usually empty: `{"200": []}`. Required. |
| `failed` | `fail(Integer...)`, `fail(from, to)` | List of status codes. |

A response whose status is a key of `success` is accepted. Any other status fails with `HttpErrorException`, whether or
not it is listed in `failed`; `failed` does not change the outcome. The failure message holds the URL, the status, the
response body and the request and response headers. A failed validation is retried as described under [Get](#get).

When a status has predicates, it is accepted when one of them holds: the handler evaluates them in order until one
returns true. A status with predicates none of which holds fails like a status that is not listed: a `404` listed
with `bodyContains(xpath("/feil/kode"), "SM-001")` and `bodyContains(xpath("/feil/kode"), "SM-002")` is accepted when
its body has either code, and fails with any other.

Only the status codes in `io.descoped.dc.api.http.HttpStatus` are known: 200 to 206, 300 to 305, 400 to 415 and 500 to
505. Building a validator with another code fails with `HttpStatusCode is not supported`. A response with another
code is not accepted, and is reported with its number as any refused response is.

In Java, `success(...)` and `fail(...)` are always lists of codes. A range has its own name: `successRange(200, 299)`
accepts every known code from 200 to 299, and `failRange(300, 599)` names every known code from 300 to 599.

```json
"responseValidators": [ {
  "type": "HttpStatusValidation",
  "success": {
    "200": [],
    "404": [ {
      "type": "HttpResponseBodyContains",
      "queryBuilder": { "type": "QueryXPath", "expression": "/feil/kode" },
      "equalToStringLiteral": "SM-001"
    } ]
  },
  "failed": [ 400, 500 ]
} ]
```

#### HttpResponseBodyContains

A response predicate (`BodyContainsBuilder`, `BodyContainsHandler`).

| JSON field | Java | Description |
|---|---|---|
| `queryBuilder` | first argument of `bodyContains(query, literal)` | Query evaluated as a string on the response body. |
| `equalToStringLiteral` | second argument | The predicate is true when the query result equals this text. |

#### HttpStatusRetryWhile

Waits and repeats a `Get` while the response has a given status (`HttpStatusRetryWhileBuilder`,
`HttpStatusRetryWhileHandler`).

| JSON field | Java | Description |
|---|---|---|
| `statusCode` | `statusCode().is(code, unit, amount)` | Status that triggers a retry. |
| `duration` | `unit` | A `java.util.concurrent.TimeUnit` name, for example `SECONDS`. |
| `amount` | `amount` | How many units to wait. |

While the response has `statusCode`, the handler waits `amount` `duration` and repeats the request. There is no upper
limit on the number of repeats. Validators run after the last response. Only the first entry of `retryWhile` is used.

```json
"retryWhile": [ { "type": "HttpStatusRetryWhile", "statusCode": 404, "duration": "SECONDS", "amount": 15 } ]
```

### Request bodies

#### BodyPublisher

The body of a `Post` or `Put` (`BodyPublisherBuilder`, `BodyPublisherHandler`). Set one of the three forms.

| JSON field | Java method | Content-Type set by the handler |
|---|---|---|
| `plainTextData` | `plainText(String)`, `plainText(producer)` | none |
| `urlEncodedData` | `urlEncoded(String)`, `urlEncoded(producer)` | `application/x-www-form-urlencoded` |
| `partsData` | `textPart(name, value)`, `formPart(name, filename, value)` | `multipart/form-data;boundary=...` |

`plainTextData` and `urlEncodedData` hold a producer: `StringBodyPublisherProducer` or
`JwtIdentityTokenBodyPublisherProducer`. `partsData` is a list of parts with `name`, `value` and, for a form part,
`filename`. Parts are not evaluated as expressions. The reader also reads `charset` on a part, but does not apply it.

#### StringBodyPublisherProducer

| JSON field | Java | Description |
|---|---|---|
| `data` | `bodyPublisher().plainText(String)` or `.urlEncoded(String)` | Body text. Expressions are evaluated. |

```json
"bodyPublisher": {
  "type": "BodyPublisher",
  "plainTextData": {
    "type": "StringBodyPublisherProducer",
    "data": "grant_type=password&username=${ENV.'moveIt.server.username'}&password=${ENV.'moveIt.server.password'}"
  }
}
```

#### JwtIdentityTokenBodyPublisherProducer

Builds a signed JWT from a `JwtIdentity` and places it in a body template (`JwtIdentityTokenBodyPublisherProducerBuilder`,
`JwtTokenBodyPublisherProducerHandler`).

| JSON field | Java method | Description |
|---|---|---|
| `identityId` | `identityId(id)` | Id of a `JwtIdentity` in `Security.identities`. An unknown id fails the build with `Incorrect identity reference!`. |
| `bindTo` | `bindTo(name)` | Variable that holds the signed JWT while `token` is evaluated. |
| `token` | `token(template)` | Body template. Expressions are evaluated. |

```json
"bodyPublisher": {
  "type": "BodyPublisher",
  "urlEncodedData": {
    "type": "JwtIdentityTokenBodyPublisherProducer",
    "identityId": "maskinporten",
    "bindTo": "JWT_GRANT",
    "token": "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}"
  }
}
```

### Queries

A query reads a value or a list from a document. It is used in three ways:

- **split**: returns a list of entries (`Sequence.splitQuery`, `Parallel.splitQuery`, `ForEach.splitQuery`);
- **string**: returns one string (`Sequence.expectedQuery`, `NextPage.outputs`, `Parallel.variables`,
  `Execute.inputVariables`, `HttpResponseBodyContains.queryBuilder`, the inner query of `QueryRegEx` and `QueryEval`);
- **object**: returns one node (part of the query API; no node of the DSL uses it).

| JSON `type` | Fields | Split | String |
|---|---|---|---|
| `QueryXPath` | `expression`, optional `bindings` | yes | yes |
| `QueryJqPath` | `expression`, optional `bindings` | yes | yes |
| `QueryRegEx` | `query`, `expression` | no | yes |
| `QueryEval` | `expression`, optional `query` and `bindToVariable` | no | yes |
| `QueryBody` | none | no | yes |
| `QueryJsonToken` | none | streaming, in `Sequence` and `Parallel` | no |
| `QueryXmlToken` | none | streaming, in `Sequence` and `Parallel` | no |

A query's text is the query as it is written: it is not a template, and a `${` in the text of a `QueryXPath` or a
`QueryJqPath` refuses the specification (`query.template`, see [A wrong query](#a-wrong-query)). A value of the run
reaches a query through a binding. A `QueryJqPath` and a `QueryRegEx` are compiled once per run, when the worker is
built; a `QueryXPath` is checked then and compiled each time it is evaluated, since its prefixes are those of the
document it reads. A query that does not compile refuses the specification (`query.syntax`).

#### Bindings

`bindings` of a `QueryXPath` or a `QueryJqPath` maps a name in the query to the name of a variable of the run: the
query reads the variable's value as `$name`. `bind(name)` binds the variable of the same name, `bind(name, variable)`
one of another name; the bindings keep the order they are given in, and a query without bindings writes none. In
moveit's specification the folder to download from is a variable of the specification, and the query that finds its id
binds it:

```java
execute("loop").inputVariable("folderId", jqpath(".items[] | select(.path == $rootFolder) | .id").bind("rootFolder"))
```

```json
{ "type": "QueryJqPath",
  "expression": ".items[] | select(.path == $rootFolder) | .id",
  "bindings": { "rootFolder": "rootFolder" } }
```

A bound value keeps its type. In jq a text is a string, a number a number, a boolean a boolean, a JSON node itself and
`null` is `null`. In XPath a text is a string, a number a number (XPath's numbers are doubles) and a boolean a boolean;
XPath has no `null`. Any other value is its text in both. A query whose bound variable the run has not set, and in
XPath one whose bound variable is `null`, fails the step with a `QueryException` that names the binding and the
variable, never a value.

#### QueryXPath

XPath over XML (`XPathHandler`, `XPathParser`). XML is parsed with
namespace awareness off, and documents with a DOCTYPE declaration are rejected. In split mode each matching node becomes
a document of its own, so a query on an entry starts at the entry's root element, for example `/entry/id`. In string
mode an element gives its text content, an attribute or text node its value; other node types fail, and so does a
query that matches nothing.

#### QueryJqPath

jq over JSON (`JqPathHandler`, jackson-jq with the jq 1.6 function set). A document given as bytes or text must be a JSON object: a top-level array fails. Use `QueryJsonToken` to split a
top-level array. In split mode every result is an entry; an empty object gives no entries. In string mode the first
result is used: a number or string gives its text, `null` gives `null`, and any other type logs an error and gives
`null`.

#### QueryRegEx

Applies a Java regular expression to the string result of `query` (`RegExHandler`). Returns the whole first match, or
`null` when nothing matches. The `expression` is not evaluated as an expression, and is compiled once per run.

```json
{ "type": "QueryRegEx", "expression": "(?<=[?&]position=)[^&]*",
  "query": { "type": "QueryXPath", "expression": "/feed/link[@rel=\"next\"]/@href" } }
```

#### QueryEval

Evaluates an expression (`EvalHandler`). When `query` is set, its string result is first bound to the variable named
`bindToVariable`. The `expression` is then evaluated as a single expression and the result converted to text.

```json
{ "type": "QueryEval",
  "query": { "type": "QueryJqPath", "expression": "._embedded | .oppdaterteEnheter[-1]? | .oppdateringsid" },
  "bindToVariable": "lastUpdateId",
  "expression": "${cast.toLong(lastUpdateId) + 1L}" }
```

#### QueryBody

Returns the body of the current response as UTF-8 text (`BodyHandler`). It ignores the entry it is given, so inside
`Parallel` it still returns the whole response. It is used to pass a whole response on, for example a token:
`"inputVariables": {"accessToken": {"type": "QueryBody"}}`.

#### QueryJsonToken and QueryXmlToken

Split a large response without loading it into memory. They work only as `splitQuery` of a `Sequence` and a `Parallel`
in the same `Get`: when `GetHandler` finds a `Sequence` with one of them, it streams the body to a temporary file, and
both nodes read it from there.

- `QueryJsonToken` (`JsonTokenParser`) reads a top-level JSON array and gives each object in it as an entry. Query the
  entries with `QueryJqPath`.
- `QueryXmlToken` (`XmlTokenParser`) reads the document with StAX and gives each child element of the root as an
  entry: a document of its own whose root is that element, read without namespaces as `QueryXPath` reads a body. Query
  the entries with `QueryXPath` from their own root: `<hendelser><hendelse>...</hendelse></hendelser>` gives each
  `hendelse`, queried as `/hendelse/sekvensnummer`. Each entry carries the namespace declarations (`xmlns`,
  `xmlns:*`) of the root, so a prefixed entry serializes as a document of its own. A DOCTYPE fails, as with
  `QueryXPath`.

## Expression language

### Syntax

An expression is written `${...}`. The text inside is an [Apache Commons JEXL](https://commons.apache.org/proper/commons-jexl/)
3.7 expression, parsed and evaluated by the engine in data-collector-core (`io.descoped.dc.core.el`).

An expression starts at `${` and ends at the `}` that closes it:

- braces inside it nest, so `${ {'a': 1}.a }` is one expression (a JEXL map, then its key `a`);
- a brace inside a quoted string of the expression, `'...'`, `"..."` or a string in backticks, does not count, so `${x == '}' ? 1 : 2}` is
  one expression; a backslash in a string escapes the next character, as in JEXL (`'it\'s'`);
- the text after the closing brace is kept as it is written, so `${id}}` gives the value of `id` followed by `}`;
- `$` not followed by `{` is text, so `$${id}` gives `$` followed by the value of `id`.

A `${` that nothing closes, and an expression with nothing but blanks between its braces (`${}`, `${ }`), are wrong,
as is an expression JEXL does not parse: see [A wrong expression](#a-wrong-expression).

Examples from the shipped specifications:

```text
${baseURL}/api/events?position=${fromPosition}&pageSize=10
${contentStream.lastOrInitialPosition(1)}
${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}
${fromStartPosition == 1L ? (cast.toLong(updateId)) : fromStartPosition}
${ENV.'maskinporten.clientId'}
${nextPage > totalPages}
```

A text *holds an expression* when it has a `${...}`. Each field is evaluated in one of these ways:

- **template**: every `${...}` is replaced by the text of its value, and the text around it is kept. A text that holds
  no expression is used as written. An expression whose value is `null` fails the step with an `EvaluationException`
  that names the field and shows the expression, never a value
  (`The expression ${nextPage} in url is null: a null cannot be written into a text`): a request with a `null` in its
  URL, a header or its body is never sent, and a content key or a state value with a `null` is never published.
  The field is named as a diagnostic names it (`url`, `headers[name]`, `contentKey`). A header the specification
  declares is named `the specification's headers[name]` here; its diagnostic has the field `headers[name]` and no
  address.
- **value**: the first `${...}` is evaluated and its value is returned with its type; the text around it is dropped.
  A text without `${...}` is evaluated as JEXL itself, so a bare name is a variable.
- **position**: a value that must be a string (a number fails with `ClassCastException`).
- **text of a value**: a value turned to text (a number gives its text); `null` stays `null`.
- **condition**: the text must hold an expression (else `IllegalStateException: Not a valid expression`), and its value
  must be a `Boolean` (`null` fails with `NullPointerException`).

| Field | Evaluation | When |
|---|---|---|
| `SpecificationContext.variables` | value, only for a value whose text holds an expression; any other value, text or not, is kept as it is; not for a name a variable given to the worker has | once, when the run starts, in the written order, over the variables written before (evaluated), the later ones (as written) and the variables given to the worker |
| `SpecificationContext.headers` values | template, in the scope of the request | each request, once before its retries |
| `Paginate.variables` | the text as written, set only when the target's input lacks the variable or holds `null`; then an alias: when the text holds an expression and its first `${...}` is the name of a variable of the page's input, the value of that variable with its type | each page, for each target |
| `Get`/`Post`/`Put`/`Delete` `url` | template; a request without a URL fails with `NullPointerException` | each request, once before its retries |
| `requestHeaders` values | template | each request, once before its retries |
| `AddContent.positionVariableExpression` | position | each `AddContent` |
| `AddContent.contentKey` | template | each `AddContent` |
| `AddContent.state` | keys that hold an expression: position; text values: template; other keys and values as written | each `AddContent` that stores an entry (not a response body) |
| `Publish.positionVariableExpression` | position | each `Publish` |
| `ConditionWhenExpressionIsTrue.identifier` | condition | each page: when it is fetched, before the next one is prefetched, and when it completes |
| `QueryEval.expression` | text of a value, with the query's result bound to `bindToVariable` | each evaluation of the query |
| `StringBodyPublisherProducer.data` | template | each request, once before its retries |
| `JwtIdentityTokenBodyPublisherProducer.token` | template, over the context's variables and the signed token bound to `bindTo` | each grant request |
| `JwtIdentity` claims `issuer`, `timeToLiveInSeconds` | template, over the context's variables as they are; an identity without a time to live fails with `IllegalStateException` | each grant request |
| other `JwtIdentity` claims, `audience` | not evaluated | |

When the condition of a `Paginate` holds, the paginate also fills the condition's text as a template for a log line;
there a `null` is shown as `null` and does not fail, since nothing but the log reads that text.
A query's text is not in the table: it is never evaluated as an expression, and a value reaches it through a binding
([Bindings](#bindings)).

Each text is compiled once per run: `WorkerBuilder.build()` parses every expression of every text a step of the plan
evaluates and of the specification's headers and text variables into a table that the threads of the run share. No
value a run gives a variable, and no variable or header given to the worker, is ever compiled. Every text of a step run without a worker,
and a text a step evaluates in a context without the run's table (the until condition a `Paginate` checks before it
fetches the next page), is compiled when it is evaluated and not kept; a wrong
expression in a step run without a worker fails there, with an `ExpressionSyntaxException`.

### A wrong expression

A specification with a wrong expression does not run: `WorkerBuilder.build()` refuses it with a `PlanException`, as it
does a specification whose plan does not compile ([architecture](architecture.md#the-plan)); the server answers
`PUT /tasks` with the diagnostics, and `POST /specifications/validate` gives them without running anything
([REST API](rest-api.md#post-specificationsvalidate)). Every `${...}` of every
text the plan's steps evaluate and of the specification's headers and text variables is checked, also those after
the first in a field that uses only the first; a variable or a header given to the worker is a value, and its text is
not looked at. A text
without `${...}` is checked only where it is evaluated as JEXL itself: a position and `QueryEval.expression`. Each wrong expression is one `Diagnostic`, with

- the code: `expression.unterminated` for a `${` that nothing closes, `expression.syntax` for an empty expression and
  for one JEXL does not parse;
- the step's address, or none for a header or a variable of the specification (a header of the specification and
  one of a step both have the field `headers[name]`; the address tells them apart);
- the field: the node's record component, with the key of a map entry (`url`, `headers[Authorization]`,
  `state[key]`, `variables[name]`, `expression`, `positionVariableExpression`);
- the offsets in the field's text of the character where JEXL found the problem (by its line and column in the
  expression), of the whole expression when the expression is empty, or from the `${` to the end of the text when
  nothing closes it;
- a message that shows the expression and says what is wrong. An expression that nothing closes is named by its
  offset and not shown: what follows its `${` is the rest of the field's text, which may be a credential.

A function that is reached from two places is checked at both, and a wrong text in it is reported once, at the first.
For example, a `Get` that is the start function `start` with the URL
`https://api.example.test/${cast.toLong(page) +}` is refused with

```text
ERROR expression.syntax start (url) [45-46]: The expression ${cast.toLong(page) +} does not parse: parsing error in '+', at line 1, column 19 of the expression
```

The message shows the expression, which is the specification's text, and never a value a run gives or any part of
a variable given to the worker.

### A wrong query

`WorkerBuilder.build()` refuses a specification with a wrong query in the same way, with a `Diagnostic` for each, at
the query's step and the field `expression` (or `bindings`):

- `query.syntax`: a `QueryJqPath`, a `QueryXPath` or a `QueryRegEx` whose text does not compile. The message names the
  language and shows the query's text, which is the specification's, and the library's problem. The offsets are those
  of the character the library names (the end of the text when the text ended too soon); XPath does not say where, and
  its diagnostic has none.
- `query.template`: a `${` in the text of a `QueryJqPath` or a `QueryXPath`, with the offsets of the `${...}`. A query's
  text is not a template; the text is not compiled, and a value is given to the query with a binding
  ([Bindings](#bindings)). The rule has no exception: a `${` inside a string of the query is refused too.
- `query.binding-name`: a binding whose name the query cannot read as `$name`. A name is a letter or an underscore,
  then letters, digits and underscores (jq reads `$a-b` as a subtraction).
- `query.binding-out-of-scope`: a binding on the split query of a `ForEach`, or on a query under it, which is evaluated
  without the run's variables, so its bindings can have no value.

A query in a function reached from two places is reported once, at the first. For example, the sequence of the start
function `start` that splits with `.items[] | select(.path == "${rootFolder}")` and expects `.id ]` is refused with

```text
ERROR query.template start#0:splitToListQuery (expression) [28-41]: A query text is not a template: the ${ at offset 28 is not evaluated; a value of the run is given to a query with a binding, which the query reads as $name
ERROR query.syntax start#0:expectedQuery (expression) [4-5]: The jq query ".id ]" does not compile: Encountered " "]" "] "" at line 1, column 5.
```

### Variables

An expression sees the variables of the current `ExecutionContext`; see [How a specification runs](#how-a-specification-runs).
The JEXL engine runs in strict mode: a variable that is not set fails the evaluation (`EvaluationException` or a JEXL
exception), and the error is logged with the text of the expression and the names of the current variables, never
their values. The text is always one of the specification, never a variable given to the worker or a value the run
gave a variable.

### Functions

Every evaluation binds four objects, and the functions of every `io.descoped.dc.api.el.ExpressionFunctions` provider
under its name:

| Name | Class | Members |
|---|---|---|
| `ENV` | `Map` | The keys of the worker's configuration that start with `spec.`, without that prefix: `spec.maskinporten.clientId` is read as `ENV.'maskinporten.clientId'` (keys with dots are quoted). No other configuration value is visible. In the server the configuration is the server's: configuration files, environment variables with the prefix `DC_` (keyed without it) and system properties. |
| `cast` | `ELCast` | `toInteger(String)`, `toLong(String)`, `toFloat(String)`, `toDouble(String)`. A `null` argument gives `null`. |
| `convert` | `ELConvert` | `utcDateToEpoc(String)`: the epoch second of an ISO date-time. A date with an offset or zone is read with it; one without is read as UTC. |
| `contentStream` | `ELContentStream` | See below. |

`contentStream` reads the last published position of the run's topic (`global.topic`) from the content store, through
`EvaluateLastContentStreamPosition`. All positions are strings.

| Method | Returns |
|---|---|
| `hasLastPosition()` | `true` if the topic has a last position. |
| `lastPosition()` | The last position of the topic, or `null`. |
| `lastOrInitialPosition(value)` | The last position, or `value` (a string, `Integer` or `Long`) as text if there is none. |
| `hasLastPagePosition()` | `true` if the topic `<topic>-pages` has a last position. |
| `lastPagePosition()` | The last position of `<topic>-pages`, or `null`. |
| `lastOrInitialPagePosition(value)` | The last page position, or `value` as text. |

These functions fail with `Topic is null!` when no topic is set, and with `ContentStore is null or closed!` when there
is no open content store.

A deployment adds functions of its own, for example to sign requests for a service with a security scheme of its own,
as a provider of `ExpressionFunctions` (`provides` in its `module-info.java` and `META-INF/services`): `name()` is the
name expressions use, and the public methods of the object `functions()` returns can be called, as
`${sign.hmac(body)}`. The providers are loaded once, when the first expression is compiled, and the object is shared by
every expression of every worker, so it must be thread-safe. A name that is not an identifier, is taken, or is one of
the four above makes every evaluation of an expression fail with an error that names it. See the
[developer guide](developer-guide.md#expression-functions).

### Security of expressions

Expressions run in a sandbox. The engine (`io.descoped.dc.core.el`) builds the JEXL engine (Apache Commons JEXL 3.7)
with `cache(512)`, `strict(true)`, `silent(false)` and closed-world permissions (`JexlPermissions.create`): an
expression can call only

- the methods of `String`, `CharSequence`, the number classes, `Boolean` and `Character` (`java.lang`), `BigInteger`
  and `BigDecimal`, and `java.util` (the collections that variables hold);
- `cast`, `convert`, `contentStream` and the registered `ExpressionFunctions`.

`new(...)`, imports, pragmas, annotations, loops and scripts are turned off, so an expression cannot create an object
or reach a class. A call of anything else is not made: like navigation through `null` (JEXL's default, as in 2.x), it
gives `null`. `ENV` holds only the `spec.` keys, so secrets and dc's own settings are out of reach.

## Positions and the content stream

A position identifies one published item, for example an event id or a sequence number. dc writes content to the
content store under a position, and publishes positions to the topic named by `global.topic`. The content store
provider is chosen with `content.stream.connector` (`discarding`, the default of a `Worker` built without the setting,
or `rawdata`, which the server's `application-defaults.properties` sets and the only one in the server image); see
[architecture](architecture.md).

### The position chain

1. `Sequence.expectedQuery` lists the positions of a page, in document order.
2. `Parallel.variables` computes the position of each entry, usually into a variable named `position`, with the same
   query as `expectedQuery`.
3. `AddContent` buffers the entry, and the documents fetched for it, under `positionVariableExpression`
   (`${position}`). Several `AddContent` steps with different `contentKey` values add several documents to one position.
4. `Publish` with the same `positionVariableExpression` marks the position as completed.

### Publishing order

`PublishHandler` hands completed positions to `BufferedReordering`. A position is published only when every position
expected before it, on this page or an earlier one, is completed too, so positions are published in the order
`Sequence` listed them, while entries are processed concurrently. Positions that `Sequence` did not list are never
published, so the expected and the published position values must match exactly, and a listed position that is never
completed holds back every position after it.

### Page documents

With `Paginate.addPageContent`, each page response is published to `<topic>-pages`, with content key `page`, at the
position held by `Paginate.positionVariable`, when the page is complete. The page topic's last position is therefore
always the last complete page.

### Resuming

`contentStream.lastOrInitialPosition(initial)` in a `SpecificationContext` variable reads the last published position
when the run starts, once: a `Paginate` that starts later in the run, or again, sees that value. A specification resumes from where the last run stopped by computing its first request from
that value, for example `${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}` for sequence numbers, or by
passing it to an API that returns the entries after a position. `lastOrInitialPagePosition` does the same with the page
topic: the last complete page.

A position that a run committed is never written again. A resumed run that fetches the last complete page again (for
example by resuming on `lastOrInitialPagePosition` without moving on) does not write its page document again, and
writes only the entries after the topic's last position: those the page gained since, when the source's last page
grows. The page topic keeps the document as it was first written. In the first page that holds the topic's last
position, the entries up to and including it are not written again either. A
specification may therefore resume on the last entry, on the next page or on the last page; the stream holds each
position once.

### Prefetch

`Paginate.threshold` sets how far ahead pagination runs, counted in positions (`PrefetchAlgorithm`):

- `Sequence` reports how many positions a page expects, and `Publish` reports how many are published.
- When the number of expected positions not yet published drops below `threshold`, and no page fetch is pending, the
  next page is fetched from the last page's output.

The next page is fetched only after a `Sequence` has reported the current page's positions. With `threshold` 0 no
further page is fetched.

## Configuration keys that affect a specification

These keys are read from the worker's configuration (the server configuration). See
[administration](administration.md) for all keys.

| Key | Default | Effect |
|---|---|---|
| `data.collector.http.request.timeout.seconds` | `15` | Time to wait for a response. |
| `data.collector.http.client.timeout.seconds` | `20` | HTTP connect timeout. |
| `data.collector.http.request.retryCount` | `3` | Attempts per request. |
| `data.collector.http.request.napOnRetryInMillis` | `150` | Pause between attempts. When the key is set, `OperationHandler` reads the value of `data.collector.http.request.retryCount` instead. |
| `data.collector.http.version` | client default | `HTTP_1_1` or `HTTP_2`. |
| `data.collector.http.followRedirects` | client default | `NEVER`, `ALWAYS` or `NORMAL`. |
| `data.collector.parallel.queueBuffer.threshold` | not set | See [Parallel](#parallel). |
| `data.collector.worker.threads` | number of processors + 2 | Size of the worker thread pool that runs pages and `Parallel` entries. |
| `content.stream.connector` | `discarding` (the server's `application-defaults.properties` sets `rawdata`) | Content store provider. |

## Worked example

This example pages through an Atom-like XML feed: each page lists events, each event's document is fetched, and each
event is published as one position with two documents, `entry` and `event-doc`.

### Java

From `GetTest.thatPaginateHandlePages` in `data-collector-core` (static imports from `io.descoped.dc.api.Builders`):

```java
SpecificationBuilder specificationBuilder = Specification.start("test", "getPage", "page-loop")
        .configure(context()
                .topic("topic")
                .header("accept", "application/xml")
                .variable("baseURL", testServer.testURL(""))
                .variable("nextPosition", "${contentStream.lastOrInitialPosition(1)}")
        )
        .function(paginate("page-loop")
                .variable("fromPosition", "${nextPosition}")
                .addPageContent("fromPosition")
                .iterate(execute("page"))
                .prefetchThreshold(5)
                .until(whenVariableIsNull("nextPosition"))
        )
        .function(get("page")
                .url("${baseURL}/api/events?position=${fromPosition}&pageSize=10")
                .validate(status().successRange(200, 299).failRange(300, 599))
                .pipe(sequence(xpath("/feed/entry"))
                        .expected(xpath("/entry/id"))
                )
                .pipe(nextPage()
                        .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*"))
                )
                .pipe(parallel(xpath("/feed/entry"))
                        .variable("position", xpath("/entry/id"))
                        .pipe(addContent("${position}", "entry"))
                        .pipe(execute("event-doc")
                                .inputVariable("eventId", xpath("/entry/event-id"))
                        )
                        .pipe(publish("${position}"))
                )
                .returnVariables("nextPosition")
        )
        .function(get("event-doc")
                .url("${baseURL}/api/events/${eventId}?type=event")
                .pipe(addContent("${position}", "event-doc"))
        );
```

The test runs it with an in-memory rawdata content store, first with an iteration limit, then a second time on the
same content store without the limit:

```java
Map<String, String> configurationMap = Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory");
ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, configurationMap.get("content.stream.connector"), configurationMap);

Worker.WorkerBuilder worker = Worker.newBuilder()
        .specification(specificationBuilder)
        .configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory"))
        .contentStore(contentStore)
        .keepContentStoreOpenOnWorkerCompletion(true);

ExecutionContext output = worker.stopAtNumberOfIterations(5).build().run();

Worker worker2 = worker.build();
worker2.resetMaxNumberOfIterations();
ExecutionContext output2 = worker2.run();
```

### JSON

[`data-collector-server/src/main/resources/worker.config/page-test.json`](../data-collector-server/src/main/resources/worker.config/page-test.json)
is the same specification written by `serialize()`, with id `TEST` and name `paging`. `baseURL` holds the placeholder
`PORT`, which `DockerServerTest` replaces before it sends the file to `PUT /tasks`. The range
`successRange(200, 299)` is written as the known codes 200 to 206, and `failRange(300, 599)` as the known codes from 300 to 505.
The `event-doc` function has no `responseValidators`; when it is built, it gets `status().success(200)`.

```json
{
  "type" : "Specification",
  "name" : "paging",
  "startFunctionId" : "page-loop",
  "id" : "TEST",
  "configure" : [ {
    "type" : "SpecificationContext",
    "variables" : {
      "baseURL" : "http://0.0.0.0:PORT",
      "nextPosition" : "${contentStream.lastOrInitialPosition(1)}"
    },
    "globalState" : {
      "global.topic" : "topic"
    },
    "headers" : {
      "accept" : [ "application/xml" ]
    }
  } ],
  "functions" : {
    "page-loop" : {
      "type" : "Paginate",
      "id" : "page-loop",
      "variables" : {
        "fromPosition" : "${nextPosition}"
      },
      "threshold" : 5,
      "addPageContent" : true,
      "positionVariable" : "fromPosition",
      "iterate" : [ {
        "type" : "Execute",
        "executeId" : "page"
      } ],
      "until" : {
        "type" : "ConditionWhenVariableIsNull",
        "identifier" : "nextPosition"
      }
    },
    "page" : {
      "type" : "Get",
      "id" : "page",
      "url" : "${baseURL}/api/events?position=${fromPosition}&pageSize=10",
      "requestHeaders" : { },
      "returnVariables" : [ "nextPosition" ],
      "responseValidators" : [ {
        "type" : "HttpStatusValidation",
        "success" : {
          "200" : [ ],
          "201" : [ ],
          "202" : [ ],
          "203" : [ ],
          "204" : [ ],
          "205" : [ ],
          "206" : [ ]
        },
        "failed" : [ 300, 301, 302, 303, 304, 305, 400, 401, 402, 403, 404, 405, 406, 407, 408, 409, 410, 411, 412, 413, 414, 415, 500, 501, 502, 503, 504, 505 ]
      } ],
      "pipes" : [ {
        "type" : "Sequence",
        "splitQuery" : {
          "type" : "QueryXPath",
          "expression" : "/feed/entry"
        },
        "expectedQuery" : {
          "type" : "QueryXPath",
          "expression" : "/entry/id"
        }
      }, {
        "type" : "NextPage",
        "outputs" : {
          "nextPosition" : {
            "type" : "QueryRegEx",
            "expression" : "(?<=[?&]position=)[^&]*",
            "query" : {
              "type" : "QueryXPath",
              "expression" : "/feed/link[@rel=\"next\"]/@href"
            }
          }
        }
      }, {
        "type" : "Parallel",
        "variables" : {
          "position" : {
            "type" : "QueryXPath",
            "expression" : "/entry/id"
          }
        },
        "splitQuery" : {
          "type" : "QueryXPath",
          "expression" : "/feed/entry"
        },
        "pipes" : [ {
          "type" : "AddContent",
          "positionVariableExpression" : "${position}",
          "contentKey" : "entry"
        }, {
          "type" : "Execute",
          "executeId" : "event-doc",
          "inputVariables" : {
            "eventId" : {
              "type" : "QueryXPath",
              "expression" : "/entry/event-id"
            }
          }
        }, {
          "type" : "Publish",
          "positionVariableExpression" : "${position}"
        } ]
      } ]
    },
    "event-doc" : {
      "type" : "Get",
      "id" : "event-doc",
      "url" : "${baseURL}/api/events/${eventId}?type=event",
      "requestHeaders" : { },
      "pipes" : [ {
        "type" : "AddContent",
        "positionVariableExpression" : "${position}",
        "contentKey" : "event-doc"
      } ]
    }
  }
}
```

### YAML

`Specification.deserialize` reads the same structure written as YAML. The `page-loop` function, for example:

```yaml
page-loop:
  type: "Paginate"
  id: "page-loop"
  variables:
    fromPosition: "${nextPosition}"
  threshold: 5
  addPageContent: true
  positionVariable: "fromPosition"
  iterate:
  - type: "Execute"
    executeId: "page"
  until:
    type: "ConditionWhenVariableIsNull"
    identifier: "nextPosition"
```

### What happens

1. The worker starts `page-loop`. `PaginateHandler` evaluates `nextPosition` to the last published position of topic
   `topic`, or `1` on the first run.
2. For each page, `fromPosition` is set to the value of `nextPosition`, and `Execute` runs `page`.
3. `page` requests `${baseURL}/api/events?position=${fromPosition}&pageSize=10` with header `accept: application/xml`.
   Because of `addPageContent`, the response is published to `topic-pages` at position `fromPosition` once every entry
   of the page is published.
4. `Sequence` splits the feed at `/feed/entry` and lists each entry's `/entry/id` as the page's expected positions.
5. `NextPage` takes the `href` of `<link rel="next">` and extracts its `position` parameter into `nextPosition`. The
   test server ends the feed with a page that has no entries and no such link. On that page `Sequence` raises end of
   stream, which ends the loop; the XPath in `NextPage` matches nothing there and fails, but the end of stream came
   first and wins (`OperationHandler.handleResponse`), so the `until` condition is not what stops this example.
6. `Parallel` runs for each entry concurrently. It sets `position` to `/entry/id`, buffers the entry as `entry`, runs
   `event-doc` with `eventId` from `/entry/event-id`, which buffers the event document as `event-doc` under the same
   position, and then publishes the position.
7. Positions are published to `topic` in feed order. When fewer than 5 positions are waiting to be published, the
   next page is fetched.

To run the JSON with the server, send it as the body of `PUT /tasks`; see [REST API](rest-api.md).

## Further examples

Real-world specifications in [`examples/specs`](../examples/specs). Every one is read and built by
`ExampleSpecificationsTest`.

| File | Shows |
|---|---|
| [`enhetsregisteret-test-spec.json`](../examples/specs/enhetsregisteret-test-spec.json) | JSON API paged with `QueryJqPath`, `QueryEval` for the next position |
| [`enhetsregisteret-updates-spec.json`](../examples/specs/enhetsregisteret-updates-spec.json) | A `Get` start function that computes inputs with `QueryEval` and executes a `Paginate`; `Console` |
| [`enhetsregisteret-download-spec.json`](../examples/specs/enhetsregisteret-download-spec.json) | One large JSON array streamed with `QueryJsonToken` |
| [`altinn3-test-spec.json`](../examples/specs/altinn3-test-spec.json) | Maskinporten JWT grant with `Post`, `JwtIdentity`, `QueryBody`, `ForEach`, `AddContent.state`, `Authorization` header |
| [`moveit-test-spec.json`](../examples/specs/moveit-test-spec.json) | `Post` with a plain-text body built from `ENV` values, `ConditionWhenExpressionIsTrue` |
| [`ske-freg-konsument-test-spec.json`](../examples/specs/ske-freg-konsument-test-spec.json) | XML feed with a business certificate (`Security.bundleName`), several documents per position |
| [`ske-freg-bulk-uttrekk-spec.json`](../examples/specs/ske-freg-bulk-uttrekk-spec.json) | `HttpStatusRetryWhile` |
| [`ske-sirius-person-fastsatt-spec.json`](../examples/specs/ske-sirius-person-fastsatt-spec.json) | `HttpStatusValidation` with `HttpResponseBodyContains` |
| [`toll-tvinn-test-spec.json`](../examples/specs/toll-tvinn-test-spec.json) | Maskinporten JWT grant and an XML feed |
