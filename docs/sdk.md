# The SDK

dc is an SDK as well as a server: a core that runs specifications, and plug-ins that give it what a deployment or a
domain needs. A plug-in is a module of its own that implements a service interface of the **plug-in API**
(`data-collector-api`, module `io.descoped.dc.api`) and needs nothing else of dc.

## The artifacts

| Artifact | For | Stability |
|---|---|---|
| `data-collector-bom` | one version for all of them | - |
| `data-collector-api`, the plug-in API | every plug-in | the stable packages below: semver from the first SDK release |
| `data-collector-testutils` | every plug-in's tests: the contracts a plug-in passes ([The contracts of the plug-ins](#the-contracts-of-the-plug-ins)), the test server and the simulated sources | semver for the contracts; the rest may change |
| `data-collector-dsl`, `data-collector-dsl-model` | tools that read or print the text of a specification (editors, linters, generators) | what they accept follows the language's features and their versions ([language](language/README.md)); their Java API semver |
| `data-collector-core` | embedding dc in an application: `SpecificationReader` (dsl-model) reads a text, `SpecificationCheck` checks it, `Worker.newBuilder()` runs it with a content store, `DryRun` tries one page | not stable yet: its exported surface for embedding is cut to a small one in a later step |
| `data-collector-server-base`, `data-collector-server` | the server | not stable in 4.x |

Every module is built and released with one version, so a plug-in is built for one version of dc.

## The plug-in API

Each package of `io.descoped.dc.api` says in its Javadoc whether it is stable. A **stable** package is part of the
plug-in API: from the first SDK release, a minor version only adds to it, and a removal or a change needs a major.
No type of another library is in a signature of a stable package, and no annotation of one is on what a plug-in sees:
a plug-in takes and gives `java.*` types (bytes, strings, lists and maps of plain values) and dc's own records and
interfaces. The API module requires Jackson's databind and SLF4J for its own code, never transitively, so a plug-in
brings the libraries it uses itself.

| Package | Stable | What it holds |
|---|---|---|
| `io.descoped.dc.api` | yes | the processors of `process` steps: `Processor`, its one method on plain values (`Processor.Input`), and `ProcessorProvider`, the service that gives them by name |
| `io.descoped.dc.api.function` | yes | the functions a deployment gives specifications (`name.function(...)`): `FunctionProvider`, `ProvidedFunction`, `ValueFunction` |
| `io.descoped.dc.api.signing` | yes | the signers of requests (`signed by name.signer(...)`): `SignerProvider`, `ProvidedSigner`, `RequestSigner`, `SignedRequest`, `SigningKey` |
| `io.descoped.dc.api.fetch` | yes | the fetchers (`fetch with name(...)`): `FetcherProvider`, `Fetcher`, `FetchRequest`, `Fetched`, `FetcherOption`, `FetcherContext`, and `FetchInfo`, what a fetch gave, which a content store is given with each content |
| `io.descoped.dc.api.query` | yes | the query languages, found by name: `QueryLanguage`, `CompiledQuery`, `QueryBinding`, `QuerySyntaxException`, `QueryException` |
| `io.descoped.dc.api.content` | yes | the content stores (`content.stream.connector`): `ContentStoreInitializer`, `ContentStore`, `ContentStream` and its producers, consumers and buffers, `BufferingContentStore`, what every store does the same way, `MetadataContent`, the limits and the topic names |
| `io.descoped.dc.api.limits` | yes | the stores of host state (`data.collector.limits.store`): `HostStateStoreInitializer`, `HostStateStore` and the values it keeps |
| `io.descoped.dc.api.observer` | yes | the engine observers: `EngineObserver` and the events it is told |
| `io.descoped.dc.api.health` | yes | the health resources a plug-in shows: `HealthResource` and its annotations |
| `io.descoped.dc.api.ids` | yes | the ids of messages: `TimeOrderedIds`, UUIDv7 and their order |
| `io.descoped.dc.api.error` | yes | `ExecutionException`, the failure of a run |
| `io.descoped.dc.api.model` | yes | the model of a specification as an author writes it, which a plug-in reads: records in sealed families |
| `io.descoped.dc.api.plan` | no | the checks of a model and their diagnostics (`ModelChecks`, `Diagnostic`, `StepAddress`, `Origin`), exported for tools; it may change in a minor |

A provider is chosen by its name: each initializer has a `name()`, and `ContentStoreInitializer.open(name,
configuration)` and `HostStateStoreInitializer.open(name, configuration)` create the store of the provider of that
name, after checking that the configuration has every key the provider requires (`configurationKeys()`). The API
module declares `uses` for each service it loads, so a provider module on the module path is found without being
required. dc makes every installed provider to read its name, so a provider's constructor and `name()` are cheap and do
no I/O, and the work is done in `initialize`: a provider whose constructor or `name()` fails stops the choice of any
provider (fail closed), with an error that names its class.

## What is the SDK's and what is a plug-in

The SDK and its core hold what every collection needs, and only that: the language's core and its generic features,
the engine and the stream, the host limiter, logins and the standards (OAuth 2, OIDC, FAPI 2.0; HTTP,
`robots.txt`, sitemaps), the `http` fetcher, the query languages of the web (`jq`, `xpath`, `regex`), the content
stores, the plug-in interfaces and their contracts.

A domain-specific feature is a plug-in on those interfaces, in a module of its own: a browser engine, a vault, a
vendor's or a bank's signer or protocol, an agency's function provider, a customer's fetcher. It depends on the plug-in
API alone (and on `data-collector-testutils` in its tests), never on core, and it names no word of the core.

The direction is one way: core never depends on a plug-in, never names one, and knows no domain. When it is unclear
where a thing goes: if a second, unrelated source would use it as it is, it is the SDK's; if it exists for one
vendor, product or domain, it is a plug-in.

The plug-ins of this repository hold to it: `data-collector-query-css` (the query language `css`, on jsoup), the
content stores `data-collector-connector-content-stream-discarding` and `-rawdata`, and the store of host state
`data-collector-limits-postgres` each require `io.descoped.dc.api` and their own libraries, nothing of core.

The build holds the boundary: `SdkBoundaryTest` (in `data-collector-samples/enhetsregisteret-worker`, which is built
last and has every module of the reactor on its class path) reads the module descriptor, the classes and the resources
of each built module, and fails when

- a plug-in (every module of dc but `io.descoped.dc.api`, `.dsl`, `.dsl.model`, `.core`, `.application` and
  `.server`, so a new module is a plug-in unless it is named there) requires a module of dc other than
  `io.descoped.dc.api`;
- the plug-in API, the language (`io.descoped.dc.dsl`, `io.descoped.dc.dsl.model`) or core requires a plug-in, or a
  class or resource of theirs names a plug-in's module or package;
- a class or resource of the plug-in API, the language or core holds the name of a closed source of the samples (an
  agency or a vendor, a short list in the test); their tests may;
- a module of the repository with a `module-info.java` is not on its class path, so none is left unread.

## Building a plug-in

A plug-in is a named module that requires the plug-in API and provides its service:

```java
module com.example.dc.css {
    requires io.descoped.dc.api;
    requires org.jsoup;

    provides io.descoped.dc.api.query.QueryLanguage with com.example.dc.css.CssLanguage;
}
```

Its POM depends on `data-collector-api` (with the version of the BOM), on its own libraries, and, in test scope, on
`data-collector-testutils`. The service is registered both ways: with `provides` in `module-info.java` for the module
path, and in `src/main/resources/META-INF/services/<the interface's name>` for the class path. Its class is public,
with a public constructor without parameters that is cheap and does no I/O; it does not need to be exported.

Then:

- A query language, a provider of functions or signers, and a fetcher are features of the language: each gives its
  name, its version and the meaning of what it adds, which the server serves as the feature's JSON document
  (`GET /language/<name>/<version>`), and a specification names it on its `uses` line.
- A content store extends `BufferingContentStore`.
- Its tests extend the contract of its kind and pass ([The contracts of the plug-ins](#the-contracts-of-the-plug-ins)):
  every plug-in of a kind behaves the same from the caller's view.
- A plug-in is put on the module path of the worker or the server; the server image ships `rawdata` and `css`.

See [Writing a content store connector](developer-guide.md#writing-a-content-store-connector) for a worked example,
and [Fetchers](developer-guide.md#fetchers) for the fetcher interface.

## The contracts of the plug-ins

Each kind of plug-in has a contract in `data-collector-testutils` (package `io.descoped.dc.test.contract`): an abstract
JUnit class whose tests hold what dc relies on of every plug-in of that kind, from the caller's side, and nothing a
plug-in may decide for itself. A plug-in's test class extends its kind's contract, gives the plug-in and what the
contract asks of it (a sample document, a call, the options of a request), and passes. A plug-in that cannot do what a
test asks (a fetcher that never gives a file, a language that cannot fail at run time) says so through the contract's
own hook, and the test then holds what follows from it; no test is skipped. Every contract that reads for a secret
reads a failure's message and its causes', and the plug-in's log at every level (`CapturedLog.open(loggers...)`): the
loggers of the contract's hook `loggers()`, the plug-in's package by default, to which a plug-in adds those of the
libraries it works with (the test of `http` adds the client's, `io.descoped.dc.core.http`, and its body handlers',
`io.descoped.dc.core.document`).

| Kind | Contract | The plug-in's test gives | What the contract holds |
|---|---|---|---|
| fetcher (`FetcherProvider`) | `FetcherContract` | the provider; the options that make its fetcher answer as each test asks (`Ask`: a page, a body in a file, an answer slower than the timeout, a failure, a redirect), or none when it cannot; whether it sends requests to the URL's origin | `open` and `close` once a run, and closing one run's fetcher leaves another run's at work; a body as bytes or a file, the file its owner's alone and still there after `close` until dc deletes it; an attempt slower than the timeout ends soon after dc interrupts it; an interrupt answered (an `InterruptedException`, or the thread's interrupt kept); no redirect followed: a redirect is given as the answer, its status and `Location`, and nothing is sent to where it leads (dc follows it, with the same fetcher, under its host limiter, the origins of the credentials and its address guard); the request's headers only to its origin; a secret header never in a log line, a failure's message, the details or the text of what is fetched; what is fetched, with a status or without, has what dc and the manifest's `FetchInfo` read. The contract fetches from a site of its own (`ContractSite`: two origins on this machine and a folder) |
| query language (`QueryLanguage`) | `QueryLanguageContract` | the language; a document that holds a secret; a value query, a split query (or none), a text that is not a query with the place of its problem, and, where the language has them, a query that fails at run time, bytes that are not a document and a query with a binding | its name, version, meaning and what it gives, the same each time, and what it says of itself holds for its queries; compiled once and run many; no state between runs (two documents, two values of a binding); the same compiled query safe on many threads; a syntax error a `QuerySyntaxException` with its range; a failure at run time, and bytes that are not a document (the test's own, a document cut inside a string, and a bare word, each holding a secret), a `QueryException` that shows nothing of the document in its message, its causes' or a line the language logs at any level (a parser's message may show a token of the document, so a parser's exception is never the cause), and a query that splits nothing, asked to split, an `UnsupportedOperationException` |
| functions (`FunctionProvider`) | `FunctionProviderContract` | the provider; a call of each function, with a secret in its text arguments, and whether the call fails; whether a function gives the same for the same values | names and arity known before a run, the same each time, no `key` argument; the arguments as given, each of its type, in a list it cannot change; a value it is given, and what it gives, never in a log line or a failure's message; safe on many threads |
| signers (`SignerProvider`) | `SignerProviderContract` | the provider; the arguments of each signer, with a secret in its text arguments and the contract's key for each `key` argument | names, arguments and headers known before a run, each header a token of HTTP once; a signature adds only the headers the signer names, each with a value, and leaves the request and the arguments as they were; a `SigningKey` is used to sign and its text and private key (PKCS#8 in Base64, and the scalar `d` as JOSE writes it, 32 bytes, in hex and Base64url) are never in a header, a log line or a message; the arguments and the headers never in a log line or a message; safe on many threads |
| engine observer (`EngineObserver`) | `EngineObserverContract` | the observer, made for a worker | no exception for every event of a run in the engine's order, of a run that completed, failed, was cancelled or never started; events it did not expect (a worker it never heard start, another worker, what the engine leaves empty); events from many threads at once; an observation, never `null`, for each request and write; it does not block. The engine's side, that an observer that throws changes nothing of a run, is core's `ThrowingObserverTest` |
| content store (`ContentStoreInitializer`) | `ContentStoreContract` | how a store is made with given limits; whether it keeps the content, whether its last positions outlive it, whether it encrypts | what every content store does from the caller's view ([Content store connectors](architecture.md#content-store-connectors)) |
| store of host state (`HostStateStoreInitializer`) | `HostStateStoreContract` | how a store is made; how a form is put in it as it is; whether it keeps what it holds after it is closed; a second store on the same storage, where there is one | what every store of host state does, its leases included ([Host limits](architecture.md#the-engine)) |

The plug-ins of this repository pass their contracts: the fetchers `http` (core's own, which is no provider: its test
calls the worker's `Client` as the engine does), `FilesFetcher` and `ScriptedFetcher`; the query languages `jq`,
`xpath`, `regex` and `css`; the sample providers of functions and signers of the enhetsregisteret sample; the engine
observers of core (`PrometheusEngineObserver`, `HealthWorkerMonitor`, and `EngineObservers`, all of them as one); and
every content store and store of host state.

A processor (`ProcessorProvider`) has no contract yet: no provider of processors exists outside the tests, and the
`process` step calls a processor through its one method on plain values, `process(Processor.Input)`.
