---
title: "The SDK"
description: "The plug-in API, the embedding API and the test kit: the artifacts, how to depend on them, and what is stable."
order: 1
---

# The SDK

The SDK is the part of Data Collector (dc) that other code builds on: the plug-in API, the embedding API and the test
kit. This page lists its artifacts, shows how a project depends on them, and says what is stable and where the
boundary between dc and a [plug-in](../glossary.md#plug-in) lies. How to write a plug-in is in
[Writing a plug-in](plugins.md), and how to run dc from Java is in [Embedding dc](embedding.md).

## What the SDK is

dc is a server, and it is also a set of Java modules. The SDK is the part of those modules that is meant to be built
on. It has three parts:

- **The plug-in API**, the module `io.descoped.dc.api` (artifact `data-collector-api`). It holds the service
  interfaces a plug-in implements and the plain values they take and give. A plug-in requires this module and nothing
  else of dc.
- **The embedding API**, two packages of `io.descoped.dc.core`. An application uses them to check and run a
  specification in its own JVM, without the server. It reads and prints the text with the language's modules,
  `io.descoped.dc.dsl` and `io.descoped.dc.dsl.model`.
- **The test kit**, the modules `io.descoped.dc.testkit` and `io.descoped.dc.testkit.base`. A test runs the text of a
  specification against a source the test answers for. The kit also holds the contract of each kind of plug-in,
  which the plug-in's tests extend ([The test kit](testkit.md)).

The kit's base runs no specification, so it does not depend on dc's engine. The plug-ins that dc's own engine tests
use (`css`, `rawdata`, `discarding`) test with the base alone.

The figure shows which module requires which. An arrow labelled `transitive` means that a module which requires the
first reads the second too. A dashed arrow is a test dependency.

```mermaid
flowchart BT
    accTitle: The modules of the SDK and what they require
    accDescr: A plug-in requires the plug-in API. Core and dsl-model require the API and the language transitively. An application requires core and dsl-model. The test kit requires core and its base, and a plug-in's tests take the kit and the simulators.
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

Every artifact has the group `io.descoped.dc`, and every module of the reactor has one version. A plug-in or an
application builds against one version of dc, and every artifact it uses has that version.

Released versions are on <https://maven.descoped.io/releases/>, and SNAPSHOTs, from CI, on
<https://maven.descoped.io/> ([The build](build.md#snapshots)). dc is not on Maven Central. The server and every
plug-in of `plugins/` run from the image, `descoped/data-collector` on Docker Hub
([Running dc](../user/operations.md#the-image)).

### The SDK's artifacts

The BOM manages the versions of these artifacts, and of safe-buffers, the guarded memory dc keeps secrets in. Their
POMs name the parent POM `data-collector-project`.

| Artifact | For | What is stable in it |
|---|---|---|
| `data-collector-bom` | one version for every artifact of the SDK | not applicable |
| `data-collector-api` | every plug-in | every package it exports to all modules ([The plug-in API](#the-plug-in-api)) |
| `data-collector-core` | an application that embeds dc | `io.descoped.dc.core.executor` and `io.descoped.dc.core.certificate` ([The embedding API](#the-embedding-api)) |
| `data-collector-dsl-model` | reading a text into the model, printing a model, drafting from an API document | not yet said; see below |
| `data-collector-dsl` | parsing and formatting a text without dc's model | not yet said; see below |
| `data-collector-testkit` | tests that run a specification, a connector or a reader of API documents | its three packages, held by `TestKitApiTest` |
| `data-collector-testkit-base` | tests of a plug-in: simulated sources, contracts, documents, boundary | its ten packages, held by `TestKitBaseApiTest` |
| `data-collector-content-store-rawdata` | the content store `rawdata`, which the test kit runs a case with | its provider name and configuration keys |

The text that `data-collector-dsl` and `data-collector-dsl-model` read follows the features of the language and their
versions ([The specification language](../language/README.md)).

Not finished: the packages of `data-collector-dsl` and `data-collector-dsl-model` do not yet say in their Javadoc
whether they are stable, and no test holds their signatures. The test kit's packages say they are stable, except
`io.descoped.dc.testkit.draft`, whose Javadoc does not say it yet.

### The plug-ins' artifacts

The plug-ins of this repository are published too. The BOM does not manage them, so a project gives
their version itself. Each exports nothing and is found as a provider.

| Artifact | What it gives |
|---|---|
| `data-collector-content-store-discarding` | the content store `discarding`, the default of a worker built without a content store |
| `data-collector-query-css` | the query language `css` |
| `data-collector-fetcher-browser` | the fetcher `browser` |
| `data-collector-limits-postgres` | the store of host state `postgres` |
| `data-collector-connector-sharepoint` | the connector `sharepoint` |
| `data-collector-apidoc-odata` | the OData reader of API documents, `odata` |
| `data-collector-apidoc-openapi` | the OpenAPI reader of API documents, `openapi` |

The server, `data-collector-server`, is no part of the SDK. Its jar is published with the others, and it runs
from the image.

## Depending on the SDK

A project that builds on dc adds Descoped's repository, imports the BOM and names each artifact without a version.
Anyone can read the two repositories without credentials:

- **Releases**, `X.Y.Z`, at <https://maven.descoped.io/releases/>. A version there never changes
  ([Releasing](../releasing.md)).
- **SNAPSHOTs** at <https://maven.descoped.io/>: `X.Y.Z-SNAPSHOT` on every push to `master`, and
  `X.Y.Z-<branch>-SNAPSHOT` on a run started by hand on another branch ([The build](build.md#snapshots)).

This is the POM of the plug-in template, `examples/plugin-template`, which builds against a SNAPSHOT:

```xml
<properties>
    <!-- the version of dc the plug-in is built and tested against -->
    <dc.version>...</dc.version>
</properties>

<repositories>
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
    <!-- the plug-in API, which the server that loads the plug-in has -->
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-api</artifactId>
        <scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-testkit</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

To build against a release, add the repository of releases beside it, or in its place:

```xml
<repository>
    <id>descoped-releases-public</id>
    <url>https://maven.descoped.io/releases/</url>
    <snapshots>
        <enabled>false</enabled>
    </snapshots>
</repository>
```

Use the ids `descoped-releases-public` and `descoped-snapshots-public`. In CI the ids `descoped-releases` and
`descoped-snapshots` hold the publishing tokens, and Maven sends a repository the credentials that a `settings.xml`
keeps for its id.

- **A plug-in** depends on the API and, in its tests, on the kit. A plug-in whose tests run no specification may take
  `data-collector-testkit-base` instead.
- **An application** depends on `data-collector-core`, `data-collector-dsl-model` and a content store
  ([Embedding dc](embedding.md#dependencies)).
- **Other libraries** are not managed by the BOM. A plug-in names the versions of the libraries it brings.

dc runs only on JDK 27, with its preview features on. Every JVM that runs dc, a test's JVM too, needs the flags in
[Embedding dc](embedding.md#the-module-and-the-flags-of-the-jvm).

## The plug-in API

The plug-in API is the module `io.descoped.dc.api`. Its `module-info.java` exports twenty-two packages to every
module, and the `package-info.java` of each says that it is stable. `PluginApiTest` holds that these are the only
packages the module exports to all. The tables below give each package's main types; the Javadoc has the rest.

### The model of a specification

These packages hold the model: a text read into records of sealed families that stand on the JDK alone. A record's
`toString` never shows text that may be a secret.

| Package | What it holds |
|---|---|
| `io.descoped.dc.api.model` | `Specification`, the sealed roots `Function` and `Login`, the values (`Value`, `Template`, `Setting`, `Secret`), `Query` and `FeatureVersion` |
| `io.descoped.dc.api.model.api` | the records of `api`'s words: `Request`, `Feed`, the sealed `Step`, `RequestBody`, `Source` and its `Limits` |
| `io.descoped.dc.api.model.crawl` | the records of `crawl`'s words: `Crawl`, `Within`, `SitemapSource` and `FollowLinks` |
| `io.descoped.dc.api.model.journey` | the records of `journey`'s words: `Journey` and its sealed `Walk`, `InBrowser` or `ByRequests` |
| `io.descoped.dc.api.model.connector` | `Connector`: a connector's name, its logins and the lines a text wrote in its block |
| `io.descoped.dc.api.model.auth` | the records of `auth`'s words: `RequestLogin`, `OAuthLogin` with its grant and proof, and `JourneyLogin` |
| `io.descoped.dc.api.plan` | `ModelChecks` with its codes, `Diagnostic`, `StepAddress`, `Origin` and `PlanException`, the refusal of a model |

The model's packages follow the language's features. Each takes only from the root, from the features it builds on
and from `io.descoped.dc.api.model.core`, which is exported to no module (`ModelBoundTest`). The embedding API gives
the diagnostics of `plan`, so that package is stable for that reason too.

### The services a plug-in provides

Each kind of plug-in implements one of these packages. [Writing a plug-in](plugins.md) has a section for each.

| Package | What it holds |
|---|---|
| `io.descoped.dc.api` | `Processor`, with its one method `process(Processor.Input)`, and `ProcessorProvider` |
| `io.descoped.dc.api.query` | `QueryLanguage`, `CompiledQuery`, `QuerySyntaxException` and `QueryException` |
| `io.descoped.dc.api.function` | `FunctionProvider`, with each function a `ProvidedFunction` |
| `io.descoped.dc.api.signing` | `SignerProvider`, `RequestSigner` and `SigningKey`, a key that signs without giving its private key |
| `io.descoped.dc.api.fetch` | `FetcherProvider`, `Fetcher`, `FetcherContext`, and a journey's browser `Session` |
| `io.descoped.dc.api.connector` | `ConnectorProvider` and its `Walk`, which reads a source through a `WalkContext` |
| `io.descoped.dc.api.grammar` | a connector's words as data (`FeatureGrammar`), and the `Line`s a text wrote with them |
| `io.descoped.dc.api.content` | `ContentStoreProvider`, `ContentStore`, `BufferingContentStore` and dc's topic rules |
| `io.descoped.dc.api.limits` | `HostStateStoreProvider`, `HostStateStore`, and the shared `Budget` of a host |
| `io.descoped.dc.api.draft` | `ApiDocumentReader` and the `ApiOutline` it gives of an API document |
| `io.descoped.dc.api.observer` | `EngineObserver` and the events it is told |

A connector's walk never sees a credential, the HTTP client or the content store: dc sends every request and writes
the stream.

### Shared values

Four small packages hold what every part of dc reads the same way.

| Package | What it holds |
|---|---|
| `io.descoped.dc.api.health` | the health resources the server's health endpoint renders |
| `io.descoped.dc.api.ids` | `TimeOrderedIds`: UUIDv7 ids and their order, `TimeOrderedIds.ORDER` |
| `io.descoped.dc.api.error` | `RunFailedException`, the base of dc's failures of a run |
| `io.descoped.dc.api.configuration` | `ConfigurationDuration`, one ISO-8601 duration read as dc reads its own keys |

### What a plug-in does not see

The package `io.descoped.dc.api.internal` is exported only to core, the server and the test kit's base. It is no part
of the plug-in API. Its `Providers` is the one place where dc looks up a service's providers, `NamedProviders`
chooses a content store or a store of host state by name, and `PluginLoader` loads a plug-in for the server and for
the kit's `PluginCheck`.

### How dc finds a provider

A provider is registered with `provides` in its `module-info.java` and in `META-INF/services`. The plug-in API
declares `uses` for every service it loads, so a provider module on the module path is found without being required.
The rules of registration are in [Writing a plug-in](plugins.md#registration).

## The embedding API

An application that runs specifications in its own JVM uses two packages of core:

- `io.descoped.dc.core.executor` holds `Worker` and its builder, `SpecificationCheck`, `DryRun`, `DestinationCheck`,
  the worker's observers and statuses, and the failures it throws.
- `io.descoped.dc.core.certificate` holds `BusinessSSLResource` and `SecretManagerSSLResource`, the client
  certificate bundle a caller gives a worker.

Core `requires transitive` the plug-in API and the language (`io.descoped.dc.dsl`), so an application that requires
core reads both. It requires `io.descoped.dc.dsl.model` itself to read a text. The other packages core exports go to
the server alone.

`EmbeddingApiTest` holds the exports, the list of types in the two packages, and that their signatures use only types
of the JDK, the plug-in API, the two packages and the language's `Language`. How to use the API is in
[Embedding dc](embedding.md).

## What is the SDK's and what is a plug-in's

The SDK holds what every collection needs, and only that: the language's core and its generic features, the engine
and the stream, the host limiter, the declared logins and the standards they follow (OAuth 2, OpenID Connect, FAPI
2.0, HTTP, `robots.txt`, sitemaps), the fetcher `http`, the query languages `jq`, `xpath` and `regex`, the run of a
connector's walk, and the plug-ins' interfaces and contracts.

A feature that exists for one vendor, product or domain is a plug-in on those interfaces. A browser engine, a vault,
a vendor's signer, an agency's functions and a connector to one product are such plug-ins. A plug-in depends on the
plug-in API alone, and in its tests on the test kit alone, with the simulators of closed sources where it needs them.
It never names a class of core, not even in its tests.

The direction is one way: core never depends on a plug-in, never names one, and knows no domain. To decide where a
thing goes, ask whether a second, unrelated source would use it as it is. If it would, it is the SDK's. Otherwise it
is a plug-in.

The plug-ins of this repository keep to that: each requires `io.descoped.dc.api` and its own libraries, and nothing
of core. Core knows the name of the language `css`, because a crawl's `follow links in css '...'` takes it, but names
no module or class of the plug-in.

## The boundary

Two tests of this repository and one assertion of the kit hold the boundary. A build that breaks it fails.

`PluginApiTest`, in `data-collector-api`, fails when

- the module exports a package to all modules that is not one of the twenty-two, or exports
  `io.descoped.dc.api.internal` to a module other than core, the server and the kit's base;
- the module `requires transitive` any module (it requires SLF4J, Jackson's databind and rawdata-client's API plainly, for its own code: the rules of the content stream are the client's);
- a public or protected signature of a stable package has a type that is neither of `java.*` nor of a stable package;
- an annotation on what a plug-in sees is of another library.

So a plug-in takes and gives JDK types and dc's own records and interfaces, and brings its libraries itself.

`SdkBoundaryTest`, in `data-collector-integration-tests`, reads the module descriptor, classes and resources of every
built module. It counts as dc's own the API, the two language modules, core, the two server modules and the kit's two
modules. The simulators (`simulators/<provider>`) are framework of the tests, the collectors are modules of tests
alone, and every other module is a plug-in. It fails when

- a plug-in requires a module of dc other than `io.descoped.dc.api`;
- the plug-in API, the language or core requires a plug-in, or names a plug-in's module or package;
- the plug-in API, the language or core names an agency or vendor of the closed sources the collectors simulate;
- a module of the repository is not on the test's class path, so no module is left unread;
- a plug-in or a collector has no test that calls `PluginBoundary` (and, for a plug-in, `PluginCheck`), or its built
  tests are missing or older than their sources;
- a simulator requires a module of dc other than the API and the kit's base;
- the plug-in template or the embedding example names another `dc.version` than the reactor's.

`PluginBoundary.assertHeld(module)`, in the kit's base, holds the same boundary in a plug-in's own build, outside this
repository too. It reads the plug-in's classes, its resolved dependencies and its effective POM
([Loaded as the server loads it](plugins.md#loaded-as-the-server-loads-it)).

## Stability and versions

A stable package is part of the SDK's promise. From the first release of the SDK, a minor version only adds to a
stable package, and a removal or a change needs a new major version. The stable packages are:

- the twenty-two packages of the plug-in API;
- the two packages of the embedding API;
- the packages the two modules of the test kit export.

Nothing else of dc is an API. On the module path an application or a plug-in cannot read the rest. On the class path
Java holds nothing back, and another package may change in any version. Until the first release, the stable packages
still change in place.

The records the embedding API gives are for an application to read. A minor version may add a component to one, so
an application builds none and matches none by a record pattern.

A plug-in that adds to the language (a query language, a provider of functions or signers, a fetcher, a connector)
has a version of its own. A specification names it with that version on its `uses` line, and the server serves its
JSON document at `GET /language/<name>/<version>` ([The REST API](../user/rest-api.md)). How the versions of features
work is in [The specification language](../language/README.md).

## How the server loads a plug-in

The server loads each plug-in from a folder of its own, in a module layer of its own, and starts with all of them or
none. What a plug-in's author must know about that is in
[Loaded as the server loads it](plugins.md#loaded-as-the-server-loads-it), and the operator's steps are in
[Running dc](../user/operations.md).

### The modules of the JDK

The image's Java runtime is made with `jlink` ([The server](server.md#the-images-build)). Besides the modules dc uses,
it promises plug-ins these modules of the JDK:

`java.base`, `java.logging`, `java.management`, `java.naming`, `java.net.http`, `java.security.jgss`,
`java.security.sasl`, `java.sql`, `java.transaction.xa`, `java.xml`, `java.xml.crypto`, `jdk.crypto.cryptoki`,
`jdk.crypto.ec`, `jdk.unsupported`

A plug-in may require any of them. The runtime may hold more, but only these are promised.

- **One list.** It is `PluginLoader.JDK_MODULES`. The server's `RuntimeModulesTest` holds the image's `jlink` list to
  it, and the kit's `PluginCheck.assertLoads` fails a plug-in that requires another module of `java.*` or `jdk.*`.
- **Refused at start.** The server refuses a plug-in that requires a module the runtime does not hold.
- **Libraries without a `module-info`.** Such a library fails only when it uses a missing module. List in the
  plug-in's `module-info.java` the modules of the JDK its libraries need, so the check sees them.
