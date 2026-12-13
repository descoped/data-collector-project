---
title: "Writing a plug-in"
description: "How to write each kind of plug-in of dc, register it, and hold it to the contract of its kind."
order: 2
section: Extend
---

# Writing a plug-in

This document tells how to write a [plug-in](../glossary.md#plug-in) for the Data Collector (dc): a query language, a
provider of functions, a provider of request signers, a fetcher (with the browser session of a journey), a connector,
a content store, a store of host state, an engine observer, a processor and a reader of API documents. For each kind
it names the interfaces of `data-collector-api` to implement, says when and how dc calls them, how the plug-in is
registered and named, how it reports a failure, and which contract its tests extend. It is for developers who write a
plug-in, and for those who change one of the plug-in interfaces. What the SDK is, where its artifacts come from and
what a plug-in may require are in [The SDK](sdk.md); how an operator installs a plug-in is in
[Operations](../user/operations.md#adding-plug-ins). A collector, a module of tests that runs specifications against
one source, is in [Writing a collector](collectors.md).

## Write a plug-in

Start from the template, [`examples/plugin-template`](../../examples/plugin-template). It is a whole plug-in written as
someone outside this repository writes one: a project of its own, with no parent and no module of the reactor, that
depends on dc only through the published coordinates of the plug-in API, the test kit and the BOM. CI builds it after
the reactor, against what that build installed, so it shows what an author needs and nothing more. Its plug-in is the
query language `lines`, where a query is the start of a line:

| File | What it is |
|---|---|
| `pom.xml` | the group, artifact and version of the plug-in; `dc.version`, the version of dc it is built against; the BOM imported, `data-collector-api` in scope `provided` (the server that loads the plug-in has it) and `data-collector-testkit` in scope `test`; Surefire on the module path with `--enable-preview` (dc's engine), `--enable-native-access=io.descoped.safe` (the secrets client of a text that reads a `secret '...'`); the dependency plugin's `tree` and the help plugin's `effective-pom`, which write the two files `PluginBoundary` reads |
| `src/main/java/module-info.java` | the named module: it requires `io.descoped.dc.api` and provides `QueryLanguage` with `LinesLanguage` |
| `src/main/java/org/example/dc/lines/LinesLanguage.java` | the language: its name, version and meaning, and the compile of a query |
| `src/main/resources/META-INF/services/io.descoped.dc.api.query.QueryLanguage` | the same provider, for the class path |
| `src/test/java/module-info.java` | the tests, a module of their own, `org.example.dc.lines.tests`, which requires the test kit alone: a class of dc's engine does not compile in them |
| `src/test/java/.../tests/Lines.java` | the language under test, found as dc finds it, through the plug-in's `provides` (`PluginCheck.provider`) |
| `src/test/java/.../tests/LinesPluginTest.java` | the plug-in loaded as the server loads it from its folder, with the server's checks (`PluginCheck.assertLoads`), and what it takes of dc (`PluginBoundary.assertHeld`) |
| `src/test/java/.../tests/LinesLanguageContractTest.java` | the contract of a query language ([The contract](#the-contract)), which every query language passes |
| `src/test/java/.../tests/LinesDocumentsTest.java` | the documents of the feature, written from its tables ([The documents of a plug-in's feature](#the-documents-of-a-plug-ins-feature)) |
| `src/test/java/.../tests/LinesSpecificationTest.java` | a text that uses `lines 1`, run with dc against a scripted source of the test kit ([The test kit](testkit.md)), and resumed after a stop |
| `docs/lines.md`, `docs/lines-1.json`, `docs/lines.tmLanguage.json` | the reference, the JSON document for tools and the TextMate grammar of `lines 1` |

To make a plug-in of it, copy the folder, rename the group, the artifact, the module and the package, replace
`LinesLanguage` with your provider and its registration with your kind's (the kinds are below), replace the contract
test with your kind's, and change the name in `LinesPluginTest` and `Lines`. Run `-Dgolden.update=true` once to write
the documents of your feature, write the text of its reference around the tables, and build:

```sh
mvn verify                          # the contract, the documents and the runs
mvn verify -Dgolden.update=true     # writes the documents again from the tables
```

The jar `mvn package` makes is the plug-in: an operator puts it, with any library it needs that dc does not have, in a
folder of its own under `data.collector.plugins.directory` ([Adding plug-ins](../user/operations.md#adding-plug-ins)).
The server loads it when it starts, and logs one line for it, named by its folder, with what it gives. The template's
jar in a folder `lines` of the image's `/opt/dc/plugins` gave:

```
01:44:16.722 [main] INFO  Plugins - Plug-in lines: query language lines
```

From then on `GET /language` lists `lines 1` beside dc's own features, and a text that names it is checked and run
as any other ([REST API](../user/rest-api.md)).

## The kinds of plug-in

A plug-in is a named Java module that requires `io.descoped.dc.api` and provides one or more of its services. dc
finds every provider of a service in one place, `io.descoped.dc.api.internal.Providers`: its own modules first, then
the module layer of each plug-in the server loaded. Nothing in a specification names a class, and dc loads no class
by a name a specification gives.

| Kind | Interface (`io.descoped.dc.api...`) | How dc chooses it | Contract (`io.descoped.dc.testkit.contract`; a connector's `io.descoped.dc.testkit.connector`, a reader's `io.descoped.dc.testkit.draft`) | Example in this repository |
|---|---|---|---|---|
| Query language | `query.QueryLanguage` | by its name, on the `uses` line and in each query | `QueryLanguageContract` | `css` (data-collector-query-css), `lines` ([the template](#write-a-plug-in)) |
| Functions | `function.FunctionProvider` | by its name, on the `uses` line and in each call | `FunctionProviderContract` | `sign` (the integration tests) |
| Request signers | `signing.SignerProvider` | by its name, on the `uses` line and in `signed by` | `SignerProviderContract` | `hmac`, `jws` (the integration tests) |
| Fetcher | `fetch.FetcherProvider` | by its name, on the `uses` line and in `fetch with` | `FetcherContract` | `browser` (data-collector-fetcher-browser) |
| Connector | `connector.ConnectorProvider` | by its name, on the `uses` line and as its function's word | `ConnectorGrammarContract`, `ConnectorContract` (data-collector-testkit) | `sharepoint` (data-collector-connector-sharepoint) |
| Content store | `content.ContentStoreProvider` | by its name, `data.collector.content.store` | `ContentStoreContract` | `rawdata`, `discarding` (the content stores) |
| Store of host state | `limits.HostStateStoreProvider` | by its name, `data.collector.limits.store` | `HostStateStoreContract` | `postgres` (data-collector-limits-postgres) |
| Engine observer | `observer.EngineObserver` | every one found is called | `EngineObserverContract` | `PrometheusEngineObserver` (data-collector-core) |
| Processor | `ProcessorProvider` and `Processor` | by its name, in a `process` step | `ProcessorContract` | the pair [below](#a-processor) |
| Reader of API documents | `draft.ApiDocumentReader` | by the first bytes of a document, or its name, when a person drafts | `ApiDocumentReaderContract` (data-collector-testkit) | the OData reader `odata` (data-collector-apidoc-odata), the OpenAPI reader `openapi` (data-collector-apidoc-openapi) |

The first five are [features](../glossary.md#feature) of the specification language: a
[specification](../glossary.md#specification) names each one it uses, with its version, on its
[`uses` line](../glossary.md#uses-line). The next two are chosen by the operator's configuration. Engine observers have
no name. A processor has a name that only a `process` step reads. A reader of API documents takes no part in a run: the
image's command that drafts a specification uses it ([below](#a-reader-of-api-documents)).

The figure shows where each kind takes part in a run.

```mermaid
flowchart LR
    text["specification text"] --> check["check and compile"]
    check -->|"compiles each query"| ql["query language"]
    check -->|"reads names, arguments, options"| feat["functions, signers, fetchers"]
    check -->|"checks its lines"| conn["connector"]
    check --> run["run"]
    run -->|"walks its function"| conn
    run -->|"each attempt"| fetcher["fetcher"]
    run -->|"each value with a call"| fn["function"]
    run -->|"before each attempt"| signer["signer"]
    run -->|"each query of a document"| ql
    run -->|"each process step"| proc["processor"]
    run -->|"buffers and publishes"| store["content store"]
    run -->|"through the host limiter"| hss["store of host state"]
    run -.->|"every event"| obs["engine observers"]
```

## Registration

A provider is registered twice: with `provides` in the module's `module-info.java`, for the module path, and in
`src/main/resources/META-INF/services/<the interface's name>`, for the class path. Its class is public and has a
public constructor without parameters. The module exports nothing: dc reaches the provider through the service, not
through a package. The query language `css` is the whole pattern:

```java
module io.descoped.dc.query.css {

    requires io.descoped.dc.api;
    requires org.jsoup;

    provides io.descoped.dc.api.query.QueryLanguage with io.descoped.dc.query.css.CssLanguage;
}
```

with the file `META-INF/services/io.descoped.dc.api.query.QueryLanguage`:

```
io.descoped.dc.query.css.CssLanguage
```

The POM of a plug-in depends on `data-collector-api`, on its own libraries, and, in test scope, on the test kit for
the contract of its kind. A plug-in whose tests run no specification takes the kit's base,
`data-collector-testkit-base`; one that runs texts with dc (a connector, a reader of API documents, a plug-in whose
tests run a text as the template's do) takes `data-collector-testkit`, which brings the base. A plug-in's tests use
nothing else of dc: no class of core or of `data-collector-testutils` (`PluginBoundary`,
[below](#loaded-as-the-server-loads-it)). The POM of `css` in this repository:

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-api</artifactId>
    <version>${project.version}</version>
</dependency>
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-testkit-base</artifactId>
    <version>${project.version}</version>
    <scope>test</scope>
</dependency>
```

A plug-in outside this repository takes the version from the BOM ([The SDK](sdk.md)). A plug-in of this repository
also sets the property `plugin-boundary.phase` to `generate-test-resources`, which writes the two files
`PluginBoundary` reads.

Rules that hold for every kind:

- **The constructor is cheap.** dc makes every provider of a kind to read its name, also when it chooses another one,
  so a constructor and `name()` do no I/O. The work belongs in `open`, `initialize` or the first call. For a content
  store and a store of host state this is part of the interface: a provider whose constructor or `name()` throws stops
  the choice of any provider (fail closed), with a `ServiceConfigurationError` that names its class
  (`NamedProviders`).
- **A plug-in requires no module of dc but `io.descoped.dc.api`.** The server refuses a plug-in that does
  (`PluginLoader`), and a jar without a `module-info` that provides a service of dc. `SdkBoundaryTest` holds the same
  rule for the plug-ins of this repository, and a plug-in's own test holds it with `PluginCheck.assertLoads`
  ([Loaded as the server loads it](#loaded-as-the-server-loads-it)).
- **One name, one provider.** The server makes every provider of every plug-in and reads its name before it installs
  any. Two providers of one name in a namespace refuse the start, and so does a provider that takes a name of dc's
  own or of a plug-in the image ships. The features of the language share one namespace, so no query language,
  provider of functions or signers, fetcher or connector may have the name of another. Content stores have one
  namespace, stores of host state one (where `local`, the server's own, is taken), processors one and readers of API
  documents one. The server starts with all its plug-ins or none.
- **Loaded once, shared by every run.** Query languages, providers of functions and signers, fetcher providers,
  connectors and engine observers are loaded once in the process and serve every worker and every item at once. They
  are safe for threads.

### Loaded as the server loads it

A plug-in's tests run on the module path, its tests a module of their own beside it (`src/test/java/module-info.java`)
that requires the test kit: the plug-in exports nothing, so the tests reach it as dc does, through its `provides`, and
no class of dc's engine compiles in them. Tests that read the plug-in's package-private code run patched into its
module instead, with no flag of their own, as those of `rawdata`, `browser` and `postgres` do; there the kit is on the
class path, unencapsulated, and Surefire exports dc's qualified packages to it, so `PluginBoundary` is what holds such
tests ([the test kit](testkit.md#adding-the-kit-to-a-build) tells both setups). Two methods of `PluginCheck`
(`io.descoped.dc.testkit.plugin`, in `data-collector-testkit-base`) take the plug-in's module by its name:

- `PluginCheck.provider(QueryLanguage.class, "org.example.dc.lines")` gives the one provider of the service that the
  module gives. A module that does not say `provides` has none, and the test fails.
- `PluginCheck.assertLoads("org.example.dc.lines")` loads the module into a module layer of its own with the server's
  own loader and checks, and gives what it gives dc as the server logs it (`query language lines`). It fails as the
  server's start would: a module that requires a module of dc but the API, provides nothing, makes no provider, gives
  a name another provider has, gives a feature that cannot stand beside dc's or has the name of one every server has
  (`jq`, `xpath`, `regex`, `css`, `browser`, `sharepoint`), or a processor dc cannot make. It also fails a module that
  requires a module of the JDK the Java runtime of dc's image does not promise plug-ins (`PluginLoader.JDK_MODULES`,
  the list of [the SDK](sdk.md#the-modules-of-the-jdk)): the server would not start with it.
- `PluginBoundary.assertHeld("org.example.dc.lines")` holds what the plug-in takes of dc: the plug-in API, and in
  its tests the test kit and dc's simulators of closed sources (`io.descoped.dc.simulator.*`), alone, the API and the
  kit each by the packages its module descriptor exports to every module (a package of the kit it does not export is
  refused), and never the jar of a module's tests. A collector may also take dc's plug-ins in test scope
  ([Writing a collector](collectors.md)). It reads what the build made and what the tests run with: the classes and
  resources of the plug-in and of its tests (a class file's names, a text with dots, a `META-INF/services` file), the
  libraries of the tests' class path and module path that are not dc's artifacts, which may name no more of dc than
  the tests may, the dependency tree the build resolved, every transitive dependency and active profile in it, and the
  effective POM. In the effective POM it reads a build plugin's dependencies, Surefire's `additionalClasspath*`,
  every profile, and the arguments of a JVM or a compiler: an `argLine`, a compiler's `arg` or `compilerArgument`, a
  `jvmArguments`, and Surefire's `environmentVariables` `JDK_JAVA_OPTIONS`, `JAVA_TOOL_OPTIONS` and `_JAVA_OPTIONS`.
  These may change no module of dc with `--add-opens`, `--add-exports`, `--add-reads` or `--patch-module`, give no
  module of dc but the API, the kit and a simulator with `--add-reads` or `--add-modules`, and put no artifact or
  folder of dc on `--module-path`, `--upgrade-module-path` or `--class-path`. The plug-in's own module is the one
  allowed: it may be opened, exported or patched. The POM writes the two files before the tests run, with the
  dependency plugin's `tree` (`outputType` `json`, `target/dc-dependencies.json`) and the help plugin's
  `effective-pom` (`target/effective-pom.xml`), as the template's POM does. The test runs in the plug-in's folder, as
  Surefire runs it.

The template's `LinesPluginTest` is the whole test:

```java
@Test
void itLoadsAsTheServerLoadsIt() {
    assertEquals(List.of("query language lines"), PluginCheck.assertLoads("org.example.dc.lines"));
}

@Test
void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
    PluginBoundary.assertHeld("org.example.dc.lines");
}
```

The plug-in's libraries are read from the test's modules. The server reads them from the plug-in's folder or from its
own modules, so a library the server does not have goes in the folder with the plug-in's jar
([Operating dc](../user/operations.md)).

## Names, versions and meanings of features

A query language, a provider of functions, a provider of signers, a fetcher provider and a connector provider are
features of the language, and say four things of themselves:

| Method | What it gives |
|---|---|
| `name()` | The name a text writes it by: an ASCII letter or `_`, then ASCII letters, digits, `_` and `-`. |
| `version()` | A `FeatureVersion`, a major and a minor. A minor version only adds; a new major may change or remove. |
| `meaning()` | What the feature is for, in a sentence or two, for people. |
| the parts | A query language's `gives()` and `title()`; a provider's `functions()`, `signers()` or `options()`; a connector's `title()` and `grammar()`. |

dc reads them once, to check each specification and to write the feature's JSON document, which the server serves at
`GET /language/<name>/<version>` ([REST API](../user/rest-api.md)). A text that writes `uses api 1, lines 1` runs
where dc has `lines 1.2`, since a minor only adds; a text for a version dc does not read is refused
(`spec.*` codes, [the specification language](../language/README.md)).

A name may not be a word of the core or of `api`, a word kept for later, or the name of a feature dc builds in
(`Language.taken` of data-collector-dsl). A fetcher may not be named `http`, which is dc's own. A query language
may not be named `body`, `json-items` or `xml-items`, which are terms of a query. A provider that breaks one of these
rules, or gives no version or no meaning, makes every check and every run fail with an error that names it, as long
as it is installed (`LanguageFeatures`), and the server refuses to load it from its folder.

## The documents of a plug-in's feature

A plug-in whose feature has words or options (a query language, a fetcher, a connector, a provider of functions or of
signers) keeps the documents of its feature in its own module, in `docs`, written from its own tables by the tools dc
writes its own documents with (data-collector-dsl, [The language](language.md#the-documents-written-from-the-tables)):

| File | What it is |
|---|---|
| `<name>.md` | The reference, for people. It starts with front matter, a `title` and a `description`, which the documentation site reads. Its tables (`about`, `words`, `options`, `codes`, ...) are written from the feature, between the lines `<!-- generated NAME -->` and `<!-- end generated NAME -->`; the author writes the text around them. |
| `<name>-<version>.json` | The JSON document tools read, in the form of `feature.schema.json`, as the server gives it at `GET /language/<name>/<version>`. |
| `<name>.tmLanguage.json` | Its TextMate grammar: an injection grammar into `source.dc`, which an editor or Shiki adds beside `dc.tmLanguage.json` to colour what the feature adds (a query language's queries, a connector's words, a fetcher's options). The documentation site loads the grammar of every plug-in of this repository. |

A test of the plug-in holds the three to its tables with the test kit's `FeatureDocuments`
(`io.descoped.dc.testkit.language`), which has an `of` for each kind of feature, as `css` does. `Css.language()` gives
the language as dc finds it, through the module's `provides` (`PluginCheck.provider`), since the module exports
nothing:

```java
class CssDocumentsTest {

    @Test
    void theDocumentsAreWrittenFromTheTables() {
        FeatureDocuments.of(Css.language()).assertWritten();
    }
}
```

The files are golden files: `-Dgolden.update=true` writes them, and a file that does not exist is written and fails
the test once, so it is read before it is committed; the three are checked or written in one run, each even when one
before it fails. A feature with no reference yet gets one with its front matter (the feature and its version for
`title`, its meaning for `description`), a `#` heading and every table in its place, to write the text around; a
reference without front matter fails the test. The feature must also stand beside dc's features as one language: a
name or a word of the built-in features fails the test, and so does the name of a feature every server of dc has
besides them (`FeatureDocuments.dcFeatures()`: core's query languages `jq`, `xpath` and `regex`, and the plug-ins the
image ships with a feature, `css`, `browser` and `sharepoint`), which a server would refuse to load beside it. dc's
own documents link to a plug-in's reference and hold none of it.

The documentation site shows the reference of every plug-in of `plugins/` under
[Extension languages](../extensions/README.md), from the plug-in's module, so a plug-in added there with its
reference joins the section with no change to dc's documents or to the site.

## What every plug-in keeps secret

A plug-in sees values that may be secrets: a document from outside, a header's value, an argument read from
`secret '...'` or `setting '...'`, an option of a fetcher, a value of the configuration. The rules are the same for
every kind:

- A plug-in never logs such a value, at any level, and never puts one in an exception's message.
- A plug-in never makes another library's exception the cause of its own when that message may show a value. A
  parser's message often shows a token of the document. Give the failure by its class and place instead.
- dc shows the class of what a plug-in threw, never its message, wherever the failure is reported (a function, a
  signer, a fetcher that cannot be opened, a provider that cannot be read). The exceptions are those whose reason the
  plug-in writes itself for dc to show: a fetcher's `FetchFailedException`
  ([Failures of a fetch](#failures-of-a-fetch)), a walk's `WalkFailedException`
  ([A connector's run](#a-connectors-run)), a query language's `QuerySyntaxException`, and a reader's
  `ApiDocumentException`.
- The `toString()` of every value type of the API (`FetchRequest`, `SignedRequest`, `QueryBinding`, `Processor.Input`
  and the rest) names its parts and never shows a value, so a plug-in may log one of them.

The contracts of the kinds that see values test this: those of query languages, providers of functions and signers,
fetchers, processors and connectors. Each makes a random secret, passes it where a plug-in sees values, and then reads
the messages of every failure, their causes and what they suppressed, and every line the plug-in logged at every level
(`io.descoped.dc.testkit.log.CapturedLog`). The loggers read are those the hook `loggers()` names, the plug-in's package
by default. A plug-in that logs through a library adds that library's loggers.

## The contracts

Each kind has a contract in the test kit: in `data-collector-testkit-base`, package `io.descoped.dc.testkit.contract`,
for the kinds whose contract runs no specification, and in `data-collector-testkit`, packages
`io.descoped.dc.testkit.connector`, for a connector, and `io.descoped.dc.testkit.draft`, for a reader of API
documents, whose contracts read, print, check and run texts with dc (the base cannot depend on dc's engine, since
core's tests use plug-ins that test with it). Each is an abstract JUnit 6 class whose
tests hold what dc relies on of every plug-in of that kind, from the caller's side. The plug-in's test
class extends it, gives the plug-in and the few samples the contract asks for, and passes. A plug-in that cannot do
what a test asks (a fetcher that never gives a file, a language that cannot fail at run time) says so through a hook
of the contract, and the test then holds what follows from that. No test of a contract is skipped, and no plug-in
weakens one.

| Contract | Abstract hooks | Hooks with a default |
|---|---|---|
| `QueryLanguageContract` | `language()`, `document(secret)`, `value()`, `split()`, `syntaxError()` | `failing(secret)`, `notADocument(secret)`, `bound()`, `loggers()` |
| `FunctionProviderContract` | `provider()`, `call(function, secret)` | `sameForSameArguments(function)`, `loggers()` |
| `SignerProviderContract` | `provider()`, `signing(signer, secret, key)` | `loggers()` |
| `FetcherContract` | `provider()`, `options(ask, site)`, `sendsRequests()`, `makesRequestsOfItsOwn()` | `sessionOptions(site)`, `sessionsTypeNothing()`, `configuration()`, `loggers()` |
| `ConnectorGrammarContract` | `provider()`, `texts()`, `refused()` | `walkCodes()`, `documents()`, `earlierDocuments()`, `loggers()` |
| `ConnectorContract` | `provider()`, `text()`, `layOut()`, `answer(request)`, `change()` | `answerHeaders(request)`, `origins()`, `logins()`, `settings()`, `incremental()`, `loggers()` |
| `ContentStoreContract` | `store(limits)`, `keepsContent()`, `keepsPositionsAfterClose()` | `encrypts()` |
| `HostStateStoreContract` | `store(hostsKept)`, `writeForm(store, host, form)`, `keepsAfterClose()` | `sameStorage(store)` |
| `EngineObserverContract` | `observer(workerId)` | none |
| `ProcessorContract` | `provider()`, `input(secret)` | `loggers()` |
| `ApiDocumentReaderContract` | `reader()`, `document()`, `refused(marker)`, `referencing(url)` | none |

Each section below says what its contract holds. The contracts call a plug-in as dc does; they are not a test of dc.
What dc does around a plug-in (an observer that throws changes nothing of a run, a fetcher's redirect is followed) is
held by dc's own tests. The test kit, for running a whole specification with a plug-in, is in
[The test kit](testkit.md).

## A query language

A [query language](../glossary.md#query-language) reads a document and gives values and items of it. A query is
written as the language's name and its text, `css 'a.next::attr(href)'`, and dc looks the name up among the providers
of `QueryLanguage`. dc has `jq`, `xpath` and `regex` in data-collector-core; `css` is a plug-in. A query language is
the right kind of plug-in for a document format dc cannot read, or a way of reading one it can.

### The interface

`QueryLanguage` says what the language is and compiles its queries:

| Method | What dc uses it for |
|---|---|
| `name()`, `version()`, `meaning()`, `gives()` | The feature ([Names, versions and meanings](#names-versions-and-meanings-of-features)). `gives()` says what a query gives as a split and as a value, and with which type. |
| `title()` | How a message names a query: `CSS query` in "The CSS query "..." does not compile". |
| `readsInput()` | `true` for a language that reads the text of the query before it in a pipeline, as `regex` does (`jq '.next' \| regex '[0-9]+'`). Such a query must have a query before it, and its text is never a template. |
| `takesBindings()` | `true` for a language whose queries read variables of the run as `$name` (`with { name }`). |
| `splits()` | `true` when a query of the language can be the split of `items` or `each`. |
| `compile(text)` | A `CompiledQuery`, or a `QuerySyntaxException`. |
| `isItem(document)` | Whether a document is one the language reads as it is: an item its own split gave. |
| `parse(bytes)` | A document from bytes: a response's body, or an item of another language. |
| `serialize(item)` | The bytes stored for an item, which another language reads. |
| `contentType()` | The content type of what `serialize` writes, such as `text/html`. |
| `accept()` | The `Accept` dc sends for a request whose answer only queries of this language read and whose text sets none. By default `contentType()`. |

`CompiledQuery` runs a compiled query:

| Method | What it does |
|---|---|
| `value(document, bindings)` | The one value the query gives: a `String`, a whole number as `Long`, any other number as `BigDecimal` (or `Double` when not finite), a `Boolean`, or `null`. |
| `split(document, bindings)` | The items of the document, in its order. By default it throws `UnsupportedOperationException`. |
| `splits()` | Whether this query splits. A CSS query that gives an attribute answers `false`, though the language splits. |

A `QueryBinding` is a binding with its value: the name the query reads (`$name`), the name of the run's variable and
its value, which may be `null`. Its `toString()` names the names and never the value.

### How dc calls it

- **Compiled once, run many times.** dc compiles each query text of a specification once, when the specification is
  checked, and shares the compiled query between every thread of every run. A compiled query keeps no state between
  documents.
- **On many threads.** The items of a run are worked on at once (`data.collector.worker.threads` at most), so one
  compiled query runs on several threads, each with its own document.
- **The document at hand.** A language that does not read its input reads the response or an item a split gave. It
  reads its own items as they are (`isItem`) and any other document from its bytes (`parse`). So an item of one
  language passes to the queries of the next as the bytes `serialize` wrote.
- **Nothing is run.** A document is input from outside. A language never runs or fetches what a document names.

### Failures

- **A text that is not a query.** `compile` throws `QuerySyntaxException(problem, range, cause)`. dc reports it before
  any run as the [diagnostic](../glossary.md#diagnostic) `query.syntax` at the query's place, with the message "The
  &lt;title&gt; "&lt;text&gt;" does not compile: &lt;problem&gt;". The `Range` is the offsets of the problem in the
  text, from 0, or `null` when the language does not know where.
- **A compile that fails otherwise.** Any other exception from `compile` is `query.syntax` too, with no place and the
  class of the exception alone ("the language failed with ..."), since its message may hold anything.
- **A failure at run time.** `value`, `split` and `parse` throw a `QueryException` whose message shows nothing of the
  document. dc fails the step, as for any failure.

`css` shows both. A selector that names no attribute is a syntax error with its place, and jsoup's own parser error
keeps its message (which shows only the selector, the specification's own text) but gives no place:

```java
if (matcher.matches()) {
    selector = matcher.group(1);
    attribute = matcher.group(2).strip();
    if (!ATTRIBUTE_NAME.matcher(attribute).matches()) {
        throw new QuerySyntaxException("::attr( ) names no attribute",
                new QuerySyntaxException.Range(matcher.start(2), matcher.end(2)), null);
    }
}
```

A page that jsoup cannot read fails with its size and the class of the failure, and jsoup's exception is not the
cause, since its message may show a part of the page:

```java
} catch (IOException | RuntimeException e) {
    throw new QueryException("Error parsing " + (bytes == null ? "no body" : bytes.length + " bytes") + ", "
            + HTML + ": " + e.getClass().getSimpleName());
}
```

### A small language

The template's `lines 1` (`org.example.dc.lines.LinesLanguage`, [Write a plug-in](#write-a-plug-in)) is a whole query
language in one class, its `provides` line and one line of `META-INF/services`. A document is text; as a split,
`lines 'book '` gives each line that starts with the text, and as a value the rest of the first such line:

```java
@Override
public CompiledQuery compile(String text) {
    if (text.isEmpty()) {
        throw new QuerySyntaxException("the start of a line is empty", null, null);
    }
    if (text.contains("\n") || text.contains("\r")) {
        int at = Math.max(text.indexOf('\n'), text.indexOf('\r'));
        throw new QuerySyntaxException("the start of a line holds a line break",
                new QuerySyntaxException.Range(at, at + 1), null);
    }
    return new CompiledQuery() {
        @Override
        public List<?> split(Object document, List<QueryBinding> bindings) {
            return ((String) document).lines().filter(line -> line.startsWith(text)).toList();
        }

        @Override
        public Object value(Object document, List<QueryBinding> bindings) {
            return ((String) document).lines().filter(line -> line.startsWith(text))
                    .map(line -> line.substring(text.length())).findFirst().orElse(null);
        }
    };
}
```

A specification uses it as any other language (the template's `LinesSpecificationTest`):

```dc
specification BOOKS "Every book of the list" {
  uses api 1, lines 1
  topic "books"

  get list "https://books.example.test/list" {
    items lines 'book ' key lines 'book ' {
      store book
    }
  }
}
```

With the plug-in in the server's folder, the same text with an empty query, `items lines ''`, saved as `empty.dc`, is
refused at its place with the language's own words:

```console
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" -H "Content-Type: text/plain" \
    --data-binary @empty.dc http://localhost:19970/specifications/validate
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "query.syntax",
    "address" : "list#0:split",
    "field" : "text",
    "range" : null,
    "line" : 6,
    "column" : 17,
    "message" : "The lines query \"\" does not compile: the start of a line is empty"
  } ]
}
```

### The contract

`QueryLanguageContract` holds that the language says what it is (its name a name of the text; its version, meaning,
what it gives, title, content type and `Accept`, the same each time; `splits()` and `takesBindings()` true of its
queries), that a query is compiled once and runs many times with the same result, that no state is kept between runs,
that a compiled query is safe on many threads, that a syntax error is a `QuerySyntaxException` with its range, and that
a failure at run time is a `QueryException` that shows nothing of the document.

The test gives a document that holds the contract's secret, a value query that finds it, a split query and how many
items it gives, and a text that does not compile with the range of its problem. `css` gives them so:

```java
class CssLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return Css.language();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("<html><body><a class=\"token\" href=\"" + secret + "\">token</a>"
                + "<ul><li>1</li><li>2</li><li>3</li></ul></body></html>");
    }

    @Override
    protected Sample value() {
        return new Sample("a.token::attr(href)", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample("li", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        return new SyntaxError("a::attr( )", new QuerySyntaxException.Range(8, 9));
    }
}
```

The hooks with a default: `failing(secret)` gives a query and a document it fails on, `notADocument(secret)` gives
bytes that are not a document of the language (the contract tries a bare word with the secret as well), and `bound()`
gives a query that reads a binding, with two values and what each gives. A language that cannot fail at run time, or
reads every sequence of bytes, gives none, and the contract then holds that it does not fail. `css` gives neither:
jsoup reads any bytes as HTML, and a selector never fails on a page.

## A provider of functions

A provider of functions gives specifications functions of a deployment's own, called as
`provider.function(argument, ...)` as a value or as `${provider.function(...)}` in a text. It is how a specification
reaches code a deployment writes, such as a scheme of its own for a value of a URL.

### The interface

`FunctionProvider` has `name()`, `version()`, `meaning()` and `functions()`, a map from each function's name to a
`ProvidedFunction`:

| Part of `ProvidedFunction` | What it is |
|---|---|
| `meaning` | What the function does, in one sentence. |
| `arguments` | Its arguments in order, each a `ProvidedFunction.Argument(name, type, meaning)`. |
| `gives` | What it gives, and with which type, in one sentence. |
| `code` | The `ValueFunction`: `Object apply(List<Object> arguments)`. |

The `ArgumentType` of an argument is `TEXT` (the function gets a `String`), `WHOLE_NUMBER` (a `Long`), `BOOLEAN`
(a `Boolean`) or `ANY`. `KEY` is for a signer only; a function never takes one. A name passes the value it holds, as a
query gave it, and a setting that is not set is `null`.

The integration tests' provider `sign` (`io.descoped.dc.integration.functions.TestFunctions`) gives `sign.hmac`:

```java
@Override
public Map<String, ProvidedFunction> functions() {
    Map<String, ProvidedFunction> functions = new LinkedHashMap<>();
    functions.put("hmac", new ProvidedFunction("The text, signed.",
            List.of(new ProvidedFunction.Argument("text", ArgumentType.TEXT, "the text to sign")), "text",
            arguments -> {
                HMAC_CALLS.incrementAndGet();
                return "signed:" + arguments.getFirst();
            }));
    // ...
    return functions;
}
```

and a text calls it in a URL (`FunctionsTest`):

```dc
specification FUNCTIONS "functions" {
  uses api 1, jq 1, sign 1
  topic "functions"

  get page "https://api.example.test/${sign.hmac('x')}/items?page=2" {
  }
}
```

### How dc calls it

- **Before a run** dc checks each call against the provider: a function the provider does not give is
  `function.unknown`, and a call with another number of arguments than the function has is `function.arguments`.
- **In a run** dc calls the function each time it fills in a value that holds the call, on the thread of the step,
  with the values of the arguments in order, in a list the function cannot change. The same function runs on many
  threads at once.
- A value that makes a call is secret, as is what reads it: dc masks it wherever it masks a secret.

### Failures

A function that throws fails the step it is in. The message names the provider, the function and the class of what
was thrown ("The call sign.fail in ... failed with java.lang.IllegalStateException"), never its message, and the
exception is not kept as the cause. A text that needs the value fails the step when the function gives `null`.

### The contract

`FunctionProviderContract` holds that names and arity are known before a run (the provider's and its functions' names
are names of the text, the same each time, and no function takes a `key`), that a function takes its arguments as
given, that a secret it is given, and what it makes of one, is never in a log line or a failure's message, and that a
function is safe on many threads. The test gives a call of each function with the secret in its text arguments, and
says with `Call.failing(...)` which calls fail:

```java
class TestFunctionsContractTest extends FunctionProviderContract {

    @Override
    protected FunctionProvider provider() {
        return new TestFunctions();
    }

    @Override
    protected Call call(String function, String secret) {
        return switch (function) {
            case "hmac" -> Call.of(secret);
            case "fail" -> Call.failing(secret);
            default -> throw new IllegalArgumentException("sign 1 has no function " + function);
        };
    }
}
```

A function that gives a new value each call (a time, a number used once) answers `false` to
`sameForSameArguments(function)`.

## A provider of request signers

A signer adds the headers that sign a request, as a service with a security scheme of its own asks: an HMAC of the
method, the path and the body, a signature with a time and a nonce. Neither a login nor a function can do this, since
neither sees the request as it is sent. A text names a signer as `signed by provider.signer(name = argument, ...)`, in
the block of its source (every request to the origin of the source's URL) or as a line of one request. Where a
signer's arguments and keys may go is in [the language's `api` document](../language/api.md) and
[Security](../user/security.md).

### The interface

`SignerProvider` has `name()`, `version()`, `meaning()` and `signers()`, a map from each signer's name to a
`ProvidedSigner`:

| Part of `ProvidedSigner` | What it is |
|---|---|
| `meaning` | What the signer does, in one sentence. |
| `arguments` | Its arguments, each a `ProvidedFunction.Argument(name, type, meaning)`. A text gives each by its name, every one and no other. |
| `headers` | The names of the headers it adds; at least one, each a token of HTTP. |
| `code` | The `RequestSigner`: `Map<String, String> sign(SignedRequest request, Map<String, Object> arguments)`. |

`SignedRequest` is the request as it will be sent: `method()`, `url()`, `headers()` (every header it sends: the
source's, its login's, its own and those dc adds) and `body()`.

An argument of the type `KEY` names a private key in the worker's secrets provider. The signer gets a `SigningKey`,
which signs bytes and never gives the private key:

| Method of `SigningKey` | What it gives |
|---|---|
| `algorithms()` | The JOSE algorithms the key signs with, among `PS256`, `RS256`, `RS384`, `RS512`, `ES256` and `EdDSA`; never `none` or an HMAC. |
| `algorithm()` | The one to use when nothing asks for another: `RS256` for an RSA key that names none, else the first. |
| `keyId()` | A JWK's `kid`, or the key's JWK thumbprint (RFC 7638, SHA-256). |
| `publicKey()`, `certificates()`, `certificate()` | The public key and its certificate chain, own certificate first. |
| `sign(algorithm, content)` | The signature as JOSE writes it (for ECDSA the two numbers, not DER). |

A key that names its own algorithm (a JWK with `alg`) signs with that one only. The key is read into guarded memory
for each signature and closed when it is made. The integration tests' signer `jws.sign` uses one (shortened from
`TestKeySigners`):

```java
signers.put("sign", new ProvidedSigner("Signs the method, the path with its query and the body with the key's"
        + " algorithm.",
        List.of(new ProvidedFunction.Argument("key", ArgumentType.KEY, "the private key that signs")),
        List.of(KEY_ID, ALG, SIGNATURE),
        (request, arguments) -> {
            SigningKey key = (SigningKey) arguments.get("key");
            String algorithm = key.algorithm();
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put(KEY_ID, key.keyId());
            headers.put(ALG, algorithm);
            headers.put(SIGNATURE, Base64.getUrlEncoder().withoutPadding().encodeToString(key.sign(algorithm,
                    content(request.method(), pathAndQuery(request), request.body()))));
            return headers;
        }));
```

A text that signs every request to its source with the integration tests' `hmac.sha256` (shortened from `SignersTest`):

```dc
specification SIGNED "signed requests" {
  uses api 1, jq 1, hmac 1
  topic "signed"
  source "https://api.example.test" {
    signed by hmac.sha256(keyId = 'sample-key', secret = setting 'hmac.secret')
  }

  get page "/items?page=0" {
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

### How dc calls it

- **Before a run** dc checks each `signed by`: a signer the provider does not give is `signer.unknown`, and a missing
  or unknown argument is `signer.arguments`. A provider whose signer adds no header, a header twice, or a header whose
  name HTTP does not allow, is refused with an error that names it, and no specification is checked or run while it
  is installed (`SignerProviders`).
- **Before each attempt** of the request, once the attempt has its place at the host's [gate](../glossary.md#gate),
  dc calls `sign` with the request as it will be sent and the values of the arguments by their names. A request tried
  again is signed again, so a signature with a time or a nonce is new each time. The headers it gives are added after
  every other header.
- The arguments are secret, and so are the headers the signer adds, whatever their names: dc masks them wherever it
  masks a secret header, and a [dry run](../glossary.md#dry-run) calls no signer and shows each header as masked.
- A request through another fetcher than `http` is never signed ([A fetcher](#a-fetcher)).

### Failures

A signer that throws, gives no header, a header it does not name, or a header without a value, fails the request
before it is sent. The message names the provider and the signer and, for a header, its name: never a value, and of
what was thrown only its class ("The signer hmac.sha256 failed with ...").

### The contract

`SignerProviderContract` holds that names, arguments and headers are known before a run and the same each time, that
a signature adds only the headers the signer names, each with a value, and leaves the request and the arguments as
they were, that a key is used to sign and never shown (its text and its private key, as PKCS#8 in Base64 and as its
scalar in hex and Base64url, are in no header, log line or message), that the arguments and the headers are never in
a log line or a message, and that a signer is safe on many threads.

The hook `signing(signer, secret, key)` gives the arguments of each signer: the secret for each text argument, and the
contract's key (an EC key on P-256, `ContractKey`) for each `key` argument. `Signing.failing(...)` marks a signer that
fails for every request.

```java
class TestKeySignersContractTest extends SignerProviderContract {

    @Override
    protected SignerProvider provider() {
        return new TestKeySigners();
    }

    @Override
    protected Signing signing(String signer, String secret, SigningKey key) {
        return Signing.of(Map.of("key", key));
    }
}
```

## A fetcher

A [fetcher](../glossary.md#fetcher) gets the answer of a request. dc's own, `http`, sends it with `java.net.http`; it
is part of `api 1` and never named. A fetcher provider gives dc a way to reach what `java.net.http` cannot, such as a
page that a browser renders. A request or a feed names it with `fetch with name(option = value, ...)`, and a crawl
takes the same line for its HTML pages. A fetcher gives documents. It never writes the stream, and never decides
scope, order or what is seen: which requests are made, their headers, where they go, the limits of the host, the
attempts and their waits, and what is stored stay dc's.

### The interface

`FetcherProvider`:

| Method | What it does |
|---|---|
| `name()`, `version()`, `meaning()` | The feature. |
| `options()` | The options it takes, in order, each a `FetcherOption(name, type, meaning, required)`. |
| `check(options)` | What else is wrong with the options a text writes, each problem a sentence that names the option and never its value. By default nothing. |
| `sessions()` | Whether its fetchers open browser sessions for a journey. By default `false`. |
| `open(context)` | The `Fetcher` of one run. |

`Fetcher` is `AutoCloseable`:

| Method | What it does |
|---|---|
| `fetch(request)` | Fetches one attempt of a request and gives a `Fetched`. Throws `IOException` when the fetch fails, `InterruptedException` when the thread is interrupted. |
| `session(request)` | Opens a browser session for a journey ([A journey's session](#a-journeys-session)). By default it throws `UnsupportedOperationException`. |
| `close()` | Closes the fetcher and what it holds. By default nothing. |

A fetcher that answers a request from a folder of files, and gives no status, is small enough to show here. Its one
option names the folder, and its check refuses a folder that is not there:

```java
@Override
public List<FetcherOption> options() {
    return List.of(new FetcherOption(ROOT, ArgumentType.TEXT, "the folder the files are read from", true));
}

@Override
public List<String> check(Map<String, Object> options) {
    if (options.get(ROOT) instanceof String root && !Files.isDirectory(Path.of(root))) {
        return List.of("the option root names no folder");
    }
    return List.of();
}
```

### How dc calls it

- **Before a run** dc checks each `fetch with`: a fetcher dc does not have, or `http` named, is `fetch.unknown`. A
  required option left out, an option the fetcher does not take, and a value of another type than the option's are
  `fetch.options`, together with what `check` finds. `check` is given only the values the text writes (a text, a whole
  number or a boolean); an option given as a name or a setting is not in the map, since only the run knows its value.
  dc calls `check` only when the options pass its own checks. A request through a fetcher that names a login or a
  signer, goes to a source that has a signer, or has a secret header of its own is `fetch.credentials`, and the
  check refuses the text: no secret goes to a fetcher, which may make requests of its own. Such a request runs only
  without `fetch with`, through `http`.
- **Once a run.** dc opens the fetcher with `open(context)` the first time a request of the run fetches through it,
  and closes it when the run ends, whatever the end (`RunFetchers`). Two runs at once each have their own. A provider
  that throws from `open` fails the request at once, with no more attempts, and every later request of the run
  through it, without opening it again. A provider keeps what outlives runs itself: the `browser` provider keeps its
  pools of browser slots for the process and hands each run's fetcher a pool.
- **Each attempt** is a `FetchRequest`: `method()`, `url()`, `headers()`, `body()`, `options()` (the values of the
  options by their names) and `attempt()` (from 1). dc calls `fetch` on a virtual thread of its own, named
  `dc-fetch-<name>`, and the items of a run fetch at once, so `fetch` runs on several threads at the same time.
- **A timeout.** An attempt that takes longer than `context.timeout()` (`data.collector.http.request-timeout`)
  is cancelled by interrupting its thread. The fetcher stops and throws. The attempt counts as failed, and the file of
  an answer that comes after is deleted.
- **The headers** of a request are its own `header` lines, its body's `Content-Type` and the headers dc adds where the
  text sets none (`User-Agent`, `Accept`, `Accept-Language`). They never include the source's or the worker's headers,
  a login's, a signature or any secret header, and no `Accept-Encoding`. A fetcher sends them only to the origin of
  the request's URL, never with a request of its own to another origin.
- **No redirect is followed.** A fetcher gives a redirect as its answer, with its status and its `Location`. dc follows
  it, one hop at a time, with the same fetcher, under the [host limiter](../glossary.md#host-limiter), the origins of
  the credentials and the [address guard](../glossary.md#address-guard). A `Fetched` whose final URL differs from the
  request's is checked as a hop of a redirect.
- **No secret goes through a fetcher.** A request through a provider's fetcher has no login and no signer, since a
  fetcher may make requests of its own that dc cannot sign. A [dry run](../glossary.md#dry-run) calls no fetcher.

### What a fetch gives

`Fetched` is made with `Fetched.bytes(...)` or `Fetched.file(...)`:

| Part | What it is |
|---|---|
| `finalUrl` | The URL the fetch ended at: the request's, or one a page's script led to. dc stores and shows one at another origin than the request's by its origin alone, but for a crawl's request. |
| `status` | The status the source gave, or `OptionalInt.empty()`. A fetch without a status is a success: `accept`, `retry while`, a busy source's wait and a login's `401` act only on a fetch with one. |
| `headers` | The headers of the answer. |
| `contentType` | The content type of the body, or `null`: dc then takes the `Content-Type` header, or else `application/octet-stream`. |
| the body | Bytes, or a file that is handed to dc. dc reads it, moves what it needs and deletes it. The file is one only its owner can read. |
| `details` | What the fetcher reports of the fetch, by name, as text. The manifest writes them under `fetch-info`. |

The body is the document itself. dc decodes a content coding only for `http`, so a fetcher that speaks HTTP asks for
the codings it can decode and decodes them. dc stores a body from a fetcher as it stores `http`'s, and reads its kind
the same way. The manifest of a document from another fetcher has `fetch-info` (the fetcher's name, the final URL, the
status when there is one, and the details) in place of `http-info`. The record is `FetchInfo`.

The fetcher of a folder of files gives a body as bytes, no status, and the file's path in the details:

```java
return Fetched.bytes(request.url(), OptionalInt.empty(), Map.of("Content-Type", List.of(contentType)),
        contentType, Files.readAllBytes(file), Map.of("path", root.relativize(file).toString()));
```

### Requests of its own

`FetcherContext` is what a fetcher is opened with, once a run:

| Method | What it gives |
|---|---|
| `timeout()` | How long an attempt may take before dc interrupts it. |
| `userAgent()` | The `User-Agent` of dc's requests, which a fetcher sends with requests of its own too. |
| `maxBodyBytes()` | The most bytes of a body dc takes (`data.collector.http.max-body-bytes`). |
| `mayReach(url)` | dc's address guard for a request the fetcher makes of its own. |
| `admit(page, url, method, within)` | dc's host limiter for a request the fetcher makes of its own: an `AdmittedRequest`, or an `AdmissionRefusedException`. |
| `configuration(key)` | A value of the worker's configuration, from which a fetcher reads keys of its own. |

A request dc gives the fetcher has passed the guard already. A request the fetcher makes of its own does not: a
sub-resource a page asks for, a frame, a hop of a redirect inside a browser. Before each one the fetcher asks
`mayReach(url)`, which refuses a URL that is not `http` or `https`, a host that is a loopback, private, link-local,
shared or metadata address, and a name that resolves to one or does not resolve, unless the operator allows the
address (`data.collector.http.allowed-addresses`) or the text writes the host. The name is resolved on the thread
that asks: an engine that resolves it again on its own must refuse those addresses too. The `browser` fetcher lets a
page's sub-requests go to the page's own origin, which dc reached for the document, and asks the guard for every
other:

```java
private boolean reachable(String url) {
    URI uri;
    try {
        uri = new URI(url);
    } catch (URISyntaxException _) {
        return false;
    }
    return origin.equals(origin(uri)) || context.mayReach(uri);
}
```

Once it may go, such a request waits for dc's host limiter, as dc's own requests do: `admit(page, url, method,
within)` returns when the limiter of the URL's host lets it start. `page` is the `FetchRequest` dc gave the fetcher,
whose attempt holds a place at its host: a request to that host runs under the page's place and takes no place of
`at most n at once`, so a page under `at most 1 at once` never waits for itself; a request to another host takes a
place there. Every request counts against the spacing, the budgets (by its `cost` line, its path too), a pause and a
block, and waits at most `within`, what is left of the attempt's time: one whose start would come later is refused
at once. A refusal, `AdmissionRefusedException` with its `reason()` (`BLOCKED`, `BUDGET_SPENT`, `LATE`), means the
request is not sent; the fetcher fails it where it was asked for and goes on. The `AdmittedRequest` gives the place
back with the answer, `answered(status, headers, body)` (the body only when `readsBody()` says a cost line reads it;
`false` back means the answer is a block, which the fetcher fails), with `failed()` for a connection that failed, or
with `close()` for a request given up, and the fetcher gives back each one before its fetch returns. A fetcher that
handles events on one thread, as the `browser` fetcher does, waits for each admission on a thread of its own and
hands the result back to that thread, so a wait never holds up the page. The kit's `FetcherContract` holds it:
`makesRequestsOfItsOwn()` says whether a fetcher makes such requests, and one that does is given a page that asks for
a script (`Ask.OWN`). A context of a test gives `RequestAdmission.UNLIMITED`, which admits every request at once.

A fetcher that reads more of a document than `maxBodyBytes()` stops and throws `BodyTooLargeException`. dc fails the
request as it fails `http`'s body over the most (`response.too-large`) and does not try it again.

A value of the configuration and an option may be secret. A fetcher reads the keys it needs (the `browser` fetcher
reads `data.collector.browser.endpoints` and its neighbours) and never logs a value. Its keys are listed in
[Configuration](../user/configuration.md).

### Failures of a fetch

A fetch that fails throws an `IOException`. The attempt counts as failed, and dc tries it again while attempts are
left. dc logs the class of every failure of a fetch and of each cause, never a message, which may hold a URL's query
or a part of a document. So that an operator can see why an attempt failed, a fetcher throws
`FetchFailedException(reason)`, whose reason it writes itself: its own words and the names it chose (a key of the
configuration, a status, the class of an exception), never a URL's path or query, a part of a document, a value of
the configuration or another library's message. dc logs that reason beside the class, at most 300 characters of it
(`RequestSender.failure`). The `browser` fetcher does so:

```java
if (pool == null) {
    throw new FetchFailedException(BrowserSettings.ENDPOINTS + " names no Lightpanda to render a page in");
}
if (!"GET".equals(request.method())) {
    throw new FetchFailedException("The browser renders a GET only; a " + request.method() + " is sent through http");
}
```

A provider that cannot open a fetcher throws an unchecked exception from `open`. dc reports it by its class only
("The fetcher browser could not be opened: it failed with java.lang.IllegalArgumentException"), so a provider that
wants the operator to see the reason logs it first, by the key it concerns and never the value, as
`BrowserFetcherProvider.open` does.

### A journey's session

A [journey](../glossary.md#journey) runs a login in a real browser. A fetcher whose provider answers `true` to
`sessions()` opens a `Session` for it with `Fetcher.session(SessionRequest)`. A journey through a fetcher that offers
none is refused before the run (`journey.no-sessions`). The `browser` fetcher opens sessions with
`engine = 'chromium'`, in a Chromium of its own behind the operator's egress proxy (`ChromiumSession`).

`SessionRequest` has the URL the session opens first, the values of the options, and, for a login of the
authorization code grant, a `SessionRedirect`: the client's redirect URI and the state of the pushed request, which the
session catches before it leaves the browser. A `Session` takes the journey's steps one at a time:

| Method | What it does |
|---|---|
| `go(url)` | Opens a URL in the top document and waits until the page has loaded. |
| `type(selector, secret)` | Types a `SecretInput` into the first element the CSS selector matches in the top document. |
| `click(selector)` | Clicks the first element the selector matches. |
| `select(selector, value)` | Chooses the option of a value in a `select` element. |
| `waitFor(until, upTo)` | Waits until the page matches a `SessionWait` (`Url`, `Text` or `Element`), at most a time. |
| `waitForRedirect(upTo)` | Gives the URL of the redirect the request names, caught before it left the browser. |
| `page()` | The HTML of the top document as a `Fetched`, without a status, of the type `text/html`. |
| `cookies(origins)` | The cookies the browser would send to any of the origins. |
| `close()` | Closes the session and its browser. |

How dc calls a session:

- dc runs every step on one thread of the journey's own, the same for each step, under its deadline: the opening
  under twice the time of an attempt, a wait under its bound, the others under the time of an attempt. dc interrupts a
  step past its deadline; the session stops and throws.
- dc closes the session when the page and the cookies are read, or the journey failed. The close may come from
  another thread while a step that did not stop at its interrupt is still in a method. The close then ends that
  method too.
- A session asks `context.mayReach(url)` before every URL it opens itself (the first and each `go`). The browser
  follows its own redirects and loads what a page asks for; those are held by the operator's egress filter around the
  browser, and a provider opens no session when the operator gave none.

What a session must keep:

- **A secret stays off the heap.** `SecretInput.withSegment(workspace, action)` gives the secret's bytes in UTF-8 as a
  read-only `MemorySegment` of guarded memory, with a writable workspace beside it, for the length of the call. The
  session builds the message it sends in the workspace and writes it from there, and keeps no copy of either.
- **A secret goes only where it may.** A session types only into a field of the top document; it does not look into
  a frame. Before it types, it focuses the field and asks `SecretInput.mayGoTo(origin)` of the origin of the top
  document, and types nothing when it is not one the operator binds the secret to. After it typed, it checks that the
  document, its origin and the focused field are still the ones it checked, and fails when one is not.
- **No page typed into is read.** Once a session has typed, it gives the page and the cookies only when the top
  document is another than the one it typed into, since a script of that page may copy what was typed.
- **Nothing is recorded.** A session never logs, or puts in a message, a URL, a selector, a value, a page's content, a
  cookie, or what the browser reports of its traffic and its console.
- **One redirect is stopped.** A session that has a `SessionRedirect` asks the browser to show it the requests to that
  URL alone, catches a `GET` of a document that `SessionRedirect.isIt(url)` matches, and fails every other request it
  is shown. `SessionRedirect.pattern()` gives the pattern as Chromium's `Fetch.enable` matches it. The URL caught is
  secret.

How dc checks the steps of a journey, and what the operator must set for one, is in [Logins](../user/logins.md).

### The contract

`FetcherContract` fetches from a `ContractSite` of its own (two origins on this machine and a folder) as dc calls a
fetcher: it opens one per run with a `FetcherContext`, gives each attempt on a thread of its own, interrupts that
thread at the timeout, and closes the fetcher when the run ends. It holds:

- `open` and `close` once a run: two runs at once each have their own, opening one sends nothing, and closing one
  leaves the other at work;
- a body as bytes or a file, never both; a file only its owner can read, and still there after the fetcher is closed
  until dc deletes it;
- a timeout honoured, and an interrupt answered with an `InterruptedException` or the thread's interrupt kept;
- no redirect followed, and the request's headers only to the request's origin;
- a secret header never in a log line, a failure's message, the details or the text of what is fetched;
- what is fetched has what dc and the manifest read;
- for a fetcher that makes requests of its own, that it asks dc to admit each before it sends it, tells its answer,
  gives its place back before the fetch returns, and sends none dc refuses;
- for a provider that offers sessions, that a session types a secret only where it may go, reads it once on the thread
  that typed, gives neither the page nor the cookies of the document it typed into, and catches its redirect before
  the browser sends it.

The hook `options(ask, site)` gives the options that make the fetcher answer as each test asks (`Ask.PAGE`, `FILE`,
`SLOW`, `FAIL`, `REDIRECT`, `OWN`), or empty when it cannot. `sendsRequests()` says whether the fetcher sends a
request to the URL's origin (a fetcher of a folder of files does not). `makesRequestsOfItsOwn()` says whether it
makes requests of its own, as a browser does for a page's script ([Requests of its own](#requests-of-its-own)).
`configuration()` gives the keys a run gives the fetcher, such as a browser's endpoint. `sessionOptions(site)` gives
the options of a session at the site's session pages, and
`sessionsTypeNothing()` says why a provider's sessions type nothing (a test's double that runs no browser). The
`browser` fetcher runs its contract against scripted browsers of its own tests (`ScriptedBrowser`, `ScriptedChromium`,
in its tests' package `simulator`, which the journeys of the integration tests take from its test jar):

```java
@Override
protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
    return ask == Ask.FILE ? Optional.empty() : Optional.of(Map.of());
}

@Override
protected boolean sendsRequests() {
    return true;
}

@Override
protected boolean makesRequestsOfItsOwn() {
    return true;
}

@Override
protected Map<String, String> configuration() {
    return Map.of(BrowserSettings.ENDPOINTS, browser.endpoint().toString(),
            BrowserSettings.CHROMIUM_ENDPOINTS, chromium.endpoint().toString(),
            BrowserSettings.CHROMIUM_EGRESS, "http://egress.test:3128");
}
```

The contract's site answers without a content coding, so no test of it holds that a fetcher decodes one.

## A connector

A connector reads one product's API in words of its own: the function of a specification is the connector's, and
its block holds lines of the connector's words. It is a feature of the language, named on the `uses` line. It runs as
a walk: the connector decides what to ask its source next and what to keep, and dc sends every request, writes the
stream and its page topic, and keeps the walk's state. A specification with a connector has it as its one function,
beside its logins (`connector.not-alone`), and has a source (`connector.no-source`).

### The interface

```java
public interface ConnectorProvider {
    String name();
    FeatureVersion version();
    String title();
    String meaning();
    FeatureGrammar grammar();
    default List<Problem> check(Connector connector) { return List.of(); }
    Walk walk(Connector connector);
}
```

### A connector's words

`grammar()` gives the connector's words as data (`io.descoped.dc.api.grammar`), which dc maps to the tables of the
language: one grammar reads every connector, and a connector brings no code that parses. dc makes its function word
itself, the connector's name followed by the function's id, and the block it opens.

| Type | What it is |
|---|---|
| `Block` | A block of the connector: the first is its function's, named as the connector; every other is named `<name>-<block>`. Its sections, in the order its lines stand, and the group of words it has one of at least. |
| `Word` | A word of a block: its section (`order`), whether the block must have it or may have it more than once, the words it excludes, its default, its meaning, its codes and the minor it came in (`since`), and the `Part`s that follow it. |
| `Part` | `Keyword`, `Sign` (`=`, `(` or `)`), `Slot` (a value of a `SlotKind`: `name`, `data-name`, `string`, `number`, `duration`, `value` or `login`, with a name the connector reads it by), `Option`, `Choice`, `Repeat` (separated by `,`) and `Opens`, a block of the connector, the last part. |
| `Taken` | A word of dc's the connector's block takes: today only `auth`'s login line (`TakenWord.AUTH`). |
| `Code` | A code of the connector's, `<name>.<words>`: one its own check gives, or one its walk gives when its source starts a part over (`WalkContext.restarted`). |

The language holds the words to rules that let one grammar read them by the next token alone
([Connectors](../language/README.md#connectors)). A connector's own words stand in its blocks only, so they may be
words of another feature; its name is a name of the whole language, and the server refuses a plug-in whose connector
breaks a rule or takes a name the language has.

A text's lines reach the connector as the model's `Connector`: its logins (`Connector.logins()`, the `auth` line's
first, then each login slot's in the order of the text), and its lines as a tree of `Line`s, each with its word, its
`Field`s by the names of the slots (`Name`, `Text` with a `Value` that dc fills, `Number`, `Time` and `Login`), the
marks of the options and alternatives written (their first keyword or sign), and the lines of the block it opens.
`Line` reads a field by its slot's name: `name(slot)`, `text(slot)`, `number(slot)`, `duration(slot)`,
`login(slot)`, and `lines(word)` for the lines under it.

### More than one login

A source may need more than one credential: Microsoft Graph takes a token for Graph, while SharePoint's own REST API,
on the tenant's host, takes only a token whose audience is that host. The block's `auth` line names the login of
every request; a word of the connector may name another, for what the word says it is for, in a slot of the kind
`login` (`SlotKind.LOGIN`). Its value is the name of a login the specification declares, read with `line.login(slot)`.
`sharepoint 1` reads the role assignments of the sites, lists and list items with a word of its own,
`site-permissions`, with a second login whose issuer gives a token for the tenant's host and which lists that host with
`for` (shortened from the plug-in's `specs/sharepoint.dc`, where the second login and the `site-permissions` line are
comments until an operator binds the login's certificate):

```dc
auth entra oauth {
  issuer "https://login.microsoftonline.com/${tenant}/v2.0"
  client id setting 'entra.clientId'
  client secret "sharepoint-client-secret"
  grant client credentials
  scope "https://graph.microsoft.com/.default"
}

auth sharepoint-rest oauth {
  issuer "https://login.microsoftonline.com/${tenant}/v2.0"
  client id setting 'entra.clientId'
  client certificate "sharepoint-certificate"
  audience token endpoint
  grant client credentials
  scope "https://contoso.sharepoint.com/.default"
  for "https://contoso.sharepoint.com"
}

sharepoint contoso {
  auth entra
  sites all
  site-permissions items with auth sharepoint-rest
}
```

The walk sends an ask with that login by the name the text wrote, `Ask.get(url).withLogin(line.login("login"))`, and
every other ask with the block's. The source's credential is the block's login: an ask with it, or with none, goes to
a path after the source's URL, the source's origin or one the block's login lists with `for`. An ask with another login
goes only to an origin that login lists with `for`, never to the source's, so a token for SharePoint's REST API never
reaches Graph; anywhere else it fails the run before it is sent (`connector.origin`). dc holds an ask with a login to
every other rule of that login too: its session, a `401` that renews that login alone, the address guard, the limits of
the host and the redirects. An ask that names a login the block does not name fails the run (`connector.login`). A
connector with a slot of the kind `login` builds on `auth`, so a text that writes one names `auth` on its `uses` line;
dc refuses a slot that names a login the specification does not have (`connector.unknown-login`), a slot that names a
login other than the block's own which lists no origin with `for` (`connector.login-origins`), and, in a model built
in code, a login in another slot or a slot of the kind `login` that holds no login (`connector.login-slot`). An
operator meets these rules in [The connector's logins](../user/connectors.md#the-connectors-logins).

A slot that may hold a value of the operator's configuration (a `setting '...'` or a call) is made with
`Part.hidden`: the connector keeps such a value secret wherever it goes, never in a message and never in a log. In any
other slot dc refuses a setting or a call (`connector.hidden-value`), and in every slot a `secret '...'`
(`connector.secret`): a connector's credentials are its login's, which dc applies.

### How dc calls it

dc reads each provider once, through `Providers`, when it makes the language: its name, version, title, meaning and
words. When it checks a specification, after its own checks of the connector's values, it calls `check` with the
model's `Connector`. Each `Problem` names one of the very `Line`s it was given (dc finds its place by the line
itself; `connector.unknown-line` otherwise), a slot or none, one of the codes its words declare
(`connector.unknown-code` otherwise) and a message that names the slot and never its value. dc gives each problem at
its place in the text. A check that throws, or gives no list, is a diagnostic at the function
(`connector.check-failed`), with the class of the failure alone.

### A connector's run

`walk(connector)` gives the run of a function of the connector, a `Walk` (`io.descoped.dc.api.connector`), which dc
calls once a run with a `WalkContext` and which returns when the pass it walks has ended:

```java
public interface Walk {
    void run(WalkContext context) throws InterruptedException;
}
```

The walk decides what to ask next and what to keep. Everything else is dc's: it sends every request, with the login
of the block or the one the ask names, the source's headers and its signer at the source's origin, the limits of the
host, the address guard and the redirects; it writes the stream and its page topic; and the walk never sees a token,
a secret, the HTTP client or the content store. What the walk asks of dc:

| Call | What it does |
|---|---|
| `fill(value)` | The text of a value of the block, as dc fills a value of its own words: a template's names, and a setting or a call in a hidden slot. Only the values of the block the connector was given. dc remembers the text of a setting or a call: wherever the walk puts it in the URL or a header of an ask, a log, a message and the manifest show it masked, as they show a request function's. |
| `send(ask)` | Sends an `Ask` (`GET`, `HEAD` or `POST`, a URL, headers of its own, a body for a `POST`) and gives the `Answer` at the end of its redirects: status, headers without the cookies the source sets, body and `FetchInfo`. It goes with the block's login, or with another login of the block the ask names (`Ask.withLogin`; one the block does not name, `connector.login`). With the block's login, or none, the URL is a path after the source's URL, or an absolute URL at the source's origin or one the login lists with `for`; with another login, only an absolute URL at an origin that login lists with `for`, never the source's (`connector.origin`). No header may carry a credential: `Authorization`, `Proxy-Authorization`, `Cookie`, a header the configuration masks, and those dc or the HTTP client sets itself (`Content-Type` among them: a `POST`'s is the one `Ask.post` gives with the body) are refused (`connector.header`). The answer's `body()` is a copy. A `401` with a login renews that login alone; a `429`, a `5xx` and no answer are dc's to wait for and send again, within the host's retry budget, and then fail the run; every other answer is the walk's. |
| `download(ask)` | Sends an `Ask` as `send` does, with the body written to a temporary file of dc's, at most `data.collector.http.max-stream-bytes`, as the file of an item stream is; a larger body fails the run (`response.too-large`). The `Download` gives its status, headers, `FetchInfo` and size, and the body in parts of at most `maxBodyBytes()`, each an `Answer` a place stores with `document`: a document larger than one message is stored at places of its own, one after the other. Close it to delete the file. |
| `expect(position)` | Asks for the next place in the stream, a `StreamSlot`, after every place asked for before it. The walk fills it (`entry` with a record of an answer, `document` with an answer's body, `record` with a JSON of its own) and finishes it (`done`) in any order and on any thread; dc publishes the places in the order they were asked for. A position is at most the store's most bytes (`connector.position`); a batch holds at most 10 000 places (`connector.batch`). A position is written once in a pass, at its first place: a place at a position asked for before in this run stores nothing, is no entry of the task's limit, and says so (`repeated()`), so the walk fetches nothing for it. A position a run before wrote in the pass is not repeated: dc gives the place as it was then and does not write it twice, and the walk does what it did then, so the places after it come in the same order. |
| `commit(changes)` | Commits the batch, the places asked for since the last commit, with the parts of the state it changed (`PartChanges`: puts, each a JSON state, and removes). dc writes a `walk` record after the batch's entries. A part's key is 1 to 200 printable ASCII characters, no space and no `@` (`connector.part`); a state is JSON of at most 64 KiB, the changes of a commit at most 1 MiB (`connector.state`). |
| `restarted(part, code)` | The source refused what a part's state asked for, and the walk lists the part again from its start. The code is one the connector's words declare (`connector.unknown-code`); the next `walk` record names the part and the code. dc writes no position again that the part wrote in the pass, nor one of the batches not yet written. |
| `state()` | The pass, whether an earlier run began it (`resumed`), and each part as the last commit left it (`WalkState`). |
| `tasks()` | A group of work at once (`WalkTasks`): each piece on a virtual thread of dc's, which waits for a place of the run (`data.collector.worker.threads`) before its work starts; the first piece that fails cancels the others, and a stop of the run cancels every piece. The walk closes each group it makes: one left open when the walk, or the piece of work that made it, ends is closed by dc, which cancels what it still runs, and fails the run (`connector.open-group`). |
| `maxBodyBytes()` | The most bytes of a body dc stores: the least of `data.collector.http.max-body-bytes` and what one message of the store holds. A larger document is downloaded (`download`) and stored in parts. |
| `configuration(key)` | A key of the connector's own, `data.collector.connector.<name>.<key>`, and no other. |
| `check()` | Throws when the run was stopped. |

`expect`, `commit` and `restarted` are called on the thread that runs the walk only (`connector.thread`); a walk that
returns with a place not done fails the run (`connector.open-slot`). A refusal of dc's fails the run with its code; the
walk lets it pass. A refusal, and the task's limit of entries, stop the walk for good: every call after it throws it
again, and when the walk returns, even after it caught one, the run ends with it (the limit as the end of the run, the
pass going on in the next), before a checkpoint or the end of the pass is written. A walk that meets what it cannot
go on from throws a `WalkFailedException` with a reason of its own, which dc logs as it is, so the reason names what
went wrong and never a value.

**The state and the stream.** A part is a unit of the walk with a small JSON state of its own, such as a drive with
the link of its next page; its key is made of ids and hashes, since the page topic keeps it. A run that stops goes on
from the last commit: the walk is given the state of that commit, asks for the batch after it again, and dc writes no
position of it that the stopped run wrote. So a pass writes each position once, however often it is stopped. The walk
makes a position unique across the parts of a pass: a part's id goes into a position wherever the source gives one
event in more than one part. A position that a later pass gives again is written again, by dc's rule. When the walk
returns, dc writes a checkpoint of every part and the end of the pass, and the next run starts a new pass with the
state the walk left. The records are in [the engine](engine.md#a-connectors-walk).

The connector `sharepoint 1` (data-collector-connector-sharepoint) is a whole connector on the plug-in API alone and
Jackson. Its walk (`TenantWalk`) finds the sites and walks each in the order of its id: the site's record, each of its
drives and lists by its delta link page by page, then its pages. A site, a drive, a list, a site's pages and each page
are parts, whose state is a hash or a delta link that a later pass goes on from, committed in steps of 64 parts. When
Graph answers a delta link `410`, a drive's delta is asked for the changes since ten minutes before the pass of its link
began, by Graph's clock; when that is refused too, or for a list's delta, the part is listed again from its start and
told with `restarted` (`sharepoint.resync`). With `site-permissions` it reads who has access through SharePoint's REST
API with the second login its line names. Its words and their rules are in its reference,
[`sharepoint 1`](../../plugins/connector-sharepoint/docs/sharepoint.md). Its tests run it on the test kit alone,
against dc's simulators of a tenant of Microsoft Graph and its Entra ID login (`simulators/graph`, `simulators/entra`).

### The contracts

`ConnectorGrammarContract` and `ConnectorContract` are in `data-collector-testkit`, package
`io.descoped.dc.testkit.connector`, since they read, check and run texts with dc. The connector's tests have them on
their path, registered as a deployment registers it.

`ConnectorGrammarContract` holds its words. The hooks: `provider()`; `texts()`, specifications that together use
every word, option, alternative and taken word; `refused()`, a text for each code its check gives; `walkCodes()`, the
codes its walk gives and its check never does; `documents()`, the documents of its feature, in the module's `docs`
by default ([The documents of a plug-in's feature](#the-documents-of-a-plug-ins-feature)); `earlierDocuments()`, the
JSON documents of the earlier minors of its major; `loggers()`.

The test connector `catalog 1` has its golden document in
`data-collector-testkit/src/test/resources/language/catalog-1.json`, which the contract's test writes beside its
reference and grammar (`documents()`, `-Dgolden.update=true`). `ConnectorsDocumentTest` of the integration tests holds
the document a deployment's server gives, from the connector dc installs, to that one file.

| Test | Holds |
|---|---|
| `itsGrammarIsAcceptedBesideDcs` | the language dc has includes the connector, of the kind `connector`, its function word its name, built on `api` |
| `itsDocumentsAreWrittenFromItsTables` | its JSON document has the form of `feature.schema.json`, and it, its reference and its TextMate grammar are as its tables write them |
| `theTextsUseEveryWord` | the texts use every word, option, alternative and taken word |
| `eachTextReadsAndPrintsBack` | each text reads with no diagnostic, prints with none in the formatter's layout, and reads back to the same model |
| `eachTextIsChecked` | the check gives no error |
| `everyCodeIsGiven` | each code of its words but its walk's is given by its text, at a line of the connector, and its check gives no other |
| `conflictsAreRefused` | its words under a name the language has (`crawl`, `topic`, `items`, `if`, an installed feature), with a function's block not named after it, or twice, are refused (`SpecificationCheck.language(connectors)`) |
| `secretsAndSettingsStayDcs` | in each value slot a secret gives `connector.secret`, and a setting `connector.hidden-value` unless the slot is hidden |
| `noValueInAMessageOrALog` | a random text in every value slot is in no diagnostic, no problem and no line it logs |
| `aLoginSlotNamesALoginOfTheSpecification` | each slot of the kind `login` the texts write, given a login the specification does not have, gives `connector.unknown-login` |
| `aMinorOnlyAdds` | every word of an earlier minor is kept with its parts, and a new word comes in a later minor |
| `itChangesNoOtherText` | texts of dc's built-in features read the same with the connector and without |

`ConnectorContract` holds its run, on dc's engine through the test kit, against a source the test answers at
`https://source.test` (`SpecificationCase.ORIGIN`), which a case of its own serves (`SpecificationCase.open()`). The
hooks: `provider()`; `text()`, a specification with one function of the connector that writes two entries at least;
`layOut()`, which lays the source out anew, as before its first pass; `answer(request)`, the source's answer;
`change()`, a change of the source after a pass; `answerHeaders(request)`, the headers of the answer besides its
content type, such as a redirect's `Location`; `origins()`, other origins the source answers at, such as the host a
download is redirected to; `logins()`, the `oauth` logins the text declares, each a `Login` of the name of its secret
(a client secret, or a key as `sharepoint`'s test gives), the secret, and the `OAuthIssuer` that takes it, which the
case serves on an origin of its own, which no other issuer and not the source has, with the secret bound to it
(`tokenPrefix` tells two issuers' tokens apart); `settings()`, the configuration keys the text reads, with their
values; `incremental()`, `false` for a connector whose source cannot tell what changed; `loggers()`, the connector's
package, dc's engine and dc's connectors (`io.descoped.dc.core.engine` and `io.descoped.dc.core.connector`, where a
walk's lines are logged) by default. The test connector `catalog 1` holds the contract with two logins: the block's, and
`pages with auth reader at "https://pages.test"` for the pages of the books, at an origin the reader's login lists.
The two tests of a stopped run first run the text once with nothing in the way, which must send each request once: a
place that repeats a position of the pass fetches nothing again.

| Test | Holds |
|---|---|
| `aRunStoppedAnywhereAndTheRunAfterWriteEachPositionOnce` | a run stopped by a refused publish, at up to 12 positions over the stream, and the run after it write the stream of one run, each position once (`StreamGuarantees`) |
| `aRunStoppedWhenAskedEndsAndTheRunAfterCompletesTheStream` | a run stopped after its first entry ends, and the run after it completes the stream |
| `theStreamIsTheSameOnOnePlaceAndOnFour` | the stream on one place of the run is the stream on four |
| `aLaterPassWritesWhatChanged` | after `change()`, the next pass writes each position once and, when incremental, something and no position of the first pass; a pass with nothing changed writes nothing |
| `noValueOfASettingIsInAPositionThePageTopicOrALog` | no value of `settings()` is in a position, a record of the page topic or a line logged |
| `noTokenOfALoginIsInTheStreamThePageTopicOrALog` | each login of `logins()` gave a token, and no token and no client secret is in a position, a message of the topic or its page topic (the manifests among them) or a line logged |

## A content store

A [content store](../glossary.md#content-store) is where the engine buffers the documents of each
[position](../glossary.md#position) and publishes them to a [topic](../glossary.md#topic). dc has two: `rawdata`,
which writes rawdata-client topics, optionally encrypted, and `discarding`, which behaves as `rawdata` does and drops
the content. A worker built without `data.collector.content.store` uses `discarding`. The server opens one store, of the
provider `data.collector.content.store` names, for all its tasks.

### The interfaces

`ContentStoreProvider` makes the store:

| Method | What it does |
|---|---|
| `name()` | The name dc chooses the provider by, unique among content stores. |
| `configurationKeys()` | The keys it requires. `open` checks each is there before it calls `initialize`. By default none. |
| `initialize(configuration)` | Makes the store from an unmodifiable map of the configuration. |
| `initializeBeside(configuration, purpose)` | Makes a store that works beside another made from the same configuration, in the same process, such as the recovery's (`purpose` `recovery`): on the same storage, with what two stores may not share given apart. By default `initialize(configuration)`. `rawdata` buffers its writes in `local-temp-folder` with `-` and the purpose after it. |
| `open(name, configuration)` | A static method: the store of the provider of a name. |
| `openBeside(name, purpose, configuration)` | A static method: the store beside, of the provider of a name. The purpose is lower case words joined by `-`. |

A store extends `BufferingContentStore`, which does what every store does the same way: it buffers the documents of a
position until it is published, checks what it is given (topic names with `ContentTopics`, the limits of a publish with
`ContentStoreLimits`), counts it for the health monitor, reads a topic back, and hands a published position to its
content stream. A provider gives the stream, a `ContentStream` with a `ContentStreamProducer` and a
`ContentStreamConsumer` per topic, and, when it changes the content on the way to the stream, overrides
`stored(topic, position, contentKey, content)` and its inverse `given(...)`. The `discarding` store is the whole
pattern:

```java
public class DiscardingContentStore extends BufferingContentStore {

    private final DiscardingContentStream contentStream;

    public DiscardingContentStore(ContentStoreLimits limits) {
        super(limits);
        this.contentStream = new DiscardingContentStream(limits);
    }

    @Override
    public ContentStream contentStream() {
        return contentStream;
    }
}
```

and its provider reads the limits from the configuration and requires nothing:

```java
@Override
public ContentStore initialize(Map<String, String> configuration) {
    return new DiscardingContentStore(ContentStoreLimits.of(configuration));
}
```

The `rawdata` store encrypts in `stored` and decrypts in `given`, binding each content to its topic, position and
content key, when the configuration names keys:

```java
@Override
protected byte[] stored(String topic, String position, String contentKey, byte[] content) {
    return keys == null ? content : keys.encrypt(topic, position, contentKey, content);
}
```

### How dc calls it

The engine is the one writer of a topic. It buffers each document of a position with `bufferDocument` or
`bufferPaginationEntryDocument`, publishes the positions of a page in their order with `publish`, writes a page document
at once with `addPaginationDocument(topic, position, recordKey, record, contentKey, content, fetchInfo)` (a record dc
writes under its key, a page under its own, or both in one message; one key for both is refused), drops what it will not
publish with `discard`, and asks `lastPosition` when a run starts. A run reads the last message of its topic and of its
page topic with `last` when it starts, and the records it resumes from with `read`; a crawl reads its page topic back
with `read` when it resumes, and a recrawl reads an earlier crawl's topics. `last` gives a topic's last message, and
`read` with two message ids the messages between them, found by their ids (UUIDv7, ordered by `TimeOrderedIds.ORDER`)
and not by their positions, which a topic may hold twice; each read closes the topic's producer first, so it sees every
publish that returned, and gives each content as the store was given it. A document without a request is a record dc
writes itself, with the resource type `record` in its manifest. A worker calls `discard(topic)` when it ends, and
`closeTopic` when its topic is done. The rules each call keeps are in the Javadoc of `ContentStore`.

### Failures

A store refuses what it cannot hold the same way in every provider: a topic name `ContentTopics` does not take with
an `IllegalArgumentException`, a missing part with a `NullPointerException`, a publish that breaks the limits with an
`IllegalArgumentException`, and every call after `close()` with a `ClosedContentStreamException`. A store whose
configuration is wrong throws from `initialize`. A store that encrypts fails closed: when any
`data.collector.content.rawdata.encryption.*` key is set and a key or its secret is missing, `rawdata` is not
created, and content is never written in clear instead.

### The contract

`ContentStoreContract` holds that a caller cannot tell the stores apart, except in what a store says of itself with
the hooks: `keepsContent()` (whether what is published can be read back), `keepsPositionsAfterClose()` (whether the
last positions outlive the store) and `encrypts()` (whether its stored lengths differ from what it was given). Every
test makes its own store with `store(limits)` and closes it. Locking a topic is not part of the contract. A
difference a caller can see is either in the by-design table of [Architecture](architecture.md) or a defect, and a
provider gets no limit or feature of its own. `rawdata`
runs the contract three times (on the memory provider, the filesystem provider, and encrypted):

```java
class RawdataMemoryContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "memory");
        return ContentStoreProvider.open("rawdata", configuration);
    }

    @Override
    protected boolean keepsContent() {
        return true;
    }

    @Override
    protected boolean keepsPositionsAfterClose() {
        return false;
    }
}
```

## A store of host state

A [store of host state](../glossary.md#store-of-host-state) is where the host limiter keeps what it knows of each host
between runs and restarts: what it learned of the host, the ceiling a [block](../glossary.md#block) left, a block in
force, and, when several instances of dc share the store, the leases by which they divide each host's budget. A
store only stores. What the records mean, how a budget is divided and when a lease expires are the limiter's, the same
for every store. dc has `memory` (core's default), `local` (the server's LMDB, its default) and the plug-in
`postgres`, which the server opens when `data.collector.limits.store=postgres`.

### The interfaces

`HostStateStoreProvider` has `name()`, `configurationKeys()` and `initialize(configuration)`, as a content store's
provider has, and the static `names()` and `open(name, configuration)`. `postgres` requires its host, database and
user, and reads its password with the secrets client, never from dc's configuration:

```java
@Override
public Set<String> configurationKeys() {
    return Set.of(PostgresSettings.HOST, PostgresSettings.DATABASE, PostgresSettings.USER);
}
```

`HostStateStore` keeps records under a budget key: the host name in lower case, and `@` and the egress when the
instance names one (`data.collector.limits.egress`), never a URL.

| Method | What it does |
|---|---|
| `name()` | The store's name, as the health shows it. |
| `shared()` | Whether other instances of dc may use the store. By default `false`. |
| `load(host)` | The `StoredHost` kept of a host, or empty (also for a form this dc does not read). |
| `save(host, state)` | Keeps a host's state in place of the one kept; its leases stay. |
| `delete(host)` | Forgets a host, its state and its leases. |
| `hosts()`, `count()` | The hosts kept, sorted, and their number, also those in a form this dc does not read. |
| `deleteStale(writtenBefore, now)` | Forgets every host written before a time with no block, and no hold of its budgets, in force now. |
| `update(key, change)` | Reads the `Budget` (state and every `Lease`), applies the change, and keeps the result, in one transaction. |
| `read(key)` | Reads the `Budget` under a key as `update` reads it, and changes nothing; `Budget.EMPTY` when the store keeps nothing there. |
| `close()` | Closes the store. |

A store keeps each state as the bytes of `HostStateForm`, a small JSON object whose `version` says how to read the
rest. `HostStateForm.write` and `read` turn a `StoredHost` into a form and back, `writeLeases` and `readLeases` do the
same for the leases, `writeAllotments` and `readAllotments` for the allotments a lease carries, and `written`,
`keptUntil` and `stale` read what a store needs for its bound and its sweep without the rest. A form of a version this
dc does not read is ignored and logged by the host's name, never a failure, and never stale, since a later dc may read
it.

On a shared store dc also keeps the units of a host's budgets under the key `units <host>` (a space, which no host
name has), which the store keeps as it keeps a host: `update` changes it, `read` reads it and everything under it
without changing anything, `hosts()` lists it and `deleteStale` forgets it when stale. Its leases carry the
allotments of the instances. Other keys with a space hold leases alone, such as the lock of a refresh token's renewal:
the store keeps them, and neither counts, lists nor sweeps them. `read` is how the server's `GET /limits` shows how
the instances share a host's units: one call for a host's state and all its leases, never a write, a renewal or a
lock past the read. A store that refuses calls at once for a while after its storage could not be reached (as
`postgres` does, for a lease period) refuses a `read` too while that lasts, and a `read` that fails never starts that
period: only a call the limiter's leases depend on does.

### How dc calls it

- The limiter reads a host's state when it makes the host's gate, and writes it at once on a block (before the
  request that met it fails) and on its clear, at most once a minute otherwise, and when it drops the gate. It never
  calls the store under its registry's lock.
- A store is bounded: it keeps at most `data.collector.limits.hosts-kept` hosts (10 000 by default,
  `HostStateStore.HOSTS_KEPT`), and a save of a new host past the bound drops the host written longest ago, a form it
  cannot read first, never one with a live lease (instances share its budget now).
- On a shared store, the limiter takes a lease when it makes a gate and renews every lease each lease period
  (`data.collector.limits.lease`) with `update`, on a thread of its own (`dc-host-leases`). Requests on other threads
  call `update` too. `update` is one transaction that no other update of the key interleaves with, also one of another
  instance on the same storage. The change is a pure function of the budget, so a store may call it again when it
  retries the transaction; only the last call's result is kept. A change that throws changes nothing.
- A store that fails throws an unchecked exception. The limiter logs it by the host's name and goes on in memory, and
  no run fails for it. A renewal that fails drops the host to a safe share (1 at once) until a renewal succeeds. A
  shared store therefore fails fast in an outage: `postgres` refuses every call at once for one lease period after it
  could not reach its database, so no call waits behind another for a timeout.

`postgres` makes `update` one transaction that locks the budget's row:

```java
try (PreparedStatement select = connection.prepareStatement(
        "SELECT form FROM " + BUDGETS + " WHERE budget_key = ? FOR UPDATE")) {
    select.setString(1, key);
    try (ResultSet row = select.executeQuery()) {
        row.next();
        form = row.getBytes(1);
    }
}
StoredHost state = form == null ? null : HostStateForm.read(key, form).orElse(null);
Budget changed = change.apply(new Budget(state, leases(connection, key)));
```

A store that cannot be opened throws from `initialize`, and the server does not start. A secret the store needs never
reaches a log or a message. How an operator deploys `postgres` is in [Operations](../user/operations.md).

### The contract

`HostStateStoreContract` holds that a state is kept, replaced and forgotten, that a form of another version is ignored,
that the bound drops the host written longest ago, that a stale host is forgotten unless its block holds, that saves
from many threads are all kept, and, for leases, that an update grants and renews one instance's lease and keeps the
others', that a lease past its expiry is given back as it was written, that the state an update gives is kept as given,
that a change that throws changes nothing, that concurrent renewals lose nothing, and that a key of leases alone is no
host and is gone when its leases are given back. For the units it holds that a host's units key is kept, listed, counted
and swept as a host is, that what was spent and the allotments of its leases are kept as given, and that concurrent
renewals that each add what they spent lose no unit. A read gives what is kept, the leases past their expiry too, and
changes nothing. The hooks: `store(hostsKept)` makes a store, `writeForm(store, host, form)` puts a form in it as it is,
as a later dc might have written it, `keepsAfterClose()` says whether a store made after it is closed reads what it
kept, and `sameStorage(store)` gives a second store on the same storage, as another instance opens it, or `null` for a
store of one process. `postgres` runs it against the PostgreSQL 18 the environment names (`DC_LIMITS_POSTGRES_HOST` and
its neighbours, a service of CI) and skips without one:

```java
@Override
protected HostStateStore store(int hostsKept) {
    return open(configuration(hostsKept));
}

@Override
protected void writeForm(HostStateStore store, String host, byte[] form) {
    ((PostgresHostStateStore) store).putForm(host, form);
}

@Override
protected boolean keepsAfterClose() {
    return true;
}

@Override
protected HostStateStore sameStorage(HostStateStore store) {
    return store(10);
}
```

## An engine observer

An engine observer hears what the engine does, for monitoring: workers and runs, requests and their retries, feeds
and their pages, the fan-out of items, the content store, and the host limiter. dc's Prometheus metrics
(`io.descoped.dc.core.metrics.PrometheusEngineObserver`) and the health of a running worker (`HealthWorkerMonitor`) are
observers.

### The interface

`EngineObserver` has a method for each event, and each does nothing by default, so a provider overrides what it
needs. The main ones:

| Method | When |
|---|---|
| `workerStarted`, `workerFinished` | A worker starts, and finishes with `COMPLETED`, `CANCELED` or `FAILED`. |
| `runStarted`, `runEnded` | A run starts with its settings (`RunEvent`), and ends with its status, time and failure. |
| `requestStarted` | An HTTP request is sent. It gives a `RequestObservation`, told `responded` or `failed`, then closed. |
| `requestRetried`, `attemptFailed`, `requestCompleted`, `operationFailed` | The attempts of a request. |
| `feedStarted`, `pageStarted`, `pageCompleted`, `pageEntriesCompleted` | A feed and its pages. |
| `positionsExpected`, `positionsCompleted`, `positionsReleased`, `entryFannedOut` | Positions and items. |
| `addingPage`, `publishing` | Writes of the content store. Each gives an `Observation`, closed when the write ends. |
| `entryBuffered`, `documentBuffered` | Buffers of the content store. |
| `limitChanged`, `limitWindowEnded`, `hostPaused`, `hostBlocked`, `hostBudgetWaited`, `hostBudgetEnded`, `retryRefused` | The host limiter. |

The events carry no bodies and no request headers. The start of a run carries its settings, with the values of secret
headers masked, as the health shows them. The worker, run, function and position events carry the worker's id; the
request and content events do not.

### How dc calls it

dc finds every provider of `EngineObserver`, dc's own and the plug-ins', once in the process (`EngineObservers`), and
calls them in the order of their class names, then the observers added for a while (such as a worker's health
monitor). An observer that cannot be made is logged with its class and left out. It calls an observer synchronously,
on the thread that does the work, so an observer must not block. The items of a run send their events on many threads
at once, and an observer hears every worker of the JVM, also one it never heard start. A `RuntimeException` an
observer throws is logged once for that observer and event, with its class only, and never fails a run or changes its
stream (`ThrowingObserverTest` in data-collector-core). An `Error` is not caught.

An observer has no name and no version. It is registered as every provider is:

```java
provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.core.metrics.PrometheusEngineObserver;
```

### The contract

`EngineObserverContract` holds that no exception reaches the engine for every event of a run in the engine's order,
of a run that completed, failed, was cancelled or never started; that events it did not expect are heard (a worker it
never heard start, another worker, what the engine leaves empty); that events from many threads at once are heard;
that `requestStarted`, `addingPage` and `publishing` give an observation, never `null`; and that the observer does not
block. The one hook makes the observer for a worker:

```java
class PrometheusEngineObserverContractTest extends EngineObserverContract {

    @Override
    protected EngineObserver observer(UUID workerId) {
        return new PrometheusEngineObserver();
    }
}
```

## A processor

A processor is code that a `process` step runs: `process "name" yields names`. It is given the answer of the step's
function and the names the step sees, and the names it gives back are seen by the later steps of the function. The
rules of the step are in [the language's `api` document](../language/api.md).

### The interfaces

`ProcessorProvider` registers a processor under a name:

| Method | What it gives |
|---|---|
| `name()` | The name a `process` step gives. |
| `processorClass()` | The class of the processor. |

`Processor` has one method, `Map<String, Object> process(Processor.Input input)`. `Processor.Input` is a record of plain
values:

| Part | What it is |
|---|---|
| `url` | The URL the answer came from. |
| `status` | The status, or `-1` for a fetch that has none. |
| `headers` | The headers of the answer by name, in the order they came. |
| `body` | The body, or empty when it was written to a file, as for an item stream. Each call of `body()` gives a new copy, so read it once. |
| `variables` | The names the step sees, which the processor cannot change. |

The smallest pair:

```java
public static class NextPageProcessor implements Processor {
    @Override
    public Map<String, Object> process(Input input) {
        return Map.of("next", "42");
    }
}

public static class NextPageProcessorProvider implements ProcessorProvider {
    @Override
    public String name() {
        return "test-next-page";
    }

    @Override
    public Class<? extends Processor> processorClass() {
        return NextPageProcessor.class;
    }
}
```

### How dc calls it

- The worker resolves the name of each `process` step once, when it is built (`ProcessorRegistry`): the name of a
  provider, or the qualified name of a class registered with `WorkerBuilder.processor(Class)`
  ([Embedding dc](embedding.md)). A name no provider and no class has stops the build
  (`process.unknown-processor`). A name more than one provider gives, or a provider and a registered class of
  different classes, throws an `IllegalStateException`, so a second jar cannot replace a processor unnoticed.
- dc makes a new processor for each `process` step that runs, with the class's public constructor. So the processor's
  class is public, and its package is exported or open to dc (`io.descoped.dc.core`). This is the one plug-in class
  that a module exports. The server checks it when it loads the plug-in, and refuses one that does not
  (`PluginLoader`), as `PluginCheck.assertLoads` does in the plug-in's own test.
- The processor runs on the thread of the step.

### Failures

`process` returns a map, never `null`, and the map holds every name the step `yields`. A processor that gives `null`,
or leaves out a name the step yields, fails the step. A processor that throws fails the step as any failure does.

### The contract

`ProcessorContract` holds what dc relies on of a processor. The provider has a name that is not blank and the same
each time, and its class is public and not abstract, with a public constructor without parameters, since dc makes a
new processor for each step. `process` gives a map, never `null`, with no `null` name, and leaves its input as it was
given. Processors run at once on many threads, each its own, give what each gives alone. And an input whose URL,
headers, body and variables hold a secret (`input(secret)`) is processed with no line of the log, at any level,
holding it. That the processor's package is exported or open to dc is held where the plug-in loads
(`PluginCheck.assertLoads`).

## A reader of API documents

A reader of API documents reads an API's own document, such as an OData service's `$metadata` or an OpenAPI
document, into an outline of the resources a person names. dc drafts a specification from the outline, for that
person to review: the image's
command `draft.args` ([Drafting from an API document](../user/drafts.md)). A reader takes no part in a run, and the
draft is dc's text, never the document: the reader says what the document declares, and dc writes the text and the
comments where the document is silent.

### The interface

`io.descoped.dc.api.draft.ApiDocumentReader`:

| Method | What it gives |
|---|---|
| `name()` | The reader's name, a lower-case letter and then lower-case letters, digits and `-` (the contract holds it), unique among the readers, which `--reader` gives. |
| `title()` | A line that says which format and versions it reads. |
| `reads(head)` | Whether the first bytes of a document (at most 4,096) are of its format. dc asks every reader and uses the one that says yes; when none or more than one does, the command names the readers and asks for `--reader`. |
| `resources(document)` | The paths of the document's resources, in its own order, as a person names them to draft. |
| `read(document, resources)` | The outline of those resources: an `ApiOutline`. |

The outline is plain records on the JDK alone: `ApiOutline` (the title, the format, the service's root, its
variables, the resources, the logins and notes), each `Resource` (its name, path and the parameters of its path, the
shape of its items, its `Paging`, its page size, its `Changes`, the query options it leaves unset, what it can expand,
the logins it takes and its notes), `ItemShape` (where the items are, their key and version, the field a removed one
carries), the sealed `Paging` (`NextLink`, `Cursor`, `Offset`, `PageNumber`, `LinkHeader`, `NoPaging`), `Changes`
(`DeltaLink`, `NoChanges`) and `LoginOption` (`ClientCredentials`, `PersonLogin`, `ApiKey`, `HttpAuth`, `MutualTls`).
What the reader found says how: `Found.DECLARED` when the document declares it, `Found.BY_NAME` when it is chosen by a
name, a convention the document does not declare, which the draft says in a comment. The records hold names and short
sentences, never a text of the document as a whole: a name, an enum value or a number is at most 80 characters, a
path or a URL 1,000, a sentence of the reader's own 300, and none is blank or holds a line break or a character that
does not show. The records refuse anything else when they are made.

### How dc calls it

dc reads the file (`ApiDocument`, at most 64 MiB, with the service's root when the person gives it) and calls the
reader on the command's thread, once for the resources or once for the outline. The reader reads the bytes it is
given and nothing else: it fetches no URL the document names (another document, a schema, a vocabulary) and reads no
file. A document it cannot read is refused with an `ApiDocumentException`, whose message says why in the reader's
words and never quotes the document or a parser's message, and which has no cause. A reader of XML refuses a DOCTYPE
and an external entity, since the JDK's parser would otherwise read them; a reader of YAML refuses an anchor and an
alias (an alias makes a small document large), and a reader of documents with references follows only those within
the document and refuses the others, never fetching them. A failure of any other kind is reported by its class alone.

### The contract

`ApiDocumentReaderContract` (data-collector-testkit, package `io.descoped.dc.testkit.draft`) holds that the reader has a
name and a title and knows its own document by its first bytes and not a plain text; that the same bytes give the same
resources and outline; that an outline holds names, not text (the bounds above, walked through every record); that what
it must refuse (`refused(marker)`: a DOCTYPE, an external entity, a document that is not well-formed, one of another
version) is refused with no cause and without the marker in the message; that a resource the document does not have is
refused; that a document that names a URL (`referencing(url)`) is read or refused with no request to it; and that
`ApiDocument` refuses a document over 64 MiB, so no reader is given one. `Drafts.draft` in the same package drafts,
prints, reads back and checks a resource as the command does, and `Drafts.assertGolden` keeps the text and its codes as
golden files, so a reader's tests hold the drafts of its documents. The OData reader `odata`
(data-collector-apidoc-odata) passes the contract, keeps golden drafts of a cut of Microsoft Graph's `$metadata` and of
a made-up shop, and runs the shop's draft on dc's engine against a scripted service. The OpenAPI reader `openapi`
(data-collector-apidoc-openapi) passes it too, keeps golden drafts of a document made up in the shape of Confluence's
REST API v2 and of a made-up help desk that pages in each way and declares each kind of login, holds its refusals of
hostile documents (`OpenApiHardeningTest`), and runs the help desk's draft, paged by a cursor with an OpenID Connect
login, on dc's engine; the Confluence collector runs the first draft against its simulator (`DraftedPagesTest`). Its
YAML library, Jackson's YAML module with SnakeYAML, is its own: no other module of dc requires it, so the server brings
it onto its module path with the plug-in, as a runtime dependency. A plug-in of yours that needs a library dc does not
have holds it in its folder beside its jar ([adding plug-ins](../user/operations.md#adding-plug-ins)).

A reader has no feature of the language, so it has none of the documents of
[a plug-in's feature](#the-documents-of-a-plug-ins-feature) and no `docs` folder: the documentation site lists every
`plugins/*/docs/*.md` under Extension languages, which a reader is not. A reader of this repository keeps its guide in
[Drafting from an API document](../user/drafts.md).
