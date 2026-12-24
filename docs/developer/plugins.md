---
title: "Writing a plug-in"
description: "How to write each kind of dc plug-in, register it and verify it with its kind's contract test."
order: 2
---

# Writing a plug-in

This page explains how to write a [plug-in](../glossary.md#plug-in) for the Data Collector (dc): a Java module that
provides dc with a query language, functions, request signers, a fetcher, a connector, a content store, a host state
store, an engine observer, a processor or an API document reader. It starts from a complete plug-in you can copy, then
states the rules every kind shares, then has one section per kind. The SDK's artifacts and their stability are
described in [The SDK](sdk.md). How an operator adds a plug-in to a server is in [Running
dc](../user/operations.md#adding-plug-ins).

## Write a plug-in

Start from the template, [`examples/plugin-template`](../../examples/plugin-template). It is a complete plug-in,
written as a developer outside this repository writes one: a separate project with no parent, whose only dc
dependencies are the plug-in API, the test kit and the BOM at their published coordinates. CI builds it against the SDK
that the same build installed. Its plug-in is the query language `lines`, where a query is the prefix of a line.

The template contains these files:

| File | What it is |
|---|---|
| `pom.xml` | `dc.version`, the BOM, the API in scope `provided`, the test kit in scope `test`, and the JVM flags of the tests |
| `module-info.java` | the module `org.example.dc.lines`: it requires `io.descoped.dc.api` and provides `QueryLanguage` |
| `LinesLanguage.java` | the language: its name, version and meaning, and the compilation of a query |
| `META-INF/services/...` | the same provider, for the class path |
| test `module-info.java` | the tests, a separate module that requires only the test kit |
| `Lines.java` | the language under test, looked up as dc looks it up (`PluginCheck.provider`) |
| `LinesPluginTest.java` | loads the plug-in as the server does, and checks its dependencies on dc |
| `LinesLanguageContractTest.java` | the [contract](#the-contracts) every query language passes |
| `LinesDocumentsTest.java` | the documents of the feature, written from its tables |
| `LinesSpecificationTest.java` | a specification that uses `lines 1`, run with dc and resumed after a stop ([The test kit](testkit.md)) |
| `docs/` | `lines.md`, `lines-1.json` and `lines.tmLanguage.json`: the reference, the JSON document and the grammar |

To make your own plug-in from it:

1. Copy the folder. Rename the group, the artifact, the module and the package.
2. Replace `LinesLanguage` with your provider, and its registration with your kind's ([the
   kinds](#the-kinds-of-plug-in)).
3. Replace the contract test with your kind's, and change the name in `LinesPluginTest` and `Lines`.
4. Generate your feature's documents once with `-Dgolden.update=true`, then write the reference's prose around its
   tables.

```sh
mvn verify                       # the contract, the documents and the runs
mvn verify -Dgolden.update=true  # writes the documents again from the tables
```

`mvn package` builds the plug-in jar. An operator puts it, with its runtime dependencies, in its own folder under the
plug-ins directory ([A plug-in's folder](#a-plug-ins-folder)). At startup the server logs one line for each plug-in,
such as `Plug-in lines: query language lines`. From then on `GET /language` lists `lines 1` beside dc's own features
([REST API](../user/rest-api.md)), and a specification that names it is validated and run like any other.

The image's check command loads the plug-ins of `/opt/dc/plugins` too, so you can validate a specification with your
plug-in without a server. Here `books.dc` is the specification of [A small language](#a-small-language), and
`empty.dc` is the same specification with the query `items lines ''`:

```console
$ JAR=dc-lines-1.0.0-SNAPSHOT.jar
$ docker run --rm \
    -v "$PWD/target/$JAR:/opt/dc/plugins/lines/$JAR:ro" \
    -v "$PWD/books.dc:/books.dc:ro" -v "$PWD/empty.dc:/empty.dc:ro" \
    --entrypoint java data-collector:dev \
    @/opt/dc/check.args /books.dc /empty.dc; echo "exit $?"
/books.dc: valid
/empty.dc: ERROR query.syntax list#0:split (text) at /empty.dc:6:17: The lines query "" does not compile: the start of a line is empty
exit 1
```

## The kinds of plug-in

A plug-in is a named Java module that requires `io.descoped.dc.api` and provides one or more of its services. dc
looks up every service provider in one class, `io.descoped.dc.api.internal.Providers`: its own modules first, then
the module layer of each plug-in the server loaded. A specification never names a class, and dc loads no class by
a name from a specification.

Each kind implements one interface of `data-collector-api` and is selected in one way:

| Kind | Interface (`io.descoped.dc.api.`) | How dc selects it | Example |
|---|---|---|---|
| Query language | `query.QueryLanguage` | its name, on the `uses` line and in each query | `css`, the template's `lines` |
| Functions | `function.FunctionProvider` | its name, on the `uses` line and in each call | `sign` (integration tests) |
| Request signers | `signing.SignerProvider` | its name, on the `uses` line and in `signed by` | `hmac`, `jws` (integration tests) |
| Fetcher | `fetch.FetcherProvider` | its name, on the `uses` line and in `fetch with` | `browser` |
| Connector | `connector.ConnectorProvider` | its name, on the `uses` line and as its function's word | `catalog` (test kit's tests) |
| Content store | `content.ContentStoreProvider` | its name, in `data.collector.content.store` | `rawdata` |
| Host state store | `limits.HostStateStoreProvider` | its name, in `data.collector.limits.store` | `postgres` |
| Engine observer | `observer.EngineObserver` | every one found is called | `PrometheusEngineObserver` |
| Processor | `ProcessorProvider`, `Processor` | its name, in a `process` step | [below](#a-processor) |
| API document reader | `draft.ApiDocumentReader` | a document's first bytes, or its name | `odata`, `openapi` |

The first five are language [features](../glossary.md#feature): a
[specification](../glossary.md#specification) declares each one it uses, with its version, on its
[`uses` line](../glossary.md#uses-line). The operator's configuration selects a content store and a host state store.
An engine observer has no name. A processor has a name that only a `process` step refers to. An API document reader
takes no part in a run: the image's draft command uses it.

The figure shows where each kind is used in a run.

```mermaid
flowchart LR
    accTitle: Where each kind of plug-in takes part in a run
    accDescr: Validation compiles queries and reads the names of functions, signers, fetchers and connectors. The run calls each kind in turn, and every event goes to the engine observers.
    text["specification text"] --> check["validate and compile"]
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
    run -->|"through the host limiter"| hss["host state store"]
    run -.->|"every event"| obs["engine observers"]
```

## Registration

A service provider is registered twice: with `provides` in the module's `module-info.java`, for the module path, and in
`src/main/resources/META-INF/services/<the interface's name>`, for the class path. The provider class is public and has
a public constructor without parameters. The module exports nothing: dc reaches the provider through the service,
not through an exported package. The query language `css` shows the complete pattern:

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

The POM depends on `data-collector-api`, on the plug-in's own libraries and, in test scope, on the test kit. A plug-in
whose tests run no specification depends on `data-collector-testkit-base`. A plug-in whose tests run specifications
with dc (a connector, an API document reader, or tests like the template's) depends on `data-collector-testkit`, which
brings in the base. A plug-in outside this repository takes the versions from the BOM ([Depending on the
SDK](sdk.md#depending-on-the-sdk)).

These rules hold for every kind:

- **The constructor is cheap.** dc instantiates every provider of a kind to read its name, including when it selects a
  different one. So a constructor and `name()` do no I/O. That work belongs in `open`, `initialize` or the first call.
  A content store or host state store whose constructor or `name()` throws stops the selection of any provider (fail
  closed), with a `ServiceConfigurationError` that names its class (`NamedProviders`).
- **A plug-in requires no dc module except `io.descoped.dc.api`.** The server refuses one that does (`PluginLoader`).
- **One name, one provider.** If two providers have the same name in a namespace, the server refuses to start. The
  language features share one namespace. Content stores, host state stores, processors and API document readers each
  have their own.
- **Loaded once, shared by every run.** A query language, a function or signer provider, a fetcher provider, a
  connector and an engine observer serve every worker and every item concurrently. They are thread-safe.

## Plug-in loading in the server

The server loads plug-ins from the directory that `data.collector.plugins.directory` names. The image sets it to
`/opt/dc/plugins`, which exists and is empty: the image ships every plug-in of `plugins/` on the server's module path,
so the directory is for third-party plug-ins. The image's check command and draft command load them the same way.
`io.descoped.dc.server.plugins.Plugins` reads the directory, and `io.descoped.dc.api.internal.PluginLoader` loads each
plug-in.

### A plug-in's folder

Each folder directly in the plug-ins directory is one plug-in: its jar and the jars of its libraries, all directly in
that folder. The server does not read hidden files and folders, whose names start with `.`, or files that are not jars.
A plug-in's libraries are its runtime dependencies, which
`mvn dependency:copy-dependencies -DincludeScope=runtime` copies beside its own jar.

```text
/opt/dc/plugins/
  lines/
    dc-lines-<version>.jar
    <a library it brings>-<version>.jar
```

Do not use a plug-in of this repository as an example of a folder. The image already has each one on the server's module
path, so the same jar in a folder is a module that dc already has, and the loader does not read it. The folder then
provides dc with no service provider, and the server refuses to start.

### The module layer

Each plug-in gets its own module layer, whose parent is dc's layer, with one class loader whose parent is the JDK's
platform class loader. So:

- Two plug-ins can use two versions of one library.
- A module that dc already has is resolved from dc, and the plug-in's copy of it is not read: the plug-in API, SLF4J,
  Jackson and the secrets client, among others.
- A plug-in sees only the modules it reads. It never sees what dc has on its class path, and brings its own copy of
  such a library.

Every kind on this page is loaded from a plug-in. Other services are not: the server does not find a secrets provider,
a rawdata provider, a server authenticator or a health resource in a plug-in. dc looks those up only on its own module
path and class path.

### All-or-nothing installation

The server instantiates and validates every provider of every plug-in before it installs any. A provider that cannot be
installed stops the startup, with a message that names its folder and states the cause by module, class and provider
names. An exception that a plug-in throws is reported by its class name only. The server refuses to start when:

- a jar lies directly in the plug-ins directory, a plug-in's folder contains no jar or contains a folder, or two of its
  jars are the same module;
- a jar cannot be read as a module, or the plug-in's module graph does not resolve: a required module is missing, or a
  package is split;
- a jar that contains a service provider has no `module-info` (a library jar may have none);
- a named module of the plug-in requires a dc module other than `io.descoped.dc.api`;
- the plug-in provides dc with no service provider, or a provider cannot be instantiated or returns no name;
- two providers, from two plug-ins or from a plug-in and dc, have the same name in one namespace (`local` is dc's own
  host state store);
- the language rules reject a feature ([Feature names, versions and
  meanings](#feature-names-versions-and-meanings));
- a processor returns a class that dc cannot instantiate: not public, or in a package neither exported nor open to dc.

The rule on what a plug-in requires covers only its named modules. A library without a `module-info` is an automatic
module, which reads every module, including dc's. In either case a plug-in runs with dc's permissions
([Trust](#trust)).

### JDK modules

The image's Java runtime is built with `jlink` and guarantees plug-ins a fixed list of JDK modules ([JDK
modules](sdk.md#jdk-modules)). The one definition of that list is `PluginLoader.JDK_MODULES`, and the server's
`RuntimeModulesTest` checks the image's `jlink` command against it.

`java` resolves every module of the
runtime (`--add-modules ALL-MODULE-PATH,ALL-SYSTEM` in `java.args`, `check.args` and `draft.args`). A plug-in may
require any module on the list. The server refuses at startup a plug-in that requires another module of `java.*` or
`jdk.*`. A library without a `module-info` that uses a module the runtime lacks fails only when it uses it, so list in
the plug-in's `module-info.java` the JDK modules its libraries need.

### Class loaders

dc does not set the thread context class loader when it calls a provider. The context class loader is the
application's, which does not see the plug-in's layer. So a library that looks up its service providers with that
loader (JDBC's `DriverManager`, some XML and JSON libraries) does not find the ones the plug-in brought. Pass such a
library the plug-in's own class loader or module layer instead. The `postgres` host state store finds its JDBC driver
that way, with `ServiceLoader.load(module.getLayer(), Driver.class)`.

### Trust

A plug-in is code that runs with the server's permissions. It can read what the server reads, including its
configuration and its secrets, connect to what the server connects to, and write what the server writes. dc verifies no
plug-in signature. In the image, `/opt/dc` is owned by root and not writable by the server. An operator installs only
plug-ins they trust, and mounts them read-only.

The rules on this page keep a well-behaved plug-in within dc's rules.
They do not restrain a malicious plug-in.

### Testing plug-in loading

A plug-in's tests are a separate module (`src/test/java/module-info.java`) that requires the test kit. The plug-in
exports nothing, so the tests reach it as dc does, through its `provides`, and no class of dc's engine compiles in
them. Tests that use the plug-in's package-private code run patched into its module instead, as the tests of `rawdata`,
`browser` and `postgres` do ([Adding the kit to a build](testkit.md#adding-the-kit-to-a-build) describes both setups).

Three methods of the test kit (`io.descoped.dc.testkit.plugin`, in `data-collector-testkit-base`) take the plug-in's
module name:

- `PluginCheck.provider(service, module)` returns the one provider of the service that the module provides. A module
  without a `provides` directive for the service has none, and the test fails.
- `PluginCheck.assertLoads(module)` loads and validates the module with the server's own loader, and returns what it
  provides to dc, as the server logs it. It fails when the server's startup would, and also when the module requires a
  JDK module that the image does not guarantee (`PluginLoader.JDK_MODULES`).
- `PluginBoundary.assertHeld(module)` verifies the plug-in's dependencies on dc: the plug-in API, and in its tests the
  test kit and dc's simulators of closed sources (`io.descoped.dc.simulator.*`), each only through the packages its
  module exports.

`PluginBoundary` reads the build output and the test paths: the classes and resources of the plug-in and its tests, the
libraries on their paths, the dependency tree the build resolved and the effective POM. In the POM it reads every JVM
and compiler argument. No argument may open, export, patch or add reads to a dc module other than the plug-in's own,
and no dc artifact may be on a path.

The POM writes the two files it reads before the tests run:
`target/dc-dependencies.json` (the dependency plugin's `tree`) and `target/effective-pom.xml` (the help plugin's
`effective-pom`), as the template's POM does. A plug-in of this repository sets the property `plugin-boundary.phase` to
`generate-test-resources` instead. A collector may also depend on dc's plug-ins in test scope
([Writing a collector](collectors.md)).

The template's `LinesPluginTest` is the complete test:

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

## Feature names, versions and meanings

A query language, a function provider, a signer provider, a fetcher provider and a connector provider are language
features. Each declares four things about itself:

| Method | What it returns |
|---|---|
| `name()` | The name a specification refers to it by: an ASCII letter or `_`, then ASCII letters, digits, `_` and `-`. |
| `version()` | A `FeatureVersion`, a major and a minor. A minor version only adds; a new major may change or remove. |
| `meaning()` | What the feature is for, in a sentence or two, for human readers. |
| the parts | A query language's `gives()` and `title()`; a provider's `functions()`, `signers()` or `options()`; a connector's `title()` and `grammar()`. |

dc reads them once, to validate each specification and to generate the feature's JSON document, which the server serves
at `GET /language/<name>/<version>`. A specification that declares `uses api 1, lines 1` runs where dc has `lines 1.2`,
since a minor version only adds. dc refuses a specification for a version it does not have (`spec.*` codes,
[the specification language](../language/README.md)).

A name must not be one the language has already taken (`Language.taken` of data-collector-dsl): a feature's keyword,
such as the query terms `body`, `json-items` and `xml-items`, a reserved word, or the name of a feature. A fetcher must
not be named `http`, which is dc's own. A provider that breaks these rules, or returns no version or no meaning, makes
every validation and run fail with an error that names it (`LanguageFeatures`), and the server refuses to load it.

## A plug-in feature's documents

A plug-in whose feature has keywords or options keeps three documents in its module's `docs`: its reference
(`<name>.md`), its JSON document for tools (`<name>-<version>.json`) and its TextMate grammar
(`<name>.tmLanguage.json`). They are generated from the feature's tables, and a test verifies them with the test kit's
`FeatureDocuments`, as the template's `LinesDocumentsTest` does with
`FeatureDocuments.of(Lines.language()).assertWritten()`. How the tables generate them, and the rules of each file, are
in [The documents written from the tables](language.md#the-documents-written-from-the-tables).

The reference has the same structure as dc's own: a short introduction, then `## An example`, a complete specification
that uses the feature, then `## Grammar`, the feature's productions, with each keyword as one alternative, written as
its words table writes it (`term = "lines" raw ;` in the template's). The kit's `FeatureDocuments.assertWritten`, which
the plug-in's documents test calls, verifies that structure in the plug-in's own build
([The documents written from the tables](language.md#the-documents-written-from-the-tables)).

The site shows the reference of every plug-in of `plugins/` under [Extension languages](../extensions/README.md), so a
plug-in added there appears in that section with no other change.

## Secrets in plug-ins

A plug-in receives values that may be secrets: a document from an external source, a header value, an argument read
from `secret '...'` or `setting '...'`, a fetcher option, a configuration value. The rules are the same for every kind:

- A plug-in never logs such a value, at any level, and never puts one in an exception message.
- A plug-in never sets another library's exception as the cause of its exception when that exception's message may
  contain a value. A parser's message often quotes a token of the document. Report the failure by its class and location
  instead.
- dc shows the class of what a plug-in threw, never its message. The exceptions are those whose reason the plug-in
  writes for dc to show: `FetchFailedException`, `WalkFailedException`, `QuerySyntaxException` and
  `ApiDocumentException`.
- The `toString()` of every value type of the API (`FetchRequest`, `SignedRequest`, `QueryBinding`,
  `Processor.Input` and the rest) names its components and never a value, so a plug-in may log one.

The contract tests of the kinds that receive values verify this. Each generates a random secret, passes it where the
plug-in receives values, and reads every failure's message, cause and suppressed exceptions, and every line logged at
every level (`io.descoped.dc.testkit.log.CapturedLog`). The hook `loggers()` names the loggers that are read, by default
the plug-in's package. A plug-in that logs through a library adds that library's loggers.

## The contracts

Each kind has a contract test in the test kit: an abstract JUnit 6 class whose tests verify, from the caller's side,
everything dc relies on in a plug-in of that kind. The plug-in's test class extends it, supplies the plug-in and the few
samples the class declares as abstract methods, and passes. A plug-in that cannot do what a test requires (a fetcher
that never returns a file) declares it through a hook, and the test then verifies what follows from that. No contract
test is skipped, and no plug-in weakens one.

The contracts of `data-collector-testkit-base`, package `io.descoped.dc.testkit.contract`, run no specification:

| Contract | Abstract hooks | Hooks with a default |
|---|---|---|
| `QueryLanguageContract` | `language()`, `document(secret)`, `value()`, `split()`, `syntaxError()` | `failing(secret)`, `notADocument(secret)`, `bound()`, `loggers()` |
| `FunctionProviderContract` | `provider()`, `call(function, secret)` | `sameForSameArguments(function)`, `loggers()` |
| `SignerProviderContract` | `provider()`, `signing(signer, secret, key)` | `loggers()` |
| `FetcherContract` | `provider()`, `options(ask, site)`, `sendsRequests()`, `makesRequestsOfItsOwn()` | `sessionOptions(site)`, `sessionsTypeNothing()`, `configuration()`, `loggers()` |
| `ContentStoreContract` | `store(limits)`, `keepsContent()`, `keepsPositionsAfterClose()` | `encrypts()` |
| `HostStateStoreContract` | `store(hostsKept)`, `writeForm(store, host, form)`, `keepsAfterClose()` | `sameStorage(store)` |
| `EngineObserverContract` | `observer(workerId)` | none |
| `ProcessorContract` | `provider()`, `input(secret)` | `loggers()` |

The contracts of `data-collector-testkit` parse, print, validate and run specifications with dc, which the base cannot
depend on:

| Contract | Abstract hooks | Hooks with a default |
|---|---|---|
| `ConnectorGrammarContract` | `provider()`, `texts()`, `refused()` | `walkCodes()`, `documents()`, `earlierDocuments()`, `loggers()` |
| `ConnectorContract` | `provider()`, `text()`, `layOut()`, `answer(request)`, `change()` | `answerHeaders(request)`, `origins()`, `logins()`, `settings()`, `incremental()`, `loggers()` |
| `ApiDocumentReaderContract` | `reader()`, `document()`, `refused(marker)`, `referencing(url)` | none |

The first two are in package `io.descoped.dc.testkit.connector`, the third in `io.descoped.dc.testkit.draft`. The
contracts call a plug-in as dc does. They do not test dc. What dc does around a plug-in, such as following a fetcher's
redirect, is verified by dc's own tests. [The test kit](testkit.md) describes how to run a complete specification with a
plug-in.

## A query language

A [query language](../glossary.md#query-language) parses a document and returns values and items from it. A
specification writes a query as the language's name and the query text, `css 'a.next::attr(href)'`, and dc looks the
name up among the providers of `QueryLanguage`. dc has `jq`, `xpath` and `regex`; `css` is a plug-in. Write one for a
document format that dc cannot parse, or for a new way to query a format it can.

### The interface

`QueryLanguage` describes the language and compiles its queries:

| Method | What dc uses it for |
|---|---|
| `name()`, `version()`, `meaning()` | The feature ([Feature names, versions and meanings](#feature-names-versions-and-meanings)). |
| `gives()` | What a query returns as a split and as a value, and with which type. |
| `title()` | How a message names a query: `CSS query` in "The CSS query "..." does not compile". |
| `readsInput()` | `true` for a language whose input is the result of the preceding query, as `regex` in `jq '.next' \| regex '[0-9]+'`. |
| `takesBindings()` | `true` for a language whose queries read variables of the run as `$name`. |
| `splits()` | `true` when a query of the language can be the split of `items` or `each`. |
| `compile(text)` | A `CompiledQuery`, or a `QuerySyntaxException`. |
| `isItem(document)` | Whether the language reads a document as it is: an item of the language, such as one its own split returned. |
| `parse(bytes)` | Parses a document from bytes: a response body, or an item of another language. |
| `serialize(item)` | The bytes stored for an item, which another language can parse. |
| `contentType()` | The content type of the bytes `serialize` writes, such as `text/html`. |
| `accept()` | The media types it reads ([The media type it accepts](#the-media-type-it-accepts)). |

A query of a language that reads its input must have a preceding query, and its text is never a template.

`CompiledQuery` runs a compiled query:

| Method | What it does |
|---|---|
| `value(document, bindings)` | The query's single result: a `String`, a `Long`, a `BigDecimal` (or `Double` when not finite), a `Boolean`, or `null`. |
| `split(document, bindings)` | The items of the document, in document order. The default implementation throws `UnsupportedOperationException`. |
| `splits()` | Whether this query splits. A CSS query that selects an attribute returns `false`, though the language splits. |

A `QueryBinding` has the name the query reads (`$name`), the name of the run's variable and its value, which may be
`null`. Its `toString()` never shows the value.

### How dc calls it

- **Compiled once, run many times.** dc compiles each query of a specification once, when it validates the
  specification, and shares the compiled query between all threads of all runs. A compiled query keeps no state between
  documents.
- **Called concurrently.** A run processes items concurrently (at most `data.collector.worker.threads`), so one
  compiled query runs on several threads, each with its own document.
- **The current document.** A language reads its own items as they are (`isItem`) and parses any other document from
  its bytes (`parse`). So an item of one language reaches the next language's queries as the bytes `serialize` wrote.
- **Nothing is executed.** A document is untrusted input. A language never runs or fetches what a document names.

### Failures

- **Invalid query syntax.** `compile` throws `QuerySyntaxException(problem, range, cause)`. Before any run, dc reports
  it as the [diagnostic](../glossary.md#diagnostic) `query.syntax` at the query's location: "The
  &lt;title&gt; "&lt;text&gt;" does not compile: &lt;problem&gt;". The `Range` holds the offsets of the problem in the
  query text, from 0, or is `null` when the language does not know the location.
- **Another compilation failure.** dc reports any other exception from `compile` as `query.syntax` too, with no
  location and only the exception's class.
- **A failure at run time.** `value`, `split` and `parse` throw a `QueryException` whose message shows nothing of the
  document. dc fails the step.

`css` shows both. A selector whose attribute selection names no attribute is a syntax error with a location:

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

A page that jsoup cannot parse fails with the page's size and the class of the failure. jsoup's exception is not set as
the cause, since its message may show part of the page:

```java
} catch (IOException | RuntimeException e) {
    throw new QueryException("Error parsing " + (bytes == null ? "no body" : bytes.length + " bytes") + ", "
            + HTML + ": " + e.getClass().getSimpleName());
}
```

### The media type it accepts

dc sends an `Accept` header with every request whose specification sets none. Before the request is sent, dc chooses the
value from what reads the response (`AcceptDefaults`). When every query that reads the response is of one language, the
value is that language's `accept()`. The value is `*/*` when nothing reads the response, when queries of more than one
language read it, or when it is read whole (`body`), by a processor or as an item stream.

`accept()` returns the media types the language reads, in the form RFC 9110 defines for the value of `Accept`. The
default is `contentType()`. A language that reads more than that declares it:

| Language | `accept()` |
|---|---|
| `jq` | `application/json`, its `contentType()` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| `regex` | never called: its input is the result of the preceding query |

A language that reads any content returns `*/*`. [The headers dc adds](../language/api.md) are part of the `api`
feature.

### A small language

The template's `lines 1` (`org.example.dc.lines.LinesLanguage`) is a complete query language in one class. A document
is plain text. As a split, `lines 'book '` returns each line that starts with the string. As a value, it returns the
rest of the first such line:

```java
@Override
public CompiledQuery compile(String text) {
    if (text.isEmpty()) {
        throw new QuerySyntaxException("the start of a line is empty", null, null);
    }
    if (text.contains("\n") || text.contains("\r")) {
        int at = Math.max(text.indexOf('\n'), text.indexOf('\r'));
        throw new QuerySyntaxException("the start of a line contains a line break",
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

A specification uses it like any other language. This is the specification of the template's `LinesSpecificationTest`,
with the test's own host:

<!-- unchecked: lines 1 is the plug-in template's, held by its LinesSpecificationTest -->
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

[Write a plug-in](#write-a-plug-in) shows the validation of this specification, and of the same one with an empty query.

### The contract

`QueryLanguageContract` verifies that:

- the language describes itself the same way on each call, with a name that is a valid name in a specification;
- a query is compiled once, runs many times with the same result, and keeps no state between runs;
- a compiled query is thread-safe;
- a syntax error is a `QuerySyntaxException` with its range;
- a failure at run time is a `QueryException` that shows nothing of the document;
- `accept()` is a list of media ranges, the same on each call.

The test supplies a document that contains the contract's secret, a value query that finds it, a split query with the
number of items it returns, and a query that does not compile with the range of its error. The template supplies them
as follows:

```java
class LinesLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return Lines.language();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("token=" + secret + "\nbook 1 Dune\nbook 2 Emma\nbook 3 Ulysses\n");
    }

    @Override
    protected Sample value() {
        return new Sample("token=", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample("book ", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        // a line break in the start of a line: the place of the break
        return new SyntaxError("book\n", new QuerySyntaxException.Range(4, 5));
    }
}
```

Three hooks have a default: `failing(secret)` returns a query and a document it fails on, `notADocument(secret)` returns
bytes that are not a document of the language, and `bound()` returns a query that reads a binding, with two values and
the result for each. A language that cannot fail at run time, or parses any bytes, returns nothing, and the contract
then verifies that it does not fail. `css` supplies neither: jsoup parses any bytes as HTML, and a selector never fails
on a page.

## A function provider

A function provider adds a deployment's own functions to specifications. A specification calls one as
`provider.function(argument, ...)` as a value, or as `${provider.function(...)}` in a string. This is how a
specification calls code a deployment writes, such as a custom scheme for a value in a URL.

### The interface

`FunctionProvider` has `name()`, `version()`, `meaning()` and `functions()`, a map from each function's name to a
`ProvidedFunction`:

| Part | What it is |
|---|---|
| `meaning` | What the function does, in one sentence. |
| `arguments` | Its arguments in order, each a `ProvidedFunction.Argument(name, type, meaning)`. |
| `gives` | What it returns, and with which type, in one sentence. |
| `code` | The `ValueFunction`: `Object apply(List<Object> arguments)`. |

The `ArgumentType` of an argument is `TEXT` (the function receives a `String`), `WHOLE_NUMBER` (a `Long`), `BOOLEAN` or
`ANY`. `KEY` is for signers only. A name passes the value it is bound to, and an unset setting is `null`.

The integration tests' provider `sign` (`TestFunctions`) provides `sign.hmac`:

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

A specification calls it in a URL, as `FunctionsTest` does:

```dc
specification FUNCTIONS "functions" {
  uses api 1, jq 1, sign 1
  topic "functions"

  get page "https://api.example.com/${sign.hmac('x')}/items?page=2" {
  }
}
```

### How dc calls it

- **Before a run** dc validates each call: a function the provider does not have is `function.unknown`, and a call with
  the wrong number of arguments is `function.arguments`.
- **In a run** dc calls the function each time it evaluates a value that contains the call, on the step's thread, with
  the arguments in order in an unmodifiable list. One function runs on many threads concurrently.
- **A value that calls a function is secret,** and so is whatever reads that value: dc masks it wherever it masks a
  secret.

### Failures

A function that throws fails its step. The message names the provider, the function and the class of the exception
("The call sign.fail in ... failed with java.lang.IllegalStateException"), never the exception's message, and the
exception is not set as the cause. A step that needs the value fails when the function returns `null`.

### The contract

`FunctionProviderContract` verifies that names and arity are known before a run and the same on each call, that no
function takes a `key`, that a function accepts its arguments as passed, that a secret passed to it, and anything it
derives from the secret, appears in no log line or message, and that a function is thread-safe. The test supplies a call
of each function with the secret in its text arguments, and marks the calls that fail with `Call.failing(...)`:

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

A function that returns a new value on each call, such as a timestamp or a nonce, returns `false` from
`sameForSameArguments(function)`.

## A request signer provider

A signer adds the headers that sign a request, as a service with a custom security scheme requires: an HMAC of the
method, the path and the body, or a signature with a timestamp and a nonce. A login or a function cannot do this, since
neither sees the request as it is sent. A specification writes `signed by provider.signer(name = argument, ...)` in its
source's block (every request to the source's origin) or in one request. [Security](../user/security.md) describes where
a signer's keys may go.

### The interface

`SignerProvider` has `name()`, `version()`, `meaning()` and `signers()`, a map from each signer's name to a
`ProvidedSigner`:

| Part | What it is |
|---|---|
| `meaning` | What the signer does, in one sentence. |
| `arguments` | Its arguments, each a `ProvidedFunction.Argument`. A specification passes each by name, all of them and no others. |
| `headers` | The names of the headers it adds; at least one, each an HTTP token. |
| `code` | The `RequestSigner`: `Map<String, String> sign(SignedRequest request, Map<String, Object> arguments)`. |

`SignedRequest` is the request as it will be sent: `method()`, `url()`, `headers()` (every header it sends, including
those dc adds) and `body()`.

An argument of the type `KEY` names a private key in the worker's secrets provider. The signer receives a `SigningKey`,
which signs bytes and never exposes the private key:

| Method of `SigningKey` | What it returns |
|---|---|
| `algorithms()` | The JOSE algorithms the key signs with: `PS256`, `RS256`, `RS384`, `RS512`, `ES256` or `EdDSA`; never `none` or an HMAC. |
| `algorithm()` | The default algorithm, used when nothing requests another: `RS256` for an RSA key that names none, else the first. |
| `keyId()` | A JWK's `kid`, or the key's JWK thumbprint (RFC 7638, SHA-256). |
| `publicKey()` | The public key. `certificates()` and `certificate()` return its certificate chain, the key's own certificate first. |
| `sign(algorithm, content)` | The signature in JOSE's encoding (for ECDSA the two integers, not DER). |

A key that names its own algorithm (a JWK with `alg`) signs only with that algorithm. dc reads the key into guarded
memory for each signature and closes it after signing. The integration tests' signer `jws.sign` uses one (shortened
from `TestKeySigners`):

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

A specification that signs every request to its source with the integration tests' `hmac.sha256` (shortened from
`SignersTest`):

```dc
specification SIGNED "signed requests" {
  uses api 1, jq 1, hmac 1
  topic "signed"
  source "https://api.example.com" {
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

- **Before a run** dc validates each `signed by`: a signer the provider does not have is `signer.unknown`, and a missing
  or unknown argument is `signer.arguments`. dc refuses a provider whose signer adds no header, the same header twice or
  a header name that HTTP does not allow, and nothing is validated or run while that provider is installed
  (`SignerProviders`).
- **Before each attempt,** after the attempt has acquired its permit at the host's [gate](../glossary.md#gate), dc calls
  `sign` with the request as it will be sent. A retried request is signed again, so a timestamp or a nonce is new on
  each attempt. The headers the signer returns are added after all other headers.
- **The arguments are secret,** and so are the headers the signer adds: dc masks them wherever it masks a secret
  header. A [dry run](../glossary.md#dry-run) calls no signer and shows each header masked.
- **A request sent through a fetcher other than `http` is never signed** ([A fetcher](#a-fetcher)).

### Failures

A signer that throws, returns no header, a header it does not declare, or a header without a value, fails the request
before it is sent. The message names the provider, the signer and, for a header, its name. It never shows a value, and
of an exception it shows only the class ("The signer hmac.sha256 failed with ...").

### The contract

`SignerProviderContract` verifies that:

- names, arguments and headers are known before a run and the same on each call;
- a signature adds only the headers the signer declares, each with a value, and leaves the request and the arguments
  unmodified;
- a key signs and is never exposed: its text and its private key, in every common encoding, appear in no header, log
  line or message;
- the arguments and the headers appear in no log line or message;
- a signer is thread-safe.

The hook `signing(signer, secret, key)` returns each signer's arguments: the secret for each text argument, and the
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

A [fetcher](../glossary.md#fetcher) fetches the response of a request. dc's own, `http`, sends the request with
`java.net.http`. It is part of `api 1` and is never named. A fetcher provider lets dc fetch what `java.net.http` cannot,
such as a page rendered in a browser. A request or a feed names it with `fetch with name(option = value, ...)`, and a
crawl takes the same line for its HTML pages.

A fetcher returns documents. It never writes the stream, and never decides scope, order or what is seen. dc still
decides which requests are made, their headers, where they go, the host's limits, the attempts and what is stored.

### The interface

`FetcherProvider`:

| Method | What it does |
|---|---|
| `name()`, `version()`, `meaning()` | The feature. |
| `options()` | The options it accepts, in order, each a `FetcherOption(name, type, meaning, required)`. |
| `check(options)` | Other problems with the options a specification writes, each a sentence that names the option, never its value. |
| `sessions()` | Whether its fetchers open browser sessions for a journey. The default is `false`. |
| `open(context)` | The `Fetcher` of one run. |

`Fetcher` is `AutoCloseable`:

| Method | What it does |
|---|---|
| `fetch(request)` | Fetches one attempt and returns a `Fetched`. Throws `IOException` when the fetch fails. |
| `session(request)` | Opens a browser session for a journey ([A journey's session](#a-journeys-session)). Unsupported by default. |
| `close()` | Closes the fetcher and releases its resources. |

The test fetcher `files 1` (`FilesFetcher` of data-collector-testutils) serves a request from a directory of files and
returns no status. Its one option names the directory, and its validation rejects a directory that does not exist:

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

- **Before a run** dc validates each `fetch with`. A fetcher dc does not have, or `http` named explicitly, is
  `fetch.unknown`. A missing required option, an option the fetcher does not accept or a value of the wrong type is
  `fetch.options`, and so is each problem that `check` finds. `check` receives only the literal values in the
  specification. An option given as a name or a setting is not in the map, since its value is known only at run time.
- **No credential goes to a fetcher.** A request through a fetcher that has a login, a signer, a source with a signer
  or a dedicated secret header is `fetch.credentials`, since a fetcher may send its own requests. Such a request runs
  only through `http`. A [dry run](../glossary.md#dry-run) calls no fetcher.
- **Opened once per run.** dc opens the fetcher with `open(context)` the first time a request of the run needs it, and
  closes it when the run ends, however it ends (`RunFetchers`). Two concurrent runs each have their own. When a provider
  throws from `open`, the request fails immediately, as does every later request of the run that uses it. A provider
  itself keeps state that outlives a run, as `browser` keeps its pools of browser slots.
- **Each attempt** is a `FetchRequest`: `method()`, `url()`, `headers()`, `body()`, `options()` and `attempt()` (from
  1). dc calls `fetch` on a dedicated virtual thread, named `dc-fetch-<name>`, and the items of a run fetch
  concurrently.
- **A timeout.** dc interrupts an attempt that takes longer than `context.timeout()`
  (`data.collector.http.request-timeout`). The fetcher stops and throws, the attempt counts as failed, and dc deletes
  the file of a response that arrives afterwards.
- **The headers** are the request's own `header` lines, its body's `Content-Type`, and the `User-Agent`, `Accept` and
  `Accept-Language` dc adds where the specification sets none. They never include the source's headers, a login's, a
  signature, a secret header or `Accept-Encoding`. A fetcher sends them only to the origin of the request's URL.
- **No redirect is followed.** A fetcher returns a redirect as its response, with its status and `Location`. dc follows
  it one hop at a time with the same fetcher, under the [host limiter](../glossary.md#host-limiter) and the
  [address guard](../glossary.md#address-guard). A final URL that differs from the request's is checked as a hop.

### Fetch results

A fetcher creates a `Fetched` with `Fetched.bytes(...)` or `Fetched.file(...)`:

| Part | What it is |
|---|---|
| `finalUrl` | The URL the fetch ended at: the request's, or one a page's script navigated to. |
| `status` | The status the source returned, or `OptionalInt.empty()`. |
| `headers` | The response headers. |
| `contentType` | The content type of the body, or `null`: dc then uses `Content-Type`, else `application/octet-stream`. |
| the body | Bytes, or a file readable only by its owner, which dc reads, moves and deletes. |
| `details` | What the fetcher reports about the fetch, as named text values. The manifest writes them under `fetch-info`. |

A fetch without a status is a success: `accept`, `retry while`, the wait for a busy source and a login's `401` act only
on a fetch with a status. dc stores a final URL at another origin than the request's as its origin only, except in a
crawl.

The body is the document itself. dc decodes a content coding only for `http`, so a fetcher that speaks HTTP requests
only the codings it can decode, and decodes them. dc stores a fetcher's body as it stores `http`'s, and determines its
document kind the same way. Its manifest has `fetch-info` (the fetcher's name, the final URL, the status and the
details) in place of `http-info`; the record is `FetchInfo`.

`files 1` returns a body as bytes, no status, and the file's path in the details:

```java
return Fetched.bytes(request.url(), OptionalInt.empty(), Map.of("Content-Type", List.of(contentType)),
        contentType, Files.readAllBytes(file), Map.of("path", root.relativize(file).toString()));
```

### A fetcher's own requests

dc opens a fetcher with a `FetcherContext`, once per run:

| Method | What it returns |
|---|---|
| `timeout()` | How long an attempt may take before dc interrupts it. |
| `userAgent()` | The `User-Agent` of dc's requests, which a fetcher sends with its own requests too. |
| `maxBodyBytes()` | The maximum body size dc accepts (`data.collector.http.max-body-bytes`). |
| `mayReach(url)` | dc's address guard for a request the fetcher sends itself. |
| `admit(page, url, method, within)` | dc's host limiter for such a request. |
| `configuration(key)` | A value of the worker's configuration, for the fetcher's own keys. |

A request dc passes to the fetcher has already passed the address guard. A request the fetcher sends itself has not: a
sub-resource of a page, a frame, a redirect hop inside a browser. Before each one the fetcher calls `mayReach(url)`. It
refuses a URL that is not `http` or `https`, and a host that is or resolves to a loopback, private, link-local, shared
or metadata address (server-side request forgery), unless the operator allows the address or the specification names
the host. The name is resolved on the calling thread, so an engine that resolves it again itself must refuse those
addresses too.

The `browser` fetcher lets a page's sub-requests go to the page's own origin, which dc already connected to for the
document, and calls the address guard for every other origin:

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

A request that passes the guard then waits for dc's host limiter, as dc's own requests do. [Rate limits per
host](../user/limits.md) describes what the limiter does with it (caps, the minimum interval, budgets and costs, pauses
and blocks). The fetcher's responsibilities are these:

- `admit(page, url, method, within)` returns an `AdmittedRequest` when the limiter of the URL's host lets the request
  start. `page` is the `FetchRequest` dc passed to the fetcher; `within` is the time left of the attempt.
- A request to the page's own host runs under the page's permit, so a page under `at most 1 at once` never waits for
  itself. A request to another host acquires a permit at that host.
- A refusal is an `AdmissionRefusedException` whose `reason()` is `BLOCKED`, `BUDGET_SPENT` or `LATE`. The request is
  not sent; the fetcher fails it where it originated and continues.
- The fetcher releases each permit before its fetch returns: `answered(status, headers, body)` with the response,
  `failed()` for a failed connection, or `close()` for an abandoned request. `answered` returns `false` for a block,
  and the fetcher then fails the request. It passes the body only when `readsBody()` says that a cost line
  reads the body.
- A fetcher that handles events on one thread, as `browser` does, waits for each admission on a separate thread, so a
  wait never blocks the page.

A test's context has `RequestAdmission.UNLIMITED`, which admits every request immediately.

A fetcher that reads more of a document than `maxBodyBytes()` stops and throws `BodyTooLargeException`. dc fails the
request as it fails an `http` body over the maximum (`response.too-large`), and does not retry it. A fetcher reads the
configuration keys it needs (`browser` reads `data.collector.browser.endpoints` and related keys) and never logs a
value. [Configuration](../user/configuration.md) lists its keys.

### Fetch failures

A fetch that fails throws an `IOException`, and dc retries it while attempts are left. dc logs the class of every
failure and of each cause, never a message, which may contain a URL's query or part of a document. To tell an operator
why an attempt failed, a fetcher throws `FetchFailedException(reason)`. The fetcher writes that reason itself: its own
words and names (a configuration key, a status, an exception class), never a URL's path or query, part of a document, a
configuration value or another library's message. dc logs at most 300 characters of the reason beside the class. The
`browser` fetcher does so:

```java
if (pool == null) {
    throw new FetchFailedException(BrowserSettings.ENDPOINTS + " names no Lightpanda to render a page in");
}
if (!"GET".equals(request.method())) {
    throw new FetchFailedException("The browser renders a GET only; a " + request.method() + " is sent through http");
}
```

A provider that cannot open a fetcher throws an unchecked exception from `open`. dc reports only the exception's class,
so a provider that wants the operator to see the reason logs it first, naming the configuration key and never the
value, as `BrowserFetcherProvider.open` does.

### A journey's session

A [journey](../glossary.md#journey) runs a login in a real browser. A fetcher whose provider returns `true` from
`sessions()` opens a `Session` for it with `Fetcher.session(SessionRequest)`. dc refuses a journey through a fetcher
without sessions before the run (`journey.no-sessions`). The `browser` fetcher opens sessions with
`engine = 'chromium'` (`ChromiumSession`).

`SessionRequest` has the URL the session opens first, the option values and, for a login of the authorization code
grant, a `SessionRedirect`: the client's redirect URI and the state of the pushed request. The session intercepts this
redirect before the request leaves the browser. A `Session` executes the journey's steps one at a time:

| Method | What it does |
|---|---|
| `go(url)` | Opens a URL in the top document and waits until the page has loaded. |
| `type(selector, secret)` | Types a `SecretInput` into the first element the CSS selector matches in the top document. |
| `click(selector)` | Clicks the first element the selector matches. |
| `select(selector, value)` | Chooses the option of a value in a `select` element. |
| `waitFor(until, upTo)` | Waits until the page matches a `SessionWait` (`Url`, `Text` or `Element`), at most a time. |
| `waitForRedirect(upTo)` | Returns the URL of the redirect the request names, intercepted before it left the browser. |
| `page()` | The HTML of the top document as a `Fetched`, without a status, with the type `text/html`. |
| `cookies(origins)` | The cookies the browser would send to any of the origins. |
| `close()` | Closes the session and its browser. |

dc runs every step of a journey on one dedicated thread, under a deadline: opening the session gets twice the attempt
timeout, a wait gets its own bound, and every other step gets the attempt timeout. dc interrupts a step past its
deadline, and the session stops and throws. dc closes the session after it has read the page and the cookies, or when
the journey failed. The close may come from another thread while a step is still executing, and it then ends that
method too.

A session calls `context.mayReach(url)` before every URL it opens itself. The operator's egress filter
restricts what the browser loads on its own, and a provider opens no session when the operator configured no filter.

A session must keep these rules:

- **A secret stays off the heap.** `SecretInput.withSegment(workspace, action)` passes the secret's bytes as a
  read-only `MemorySegment` of guarded memory, with a writable workspace segment, for the duration of the call. The
  session builds what it sends in the workspace, and keeps no copy.
- **A secret goes only to allowed origins.** A session types only into a field of the top document. Before it types, it
  calls `SecretInput.mayGoTo(origin)` with the top document's origin. After typing, it checks that the document, its
  origin and the focused field are unchanged, and fails when one has changed.
- **No page typed into is read.** Once a session has typed, it returns the page and the cookies only when the top
  document is a different one, since a script of the typed-into page may copy the input.
- **Nothing is recorded.** A session never logs, or puts in a message, a URL, a selector, a value, page content, a
  cookie, or what the browser reports of its traffic and console.
- **One redirect is intercepted.** With a `SessionRedirect`, a session asks the browser to report the requests to only
  that URL (`SessionRedirect.pattern()`), intercepts a `GET` of a document that `isIt(url)` matches, and fails every
  other. The intercepted URL is secret.

[Running a journey](../user/journeys.md) describes the operator's settings for a journey.

### The contract

`FetcherContract` fetches from its own `ContractSite` (two loopback origins and a directory) as dc calls a fetcher: one
fetcher per run, each attempt on its own thread, interrupted at the timeout. It verifies:

- `open` and `close` once per run: two concurrent runs each have their own, and opening one sends nothing;
- a body as bytes or a file, never both, and a file readable only by its owner, kept until dc deletes it;
- the timeout is honored and an interrupt is handled;
- no redirect is followed, and the request's headers go only to the request's origin;
- a secret header appears in no log line, message, detail or document;
- a body over `maxBodyBytes()` is rejected with a `BodyTooLargeException` that shows no secret;
- the result has what dc and the manifest read;
- the fetcher's own request is admitted before it is sent, its response is reported and its permit released before the
  fetch returns;
- a session types a secret only into allowed origins, reads no page it typed into, and intercepts its redirect.

The hook `options(ask, site)` returns the options that make the fetcher behave as each test requires (`Ask.PAGE`,
`FILE`, `SLOW`, `FAIL`, `REDIRECT`, `OWN`), or an empty result when it cannot. `sendsRequests()` states whether the
fetcher sends a request to the URL's origin (a file fetcher does not), and `makesRequestsOfItsOwn()` whether it sends
its own requests. `configuration()` returns the configuration keys a run passes it. `sessionOptions(site)` returns a
session's options, and `sessionsTypeNothing()` states why a provider's sessions type nothing. The `browser` fetcher
runs the contract against the scripted browsers in its tests (`ScriptedBrowser`, `ScriptedChromium`):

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

The contract's site responds without a content coding, so no contract test verifies that a fetcher decodes one.

## A connector

A connector reads one product's API with its own keywords: a specification's function is the connector's, and its block
contains lines of the connector's keywords. It is a language feature, named on the `uses` line. It runs as a walk: the
connector decides what to request from its source next and what to store, and dc sends every request, writes the stream
and its page topic, and persists the walk's state. [Collecting with a connector](../user/connectors.md) describes what
all connectors share, as a specification author sees it.

The examples below are from the test connector `catalog 1` (`CatalogConnector` and `CatalogWalk` of
data-collector-testutils), which walks a fictional catalog of books. dc's own connector `sharepoint 1` is a complete
connector that depends only on the plug-in API and Jackson. [Its
reference](../../plugins/connector-sharepoint/docs/sharepoint.md) lists its keywords.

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

### A connector's keywords

`grammar()` returns the connector's keywords as data (`io.descoped.dc.api.grammar`), which dc maps to the language's
tables. One parser reads every connector, so a connector ships no parsing code. dc creates the function keyword itself,
the connector's name followed by the function's id, and the block it opens.

The types of a grammar:

| Type | What it is |
|---|---|
| `Block` | A block of the connector. The first is its function's, named after the connector; every other is `<name>-<block>`. |
| `Word` | A keyword of a block: its section, whether it is required or repeats, what it excludes, its default, meaning, codes and `since`. |
| `Part` | What follows a keyword: `Keyword`, `Sign`, `Slot`, `Option`, `Choice`, `Repeat` or `Opens` (a block of the connector, last). |
| `Slot` | A value of a `SlotKind`: `name`, `data-name`, `string`, `number`, `duration`, `value` or `login`, read by its name. |
| `Taken` | A dc keyword the block accepts: currently only `auth`'s login line (`TakenWord.AUTH`). |
| `Code` | A code of the connector's, `<name>.<words>`, which its check or its walk reports. |

The language restricts a grammar with rules that let one parser read it with one token of lookahead
([Connectors](../language/README.md#connectors)). A connector's own keywords appear only in its blocks, so they may
equal another feature's keywords. Its name is a name in the whole language, and the server refuses a plug-in whose
connector breaks a rule or takes a name the language already has.

`catalog 1`'s keyword `files` accepts a choice of `none` or `up to n MB`, with a default and a code for its own check:

```java
Word.of("files", NAME, "content", 2, "Which files' content is stored.",
        choice(List.of(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                slot("most", SlotKind.NUMBER, "most megabytes"), keyword("MB"))))).once()
        .withDefault("up to 250 MB").withCodes(OUT_OF_RANGE),
```

A specification's lines reach the connector as the model's `Connector`: its logins (`Connector.logins()`) and its lines,
a tree of `Line`s. A `Line` has its keyword, its `Field`s keyed by slot name, the options and alternatives written, and
the lines of the block it opens. A field is read by the slot's name: `name(slot)`, `text(slot)`, `number(slot)`,
`duration(slot)`, `login(slot)`, and `lines(word)` for the lines under it.

A slot that may contain a value from the operator's configuration (a `setting '...'` or a call) is created with
`Part.hidden`, and the connector keeps such a value secret wherever it uses it. In any other slot dc refuses a setting
or a call (`connector.hidden-value`). In every slot it refuses a `secret '...'` (`connector.secret`): a connector's
credentials are its login's, which dc applies.

### Multiple logins

A source may need more than one credential, for example one token for its API and another, with a different audience,
for a document host. The block's `auth` line names the login for every request. A connector's keyword may name another
login, for that keyword's purpose, in a slot of the kind `login` (`SlotKind.LOGIN`). `catalog 1` reads the pages of its
books from another host with a second login:

<!-- fragment -->
```dc
catalog books {
  auth library
  shelves all {
    pages with auth reader at "https://pages.example.com"
  }
}
```

Its keyword `pages` has the slot, and its walk reads the login by the slot's name and sends the request with it:

```java
Word.of("pages", SHELF, "line", 0, "The pages of the books are read too: at the source, or with"
        + " another login than the block's at an origin that login lists.", option(keyword("with"),
        keyword("auth"), slot("login", SlotKind.LOGIN, "login"), keyword("at"),
        slot("origin", SlotKind.STRING, "origin"))).once(),
```

```java
pagesLogin = inner.login("login");
```

```java
Ask ask = login == null ? Ask.get(url) : Ask.get(url).withLogin(login);
```

dc keeps the two logins separate. A request with the block's login, or with none, goes to the source's origin or an
origin that the login lists with `for`. A request with another login goes only to an origin that login lists with `for`,
never to the source's origin (`connector.origin`). A request that names a login the block does not name fails the run
(`connector.login`). A request with a login is subject to all the other rules of that login: its session, a `401` that
renews only that login, the address guard, the host's limits and the redirects.

A connector with a login slot builds on `auth`, so its specifications name `auth` on the `uses` line. [The connector's
logins](../user/connectors.md#the-connectors-logins) describes the checks of the specification as a whole.

### How dc calls it

dc reads each provider once, through `Providers`, when it builds the language: its name, version, title, meaning and
keywords. When it validates a specification, after its own checks of the connector's values, it calls `check` with the
model's `Connector`. Each `Problem` names one of the `Line`s it was passed, by identity (`connector.unknown-line`
otherwise), a slot or none, a code the connector's keywords declare (`connector.unknown-code` otherwise) and a message
that names the slot, never its value. dc reports each problem at its location in the specification. A check that
throws, or returns no list, is a diagnostic at the function (`connector.check-failed`), with only the class of the
failure.

### A connector's run

`walk(connector)` returns the run of a function of the connector, a `Walk`. dc calls it once per run with a
`WalkContext`, and it returns when the pass has ended:

```java
public interface Walk {
    void run(WalkContext context) throws InterruptedException;
}
```

The walk decides what to request next and what to store. dc does everything else: it sends every request with its login,
the source's headers and signer, the host's limits, the address guard and the redirects, and it writes the stream and
its page topic. The walk never sees a token, a secret, the HTTP client or the content store. It calls dc through the
`WalkContext`:

| Call | What it does |
|---|---|
| `fill(value)` | Returns the text of a value of the block, evaluated as dc evaluates its own values. |
| `send(ask)` | Sends an `Ask` and returns the `Answer` at the end of its redirects. |
| `download(ask)` | Sends an `Ask`, writes the body to a file, and returns it in parts. |
| `expect(position)` | Returns the next slot in the stream, a `StreamSlot`, after every slot requested before it. |
| `commit(changes)` | Commits the batch of slots requested since the last commit, with the parts of the state it changed. |
| `restarted(part, code)` | Reports that the source refused a part's state, and the walk lists the part again. |
| `state()` | The pass, whether an earlier run began it, and each part as the last commit left it. |
| `tasks()` | A group of concurrent tasks (`WalkTasks`). |
| `maxBodyBytes()` | The maximum body size dc stores in one message. |
| `configuration(key)` | One of the connector's own keys, `data.collector.connector.<name>.<key>`, and no other. |
| `check()` | Throws when the run was stopped. |

#### Values and requests

`fill(value)` evaluates only values of the block the connector was given: a template's names, and a setting or a call in
a hidden slot. dc remembers the string value of a setting or a call, and wherever the walk puts it in a URL or header,
logs, messages and the manifest show it masked.

`send(ask)` sends a `GET`, `HEAD` or `POST` with its own headers, and a body for a `POST`. Its `Answer` has the
status, the headers without the source's cookies, a copy of the body, and the `FetchInfo`. With the block's login, or
none, the URL is a path relative to the source's URL, or an absolute URL at an origin that login may go to. No header
may carry a credential or be one dc sets itself: `Authorization`, `Proxy-Authorization`, `Cookie`, a header the
configuration masks, or `Content-Type`, which `Ask.post` provides with the body (`connector.header`).

dc waits and retries after a `429`, a `5xx` or no response, within the host's retry budget, and then fails the run. A
`401` with a login renews only that login. Every other response goes to the walk.

`download(ask)` writes the body to one of dc's temporary files, at most `data.collector.http.max-stream-bytes`; a larger
body fails the run (`response.too-large`). The `Download` provides its status, headers, `FetchInfo` and size, and the
body in parts of at most `maxBodyBytes()`, each stored in its own slot. Close it to delete the file.

#### Slots in the stream

The walk fills each slot `expect` returns (`entry` with a record from a response, `document` with a response body,
`record` with its own JSON) and completes it with `done`, in any order and on any thread. dc publishes the slots in the
order they were requested. A position is at most the store's maximum length in bytes (`connector.position`), and a batch
has at most 10 000 slots (`connector.batch`).

A position is written once in a pass, in its first slot. A slot for a position already requested in this run stores
nothing, does not count toward the task's limit, and reports it with `repeated()`, so the walk fetches nothing for it. A
position that an earlier run wrote in the pass is not repeated: dc returns the slot as it was then and does not write it
twice, and the walk does what it did then, so the following slots come in the same order.

#### Commits and state

A part is a unit of the walk with its own small JSON state, such as a shelf with the link to its next page. Its key is 1
to 200 printable ASCII characters, with no space and no `@` (`connector.part`), made of ids and hashes because the page
topic stores it. A state is JSON of at most 64 KiB, and the changes of one commit are at most 1 MiB
(`connector.state`). dc writes a `walk` record after the batch's entries.

A stopped run resumes from the last commit: dc passes the walk that commit's state, the walk requests the following
batch again, and dc writes no position the stopped run wrote. So a pass writes each position once, however often it is
stopped. The walk makes a position unique across the parts of a pass, by adding a part's id where the source reports one
event in more than one part. When the walk returns, dc writes a checkpoint of every part and the end of the pass, and
the next run starts a new pass with the state the walk left. [The engine](engine.md#a-connectors-walk) describes the
records.

`restarted(part, code)` takes a code the connector's keywords declare (`connector.unknown-code`); the next `walk` record
names the part and the code. dc does not write again any position the part wrote in the pass. `catalog 1` restarts a
shelf with `catalog.reset` when its source returns `410` for a shelf's link.

#### Concurrency and thread rules

`tasks()` runs each task on one of dc's virtual threads, which acquires one of the run's permits
(`data.collector.worker.threads`) before it starts. The first task that fails cancels the others, and stopping the run
cancels every task. The walk closes each group it creates; dc closes a group left open when the walk or its task ends,
and fails the run (`connector.open-group`).

`expect`, `commit` and `restarted` are called only on the thread that runs the walk (`connector.thread`). A walk that
returns with an incomplete slot fails the run (`connector.open-slot`). A refusal by dc fails the run with its code, and
the walk lets the exception propagate. A refusal, and the task's limit of entries, stop the walk for good: every later
call throws it again, and the run ends with it when the walk returns. A walk that cannot continue throws a
`WalkFailedException` with its own reason, which dc logs unchanged, so the reason names what went wrong and never a
value.

### The contracts

`ConnectorGrammarContract` and `ConnectorContract` parse, validate and run specifications with dc, so the connector's
tests have dc on their path, with the connector registered as a deployment registers it.

`ConnectorGrammarContract` verifies the keywords. Its hooks: `provider()`; `texts()`, specifications that together use
every keyword, option, alternative and taken keyword; `refused()`, a specification for each code its check reports;
`walkCodes()`, the codes only its walk reports; `documents()`, the documents of its feature, in the module's `docs` by
default; `earlierDocuments()`, the JSON documents of the earlier minors of its major; and `loggers()`. Its tests:

| Test | Verifies |
|---|---|
| `itsGrammarIsAcceptedBesideDcs` | the language includes the connector, of the kind `connector`, built on `api` |
| `itsDocumentsAreWrittenFromItsTables` | its three documents match what its tables generate |
| `theTextsUseEveryWord` | the specifications use every keyword, option, alternative and taken keyword |
| `eachTextReadsAndPrintsBack` | each specification parses, prints in the formatter's layout, and parses back to the same model |
| `eachTextIsChecked` | validation reports no error |
| `everyCodeIsGiven` | each code except the walk's is reported for its specification, at a line of the connector |
| `conflictsAreRefused` | its keywords under a name the language already has, or a block not named after it, are refused |
| `secretsAndSettingsStayDcs` | a secret reports `connector.secret`, a setting `connector.hidden-value` unless the slot is hidden |
| `noValueInAMessageOrALog` | a random string in every value slot appears in no diagnostic, problem or log line |
| `aLoginSlotNamesALoginOfTheSpecification` | a login slot that names a login the specification lacks reports `connector.unknown-login` |
| `aMinorOnlyAdds` | every keyword of an earlier minor is kept, and a new keyword arrives in a later minor |
| `itChangesNoOtherText` | specifications with dc's built-in features parse the same with and without the connector |

`ConnectorContract` verifies the run, on dc's engine through the test kit, against a source the test serves at
`https://source.test` (`SpecificationCase.ORIGIN`). Its hooks:

- `provider()`, and `text()`, a specification with one function of the connector that writes at least two entries;
- `layOut()`, which sets up the source again, `answer(request)`, the source's response, and `change()`, a change to the
  source after a pass;
- `answerHeaders(request)`, the response headers besides the content type, and `origins()`, the other origins the source
  serves;
- `logins()`, the specification's `oauth` logins, each a `Login` with its secret's name, the secret and the
  `OAuthIssuer` that accepts it, served on a separate origin;
- `settings()`, the configuration keys the specification reads, `incremental()`, `false` for a source that cannot report
  what changed, and `loggers()`.

`catalog 1` passes the contract with two logins on two issuers (`CatalogConnectorContractTest`). The two tests of a
stopped run first run the specification once without interruption, which must send each request once.

| Test | Verifies |
|---|---|
| `aRunStoppedAnywhereAndTheRunAfterWriteEachPositionOnce` | a run stopped at up to 12 points, and the run after it, write each position once |
| `aRunStoppedWhenAskedEndsAndTheRunAfterCompletesTheStream` | a run stopped after its first entry ends, and the next completes the stream |
| `theStreamIsTheSameOnOnePlaceAndOnFour` | the stream with one permit of the run is the same as with four |
| `aLaterPassWritesWhatChanged` | after `change()`, the next pass writes what changed, and a pass with no change writes nothing |
| `noValueOfASettingIsInAPositionThePageTopicOrALog` | no value of `settings()` appears in a position, the page topic or a log line |
| `noTokenOfALoginIsInTheStreamThePageTopicOrALog` | each login issued a token, and no token or client secret appears in the stream, the page topic or a log line |

## A content store

A [content store](../glossary.md#content-store) is where the engine buffers the documents of each
[position](../glossary.md#position) and publishes them to a [topic](../glossary.md#topic). dc has one: `rawdata`, which
writes rawdata-client topics, optionally encrypted, through a provider of that client. A worker built without
`data.collector.content.store` uses it on the provider `discard`, which keeps nothing. The server opens one store, from
the provider that the key names, for all its tasks. A caller cannot distinguish two stores except where the by-design
table of [Content stores](architecture.md#content-stores) says so, and a provider gets no provider-specific limit or
feature.

### The interfaces

`ContentStoreProvider` creates the store:

| Method | What it does |
|---|---|
| `name()` | The name dc selects the provider by, unique among content stores. |
| `configurationKeys()` | The keys it requires. `open` verifies that each is present before it calls `initialize`. |
| `initialize(configuration)` | Creates the store from an unmodifiable map of the configuration. |
| `initializeBeside(configuration, purpose)` | Creates a second store on the same storage, in the same process, such as the recovery's. |
| `open(name, configuration)` | A static method: opens the store of the provider with that name. |
| `openBeside(name, purpose, configuration)` | A static method: opens a second store from the provider with that name. |

`initializeBeside` separates what two stores must not share: `rawdata` buffers its writes in `local-temp-folder` with
`-` and the purpose appended. The default implementation is `initialize`.

A store extends `BufferingContentStore`, which implements what every store does the same way. It buffers the documents
of a position until the position is published, validates topic names (with the store's own `isTopic`) and the limits of
a publish (`ContentStoreLimits`), counts what it receives for the health monitor, reads a topic back, and passes a
published position to the content stream. A provider supplies the stream, a `ContentStream` with a producer per topic
and a new consumer on each call, owned by the caller, so two readers of a topic never take messages from each other. A
store that transforms the content on the way overrides `stored(topic, position, contentKey, content)` and its inverse
`given(...)`. Without its encryption, the `rawdata` store is the complete pattern:

```java
public class RawdataClientContentStore extends BufferingContentStore {

    private final RawdataClientContentStream contentStream;

    public RawdataClientContentStore(RawdataClient client, RawdataLimits limits) {
        super(new ContentStoreLimits(limits.maxPositionBytes(), limits.maxPublishBytes()));
        this.contentStream = new RawdataClientContentStream(client, null, limits);
    }

    // the names its backend takes: the rule of a topic name is the store's own
    @Override
    public boolean isTopic(String topic) {
        return RawdataTopics.isValid(topic);
    }

    @Override
    public ContentStream contentStream() {
        return contentStream;
    }
}
```

and its provider creates the client and reads the client's limits from the configuration:

```java
@Override
public ContentStore initialize(Map<String, String> configuration) {
    return new RawdataClientContentStore(RawdataClient.create(configuration), RawdataLimits.of(configuration));
}
```

The `rawdata` store encrypts in `stored` and decrypts in `given` when the configuration names keys, binding each content
to its topic, position and content key:

```java
@Override
protected byte[] stored(String topic, String position, String contentKey, byte[] content) {
    return keys == null ? content : keys.encrypt(topic, position, contentKey, content);
}
```

### How dc calls it

The engine is the only writer of a topic. It calls the store in this order:

1. `lastPosition`, `last` and `read` when a run starts: the last message of the topic and of its page topic, and the
   records it resumes from. A crawl reads its page topic back with `read`, and a recrawl reads an earlier crawl's
   topics.
2. `bufferDocument` or `bufferPaginationEntryDocument` for each document of a position.
3. `publish` for the positions of a page, in order, and `discard` for what it will not publish.
4. `addPaginationDocument(topic, position, recordKey, record, contentKey, content, fetchInfo)` for a page document,
   written immediately: a record under its key, a page under its own, or both in one message.
5. `discard(topic)` when the worker ends, and `closeTopic` when its topic is done.

`read` with two message ids returns the messages between them. It finds them by their ids (UUIDv7, ordered by
`TimeOrderedIds.ORDER`), not by their positions, since a topic may contain a position twice. Each read closes the
topic's producer first, so it sees every publish that returned. A document without a request is a record dc writes
itself, with the resource type `record` in its manifest. The Javadoc of `ContentStore` states the rules of each call.

### Failures

Every provider refuses in the same way. A topic name the store does not accept (`isTopic`), and a publish that breaks
the limits, throw `IllegalArgumentException`. A missing argument throws `NullPointerException`, and every call after
`close()` throws `ClosedContentStreamException`. A store with an invalid configuration throws from `initialize`. A store
that encrypts fails closed: when a `data.collector.content.rawdata.encryption.*` key is set and a key or its secret is
missing, `rawdata` is not created, and content is never written in plaintext instead.

### The contract

`ContentStoreContract` verifies that a caller cannot distinguish the stores, except in what a store declares about
itself with the hooks: `keepsContent()` (published content can be read back), `keepsPositionsAfterClose()` (the last
positions outlive the store) and `encrypts()` (its stored lengths differ from the lengths it received). Every test
creates its own store with `store(limits)` and closes it. Locking a topic is not part of the contract. `rawdata` runs
the contract three times: with the memory provider, with the filesystem provider, and encrypted.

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

## A host state store

A [host state store](../glossary.md#host-state-store) is where the host limiter persists its state of each host between
runs and restarts: the adapted concurrency limit, the ceiling a [block](../glossary.md#block) left, an active block, and
the leases by which several dc instances divide each host's budget. A store only stores. The limiter defines what the
records mean, how a budget is divided and when a lease expires, the same for every store
([Several servers on one store](../user/limits.md#several-servers-on-one-store)). dc has `memory` (core's default),
`local` (the server's LMDB, the server's default) and the plug-in `postgres`.

### The interfaces

`HostStateStoreProvider` has `name()`, `configurationKeys()` and `initialize(configuration)`, like a content store
provider, and the static `names()` and `open(name, configuration)`. `postgres` requires its host, database and user, and
reads its password with the secrets client, never from dc's configuration:

```java
@Override
public Set<String> configurationKeys() {
    return Set.of(PostgresSettings.HOST, PostgresSettings.DATABASE, PostgresSettings.USER);
}
```

`HostStateStore` stores records under a budget key: the host name in lower case, followed by `@` and the egress when the
instance names one (`data.collector.limits.egress`), never a URL.

| Method | What it does |
|---|---|
| `name()` | The store's name, as the health output shows it. |
| `shared()` | Whether other dc instances may use the store. The default is `false`. |
| `load(host)` | The stored `StoredHost` of a host, or empty (also for a format this dc does not read). |
| `save(host, state)` | Replaces a host's stored state; its leases remain. |
| `delete(host)` | Removes a host, its state and its leases. |
| `hosts()`, `count()` | The stored hosts, sorted, and their count, including those in a format this dc does not read. |
| `deleteStale(writtenBefore, now)` | Removes every host written before a time that has no active block, hold or units that still count (`StoredHost.keptUntil()`). |
| `update(key, change)` | Reads the `Budget` (state and every `Lease`), applies the change and writes the result, in one transaction. |
| `read(key)` | Reads the `Budget` as `update` does and changes nothing; `Budget.EMPTY` when nothing is stored. |
| `close()` | Closes the store. |

A store persists each state as the bytes of `HostStateForm`, a small JSON object whose `version` states how to parse the
rest. `HostStateForm.write` and `read` convert a `StoredHost` to that format and back, and `writeLeases`, `readLeases`,
`writeAllotments` and `readAllotments` do the same for leases and their allotments. `written`, `keptUntil` and `stale`
read what a store needs for its size bound and its sweep. A state in a format version that this dc does not read is
ignored and logged with the host's name. It is never a failure and never stale, since a later dc may read it.

On a shared store dc also stores the units of a host's budgets under the key `units <host>`. A host name never contains
a space. The store treats this key like a host: `update` changes it, `read` reads it, `hosts()` lists it and
`deleteStale` removes it. Other keys with a space contain only leases, such as the lock for a refresh token's renewal:
the store stores them, and does not count, list or sweep them.

### How dc calls it

- **The limiter reads** a host's state when it creates the host's gate. It writes the state immediately on a block
  (before the blocked request fails) and when the block is cleared, otherwise at most once a minute, and when it drops
  the gate. It never calls the store while it holds its registry's lock.
- **A store is bounded** at `data.collector.limits.hosts-kept` hosts (10 000 by default, `HostStateStore.HOSTS_KEPT`).
  A save of a new host beyond the bound evicts the least recently written host, a state it cannot read first, never one
  with a live lease.
- **On a shared store** the limiter acquires a lease when it creates a gate and renews every lease each lease period
  with `update`, on its thread `dc-host-leases`. Requests on other threads call `update` too. `update` is one
  transaction that no other update of the key interleaves with, including another instance's. The change is a pure
  function of the budget, so a store may call it again when it retries; a change that throws changes nothing.
- **`read` changes nothing.** The server's `GET /limits` reads a host's units with one `read`: never a write, a renewal
  or a lock held beyond the read. A failed `read` never starts a store outage; only a failed call that the leases depend
  on does.
- **A failing store** throws an unchecked exception. The limiter logs it with the host's name and continues in memory,
  and no run fails because of it. A failed renewal immediately drops the host's concurrency limit to 1 until a renewal
  succeeds. So a shared store fails fast: `postgres` refuses every call, including `read`, for one lease period after it
  could not reach its database.

`postgres` implements `update` as one transaction that locks the budget's row:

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
appears in a log or a message. [Running dc](../user/operations.md) describes how an operator deploys `postgres`.

### The contract

`HostStateStoreContract` verifies that:

- a state is stored, replaced and removed, and a state in another format version is ignored;
- the size bound evicts the least recently written host, and a stale host is removed unless its block is still active;
- concurrent saves are all persisted;
- an update grants and renews one instance's lease and preserves the others', and returns an expired lease as written;
- a change that throws changes nothing, and concurrent renewals lose nothing, including the units they spent;
- a key with only leases is not a host, and is removed when its leases are released;
- a host's units key is stored, listed, counted and swept like a host;
- a read returns what is stored, including expired leases, and changes nothing.

`writeForm(store, host, form)` writes a state into the store as a later dc might have written it. `keepsAfterClose()`
states whether a store created after it is closed can read what it wrote, and `sameStorage(store)` returns a second
store on the same storage, as another instance opens it, or `null` for a single-process store. `postgres` runs the
contract against the PostgreSQL that `DC_LIMITS_POSTGRES_HOST` and related variables name, and skips without one:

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

An engine observer receives the engine's events, for monitoring: workers and runs, requests and their retries, feeds and
their pages, the fan-out of items, the content store, and the host limiter. dc's Prometheus metrics
(`PrometheusEngineObserver`) and the health of a running worker (`HealthWorkerMonitor`) are observers.

### The interface

`EngineObserver` has a callback method for each event, and each does nothing by default, so a provider overrides the
ones it needs. The main ones:

| Methods | When |
|---|---|
| `workerStarted`, `workerFinished` | A worker starts, and finishes with `COMPLETED`, `CANCELED` or `FAILED`. |
| `runStarted`, `runEnded` | A run starts with its settings (`RunEvent`), and ends with its status, time and failure. |
| `requestStarted` | A request is sent. It returns a `RequestObservation`, which gets `responded` or `failed` and is then closed. |
| `requestRetried` and others | The attempts of a request: also `attemptFailed`, `requestCompleted`, `operationFailed`. |
| `feedStarted` and others | A feed and its pages: also `pageStarted`, `pageCompleted`, `pageEntriesCompleted`. |
| `positionsExpected` and others | Positions and items: also `positionsCompleted`, `positionsReleased`, `entryFannedOut`. |
| `addingPage`, `publishing` | Writes to the content store. Each returns an `Observation`, closed when the write ends. |
| `entryBuffered` | Buffering in the content store: also `documentBuffered`. |
| `limitChanged` and others | The host limiter: also `limitWindowEnded`, `hostPaused`, `hostBlocked`, `hostBudgetWaited`, `hostBudgetEnded`, `retryRefused`. |

The events carry no bodies and no request headers. The run start event carries the run's settings, with the values of
secret headers masked. The worker, run, function and position events carry the worker's id; the request and content
events do not.

### How dc calls it

dc looks up every `EngineObserver` provider, its own and the plug-ins', once per process (`EngineObservers`). It calls
them in the order of their class names, then the temporarily added observers, such as a worker's health monitor. dc
logs the class of an observer that cannot be instantiated and leaves it out. dc calls an observer on the thread that
does the work, so an observer must not block. The items of a run send events from many threads concurrently, and an
observer receives events from every worker of the JVM, including a worker whose start it never received.

dc logs a `RuntimeException` that an observer throws once per observer and event, with its class only. The exception
never fails a run or changes its stream (`ThrowingObserverTest`). An `Error` is not caught. An observer has no name and
no version, and is registered like every provider:

```java
provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.core.metrics.PrometheusEngineObserver;
```

### The contract

`EngineObserverContract` verifies that no exception reaches the engine for any event of a run, sent in the engine's
order, whether the run completed, failed, was cancelled or never started. It verifies that the observer accepts events
it did not expect, and events from many threads concurrently. It verifies that `requestStarted`, `addingPage` and
`publishing` return an observation, never `null`, and that the observer does not block. The one hook creates the
observer for a worker:

```java
class PrometheusEngineObserverContractTest extends EngineObserverContract {

    @Override
    protected EngineObserver observer(UUID workerId) {
        return new PrometheusEngineObserver();
    }
}
```

## A processor

A processor is code that a `process` step runs: `process "name" yields names`. It receives the response of the step's
function and the names in the step's scope, and the names it returns are in scope for the function's later steps.
[The language's `api` document](../language/api.md) states the rules of the step.

### The interfaces

`ProcessorProvider` registers a processor under a name: `name()` is the name a `process` step refers to, and
`processorClass()` the class of the processor. `Processor` has one method,
`Map<String, Object> process(Processor.Input input)`. `Processor.Input` is a record of plain values:

| Part | What it is |
|---|---|
| `url` | The URL the response came from. |
| `status` | The status, or `-1` for a fetch without one. |
| `headers` | The response headers by name, in the order they arrived. |
| `body` | The body, or empty when it was written to a file. Each call returns a new copy, so read it once. |
| `variables` | The names in the step's scope, which the processor cannot modify. |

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

- **Once, when the worker is built,** dc resolves the name of each `process` step (`ProcessorRegistry`): the name of a
  provider, or the fully qualified name of a class registered with `WorkerBuilder.processor(Class)`
  ([Embedding dc](embedding.md)). A name that matches no provider or class fails the build
  (`process.unknown-processor`). A name that two providers have, or a provider and a registered class with different
  classes, throws `IllegalStateException`, so a second jar cannot silently replace a processor.
- **For each step that runs,** dc creates a new processor with the class's public constructor. So the class is public,
  and its package is exported or open to dc (`io.descoped.dc.core`): the one package a plug-in module exports. The
  server refuses a plug-in that does not do this, as `PluginCheck.assertLoads` does in the plug-in's own test.
- **On the step's thread.**

### Failures

`process` returns a map, never `null`, that contains every name the step `yields`. A processor that returns `null`,
omits a name or throws fails the step.

### The contract

`ProcessorContract` verifies that the provider has a non-blank name, the same on each call, and a public, non-abstract
class with a public constructor without parameters. It verifies that `process` returns a map, never `null`, with no
`null` key, and leaves its input unmodified. Processors run concurrently on many threads return the same results as when
run sequentially. An input that contains a secret (`input(secret)`) is processed without any log line containing it.
`PluginCheck.assertLoads` verifies where the plug-in loads that the package is exported or open to dc.

## An API document reader

An API document reader parses an API's own description, such as an OData service's `$metadata` or an OpenAPI document,
into an outline of the resources a person names. dc drafts a specification from the outline for that person to review,
with the image's draft command ([Drafting from an API document](../user/drafts.md)). A reader takes no part in a run. It
reports what the document declares, and dc writes the specification, with comments where the document says nothing.

### The interface

`io.descoped.dc.api.draft.ApiDocumentReader`:

| Method | What it returns |
|---|---|
| `name()` | The name `--reader` takes: a lower-case letter, then lower-case letters, digits and `-`, unique among readers. |
| `title()` | A line that states which format and versions it reads. |
| `reads(head)` | Whether the first bytes of a document (at most 4,096) are of its format. |
| `resources(document)` | The paths of the document's resources, in document order, as a person names them. |
| `read(document, resources)` | The outline of those resources: an `ApiOutline`. |

dc calls `reads(head)` on every reader and uses the one that accepts the document. When none or more than one does, the
command lists the readers and asks for `--reader`.

The outline consists of plain records that depend only on the JDK:

- `ApiOutline`: the title, the format, the service's root, its variables, the resources, the logins and notes;
- `Resource`: its name, path and path parameters, the shape of its items, its `Paging`, page size and `Changes`, the
  query options it leaves unset, what it can expand, its logins and notes;
- `ItemShape`: where the items are, their key and version, and the field a removed item carries;
- the sealed `Paging` (`NextLink`, `Cursor`, `Offset`, `PageNumber`, `LinkHeader`, `NoPaging`), `Changes`
  (`DeltaLink`, `NoChanges`) and `LoginOption` (`ClientCredentials`, `PersonLogin`, `ApiKey`, `HttpAuth`, `MutualTls`).

Each finding has its source as a `Found` value: `DECLARED` when the document declares it, `BY_NAME` when a name suggests
it, which the draft notes in a comment. The records contain names and short sentences, never a whole text of the
document. A name, an enum value or a number is at most 80 characters, a path or a URL 1,000, and a sentence the reader
writes 300. None is blank or contains a line break or an invisible character, and the record constructors reject
anything else.

### How dc calls it

dc reads the file (`ApiDocument`, at most 64 MiB, with the service's root when the person supplies it) and calls the
reader on the command's thread, once for the resources or once for the outline. The reader reads the bytes it is given
and nothing else. It fetches no URL the document names and reads no file.

A reader refuses a document it cannot read with an `ApiDocumentException`, whose message states the reason in the
reader's own words, never quotes the document or a parser's message, and has no cause. An XML reader refuses a DOCTYPE
and an external entity, since the JDK's parser would otherwise process them. A YAML reader refuses an anchor and an
alias, since aliases can expand a small document into a large one. A reader of documents with references follows only
references within the document and refuses the others. dc reports any other kind of failure by its class only.

### The contract

`ApiDocumentReaderContract` verifies that:

- the reader has a name and a title, and recognizes its own document by its first bytes but not plain text;
- the same bytes give the same resources and outline;
- an outline contains names, not document text: the bounds above, checked in every record;
- what it must refuse (`refused(marker)`: a DOCTYPE, an external entity, a document that is not well-formed, one of
  another version) is refused with no cause and without the marker in the message;
- a resource the document does not have is refused;
- a document that names a URL (`referencing(url)`) is read or refused without a request to it;
- `ApiDocument` rejects a document over 64 MiB, so no reader receives one.

`Drafts.draft` in the same package drafts, prints, parses back and validates a resource as the command does, and
`Drafts.assertGolden` stores the specification and its codes as golden files ([Golden files](testkit.md#golden-files)).
So a reader's tests verify the drafts of its documents. The OData reader `odata` and the OpenAPI reader `openapi` pass
the contract, keep golden drafts of their documents, and each runs a draft on dc's engine against a scripted service.

A library that a reader needs and dc does not have is the plug-in's own dependency. No other dc module requires the
OpenAPI reader's YAML library (Jackson's YAML module with SnakeYAML), so the server adds it to its module path with the
plug-in. A plug-in of yours puts such a library in its folder ([A plug-in's folder](#a-plug-ins-folder)).

A reader has no language feature, so it has none of the documents of [a plug-in's
feature](#a-plug-in-features-documents) and no `docs` folder: the site lists every `plugins/*/docs/*.md` under
Extension languages, and a reader is not one. A reader of this repository keeps its guide in
[Drafting from an API document](../user/drafts.md).
