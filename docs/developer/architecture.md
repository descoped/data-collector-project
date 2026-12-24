---
title: "Architecture"
description: >-
  An overview of dc's code: the modules and their layers, the path of a specification from source text to topic, the
  invariants, and reference tables of known quirks, content stores and secrets in memory.
order: 6
---

# The architecture of Data Collector

This page is an overview of dc's code: its modules and their dependencies, the path a specification takes from its
source text to a topic, and the invariants every change preserves. It is for a developer who changes dc.
[The engine](engine.md) describes how a run works, and [Key concepts](../user/concepts.md) what dc does from a user's
point of view.

## What dc is, in code

dc parses a [specification](../glossary.md#specification) into a model, a tree of plain records. It validates and
compiles the model before anything is sent, then runs it as a `Worker`. Every entry the run finds becomes a
[position](../glossary.md#position) on a [topic](../glossary.md#topic), written by a single writer through a [content
store](../glossary.md#content-store). A specification collects in one of four
[modes](../user/concepts.md#collection-modes) (api, crawl, journey and connector);
[the engine](engine.md#the-modes-in-code) names the class that runs each.

dc is a server and a set of libraries. The server runs specifications as [tasks](../glossary.md#task) over HTTP. An
application can [embed](embedding.md) the same engine without the server, and a [plug-in](plugins.md) adds what the
plug-in API allows it to add, such as a query language, a fetcher or a connector.

## The modules

dc is one Maven reactor with the group `io.descoped.dc` and one version for every module. A module's artifact is
`data-collector-` and the name in the tables below. Every module with main code is a named JPMS module, except
testutils, the harness of dc's own tests. The integration tests and the collectors have tests only.

### dc's own modules

These are the modules of an application or the server, from the bottom up:

| Module | JPMS module | Purpose |
|---|---|---|
| `project` | none | The root POM: parent and aggregator, every dependency version as a property. |
| `bom` | none | The versions of the SDK's modules and of safe-buffers, and nothing else. |
| `api` | `io.descoped.dc.api` | The plug-in API, the specification model, and the model's semantic checks (`plan`). |
| `dsl` | `io.descoped.dc.dsl` | The specification language: parser, syntax tree, formatter and the features' tables. Depends only on the JDK. |
| `dsl-model` | `io.descoped.dc.dsl.model` | Builds the model from source text and prints a model as source text; drafts specifications from an API document. |
| `core` | `io.descoped.dc.core` | The engine, and what an application embeds: `executor` and `certificate`. |
| `server-base` | `io.descoped.dc.server.base` | The Undertow application: discovery, authentication, routing, CORS, health and metrics. |
| `server` | `io.descoped.dc.server` | The server: plug-in layers, tasks, validation, the limiter's endpoints, recovery, and the image's commands. |

The package `internal` of the API (`Providers`, `PluginLoader`) is exported to core, the server and the kit's base
only. [The SDK](sdk.md#the-artifacts) says which of these modules a plug-in or an application depends on.

### The plug-ins

Each plug-in is in `plugins/<kind>-<name>`, requires only the API of dc's modules, and exports nothing: dc discovers it
as a service provider. The image ships every one of them.

| Folder | JPMS module | What it provides |
|---|---|---|
| `content-store-rawdata` | `io.descoped.dc.content.rawdata` | Content store `rawdata`: content to rawdata-client topics, encrypted when keys are named. |
| `content-store-discarding` | `io.descoped.dc.content.discarding` | Content store `discarding`: behaves as `rawdata` does and drops the content. |
| `query-css` | `io.descoped.dc.query.css` | Query language `css`: CSS selectors for HTML, with jsoup. |
| `fetcher-browser` | `io.descoped.dc.fetch.browser` | Fetcher `browser`: a page rendered by Lightpanda, and a journey's session in Chromium. |
| `connector-sharepoint` | `io.descoped.dc.connector.sharepoint` | Connector `sharepoint 1`: SharePoint Online through Microsoft Graph. |
| `limits-postgres` | `io.descoped.dc.limits.postgres` | Host state store `postgres`: shared budgets and leases in PostgreSQL. |
| `apidoc-odata` | `io.descoped.dc.apidoc.odata` | The OData reader: parses a CSDL `$metadata` into the outline a draft is made from. |
| `apidoc-openapi` | `io.descoped.dc.apidoc.openapi` | The OpenAPI reader: an OpenAPI 3.0 or 3.1 document, JSON or YAML. |

### Test modules

These modules contain tests or test support. Only the two test kit modules are part of the SDK.

| Module | JPMS module | Purpose |
|---|---|---|
| `testkit-base` | `io.descoped.dc.testkit.base` | The part of the test kit that runs no specification: simulated sources, contracts, keys, golden files. |
| `testkit` | `io.descoped.dc.testkit` | The [test kit](testkit.md): runs specifications on dc against simulated sources, and has the contracts that run them. |
| `simulator-<p>` | `io.descoped.dc.simulator.<p>` | `simulators/<p>`: a simulator of a closed source that more than one module's tests need. |
| `collectors-<name>` | `io.descoped.dc.collectors.<name>.tests` | `collectors/<name>`: the specifications of one source and their tests on the kit ([Collectors](collectors.md)). |
| `testutils` | none (class path) | The harness of dc's own tests: the test server, the event feed, test fetchers and connectors. |
| `integration-tests` | none (class path) | Tests that run dc with every plug-in installed, and `SdkBoundaryTest`. |
| `coverage` | none | The reactor's coverage report, which SonarCloud imports. |

A collector whose name ends in a digit or contains a `-` has a module name of another form, since javac's lint refuses
a module name part that ends in a digit. [Collectors](../../collectors/README.md) lists them all. No simulator,
collector, integration test or coverage module is published.

### The folders of the repository

Each unit of the repository is read in one folder: a plug-in, a collector or a simulator has there its README or
documents, its code, its tests by feature and its golden files. Code that units share is in the framework (the test
kit, and `simulators/`), never in another unit.

| Folder | Contents |
|---|---|
| `data-collector-*` | dc's own modules, the test kit, the test harness, the integration tests and the coverage. |
| `plugins/` | The plug-ins, each with the documents of its feature in `docs` ([Writing a plug-in](plugins.md)). |
| `simulators/` | The simulators of closed sources, each from the provider's public documentation. |
| `collectors/` | The collectors, each with its own README ([Collectors](../../collectors/README.md)). |
| `examples/` | The compose setups, the plug-in template and an application that embeds dc. No Maven module. |
| `editors/vscode` | The VS Code extension of the language ([its README](../../editors/vscode/README.md)). |
| `docs/` | The documentation; `docs/language` holds the documents of dc's own features. |
| `site/` | The documentation site ([its README](../../site/README.md)). |

### How the modules depend on each other

The modules form layers. A module requires only modules below it, and the plug-ins and the tests are outside the
layers of dc's own modules.

![dc's modules in layers, the plug-ins on the API alone, the tests on the test kit](images/architecture-modules.svg)

- **The API** depends on no dc module. It uses SLF4J and Jackson's databind internally, and no type of either is
  in an exported signature (`PluginApiTest`).
- **The language**, `dsl`, requires nothing but `java.base`. `dsl-model` joins it to the model and requires both
  transitively.
- **Core** requires the API and the language transitively, and `dsl-model` non-transitively, for the feature each
  provider contributes (`ProvidedFeatures`). `EmbeddingApiTest` verifies its exports: `executor` and `certificate` to
  everyone, `health`, `http`, `language`, `observer`, `security` and `util` to the server only.
- **The server** requires core and server-base transitively, and `dsl` and `dsl-model` non-transitively. Every plug-in
  of `plugins/`, the rawdata providers and the secrets providers are on its module path at run time.
- **A plug-in** requires only the API. Its tests use only the kit: `css`, `discarding`, `rawdata`, `browser` and
  `postgres` the kit's base, and `sharepoint`, `odata` and `openapi` the kit too. `PluginBoundary` enforces this in
  each plug-in, and `SdkBoundaryTest` verifies that every plug-in has that test ([The SDK](sdk.md#the-boundary)).
- **The kit's base** requires the API, `dsl` and `dsl-model`, and no engine. Core compiles the kit's sources into its
  own test classes, so a plug-in that core's tests use (`css`, `rawdata`, `discarding`) tests with the base: a test
  dependency on the kit, which depends on core, would be a cycle in the reactor.
- **A simulator** requires the kit's base, and through it the API, and nothing else of dc (`SdkBoundaryTest`).
- **The integration tests** are built after every module but the coverage, with every module of the reactor on their
  test path, including the collectors.

The plug-in template and the embedding example in `examples/` are not modules of the reactor. CI builds each as an
external project does, against the version the reactor builds.

The Descoped libraries the modules require are service-provider-api (core, `rawdata`, server-base), secrets-client
and safe-buffers (core, `rawdata`, `postgres`, server-base), rawdata-client and encryption-util (`rawdata`), and
dynamic-configuration (server-base and the server).

## The path of a specification

A specification follows the same path from the body of `PUT /tasks` to messages on a topic whether the server runs it
or an application embeds dc.

```mermaid
flowchart TB
    accTitle: The path of a specification
    accDescr: The source text is parsed into the model, the model is compiled in five steps, a worker runs it, and its one writer publishes through the content store to the topic and its page topic.
    text[["specification source text"]]
    subgraph read["dsl and dsl-model"]
        direction TB
        parse["SpecificationParser<br/>syntax tree, syntax.*"]
        reader["SpecificationReader<br/>the model, model.*"]
        parse --> reader
    end
    subgraph compile["core: the compile"]
        direction TB
        spec["ModelFeatures<br/>the uses line, spec.*"]
        checks["ModelChecks and each feature's checks"]
        limits["ModelLimits<br/>lower.*"]
        texts["ModelTexts<br/>queries, calls, signers, fetchers"]
        vars["ModelVariables<br/>variable.*"]
        spec --> checks --> limits --> texts --> vars
    end
    subgraph run["core: the run"]
        direction TB
        worker["Worker.run"]
        engine["ModelEngine<br/>Functions, FeedLoop or a StartRun"]
        worker --> engine
        engine --> sender["RequestSender<br/>login, signer, gate, guard"]
        sender --> fetcher["http or a plug-in fetcher"]
        engine --> writer["StreamWriter<br/>the one writer"]
    end
    store["ContentStore"]
    topic[("topic")]
    pages[("topic-pages")]
    text --> parse
    reader --> spec
    vars --> worker
    writer --> store
    store --> topic
    store --> pages
```

1. **The specification is parsed.** `SpecificationParser` tokenizes it with a hand-written lexer and parses it with a
   recursive descent parser into a syntax tree that keeps comments and blank lines. Each line goes to the grammar of the
   feature that owns its keyword. An error has a `syntax.*` code ([The language in code](language.md)).
2. **The tree becomes the model.** `SpecificationReader.read(file, text, language)` converts the tree into the records
   of `io.descoped.dc.api.model`; the first function is the start function. What the model cannot represent has a
   `model.*` code, and `TextPlaces` maps each record to its location in the source text.
3. **The model is compiled.** `SpecificationCheck.of(model, parameters)` runs `CompiledModel.compile` in five steps.
   A step runs only when the steps before it found no error, so an early error hides a later one
   ([the compile](engine.md#the-compile)).
4. **The worker is built.** `Worker.newBuilder().specification(model)...build()` runs the same validation, so `build()`
   never refuses a model that passes it. It resolves the processors, a certificate bundle, the parameters' values, the
   content store and the topic.
5. **The worker runs.** `Worker.run()` opens the topics, reads what an earlier run committed, and runs `ModelEngine`.
   The engine runs the start function: a request or a feed with its steps, or a start run of a crawl, a journey or a
   walk. Every request goes through `RequestSender`.
6. **The stream is written.** Every item gets a slot in `StreamWriter`, in page order. Slots are released in that order
   and published together. The records of `<topic>-pages` are slots of the same writer.
7. **The run ends.** When the engine returns, nothing of the run is still running. The worker notifies the observers,
   closes the client and the credentials, discards what was not published, and closes the topics.

The image's check command runs only steps 1 to 3, with no server and no topic. The URL of this specification reads a
variable that is not defined:

<!-- mistake: variable.unset -->
```dc
specification AcmeOrders "Acme's orders, with a mistake" {
  uses api 1, jq 1
  topic "acme-orders"

  get orders "https://api.example.com/orders?page=${page}" {
    items jq '.orders[]' key jq '.id' {
      store item
    }
  }
}
```

The image built from the repository runs the check ([The server](server.md#the-images-build)):

```console
$ docker run --rm -v "$PWD/broken.dc:/spec.dc:ro" \
    --entrypoint java data-collector:docs @/opt/dc/check.args /spec.dc
/spec.dc: ERROR variable.unset orders (url) at /spec.dc:5:14: The variable page is read by the URL of the request orders: a function sees the parameters of the specification and its own, its paging value in a feed, and the key and the variables of an item; nothing of its caller
```

The command exits with code 1. Without the `items` block the same specification fails at step 2 with
`check.store-outside-items`, and the variable is never checked:

```console
$ docker run --rm -v "$PWD/broken.dc:/spec.dc:ro" \
    --entrypoint java data-collector:docs @/opt/dc/check.args /spec.dc
/spec.dc: ERROR check.store-outside-items orders#0 at /spec.dc:6:5: A store step is reached outside any items step on this call path, so it has no item to store for
```

## The server around it

The server is the engine behind HTTP. `Server.main` builds the configuration, loads the plug-ins before anything looks
up a provider, and starts the `UndertowApplication` of server-base, which creates the components, services and
controllers listed in `META-INF/services`. A task parses its specification with `SpecificationBody`, and
`WorkerService` builds the worker and runs it with `runAsync()`, one task per topic. The server's tasks share one
content store and one host limiter. [The server](server.md) describes the application and the image, and
[the REST API](../user/rest-api.md) every endpoint.

## Core design ideas

Seven ideas explain most of the code. Another page describes each in detail.

**A specification is a value, validated before it runs.** The engine runs the model, never the source text. A run never
meets an unknown keyword, a query that does not compile or an undefined name. There is no expression language, and dc
loads no class that a specification names ([the compile](engine.md#the-compile)).

**A core and versioned features, as data.** Every keyword of the language is declared in the tables of its feature
(`CoreFeature`, `ApiFeature`, `CrawlFeature`, `JourneyFeature`, `AuthFeature`, and a connector's `grammar()`). The
parser, the conformance check and the documents of the language all read the same tables
([The language in code](language.md)).

**A single writer of the stream.** `StreamWriter` is the only part of the engine that writes to the content store. The
records of `<topic>-pages` are slots in its queue, so a later run resumes each listing, crawl, journey or walk from
its own records ([the one writer](engine.md#the-one-writer-of-the-stream)).

**Structured concurrency on virtual threads.** A run is a tree of task groups (`TaskGroup`), and every page and item
runs on a virtual thread in the run's group. When `ModelEngine.run()` returns, nothing of the run is still running
([threads](engine.md#the-engine-and-its-threads)).

**Every request through its host's gate.** Every attempt acquires a permit at its host's `Gate` and releases it,
whatever sent it: a page, an item, a login, a retry or a fetcher's own request. dc follows redirects itself, one hop at
a time, each at its own host's gate ([the host limiter](engine.md#the-host-limiter)).

**Providers in one place.** dc finds every provider of the plug-in API through `Providers`, in the boot layer and in
the plug-ins' layers. `PluginLoader` instantiates and validates every provider of every plug-in before the server
installs any ([Writing a plug-in](plugins.md#registration)).

**Secrets stay in guarded memory.** A secret is read into guarded native memory, used inside a callback and closed.
A value that reads one stays unfilled (`SecretText`) until a request is made, and the request is checked against the
origins the secret is bound to ([Secrets in memory](#secrets-in-memory)).

## Invariants

These are dc's invariants, one line each. New and changed code meets every one; each link leads to the detail.

### The code

- **JDK 27 only**, with preview features on everywhere for structured concurrency, and native access for the
  secrets client ([the JVM's flags](embedding.md#modules-and-jvm-flags)).
- **A preview API in one class:** `StructuredTaskScope` is named only in `io.descoped.dc.core.engine.TaskGroup`, by
  its full name, with `@SuppressWarnings("preview")`.
- **JPMS:** every module with main code but testutils is named; `requires transitive` where an exported type comes
  from another module; no unused `requires`; a service in `provides` and in `META-INF/services` ([the build](build.md)).
- **Providers through `Providers` only:** no code of dc calls `ServiceLoader` for a service of the plug-in API
  elsewhere.
- **Code by feature:** the API's model, `dsl`, `dsl-model` and core are split by feature, enforced by `ModelBoundTest`,
  `DslBoundTest`, `DslModelBoundTest` and `CoreBoundTest` ([where the code is](engine.md#where-the-code-is)).
- **Each unit in one folder:** a plug-in under `plugins/`, a collector under `collectors/`, a shared simulator under
  `simulators/`.
- **The SDK boundary:** a plug-in requires the API alone, and dc's modules name no plug-in and no closed source
  ([The SDK](sdk.md#the-boundary)).
- **Plug-ins behave the same:** each plug-in's tests extend the contract of its kind, and a point it cannot meet is a
  hook of the contract, never a skipped test; no package of the kit is in two artifacts
  ([Writing a plug-in](plugins.md#the-contracts)).
- **No compatibility code:** no shims, deprecated aliases or migrations; what a change replaces goes in the same pull
  request.
- **Ids are UUIDv7** (`TimeOrderedIds`), ordered with `TimeOrderedIds.ORDER`, never `UUID.compareTo`.
- **One form of a configuration key:** under `data.collector.`, lower-case words joined by `-`, a duration one
  ISO-8601 value (`ConfigurationKeysTest`).
- **Features change with their documents:** a change to a feature's keywords changes its JSON document and its tables in
  the same pull request ([The language in code](language.md)).
- **Lint:** `-Xlint:all -Werror` and doclint `all`, and nothing is added to a module's exclusions
  ([the build](build.md)).
- **The latest stable version** of every library, plugin, action and base image, unless a rule holds one back.
- **Nothing from a private code base** is named or copied in this public repository.
- **Configuration through `Configurations`:** every class path match, environment variables and system properties
  add keys, and values are literal ([the configuration](server.md#the-configuration)).
- **Plug-ins first, all or none:** the server installs its plug-ins before anything looks up a provider, and a plug-in
  that does not load stops the start ([the plug-ins](server.md#the-plug-ins)).
- **`/opt/dc` is read-only:** it is root's, and the server writes only to `/var/lib/dc` and `/rawdata`
  ([the image's build](server.md#the-images-build)).

### The engine

- **A single writer of the stream:** only `StreamWriter` calls a writing method of the content store.
- **A record before the next page's entries:** a page's entries are queued behind the record of the previous page; a
  crawl's batch behind the previous commit ([a feed](engine.md#a-feed)).
- **Nothing outlives the run:** every task is in a group under the run's, and every wait ends on its interrupt.
- **Long work never on the common pool:** main code runs it on `OwnThread`.
- **A permit is held for one attempt only,** never across a login, a back-off, a pause or another wait.
- **No call to the host state store under a lock:** not under the registry's monitor or a gate's lock.
- **The controller has no clock and no thread:** time is a value passed to it, so its tests run on a virtual clock.
- **The client follows no redirect:** dc follows each hop at its own gate, through the guard, with the credentials
  bound to the hop's origin.
- **A value is never code:** values go through `Values`, and a string that may contain a secret is built in a
  `WipedText`.
- **Every query is in the table:** a query the compile does not put in `CompiledQueries` fails the golden runs.
- **The order of a stream never depends on threads or timing:** an engine test passes on one processor and on many
  ([the build](build.md#few-processors)).

### What dc collects, and how it is released

- **The feature set is preserved:** golden runs verify what core's generated specifications and each collector's
  specifications collect; a pull request that changes a golden file says why ([golden files](testkit.md#golden-files)).
- **The surface is not preserved:** Java names, keywords, configuration keys, endpoints and the stream's layout change
  where that makes dc simpler.
- **Tests on simulated sources:** no test needs a closed source; one that calls a real public API is tagged `live`
  ([the build](build.md#live-tests)).
- **One reactor, one version:** modules depend on each other with `${project.version}`, dependency versions are
  properties of the root POM, and the BOM manages dc's modules and safe-buffers only.
- **The Descoped libraries move together:** a new major version of one moves all of them in one pull request.
- **A release is the jars on maven.descoped.io and the image on Docker Hub:** the jars go to
  `https://maven.descoped.io/releases/`, never to Maven Central; SNAPSHOTs go to `https://maven.descoped.io/` from CI
  only; the POM has no `<distributionManagement>` ([Releasing](../releasing.md), [the build](build.md#snapshots)).

### Security

The operator's side of each rule is in [Security](../user/security.md).

- **Credentials go only where they are bound:** a source's headers and signer to its origin, a login's to its origins,
  a secret to the origins it is bound to; an unbound secret refuses the run.
- **A request with a login to another origin fails before it is sent,** and a redirect carries a credential only to an
  origin it is bound to.
- **A connector's walk never sees a credential:** dc adds the login, and a header from the walk that would carry one is
  refused (`connector.header`).
- **The address guard on every hop:** against server-side request forgery (SSRF), no loopback, private, link-local,
  shared or metadata address for a host the specification does not write; its resolver is never public.
- **Nothing secret is shown:** no secret, `Authorization` header, configuration value or login value in a log, a
  message, health, a manifest or a dry run's response.
- **A redirect to another origin is stored as its origin only,** but a crawl keeps its final URL whole.
- **A query language's failure shows no document:** a run's failure (`QueryException`) shows none, and a query that
  does not compile (`query.syntax`) shows its own source.
- **Secrets in guarded memory:** a change to a secret's path changes the table of
  [Secrets in memory](#secrets-in-memory).
- **No spliced identifiers:** topic names and positions are validated and never concatenated into paths, SQL or object
  names.
- **Fail closed:** encryption without its key, or a host state store or plug-in that does not load, stops the start;
  every endpoint requires authentication; CORS and JMX are off by default; TLS chains are verified.

## Known quirks

The engine does these on purpose for now. A test verifies each, tagged `@Tag("odd")` in core's tests where it is one
test. A quirk that is removed leaves this list and gets an entry in `CHANGELOG.md`.

### In a feed and its items

| Behaviour | What the engine does | Held by |
|---|---|---|
| Position twice | A position that occurs twice, in a page or on a later page, is published twice, each with its own item. | `EngineEdgePinsTest`, `StorePinsTest` |
| Open page read back | A resumed listing skips on its open page each position the topic holds after its last record, including one another listing wrote since. | `ListingResumeTest` |
| Ended listing read again | A feed's last page or a list that is read again skips exactly the positions it released. Past 10,000, it skips the entries up to its last one. | `CommittedPositionsPinsTest` |
| Listing outside `items` | A listing that a feed's page calls outside its `items` step shares one key across the pages, so a later run may write entries again. | `ListingResumeTest`, `GeneratedCasesTest` |
| Entry limit | The task's `limit` counts each item and each page after the first: 26 on pages of 10 writes 24 entries. An item an earlier run wrote does not count. | `StopPinsTest`, `IterationLimitPinsTest`, `ItemsFanOutTest`, `CommittedPositionsPinsTest` |
| What `store` stores | In `items`, the item with its state; under a call, the response without state; in `each` without a call, the page. | `StorePinsTest` |
| Wrapped failure | A failure or a stop inside a feed is wrapped in one `CompletionException`; outside a feed it is not. | `ItemsFanOutTest`, `StopPinsTest` |
| Item streams wait | An item stream waits for its items after each thousand, a split by a query after each `item-batch` when set. | `ConcurrencyPinsTest`, `ItemsFanOutTest` |
| Crawl failures in a row | A resumed crawl counts an entry it fetches again and does not write, so consecutive failures accumulate across the resume. | `GeneratedCasesTest` (`CrawlOracle`) |

### In requests and queries

| Behaviour | What the engine does | Held by |
|---|---|---|
| Inherited retry | A request under a `get` with `retry while` inherits the rule. | `InheritedRetryPinsTest` |
| Retry without end | `retry while` has no limit: the request is retried as long as the source returns its status. | `RequestStatusPinsTest` |
| Wait after the last | The back-off between attempts also follows the last failed attempt, before the run fails. | `RequestStatusPinsTest` |
| URL that is no URI | A filled URL that is not a valid URI fails the step immediately, with no attempt; the failure names the location. | `ErrorPinsTest` |
| jq on an array | jq requires an object at the document root: splitting a page that is an array fails. | `ErrorPinsTest` |
| XPath finds nothing | An XPath query that matches nothing fails where jq returns null; a value is the text of its first node. | `ErrorPinsTest`, `QueryPinsTest` |
| Item stream in a post | `json-items` or `xml-items` in a request that is not a `get` fails with `NoSuchElementException`. | `RequestBodyPinsTest` (`xml-items` has none) |
| Raw form values | The filled values of a form body are not URL-encoded: a space, `&` or `=` is sent raw. | `StepKindPinsTest` |
| Multipart charset | A multipart part's charset is dropped (its text is encoded in UTF-8), and a file part has no `Content-Type`. | `RequestPinsTest`, `StepKindPinsTest` |
| JWT bearer claims | A JWT bearer grant has exactly the claims the issuer lists; its request has no `Authorization` header. | `JwtGrantPinsTest`, `SigningPinsTest` |

### In a run's events and its end

| Behaviour | What the engine does | Held by |
|---|---|---|
| Empty correlation id | The manifest's correlation id is an empty string. | `StorePinsTest` |
| Failed `get` only | Only a failed `get` is reported as a failed step (`operationFailed`); a failed `post`, `put` or `delete` is not. | `EngineObserverMetricsTest` |
| Failed caller | A `get` whose call fails is also reported as failed; a failure of one of its items does not count as its own. | `EngineEventsPinsTest`, `EngineObserverMetricsTest` |
| Status before close | A run is `COMPLETED` before its topics close: if a close throws, the run still throws. | `EngineEventsPinsTest` |
| Discard that fails | A discard that fails at the end still closes both topics. | `EngineEventsPinsTest` |
| Worker not run | A worker built but not run has created its HTTP client and starts no thread. | `LeftBehindPinsTest` |

## Content stores

A content store is a provider of `ContentStoreProvider`, selected by its `name()` with `data.collector.content.store`.
`ContentStoreProvider.open(name, configuration)` finds the one provider with that name, checks the keys it requires
and initializes it. `openBeside(name, purpose, configuration)` opens a second store on the same storage in the same
process, as the server's recovery does, and keeps separate what the two must not share.

Both content stores extend `BufferingContentStore` (the API), which implements what is common to stores: the buffers,
the manifest (`manifest.json`, one entry per content), the page topic `<topic>-pages`, the limits and the topic name
rule. The rules belong to the store, so that a store for another backend applies its backend's rules and the API names
none: a store defines which names it accepts (`ContentStore.isTopic`) and reports its limits (`limits()`), and
`ContentStoreLimits` contains only what every store does with them, the split of a publish into writes and the refusal
of what no write can fit. The `rawdata` store reads both from rawdata-client (`RawdataTopics`, `RawdataLimits`, and
`RawdataLimits.size` for the size of a message): a position of at most 2,000 bytes and a write of at most 256 MiB by
default, 1 to 100 characters of `A-Z a-z 0-9 _ . -` for a topic. The `discarding` store behaves as `rawdata` does, so
it requires rawdata-client's API module for the same rules and counts a position with the client's overheads, since it
has the lengths of what it drops and no message to count. Both refuse a position that is too long or a write that is too
large with an `IllegalArgumentException` in the client's words, which name the keys that set the limits: `rawdata`
through the client's own check, `discarding` by asking the client about the position and wording the write as the client
does, verified by `RefusesAsRawdataTest`. The server has its own rule for what goes into a path
(`SequenceDbHelper.isDirectoryName`): the name of a topic's index directory, a dump or a copy is one plain path
segment, whatever names the store accepts, and a topic with another name cannot be checked, dumped or recovered.

Every content store behaves the same from the caller's view, verified by `ContentStoreContract`, which each store's
tests extend. A caller can tell the stores apart only by the contract's hooks (`keepsContent`,
`keepsPositionsAfterClose`, `encrypts`) and by this table. Any other difference is a defect.

| What | `rawdata` | `discarding` |
|---|---|---|
| Content | Written: one message per published position, with its contents and manifest. | Dropped: no message, and a consumer receives nothing. |
| Last positions | In the topic, so they outlive the store. | In memory, lost with the store. |
| Message ids | UUIDv7, assigned by rawdata-client. | None: there is no message. |
| Encryption | With the keys `data.collector.content.rawdata.encryption.keys` names; stored lengths are then longer. | None. |
| Configuration | `rawdata.client.provider`. | None. |
| `read` | Each message's contents, decrypted, up to a position or between two message ids. | Fails, so a crawl resumes and recrawls only from a store that keeps content. |
| `last` | The topic's last message, decrypted, as soon as the publish returns. | None: every topic is empty, and a run starts from nothing. |

The server's default is `rawdata`. `discarding` is the default of a `Worker` built without
`data.collector.content.store`, which tests use. A record dc writes itself, such as a crawl's commit record, has no
request: its manifest entry has the resource type `record`. [Writing a plug-in](plugins.md) describes how to write a
content store, and [Security](../user/security.md#encryption-of-content) the encryption of content.

## Secrets in memory

This section lists where each secret dc handles is in memory, and for how long. `SecretsWipedTest` (core) verifies what
dc wipes, with a heap canary that shows that a refresh token stored in a secrets provider appears nowhere on the heap of
the JVM whose login sends it. `JourneyOAuthTest` (the integration tests) verifies what a login of the authorization code
grant wipes.

### Why some of it stays on the heap

A secret from a secrets provider is in guarded native memory, outside the Java heap, until dc reads it inside a
callback. dc copies it as late as it can and wipes the arrays it owns once they are used. Java's HTTP client takes a
header and a URL as a `String`, and a `String` cannot be overwritten: its characters stay until the memory is reused.

The JDK and the libraries make copies dc cannot reach. `java.net.http` holds headers and URLs as `String`s and reads a
response into its own buffers. A body dc builds as bytes is sent without a copy (`RequestBodies.InPlace`), though plain
HTTP copies it into native memory and a multipart body's publisher retains its parts. TLS, a decoder of a compressed
response and Jackson have their own buffers.

A heap dump of a server during a run, or soon after one, can therefore contain what this section says is left on the
heap. A client that authenticates with a key sends no client secret, and a token bound with `bind dpop` or `bind tls`
is useless to anyone who reads it.

Each secret below has up to three items: what is in guarded memory, what dc wipes on the heap, and what stays on the
heap until it is garbage collected.

Each secret below has three lines: what is in guarded memory, what dc wipes on the heap, and what stays on the heap
until it is garbage.

### A specification's secrets

- **A `secret '...'` value.**
  - Guarded: read each time a value is filled in, and closed immediately.
  - Wiped: the array a string is assembled in (`WipedText`) and the one it is encoded in; a body's bytes when its
    request is over, including every attempt and redirect.
  - Left: in a URL or header, a `String` of the request until it is over; in a login's header, until the login is
    renewed or the run ends; passed to a signer or a function, whatever the plug-in makes of it; a multipart
    publisher's parts.
- **A secret a journey types** (`type ... from secret`).
  - Guarded: read for its step (`TypedSecret`), typed from guarded memory over its own connection
    (`TypingConnection`), and closed when the step ends.
  - Left: nothing, unless the login page copies it into a cookie or the page, which dc reads.

The manifest, the logs and `/health` show a URL with what a secret wrote masked (`Values.fillStored`,
`RequestSender.Prepared`).

### The client of an `oauth` login

- **A client secret** (`client secret`).
  - Guarded: opened for each attempt of a token request, held until the request is over, then closed.
  - Wiped: the arrays `Authorization: Basic` is built in.
  - Left: the `Authorization: Basic` header, a `String`, until the token request is over.
- **A refresh token.**
  - Guarded: held from its read under the lock until the token request is over and a rotated one is written; dc proves
    once per process that it is writable, by writing it back from guarded memory.
  - Wiped: the token request's form when the attempt is over, the response's bytes, and the array a rotated one is
    written from.
  - Left: none of the one the provider holds, over plain HTTP (the heap canary); the rotated one as a `String` of
    the response until the token request is over.
- **The access token.**
  - Wiped: the token endpoint's response, once it is read.
  - Left: the response's `String`s until the login ends; the session's `Authorization` header until the login is
    renewed or the run ends (a DPoP login's session retains the header and the token's hash).
- **Signed grants, client assertions and DPoP proofs.**
  - Wiped: the token request's form.
  - Left: `String`s until the login or the request is over; a grant and an assertion are valid for 60 seconds.
- **The DPoP key** (`Dpop`).
  - Left: generated on the heap, and there for the run.
### Interactive logins

These secrets belong to the authorization code grant, which runs in a journey.

- **The authorization code.**
  - Wiped: the token request's form, when the attempt is over.
  - Left: the browser fetcher's paused event and the URL the session hands over, which it then drops; the
    redirect's query and the form's values, until the code is exchanged once, with the PKCE verifier.
- **Its refresh token.**
  - Guarded: held in a `HeldToken` (created by `CredentialStore.hold`) until the run ends, and never written to the
    secrets provider; a rotated one replaces it the same way.
  - Wiped: the token request's form and each response's bytes.
  - Left: the response's `String` until the token request is over.
- **The PKCE verifier, the state and the nonce.**
  - Wiped: the forms of the pushed request and the token request, when each attempt is over.
  - Left: `String`s from the pushed request until the code is exchanged (`Logins.Authorizing`); the state also in
    the redirect pattern the browser session holds until it closes.
- **The ID token.**
  - Wiped: the token endpoint's response, once it is read.
  - Left: the response's `String` and its parsed claims, until it is validated.

### Other logins

- **What a login by requests receives** (tokens, `next` values).
  - Wiped: each response once its `next` values and `expires` are read, and each request's body when it is over.
  - Left: the `next` values until the login ends; the session's headers until it is renewed or the run ends.
- **Login cookies and session cookies.**
  - Wiped: the responses, as above, and the array a `Cookie` header is assembled in (`WipedText`).
  - Left: the session's cookies and `Cookie` headers until the login is renewed or the run ends; never written
    anywhere.

### Keys and the server's own secrets

- **A signing key** (`client key`, a signer's `key`).
  - Guarded: read for each signature, and closed.
  - Wiped: the copy secrets-client hands over.
  - Left: the parsed key (a JWK or PEM `String`, its DER, the JDK's key objects) until the signature is made.
- **A certificate bundle's key and passphrase.**
  - Guarded: read when the bundle is loaded, and closed: the passphrase, and from a secrets provider the whole bundle.
  - Wiped: the passphrase and PEM arrays, once the `SSLContext` is built; a scanned folder's files are read directly
    into such arrays.
  - Left: the private key in the `SSLContext`, as long as the worker lives.
- **The content encryption keys** (`data.collector.content.rawdata.encryption.keys`).
  - Guarded: read, then copied or decoded from Base64 into the content store's guarded memory (`ContentKeys`), used in
    place by encryption-util through OpenSSL, and wiped when the store closes.
- **The password of the `postgres` host state store.**
  - Guarded: held as long as the store.
  - Left: a `String` while a connection opens, as the JDBC driver takes one; the driver wipes its own arrays, not the
    `String`.
- **The server's API token** (`data.collector.server.authentication.bearer.secret`).
  - Guarded: read at start, its SHA-256 computed there, and closed.
  - Left: the digest, as long as the server runs; a request's token is compared by its SHA-256 in constant time.

A connector's block reads no secret (`connector.secret`), so a walk handles none. What a secrets provider does before
a secret is in guarded memory is up to secrets-client. A value of `setting '...'` or of the configuration is not a
secret in this sense: it is a `String` of the configuration as long as the server runs.
