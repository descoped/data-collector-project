---
title: "The SDK"
description: "The plug-in API, the embedding API, the test kit and the contracts, and how to build on them."
order: 1
section: Extend
---

# The SDK

This document describes the SDK of Data Collector (dc): the modules a [plug-in](../glossary.md#plug-in) is built
on, the API an application uses to run dc without the server, how to depend on them, which packages are stable, the
boundary the build holds between dc and its plug-ins, and what a plug-in must know when the server loads it. It is
for developers who build a plug-in or embed dc in an application.

## What the SDK is

dc is a server, and it is also a set of libraries that other code builds on. The SDK is the part of those libraries
that is meant to be built on, and it has three parts.

- **The plug-in API**, the module `data-collector-api` (`io.descoped.dc.api`). It holds the service interfaces a
  plug-in implements and the plain values they take and give. A plug-in requires this module and nothing else of dc.
- **The embedding API**, two packages of `data-collector-core` (`io.descoped.dc.core`). An application uses them to
  check and run a specification in its own JVM, without the server, with the language's modules
  (`data-collector-dsl`, `data-collector-dsl-model`) to read and print its text.
- **The test kit**, the modules `data-collector-testkit` and `data-collector-testkit-base`. A test runs the text of a
  specification against a source the test answers for, and asserts on what a caller of dc can see. The kit holds the
  contracts, abstract JUnit classes (`io.descoped.dc.testkit.contract` in the base, `io.descoped.dc.testkit.connector`
  for a connector, `io.descoped.dc.testkit.draft` for a reader of API documents), one for each kind of plug-in: the
  tests of a plug-in extend the contract of its kind and pass. It also writes and checks the documents of a plug-in's
  feature (`FeatureDocuments`), loads a plug-in as the server loads it (`PluginCheck`) and holds what the plug-in
  takes of dc (`PluginBoundary`). The base is the part that runs no specification, so it does not depend on dc's
  engine: the plug-ins that dc's own engine tests use (`css`, `rawdata`, `discarding`) test with it alone, and the
  rest of the kit builds on it. A plug-in's tests need the plug-in API, the test kit and their own code, nothing else
  of dc; the tests of this repository's plug-ins may also use its simulators of closed sources (`simulators/`, not
  published).

The kinds of plug-in and how to write each are in [Plug-ins](plugins.md). The embedding API in use is in
[Embedding dc](embedding.md), the test kit in [The test kit](testkit.md).

The figure shows which module depends on which. An arrow points from a module to a module it requires, with the
label `transitive` where a module that requires it reads that module too; a dashed arrow is a test dependency.

```mermaid
flowchart BT
    plugin["a plug-in"] --> api["data-collector-api<br/>the plug-in API"]
    core["data-collector-core<br/>the engine and the embedding API"] -->|transitive| api
    model["data-collector-dsl-model<br/>text to model"] -->|transitive| api
    model -->|transitive| dsl["data-collector-dsl<br/>the language"]
    core -->|transitive| dsl
    core --> model
    app["an application"] --> core
    app --> model
    testkit["data-collector-testkit"] --> core
    testkit --> dsl
    testkit --> model
    testkit -->|transitive| base["data-collector-testkit-base<br/>the contracts, the documents"]
    base --> dsl
    base --> model
    simulators["data-collector-simulator-*<br/>closed sources, simulated"] -->|transitive| base
    plugintest["a plug-in's tests"] -.-> base
    plugintest -.-> testkit
    plugintest -.-> simulators
```

## The artifacts

Every artifact of the SDK has the group `io.descoped.dc`. Every module of the reactor is built and released with one
version, so a plug-in or an application is built against one version of dc, and all the artifacts it uses have that
version.

The SDK's released versions are on <https://maven.descoped.io/releases/>, Descoped's repository of releases, and its
SNAPSHOTs, from CI, on <https://maven.descoped.io/> ([The build](build.md#snapshots)). A build reads each as a
repository of its own ([Depending on the SDK](#depending-on-the-sdk)). They are not on Maven Central. The SDK is the BOM
and the dc artifacts it manages: `data-collector-api`, `data-collector-dsl`, `data-collector-dsl-model`,
`data-collector-core`, `data-collector-content-store-rawdata` (the content store the test kit runs a case with),
`data-collector-testkit` and `data-collector-testkit-base`, with the parent POM `data-collector-project` that their POMs
name. The BOM also pins safe-buffers, which is not part of the SDK. The server and the plug-ins it ships (every plug-in
of `plugins/`) are in the image, `descoped/data-collector` on Docker Hub
([Running dc](../user/operations.md#the-image)). How a release is made is in [Releasing](../releasing.md).

| Artifact | For | What is stable in it |
|---|---|---|
| `data-collector-bom` | one version for every artifact of the SDK | not applicable |
| `data-collector-api` | every plug-in | every package it exports to all modules ([The plug-in API](#the-plug-in-api)) |
| `data-collector-core` | an application that embeds dc | the packages `io.descoped.dc.core.executor` and `io.descoped.dc.core.certificate` ([The embedding API](#the-embedding-api)); nothing else |
| `data-collector-dsl-model` | an application or a tool that reads the text of a specification into its model, prints a model as text, or drafts a specification from the outline of an API document (`io.descoped.dc.dsl.model.draft`) | see the note below the table |
| `data-collector-dsl` | a tool that parses or formats the text of a specification without dc's model | see the note below the table |
| `data-collector-testkit` | the tests of a specification, of a plug-in a specification uses, of a connector and of a reader of API documents | the packages `io.descoped.dc.testkit` (`SpecificationCase`, `Run`, `Ending` with `RunStatus`, `BuiltWorker`, `TriedPage`, `Message`, `StreamGuarantees`, `SpecificationTexts`; no type of core in a signature), `io.descoped.dc.testkit.connector` (`ConnectorGrammarContract`, `ConnectorContract`) and `io.descoped.dc.testkit.draft` (`ApiDocumentReaderContract`, `Drafts`), held by `TestKitApiTest` |
| `data-collector-testkit-base` | the tests of a plug-in: the simulated sources and their host, the contracts, the documents of its feature, its boundary and its load as the server loads it, test keys, golden files, the captured log and the heap canary | the packages `io.descoped.dc.testkit.simulator`, `.contract`, `.language`, `.plugin`, `.key`, `.golden`, `.stream`, `.content`, `.log` and `.heap`, held by `TestKitBaseApiTest` |
| `data-collector-content-store-rawdata` | the content store `rawdata`, which the test kit runs a case with and an application may write with | it exports nothing and is found as a provider; its provider name and configuration keys ([Configuration](../user/configuration.md)) |
| `data-collector-content-store-discarding` | the content store `discarding`, the default of a `Worker` built without a content store setting; published, but not managed by the BOM | it exports nothing; it is found as a provider |
| `data-collector-query-css`, `data-collector-fetcher-browser`, `data-collector-limits-postgres`, `data-collector-connector-sharepoint`, `data-collector-apidoc-odata`, `data-collector-apidoc-openapi` | the query language `css`, the fetcher `browser`, the store of host state `postgres`, the connector `sharepoint` and the OData and OpenAPI readers of API documents (`odata`, `openapi`); published, but not managed by the BOM (all are in the image) | they export nothing; they are found as providers |
| `data-collector-server` | the server, which runs from the image; its jar is published with the others | no part of the SDK |

The text a reader of `data-collector-dsl-model` or the parser of `data-collector-dsl` accepts follows the features of
the language and their versions ([The specification language](../language/README.md)).

Not finished: the Java packages of `data-collector-dsl` and `data-collector-dsl-model` do not yet say in their
Javadoc whether they are stable, and no test holds their signatures as `PluginApiTest` and `EmbeddingApiTest` hold
those of the plug-in API and the embedding API. The packages of the test kit say in their Javadoc that they are
stable, as the table says, but for `io.descoped.dc.testkit.draft`, whose Javadoc does not say it yet;
`TestKitApiTest` and `TestKitBaseApiTest` hold what they give.

## Depending on the SDK

A project that builds on dc imports the BOM and then names each artifact without a version. Every module but the
integration tests, the coverage, the collectors and the simulators is published to Descoped's Maven repositories,
which anyone can read without credentials:

- **Releases**, `X.Y.Z`, at <https://maven.descoped.io/releases/>, published by the release
  ([Releasing](../releasing.md)). A version there never changes.
- **SNAPSHOTs** at <https://maven.descoped.io/>: `X.Y.Z-SNAPSHOT` on every push to `master`, and
  `X.Y.Z-<branch>-SNAPSHOT` on a run started by hand on another branch ([The build](build.md#snapshots)).

dc is not on Maven Central, so a project adds the repository it reads, or both. Use the ids below, never
`descoped-releases` or `descoped-snapshots`, which in CI hold the publishing tokens, so that Maven sends the
repositories no credentials that a `settings.xml` keeps for another id.

```xml
<properties>
    <!-- the version of dc to build against: a release, or a SNAPSHOT -->
    <dc.version>...</dc.version>
</properties>

<repositories>
    <repository>
        <id>descoped-releases-public</id>
        <url>https://maven.descoped.io/releases/</url>
        <snapshots>
            <enabled>false</enabled>
        </snapshots>
    </repository>
    <!-- only to build against a SNAPSHOT -->
    <repository>
        <id>descoped-snapshots-public</id>
        <url>https://maven.descoped.io/</url>
        <releases>
            <enabled>false</enabled>
        </releases>
        <snapshots>
            <enabled>true</enabled>
        </snapshots>
    </repository>
</repositories>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.descoped.dc</groupId>
            <artifactId>data-collector-bom</artifactId>
            <version>${dc.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-api</artifactId>
    </dependency>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-testkit</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

That is what a plug-in depends on. A plug-in whose tests run no specification may take `data-collector-testkit-base`
in place of the kit. An application that embeds dc depends on `data-collector-core`,
`data-collector-dsl-model` and a content store instead ([Embedding dc](embedding.md)). The BOM manages the versions of
the SDK's modules and of safe-buffers, the guarded memory dc keeps secrets in, and nothing else: a plug-in names the
versions of the libraries it brings itself.

dc is built for JDK 27 and runs only on it. Its code uses the preview features of JDK 27, so every JVM that runs dc,
a test's JVM among them, starts with `--enable-preview` ([Embedding dc](embedding.md) gives the flags).

## The plug-in API

The plug-in API is the module `io.descoped.dc.api`. Its `module-info.java` exports twenty-two packages to every
module, and the `package-info.java` of each says that it is stable. `PluginApiTest` holds that these twenty-two are
the only packages the module exports to all.

| Package | What it holds |
|---|---|
| `io.descoped.dc.api` | The processors of `process` steps: `Processor`, with its one method `process(Processor.Input)` on plain values, and `ProcessorProvider`, which registers a processor's class under the name a specification gives. |
| `io.descoped.dc.api.model` | The root of the model of a specification as an author writes it, which is split by the features of the language (the five packages below): the `Specification`, the sealed roots `Function` and `Login`, the values a text is made of (`Value` and its `Template`, `Setting`, `Secret`, `FunctionCall` and `Literal`, `FunctionArgument`, `Reference`), `Query`, the features on the `uses` line (`FeatureVersion`), and `SpecificationDump`, which prints a model with its texts. Records in sealed families standing on the JDK alone; a record's `toString` never shows text that may be a secret. |
| `io.descoped.dc.api.model.api` | The records of `api`'s words: requests and feeds (`Request`, `Feed`, `Start`, `Next`, `Stop`, `Accept`, `Retry`), what a feed carries to its next pass (`Carry`, with `CarryQuery` and `CarryStarted`) and `Restart` (`restart when status`), the steps of an answer (the sealed `Step`: `Items`, `Each`, `Call`, `StoreStep`, `ProcessStep`), queries (`LanguageQuery`, `ResponseBody`, `StreamItems`), request bodies (the sealed `RequestBody`: `Text`, `Form`, `Multipart`), the source and its limits (`Source`, `Limits`, `LimitsFor`, `Rate`, `UnitBudget`, `Cost`), the fetcher of a request (`Fetch`) and its signer (`Signer`). |
| `io.descoped.dc.api.model.crawl` | The records of `crawl`'s words: `Crawl`, `Within`, `SitemapSource` (with `SitemapUrl` and `RobotsSitemaps`) and `FollowLinks`. |
| `io.descoped.dc.api.model.journey` | The records of `journey`'s words: `Journey` and its sealed `Walk`, either `InBrowser`, with its steps in the browser (the sealed `BrowserStep`: `GoTo`, `TypeSecret`, `Click`, `SelectOption`, `WaitFor`), or `ByRequests`, a journey by requests, with its `JourneyRequest`s, each perhaps with an `AnswerWait` (`wait for`); `ByRequests` takes api's `Restart` for a later run. |
| `io.descoped.dc.api.model.connector` | The record of the function of a [connector](../language/README.md#connectors): `Connector`, the connector's name, its login and the lines a text wrote in its block, as a tree of `io.descoped.dc.api.grammar`; `logins()`, every login the block names, its `auth` line's and those of its slots of the kind `login`. |
| `io.descoped.dc.api.model.auth` | The records of `auth`'s words: the logins a specification declares (`RequestLogin` with its `LoginRequest`, `OAuthLogin` with `OAuthGrant`, `Audience`, `OAuthProfile`, `TokenBinding` and `ClientProof`, and `JourneyLogin`), which the root's `Login` permits. |
| `io.descoped.dc.api.plan` | The checks of whether the records of a model fit together: `ModelChecks`, with its codes in `ModelCheckCodes` (`check.*`, and `limits.*` for a source's limits, which `LimitChecks` checks) and `AuthCodes` (`auth.*`); `Diagnostic`; `StepAddress`, the address of a part of a model; `Origin`, the scheme, host and port of a URL; and `PlanException`, the refusal of a specification with an error. The embedding API gives these diagnostics, so the package is stable for that reason too. |
| `io.descoped.dc.api.query` | The [query languages](../glossary.md#query-language): `QueryLanguage`, found by its name, `CompiledQuery`, `QueryBinding`, `QuerySyntaxException` with its range in the text, and `QueryException`, every failure at run time, whose message never shows the document. |
| `io.descoped.dc.api.function` | The functions a deployment gives specifications (`name.function(...)` in a text): `FunctionProvider`, each function a `ProvidedFunction` with its `ValueFunction`, and `ArgumentType`. |
| `io.descoped.dc.api.connector` | The [connectors](../language/README.md#connectors), features that read one product's API in words of their own: `ConnectorProvider`, with its name, version, title, meaning, words (`grammar()`), its own check of what a text wrote (`check(Connector)`), and its run (`walk(Connector)`): a `Walk` that walks the source through a `WalkContext`, with its requests (`Ask`, sent with the block's login or with another login of the block it names, `withLogin`, `Answer`, and `Download`, a body larger than one message, in a file and given in parts), its places in the stream (`StreamSlot`), its state by part (`WalkState`, `PartChanges`), its work at once (`WalkTasks`) and its failures (`WalkFailedException`). dc sends every request and writes the stream; the walk never sees a credential, the HTTP client or the content store. |
| `io.descoped.dc.api.grammar` | A connector's words as data, and what a text wrote with them: `FeatureGrammar` with its `Block`s, `Word`s (each with the `Part`s that follow it: `Keyword`, `Sign`, `Slot` with its name, `SlotKind` and whether it is hidden, `Option`, `Choice`, `Repeat`, `Opens`; a slot of the kind `login` names a login of `auth` for what its word says), the words of dc's it takes (`Taken`, `TakenWord`) and its codes (`Code`); a text's lines as `Line`s of `Field`s (`Name`, `Text`, `Number`, `Time`, `Login`), read by the names of the slots; and a `Problem` the connector finds at one of them. Plain records of names, texts, numbers and lists: nothing that runs. |
| `io.descoped.dc.api.signing` | The signers of requests: `SignerProvider`, `ProvidedSigner`, `RequestSigner`, `SignedRequest`, and `SigningKey`, a key that signs without giving its private key. |
| `io.descoped.dc.api.fetch` | The [fetchers](../glossary.md#fetcher): `FetcherProvider`, `Fetcher`, `FetchRequest`, `Fetched`, `FetcherOption`, `FetcherContext` (with `maxBodyBytes()`, `mayReach(url)`, dc's address guard for the requests a fetcher makes of its own, and `admit(page, url, method, within)`, dc's host limiter for them: `RequestAdmission`, `AdmittedRequest`, `AdmissionRefusedException`), `FetchFailedException` and `BodyTooLargeException`, and `FetchInfo`, what a fetch gave. Also the browser session of a [journey](../glossary.md#journey): `Session`, `SessionRequest`, `SessionRedirect`, `SessionWait`, and `SecretInput`, a secret a session types, read as a `MemorySegment` off the Java heap. |
| `io.descoped.dc.api.content` | The [content stores](../glossary.md#content-store): `ContentStoreProvider`, which opens a store by its name (`open`) and a second store on the same storage (`openBeside`), `ContentStore`, `ContentStream` with its producers, consumers and buffers, `BufferingContentStore`, what every store does the same way, `MetadataContent`, and dc's limits and topic names (`ContentStoreLimits`, `ContentTopics`). |
| `io.descoped.dc.api.limits` | The [stores of host state](../glossary.md#store-of-host-state): `HostStateStoreProvider`, which opens a store by its name, `HostStateStore`, `StoredHost`, `HostStateForm`, the versioned form a store keeps a host in, and the shared budget of a host (`Budget`, with its `Lease`s, each with its `Allotment`s of the host's units), which `update` changes in one atomic step and `read` reads without changing anything. |
| `io.descoped.dc.api.draft` | The readers of API documents, with which a person drafts a specification from an API's own document ([Drafting from an API document](../user/drafts.md)): `ApiDocumentReader`, found by the first bytes of a document or by its name, `ApiDocument`, the bytes it is given (at most 64 MiB), `ApiDocumentException`, its refusal, and the outline it gives, plain records of names and short sentences: `ApiOutline`, `Resource`, `ItemShape`, the sealed `Paging`, `Changes` and `LoginOption`, and `Found`, whether the document declares a thing or a name suggests it. A reader takes no part in a run. |
| `io.descoped.dc.api.observer` | The engine observers: `EngineObserver`, whose methods all have a default, and the events it is told (`WorkerEvent`, `RunEvent`, `RequestEvent`, `FunctionEvent`, `ContentEvent`, `PositionEvent`, `HostEvent`, `LimitWindow`) and gives back (`Observation`, `RequestObservation`). |
| `io.descoped.dc.api.health` | The health resources the server's health endpoint renders, and their annotations (`HealthResource`, `HealthResourceExclude`, `HealthRenderPriority`). |
| `io.descoped.dc.api.ids` | `TimeOrderedIds`: UUIDv7 ids, as rawdata-client gives messages, and their order, `TimeOrderedIds.ORDER`. |
| `io.descoped.dc.api.error` | `RunFailedException`, the base of dc's failures of a run. |
| `io.descoped.dc.api.configuration` | `ConfigurationDuration`: a duration of dc's configuration, one ISO-8601 value such as `PT30S`, read as dc reads its own (`read`, zero or more; `positive`, above zero), its failure naming the key and never the value. A plug-in that takes a duration key of its own, such as the store of host state `postgres`, reads it with this. |

The model's packages follow the language's features, and a package takes only from the root, from
`io.descoped.dc.api.model.core` and from the features its feature builds on (`crawl` and `journey` from `api`, `auth`
from `api`, `crawl` and `journey`, `connector` from `api` and `auth`; `ModelBoundTest` holds it): the root names a
feature only in the `permits` of a sealed family, in the fields of `Specification` and in `SpecificationDump`.
`io.descoped.dc.api.model.core` holds what the records share (the checks and copies of their collections and the reading
of a template's text). It is public only so that the feature packages can use it, and is exported to no module.

The module has a package of another kind, `io.descoped.dc.api.internal`. It is exported to `io.descoped.dc.core`,
`io.descoped.dc.server` and the test kit's base (`io.descoped.dc.testkit.base`) alone, so a plug-in cannot read it,
and it is no part of the plug-in API. Its `Providers` is the one place where dc looks up the providers of a service,
those of the boot layer and the class path and those of each plug-in's module layer. Its `NamedProviders` chooses a
content store or a store of host state by name. Its `PluginLoader` loads a plug-in in a module layer of its own and
checks it, for the server and for the test kit's `PluginCheck`.

### How dc finds a provider

A provider is a public class with a public constructor without parameters, registered both ways: with `provides` in
its `module-info.java`, for the module path, and in `META-INF/services/<the interface's name>`, for the class path. It
need not be exported. The plug-in API declares `uses` for every service it loads, so a provider module on the module
path is found without being required by anything.

A content store and a store of host state are chosen by the name they give.
`ContentStoreProvider.open(name, configuration)`, `ContentStoreProvider.openBeside(name, purpose, configuration)` (a
second store on the same storage, as the server's recovery opens one) and
`HostStateStoreProvider.open(name, configuration)` make every installed provider of the kind read its name, check
that the configuration has every key the chosen one lists in `configurationKeys()`, and call its `initialize`. So a
provider's constructor and its `name()` are cheap and do no I/O. A provider whose constructor or `name()` fails stops
the choice of any provider, with an error that names its class, so the choice fails closed. Two providers that give
one name are refused too.

`openBeside` calls the chosen provider's `initializeBeside(configuration, purpose)` in place of `initialize`, and the
default of `initializeBeside` is `initialize`. A content store overrides it to keep apart what two stores on one
storage may not share, as `rawdata` does with its `local-temp-folder`. The purpose is lower-case words joined by `-`,
or `openBeside` refuses it.

A processor is the one provider dc makes a second class of. For each `process` step it makes a new instance of the
class `ProcessorProvider.processorClass()` gives, so that class is public and its package is exported or open to dc.

## The embedding API

An application that runs specifications in its own JVM uses two packages of core. `io.descoped.dc.core.executor` holds
`Worker` and its builder, `SpecificationCheck`, which checks a model before it runs, `DryRun`, which tries one page
against a saved response, `DestinationCheck`, with which the application refuses origins before anything is sent or
resolved, the observers and statuses of a worker, and the failures it throws. `io.descoped.dc.core.certificate` holds
`BusinessSSLResource` and `SecretManagerSSLResource`, the client certificate bundle a caller gives a worker. Core
`requires transitive` the plug-in API and the language (`io.descoped.dc.dsl`), so an application that requires
`io.descoped.dc.core` reads both too; it requires `io.descoped.dc.dsl.model` itself to read a text into the model.
The other packages core exports are exported to the server alone.

`EmbeddingApiTest`, a test of core, holds the exports, what core requires transitively, the list of types in the two
packages, and that their signatures have types of the JDK, the plug-in API, these two packages and the language's
`Language` only, which `SpecificationCheck.language()` returns. The records the
embedding API gives are for an application to read: a minor version may add a component to one, so an application
builds none and matches none by a record pattern. How to read a text, check it, run it and follow the run is in
[Embedding dc](embedding.md).

## What is the SDK's and what is a plug-in's

The SDK holds what every collection needs, and only that. That is the language's core and its generic features, the
engine and the stream, the host limiter, the declared logins and the standards they follow (OAuth 2, OpenID Connect,
FAPI 2.0, HTTP, `robots.txt`, sitemaps), the fetcher `http`, the query languages `jq`, `xpath` and `regex`, the run of
a connector's walk, the interfaces of the plug-ins and their contracts.

A feature that exists for one vendor, product or domain is a plug-in on those interfaces, in a module of its own. A
browser engine, a vault, a vendor's signer or protocol, an agency's functions and a customer's fetcher are such
plug-ins, and so is a connector, which reads one vendor's product. A plug-in depends on the plug-in API alone, and in
its tests on the test kit alone, with the simulators of closed sources where it needs them. It never depends on core,
nor names a class of it, not even in its tests: what a test needs of a run is reached through the kit.

The direction is one way. Core never depends on a plug-in, never names one, and knows no domain. When it is unclear
where a thing goes, ask whether a second, unrelated source would use it as it is. If it would, it is the SDK's. If it
exists for one vendor, product or domain, it is a plug-in.

The plug-ins of this repository keep to that. Each of them (`plugins/<kind>-<name>`: the two content stores,
`data-collector-query-css`, `data-collector-fetcher-browser`, `data-collector-limits-postgres`,
`data-collector-connector-sharepoint`, `data-collector-apidoc-odata` and `data-collector-apidoc-openapi`) requires
`io.descoped.dc.api` and its own libraries, and nothing of core. The language `css` is the one exception of a kind: core
knows its name, because a crawl's `follow links in css '...'` takes it, but it names no module or class of the plug-in.

## The boundary

Two tests hold the boundary, and a build that breaks it fails.

`PluginApiTest`, in `data-collector-api`, reads the module and fails when

- the module exports a package to all modules that is not one of the twenty-two stable packages, or exports
  `io.descoped.dc.api.internal` to any module but core, the server and the test kit's base;
- the module `requires transitive` any module (it requires SLF4J and Jackson's databind plainly, for its own code);
- a public or protected signature of a stable package (a supertype, field, constructor, method, exception or record
  component) has a type that is neither of a `java.*` package nor of a stable package, so no type of Jackson, SLF4J
  or the service-provider-api is in what a plug-in sees;
- an annotation on what a plug-in sees is of another library.

So a plug-in takes and gives JDK types and dc's own records and interfaces, and brings the libraries it uses itself.

`SdkBoundaryTest` runs in `data-collector-integration-tests`, which is built after every module but the coverage and
has every module of the reactor on its class path. It reads the module descriptor, the classes and the resources of
each built module. The test counts as dc's own modules `io.descoped.dc.api`, `.dsl`, `.dsl.model`, `.core`,
`.server.base`, `.server` and the test kit's two, `.testkit.base` and `.testkit`. The simulators of closed sources
(`simulators/<provider>`, the modules `io.descoped.dc.simulator.*`) are framework of the tests, and the collectors
(`collectors/<name>`) modules of tests alone; every other module of dc is a plug-in, so a module added later is a
plug-in unless the test names it. The test fails when

- a plug-in requires a module of dc other than `io.descoped.dc.api`;
- the plug-in API, the language (`io.descoped.dc.dsl`, `io.descoped.dc.dsl.model`) or core requires a plug-in, or a
  class or resource of theirs holds the name of a plug-in's module or package;
- a class or resource of the plug-in API, the language or core holds the name of an agency or vendor of the closed
  sources the collectors simulate (a short list in the test); their tests may;
- a module at the top of the repository or under `plugins/` or `simulators/` with a `module-info.java` is not on the
  test's class path, so no module is left unread;
- a plug-in has no test that calls the kit's `PluginBoundary` and `PluginCheck`, or its built tests are missing or
  older than their sources, so the test never passes on an earlier build;
- a simulator requires a module of dc other than `io.descoped.dc.testkit.base` and `io.descoped.dc.api` (it may name
  its domain), or a folder under `simulators/` has no `module-info.java`;
- a collector whose tests are a named module (`src/test/java/module-info.java`) has no test that calls `PluginBoundary`,
  or its built tests are missing or older than their sources, or a collector has no such module;
- the plug-in template or the embedding example names another `dc.version` than the reactor's version.

What a plug-in takes of dc is held in the plug-in's own build, by `PluginBoundary.assertHeld(module)`
(`io.descoped.dc.testkit.plugin`), the same assertion a plug-in written outside this repository calls
([Loaded as the server loads it](plugins.md#loaded-as-the-server-loads-it)). It reads what the build made, never an
earlier build: the classes and resources of the plug-in and of its tests name no class of dc but the plug-in API's (not
its internal package), the kit's and a simulator's in the tests, and the plug-in's own (its packages and those under
them, at a dot), whether a class file names it or a text with dots (a string for `Class.forName`, a `META-INF/services`
file); the build's resolved dependency tree (`target/dc-dependencies.json`) takes of dc's artifacts the plug-in API and,
in test scope, the kit and the simulators (`data-collector-simulator-*`), never the jar of a module's tests, and any
other of dc's only through those; the libraries the tests run with that are not dc's name no other class of dc either;
and the effective POM (`target/effective-pom.xml`) gives no build plugin's dependency, no Surefire
`additionalClasspath*` and no profile a dc artifact beyond them, and no argument of a JVM or a compiler there (an
`argLine`, a compiler's argument, Surefire's `JDK_JAVA_OPTIONS`, `JAVA_TOOL_OPTIONS` or `_JAVA_OPTIONS`) opens, exports,
reads or patches a module of dc but the plug-in's own, or puts a dc artifact on a path. A module without main code, a
module of tests alone such as a collector's, is held the same way on its tests' classes, by the name of its tests'
module. A collector, of the group `io.descoped.dc.collectors`, may also depend in test scope on dc's plug-ins
(`data-collector-<kind>-<name>` of the kinds of the plug-in API), whose texts it runs; never on core, the server,
testutils or the language. An artifact of dc is known by its group in a repository of Maven (`io.descoped.dc` and the
groups under it) and, in dc's reactor, by what a module built beside a POM of those groups (its own group or its
parent's), whatever its folder is called.

The embedding example, `examples/embedding`, is an application built outside the reactor, as the plug-in template is,
so the test does not read it.

## Stability and versions

A stable package is part of the SDK's promise. From the first release of the SDK, a minor version only adds to a stable
package, and a removal or a change needs a new major version. The stable packages are the twenty-two of the plug-in API,
the two of the embedding API, and the packages the two modules of the test kit export. Nothing else of dc is an API. On
the module path an application or a plug-in cannot read the rest; on the class path Java holds nothing back, and what is
in another package may change in any version.

dc is not released yet. Until the first release, the stable packages still change in place.

A plug-in that adds to the language (a query language, a provider of functions or signers, a fetcher, a connector) has a
version of its own besides. It gives its name, its version (`FeatureVersion`) and the meaning of what it adds; a
specification names it with that version on its `uses` line, and the server serves its JSON document at
`GET /language/<name>/<version>` ([The REST API](../user/rest-api.md)). The versions of features are explained in
[The specification language](../language/README.md).

## What a plug-in must know when the server loads it

The server loads plug-ins from the folder the key `data.collector.plugins.directory` names; the image sets it to
`/opt/dc/plugins`, which is there and empty. The image ships every plug-in of `plugins/` on the server's module path
instead, so the folder is for the plug-ins of others. The image's check of specification files and its draft from an API
document load them the same way. The operator's steps of adding a plug-in are in [Operations](../user/operations.md),
and the key in [Configuration](../user/configuration.md). What a plug-in's author must know is below; the code is
`io.descoped.dc.server.plugins.Plugins`, which reads the folder, and `io.descoped.dc.api.internal.PluginLoader`, which
loads each plug-in and which the test kit's `PluginCheck` loads a plug-in under test with
([Loaded as the server loads it](plugins.md#loaded-as-the-server-loads-it)).

### The folder and the module layer

Each folder directly in the plug-ins' folder is one plug-in: its jar and the jars of the libraries it brings, all
directly in that folder. Hidden files and folders, whose names start with `.`, and files that are not jars are not
read. The libraries of a plug-in are its runtime dependencies, which
`mvn dependency:copy-dependencies -DincludeScope=runtime` copies beside its own jar.

```text
/opt/dc/plugins/
  lines/
    dc-lines-<version>.jar
    <a library it brings>-<version>.jar
```

The plug-in template (`examples/plugin-template`, the query language `lines`) is such a plug-in. A plug-in of this
repository is no example of a folder: the image has each on the server's module path already, so the same jar in a
folder is a module dc has, which the loader does not read, and the start is refused because the folder gives dc no
provider.

The server needs its own modules on the module path, as the image has them. Each plug-in gets a module layer of its
own, whose parent is dc's layer, with one class loader whose parent is the JDK's platform class loader. So:

- Two plug-ins can bring two versions of one library.
- A module dc has is taken from dc, and the plug-in's copy of it is not read. That holds for the plug-in API, SLF4J,
  Jackson and the secrets client among others.
- A plug-in sees only the modules it reads. It never sees what dc has on its class path, and brings its own copy of
  such a library.

Every kind of provider is loaded from a plug-in: query languages, providers of functions and signers, fetchers,
connectors, content stores, stores of host state, processors, engine observers and readers of API documents. A plug-in's
query language, functions, signers, fetcher and connector are features of the language as dc's own are, listed by
`GET /language` with their documents. Other services are not loaded from the folder: a secrets provider, a rawdata
provider, an authenticator of the server or a health resource in a plug-in is not found. dc looks for those on its own
module path and class path alone.

### All of them or none

Every provider of every plug-in is made and checked before any is installed. One that cannot be installed stops the
start, with a message that names its folder and says why in names of modules, classes and providers. What a plug-in
throws is named by its class alone; its message is never shown. The start is refused when

- a jar lies directly in the plug-ins' folder, a plug-in's folder holds no jar or holds a folder, or two of its jars
  are the same module;
- a jar cannot be read as a module, or the plug-in does not resolve: a module it requires is not there (a module of
  the JDK that the runtime lacks among them), or a package is split;
- a jar that gives a provider has no `module-info`, since a plug-in is a named module (a library it brings may have
  none);
- a named module of the plug-in requires a module of dc other than `io.descoped.dc.api`;
- the plug-in gives dc no provider;
- a provider cannot be made, or gives no name;
- two providers, of two plug-ins or of a plug-in and dc, give one name in one namespace: a feature of the language, a
  content store, a store of host state (`local` is dc's own), a processor or a reader of API documents;
- the rules of the language refuse a provider of a feature, such as a name that is a word of the language;
- a processor gives no class, or a class dc cannot make (not public, or its package neither exported nor open to dc).

The rule on what a plug-in requires covers its named modules only. A library without a `module-info` is an automatic
module, which reads every module, dc's among them. A plug-in runs with dc's rights either way ([Trust](#trust)).

### The modules of the JDK

The image's Java runtime is made with `jlink` (`data-collector-server/Dockerfile`). It holds the modules of the JDK
that dc and its libraries use, as `jdeps` finds them, and these modules for plug-ins, whether dc uses them or not:

`java.base`, `java.logging`, `java.management`, `java.naming`, `java.net.http`, `java.security.jgss`,
`java.security.sasl`, `java.sql`, `java.transaction.xa`, `java.xml`, `java.xml.crypto`, `jdk.crypto.cryptoki`,
`jdk.crypto.ec`, `jdk.unsupported`

A plug-in may require any of them. The runtime may hold more, but only these are promised. Their one list is
`PluginLoader.JDK_MODULES`, in the API beside the loader: the server's `RuntimeModulesTest` holds the image's
`jlink` list to it, and the test kit's `PluginCheck.assertLoads` fails a plug-in whose `module-info` requires another
module of `java.*` or `jdk.*`. `java` resolves every module of the runtime (`--add-modules ALL-MODULE-PATH,ALL-SYSTEM`
in the image's `java.args`, `check.args` and `draft.args`). A plug-in that requires a
module the runtime does not hold is refused at start. A library without a `module-info` that uses such a module fails
only when it uses it, so list in the plug-in's `module-info.java` the modules of the JDK its libraries need.

### Class loaders

dc does not set a thread's context class loader when it calls a provider, so the context class loader is the
application's, which does not see the plug-in's layer. A library that looks its own services up with that loader
(JDBC's `DriverManager`, some XML and JSON libraries) does not find what the plug-in brought. Give such a library the
plug-in's own class loader or module layer instead. The store of host state `postgres` finds its JDBC driver that way,
with `ServiceLoader.load(module.getLayer(), Driver.class)` and its own class loader.

### Trust

A plug-in is code that runs with the server's rights. It can read what the server reads, its configuration and its
secrets included, reach what the server reaches, and write what the server writes. dc checks no signature of a
plug-in. The image keeps `/opt/dc` owned by root and not writable by the server; an operator installs only plug-ins
they trust, and mounts them read-only. The rules dc keeps for what a plug-in may see of a run (secrets that stay in
guarded memory, the address guard a fetcher asks through `mayReach`) hold a well-behaved plug-in to dc's rules; they
do not hold back a plug-in that means harm.

## The media type a query language accepts

dc sends an `Accept` header with every request whose text sets none. What reads the answer decides it, before anything
is sent ([The api feature](../language/api.md)). When every query that reads the answer is of one language, the value
is that language's `QueryLanguage.accept()`. When nothing reads the answer, when queries of more than one language
read it, or when it is read whole (`body`), by a processor or as an item stream, the value is `*/*`.

`accept()` gives the media types the language reads, written as RFC 9110 writes the value of `Accept`. By default it is
`contentType()`, the media type of the bytes the language writes its items in. A language that reads more than that
form says so:

| Language | `accept()` |
|---|---|
| `jq` | `application/json`, its `contentType()` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| `regex` | never asked: it reads the text of the query before it (`readsInput()`) |

A language that reads anything gives `*/*`. `QueryLanguageContract` holds that the value is a list of media ranges,
and the same each time.
