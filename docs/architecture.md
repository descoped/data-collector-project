# Architecture

This document describes how Data Collector (dc) 3.0 is built: its modules, how a specification runs, the server, and
the metrics it exports. For the nodes the engine runs see [Specification DSL](specification-dsl.md), and for the
text language of a specification [Specification language](specification-language.md). For running the
server see [Getting started](getting-started.md), [REST API](rest-api.md) and [Administration](administration.md). For
building, testing and extending dc see the [Developer guide](developer-guide.md).

- [Overview](#overview)
- [Modules](#modules)
- [Execution model](#execution-model)
- [The server](#the-server)
- [Metrics and monitoring](#metrics-and-monitoring)
- [Class diagrams](#class-diagrams)

## Overview

Data Collector is a specification driven HTTP crawler. A specification is a tree of nodes: operations (`get`, `post`,
`put`, `delete`), `paginate`, `sequence`, `nextPage`, `parallel`, `execute`, `addContent`, `publish` and queries
(JSONPath through jq, XPath, regular expressions, JEXL expressions). A `Worker` runs a specification: it pages through
an API, and publishes each entry as a position on a content stream. A content store connector writes the stream; the
`rawdata` connector writes it to rawdata-client topics. The server runs specifications as tasks over HTTP.

Prerequisites:

- JDK 27. Every class file targets Java 27 (`maven.compiler.release` 27), and CI builds and tests on JDK 27.
  JDK 27's preview features are on (`--enable-preview`), for structured concurrency.
- Docker with Compose v2, to build and run the server image and the setups in [`examples/`](../examples/README.md).
  The image (`data-collector-server/Dockerfile`) is a `jlink` runtime of Eclipse Temurin 27 on distroless Debian 13,
  for amd64 and arm64.

## Modules

dc is one Maven reactor. Every module has the group `io.descoped.dc` and the version of the root POM. Every module
except `data-collector-testutils` is a named JPMS module.

| Maven artifact | JPMS module | Role |
|---|---|---|
| `data-collector-project` | n/a | Parent and aggregator. Holds the dependency versions as properties. |
| `data-collector-bom` | n/a | BOM. Manages the published dc modules. |
| `data-collector-api` | `io.descoped.dc.api` | The specification DSL (`Builders`, `Specification`, `node`, `node.builder`), the model of a specification as an author writes it (`model`), the plan and the checks on the model (`plan`), the execution context, the HTTP client interfaces, the content store SPI, health and metrics interfaces, and the service interface of expression functions (`ExpressionFunctions`). |
| `data-collector-dsl` | `io.descoped.dc.dsl` | The text language of specifications: a lexer and a parser that read a text into a syntax tree (`io.descoped.dc.dsl.syntax`), which keeps the comments and blank lines, and report the mistakes in it as `SyntaxDiagnostic`s, and a formatter that prints a text in one fixed layout (`SpecificationFormatter`), with `Tokens`, which writes a text as a name, a string, an expression or a raw literal for a tree built to be printed. It depends on nothing but the JDK. See [Specification language](specification-language.md). |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | Reads the text of a specification into the model of `data-collector-api` (`SpecificationReader`): it parses the text with `data-collector-dsl`, turns the syntax tree into the records of `io.descoped.dc.api.model`, reports what the model cannot hold as `Diagnostic`s with `model.` codes and their places in the text, and gives a `SourceMap` from the model's functions, steps and fields to the text; and prints a model as text (`SpecificationPrinter`): it builds the syntax tree, formats it, and reports what the text cannot say as `Diagnostic`s with `print.` codes. Only core's tests use the reader yet, and nothing uses the printer. See [Specification language](specification-language.md#reading-a-text-into-the-model) and [Printing a model](specification-language.md#printing-a-model). |
| `data-collector-core` | `io.descoped.dc.core` | The engine: `Worker`, `Executor`, the node handlers, the expression language (JEXL in a sandbox), the `java.net.http` client, client certificates, the Maskinporten JWT grant, worker health, the engine observers and their Prometheus metrics. The lowering of the model of a specification to the nodes the engine runs (`io.descoped.dc.core.lower`, not exported). |
| `data-collector-connector-content-stream-discarding` | `io.descoped.dc.content.discarding` | Content store provider `discarding`: behaves as `rawdata` does and drops the content. The default of a `Worker` built without a connector setting (tests and samples); the server image does not contain it. |
| `data-collector-connector-content-stream-rawdata` | `io.descoped.dc.content.rawdata` | Content store provider `rawdata`: writes content to rawdata-client topics, optionally encrypted. |
| `data-collector-server-base` | `io.descoped.dc.application` | The Undertow application: discovery of components, services and controllers, authentication, routing, CORS, health, Prometheus metrics. |
| `data-collector-server` | `io.descoped.dc.server` | The server: tasks, integrity check (LMDB), recovery of topics, raw data dump. The `main` class is `io.descoped.dc.server.Server`. |
| `data-collector-testutils` | none (class path) | JUnit harness: embedded test server with mock data, test client, configuration profiles. |
| `data-collector-samples` | none | Example specifications run as tests. Not published. |

### Module dependencies

Solid arrows are `requires` in `module-info.java` (and compile dependencies in the POM). Dashed arrows are Maven
`test` scope dependencies. `data-collector-testutils` and `data-collector-samples` are not JPMS modules; their arrows are
Maven dependencies.

```mermaid
flowchart BT
    api["data-collector-api<br/>io.descoped.dc.api"]
    dsl["data-collector-dsl<br/>io.descoped.dc.dsl"]
    dslmodel["data-collector-dsl-model<br/>io.descoped.dc.dsl.model"]
    core["data-collector-core<br/>io.descoped.dc.core"]
    discarding["data-collector-connector-content-stream-discarding<br/>io.descoped.dc.content.discarding"]
    rawdata["data-collector-connector-content-stream-rawdata<br/>io.descoped.dc.content.rawdata"]
    base["data-collector-server-base<br/>io.descoped.dc.application"]
    server["data-collector-server<br/>io.descoped.dc.server"]
    testutils["data-collector-testutils<br/>(class path)"]
    samples["data-collector-samples<br/>(not published)"]

    dslmodel -->|requires transitive| api
    dslmodel -->|requires| dsl
    core -->|requires transitive| api
    discarding -->|requires transitive| api
    rawdata -->|requires transitive| api
    base -->|requires transitive| api
    server -->|requires transitive| core
    server -->|requires transitive| base
    server -->|requires| rawdata
    server -->|requires| dslmodel
    testutils --> base
    samples --> server
    core -.->|test| testutils
    core -.->|test| discarding
    core -.->|test| rawdata
    core -.->|test| dslmodel
    server -.->|test| testutils
    samples -.->|test| testutils
    samples -.->|test| discarding
    samples -.->|test| dslmodel
```

`data-collector-dsl` stands alone: it requires no module but `java.base`. `data-collector-dsl-model` joins it to the
model: it requires `io.descoped.dc.dsl` and `io.descoped.dc.api`. The server requires it, to read the text of a task;
the tests of core and of the samples use it.
`data-collector-server` also `requires transitive io.descoped.dc.api`. `data-collector-testutils` and
`data-collector-samples` also depend directly on `data-collector-api`, and the samples on core, server-base and the
rawdata connector.

The Descoped libraries each module requires:

| Module | Requires | Run-time providers (POM `runtime` scope) |
|---|---|---|
| `io.descoped.dc.api` | `io.descoped.service.provider.api` (transitive) | |
| `io.descoped.dc.dsl` | none | |
| `io.descoped.dc.dsl.model` | none | |
| `io.descoped.dc.core` | `io.descoped.service.provider.api`, `io.descoped.dynamic.config`, `io.descoped.rawdata.api`, `io.descoped.secrets.api` | secrets `safe-configuration`, `dynamic-configuration` |
| `io.descoped.dc.content.discarding` | `io.descoped.service.provider.api` | |
| `io.descoped.dc.content.rawdata` | `io.descoped.service.provider.api`, `io.descoped.rawdata.api` (transitive), `io.descoped.encryption.util`, `io.descoped.secrets.api` | |
| `io.descoped.dc.application` | `io.descoped.service.provider.api`, `io.descoped.dynamic.config` (transitive), `io.descoped.secrets.api` | |
| `io.descoped.dc.server` | `io.descoped.service.provider.api`, `io.descoped.dynamic.config` (transitive), `io.descoped.rawdata.api`, `io.descoped.secrets.api` | rawdata `filesystem`, `gcs`, `s3`, `postgres`; secrets `google-secret-manager` |

The providers are never `requires`d. They are found with `ServiceLoader`, through the `uses` their API modules declare.

### Using the BOM

`data-collector-bom` manages `data-collector-api`, `data-collector-dsl`, `data-collector-dsl-model`,
`data-collector-core`, both connectors, `data-collector-server-base`, `data-collector-server` and
`data-collector-testutils`. It does not manage third-party versions. See [Using dc as a library](developer-guide.md#using-dc-as-a-library).

## Execution model

### Specifications and nodes

A specification is built with the DSL in `io.descoped.dc.api.Builders` and `io.descoped.dc.api.Specification`.
`SpecificationBuilder.end()` builds a
`Specification`: an id, a name, the context (`flowContext()`), the security (`security()`), the functions by id in
the order they were declared (`functions()`) and the id of the function it starts at (`startFunctionId()`). Every node
is a record of `io.descoped.dc.api.node` (`Get`, `Paginate`, `Sequence`, and so on). A built
specification is immutable data: no run writes to it, so one `Specification` can be run any number of times, also by
several workers at once. See [Specification DSL](specification-dsl.md) for each node.

`io.descoped.dc.api.model` holds the model of a specification as an author writes it: a `Request` or a `Paginate`
with one cursor, and the steps of a page (`Items` with one split and one key, `Store`, `Next`, `Call`, `Each`,
`ProcessStep`, `Console`), as records in sealed families that depend on nothing but the JDK.
`SpecificationDump` prints a model as text. The engine runs the nodes of `io.descoped.dc.api.node`, not the model.

A specification takes one of two paths to the engine. Built in Java, `end()` builds the nodes. As text, the path
the server takes, `SpecificationReader` (`data-collector-dsl-model`) reads it into the model, and `Lowering.lower`
(core, `io.descoped.dc.core.lower`, not exported) turns the model into the same nodes. Core's public entries for a
model are `SpecificationCheck.of(model)`, which checks, lowers and compiles it without building a worker, and
`Worker.WorkerBuilder.specification(model)`, whose `build()` runs the same check; core does not depend on the text
modules. The lowering is a function of the
model alone. It runs `ModelChecks.check` (data-collector-api, `io.descoped.dc.api.plan`) first: whether the records
of the model fit together, as far as its structure decides it (the start function and the target of each call are
functions of the specification, no cycle of calls, a signed body names an identity of the specification, at most one
`items` in a function and none inside `items` or `each`, a `next` directly in its function, a `store` inside `items`
on every call path, `json-items` and `xml-items` only as the split of `items` directly in a request). Each finding
is a `Diagnostic` with a `check.` code (`ModelCheckCodes`), an error or a warning (a function nothing reaches,
header names that differ only in case); see [Specification language](specification-language.md#checks-on-the-model).
An error of the checks is the lowering's result, and nothing is lowered; a warning comes with the lowered
specification. The rest of the lowering relies on a checked model. An `Items` becomes a `Sequence`, then a
`Parallel` that holds the key as the variable `position` and ends with a `Publish`; the `Next` steps of a function
become one `NextPage` between the two, and their names the function's `returnVariables`; a `Store` becomes an
`AddContent` at `${position}`; a `Call` an `Execute`; a `Paginate` a `Paginate` with one variable, the cursor, and
one target. A template is its text and an expression its text in `${` and `}`. Without an `accept`, only 200 is
accepted. What the nodes cannot hold is a `Diagnostic` with a `lower.` code (`LoweringCodes`), addressed in the
model's terms so that the source map can point into the text: a query language other than `jq`, `xpath` and `regex`,
a jq or XPath query with an input, a regular expression without one or with bindings, a body on a `get` or `delete`,
a retry on a request that is not a `get`, an accepted range with no status code the nodes know, an unknown charset,
a retry time that does not fit one time unit, and a name the nodes use for something else. The tests lower each of
the 15 example texts and compare the dump of the nodes with its golden file, and run every golden run from the
text.

The `FlowContext` holds what the specification declares as plain data: the request headers, the variables and the
global state, among them `global.topic`, the specification's topic. Its maps are unmodifiable and keep the
specification's order. A specification built without a context gets the topic `topic`. An `Execute` holds the id of
the function it runs, not the function. `end()` does not look up that id: an `Execute` of a function the
specification does not have, and functions that execute each other in a cycle, are errors of the compile
([The plan](#the-plan)).

A node is data: its record has the node's properties and nothing that acts. `Base`, the supertype of every node,
has one member, `kind()`: the simple name of the node's record (`Get`, `JqPath`), which the node metrics use as their
`type` label. The interfaces of the families (`Base`, `Node`, `NodeWithId`, `Operation`, `Leaf`, `Query`,
`Condition`, `Validator`, and the others in the diagrams under [DSL nodes](#dsl-nodes)) are sealed: each permits
exactly its sub-families and records, so no class outside the package is a node, and the compiler checks that a
switch over a family (in the model dump, the walker, the plan's expansion, the paginate's condition) has a case for
every kind.

A new node kind is a record in `io.descoped.dc.api.node`, named in the `permits` list of its family. The compiler
then asks for its case in `ModelDump`, in the expansion of `Plans` and, for a flow node, in `NodeWalker`. Its handler
goes in the table of `Handlers` (core); and its builder in `io.descoped.dc.api.node.builder`, with a factory in
`Builders`.

`io.descoped.dc.api.node.NodeWalker` visits the nodes a function reaches through the specification's
function table: depth first, in pre-order, it goes into the steps of a `Get`, `Post`, `Put`, `Delete`, `Parallel` and
`ForEach`, the targets of a `Paginate`, and the function an `Execute` names, looked up by id. Each function is visited
once, told apart by its id, so the walk ends also on functions that execute each other in a cycle. The worker walks
the specification to find the paginates that add page content and the processors its `Process` nodes name.

### The plan

The engine does not run the specification's nodes as they are: it runs the specification's plan. The plan
(`io.descoped.dc.api.plan.Plan`) is the specification expanded from its start function along its `execute` calls into
a tree of steps (`PlanStep`). A step holds its address, its node, the id of the function it is in, and its child steps:
the flow steps under it (the `steps` of an operation, a `Parallel` and a `ForEach`, the `targets` of a `Paginate`), its
parts (the queries, conditions, validators, body, producers and response predicates the node holds), and for an
`Execute` the function it calls. That function's subtree is a child of the `Execute` step, so a function reached from
two places has two subtrees. A child is found by where it is, by its field and its index or key
(`step.child("condition")`, `step.children("steps")`, `step.child("inputVariables", "id")`,
`step.children("success", "200")`, `step.target()`), never by comparing nodes: two equal nodes at two places are two
steps. A plan is immutable, and the threads of a run share it.

An address (`StepAddress`) names one step. It is the function ids on the call path from the start function, joined by
`/`; then `#` and the index path of a flow step inside the last function (`#0`, and `#0.1` for a step under a step).
A part is named by its field, the record component's name: `:field`, `:field[2]` in a list, `:field[name]` in a map,
and parts nest. For a paginate `loop` whose target executes `fetch-page`:

| Address | Step |
|---|---|
| `loop` | the start function |
| `loop:condition` | its until condition |
| `loop#0` | its first target, an `Execute` |
| `loop#0/fetch-page` | the function that `Execute` calls |
| `loop#0/fetch-page#1` | that function's second step |
| `loop#0/fetch-page#1:splitQuery` | the split query of that step, a `Parallel` |
| `loop#0/fetch-page:responseValidators[0]:success[200][0]:query` | the query of a response predicate |

The address is for people: nothing parses it. It holds function ids, field names, indexes and the keys of map fields
(variable names, status codes), never a node's text.

```mermaid
flowchart LR
    S[Specification] -->|Plans.compile| C{errors?}
    C -->|no| P[Plan: root step = start function]
    C -->|yes| D[diagnostics, no plan]
    P -->|Worker.run| E["Executor.execute(step, context)"]
    E -->|Handlers| H[handler made with its step]
    H -->|child step| E
```

`Plans.compile(Specification)` builds the plan and returns it with its diagnostics (`Compilation`). A `Diagnostic` has
a severity (`ERROR`, `WARNING`), a code, the step's address (or none, for the whole specification), the field, an
offset range in the field's text, a message, and an origin (file, line, column) that a front end fills; it names
ids, kinds and fields, never a node's text, except the text of a wrong expression and of a query that does not
compile, both the specification's. A variable
given to the worker is a value the caller gave, which is never compiled, and no part of it is shown.

Two passes compile a specification. The first, `Plans.compile` (data-collector-api), expands it into the plan and
finds four errors, and then gives no plan. The second, `CompiledPlan.compile(plan)` (data-collector-core,
`io.descoped.dc.core.compile`), runs on the plan: it compiles what a run needs of it, the texts the plan's steps
evaluate and the specification's headers and text variables (see the
[expression language](specification-dsl.md#expression-language)), and the queries of the plan's steps: each jq query and regular expression into `CompiledQueries`
(`io.descoped.dc.core.query`), and each XPath expression checked; and it finds what does not compile. A
function reached from two places is compiled at both, and a wrong text in it is reported once, at the first place.

| Code | Pass | When |
|---|---|---|
| `specification.no-start-function` | plan | the start function is not one of the specification's functions |
| `execute.unknown-function` | plan | an `Execute` names an id that is no function, reported once at the first address that reaches it |
| `execute.cycle` | plan | functions execute each other in a cycle, reported once with its path of ids (`a -> b -> a`) |
| `plan.too-large` | plan | the plan has more than 100 000 steps: a function is expanded at every place that executes it, so a chain of functions that each execute the next twice doubles at every link |
| `expression.syntax` | core | an expression of a text a step evaluates or of a variable of the specification is empty (`${}`) or JEXL does not parse it; the range is the character where JEXL found the problem; a header or a variable of the specification has no address, and its field is `headers[name]` or `variables[name]` |
| `expression.unterminated` | core | a `${` that nothing closes; the range runs from the `${` to the end of the field's text |
| `query.syntax` | core | a jq query, an XPath expression or a regular expression does not compile; the field is `expression`, the range the character the library names (none for XPath, which does not say), and the message names the language and shows the query's text and the library's problem |
| `query.template` | core | the text of a jq or an XPath query holds a `${`: a query's text is not a template, and a value reaches a query through a binding; the range is the `${...}`, and the text is not compiled |
| `query.binding-name` | core | a binding of a query has a name the query cannot read as `$name` (a letter or an underscore, then letters, digits and underscores); the field is `bindings` |
| `query.binding-out-of-scope` | core | a query that is evaluated without the run's variables, the split query of a `ForEach` or a query under it, has bindings; the field is `bindings` |

A function the start function does not reach is not expanded, so an unknown function or a cycle among functions
nothing reaches is not an error: they never run.

`SpecificationCheck.of(specification)` (`io.descoped.dc.core.executor`) is the check of a specification: it compiles
it in both passes and gives the diagnostics of both, those of the first pass first, and whether one is an error; the
second pass runs only when the first gives a plan. It builds no worker, opens no topic, makes no HTTP client and
resolves no processor or certificate bundle. `WorkerBuilder.build()` runs the same check; when it finds an error,
`build()` throws `PlanException`, which carries the diagnostics and lists them in its message, one per line. So a
specification the check accepts is never refused by `build()` for a diagnostic. The server runs the check alone for
`POST /specifications/validate`, and answers a specification `PUT /tasks` refuses with its diagnostics (see
[REST API](rest-api.md#put-tasks)).

`SpecificationCheck.of(model)`, the check of the model of a specification, follows the development switch
`dc.engine`. At `nodes` (the default) it runs the checks on the model and the lowering, then both passes above on the
lowered nodes. At `model` it is the compile of the model for the engine that runs the model (`CompiledModel`, in
`io.descoped.dc.core.compile`): the checks on the model, the limits of dc (the `lower.*` codes, with the same messages,
addresses and fields) and the texts and queries a run evaluates (the `expression.*` and `query.*` codes, with the same
messages), with no lowering, no node and no plan; every diagnostic then has an address in the model's terms, also
those of the texts and queries, so the server places each at its text. See
[The engine that runs the model](new-engine.md#the-path-of-a-model).

### Worker

`io.descoped.dc.core.executor.Worker` runs one specification. `Worker.newBuilder()` returns a `WorkerBuilder`;
`build()` prepares the run:

1. Registers the services every run needs: the `ConfigurationMap`, a `Termination` flag, the `WorkerTasks` (the
   tasks the run leaves running), the `CommittedPositions`, the counters of the parallel handler
   (`ParallelHandler.Counters`), a `BufferedReordering`, and a `FixedThreadPool` of `data.collector.worker.threads`
   threads (default: available processors + 2).
2. Takes the `Specification` given to `WorkerBuilder.specification(Specification)`, or builds it from the
   `SpecificationBuilder` given to `specification(SpecificationBuilder)`, compiles it into its plan, and compiles the
   texts and the queries of the plan's steps ([The plan](#the-plan)). A specification that does not compile in either pass
   fails `build()` with a `PlanException`.
3. Resolves the processors: for each `Process` node the start function reaches, the name it gives is looked up among
   the `ProcessorProvider`s (found with `ServiceLoader`) and the classes registered with `WorkerBuilder.processor(Class)`
   (each under its qualified name). The classes are registered as a `ProcessorRegistry`, which `ProcessHandler` reads.
   A name that is neither fails `build()` with an `UnresolvedNameException` (code `process.unknown-processor`); a
   name is never turned into a class by loading it. For the engine that runs the model, the worker makes a function
   from a name to a new processor out of the same registry and its services, and the engine calls the processor's
   method on plain values, `process(Processor.Input)`.
4. Creates the HTTP `Client` through `Client.newClientBuilder()`, with the configured HTTP version, redirect policy,
   connect timeout and, when a certificate bundle is selected, its `SSLContext`. A bundle name that is not among the
   bundles loaded fails `build()` with an `UnresolvedNameException` (code `security.unknown-bundle`). See
   [The HTTP client](developer-guide.md#the-http-client).
5. Resolves the topic: the one given to `WorkerBuilder.topic(String)`, else the specification's `FlowContext` topic.
   It is the topic of everything the run does: the producers it opens, the committed positions it reads, the
   specification's variables that read the resume mark, and what it publishes. It registers the run value,
   `SpecificationRun`: this topic, the security, the specification's headers, variables and global state, and the
   variables given to the worker, which win over the specification's when the run starts. The handlers read the
   specification's context through it; the functions they run are the child steps of the plan.
6. Uses the `ContentStore` given to `WorkerBuilder.contentStore(ContentStore)`. Without one, it logs a warning and
   creates one with `ProviderConfigurator.configure(ContentStoreInitializer.class, ...)`, using the provider named by
   `content.stream.connector` (default `discarding`). A store made this way belongs to that worker: each `build()`
   makes its own, and the worker closes it when the run ends.
7. Builds the root `ExecutionContext`.

`Worker.run()` executes the plan's root step, the start function, on the calling thread. `Worker.runAsync()` runs it on
a thread of its own (`dc-worker-<worker id>`), never on the JVM's common pool. A run:

1. Calls each `WorkerObserver.start(WorkerObservable)`.
2. Tells the engine observers that the run starts (`runStarted`), with its settings.
3. Opens the producer of the topic, and of the page topic (`<topic>-pages`) when a paginate the start function reaches
   (`NodeWalker`) adds page content, and reads what earlier runs of the topic committed.
4. Evaluates the specification's variables, once, in the written order, into the context
   (`SpecificationRun.evaluateVariables`): after the producers are opened, so a variable that reads the resume mark
   reads what is committed. A variable given to the worker wins and is not evaluated. A failure fails the run here,
   before any request.
5. Executes the plan's root step with `Executor.execute(plan.root(), context)`.
6. Shuts down the thread pool. It waits 5 seconds, then cancels running tasks and waits up to 60 seconds.
7. Sets the `WorkerStatus`: `COMPLETED`, `CANCELED` when a `TerminationException` ended the run, or `FAILED`, and
   tells the engine observers (`runEnded`), before it shuts the pool down. On `FAILED` the health monitor takes a
   thread dump and keeps the stack trace.
8. Discards what the run buffered and did not publish. Then, unless `keepContentStoreOpenOnWorkerCompletion(true)`
   was set, closes the topic and the page topic (`<topic>-pages`) on the content store, and closes the content store
   if the worker made it. A store given to the builder is never closed by the worker.
9. Calls each `WorkerObserver.finish(WorkerObservable, WorkerStatus)`, in reverse order.

`Worker.terminate()` sets the `Termination` flag. The pagination loop and the parallel tasks check the flag and throw
`TerminationException`.

A worker built from a model runs on a second engine when the development switch `dc.engine` is `model`: the engine
that runs the model directly (`io.descoped.dc.core.engine`, not exported), with structured concurrency on virtual
threads and one writer of the stream. Such a worker is built without the lowering: `build()` runs the compile of the
model in place of step 2, resolves the processors of the model in step 3, does steps 4 to 6 as above, and registers
none of the services of step 1 but the `ConfigurationMap` and the `CommittedPositions`, and no `SpecificationRun`: no
node, plan or thread pool is made. The worker keeps everything around the run (the run's steps 1 to 3 and 6 to 9
above, with no pool to shut down) and calls `ModelEngine.run()` in place of steps 4 and 5; `terminate()` stops it too.
What differs between the engines is behind `EngineRun`: `NodeEngineRun` for today's engine, `ModelEngineRun` for the
engine that runs the model. Today's engine stays the default.
What the new engine is, how to run the tests on it, and every difference a caller can see are in
[The engine that runs the model](new-engine.md).

### The execution context

`io.descoped.dc.api.context.ExecutionContext` carries data from node to node. It has four parts:

| Part | Content |
|---|---|
| `services()` | A `Services` registry keyed by class, thirteen in all: `ConfigurationMap`, `Termination`, `WorkerTasks`, `CommittedPositions`, `ParallelHandler.Counters`, `BufferedReordering`, `FixedThreadPool`, `SpecificationRun`, `ProcessorRegistry`, `Client`, `ContentStore`, the worker's `WorkerEvent`, and when present `CertificateFactory`. |
| global state | Shared for the whole run: `global.topic`, the request `Headers` given to the worker. |
| `variables()` | Named values that expressions read, such as `${fromPosition}`. |
| state | Per-step values keyed by object or class: the `Response`, the `PageContext`, the `PositionObserver`. `state(key)` falls back to the global state. |

Each handler gets a context and returns a new one. `ExecutionContext.of(context)` copies the variables and state of a
context and shares its services and global state; `merge(context)` copies another context's state and variables into
it. When the run starts, before the start function, `Worker.run` puts the specification's variables, evaluated once in
the written order (`SpecificationRun.evaluateVariables`), into the run's first context, which every other context is
made from; a variable given to the worker is a value, never evaluated, and wins over the specification's of the same
name. Before a node handler runs, `AbstractNodeHandler.execute` lays the specification's context (from the run's
`SpecificationRun`) under the input context: its global state is added where the input context has none, so the
input context wins. Its request headers are not laid: an operation reads them from the `SpecificationRun` and fills
them at each request ([Operations](#operations)). The specification is not written to.

### Node handlers

`io.descoped.dc.core.executor.Executor.execute(step, context)` runs a plan step: it asks
`io.descoped.dc.core.handler.Handlers` for the handler of the step and calls its `execute(ExecutionContext)`. The
engine observers see the step's node, as its kind and id. `Handlers` is an explicit table: it maps each node type to
the constructor of its handler (`Get.class` to `GetHandler::new`), and nothing is scanned or loaded by name. A handler
is a class in the package `io.descoped.dc.core.handler` with a constructor that takes the plan step; `AbstractHandler`
keeps the step (`step`) and its node (`node`, of the handler's node type). A step's handler is looked up by the class
of the step's node: every node is a record, and its class is its type. A node type that is not in the table fails with
an `IllegalStateException` that names it. Each call creates a new handler instance. A handler runs a child node by its
child step, never by the node: the steps of an operation, the targets and the condition of a paginate, the body
publisher of a `Post` or `Put`, its producers, the validators, the response predicates, the queries, and the function
an `Execute` calls, which is the `Execute` step's child: nothing looks a function up at run time. A new node type is
added to the table; `HandlersTest` fails when a handler class of the package is missing from it.

| Table | Key | Classes |
|---|---|---|
| Handlers | The node type | `GetHandler`, `PostHandler`, `PutHandler`, `DeleteHandler`, `PaginateHandler`, `SequenceHandler`, `NextPageHandler`, `ParallelHandler`, `ForEachHandler`, `ExecuteHandler`, `ProcessHandler`, `AddContentHandler`, `PublishHandler`, `ConsoleHandler`, the query, condition, validator and body publisher handlers (29 in all) |
| Support handlers | The node type and a feature | `JqPathParser`, `JsonTokenParser`, `XPathParser`, `XmlTokenParser` (all `DocumentParserFeature`, in `io.descoped.dc.core.document`, which both engines use) |

Query nodes (`jqpath`, `xpath`, `regex`, `eval`, `body`, `jsonToken`, `xmlToken`) are evaluated through
`io.descoped.dc.core.handler.Queries`: `Queries.from(context, step)`, given the plan step of a query, returns a
`QueryFeature` with `evaluateList`, `evaluateObject` and `evaluateStringLiteral`. `Queries.parserFor(queryClass)`
returns the `DocumentParserFeature` that serializes and deserializes a document of that query type.

Expressions (`${...}`) are parsed and evaluated in data-collector-core, package `io.descoped.dc.core.el`, which the
module exports to JEXL only. Apache Commons JEXL runs in a sandbox (closed-world permissions, no `new`). An expression
sees a copy of the context's variables (`ExpressionScope`), `ENV` (the `spec.` keys of the configuration map, without
the prefix), `cast` (`ELCast`), `convert` (`ELConvert`), `contentStream` (`ELContentStream`, which reads the last
position of the topic) and the functions of the `ExpressionFunctions` providers (api, `io.descoped.dc.api.el`).

Each text is compiled once per run. `ExpressionCompiler` compiles a text as a `CompiledTemplate` (the literal pieces
and the parsed expressions between them) or as a `CompiledExpression` (the first expression, or the whole text), and
a handler asks the compiled form for what it needs: a text, a value, a position, a condition. A template filled into
a text dc uses (`CompiledTemplate.text`, with the field it fills) fails with an `EvaluationException` when one of its
expressions is `null`, so a `null` never becomes the text `null`; only the log line of a paginate's condition fills a
template with `null` as text (`CompiledTemplate.logText`). `WorkerBuilder.build()`
compiles every text the plan's steps evaluate and the specification's headers and text variables into
`CompiledTexts`, a table
keyed by the text and its form, and registers it in the run's services; the handlers read it there
(`CompiledTexts.of(context)`). The compiled forms are immutable and shared by the threads of the run. The table is
built by core's compile of the plan (`CompiledPlan`), which refuses a text with a wrong expression
([The plan](#the-plan)). A text the table does not hold, a text of a step run without a worker or one a step
evaluates in a context without the run's services (the until condition a paginate checks before it fetches the next
page), is compiled when it is evaluated and not kept. No handler compiles a value
the run gave a variable or a variable given to the worker: the specification's variables are evaluated once, from
their written texts, when the run starts, and their values are never evaluated again. How each field is evaluated is in the
[specification DSL](specification-dsl.md#expression-language).

A query's text is never a template: a value of the run reaches a jq or an XPath query through its `bindings`, a name
in the query to a variable of the run, which `QueryBindings` gives the query typed (jackson-jq's `Scope.setValue`, an
`XPathVariableResolver`). The same compile of the plan puts each jq query (a `JsonQuery`, immutable and safe for
threads) and each regular expression (a `Pattern`) into `CompiledQueries`, keyed by the text and its language, which
the run's services hold and the query handlers read (`CompiledQueries.of(context)`). An XPath expression is checked
when the plan is compiled and compiled each time it is evaluated: a compiled `XPathExpression` is not safe for threads,
and its prefixes resolve with the document it reads. A query of a step run without a worker, and the split query of
a `ForEach`, which is evaluated in a context without the run's services, is compiled when it is evaluated.

### Operations

`OperationHandler` is the base of `GetHandler`, `PostHandler`, `PutHandler` and `DeleteHandler`. For each request it:

1. Adds the headers of the specification context (from the run's `SpecificationRun`), each value a template filled
   in the request's scope, or, when the specification has none, the headers given to the worker with
   `WorkerBuilder.header(...)`, which are values and are sent as written. The two sets are not merged. Then it adds
   the node's own headers, templates too; a header in both sets is sent with both values, the specification's
   first. A `null` in a template fails the step before the request is sent.
2. Evaluates the URL expressions.
3. Sends the request with `Client.sendAsync` and waits up to `data.collector.http.request.timeout.seconds` seconds
   (default 15).
4. Runs the node's validators (`validate(...)`) on the response.
5. Retries on any exception, up to `data.collector.http.request.retryCount` attempts (default 3), with a pause of
   `data.collector.http.request.napOnRetryInMillis` between them. A failed validation is an exception, so it is retried
   too. A body streamed to a file gets a new handler of the same file for each attempt: the abandoned attempt is
   cancelled and writes no more, and the file is written from the start. With a `retryWhile(...)` rule, `GetHandler`
   repeats the request while the rule matches; only the first rule is used. When no attempt gives a response that
   passes validation, the function fails with `No response received` and the last failure as its cause.
6. When the request is a page of a `paginate` with `addPageContent(...)`, keeps the response body as the page's
   document (content key `page`) on its `PageContext`. `PaginationLifecycle` commits it to `<topic>-pages` with
   `addPaginationDocument` when the page is complete (see [Durable stream](#durable-stream)).
7. Runs the node's steps (`pipe(...)`) in order, each with the response in its state, and returns the variables named
   in `returnVariables(...)`. The first step that fails ends the function; the steps after it are not run.

When a `get` has a `sequence` step whose split query is `jsonToken()` or an `XmlToken` query (`new XmlTokenBuilder()`;
`Builders` has no `xmlToken()`), `GetHandler` streams the response body to a temporary file (`TempFileBodyHandler`).
`sequence` and `parallel` then read entries from the file with a token parser instead of holding the whole body in
memory.

### Pagination and prefetch

`paginate` repeats its targets (`iterate(execute(...))`) page by page, until an `until(...)` condition holds or a page
is the end of the stream. `PaginateHandler` (the specification's variables were evaluated when the run started)
hands over to `PaginationLifecycle`, which
keeps a queue of page futures and runs each page on the worker's `FixedThreadPool`.

`PaginationLifecycle` registers a `PositionObserver` in the context state. It is backed by `PrefetchAlgorithm`, which
counts positions:

- `sequence` reports the number of positions a page holds (`expected`).
- `publish` reports the number of positions it has published (`completed`).
- When the pending positions (expected minus completed) fall below the prefetch threshold (`prefetchThreshold(int)`),
  and no prefetch is already waiting for its `sequence` to report, it starts the next page. The next page starts from
  the output of the last page: its returned variables, such as `nextPosition`.

The prefetch threshold is a field of `PaginateBuilder`; it is 0 unless set, and a page is prefetched only when the
pending count is strictly below it.

The main loop polls the page queue. For each page it waits for the page and for all its parallel tasks, then stops when
the page is the end of the stream or the `until` condition holds for the next position variables. A page is the end of
the stream when its `sequence` finds no entries, or when it has no page context.

One pagination cycle:

```mermaid
sequenceDiagram
    participant PL as PaginationLifecycle
    participant Pool as FixedThreadPool
    participant PH as PaginateHandler
    participant OP as GetHandler
    participant SQ as SequenceHandler
    participant NP as NextPageHandler
    participant PA as ParallelHandler
    participant PU as PublishHandler
    participant PF as PrefetchAlgorithm
    participant CS as ContentStore

    PL->>Pool: run page (first page at start)
    Pool->>PH: doPage(context)
    PH->>OP: execute target through ExecuteHandler
    OP->>OP: keep the page document (when addPageContent)
    OP->>SQ: step: split the page into positions
    SQ->>PF: PositionObserver.expected(n)
    PF-->>PL: prefetch next page when pending is below threshold
    OP->>NP: step: read next position variables
    OP->>PA: step: one task per entry
    PA->>Pool: entry tasks (addContent, execute, publish)
    Pool->>PU: publish(position)
    PU->>CS: publish(topic, positions in order)
    PU->>PF: PositionObserver.completed(n)
    PF-->>PL: prefetch next page when pending is below threshold
    PL->>PL: join page and its entry tasks, then check end of stream and until condition
```

### Sequence, next page and parallel

- `sequence(splitQuery).expected(positionQuery)` splits the response into entries and reads the position of each.
  It adds the positions, in document order, to the run's `BufferedReordering` and to the page context, and reports the
  count to the `PositionObserver`. No entries means end of stream.
- `nextPage().output(name, query)` reads the variables for the next page from the response and records them in the
  page context.
- `parallel(splitQuery)` splits the response into entries and runs its steps for each entry as a task on the
  `FixedThreadPool`. `variable(name, query)` sets a variable from the entry. The futures are kept in the page context,
  so the pagination loop waits for them. With `data.collector.parallel.queueBuffer.threshold` set, `parallel` waits for
  the running tasks after every that many entries. With a token parser (a temporary file body), it waits after every
  1000 entries.
- `forEach(splitQuery)` runs its steps for each entry of the current body, one after the other, on the calling thread.
- `execute(functionId)` runs another function. `inputVariable(name, query)` sets a variable from the current entry or
  response; `requiredInput(name)` fails the run when a variable is missing.

`WorkerBuilder.stopAtNumberOfIterations(Integer)` (or `MAX_NUMBER_OF_ITERATIONS` in a specification's `globalState`)
ends the stream early. Each worker has its own count (#66): it adds one for each page and one for each entry the worker
fans out, and when it reaches the limit, the stream ends before the next entry. The page it ends in is not complete,
so it is not committed (see below).

### The content stream

A content store holds content per topic and position until the position is published:

1. `addContent(positionExpression, contentKey)` buffers content for a position. Inside `parallel`, it buffers the
   entry document (`bufferPaginationEntryDocument`), with the evaluated `storeState(...)` values in its metadata. In a
   function run by `execute` from `parallel`, or inside `forEach`, it buffers the response body (`bufferDocument`).
2. `publish(positionExpression)` checks that the position has buffered content. If it has, it locks the topic, marks
   the position completed in the run's `BufferedReordering`, and publishes the positions that are now in order.
3. `BufferedReordering` releases positions in the order `sequence` registered them. A completed position waits until
   every position before it has completed. Entries finish in any order on the thread pool, but positions are published
   in the order of the source.
4. `ContentStore.publish(topic, positions...)` turns each position's buffers into one message on the topic.

### Durable stream

A stream is durable, and a position committed in the store is never written again (#71, #72):

- **A page is committed when it is complete.** `PaginationLifecycle.completePage` joins the page's entries in page
  order, so every entry of the page, and of every page before it, is published. Only then does it write the page's
  document to `<topic>-pages`. A page in flight, a failed page, a page with no entries and a page the iteration limit
  cut are not committed, so the page topic's last position is always the last complete page. The page's body is held
  in memory until then, for every page in the prefetch window.
- **A resumed run skips what an earlier run committed.** When the worker starts, `CommittedPositions` reads the page
  topic's last position and the topic's last position. A page at the last complete page's position is not written
  again (the page topic keeps the document as first written). Its entries are not written again up to and including
  the last committed entry when that entry is in the page, so entries a grown last page gained are written; when it is
  not, all of them are skipped. In the first page that holds the last committed entry, the entries up to and including
  it, in the page's order, are completed without being written. Positions are compared by equality and page order
  only, never sorted. A skipped entry still runs its steps and is still expected by the reordering; only
  `publish` leaves it out and `discard`s its content.
- **A refused publish ends the run's publishing** (#78). `BufferedReordering` hands released positions on in order;
  once a hand-on fails (the store refused the publish), it releases nothing more and every later completion fails.
  So the topic ends before the refused positions, never with a gap, and a run that resumes after its last position
  writes them. The rawdata connector publishes what one publish holds in as many calls as rawdata-client's publish
  limit needs, in order, so a gap cannot open between those calls either.
- **An ended worker's unpublished content is discarded.** When a run ends, whatever its status, the worker terminates
  its pool and calls `ContentStore.discard(topic)` before its observers' `finish`, so a later run never publishes
  content of an earlier one.

With one writer per topic this holds for every way a specification resumes: from the last entry, from the next page
or on the last page.

It also holds across a crash of the process. rawdata-client 3.2 guarantees in every provider that a publish that
returned survives a crash of the process, and that once a producer of a topic exists, its last message holds
everything published before, a crashed process's publishes included. So the worker opens the producers of its topic,
and of the page topic when a paginate it reaches adds page content (behind an `Execute`, a `Parallel` or a `ForEach`
alike), before it or the specification's `contentStream` expressions read what is committed.

This rests on one assumption about deployment: with the `filesystem`, `gcs` and `s3` providers, `local-temp-folder` is on
durable, persistent storage, such as a persistent block device (AWS EBS, a GCE persistent disk) or a
`PersistentVolume`. On ephemeral storage (EC2 instance store, the container's writable layer, `emptyDir`, `tmpfs`) the
guarantees fall away: what was not uploaded is lost, and a resumed run does not know. A crash of the operating system
or the host, rather than the process, can lose up to `avro-file.sync.interval` bytes per topic that were not yet
forced to disk, also on durable storage. See [Administration](administration.md#content-store).

The content API is in `io.descoped.dc.api.content`: `ContentStore` (buffer, publish, lock, last position, monitor),
`ContentStream` (producers and consumers per topic), `ContentStreamProducer`, `ContentStreamConsumer`,
`ContentStreamBuffer` (a message: id, position, content by key, manifest) and `MetadataContent` (the metadata of one
content item). A `ContentStreamBuffer` id is a UUIDv7, ordered with `TimeOrderedIds.ORDER`.

### Content store connectors

A connector is a `ServiceLoader` provider of `io.descoped.dc.api.content.ContentStoreInitializer`, which extends
`ProviderInitializer<ContentStore>` from service-provider-api. Its class is annotated with `@ProviderName`.
`ProviderConfigurator.configure(ContentStoreInitializer.class, name, configuration)` picks the provider with that name,
checks the keys it requires, and calls `initialize(configuration)`. The name comes from the configuration key
`content.stream.connector`.

| Provider name | Initializer | Required keys | Behaviour |
|---|---|---|---|
| `discarding` | `DiscardingContentStoreInitializer` | none | Does what `rawdata` does, and drops the content: it checks topic names, positions, entry state and the limits of a publish, counts what it is given, and remembers the last published position of each topic in memory. |
| `rawdata` | `RawdataClientContentStoreInitializer` | `rawdata.client.provider` | Creates a `RawdataClient` with `RawdataClient.create(configuration)` and writes each published position as one rawdata message. |

Every connector behaves the same from the caller's view. `ContentStoreContract` in data-collector-testutils is the
test of it, and each connector's tests extend it (`rawdata` on the memory provider, on the filesystem provider and with
encryption on; `discarding`). What the contract says:

- **Topic names** are 1 to 100 of `A-Z a-z 0-9 _ . -`, starting with a letter or a digit (`ContentTopics`). Another name
  is refused with `IllegalArgumentException` wherever the store reads or writes the topic. A page topic is the topic's
  name with `-pages` added, so a topic that has pages is at most 94 characters.
- **Buffering** takes a document under a position and a content key, in the order given. A content key buffered again
  replaces the content and adds a manifest entry. A document without a position, a content key, content or a request
  is refused with `NullPointerException`; an entry state that is not a string, an integer or a boolean with
  `IllegalStateException`. Nothing of a refused document is buffered.
- **Publishing** writes the positions in the order given and drops their buffers. A position with nothing buffered, or
  named twice, is refused with `IllegalArgumentException` before anything is written.
- **Limits** (`ContentStore.limits()`, a `ContentStoreLimits`): the longest position, in UTF-8 bytes
  (`rawdata.limits.max-position-bytes`, 2000), and the most one write carries (`rawdata.limits.max-publish-bytes`,
  256 MiB). They are rawdata-client's keys and defaults, and every connector reads them. A position counts 32 bytes,
  its own bytes, and for each content 10 bytes, the content key's bytes and the stored length; the manifest is one of
  the contents. A publish of many positions goes in as many writes as it needs. A position longer than the limit, or
  one that no write can hold, is refused with `IllegalArgumentException` when its write is checked: the writes before
  it are stored, and every buffer of the publish is dropped.
- **The last position** of a topic is the last one written to it, as soon as the publish returns. What was written can
  be read again, from a connector that keeps it, once the topic is closed.
- **After `close()`**, reading the last position, buffering and publishing throw `ClosedContentStreamException`.
- **The monitor** is one for the store's life, is up while the store is open, and counts what the store is given.

What differs, by design:

| | `rawdata` | `discarding` |
|---|---|---|
| Content | written | dropped: no last message, and a consumer receives nothing |
| Last positions | in the topic, so they outlive the store (the memory provider: for as long as its client lives) | in memory, gone with the store |
| Message ids | UUIDv7 | none |
| Encryption | optional; the stored lengths, and so the sizes the limits and the monitor count, are then more than the lengths given | none |
| Required configuration | `rawdata.client.provider` | none |

`content-length` in a manifest entry is the length of the content as the connector was given it. With encryption on,
the stored content is longer. An entry's manifest describes the request that fetched the page the entry was cut from
(its URL, status and headers) with the entry's own length.

The `rawdata` connector:

- Writes one message per published position. The message holds every content key buffered for the position, and a
  `manifest.json` entry: a JSON array with the metadata of each content item. The request and response headers in it
  keep their names; the values of secret headers are masked (see
  [Administration](administration.md#secrets-in-logs-messages-and-health)).
- Writes a page document to `<topic>-pages` and publishes it at once when the engine commits the page (when the page
  is complete).
- `discard(topic, positions...)` and `discard(topic)` drop buffered content without writing it.
- Encrypts content and manifest with AES-256 (encryption-util) when it finds both an encryption key and salt that are
  not empty. They are read through secrets-client, from the configuration (`rawdata.encryption.key`,
  `rawdata.encryption.salt`), from a properties file, or from Google Secret Manager, depending on
  `rawdata.encryption.provider`. Without any `rawdata.encryption.*` key, content is not encrypted; once one is set,
  encryption fails closed: a missing or empty key or salt, or an unknown provider, stops the store from being created.
  See [Administration](administration.md) for the keys.
- Keeps a lock per topic, so concurrent publishes to a topic are serialized.

The server's defaults select the `rawdata` connector with the rawdata-client `memory` provider. The rawdata providers
on the server's module path are `filesystem`, `gcs`, `s3` and `postgres` (run-time dependencies), plus `memory` and
`discard`, which ship in rawdata-client-api.

## The server

### The application (data-collector-server-base)

`io.descoped.dc.application.server.UndertowApplication.initializeUndertowApplication(...)` builds the application from
a `DynamicConfiguration`:

1. Registers the Prometheus JVM and process metrics (`JvmMetrics`), unless `prometheus.defaultExports.disabled` is
   `true`.
2. Sets the start time of the application metrics and creates the `HealthResourceFactory`, which scans the packages
   under `io.descoped.dc` with ClassGraph for implementations of `HealthResource`.
3. Discovers and creates the components, services and controllers, in that order. Discovery reads every
   `META-INF/services/<interface name>` resource with ClassGraph and loads each listed class with `Class.forName`; it
   does not use `ServiceLoader`, and no `provides` clause is needed.
4. Chooses the authenticator named by `http.authentication.provider` (default `bearer`) with `ServiceLoader` and
   initializes it; the server does not start without one. Builds an Undertow server listening on `http.host` and
   `http.port`, with the authentication handler in front of the dispatcher, and a CORS handler in front of that when
   `http.cors.allow.origin` is set.

The three extension points are in `io.descoped.dc.application.spi`:

| Interface | Methods | Created with | Lifecycle |
|---|---|---|---|
| `Component` | `initialize()`, `isOpen()`, `getDelegate()`, `close()` | the `DynamicConfiguration`, the `BusinessSSLResourceSupplier`, earlier components | `initialize()` at creation, `close()` at `stop()` |
| `Service` | `isEnabled()`, `start()`, `stop()` | the above, plus the `HealthResourceFactory` | only enabled services are kept; `start()` at `start()`, `stop()` at `stop()` |
| `Controller` | `contextPath()`, `allowedMethods()`, and Undertow's `handleRequest(HttpServerExchange)` | the above, plus the enabled services | handles requests under its context path |

Each class is created by `io.descoped.dc.api.services.ObjectCreator`: it picks the first public constructor whose
parameter types are all registered. See [Extending the server](developer-guide.md#extending-the-server).

Routing (`DispatchController`): `/ping` answers 200. Otherwise the dispatcher takes the first path segment and
passes the request to the controller whose context path is `/<segment>`. With no such controller it answers 404. The controllers do their own method and path matching.

Authentication (`AuthenticationHandler`): every request is passed to the authenticator on a worker thread; a request
it refuses gets `401` with the authenticator's `WWW-Authenticate` challenge. The built-in `BearerTokenAuthenticator`
compares the SHA-256 digests of the presented and the configured token in constant time.

CORS (`CORSHandler`) is on only when `http.cors.allow.origin` is set (a comma separated list of regular expressions),
and also reads `http.cors.allow.methods`, `http.cors.allow.header`, `http.cors.allow.credentials` and
`http.cors.allow.max-age`. It answers preflights before authentication.

`server-base` registers two controllers:

- `HealthController` on `/health`, with `/health/alive` and `/health/ready`. `/health` renders every health resource
  that agrees to render for the query parameters, sorted by `@HealthRenderPriority`. The status is `UP` when every
  resource that reports `isUp()` is up. The `configuration` resource masks values whose key contains `pass`, `pwd`,
  `secret`, `credential`, `token` or `encryption`.
- `MetricsController` on `/metrics`: the Prometheus text format of the default `PrometheusRegistry`, filtered by
  `name[]` query parameters.

`io.descoped.dc.application.server.Configurations` builds the configuration sources: class path and file properties,
environment variables with a prefix, system properties. Values are literal. See [Administration](administration.md).

The endpoints are described in [REST API](rest-api.md).

### The server (data-collector-server)

`io.descoped.dc.server.Server.main` builds the configuration (in order:
`application-defaults.properties` from the class path, `/conf/application-defaults.properties`,
`/conf/application.properties`, `/conf/application-override.properties`, environment variables with the prefix `DC_`,
system properties) and starts the `UndertowApplication`. When `data.collector.sslBundle.provider` is set, it passes a
`BusinessSSLResourceSupplier` that reads the certificate bundle from Google Secret Manager.

The server registers these classes in `META-INF/services`:

| Kind | Class | Role |
|---|---|---|
| Component | `BusinessSSLResourceComponent` | Holds the `BusinessSSLResourceSupplier`, or null. |
| Component | `ContentStoreComponent` | Creates the server's one `ContentStore` from `content.stream.connector`. |
| Component | `RecoveryContentStoreComponent` | A second `ContentStore` for recovery, created without the encryption key and salt, so encrypted messages are copied as they are. |
| Service | `WorkerService` | Creates and tracks workers. |
| Service | `RawdataFileSystemService` | Enabled by `data.collector.rawdata.dump.enabled`: consumes a topic and writes its messages to files. |
| Service | `IntegrityCheckService` | Integrity check jobs. |
| Service | `RecoveryService` | Recovery jobs. |
| Controller | `TaskController` | `/tasks` |
| Controller | `IntegrityCheckController` | `/check-integrity` |
| Controller | `RecoveryController` | `/recovery` |
| Controller | `SpecificationController` | `/specifications` |

Tasks: `TaskController` takes the body of `PUT /tasks`, the text of a specification, on a worker thread: Undertow
hands over a body that was not all there at the first read on the connection's I/O thread, and the controller then
dispatches, because reading, compiling and building the worker may block. `SpecificationBody.check` (package
`io.descoped.dc.server.specification`) reads the text into the model (`SpecificationReader`) and stops at the
reader's mistakes; otherwise it runs `SpecificationCheck.of(model)` and gives each diagnostic of the check its place
in the text (`DiagnosticPlaces`, through the reader's `SourceMap`), as its origin. A text with an error is refused
with every diagnostic, warnings too; otherwise the controller calls `WorkerService.createOrRejectTask` with the model.
Only one worker may run per specification id; a second is rejected with 409. A processor or a certificate bundle the
server does not have makes `build()` refuse it (`UnresolvedNameException`). Each refusal reaches the controller as a
`RefusedSpecificationException` with its diagnostics, and `DiagnosticsAnswer` writes them as the JSON of the `400`
answer ([REST API](rest-api.md#put-tasks)). No message of the reader or the checks shows a string, a raw literal or
an expression of the text, which may hold a credential; the answer and the log show the messages and codes only.
`SpecificationController` serves `POST /specifications/validate`: it checks the body the same way and answers with
the same diagnostic objects; it builds no worker.
`WorkerService` builds a `Worker` with the server configuration, the shared `ContentStore`, a `WorkerObserver`, and
either the certificate directory `data.collector.certs.directory` (when it is set) or the Google Secret
Manager supplier. `WorkManager` runs it with `Worker.runAsync()`. On start, the observer adds a
`HealthWorkerResource` for the worker, with the shared store's `HealthContentStreamMonitor`, and adds the resource's
`HealthWorkerMonitor` to the engine observers (`EngineObservers.instance().add`); on finish, it removes the monitor
from the engine observers and moves the resource to the worker history. `DELETE /tasks/<id>` terminates the
worker.

Integrity check: `IntegrityCheckService` starts a job per topic. The job consumes the topic up to its last position,
writes each message's id and position to an LMDB database (`IntegrityCheckIndex`), then reads the index in order and writes a
JSON report of positions that occur more than once, and a summary. The database and reports live under
`data.collector.integrityCheck.database.location` (default `lmdb` in the working directory), one directory per topic.
A check and a recovery claim their topics (`TopicClaims`), so the two never work on one topic at once, and a target
topic has one recovery. A running task does not claim its topic there: a check of a topic that a task is writing is
allowed.

Recovery: `RecoveryWorker` reads the first and last position of a topic from its integrity check database, copies the
topic's messages from the `ContentStore` to a target topic on the recovery content store, publishing every 1000
positions. It then reads the target topic from the last recovered message's timestamp and writes the positions it
finds to `tail-report.json`.

## Metrics and monitoring

### Prometheus metrics

The engine reports what it does to the engine observers, `io.descoped.dc.api.observer.EngineObserver`, the
providers that `java.util.ServiceLoader` finds; `io.descoped.dc.core.metrics.PrometheusEngineObserver` is core's own.
Nobody installs anything: a specification, a library user and the server get the same metrics.

| Event | Reported by |
|---|---|
| a worker starts and finishes | `Worker`, through a `WorkerObserver` of its own that runs first |
| a run starts, with its settings (`runStarted`), and ends, with its outcome (`runEnded`) | `Worker`: after the worker observers have started; when the outcome is known, before the worker stops its pool, closes its topics and tells its worker observers. After a run that failed or was cancelled, tasks of the pool that are still at work can send their events after `runEnded`, until the pool has stopped |
| a node executes | `Executor.execute`, the one place every plan step runs through |
| a request is sent, answered or fails | `ObservedClient`, which `Worker` wraps around the client it registers |
| an attempt fails, a request is tried again, the request of an HTTP node completes, with its duration | `OperationHandler`, in its retry loop |
| a GET step fails | `GetHandler` |
| a paginate starts, with its prefetch threshold; a page starts, completes, and its entries complete | `PaginateHandler`, `PaginationLifecycle` |
| a page expects positions, positions complete | `PrefetchAlgorithm`, the paginate's position observer |
| an entry fans out | `ParallelHandler` |
| positions are released in order and published; a topic's last position is read | `PublishHandler`, `EvaluateLastContentStreamPosition` |
| the content store adds a page, buffers, publishes | `ObservedContentStore`, which `Worker` wraps around the store it registers |

The engine calls the observers synchronously, on its own thread, in the order of their class names, and then those
added for a while with `EngineObservers.instance().add(observer)` (until `remove`), in the order they were added. A
`RuntimeException` an observer throws is logged once per observer and event, with its class only, and never fails the
engine; an `Error` is not caught. The events
carry ids, node types, the request's location, topics, positions, counts and durations; never bodies or request
headers. The start of a run (`RunEvent`) carries its settings as the health output shows them: the HTTP timeouts, the
size of the pool, the certificate bundle's name and the specification's headers, with the values of secret headers
masked. The worker, run, node and position events carry the worker's id, so that an observer can tell the workers of
one JVM apart; every context of a run holds its `WorkerEvent` in its services. An event
that takes time returns an `Observation`, closed when the work ends: a timer here, a span for a tracing provider.

2.x measured the client and the content store with ByteBuddy agents that rewrote their methods; under JDK 27's named
modules they recorded nothing (#25), and dc has no agent.

| Metric | Type | Labels | Measures |
|---|---|---|---|
| `dc_client_request_started` | counter | `location` | Requests started |
| `dc_client_request_completed` | counter | `location`, `statusCode`, `emptyResponse` | Requests that returned a response |
| `dc_client_request_failure` | counter | `location` | Requests that failed, and GET steps that threw |
| `dc_client_request_duration` | histogram | `location` | Request duration in seconds |
| `dc_content_stream_pagination_page_publish_count` | counter | `topic` | Pages written with `addPaginationDocument` |
| `dc_content_stream_pagination_page_publish_duration` | histogram | `topic` | Duration of `addPaginationDocument` |
| `dc_content_stream_buffer_pagination_entry_count` | counter | `topic` | Entries buffered |
| `dc_content_stream_buffer_entry_document_count` | counter | `topic` | Documents buffered |
| `dc_content_stream_pagination_entry_publish_position_count` | counter | `topic` | Positions published |
| `dc_content_stream_pagination_entry_publish_position_duration` | histogram | `topic` | Duration of `publish` |
| `dc_client_request_retry` | counter | `location` | Requests tried again after a failure |
| `dc_worker_started` | counter | `specification` | Workers started |
| `dc_worker_finished` | counter | `specification`, `status` | Workers finished: `COMPLETED`, `CANCELED` or `FAILED` |
| `dc_node_duration` | histogram | `type` | Node execution duration in seconds, by node type (`Get`, `Paginate`, …) |
| `dc_node_failure` | counter | `type` | Node executions that threw |
| `dc_pagination_page` | counter | `node` | Pages completed, by the paginate node's id |
| `dc_parallel_entry` | counter | | Entries fanned out by parallel nodes |
| `dc_application_since` | gauge | | Start time of the application, in epoch milliseconds |
| `dc_application_uptime` | gauge | | Time since the start of the application, in milliseconds; a callback gauge, read at each scrape |

`location` is the scheme, host and (when not 80 or 443) port of the request URL. The Prometheus client (client_java
1.x) adds `_total` to counter names in the text format, and `_bucket`, `_count` and `_sum` to histograms. The
histograms are classic histograms with the buckets of simpleclient, 0.005 to 10 seconds. The JVM and process metrics
of `JvmMetrics` are also exported.

### Health

Health resources implement `io.descoped.dc.api.health.HealthResource` and are rendered by `/health`:

| Resource | Name | Module | Rendered |
|---|---|---|---|
| `HealthApplicationResource` | `application` | server-base | always |
| `HealthModuleInfoResource` | `modules` | server-base | always |
| `HealthConfigResource` | `configuration` | server-base | with `config` or `all` |
| `HealthContextsResource` | `contexts` | server-base | with `contexts` or `all` |
| `HealthRuntimeInfoResource` | `runtime` | server-base | with `runtime` or `all` |
| `HealthWorkerResource` | `worker-<id>` | core | one per running worker, added by `WorkerService` |
| `HealthWorkerHistoryResource` | `worker-history` | core | always |
| `HealthThreadsResource` | `thread-info` | core | with `threads` or `all` |

A worker's `HealthWorkerMonitor` is an engine observer, made for that worker and fed by its events only: it hears
every event and keeps those that carry its worker's id. From them it records the specification, status, timestamps,
thread pool, request counts and durations, failed attempts, prefetch threshold and count, expected and completed
positions, and the first and last released position. The one part that is not an event is the content store's own
`HealthContentStreamMonitor` (counts, sizes and write durations of pages, entries, documents and publishes), which the
monitor is given when it is made and shows from the start of the run. Each value is an atomic reference or counter of
its own: the events come on the worker's thread and its pool's, and `/health` reads them on another.

| Health field | Event |
|---|---|
| `status`, `specificationId`, `name`, `started`, `start-function`, `start-function-id`, `security`, `thread-pool`, `request-info` timeouts and headers, `content-stream.topic` | `runStarted` |
| `status`, `ended`, `failure-cause`, `thread-dump` | `runEnded` |
| `request-count`, `last-request-duration-millis`, `avg-request-duration-millis` | `requestCompleted` |
| `retry-on-failure-count` | `attemptFailed` |
| `prefetch-threshold` | `paginateStarted` |
| `prefetch-count` | `pageStarted` (up), `pageEntriesCompleted` (down) |
| `expected-count`, `completed-count` | `positionsExpected`, `positionsCompleted` |
| `content-stream.start-position`, `content-stream.last-position` | `positionsReleased`, `positionRead` |

## Class diagrams

The diagrams show the main types and their relations. They leave out most methods.

### DSL nodes

The nodes that control the flow are records of `io.descoped.dc.api.node`, each beside the interfaces of its family
(`Node`, `NodeWithId`, `Operation`). Their lists and maps are unmodifiable copies, keep the order they were given in
and may hold `null`. The URL of an operation and the content key of an `AddContent` are a `Template`; the position
of an `AddContent` and of a `Publish` is an `Expression`. The request headers are a map of names to values, not a
`Headers`; the handler adds them to each request it sends. A URL or a header value may hold a secret, so `Get`,
`Post`, `Put` and `Delete` print their kind and id only, and `AddContent` prints no value of its state.

```mermaid
classDiagram
    direction BT
    class Base
    <<interface>> Base
    class Node
    <<interface>> Node
    class NodeWithId {
        id()
    }
    <<interface>> NodeWithId
    class Operation {
        url()
        headers()
        responseValidators()
        steps()
        returnVariables()
    }
    <<interface>> Operation
    class Get {
        id
        Template url
        headers
        retryWhile
        responseValidators
        steps
        returnVariables
    }
    <<record>> Get
    class Post {
        id
        Template url
        headers
        bodyPublisher
        responseValidators
        steps
        returnVariables
    }
    <<record>> Post
    class Put {
        id
        Template url
        headers
        bodyPublisher
        responseValidators
        steps
        returnVariables
    }
    <<record>> Put
    class Delete {
        id
        Template url
        headers
        responseValidators
        steps
        returnVariables
    }
    <<record>> Delete
    class Paginate {
        id
        variables
        targets
        threshold
        condition
        addPageContent
        positionVariable
    }
    <<record>> Paginate
    class Sequence {
        splitToListQuery
        expectedQuery
    }
    <<record>> Sequence
    class NextPage {
        outputs
    }
    <<record>> NextPage
    class Parallel {
        splitQuery
        variables
        steps
    }
    <<record>> Parallel
    class ForEach {
        splitToListQuery
        steps
    }
    <<record>> ForEach
    class Execute {
        executeId
        requiredInputs
        inputVariables
    }
    <<record>> Execute
    class Process {
        processor
        requiredOutputs
    }
    <<record>> Process
    class AddContent {
        Expression positionVariableExpression
        Template contentKey
        state
    }
    <<record>> AddContent
    class Publish {
        Expression positionVariableExpression
    }
    <<record>> Publish
    class Console
    <<record>> Console
    class Query
    <<interface>> Query
    class Condition
    <<interface>> Condition
    class Validator
    <<interface>> Validator

    Node --|> Base
    Query --|> Base
    Condition --|> Base
    NodeWithId --|> Node
    Operation --|> NodeWithId
    Paginate --|> NodeWithId
    Get --|> Operation
    Post --|> Operation
    Put --|> Operation
    Delete --|> Operation
    Sequence --|> Node
    NextPage --|> Node
    Parallel --|> Node
    ForEach --|> Node
    Execute --|> Node
    Process --|> Node
    AddContent --|> Node
    Publish --|> Node
    Console --|> Node
    Operation --> "*" Node : steps
    Operation --> "*" Validator : responseValidators
    Paginate --> "*" Execute : targets
    Paginate --> Condition : condition
```

The queries, conditions, validators and request bodies are records of `io.descoped.dc.api.node` too, each beside the
interface of its family. Their lists and maps are unmodifiable, keep the order they were given in and may hold
`null`. A text the engine evaluates is a `Value`: a `Template` (text with `${...}` in it, which gives text) or an
`Expression` (which gives a value); the query texts of `JqPath`, `XPath` and `RegEx` are plain text, never a
template, and a `JqPath` or an `XPath` reads values of the run through its `bindings`.

```mermaid
classDiagram
    direction BT
    class Base
    <<interface>> Base
    class Leaf
    <<interface>> Leaf
    class Query
    <<interface>> Query
    class JqPath {
        expression
        bindings
    }
    <<record>> JqPath
    class XPath {
        expression
        bindings
    }
    <<record>> XPath
    class RegEx {
        query
        expression
    }
    <<record>> RegEx
    class Eval {
        query
        bind
        Expression expression
    }
    <<record>> Eval
    class JsonToken
    <<record>> JsonToken
    class XmlToken
    <<record>> XmlToken
    class Body
    <<record>> Body
    class Condition
    <<interface>> Condition
    class WhenVariableIsNull {
        identifier
    }
    <<record>> WhenVariableIsNull
    class WhenExpressionIsTrue {
        Expression expression
    }
    <<record>> WhenExpressionIsTrue
    class Validator
    <<interface>> Validator
    class HttpStatusValidation {
        success
        failed
    }
    <<record>> HttpStatusValidation
    class HttpStatusRetryWhile {
        statusCode
        duration
        amount
    }
    <<record>> HttpStatusRetryWhile
    class ResponsePredicate
    <<interface>> ResponsePredicate
    class BodyContains {
        query
        equalToStringLiteral
    }
    <<record>> BodyContains
    class OperationPublisher
    <<interface>> OperationPublisher
    class BodyPublisher {
        encoding
        plainText
        urlEncodedData
        parts
    }
    <<record>> BodyPublisher
    class BodyPublisherProducer
    <<interface>> BodyPublisherProducer
    class StringBodyPublisherProducer {
        Template text
    }
    <<record>> StringBodyPublisherProducer
    class IdentityTokenBodyPublisherProducer
    <<interface>> IdentityTokenBodyPublisherProducer
    class JwtTokenBodyPublisherProducer {
        identity
        bindTo
        Template token
    }
    <<record>> JwtTokenBodyPublisherProducer
    class Identity {
        id()
    }
    <<interface>> Identity

    Leaf --|> Base
    Query --|> Base
    Condition --|> Base
    JqPath --|> Query
    XPath --|> Query
    RegEx --|> Query
    Eval --|> Query
    JsonToken --|> Query
    XmlToken --|> Query
    Body --|> Query
    WhenVariableIsNull --|> Condition
    WhenExpressionIsTrue --|> Condition
    Validator --|> Leaf
    HttpStatusValidation --|> Validator
    HttpStatusRetryWhile --|> Validator
    ResponsePredicate --|> Leaf
    BodyContains --|> ResponsePredicate
    OperationPublisher --|> Leaf
    BodyPublisher --|> OperationPublisher
    BodyPublisherProducer --|> Leaf
    StringBodyPublisherProducer --|> BodyPublisherProducer
    IdentityTokenBodyPublisherProducer --|> BodyPublisherProducer
    JwtTokenBodyPublisherProducer --|> IdentityTokenBodyPublisherProducer
    Identity --|> Leaf
    JwtTokenBodyPublisherProducer --> Identity : identity
```

`JwtIdentity` (`id`, `headerClaims`, `claims`) is a record of the family `Identity`; `JwtHeaderClaims` and
`JwtClaims` are values, and each of their setters gives a new one. `FlowContext` and `Security` are records of the
family `Configuration`, a `Leaf`. `FlowContext` is plain data: `headers`, `variables` and `globalState`, and
`topic()`; its `toString` prints names and keys, never a value. An `Execute` names its function
by `executeId()`; the plan expands the call, so the function is the child step of the `Execute`'s step
([The plan](#the-plan)).

### DSL builders

The builders in `io.descoped.dc.api.node.builder`. `SpecificationBuilder` collects the functions by id and builds them.
A builder is a mutable tool, not a value: it has no `equals`, `hashCode` or `toString` of its own, so it compares by
identity and prints none of its settings (which hold URLs, header values and bodies). What a builder builds is the
value: two specifications are compared by the records they build.

```mermaid
classDiagram
    direction BT
    class LeafNodeBuilder
    <<abstract>> LeafNodeBuilder
    class NodeBuilder
    <<abstract>> NodeBuilder
    class NodeWithIdBuilder
    <<abstract>> NodeWithIdBuilder
    class OperationBuilder
    <<abstract>> OperationBuilder
    class QueryBuilder
    <<abstract>> QueryBuilder
    class ConditionBuilder
    <<abstract>> ConditionBuilder
    class ConfigurationBuilder
    <<abstract>> ConfigurationBuilder
    class SpecificationBuilder {
        configure()
        function()
        end()
    }
    class GetBuilder
    class PostBuilder
    class PutBuilder
    class DeleteBuilder
    class PaginateBuilder {
        variable()
        iterate()
        prefetchThreshold()
        until()
        addPageContent()
    }
    class SequenceBuilder {
        expected()
    }
    class NextPageBuilder {
        output()
    }
    class ParallelBuilder {
        variable()
        pipe()
    }
    class ExecuteBuilder {
        requiredInput()
        inputVariable()
    }
    class AddContentBuilder {
        storeState()
    }
    class PublishBuilder
    class SpecificationContextBuilder {
        topic()
        header()
        variable()
        globalState()
    }
    class SecurityBuilder {
        sslBundleName()
        identity()
    }

    NodeWithIdBuilder --|> NodeBuilder
    OperationBuilder --|> NodeWithIdBuilder
    PaginateBuilder --|> NodeWithIdBuilder
    GetBuilder --|> OperationBuilder
    PostBuilder --|> OperationBuilder
    PutBuilder --|> OperationBuilder
    DeleteBuilder --|> OperationBuilder
    QueryBuilder --|> NodeBuilder
    ConditionBuilder --|> NodeBuilder
    SequenceBuilder --|> NodeBuilder
    NextPageBuilder --|> NodeBuilder
    ParallelBuilder --|> NodeBuilder
    ExecuteBuilder --|> NodeBuilder
    AddContentBuilder --|> NodeBuilder
    PublishBuilder --|> NodeBuilder
    ConfigurationBuilder --|> LeafNodeBuilder
    SpecificationContextBuilder --|> ConfigurationBuilder
    SecurityBuilder --|> ConfigurationBuilder
    SpecificationBuilder --> "*" NodeWithIdBuilder : functions
    SpecificationBuilder --> "*" ConfigurationBuilder : configure
```

Every builder builds the record of the same name (`GetBuilder.build` returns a `Get`, `JqPathBuilder.build` a
`JqPath`), and building does not change the builder. An operation built without a validator gets the default one, a
status 200, in the record it builds, not in the builder. A builder takes text as `String` and wraps the text the engine
evaluates in a `Template` or an `Expression`.

### Handlers

The handler hierarchy in `io.descoped.dc.core.handler`, and how pagination uses it:

```mermaid
classDiagram
    direction BT
    class Execution {
        execute(ExecutionContext)
    }
    <<interface>> Execution
    class QueryFeature {
        evaluateList()
        evaluateObject()
        evaluateStringLiteral()
    }
    <<interface>> QueryFeature
    class AbstractHandler~N~ {
        step
        node
    }
    <<abstract>> AbstractHandler
    class AbstractNodeHandler~T~
    <<abstract>> AbstractNodeHandler
    class AbstractQueryHandler~N~
    <<abstract>> AbstractQueryHandler
    class OperationHandler~T~
    <<abstract>> OperationHandler
    class GetHandler
    class PostHandler
    class PutHandler
    class DeleteHandler
    class PaginateHandler {
        doPage()
    }
    class PaginationLifecycle
    class PrefetchAlgorithm {
        getPositionObserver()
    }
    class SequenceHandler
    class NextPageHandler
    class ParallelHandler
    class ExecuteHandler
    class AddContentHandler
    class PublishHandler
    class JqPathHandler
    class XPathHandler
    class Handlers {
        createHandlerFor()
        createSupportHandlerFor()
    }
    class Executor {
        execute(PlanStep, ExecutionContext)
    }

    AbstractHandler ..|> Execution
    AbstractNodeHandler --|> AbstractHandler
    AbstractQueryHandler --|> AbstractHandler
    AbstractQueryHandler ..|> QueryFeature
    OperationHandler --|> AbstractNodeHandler
    GetHandler --|> OperationHandler
    PostHandler --|> OperationHandler
    PutHandler --|> OperationHandler
    DeleteHandler --|> OperationHandler
    PaginateHandler --|> AbstractNodeHandler
    SequenceHandler --|> AbstractNodeHandler
    NextPageHandler --|> AbstractNodeHandler
    ParallelHandler --|> AbstractNodeHandler
    ExecuteHandler --|> AbstractNodeHandler
    AddContentHandler --|> AbstractNodeHandler
    PublishHandler --|> AbstractNodeHandler
    JqPathHandler --|> AbstractQueryHandler
    XPathHandler --|> AbstractQueryHandler
    PaginateHandler ..> PaginationLifecycle : creates
    PaginationLifecycle ..> PrefetchAlgorithm : creates
    Executor ..> Handlers : createHandlerFor
```

### HTTP client

The client abstractions in `io.descoped.dc.api.http` and their `java.net.http` implementation in
`io.descoped.dc.core.http`. The implementations are registered with `provides` in `io.descoped.dc.core` and found
with `ServiceLoader` (`uses` in `io.descoped.dc.api`).

```mermaid
classDiagram
    direction BT
    class Client {
        newClientBuilder()
        send()
        sendAsync()
        version()
    }
    <<interface>> Client
    class ClientBuilderApi["Client.Builder"]
    <<interface>> ClientBuilderApi
    class Request {
        newRequestBuilder()
        url()
        method()
        headers()
    }
    <<interface>> Request
    class RequestBuilderApi["Request.Builder"]
    <<interface>> RequestBuilderApi
    class Response {
        url()
        headers()
        statusCode()
        body()
        bodyHandler()
    }
    <<interface>> Response
    class ResponseBuilderApi["Response.Builder"]
    <<interface>> ResponseBuilderApi
    class BodyHandler~T~ {
        body()
    }
    <<interface>> BodyHandler
    class Headers
    class HttpClientDelegate
    class ClientBuilder["HttpClientDelegate.ClientBuilder"]
    class HttpRequestDelegate
    class RequestBuilder["HttpRequestDelegate.RequestBuilder"]
    class HttpResponseDelegate
    class ResponseBuilder["HttpResponseDelegate.ResponseBuilder"]
    class FileBodyHandler
    class TempFileBodyHandler

    HttpClientDelegate ..|> Client
    ClientBuilder ..|> ClientBuilderApi
    HttpRequestDelegate ..|> Request
    RequestBuilder ..|> RequestBuilderApi
    HttpResponseDelegate ..|> Response
    ResponseBuilder ..|> ResponseBuilderApi
    FileBodyHandler ..|> BodyHandler
    TempFileBodyHandler --|> FileBodyHandler
    ClientBuilder ..> HttpClientDelegate : builds
    RequestBuilder ..> HttpRequestDelegate : builds
    ResponseBuilder ..> HttpResponseDelegate : builds
    Request --> Headers
    Response --> Headers
```

`FileBodyHandler` and `TempFileBodyHandler` are in `io.descoped.dc.core.document`, with the document parsers; both
engines use them. `HttpErrorException` is in `io.descoped.dc.core.http`.

### Content store

```mermaid
classDiagram
    direction BT
    class ProviderInitializer~T~ {
        configurationKeys()
        initialize(Map)
    }
    <<interface>> ProviderInitializer
    class ContentStoreInitializer
    <<interface>> ContentStoreInitializer
    class ContentStore {
        bufferPaginationEntryDocument()
        bufferDocument()
        addPaginationDocument()
        publish()
        lock()
        unlock()
        lastPosition()
        closeTopic()
    }
    <<interface>> ContentStore
    class ContentStream {
        producer()
        consumer()
        lastPosition()
        lastMessage()
    }
    <<interface>> ContentStream
    class ContentStreamProducer {
        builder()
        produce()
        copy()
        publish()
    }
    <<interface>> ContentStreamProducer
    class ContentStreamConsumer
    <<interface>> ContentStreamConsumer
    class ContentStreamBuffer {
        id()
        position()
        keys()
        get()
        manifest()
    }
    <<interface>> ContentStreamBuffer
    class HealthContentStreamMonitor
    class DiscardingContentStoreInitializer
    class DiscardingContentStore
    class RawdataClientContentStoreInitializer
    class RawdataClientContentStore
    class RawdataClientContentStream

    ContentStoreInitializer --|> ProviderInitializer
    ContentStore --> ContentStream : contentStream()
    ContentStore --> HealthContentStreamMonitor : monitor()
    ContentStream --> ContentStreamProducer
    ContentStream --> ContentStreamConsumer
    ContentStreamProducer ..> ContentStreamBuffer
    DiscardingContentStoreInitializer ..|> ContentStoreInitializer
    DiscardingContentStore ..|> ContentStore
    RawdataClientContentStoreInitializer ..|> ContentStoreInitializer
    RawdataClientContentStore ..|> ContentStore
    RawdataClientContentStream ..|> ContentStream
    DiscardingContentStoreInitializer ..> DiscardingContentStore : creates
    RawdataClientContentStoreInitializer ..> RawdataClientContentStore : creates
    RawdataClientContentStore --> RawdataClientContentStream
```
