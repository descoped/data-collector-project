# The SDK

dc is an SDK as well as a server: a core that runs specifications, and plug-ins that give it what a deployment or a
domain needs. A plug-in is a module of its own that implements a service interface of the **plug-in API**
(`data-collector-api`, module `io.descoped.dc.api`) and needs nothing else of dc.

## The artifacts

| Artifact | For | Stability |
|---|---|---|
| `data-collector-bom` | one version for all of them | - |
| `data-collector-api`, the plug-in API | every plug-in | the stable packages below: semver from the first SDK release |
| `data-collector-testutils` | every plug-in's tests: the contracts a plug-in passes (`ContentStoreContract`), the test server and the simulated sources | semver for the contracts; the rest may change |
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
- A content store extends `BufferingContentStore`, and its tests extend `ContentStoreContract`
  (`io.descoped.dc.test.content`) and pass: every store behaves the same from the caller's view.
- A plug-in is put on the module path of the worker or the server; the server image ships `rawdata` and `css`.

See [Writing a content store connector](developer-guide.md#writing-a-content-store-connector) for a worked example,
and [Fetchers](developer-guide.md#fetchers) for the fetcher interface.
