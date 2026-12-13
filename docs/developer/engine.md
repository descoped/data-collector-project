---
title: "The engine"
description: "How a run works in data-collector-core, from the compile to the stream, the limiter and the client."
order: 6
section: Inside dc
---

# The engine

This document tells how `data-collector-core` runs a [specification](../glossary.md#specification): the compile of its
model and the codes it gives, the `Worker` and its services, the engine and its threads, the one writer of the [content
stream](../glossary.md#content-stream), a feed with its read-ahead, its [page marks](../glossary.md#page-mark) and its
[resume](../glossary.md#resume), items and `each`, values and secrets, [logins](../glossary.md#login) in outline, the
[crawl](../glossary.md#crawl), [journeys](../glossary.md#journey) in a browser and by requests, a connector's walk, the
[host limiter](../glossary.md#host-limiter) with its budgets, the HTTP client and its redirects, the
[fetchers](../glossary.md#fetcher) and the [dry run](../glossary.md#dry-run). It is for developers who change
data-collector-core. How a text becomes the model is in [the language in code](language.md). How an application embeds
the worker is in [embedding](embedding.md). How a user meets the stream's guarantees, resume and limits per host is in
[concepts](../user/concepts.md). Every configuration key named here is in [configuration](../user/configuration.md).

## What this part is for

A specification is read into the model of `io.descoped.dc.api.model`: records in sealed families that stand on the
JDK alone. Core never reads text. It takes the model, checks it, compiles what a run needs of it once, and runs it.
The model is immutable, so one model can be run any number of times, also by several workers at once.

```mermaid
flowchart LR
    text["text"] -->|"SpecificationReader<br/>(data-collector-dsl-model)"| model["model"]
    model -->|"SpecificationCheck.of"| check{"an error?"}
    check -- yes --> diag["diagnostics, no worker"]
    check -- no --> build["WorkerBuilder.build:<br/>compiled queries, processors,<br/>client, guard, topic, store"]
    build -->|"Worker.run"| engine["ModelEngine.run"]
    engine --> stream["the topic and<br/>&lt;topic&gt;-pages"]
    style diag fill:#fee2e2,stroke:#dc2626,color:#0f172a
    linkStyle default stroke:#64748b,stroke-width:2px
```

## Where the code is

All of it is in `data-collector-core`, under `io.descoped.dc.core`. Only `executor` and `certificate` are exported to
every module; `health`, `http`, `language`, `observer`, `security` and `util` are exported to the server only; the
rest is not exported. The run's code is split by the features of the language: each feature's run, checks and codes
are in a package of its own, `engine` holds what they share and names none of them, and `ModelEngine` puts a run
together from them all.

`CoreBoundTest` holds the split by reading the sources. Each feature package (`api`, `crawl`, `journey`, `auth`,
`connector`) has its `package-info.java`. `engine` names no class of a feature package: a feature's run is a `StartRun`,
and the request sender asks for a login's session through `LoginSessions`. A feature package names no other feature
package, except `journey`, which takes from `api` (a journey by requests runs api's steps on its last answer) and from
`auth` (a journey in a browser gives logins their session). No feature package, and not `value`, names `compile`: the
compile calls the checks of each feature, and they take nothing from it. A new feature package is added to the test's
table `TAKES_FROM`.

| Package | Responsible for |
|---|---|
| `executor` | What an application uses: `Worker` and `WorkerBuilder`, `SpecificationCheck`, `DryRun`, `DestinationCheck`; and the run's glue: `ModelEngine` (package-private), which puts a run together from the engine's shared parts and each feature's and runs or dry-runs it, `ModelEngineRun`, `EngineObserverEvents`, `Services`, `ObjectCreator`, `ProcessorRegistry`, `MaskedModel`. `ModelEngine` names every feature, so it sits above them, and no feature names it. |
| `compile` | The compile of a model: `CompiledModel` and its five steps (`ModelFeatures`, the checks, `ModelLimits`, `ModelTexts` with `TextTable`, `ModelVariables`), `ParameterValues` (the values a task gives the parameters), and the codes of its own checks (`LimitCodes`, `VariableCodes`). The checks of a feature are in the feature's package, which the compile calls. |
| `engine` | What every feature's run shares: `TaskGroup` (the one class that names `StructuredTaskScope`), `RunControl`, `StartRun` (the run of a crawl, a journey or a connector's walk, the start of its specification, which `Functions` calls), `JourneyRestarted` (a `StartRun`'s restart), `StreamWriter`, `Slot`, `RecordSlot`, `Page`, `Listing`, `TopicState`, `PageTopic`, `PageRecord`, `RecordPosition`, `MarkValues`, `EntryLimit`, `Places`, `RequestSender`, `RequestBodies`, `Acceptance`, `AcceptDefaults`, `BudgetReading`, `FetcherAdmission`, `RunFetchers`, `Origins`, `Secrets`, `LoginSessions` (what the request sender asks of the logins, which `auth` implements), `QueryRunner`, `Doc`, `Fetched`, `Rehearsal`, `EngineEvents`, `Settings`. It names no class of a feature. |
| `api` | The run of the language's `api` feature, which the others build on: `Functions` (the functions of a specification and their steps), `FeedLoop`, `ItemFanOut`, `Frame`, `Processes`, `Stops`, `Restarted`, and `CarryChecks`, the check of what a feed carries. |
| `crawl` | The crawl: its run, `CrawlLoop`, with `CrawlPlan` and `CrawlSettings`, its checks `CrawlChecks` with `CrawlCodes`, and what a crawl needs of the web: `CanonicalUrl`, `Scope`, `Frontier`, `CommitRecord`, `CrawlMark`, `CrawlReplay`, `EarlierCrawl`, `LinkFilter`, `HtmlLinks`, `RobotsTxt`, `RobotsRules`, `SitemapReader`, `SitemapSeed`. |
| `journey` | The journey: `JourneyRun` (in a browser) and `ApiJourneyRun` (by requests), each a `StartRun`, `JourneyChecks` and `JourneyCodes`. It takes from `engine`, `api` and `auth`. |
| `auth` | The logins: `Logins` (a `LoginSessions`), `GrantSigner`, `Dpop`, `IdTokens`, `LoginCookies`, `FormEncoding`. |
| `connector` | The connectors: `ConnectorProviders` (a connector's feature is `ProvidedFeatures.connector`, data-collector-dsl-model), `ConnectorChecks`, `ConnectorValues`, `ConnectorCodes`, the walk, `WalkLoop` (a `StartRun`) with `WalkSettings`, and `ConnectorRefusedException`, the rules a walk's calls are held to. |
| `limits` | The host limiter: `HostLimiters`, `Gate`, `Controller`, `Decision`, `Caps`, `Outcome`, `Outcomes`, `Signals`, `HostRules`, `RunLimits`, `Spending`, `UnitWindow`, `BudgetHeaders`, `Leases`, `Allotments`, `Share`, `Sharing`, `Renewals`, `MemoryHostStateStore`, `Defaults`, `LimitSettings`. |
| `http` | The client: `Client`, `Request`, `Response`, the delegates of `java.net.http`, `HostMappingClient`, `ObservedClient`, `AddressGuard`, `HeaderDefaults`, `HttpStatus`. |
| `document` | Bodies and documents: `DecodingBodyHandler`, `MemoryBodyHandler`, `FileBodyHandler`, `TempFileBodyHandler`, `ResponseRefusedException`, `DocumentKind`, `XmlParsers`, the token parsers of item streams. |
| `value` | Values: `Values`, `SecretText`, `WipedText`, `ValueText`, `HiddenValues` (whether a value reads a secret, a setting or a call, which a crawl's and a journey's checks ask), `FunctionProviders` and `FunctionCodes`. |
| `credential` | Credentials: `CredentialStore`, `SecretPlaces`, `SigningKeys`, `HeldToken`, `TypedSecret`. |
| `query` | The query languages `jq`, `xpath` and `regex`, `QueryLanguages`, `CompiledQueries`, `QueryBindings`, `QueryCodes`. |
| `signing`, `fetch` | `SignerProviders`, `RequestSigning`, `SignerCodes`; `FetcherProviders`, `FetchCodes`. |
| `language` | `LanguageFeatures`: the features dc has, and the one language of them all that a text is read in; `ProviderReader`, a provider of fetchers, signers or functions read as a feature. |
| `observer`, `metrics`, `content` | `EngineObservers`, the observers found, each called so that one that throws harms no other; `PrometheusEngineObserver`, the engine's metrics, which core provides as an `EngineObserver`; `ObservedContentStore`, the content store as the observers see it. |
| `security`, `certificate` | `Masking`, what a log, a message and a manifest mask; the certificate bundles (`CertificateScanner`, `CertificateFactory`) and their `SSLContext`; `BusinessSSLResource` and `SecretManagerSSLResource`, the bundles an application gives a worker. |
| `health` | The health resources of the engine, which the server shows: threads, workers, the host limiter and the store of host state. |
| `util` | `OwnThread`, `ConfigurationMap`, `CommonUtils`, `JavaUtilLoggerBridge`. |

## The compile

`CompiledModel.compile(model, parameters)` is the check of a specification and the compile of what a run needs of it.
`SpecificationCheck.of(model)`, or `of(model, parameters)` for a worker given values of its parameters, is its public
entry, and `WorkerBuilder.build()` runs the same check. The compile is a pure function of the model and of the providers
installed (`QueryLanguages.installed()`, `FunctionProviders.installed()`, `SignerProviders.installed()`,
`FetcherProviders.installed()`, `ConnectorProviders.installed()`, `LanguageFeatures.installed()`). It builds no worker,
opens no topic, sends nothing and loads no class by a name of the model.

It has five steps. A step runs only when the steps before it found no error, so an error hides what a later step
would find. The warnings of an earlier step come first.

| Step | Class | Codes | What it finds |
|---|---|---|---|
| 1. Conformance | `ModelFeatures` | `spec.*` (`SpecCodes`, data-collector-dsl) | Each feature of the [`uses` line](../glossary.md#uses-line) is one dc has, in a version it reads; the core is not named; `api` is named, `crawl` for a crawl, `journey` for a journey, the connector of a connector's function, `auth` for a login or a function that names one. |
| 2. The checks on the model | `ModelChecks` (data-collector-api), `CrawlChecks`, `CarryChecks`, `JourneyChecks`, `ConnectorChecks` | `check.*`, `auth.*`, `limits.*`; `crawl.*` and `model.duplicate-sitemap` (`CrawlCodes`); `check.carry-secret`; `journey.*` (`JourneyCodes`); `connector.*` (`ConnectorCodes`) and the connector's own codes | Whether the records fit together: calls, logins, steps, origins; a crawl alone in its specification (or beside the journey that logs it in) and within its scope; a carried parameter with no secret name and no default that reads a secret, a setting or a call; a journey at the start with `css` selectors; a connector's lines held to its words, its logins and its own check. |
| 3. The limits of dc | `ModelLimits` | `lower.*` (`LimitCodes`), and `spec.not-in-uses` for a query of a language the `uses` line does not name | What the engine cannot run although the records fit: an input on a query of a language that reads the document, none on a regular expression, bindings on a language that takes none, a body on a `get` or `delete`, a retry on a request that is not a `get`, an unknown charset, a retry time out of range. Every function and login is looked at, reached or not. |
| 4. The texts and queries | `ModelTexts`, into a `TextTable` | `query.*` (`QueryCodes`), `function.*`, `signer.*`, `fetch.*`, `spec.not-in-uses` | Each query is compiled by its language into `CompiledQueries`; each call of a function, each `signed by` and each `fetch with` is looked up among the providers with its arguments or options. |
| 5. The names a run reads | `ModelVariables` | `variable.*` (`VariableCodes`) | Every name a value, a binding or a query reads is one its place sees; a feed's URL reads its paging value; a value a task gives is a parameter, of the type of its default. |

What a place sees in step 5 is narrow on purpose: a function sees the specification's parameters and its own, a
feed's page also its paging value, an item its `key` and `var` lines, a login the specification's parameters and the
`next` values of its requests before. Nothing comes from a caller, so each function is checked once, on its own.
Nothing after a `process` step in its function is a finding.

A crawl's or a journey's value that a parameter fills is checked when its run starts, with the same codes:
`CrawlPlan.of` for a crawl, `JourneyRun.of` for a journey.

Every `Diagnostic` has an address in the model's terms (`StepAddress`) and a field, which the `TextPlaces` of
data-collector-dsl-model turns into a place in the text. A message names ids, kinds and fields, never a value. The
rules of each code, as an author meets them, are in the language documents
([api](../language/api.md), [crawl](../language/crawl.md), [journey](../language/journey.md),
[auth](../language/auth.md)).

`CompiledQueries` is the table a run reads its queries from, keyed by the text and its language. A query the table
does not hold is compiled when asked for and counted (`misses()`). Every engine test and every golden run asserts
that the count is 0 (`CompiledRun`), so a query the compile does not reach is a defect of the compile.

Tests: `executor/SpecificationCheckTest` (the order of the steps, an error that stops the check),
`compile/ModelFeaturesTest`, `compile/ModelLimitsTest`, `compile/ModelVariablesTest`, `crawl/CrawlChecksTest`,
`journey/JourneyChecksTest`, `connector/ConnectorChecksTest`, `compile/TextTableTest`, `query/CompiledQueriesTest`.

## The worker

`Worker.newBuilder()` gives a `WorkerBuilder`; `specification(model)` takes the model. `build()` does, in order:

1. Registers the `ConfigurationMap` and a new `TopicState` in the worker's `Services`.
2. Runs `SpecificationCheck.of(model, parameters)`. An error throws `PlanException` with the diagnostics. With
   `printConfiguration()` it logs the model's text with secret values masked (`MaskedModel`).
3. Registers the compiled queries, and resolves each processor a `process` step names among the
   `ProcessorProvider`s and the classes given to `processor(Class)` (`ProcessorRegistry`). A name that is neither
   fails with `UnresolvedNameException`.
4. Sets the timeouts the configuration lacks, makes the client (`configureClient`: the HTTP version, the connect
   timeout, the certificate bundle's `SSLContext`, `HostMappingClient` when `data.collector.http.host-mapping` is set,
   wrapped in `ObservedClient`), and the `AddressGuard`, limited by the builder's `DestinationCheck` when it has one.
5. Makes the `CredentialStore`, the run's `Values`, reads the parameters' values (a value given wins, read as the type
   of the default) and the topic (the builder's, or the specification's filled in). A `previous` topic is checked to be
   a crawl's, a valid topic name and not the run's own.
6. Takes the content store given, or opens one of `data.collector.content.store` (`discarding` when unset), which the
   worker then owns and closes. Either is wrapped in `ObservedContentStore`.
7. Reads the task settings (`limit`, `read-ahead`, `debug`, from the builder or `data.collector.task.*`), picks the
   registry of host limiters (`HostLimiters.shared()` with `shareHostLimits()`, else one of its own), and gives all of
   it to the engine as a `ModelEngine.Setup`, held by a `ModelEngineRun`.

`Worker.run()` runs on the calling thread. `runAsync()` runs it on a platform thread of its own,
`dc-worker-<worker id>` (`OwnThread.named`), never on the JVM's common pool. A run:

1. Calls each `WorkerObserver.start`, and tells the engine observers that the run starts (`runStarted`).
2. Opens the producer of the topic, and of `<topic>-pages` when the start function reaches a feed or a function of
   the specification is a crawl (`ModelEngineRun.keepsPages`). The producers come first: the content store's last
   message is exact once a producer of the topic exists, also after a crash. A list, a journey by requests and a
   connector's walk write to `<topic>-pages` too, but `keepsPages` is false for them, so the worker opens no producer
   of the page topic before it reads it and closes none after the run (`Worker.openTopics`, `Worker.finish`). For
   those runs the guarantee holds for the topic alone.
3. Reads what earlier runs committed (`TopicState.read`): the page topic's last record and the topic's last message.
4. Runs the engine. It returns when nothing of the run runs.
5. Sets the `WorkerStatus` (`COMPLETED`, `CANCELED` on a `TerminationException`, else `FAILED`), tells the engine
   observers (`runEnded`), closes the client and the `CredentialStore`, discards what the run buffered and did not
   publish, closes the topics (unless `keepContentStoreOpenOnWorkerCompletion(true)`), closes a store it made, and calls
   each `WorkerObserver.finish` in reverse order. A failure in this end is added to the run's failure, never hides it.

`Worker.terminate()` stops the run; a stop before it starts stops it at once. `Worker.services()` is package-private;
a test reads a service through `WorkerInternals` (in `executor`, in core's tests).

Tests: `executor/WorkerTest`, `executor/ModelWorkerBuildTest`, `WorkerPageTopicTest`, `RunEndPinsTest`,
`EngineEventsPinsTest.thatARunWhoseDiscardFailsStillClosesItsTopics`, `TaskDefaultsTest`, `BackgroundRunTest`.

## The engine and its threads

`ModelEngine` runs the model directly. `run()` opens a `TaskGroup.failFast()` and forks two tasks: the run's work and
`RunControl.awaitStop`. The work (`work()`) builds the parts of the run (`parts(null)`), checks that every secret, every
signing key and every login's credential is bound to what the operator allows, gives the logins the parameters, holds
the run's refresh tokens, and runs the start function. The parts are made in an order that refuses a run before it
joins a host: the host rules, the crawl plan, the origins, the logins, the writer, the fetchers, the journey, and the
run's limits after them. The request sender, a crawl's `CrawlLoop` and a connector's `WalkLoop` are made last, from
those parts.

| Class | Does |
|---|---|
| `TaskGroup` | The one class that names `StructuredTaskScope`, a preview API of JDK 27, by its full name. A group forks each task on a virtual thread of its own; only the thread that opened it forks and joins; `close()` cancels what still runs and waits for every task. `failFast()` cancels the others at the first failure; `independent()` cancels nothing, and its owner learns of a failure from the task. |
| `RunControl` | The stop. Every thread asks `check()` before each step and each write to the stream, so once `stop()` has returned no step starts and nothing is written. A stop is a `TerminationException`, inside a `CompletionException` when a feed ran. |
| `Places` | The most items a run works on at once, `data.collector.worker.threads` (the processors plus two when unset). An item takes a place before it starts and gives it back when done; what it calls runs under its place, so a run cannot lock itself up, with one place too. Places are given in the order asked. A page takes none. |
| `OwnThread` | A platform daemon thread for long work (a worker's run, an integrity check, a recovery). Code that would call `CompletableFuture.supplyAsync` or `runAsync` names this executor. |
| `EngineEvents` | What the engine tells, as plain values: `feedStarted`, `pageStarted`, `pageStepsDone`, `pageComplete`, `positionsExpected`, `positionsCompleted`, `positionsReleased`, `itemStarted`, `attemptFailed`, `requestRetried`, `requestDone`, `getFailed`, and the limiter's `limitChanged`, `limitWindowEnded`, `hostPaused`, `hostBlocked`, `hostBudgetWaited`, `hostBudgetEnded`, `retryRefused`. A URL is masked before it is told. |

The run starts no platform thread of its own. Pages and items run on virtual threads of groups under the run's, so a
stop or a failure cancels everything, and when `run()` returns nothing of the run runs. A stopped run ends with the
stop's failure whichever of its threads ended first; a failure of its own is kept suppressed under it.

`ModelEngineRun` gives the engine an `EngineObserverEvents`, which passes every event to the engine observers
(`EngineObservers`) with the worker's id. The worker tells the start and the end itself, and the client and the
content store tell what they do (`ObservedClient`, `ObservedContentStore`).

Tests: `engine/TaskGroupTest`, `StopPinsTest` (a stop before, during and after items, a feed and a retry),
`ConcurrencyPinsTest` (the places, the read-ahead held back by the places alone), `EngineEventsPinsTest`,
`EngineObserverMetricsTest`, `ThrowingObserverTest`.

## Functions, items and each

`Functions` runs the functions and their steps. A request function fetches its response through `RequestSender` and
runs its steps on it. A call reads its arguments from the document of its frame; the called function sees the
specification's parameters and its arguments, nothing else of its caller, and gives nothing back. With the task's
`debug`, each response is logged with its URL and secret values masked.

- **`items`** is `ItemFanOut`. It splits the response, counts the items (a response without items ends the stream, and
  the function's later steps do not run), finds the positions an earlier run committed in the page, reads the
  function's `next` values, and starts each item on a virtual thread once it has a place. Each item gets its `Slot` in
  the stream first, in the page's order. Once an item fails, or the entry limit ends the stream, no item starts.
- **An item stream** (`json-items`, `xml-items`) is read from a temporary file (`TempFileBodyHandler`) by the token
  parsers, twice: once to count and once to start, so its items are never all in memory. The items it started are
  waited for at each thousand, and those of a split by a query at each `data.collector.worker.item-batch`
  when it is set. The file is deleted when the function's steps end, however they end.
- **`each`** runs on the thread of its frame: its steps run on each element of its split, in order, each element in a
  frame of its own.
- **`store`** directly in an item stores the item with its state under the item's slot; anywhere else under the item
  it stores its function's response.
- **`process`** calls a processor's one method, `process(Processor.Input)`, on plain values (`Processes`); its output
  sets variables of the later steps.
- **The entry limit** (`EntryLimit`) counts one for each `items` step that runs and one for each item started, from
  -1, so `limit 26 entries` on pages of 10 writes 24. This is one of the odd behaviours the engine keeps
  ([architecture](architecture.md)).

Tests: `ItemsFanOutTest`, `NestedCallPinsTest`, `NestedFetchTest`, `StorePinsTest`, `IterationLimitPinsTest`,
`ConcurrencyPinsTest.thatJsonItemsWaitsForEachThousandItems`.

## A feed

A feed runs in `FeedLoop`, on the thread that runs the feed. Each page is a `Page` on a virtual thread of an
`independent()` group: a `get` of the feed's URL with the page's paging value, with the feed's headers, login, retry
and accepts. Its `next` is read once its items are counted, its `stop when` (`Stops`) after its steps.

**Read-ahead.** The next page is asked for once the last page's steps are done, it did not end the feed or the
stream, and fewer positions than the read-ahead are counted and not released over all pages so far. With read-ahead
0, or after a page without items, the next page is asked for when the last one is complete. The places of the items,
not the read-ahead, bound how much runs at once.

**Pages complete in order.** A page is complete when its items are done, and the loop completes only the oldest page.
A complete page is kept when it has items and the entry limit did not cut it (`FeedLoop.isKept`). A kept page goes to
`<topic>-pages` as a `page` record with its mark (`Listing.page`), without its document when every entry of it was
written before. A failed page fails the feed,
in a `CompletionException`, when it is the oldest page not complete.

**Records are slots of the writer.** A record dc writes to `<topic>-pages`, a listing's `pass` or `end`, a feed's `page`
or a crawl's commit record, has a place in `StreamWriter`'s queue, a `RecordSlot`, after every entry before it and
before every entry after it. When the feed asks for a page before the page before it is complete, it puts that page's
record slot in the stream first (`StreamWriter.reserveRecord()`), and the entries of the new page come after it. When
the page before is complete, the feed writes its mark into the slot (`StreamWriter.write`), or leaves it empty when the
page is not kept, tells that the page is complete, and marks the slot done: then the entries behind it are published. A
page whose next page was not asked for yet writes its mark at once (`StreamWriter.writeRecord(...)`). So no entry of a
page is published before the mark of the page before it, and the stream is never more than one page past the last mark.
Only the page boundary waits: the entries of a page are published as they are done, and the pages after it are still
read ahead.

```mermaid
sequenceDiagram
    participant F as FeedLoop
    participant P1 as Page 1
    participant P2 as Page 2
    participant W as StreamWriter
    F->>P1: start (paging value from the mark or the start)
    P1->>W: slots of its items, in order
    P1-->>F: items counted, next read
    F->>W: reserveRecord(): the slot of page 1's record
    F->>P2: start, its slots behind the record's slot
    P1->>W: items done, released and published
    P1-->>F: complete
    F->>W: write(slot, mark of page 1, document)
    F->>W: done(slot)
    P2->>W: items done, released and published
```

**The page topic, layout 1.** `PageTopic` is the one writer of `<topic>-pages`, called by `StreamWriter` under its
lock. Each record has a position of one form (`RecordPosition`): `{"layout":1,"n":..,"kind":..,"key":..}`, numbered
from 1, one more than the record before it, so every position is unique, and holding no value. Beside it, under the
content key `mark`, its mark: `layout`, `kind`, `key`, `streamAt` (`after`, the id of the topic's last message when the
run started, and `count`, the messages the run had published since: the record's place in the stream, by a message
id), the fields of its kind, and `state`, the latest summary of every key. A feed's page (`kind` `page`, the key a hash
of the feed) has the fields `function`, `values` (a hash of the feed's declared parameters by name and text, without
the paging value, a parameter whose name is secret and a parameter a secret header reads), `page` and `next` (the
paging values of the page and of the page after it, `null` when the feed ended there), and the page under `page`. A
crawl's commit (`kind` `commit`, the key a hash of the crawl and its fingerprint) has `crawl`, `fingerprint` and
`commit`, and its commit record under `commit`. A paging value keeps its type, and no limit of a position touches it.
The specification's parameters and headers do not count in `values`, so a new key or token does not start the feed
over.

**Resume.** `TopicState` holds what the worker read at its start: the page topic's last record, with its mark and
state, and the topic's last message (`ContentStore.last`, so a store that keeps no content gives neither). A last
record of another layout, and a topic with messages and no record, fail the run before anything is sent, and so does a
last record whose position is of this layout and whose mark is no JSON, as a store without the key gives an encrypted
topic; its failure says so (`TopicState.unreadable`). The key of the last record, when it leaves its page open (its
`pass`, or a `page` with a `next`), gets the topic's last message as its `open` entry in the state the run starts with;
the entry stays with the key, record after record, until the key writes a record of its own.

**Listings.** Every items step a run reaches is a `Listing`, of a feed or a list (a request function's or a journey's
items), keyed by its kind and its call path from the start function (`Frame.path`: the start's id, then for each call
the index of its step and the function it calls). A listing that starts a pass writes a `pass` record before its first
entry; a list writes its `end` after its entries as soon as they are counted (its slot waits behind them); a feed
writes a `page` record for each page it keeps and its `end` when its paging ends, unless the limit cut it. The summary
of its key decides how it starts (`Listing.of`), and which positions each page skips (`Listing.skips`):

| Summary | Same values | Other values |
|---|---|---|
| none | a new pass from the start | |
| in a pass | it goes on, at the `next`, or at the page its pass started at; the first page skips up to its `open` entry | `REPLACES`: a new pass; every page skips each position the pass not ended wrote, once, read back from the topic from the `since` of its `pass` record (`TopicState.writtenSince`): every position written in that window, those of other listings too, which a page of this one may give and then skips |
| ended with carried values | `CARRIED`: a new pass from them, which skips nothing; `FeedLoop` puts each carried parameter in the feed's variables, but one the task gave (`Setup.given`), and a carried paging value is the first page | a new pass from the start |
| ended | a new pass: a feed reads its last page again and skips the hashes it released, a list the hashes its `end` released (each up to its `last` past `Listing.MOST_RELEASED`, 10,000 positions) | a new pass from the start |

The released hashes are in the state only (the key's summary), never in a record's own fields, so a mark holds them
once. Positions are compared by equality and page order only, never sorted. The record slots leave the topic's last
entry in the open page. A skipped entry holds its slot and makes no request: `ItemFanOut` takes its position
(`TopicState.take`), counts it as started for the entry limit, and marks its slot skipped (`Slot.skipped`), which the
writer releases without a write. An entry whose steps reach a listing of their own (`Functions.reachesListing`: a call
to a feed, as no items step is reached inside another, `check.nested-items`) still runs its steps, so that listing's
records go on as they would; the writer discards its content. A page every entry of which was skipped is kept without
its document. A pass keeps the values carried into it in every summary but its `end`, so a pass that goes on sees them
again.

**Carried values.** `Functions` reads a feed's `carry` queries on the page whose pass ends there (a page the limit did
not cut, which has no items, gives no next value or whose stop holds), before the page's steps are told done, and
fails the run when one finds nothing (`carry.missing`) or is longer than 64 KiB (`Functions.MOST_CARRIED`,
`carry.too-long`). `Listing.end`
writes them in the `end` record as `carry`, with the page it ended at beside it when that page had no items. A dry
run reads none.

**A carried time.** A feed that carries `started` gives its pass the time of the worker's clock (`Listing.starts`,
`Setup.clock`); the pass keeps it in every summary but its `end`, so a pass that goes on keeps the time it started
at. `PageTopic` writes `passAt` in the summary of such a pass record, where the pass started in the page topic (the
id of the page topic's last message when the run started, and the records the run wrote before it), and carries it
on to the pass's later records. A pass from a carried time with an overlap reads the page topic back from there
(`TopicState.releasedSince`) and skips each position the `page` records of that key released, once
(`Listing.overlaps`); its own pages release every position they list, skipped or not, so the pass after it skips
them too. `FunctionShape` checks the pattern and the zone, and that the pattern writes one width over two years.

**Starting over.** A feed with a restart line marks the first page of a pass from what an earlier pass left (`END`,
`CARRIED`, `RESUMES`; `Listing.fromEarlierPass`) restartable; `Functions` sends it with a request that also accepts
the restart statuses and throws `Restarted` on one of them, before the page's steps. `FeedLoop` catches it, makes the
new pass (`Listing.restart`, `From.RESTART`, its `pass` record with the `status`): from the pass's start
(`Listing.passStart`, which the summaries of a feed with a restart line keep as `start`) with its carried values and
time when a pass that goes on was refused at a later page, else from the feed's start without them; it skips what the
refused pass wrote, as a replacing pass does (`TopicState.writtenSince`), and its first page is not restartable, so a
second refusal in the run fails it. Another status fails the run as any refused answer does.

Tests: `DurableStreamTest` (a resume is durable, a grown last page keeps its new entries, a failed page is not
committed, a cut page resumes where it was cut), `ResumePageOrderTest`, `PageMarkPinsTest` (what counts in the mark,
a paging value longer than a position), `CommittedPositionsPinsTest`, `ListingResumeTest` (every hand-over between
listings), `CarryTest` (carried values and a carried time), `RestartTest` (a feed's restart line),
`engine/TopicStateTest`, `PaginationPinsTest`,
`ConcurrencyPinsTest.thatTheReadAheadAsksForPagesUntilItsCountOfUnpublishedPositions`, and `GeneratedCasesTest`, the
400 made-up specifications held to the stream's guarantees and 200 made-up listings held to `ListingOracle`, a tenth of
them in the fast tier ([build](build.md#test-tiers)).

## The one writer of the stream

`StreamWriter` is the only part of the engine that calls a method of the content store that writes.

1. Each item has a `Slot`, made in the order its page gives the items, and pages in the order they come.
2. What an item stores is buffered at its position at once. The item is done when its steps are.
3. A slot is released when it and every slot before it are done, so the stream is in the source's order whatever
   order the items end in. The slots released together are published in one `publish`, those between two records in
   one each. A slot that stored nothing is no message and holds nothing back. A committed position is discarded in
   place of published.
4. Once a publish is refused, nothing more is released, and every later item that is done fails. The topic ends before
   the refused positions, never with a gap.
5. A record of the page topic, a feed's page or a crawl's commit, is a `RecordSlot` in the same queue: written to
   `<topic>-pages` after every slot before it, and holding back every slot after it until it is done. One that holds no
   record (a page that is not kept) is passed over.

When the run ends, whatever its status, the worker calls `ContentStore.discard(topic)`, so a later run never publishes
content of an earlier one.

Tests: `DurableStreamTest.thatNothingIsPublishedAfterARefusedPublish`, `LeftBehindPinsTest`, `RunPinsTest`.

## Values and secrets

`Values` holds the rules of a [value](../glossary.md#value) in one place. Nothing in a value runs as code.

| A value | Gives |
|---|---|
| A template | Its text, each `${name}` the text of the name's value (`ValueText`), each `${provider.function(...)}` what the function gives. A `null` fails the step with an `EvaluationException` that names the field and the name, never the text `null`. |
| A literal | Its `Long` or `Boolean`. |
| A [setting](../glossary.md#setting) | The configuration key `data.collector.settings.<name>`, as text; no other key can be read. |
| A [secret](../glossary.md#secret) | A `SecretText`: the value as written, the names it sees and the secrets it reads. It is filled in only where a text of a request is made (`fill`, `fillBytes`), and `fillPublic` and `ValueText` refuse it, so a secret never reaches the stream, a page mark, a query or a log. |
| A call | What a function of a `FunctionProvider` gives (`FunctionProviders`, found by provider and name). A function that throws fails the step with the class of what it threw, never its message. |

`fill` tells the name of each secret it reads, and `RequestSender` checks the request against the origins each one is
bound to (`CredentialStore.requireBound`, `data.collector.credentials.<name>.origins`) before it is sent. A secret is
read with the secrets client into guarded memory and appended to a `WipedText`, an array of dc's own that is wiped
when it is outgrown and when it is closed; a `StringBuilder` would leave each array it outgrew on the heap.

`Secrets` decides the names a specification makes secret by what they hold: every header a login gives, a parameter
whose default reads a setting, a secret or a call, a function's parameter given a secret by its caller, a header that
reads one, every header a signer adds. Its `Masking` is what a manifest, a log, a message, the health output and a
dry run mask with.

Where each secret lives on the heap, and for how long, is the table *Secrets in memory* of
[architecture](architecture.md). A change to a secret's path changes that table and `SecretsWipedTest`. What the
operator binds is in [security](../user/security.md).

Tests: `value/ValuesTest`, `value/WipedTextTest`, `TemplateNullTest`, `SecretOriginsTest`, `UrlSecretsTest`,
`UnsendableSecretsTest`, `MaskingPinsTest`, `SecretsWipedTest`.

## Logins

`Logins`, in `auth`, runs the logins of a run. It implements `LoginSessions` of `engine`, the one thing the request
sender asks of the logins: `session(id, sender)`, the session of a login, run first when it has none or it ended;
`renew(id, stale, sender)` after a `401`; and `renews()`, false in a dry run. A `Session` gives its headers, the
secrets they read, its `Cookie` header for a URL, and for `bind dpop` a new proof for each attempt and the nonces a
server gives. So `engine` names no class of `auth`. This is an outline for the code; what each kind of login does for
its author is in [logins](../user/logins.md), and the words in [auth](../language/auth.md).

- **When.** A login runs before the first request that uses it, once a run, one at a time under its own lock. A
  request that finds no session, or one that ended, takes the lock and runs it unless another request did meanwhile.
  It runs again before a request when less is left of its life than a tenth of it or 30 seconds (`MARGIN`), whichever
  is less. A `401` renews it only when the session is still the one the refused request was sent with, and the request
  is sent once more; a second `401` fails it. A login that fails is the failure of every later request that needs it.
- **By requests.** Its requests go through `RequestSender` with their own lines alone, each seeing the `next` values
  of those before. Its cookies are kept by `LoginCookies` (RFC 6265 and the login's origins, the stricter of the two).
  An answer to a login's request is held to 1 MiB.
- **`oauth`.** The issuer's metadata is read once (RFC 8414, then OpenID Connect discovery on a `404` or `410`), its
  `issuer` must be the text's exactly and its endpoints `https`. The token request is a form posted to the metadata's
  token endpoint, or its mTLS alias for `client tls`, through `RequestSender.sendForOAuth`: at most 3 attempts, again
  only after a `429`, a `5xx` other than `501` or no answer, each grant and client assertion signed anew by
  `GrantSigner` (nimbus-jose-jwt, 60 seconds of life, never `none` or an HMAC). Each credential must be bound to its
  issuer (`requireBoundCredentials`, `data.collector.credentials.<name>.issuers`) before anything is sent.
- **Refresh tokens.** `HostLimiters.renewals()` gives the registry's `Renewals`. A run holds the names of its refresh
  tokens (`holdRefreshTokens`), so a second task on one is refused. With a shared store of host state each renewal
  takes a lock in the store, a lease-only record under `refresh-token ` and the SHA-256 of the name, held for
  `HOLD` (2 minutes) and renewed every third of that; the renewal checks the lock before each attempt. A rotated token
  is written back to the secrets provider as soon as the token endpoint answers 2xx with JSON. A refresh grant is tried
  again only after a `429` or `503`, waiting at most `LONGEST_WAIT` (15 seconds).
- **The authorization code grant** runs through a journey: `authorize` pushes the request (PAR) and gives the URL to
  open and the redirect to catch, `authorized` checks the redirect and exchanges the code once, `IdTokens` checks the ID
  token. Its refresh token stays in a `HeldToken`, guarded memory of the run's own, never written back.
- **`bind dpop`** is `Dpop`: an ES256 key in memory for the run, a new proof for every request and attempt, the nonces
  of the issuer and of the resource honoured. **`bind tls`** uses the certificate the token is bound to.
  **`profile fapi 2`** is checked in the text, at the start of the run, and on every answer of the issuer
  (`Response.tlsProtocol()`).

In a dry run no login runs: a request is made with each header of its login as `****`.

Tests: `LoginTest`, `OAuthClientTest`, `OAuthBoundTest` (refresh tokens, DPoP, certificate-bound tokens, FAPI 2),
`JwtGrantPinsTest`, `auth/GrantSignerTest`, `auth/DpopTest`, `auth/LoginCookiesTest`, `auth/FormEncodingTest`,
`limits/RenewalsTest`.

## One request

`RequestSender` sends every request of a run, through one path: `send` for a request function's and a feed's page,
`sendForLogin` and `sendForOAuth` for a login's, `sendForCrawl` for a crawl entry, `sendForJourney` for a request of a
journey by requests, and `sendForConnector` for what a connector's walk asks. Its parts:

- **Headers**, in this order: the source's (or the worker's in their place), the login's, the request's own, then
  those dc adds where none of them sets one, then the signer's after every other.
- **Where credentials go** is `Origins`: the source's headers and signer to the origin of the source's URL; a login's
  headers to that origin and those it lists with `for`. A request with a login to any other origin fails before it is
  sent. `Origins.written` and `named` are the hosts the text writes, which the address guard treats as the author's.
- **Attempts.** A failed attempt is tried again after a nap, up to `data.collector.http.attempts`; `retry
  while` sends again while the status lasts. A `429`, `503` or a status the text says is busy waits for the host's
  pause (its `Retry-After`) or backs off with full jitter (`data.collector.http.backoff.first` to `.max`). A
  `Retry-After` past `data.collector.http.retry-after.max` fails the request at once. Every retry needs the host's
  retry budget. A block page fails the request at once.
- **Each attempt** takes a place at the gate of its host through `RunLimits.enter`, and gives it back when its answer
  is in or it is given up (`Pass.close()`). Its answer is told to the limiter as its `Outcome`, whatever `accept` and
  `retry while` make of it.
- **Redirects.** dc follows `301`, `302`, `303`, `307` and `308` itself, one hop at a time, the `Location` resolved
  against the hop it answered. A `303`, and a `301` or `302` after a `post`, becomes a `get` without its body. Each hop
  is an exchange of its own: a place at its own host's gate, the `AddressGuard` first, and only what may go to its
  origin (the source's headers and signer to the request's own origin, the login's session to the login's origins, a
  header that reads a secret to an origin the secret is bound to). What is left out is logged by name. A hop past
  `data.collector.http.redirects.max`, a loop, `https` to `http`, or a body, URL or fetcher option that would carry a
  secret where it may not go fails the request (`redirect.*`). A fetcher of a provider follows none; dc follows what
  it gives with the same fetcher. dc's own requests for an `oauth` login follow none. The manifest keeps the URL asked
  for, with `final-url` and `redirects`. A final URL at another origin than the request's is stored and shown by its
  origin alone (`RequestSender.Prepared.stored` and `.shown`, `Origins.originAlone`), but for a crawl's request
  (`Prepared.crawling`), whose final URL is the document's identity, which `EarlierCrawl` reads back; a journey's
  page at another origin than the journey's the same way (`JourneyRun`). `Fetched.finalUrl` keeps it whole in memory,
  for a login's cookies and a crawl's canonical URL.
- **Conditions** of a recrawl (`RequestSender.Conditions`) go only to the URL that gave them.

Tests: `RedirectsTest`, `RetryWhileTest`, `PolitenessTest`, `RequestStatusPinsTest`, `RequestPinsTest`,
`RequestBodyPinsTest`, `CredentialOriginsTest`, `SpecificationHeadersTest`, `SigningPinsTest`.

## The HTTP client

The client is `http`, dc's own fetcher, core's own and not part of the plug-in API.

| Type | Role |
|---|---|
| `Client`, `Client.Builder` | `send`, `sendAsync`, each with an optional `BodyHandler`; `version()`; `close()`, which aborts what is in flight. `HttpClientDelegate` wraps `java.net.http.HttpClient`, HTTP/2 by default, with `followRedirects(NEVER)`. A worker makes its own client and closes it when the run ends. |
| `Request`, `Request.Builder` | URL, method (`GET`, `HEAD`, `PUT`, `POST`, `DELETE`), headers, body as bytes or a publisher, `expectContinue`, `timeout`. |
| `Response` | URL, headers, status, body, the `BodyHandler` that took it, and `tlsProtocol()`. |
| `HostMappingClient` | Sends a request for one origin to another base URL (`data.collector.http.host-mapping`), just before it is sent; the manifest keeps the URL asked for. The recorded sources of the tests use it. |
| `ObservedClient` | Tells the engine observers of each request. |

**The address guard.** `AddressGuard` refuses, after name resolution, a loopback, link-local, private, shared,
unspecified, multicast or broadcast address and a cloud's metadata address, for every host the text does not write
(`check(url, named)` with `named` false): a host a value fills in, on every hop, and a redirect to a host the text does
not write. A host the text writes passes, except a metadata address. A host that is a number not in canonical IPv4
form is refused on every request. `data.collector.http.allowed-addresses` lets the operator's ranges through, and an
origin the host mapping sends elsewhere passes. `limitedTo` adds the refusals of an embedding application's
`DestinationCheck`, asked before any name is resolved. A fetcher's own request is checked by
`FetcherContext.mayReach`, which the engine answers with the same guard (`ModelEngine.reachable`). The resolver is a
package-private seam of the builder, never public. The JDK's client resolves the name again when it connects, so DNS
rebinding is a risk the guard does not remove.

**Bodies.** Every body of `http` goes through a `DecodingBodyHandler`: `MemoryBodyHandler` (in memory, its pieces
wiped once the body is whole), `FileBodyHandler` and `TempFileBodyHandler` (a file only its owner can read). The handler
decodes `gzip` or `deflate` as the body arrives and counts the decoded bytes against the most:
`data.collector.http.max-body-bytes` in memory, `data.collector.http.max-stream-bytes` for an item stream's file, 1 MiB
for a login's answer. A body over the most, or another coding, cancels the subscription and fails the request with a
`ResponseRefusedException` (`response.too-large`, `response.coding`), which is not tried again. A plug-in fetcher
decodes for itself, and what it gives is held to the same most.

**The kind of a document.** `DocumentKind` decides it from the `Content-Type`, and from the first bytes only when that
is missing or `application/octet-stream`; the URL never decides. A query of a binary kind fails
(`query.binary-document`). The kind, the size, the SHA-256 and the validators go to the manifest.

**The headers dc adds** where the text sets none: `Accept-Encoding: gzip, deflate` (to `http` alone),
`User-Agent` and `Accept-Language` from `HeaderDefaults` (`data-collector/<version>`, a contact from
`data.collector.http.contact`, or `data.collector.http.user-agent` whole; languages from
`data.collector.http.accept-language`), and `Accept` from `AcceptDefaults`: the `accept()` of the one query language
that reads the answer, `*/*` for none, more than one, `body`, a processor or an item stream, and `application/json` for
an `oauth` login's requests. The limiter never reads a block page by an `Accept` dc added.

Tests: `http/AddressGuardTest`, `AddressGuardRunTest`, `DestinationCheckTest`, `http/HostMappingClientTest`,
`http/HttpClientDelegateTest`, `document/DocumentKindTest`, `document/MemoryBodyHandlerTest`,
`document/TempFileBodyHandlerTest`, `DocumentsTest`, `DefaultHeadersTest`.

## Fetchers

A request with `fetch with` goes through the fetcher of a provider (`FetcherProviders`, found by name). `RunFetchers`
opens each one the first time a request of the run uses it, once, with the run's `FetcherContext`, and closes every
one opened when the run ends. A fetcher that cannot be opened fails that request and every later request through it
at once. The context gives the fetcher three things: the most of a body, `mayReach(url)`, which the engine answers with
the address guard (`ModelEngine.reachable`), and `admit(page, url, method, within)`, the host limiter for the requests
the fetcher makes of its own, such as the scripts and images of a page a browser renders.

`FetcherAdmission` answers `admit` with the run's limits, `RunLimits.enterOwn`, which `RunFetchers.limitedBy` gives it
once the limits are made. A request to the host of the page it is made for runs under the place the page's attempt
holds, in a line of its own at the gate, and takes no place, so it never waits for its own page's place. A request to
another host takes a place there. Either counts against the spacing, the host's budgets by its cost line, a pause and a
block, and waits at most the time it is given. When it cannot start, `admit` throws an `AdmissionRefusedException`:
`BLOCKED` for a host that blocked dc, `BUDGET_SPENT` for units that would not come free in time, and `LATE` for a start
past the time or a run that already left its hosts. An admitted request gives its place back once: with
`answered(status, headers, body)`, read by `Outcomes` as an answer to dc's own attempt but for its size and its
`Accept`, with its cost read from a `2xx` body when its cost line reads one; with `failed()`, told as `BUSY`; or with
`close()`. `answered` gives `false` for a block, which the fetcher fails. Such a request is never tried again. The
browser fetcher's `PageRequestsAdmittedTest` and the integration tests' `BrowserLimitsTest` hold this. A fetcher gets
the request's method, URL, body, options and own headers only: no source header, login or signer goes to it, and a
request that would need one fails before it is sent (`fetch.credentials` in the compile). Each attempt runs on a virtual
thread of its own and is cancelled at the request timeout. A fetch without a status passes `accept` and `retry while`.
What it gave is a `FetchInfo` in the manifest. How a fetcher is written is in [plug-ins](plugins.md).

Tests: `fetch/HttpFetcherContractTest`, `BrowserLimitsTest` in data-collector-integration-tests (`engine`), and the
browser fetcher's own tests.

## The host limiter

Every attempt of every request, to any host, from any page, item, login or retry, through any fetcher, takes a place
at the `Gate` of its host before it is sent. A dry run takes none (`RunLimits.NONE`). The budget key is the host's
name in lower case; scheme and port make no other host.

```mermaid
flowchart TB
    attempt["an attempt"] --> enter["RunLimits.enter: the run joins<br/>the host's gate the first time"]
    enter --> gate{"Gate: first in line, fewer than L in flight,<br/>its start time come, no pause, no block?"}
    gate -- "a block holds" --> blocked["HostBlockedException"]
    gate -- "not yet" --> wait["waits on its own virtual thread"]
    wait --> gate
    gate -- yes --> send["sent; its answer read"]
    send --> outcome["Outcomes: OK, BUSY, BUSY_TOLD,<br/>REFUSED, BLOCKED, OTHER"]
    outcome --> controller["Controller.onSample"]
    controller --> decision["Decision: L, spacing,<br/>pause, block"]
    decision --> gate
    send --> close["Pass.close: the place given back"]
    style blocked fill:#fee2e2,stroke:#dc2626,color:#0f172a
    linkStyle default stroke:#64748b,stroke-width:2px
```

| Class | Responsible for |
|---|---|
| `HostLimiters` | The registry: one gate per host, shared by every run that uses it. The server's tasks share the JVM's (`shared()`). A host no run uses and no attempt is at is dropped after `data.collector.limits.idle`. It clears a block (`clearBlock`), previews a host's limits (`preview`), keeps the store of host state, and holds the `Renewals`. |
| `RunLimits` | The limiter as one run sees it. A run joins a host's gate the first time it reaches it, with its `HostRules`, and leaves every gate when it ends, so its caps go with it. It counts its places; every one is given back by the time it ends. |
| `HostRules`, `Caps`, `Signals` | What a run's text says of a host (the source's `limits` block for its own host, a `limits for` block for another): `at most n at once`, `at most n per second`, `start with n at once`, and `busy when status`, `blocked when status`, `blocked when body under`, and its budgets and cost lines. `ModelEngine.rules` fills them in when the run starts. |
| `Spending`, `UnitWindow` | The budgets of one host, pure as the controller is, on the wall clock in milliseconds. A window counts units in sixtieths of its length (rolling) or whole (fixed from midnight UTC). `earliest` says when an attempt of a cost may start: each budget in force has room for it, less the reserve the attempts in flight that read their answer hold (the most one answer of their cost line added lately), the source's word has room, and the budget's rate clock (a token bucket with a burst of a sixtieth) holds it; a hold from a long `Retry-After` stops every start. `spend` counts the cost as the attempt starts, `answered` what its answer adds, `said` the source's word. A budget no run declares any more keeps counting. `SpendingCasesTest` holds it to an oracle. |
| `BudgetHeaders` | The numbers a budget's lines read from an answer's headers: a whole value, or the parameter of an item of a structured list (RFC 9651), and the time a budget renews. |
| `Gate` | The one concurrent part. Fair: only the first in line starts, when fewer than L are in flight, its start time has come, and no pause or block holds. One lock, held to update counts and the decision; every wait releases it and ends on its interrupt. A lower limit gives no new place until the count is below it; a place held is never taken back. The caps are those of the runs on the host now: the lowest at once (never more than their places together) and the longest spacing. |
| `Outcomes`, `Outcome` | The one place that reads an answer for the limiter, never from its URL. `BLOCKED`: `cf-mitigated`, a status the text says blocks, a 2xx HTML answer to a request whose written `Accept` takes only JSON or XML, a 2xx under the text's size. `OK`: 2xx, 3xx, 404, 410, a fetch without a status. `BUSY_TOLD`: 429, 503 or a busy status with `Retry-After`. `BUSY`: those without, 500, 502, 504, a timeout or a failed connection. `REFUSED`: 401 and 403, but a 401 that renews the login is `OTHER`. |
| `Controller`, `Decision` | A pure state machine for one host, called by the gate under its lock with the time as a value. It answers each `Sample` with a `Decision` within the `Caps`. |
| `Defaults` | Every constant of the controller, each with its source. |

**How the controller decides.** L, the attempts at once, starts at the text's `start with` in slow start
(`startingWith`), at a declared `at most n at once` (`declared`), or at the run's places (`startingAt`). In slow start
L doubles each clean window, then grows by 1 per clean window, only while at least L/2 were in flight. A window cuts
L at most once, by its strongest answer: `BUSY` by 0.7, `BUSY_TOLD` by 0.5 with a pause until its `Retry-After`, a
window whose 90th percentile is over twice the baseline by 0.9 (one over 1.5 times the baseline holds L where it
is, and 10 ms over the baseline is noise, never slow). An answer to an attempt
sent before the last cut never cuts again. `BLOCKED`, or the third `REFUSED` in a window from a host that answered
before, is a block: no start for the cool-down (`data.collector.limits.block-cool-down`), then L = 1 under a ceiling
of half the L at the block, which rises again `data.collector.limits.forget` after the block. Starts are spaced by the
median latency over L, or the caps' spacing when longer, with 10 % jitter either way. The baseline is the lowest
median of the last 5 minutes, measured again at 2 in flight when it was not refreshed for a minute. The retry budget
is a tenth of the host's answers in 2 minutes plus the larger of 3 and the places of the runs on the host.

**Budgets.** On a host with a budget the gate asks `Spending` when the first in line may start, as it asks the
controller; its cost is the first cost line of the run's text that holds for its method and path (`HostRules.cost`),
else 1. A wait past the run's `data.collector.limits.budget-wait`, or a cost above a budget, fails the attempt with a
`HostBudgetSpentException` (a `HostBlockedException`) and ends the run's work on the host. `RequestSender` reads what
the answer adds (items, a header, a query) and the source's word, never in a login's answer, and a cost that cannot
be read adds nothing. A `429` or `503` whose `Retry-After` is past `data.collector.http.retry-after.max` holds the
budget, and the controller reads it as `OTHER`: no cut and no pause.

**Blocks and runs.** While a block holds every attempt to the host fails at once with a `HostBlockedException` that
names the host and why, unless `data.collector.limits.wait-for-block` makes it wait. The gate counts, for each run, the
blocks that started while it was registered; a run that met `data.collector.limits.blocks-per-run` of them has ended
its work on the host. Other runs, and later ones, probe the host after the cool-down. A clear by the operator
(`DELETE /limits/<host>`) tells no run.

**Events.** What a gate decides is told through the run whose answer made it (`HostEvents`, mapped to the engine's
events by `ModelEngine.LimitEvents`) and logged by the host's name: a block and a pause at INFO, a change of L at DEBUG.
A change the runs' caps make is only logged. Each window that ends is told once as a `LimitWindow`.

**What it keeps.** What the limiter learned of a host and a block in force outlive the gate in a `HostStateStore`
(`io.descoped.dc.api.limits`, in the versioned form `HostStateForm`). `MemoryHostStateStore` is the default; the
server gives its own (`local` in LMDB, or a provider such as `postgres`) through `useStore` ([the server](server.md)).
The registry reads a host's state before it makes the gate, and the gate starts where it left off
(`Controller.restored`). It writes at once on a block (before the request that met it fails) and on a clear, else at
most once a minute when the state changed, and when a gate is dropped. No call of the store is made under the
registry's lock or on the way of an attempt's start. A store that fails is logged and counted, and the limiter goes on
in memory.

**Several instances.** A store that says it is `shared()` makes the registry one instance of many. Each host has one
budget per egress, keyed `host@egress` (`Sharing`: `data.collector.limits.egress`, `data.collector.limits.lease`).
`Leases` is a pure function of the budget, the instance's report and the time, applied by the store in one atomic step
(`HostStateStore.update`): the budget is the ceiling and the strictest `at most n at once` of the live leases, divided
max-min fairly by demand, never more than the budget. A lease expires three lease periods after its renewal. The
renewer, the platform daemon thread `dc-host-leases`, renews each gate's lease when due, every second while an attempt
waits for a part its share holds back, and at once on a block. A gate applies its `Share` as a cap, adopts a block met
elsewhere, and drops a block cleared elsewhere. When the store cannot be reached, each host falls to the safe share
(`Share.fallback`: one at once) until a renewal succeeds. The instances need clocks in step (NTP).

**Shared units.** The units of a host's budgets are one count per host, whatever the egress, kept under the key `units
<host>` (`Allotments.key`): a `StoredHost` whose spent windows and hold are the count, and a lease of each instance that
carries an `Allotment` of each budget. `Allotments.renew` is, like `Leases`, a pure function applied in one `update`: it
counts what the instance reports it spent since its last renewal (placed at the renewal, never before it was spent), the
allotments of expired leases as spent, the source's `left` (below), and frees only the buckets wholly before a renewal
the source said; it then grants each budget at most the mean rate of two lease periods plus a burst, or the cost of the
instance's next request when that is more, divided max-min fairly by what each wants (`Leases.divide`), with what no
instance wants going to the one that renews. Every live lease is owed a part of each budget, `owedEach` in
`Allotments.grant` (the operator's documents call it the floor): a burst (`Spending.burst`) or an equal part of what is
left among the live leases and one more, the lesser (none when that is under a unit). A grant is at least that part,
even for an instance that wants less (one that was idle wants nothing), and takes of the rest only what leaves free the
parts that the other live leases lack and the part of one that may join, so an instance that joins, or has been idle,
starts at once on units nobody holds, with no renewal of the busy ones (a gate renews before its first attempt). It
never takes from the renewer's own part or the cost of its first attempt. A budget too small for a part for each
instance is granted as it was: the instances that renew first hold it. A lease keeps its part while it lives, idle or
not, until its gate is dropped after `data.collector.limits.idle` (10 minutes by default): with k idle leases a busy
instance holds about the units left less k + 1 parts, each at most an equal part of them among k + 2 (600 a minute, 20
instances on a host, 19 of them idle: a part of 10, so the busy instance holds 10 of 210). So idle leases make the busy
instance renew more often, and write more to a shared store. The count and the live allotments never pass the budget.
When one budget cannot give the next request its cost, the instance is granted nothing of any, so no instance holds
units it cannot use. `Spending` spends only within its allotment until the lease would expire; the reserve of the
attempts in flight is reported as spent, and their answers within it are not counted again. A request held back by its
allotment makes the gate's lease due a second later. A hold is written at once and taken by the others at their renewal;
`HostLimiters.clearBlock` ends it in the store too. On a store that is not shared the units are the host's own
`StoredHost`. `GET /limits` shows the shares with one `HostStateStore.read` of the host's units key for each host with a
budget in force (`HostLimiters.host(host, true)`): the instance's own allotment from `Spending`, and the count, the
ended leases' units and the others' live allotments from the store; the read renews, grants and counts nothing, and a
failure of it is counted and logged but starts no outage (the leases decide that). Units an answer gives back after
their cost was reported stay counted, and never cancel what is spent later.

The source's `left` is taken once, at the first renewal of the instance that read it (`Spending.Word`): everything
answered by the word's time is in it, so the count rises to the budget less it, at the word's time, plus what was
counted since the reader's last renewal (the count it took then rides with the word) less what the reader itself had
answered by then. What the others spent and had not reported may be in it too: each report says when its units were
answered (`Spending.Units.answered`, by the second), the word marks the others' allotments with its time and the units
it added (`Allotment.counted`, `counts`, shared out by their allotments), and their next report moves the units
answered by then from the word's time to now instead of adding them again. A word that says more is left than dc
counted adds nothing and lets nothing be left out, so the count never falls below what dc counted itself.

Tests: `limits/ControllerTest`, `limits/ControllerPropertyTest`, `limits/ControllerConvergenceTest`, `limits/GateTest`,
`limits/OutcomesTest`, `limits/RetryAfterTest`, `limits/HostStateKeptTest`, `limits/MemoryHostStateStoreContractTest`,
`limits/LeasesTest`, `limits/SharedHostsTest` (three registries on one shared store against the kit's `Capacity`),
`limits/AllotmentsTest`, `limits/SharedBudgetsTest` (two registries sharing a host's units),
`limits/SpendingCasesTest` (made-up cases of one to four instances, with crashes and outages of the store, held to an
oracle of every budget's window),
`HostLimiterTest` (the limit settles below a host's capacity, two runs share a host fairly, one place with a login and
a `401` completes), `PolitenessTest`, `LimitPinsTest`, `HostStateFromTextTest`. The soak run against a public API is
in [build](build.md).

## The crawl

A crawl is the start function of its specification, and its run is `CrawlLoop`, made in `ModelEngine.parts` from a
`CrawlPlan`. The plan fills the crawl's values from the parameters, puts each URL in canonical form (`CanonicalUrl`),
builds the `Scope` and the fingerprint, and refuses before anything is sent a value out of scope, `pages at most`
above `data.collector.crawl.max-pages`, or `robots allow` on a host not in
`data.collector.crawl.robots-override-hosts`. The hosts of the scope are hosts the text writes, and one the text says
nothing of has the limits of `data.collector.limits.crawl-default.*`.

1. **The start.** A page topic whose last record is this crawl's (its id and fingerprint) is replayed from its first
   record by `CrawlReplay`. One of another crawl, or a topic with messages and no commit record, fails the run. A crawl
   that ended starts nothing.
2. **robots.txt** of each origin of the scope is read (`RobotsTxt`, RFC 9309) through the limiter, and kept in
   `RobotsRules` with the override. One that cannot be read fails the run unless the override bypasses its origin. A
   `crawl-delay` above `data.collector.crawl.max-crawl-delay` fails it; a shorter one is a cap of the host.
3. **Seeding.** The [frontier](../glossary.md#frontier) F starts with the crawl's URL, then the sitemaps' entries
   (`SitemapSeed`, `SitemapReader`), each appended when it is in scope, allowed, not seen and F is not full. Each
   16 384 appends are a commit record, the last one `seeded`.
4. **Batches.** `Frontier.cut` cuts F into batches of 16 by a rule of F's size alone, so a run and a resumed run cut the
   same batches whatever the timing. The slots of a batch are behind the slot of the commit record of the batch
   before it. An
   entry starts when its batch is cut, a place is free, and it is less than twice the places past the first entry not
   released. Its record (content key `crawl`) is buffered, then its document when the crawl keeps its kind. A batch
   whose every entry is released commits: its `CommitRecord` goes to `<topic>-pages` (content key `commit`) under a
   `CrawlMark` (`crawl`, `fingerprint`, `commit`), and the entries of the next batch follow. The last record says
   `ended`.
5. **Links.** The links of an HTML page (`HtmlLinks`) pass the filters that need no frontier as soon as the page is
   read (`LinkFilter`: canonical form, scope, `nofollow`, robots). The rest get their fate in F's order when the entry
   is released (`CrawlLoop.decided`): seen, too deep or cut. A link that passes is seen at once and appended at its
   batch's commit (`Frontier.appendLinks`), in the record's `appended`. A redirected entry's final URL is seen then
   too, in the record's `seen`. So F, its batches and the stream are a function of the text and the site alone.
6. **Each entry** is a `GET` sent by `RequestSender` as an `api` request, its every redirect held to the scope and
   robots. With `fetch with`, a `HEAD` through `http` comes first; HTML, a `405` or a `501` is fetched again through
   the fetcher. The run fails at the `data.collector.crawl.failures-in-a-row`th failed entry in a row.

**Resume.** A resumed run starts at the batch after the last commit. When the topic's last position is in that batch,
its entries up to it are fetched again and not written (`TopicState.committedInFirstBatch`); when it is in no batch the
records reach, the run fails. The count of failures in a row goes on from the last record. The task's `limit` counts
entries started, and the batch it cut does not commit.

**A recrawl** is a run given an earlier crawl's topic (`previous`). Before anything is sent, `EarlierCrawl` reads the
earlier topics (`ContentStore.read`): of each entry with a document, its validators, where the document is and when it
was asked for, in memory, and the page's links in a temporary file encrypted with a key in memory. An entry with the
same SHA-256, a `304` to conditions sent to the URL that gave them, or (with `revisit after`) the same sitemap
`lastmod` within the days, writes `unchanged` without the document. A `304` or a skip only when the earlier crawl had
the same values (`CrawlPlan.base`) and its record lists every link. A page a fetcher renders gets no conditions: it is
rendered again and compared by its bytes.

**A crawl a journey logs in for.** A crawl is the one function of its specification, with one exception that
`CrawlChecks` allows (`crawl.not-alone` otherwise): a journey in a browser, the start, with no steps on its page, whose
session is the crawl's login (`auth <name> from journey`). `Functions` runs the journey first, in every run and in a
resume too, and then the crawl (`ModelEngineRun.keepsPages` opens the page topic for any specification with a crawl).
The crawl's fingerprint counts the login's name (`Fingerprint`). A crawl with a login and a fetcher is refused in the
compile (`fetch.credentials`), since a fetcher may make requests of its own that dc cannot give a credential.

How a user writes and runs a crawl is in [crawling](../user/crawling.md), and its words in
[crawl](../language/crawl.md).

Tests: `CrawlRunTest`, `CrawlLinksTest`, `CrawlRecrawlTest`, `CrawlDryRunTest`, `crawl/FrontierTest`
(`theBatchesAreTheSameWhateverTheTimingOfTheCommits`), `crawl/CrawlRecordsTest`, `crawl/EarlierCrawlTest`,
`crawl/CanonicalUrlTest`, `crawl/RobotsTxtTest`, `crawl/SitemapReaderTest`, `crawl/HtmlLinksTest`,
`SiteCrawlGoldenRunTest` (1, 4 and 16 threads, resumed at five places), the 200 made-up crawls of
`GeneratedCasesTest`, each held to `CrawlOracle`, and in data-collector-integration-tests (`engine`) `CrawlFetcherTest`
and `JourneyCrawlTest` (a crawl a journey logs in for).

## Journeys

A journey is the start of its specification, and `JourneyRun` runs it. `JourneyRun.of`, in `ModelEngine.parts`,
refuses the run before anything is sent: each URL the browser opens or waits for, filled in, must have an origin in
`data.collector.journey.allowed-origins` (`journey.origin-not-allowed`), and a journey that gives a login its session
or types a secret needs `data.collector.content.rawdata.encryption.keys` (`journey.not-encrypted`).

The fetcher opens a `Session`. Every step runs on one thread of the journey's own under dc's deadline: the opening
under twice the attempt time (`data.collector.http.request-timeout`), a `wait for` under its bound and the
attempt time, the others under the attempt time. A step past its deadline is interrupted and fails the run
(`journey.timeout`). A `type` reads its secret into guarded memory on that thread (`CredentialStore.typing`, a
`TypedSecret`), and it is wiped when the step ends. The page the browser ends on is the journey's response; the steps
on the page run on it as a request function's do (`Functions`). The cookies of each `auth x from journey` go to that
login (`Logins.journeyEnded`, `LoginCookies.held`); a login left with none fails the run (`journey.no-session`). The
session is closed once the page and the cookies are read, or when the journey fails. A login from a journey is never
run again: when its session ends, the request fails with `login.expired`, and so does the run.

A dry run refuses a journey. How an operator runs one is in [logins](../user/logins.md), and its words in
[journey](../language/journey.md).

**A journey by requests** (`ByRequests`) runs as `ApiJourneyRun`, also made in `ModelEngine.parts`, with the `Accept`
of each request (`AcceptDefaults`: its `next` lines, its wait and its `accept` lines, and for the last request the
steps it hands over to). It runs on the run's thread, the requests one at a time in order, each made a model `Request`
of the journey's id (`JourneyRequest.asRequest`) and sent by `RequestSender.sendForJourney` as a request function's
is: the source's headers and signer to the source's origin, the login it names, the host's gate and budget, the
address guard, the redirects one hop at a time, the decoding and the most of a body. Its variables are the
specification's parameters and the `next` values of the requests before it (`QueryRunner.next` on its answer). A
request with a `wait for` is sent again, sleeping its `every` between looks, until its answer's two values compare as
the sign says (`Stops.compare`, as a feed's `stop when`); when the next look would start past `up to`, the run fails
with `journey.timeout`. Each look is a request of its own, so each passes the limiter. The answer to the last request
is the journey's response, and `StartRun.values()` gives `Functions` the journey's values, which the steps on the
answer see beside the parameters. Nothing of the browser applies, and the journey writes nothing to the stream.

Its records go to the page topic through the run's `StreamWriter.writeRecord`, of the kind `journey`
(`RecordPosition.JOURNEY`) under the key `MarkValues.key("journey", id)`, in layout 1: one after each request's answer
is read and before the next is sent (`step`, `journeyValues`, `values`, `from`); the last request's is the hand-over
(`handedOver`), with its answer beside it under the content key `answer`, written with a `FetchInfo` of no header sent
and of the answer's headers only `etag`, `last-modified` and `content-encoding`, and the URLs a log shows
(`answered`: `shownUrl`, `shownFinalUrl`); `Functions` calls `StartRun.ended()` once the steps are done, and the journey
writes `ended`, unless the task's limit was reached. `PageTopic.summary` keeps, for a `journey` record with a document,
where that record is (`recordAt`, as `passAt` says a place), and `TopicState.document` reads the document back from
there with its message's manifest (`TopicState.Kept`). A run reads the key's summary (`TopicState.summary`): with the
same `values` and not `ended`, it goes on after the last `step`, or, `handedOver`, sends nothing and gives the kept
answer, its `FetchInfo` and response rebuilt from the manifest (the stored URLs, status, type, duration and
validators); else it starts a new pass. A `restart when status` adds its statuses to the `accept` of the first request
a resumed run sends (`Functions.restarting`, which a feed's restart shares); such an answer writes a record of `from`
`restart` and `step` -1 and sends the requests again from the first, which takes no restart status. In a run that
goes on after the hand-over, `StartRun.afterHandOver()` gives those statuses to `Functions`, whose first request of
the steps (a request function's, a feed's page or its start) takes them once; such an answer throws
`JourneyRestarted`, which `Functions.journey` finds among the causes of the steps' failure, calls
`StartRun.restart(sender, status)` (the same record, the requests from the first) and runs the steps again on the new
hand-over.

Tests: `journey/JourneyChecksTest`; `ApiJourneyTest` (a journey by requests against the scripted source);
`ApiJourneyResumeTest` (a stop at each request and after the hand-over, a new pass, other values, a restart, a job
that expired after the hand-over, the kept answer's manifest, no secret or URL at another origin kept whole);
`JourneyRunTest` in data-collector-integration-tests (`engine`), against `ScriptedChromium` from the browser plug-in's
test jar;
`ChromiumTest` in data-collector-fetcher-browser, behind Squid.

## A connector's walk

A connector's function is the one function of its specification, and its run is `WalkLoop`, made in
`ModelEngine.parts` with the provider and the codes of its words; `Functions` runs it as the start, as it runs a
crawl. The walk (`ConnectorProvider.walk`) runs on the run's thread, and `WalkLoop` is its `WalkContext`
([a connector's run](plugins.md#a-connectors-run)).

**A request** of the walk is what the walk asks with `send(ask)`, or with `download(ask)` for a body that goes to a
temporary file (at most `data.collector.http.max-stream-bytes`) and not to memory. `WalkLoop` makes a model `Request`
for each ask. Its URL and each header's value are names the request fills (`${url}`, `${h0}`, ...), so no value the
walk gives is read as a template, a setting or a call. The run remembers each text that `fill` gave from a value that
reads a setting or makes a call. A URL that holds such a text is split into pieces (`${url0}${url1}...`), the text a
piece of its own. Such a piece, a header value that holds such a text, and that header are masked as a request
function's are (`Prepared.shown` in a log or a message, the manifest's headers), and no redirect carries that header to
another origin. The URL the stream keeps is the one the source was asked, as for a request function. A `HEAD` is sent
as a `get` that asks for the headers alone, and a `POST` takes the body and the content type its ask gives.

`RequestSender.sendForConnector` sends it as any request of `api` is sent: the source's headers and signer, the host's
gate and budget, the address guard, the redirects one hop at a time and the most of a body. The login is the block's
(the `auth` line), or the one the ask names (`Ask.withLogin`, one of `Connector.logins()`; another is refused,
`connector.login`). The login decides where the ask may go (`RequestSender.connectorMayGo`, `connector.origin`). An ask
written as a path (`/...`) goes after the source's URL, with no login or with the block's. With the block's login, an
absolute URL goes to the source's origin or one the login lists with `for`. Another login goes only to the origins it
lists, never to the source's (`Origins.ofItsOwnOnly`). The answers the walk gets are every `2xx`, the `304` and every
`4xx` but `429`, and but `401` when the ask has a login. So a busy or failing source is dc's to wait for, and a `401`
renews the ask's login alone and sends the ask again. The most of a body is `data.collector.http.max-body-bytes`, and
never more than the content store takes in one message less 64 KiB.

**The records** of a walk are under one key, the hash of `walk` and the function's id, in layout 1:

| Kind | When | Its content |
|---|---|---|
| `pass` | before the first entry of a new pass | its mark: `connector` (the function's id), `feature` (the connector), `pass` (its number) and `from`, `start` or `end` (after a pass that ended) |
| `walk` | at each commit, after the batch's entries | `walk`: the parts the commit changed (a removed part `null`) and the hashes of the batch's positions; its mark names the parts the source started over in the batch (`restarts`) |
| `checkpoint` | every `data.collector.walk.checkpoint-records` walk records (256), when the commits since the last wrote as many bytes as the whole state (and 1 MiB at least), and at the end of each pass | `checkpoint`: every part, over as many records as `data.collector.walk.checkpoint-bytes` (1 MiB) needs |
| `end` | after the last entry of a pass | its mark |

Every record falls between two batches, so the entries after the last record are the batch that was not committed;
that is why a restart is in the next `walk` record and not a record of its own. The summary of the key, in every
record's state, holds the pass, whether it ended, the page topic's last record before the pass (`passAfter`) and,
from the first checkpoint, where the latest one starts (`PageTopic` anchors it to the page topic's last message when
its first record is written).

**A run starts** from what the page topic holds (`TopicState`): with no record it starts pass 1; with one of another
key, it fails. It reads the records from the latest checkpoint to the last (`StreamWriter.readPages`), the parts of the
checkpoint and then of each `walk` record after it, so a run reads no more than one checkpoint and the records after
it. A pass that ended starts the next pass with those parts; one that did not goes on, and reads back what the pass
wrote: the hashes of its `walk` records, from `passAfter` to the last record, under the writer's lock, and the
positions the topic holds after its last record, the batch that was not committed.

**Each position once in a pass.** The run keeps the hash of every position the walk asked for in the pass. A place at
a position the walk asked for before in this run is `StreamSlot.repeated()`: it stores nothing and is no entry of the
task's limit, so a source that gives an item twice, in one page or in two, writes it once. A place at a position an
earlier run wrote in the pass, read back at the start, is a place as it was then: it is not repeated and counts as an
entry, and the writer discards it in place of publishing it again (`TopicState.commit`). So a resumed walk asks again
for what followed such a position, such as the next parts of a document, and the topic holds the position once. A
restart (`restarted(part, code)`, with a code the connector's words declare, `connector.unknown-code` otherwise) needs
nothing more: the part listed again asks for positions the pass has, and the next `walk` record names it.

**The rules.** Each call of the walk is held to the rules of `ConnectorRefusedException`, and a call that breaks one
throws it with its `connector.*` code, which fails the run. An ask sends no header that carries a credential or that dc
or the HTTP client sets (`Authorization`, `Cookie`, `Host`, `Content-Length`, `Content-Type` and the like), and no
header the configuration masks (`connector.header`). A position is not blank and fits the store (`connector.position`).
A batch holds at most 10,000 places (`MOST_IN_BATCH`, `connector.batch`). A part's key is 1 to 200 printable ASCII
characters with no space and no `@` (`connector.part`), its state JSON of at most 64 KiB, and the changes of one commit
at most 1 MiB (`connector.state`). A walk that ends with a place not done is `connector.open-slot`, and a place, a
commit or a restart on another thread than the walk's is `connector.thread`. The places, the commits and the restarts
are of the walk's thread; its work at once (`WalkTasks`) runs in a `TaskGroup` of its own, each piece taking a place of
the run (`Places`) on its own thread, once it starts (a piece is bound to the scoped value `IN_TASK`, so work it forks
takes no second place), so work the group never starts holds none. A group the walk, or a piece of work, leaves open is
closed when it ends, the latest first, which cancels what the group still runs, and the run fails
(`connector.open-group`). The task's `limit` counts the places the walk asks for; at the limit the walk ends without the
end of its pass, which the next run goes on with. The first refusal, and the limit, are the walk's stop: every call
after it throws it again, and when the walk returns, also after it caught it, the run ends with it before a `walk`
record, a checkpoint or the end of the pass is written.

The walk's settings are `data.collector.walk.checkpoint-records` and `data.collector.walk.checkpoint-bytes`
(`WalkSettings`), and the connector reads its own keys under `data.collector.connector.<name>.`
(`WalkContext.configuration`). How an operator runs a connector, and what a walk stores as a user sees it, is in
[connectors](../user/connectors.md).

Tests: `connector/ConnectorChecksTest`; and in data-collector-integration-tests (`connector`), where the test connectors
are registered as a deployment registers its own, `ConnectorRunTest` (the stream and its records, a run stopped at every
position on one place and four, a shelf started over, checkpoints of every size, a setting in a URL and a header masked,
the rules, a stop the walk catches, a group left open, with `catalog 1` and the probe of `ProbeConnector`),
`ConnectorLoginsTest` (a second login in a login slot, its origins and its renewal), and the 200 made-up walks of
`GeneratedWalksTest`, each held pass by pass to `WalkOracle`. Each of their cases (`ConnectorCase`) asserts, as
`EngineCase` does, that every run gave back every place it took at a host and left its hosts.

## The dry run

`DryRun` tries one request function, one page of a feed, or one entry of a crawl against a saved response, with
nothing sent and nothing stored. It checks the model as a worker does, then calls `ModelEngine.rehearse(function,
arguments)`, which builds the run's parts with a `Rehearsal` and runs the one function under a `Page` no feed reads.
The setup's client is a `DryRunClient`, which answers the function's own request with the saved response once, and its
store a `DryRunStore`, which keeps what the items buffer by position.

The `Rehearsal` is the engine's one seam for it, `null` in a run:

- `Functions` tells it each `call`, with the request its function would send first, and does not run the function.
- `Logins` runs no login; a request with one is made with each header as `****`.
- `RequestSender` tells it each request's URL as a dry run shows it, secret names, settings and calls masked, and the
  headers dc would add. It calls no signer and no fetcher. A saved redirect is told by its origin and not followed.
- `ModelEngine` gives it the host rules as filled in (`Rehearsal.hostRules`), or why they could not be had, and
  makes no `RunLimits`.

A dry run refuses (`DryRunRefusedException`) a function the specification does not have, an argument missing for a
parameter of the function or one it does not take, a parameter of the specification whose value cannot be had, a feed
whose start is a request without its paging value as an argument, a function with a `process` step, a saved status
its `retry while` would send again, host rules that cannot be filled in, a journey and a connector. A crawl takes only
the arguments `url` (a text) and `depth` (a whole number from 0); without them it tries its own URL at depth 0, and it
reads no `robots.txt` (`CrawlLoop.rehearse`). The endpoint is in [the REST API](../user/rest-api.md).

Tests: `DryRunTest`, the Brreg collector's `EnheterDryRunTest` and `DownloadDryRunTest`, `CrawlDryRunTest`,
`RedirectsTest.thatADryRunTellsASavedRedirect`, `DefaultHeadersTest.thatADryRunTellsWhatARunWouldAdd`.

## Rules to keep

- **One writer of the stream.** Only `StreamWriter` calls a writing method of the content store.
- **A record before the next page's entries.** The entries of a page read ahead wait behind the record slot of the
  page before it; a crawl's batch waits behind the commit record of the batch before it; a listing's entries come
  after its `pass` and before its `end`.
- **Structured concurrency in one class.** `StructuredTaskScope` is named only in `TaskGroup`, by its full name, each
  use with `@SuppressWarnings("preview")`. Long work in main code runs on `OwnThread`, never on the common pool.
- **Nothing outlives the run.** Every task is in a group under the run's, and every wait ends on its interrupt.
- **A place at a gate for every attempt, and never across a wait.** A gate's place is held for one attempt's send and
  answer, never across a login, a back-off, a pause or another wait. The `EngineCase` runs assert that every place is
  given back and every host left.
- **No store call under a lock.** The registry reads and writes the store outside its monitor and the gates' locks.
- **The controller has no clock and no thread.** Time is a value it is given, so its tests run on a virtual clock.
- **The client follows no redirect.** dc follows each hop, at its own gate, through the guard, with only the
  credentials bound to the hop's origin.
- **A value is never code, and a secret is never a `String` of dc's.** Values go through `Values`; a text that may
  hold a secret is made in a `WipedText`.
- **Every query is in the table.** A query the compile does not put in `CompiledQueries` fails the golden runs.
- **The order of a stream never depends on threads or timing.** An engine test holds on one processor and on many
  ([build](build.md)).

## Tests

All in `data-collector-core/src/test/java/io/descoped/dc/core` unless named otherwise. An engine test is written
against the text of a specification and what a caller sees, through `EngineCase` (the test kit's `SpecificationCase`
with what only dc's tests ask of the engine) and a scripted source of the case's own. The test kit is in
[the test kit](testkit.md).

| Test | What it holds |
|---|---|
| `executor/SpecificationCheckTest`, `compile/*Test` | The steps of the compile, their order and their codes. |
| `CoreBoundTest` | The split of core by feature. |
| `*GoldenRunTest` (`SiteCrawlGoldenRunTest` and the others of core, each collector's in `collectors/<name>`, such as brreg's `EnheterGoldenRunTest`) | What every example specification collects, against the golden files in `src/test/resources/golden` of its module. |
| `GeneratedCasesTest` | 400 made-up specifications, 200 made-up crawls and 200 made-up listings (a tenth of them in the fast tier), each kept to the stream's guarantees, resumed after its fault. |
| `DurableStreamTest`, `ResumePageOrderTest`, `PageMarkPinsTest`, `CommittedPositionsPinsTest`, `ListingResumeTest` | Page marks, listings, resume and the committed positions. |
| `CarryTest`, `RestartTest` | A feed's carried values and its restart line. |
| `ApiJourneyTest`, `ApiJourneyResumeTest`; `JourneyRunTest`, `JourneyCrawlTest` (integration tests) | Journeys by requests and in a browser. |
| `connector/ConnectorChecksTest`; `ConnectorRunTest`, `ConnectorLoginsTest`, `GeneratedWalksTest` (integration tests) | A connector's checks and its walk. |
| `StopPinsTest`, `engine/TaskGroupTest`, `ConcurrencyPinsTest` | The stop, the groups, the places and the read-ahead. |
| `RedirectsTest`, `AddressGuardRunTest`, `http/AddressGuardTest` | Redirects and the address guard. |
| `limits/*Test`, `HostLimiterTest`, `PolitenessTest` | The host limiter. |
| `LoginTest`, `OAuthClientTest`, `OAuthBoundTest` | Logins. |
| `Crawl*Test`, `crawl/*Test` | The crawl. |
| `DryRunTest`; the Brreg collector's `EnheterDryRunTest`, `DownloadDryRunTest` | The dry run. |
| `SecretsWipedTest`, `SecretOriginsTest`, `UrlSecretsTest` | Where secrets go and that they are wiped. |
| `*PinsTest` | The behaviours the engine keeps, among them the odd ones listed in [architecture](architecture.md). |

How to run one test class is in [build](build.md#what-a-build-does), and how to run a new engine test with few
processors in [build](build.md#few-processors).
