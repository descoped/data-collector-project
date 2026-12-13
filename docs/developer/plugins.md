---
title: "Writing a plug-in"
description: "How to write each kind of plug-in of dc, register it, and hold it to the contract of its kind."
order: 2
---

# Writing a plug-in

This page tells how to write a [plug-in](../glossary.md#plug-in) for the Data Collector (dc): a Java module that gives
dc a query language, functions, request signers, a fetcher, a connector, a content store, a store of host state, an
engine observer, a processor or a reader of API documents. It starts from a whole plug-in you can copy, then gives the
rules every kind shares, then one section per kind. What the SDK's artifacts are and what is stable is in
[The SDK](sdk.md); how an operator adds a plug-in to a server is in [Running dc](../user/operations.md#adding-plug-ins).

## Write a plug-in

Start from the template, [`examples/plugin-template`](../../examples/plugin-template). It is a whole plug-in, written
as someone outside this repository writes one: a project of its own, with no parent, that takes of dc only the plug-in
API, the test kit and the BOM at their published coordinates. CI builds it against the SDK that the same build
installed. Its plug-in is the query language `lines`, where a query is the start of a line.

The template holds these files:

| File | What it is |
|---|---|
| `pom.xml` | `dc.version`, the BOM, the API in scope `provided`, the test kit in scope `test`, and the JVM flags of the tests |
| `module-info.java` | the module `org.example.dc.lines`: it requires `io.descoped.dc.api` and provides `QueryLanguage` |
| `LinesLanguage.java` | the language: its name, version and meaning, and the compile of a query |
| `META-INF/services/...` | the same provider, for the class path |
| test `module-info.java` | the tests, a module of their own that requires the test kit alone |
| `Lines.java` | the language under test, found as dc finds it (`PluginCheck.provider`) |
| `LinesPluginTest.java` | the plug-in loaded as the server loads it, and what it takes of dc |
| `LinesLanguageContractTest.java` | the [contract](#the-contracts) every query language passes |
| `LinesDocumentsTest.java` | the documents of the feature, written from its tables |
| `LinesSpecificationTest.java` | a text that uses `lines 1`, run with dc and resumed after a stop ([The test kit](testkit.md)) |
| `docs/` | `lines.md`, `lines-1.json` and `lines.tmLanguage.json`: the reference, the JSON document and the grammar |

To make your own plug-in of it:

1. Copy the folder. Rename the group, the artifact, the module and the package.
2. Replace `LinesLanguage` with your provider, and its registration with your kind's ([the
   kinds](#the-kinds-of-plug-in)).
3. Replace the contract test with your kind's, and change the name in `LinesPluginTest` and `Lines`.
4. Write the documents of your feature once with `-Dgolden.update=true`, then write the reference's text around its
   tables.

```sh
mvn verify                       # the contract, the documents and the runs
mvn verify -Dgolden.update=true  # writes the documents again from the tables
```

The jar that `mvn package` makes is the plug-in. An operator puts it in a folder of its own under the plug-ins'
folder, with the libraries it brings ([The folder of a plug-in](#the-folder-of-a-plug-in)). The server logs one line
for each plug-in when it starts, such as `Plug-in lines: query language lines`. From then on `GET /language` lists
`lines 1` beside dc's own features ([REST API](../user/rest-api.md)), and a text that names it is checked and run as
any other.

The image's check command loads the plug-ins of `/opt/dc/plugins` too, so you can check a text with your plug-in
without a server. Here `books.dc` is the text of [A small language](#a-small-language), and `empty.dc` the same text
with the query `items lines ''`:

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
finds every provider of a service in one place, `io.descoped.dc.api.internal.Providers`: its own modules first, then
the module layer of each plug-in the server loaded. Nothing in a specification names a class, and dc loads no class by
a name a specification gives.

Each kind implements one interface of `data-collector-api` and is chosen in one way:

| Kind | Interface (`io.descoped.dc.api.`) | How dc chooses it | Example |
|---|---|---|---|
| Query language | `query.QueryLanguage` | its name, on the `uses` line and in each query | `css`, the template's `lines` |
| Functions | `function.FunctionProvider` | its name, on the `uses` line and in each call | `sign` (integration tests) |
| Request signers | `signing.SignerProvider` | its name, on the `uses` line and in `signed by` | `hmac`, `jws` (integration tests) |
| Fetcher | `fetch.FetcherProvider` | its name, on the `uses` line and in `fetch with` | `browser` |
| Connector | `connector.ConnectorProvider` | its name, on the `uses` line and as its function's word | `catalog` (test kit's tests) |
| Content store | `content.ContentStoreProvider` | its name, in `data.collector.content.store` | `rawdata`, `discarding` |
| Store of host state | `limits.HostStateStoreProvider` | its name, in `data.collector.limits.store` | `postgres` |
| Engine observer | `observer.EngineObserver` | every one found is called | `PrometheusEngineObserver` |
| Processor | `ProcessorProvider`, `Processor` | its name, in a `process` step | [below](#a-processor) |
| API documents | `draft.ApiDocumentReader` | a document's first bytes, or its name | `odata`, `openapi` |

The first five are [features](../glossary.md#feature) of the specification language: a
[specification](../glossary.md#specification) names each one it uses, with its version, on its
[`uses` line](../glossary.md#uses-line). The operator's configuration chooses a content store and a store of host
state. An engine observer has no name. A processor has a name that only a `process` step reads. A reader of API
documents takes no part in a run: the image's draft command uses it.

The figure shows where each kind takes part in a run.

```mermaid
flowchart LR
    accTitle: Where each kind of plug-in takes part in a run
    accDescr: The check compiles queries and reads the names of functions, signers, fetchers and connectors. The run calls each kind in turn, and every event goes to the engine observers.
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

The POM depends on `data-collector-api`, on the plug-in's own libraries, and, in test scope, on the test kit. A plug-in
whose tests run no specification takes `data-collector-testkit-base`. One whose tests run texts with dc (a connector, a
reader of API documents, or tests like the template's) takes `data-collector-testkit`, which brings the base. A plug-in
outside this repository takes the versions from the BOM ([Depending on the SDK](sdk.md#depending-on-the-sdk)).

These rules hold for every kind:

- **The constructor is cheap.** dc makes every provider of a kind to read its name, also when it chooses another one.
  So a constructor and `name()` do no I/O; the work belongs in `open`, `initialize` or the first call. A content
  store or store of host state whose constructor or `name()` throws stops the choice of any provider (fail closed),
  with a `ServiceConfigurationError` that names its class (`NamedProviders`).
- **A plug-in requires no module of dc but `io.descoped.dc.api`.** The server refuses one that does (`PluginLoader`).
- **One name, one provider.** Two providers of one name in a namespace refuse the server's start. The features of the
  language share one namespace. Content stores, stores of host state, processors and readers each have their own.
- **Loaded once, shared by every run.** A query language, a provider of functions or signers, a fetcher provider, a
  connector and an engine observer serve every worker and every item at once. They are safe for threads.

## Loaded as the server loads it

The server loads plug-ins from the folder that `data.collector.plugins.directory` names. The image sets it to
`/opt/dc/plugins`, which is there and empty: the image ships every plug-in of `plugins/` on the server's module path,
so the folder is for the plug-ins of others. The image's check command and its draft command load them the same way.
The code is `io.descoped.dc.server.plugins.Plugins`, which reads the folder, and
`io.descoped.dc.api.internal.PluginLoader`, which loads each plug-in.

### The folder of a plug-in

Each folder directly in the plug-ins' folder is one plug-in: its jar and the jars of the libraries it brings, all
directly in that folder. Hidden files and folders, whose names start with `.`, and files that are not jars are not
read. A plug-in's libraries are its runtime dependencies, which
`mvn dependency:copy-dependencies -DincludeScope=runtime` copies beside its own jar.

```text
/opt/dc/plugins/
  lines/
    dc-lines-<version>.jar
    <a library it brings>-<version>.jar
```

A plug-in of this repository is no example of a folder. The image has each on the server's module path already, so the
same jar in a folder is a module dc has, which the loader does not read. The start is then refused, since the folder
gives dc no provider.

### The module layer

Each plug-in gets a module layer of its own, whose parent is dc's layer, with one class loader whose parent is the
JDK's platform class loader. So:

- Two plug-ins can bring two versions of one library.
- A module dc has is taken from dc, and the plug-in's copy of it is not read: the plug-in API, SLF4J, Jackson and the
  secrets client among others.
- A plug-in sees only the modules it reads. It never sees what dc has on its class path, and brings its own copy of
  such a library.

Every kind of this page is loaded from a plug-in. Other services are not: a secrets provider, a rawdata provider, an
authenticator of the server or a health resource in a plug-in is not found. dc looks for those on its own module path
and class path alone.

### All of them or none

The server makes and checks every provider of every plug-in before it installs any. One that cannot be installed stops
the start, with a message that names its folder and says why in names of modules, classes and providers. What a
plug-in throws is named by its class alone. The start is refused when:

- a jar lies directly in the plug-ins' folder, a plug-in's folder holds no jar or holds a folder, or two of its jars
  are the same module;
- a jar cannot be read as a module, or the plug-in does not resolve: a module it requires is missing, or a package is
  split;
- a jar that gives a provider has no `module-info` (a library it brings may have none);
- a named module of the plug-in requires a module of dc other than `io.descoped.dc.api`;
- the plug-in gives dc no provider, or a provider cannot be made or gives no name;
- two providers, of two plug-ins or of a plug-in and dc, give one name in one namespace (`local` is dc's own store of
  host state);
- the rules of the language refuse a feature ([Names, versions and meanings](#names-versions-and-meanings-of-features));
- a processor gives a class dc cannot make: not public, or its package neither exported nor open to dc.

The rule on what a plug-in requires covers its named modules only. A library without a `module-info` is an automatic
module, which reads every module, dc's among them. A plug-in runs with dc's rights either way ([Trust](#trust)).

### The modules of the JDK

The image's Java runtime is made with `jlink`, and promises plug-ins a fixed list of the JDK's modules ([The modules of
the JDK](sdk.md#the-modules-of-the-jdk)), the one list `PluginLoader.JDK_MODULES` that the server's `RuntimeModulesTest`
holds the image's `jlink` to. `java` resolves every module of the runtime (`--add-modules ALL-MODULE-PATH,ALL-SYSTEM` in
`java.args`, `check.args` and `draft.args`). A plug-in may require any promised module, and one that requires another
module of `java.*` or `jdk.*` is refused at the start. A library without a `module-info` that uses a module the runtime
lacks fails only when it uses it, so list in the plug-in's `module-info.java` the modules of the JDK its libraries need.

### Class loaders

dc does not set a thread's context class loader when it calls a provider. The context class loader is the
application's, which does not see the plug-in's layer. So a library that looks its own services up with that loader
(JDBC's `DriverManager`, some XML and JSON libraries) does not find what the plug-in brought. Give such a library the
plug-in's own class loader or module layer instead. The store of host state `postgres` finds its JDBC driver that way,
with `ServiceLoader.load(module.getLayer(), Driver.class)`.

### Trust

A plug-in is code that runs with the server's rights. It can read what the server reads, its configuration and its
secrets included, reach what the server reaches, and write what the server writes. dc checks no signature of a
plug-in. The image keeps `/opt/dc` owned by root and not writable by the server; an operator installs only plug-ins
they trust, and mounts them read-only. The rules of this page hold a well-behaved plug-in to dc's rules; they do not
hold back a plug-in that means harm.

### Testing that it loads

A plug-in's tests are a module of their own (`src/test/java/module-info.java`) that requires the test kit. The plug-in
exports nothing, so the tests reach it as dc does, through its `provides`, and no class of dc's engine compiles in
them. Tests that read the plug-in's package-private code run patched into its module instead, as those of `rawdata`,
`browser` and `postgres` do ([Adding the kit to a build](testkit.md#adding-the-kit-to-a-build) tells both setups).

Three methods of the test kit (`io.descoped.dc.testkit.plugin`, in `data-collector-testkit-base`) take the plug-in's
module by its name:

- `PluginCheck.provider(service, module)` gives the one provider of the service that the module gives. A module that
  does not say `provides` has none, and the test fails.
- `PluginCheck.assertLoads(module)` loads the module with the server's own loader and checks, and gives what it gives
  dc as the server logs it. It fails as the server's start would, and also when the module requires a module of the
  JDK that the image does not promise (`PluginLoader.JDK_MODULES`).
- `PluginBoundary.assertHeld(module)` holds what the plug-in takes of dc: the plug-in API, and in its tests the test
  kit and dc's simulators of closed sources (`io.descoped.dc.simulator.*`), each by the packages its module exports.

`PluginBoundary` reads what the build made and what the tests run with: the classes and resources of the plug-in and
its tests, the libraries on their paths, the dependency tree the build resolved and the effective POM. In the POM it
reads every JVM and compiler argument. None may open, export, patch or add reads to a module of dc but the plug-in's
own, and no artifact of dc may be on a path.

The POM writes the two files it reads before the tests run:
`target/dc-dependencies.json` (the dependency plugin's `tree`) and `target/effective-pom.xml` (the help plugin's
`effective-pom`), as the template's POM does. A plug-in of this repository sets the property `plugin-boundary.phase` to
`generate-test-resources` instead. A collector may also take dc's plug-ins in test scope
([Writing a collector](collectors.md)).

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

## Names, versions and meanings of features

A query language, a provider of functions, a provider of signers, a fetcher provider and a connector provider are
features of the language. Each says four things of itself:

| Method | What it gives |
|---|---|
| `name()` | The name a text writes it by: an ASCII letter or `_`, then ASCII letters, digits, `_` and `-`. |
| `version()` | A `FeatureVersion`, a major and a minor. A minor version only adds; a new major may change or remove. |
| `meaning()` | What the feature is for, in a sentence or two, for people. |
| the parts | A query language's `gives()` and `title()`; a provider's `functions()`, `signers()` or `options()`; a connector's `title()` and `grammar()`. |

dc reads them once, to check each specification and to write the feature's JSON document, which the server serves at
`GET /language/<name>/<version>`. A text that writes `uses api 1, lines 1` runs where dc has `lines 1.2`, since a minor
only adds. A text for a version dc does not have is refused (`spec.*` codes,
[the specification language](../language/README.md)).

A name may not be one the language has taken (`Language.taken` of data-collector-dsl): a word of a feature, such as
the query terms `body`, `json-items` and `xml-items`, a word kept for later, or the name of a feature. A fetcher may not
be named `http`, which is dc's own. A provider that breaks these rules, or gives no version or no meaning, makes every
check and run fail with an error that names it (`LanguageFeatures`), and the server refuses to load it.

## The documents of a plug-in's feature

A plug-in whose feature has words or options keeps three documents in its module's `docs`: its reference
(`<name>.md`), its JSON document for tools (`<name>-<version>.json`) and its TextMate grammar
(`<name>.tmLanguage.json`). They are written from the feature's tables, and a test holds them with the test kit's
`FeatureDocuments`, as the template's `LinesDocumentsTest` does with
`FeatureDocuments.of(Lines.language()).assertWritten()`. How the tables write them, and the rules of each file, are in
[The documents written from the tables](language.md#the-documents-written-from-the-tables).

The reference has the shape of dc's own: a short opening, then `## An example`, a whole specification that uses the
feature, then `## Grammar`, the feature's productions, with each word as one alternative, written as its words table
writes it (`term = "lines" raw ;` in the template's). The kit's `FeatureDocuments.assertWritten`, which the plug-in's
documents test calls, holds that shape in the plug-in's own build
([The documents written from the tables](language.md#the-documents-written-from-the-tables)).

The site shows the reference of every plug-in of `plugins/` under [Extension languages](../extensions/README.md), so a
plug-in added there joins that section with no other change.

## What every plug-in keeps secret

A plug-in sees values that may be secrets: a document from outside, a header's value, an argument read from
`secret '...'` or `setting '...'`, an option of a fetcher, a value of the configuration. The rules are the same for
every kind:

- A plug-in never logs such a value, at any level, and never puts one in an exception's message.
- A plug-in never makes another library's exception the cause of its own when that message may show a value. A
  parser's message often shows a token of the document. Give the failure by its class and place instead.
- dc shows the class of what a plug-in threw, never its message. The exceptions are those whose reason the plug-in
  writes for dc to show: `FetchFailedException`, `WalkFailedException`, `QuerySyntaxException` and
  `ApiDocumentException`.
- The `toString()` of every value type of the API (`FetchRequest`, `SignedRequest`, `QueryBinding`,
  `Processor.Input` and the rest) names its parts and never a value, so a plug-in may log one.

The contracts of the kinds that see values test this. Each makes a random secret, passes it where the plug-in sees
values, and reads every failure's message, cause and suppressed exception, and every line logged at every level
(`io.descoped.dc.testkit.log.CapturedLog`). The loggers read are those the hook `loggers()` names, the plug-in's
package by default. A plug-in that logs through a library adds that library's loggers.

## The contracts

Each kind has a contract in the test kit: an abstract JUnit 6 class whose tests hold what dc relies on of every plug-in
of that kind, from the caller's side. The plug-in's test class extends it, gives the plug-in and the few samples it
asks for, and passes. A plug-in that cannot do what a test asks (a fetcher that never gives a file) says so through a
hook, and the test then holds what follows from that. No test of a contract is skipped, and no plug-in weakens one.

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

The contracts of `data-collector-testkit` read, print, check and run texts with dc, which the base cannot depend on:

| Contract | Abstract hooks | Hooks with a default |
|---|---|---|
| `ConnectorGrammarContract` | `provider()`, `texts()`, `refused()` | `walkCodes()`, `documents()`, `earlierDocuments()`, `loggers()` |
| `ConnectorContract` | `provider()`, `text()`, `layOut()`, `answer(request)`, `change()` | `answerHeaders(request)`, `origins()`, `logins()`, `settings()`, `incremental()`, `loggers()` |
| `ApiDocumentReaderContract` | `reader()`, `document()`, `refused(marker)`, `referencing(url)` | none |

The first two are in package `io.descoped.dc.testkit.connector`, the third in `io.descoped.dc.testkit.draft`. The
contracts call a plug-in as dc does; they are no test of dc. What dc does around a plug-in, such as following a
fetcher's redirect, is held by dc's own tests. Running a whole specification with a plug-in is in
[The test kit](testkit.md).

## A query language

A [query language](../glossary.md#query-language) reads a document and gives values and items of it. A text writes a
query as the language's name and its text, `css 'a.next::attr(href)'`, and dc looks the name up among the providers of
`QueryLanguage`. dc has `jq`, `xpath` and `regex`; `css` is a plug-in. Write one for a document format dc cannot read,
or for a new way of reading one it can.

### The interface

`QueryLanguage` says what the language is and compiles its queries:

| Method | What dc uses it for |
|---|---|
| `name()`, `version()`, `meaning()` | The feature ([Names, versions and meanings](#names-versions-and-meanings-of-features)). |
| `gives()` | What a query gives as a split and as a value, and with which type. |
| `title()` | How a message names a query: `CSS query` in "The CSS query "..." does not compile". |
| `readsInput()` | `true` for a language that reads the text of the query before it, as `regex` does in `jq '.next' \| regex '[0-9]+'`. |
| `takesBindings()` | `true` for a language whose queries read variables of the run as `$name`. |
| `splits()` | `true` when a query of the language can be the split of `items` or `each`. |
| `compile(text)` | A `CompiledQuery`, or a `QuerySyntaxException`. |
| `isItem(document)` | Whether a document is one the language reads as it is: an item its own split gave. |
| `parse(bytes)` | A document from bytes: a response's body, or an item of another language. |
| `serialize(item)` | The bytes stored for an item, which another language reads. |
| `contentType()` | The content type of what `serialize` writes, such as `text/html`. |
| `accept()` | The media types it reads ([The media type it accepts](#the-media-type-it-accepts)). |

A query of a language that reads its input must have a query before it, and its text is never a template.

`CompiledQuery` runs a compiled query:

| Method | What it does |
|---|---|
| `value(document, bindings)` | The one value the query gives: a `String`, a `Long`, a `BigDecimal` (or `Double` when not finite), a `Boolean`, or `null`. |
| `split(document, bindings)` | The items of the document, in its order. By default it throws `UnsupportedOperationException`. |
| `splits()` | Whether this query splits. A CSS query that gives an attribute answers `false`, though the language splits. |

A `QueryBinding` is the name the query reads (`$name`), the name of the run's variable and its value, which may be
`null`. Its `toString()` never shows the value.

### How dc calls it

- **Compiled once, run many times.** dc compiles each query of a specification once, when it checks it, and shares the
  compiled query between every thread of every run. A compiled query keeps no state between documents.
- **On many threads.** The items of a run are worked on at once (at most `data.collector.worker.threads`), so one
  compiled query runs on several threads, each with its own document.
- **The document at hand.** A language reads its own items as they are (`isItem`) and any other document from its
  bytes (`parse`). So an item of one language reaches the queries of the next as the bytes `serialize` wrote.
- **Nothing is run.** A document is input from outside. A language never runs or fetches what a document names.

### Failures

- **A text that is not a query.** `compile` throws `QuerySyntaxException(problem, range, cause)`. dc reports it before
  any run as the [diagnostic](../glossary.md#diagnostic) `query.syntax` at the query's place: "The
  &lt;title&gt; "&lt;text&gt;" does not compile: &lt;problem&gt;". The `Range` holds the offsets of the problem in the
  text, from 0, or is `null` when the language does not know where.
- **A compile that fails otherwise.** Any other exception from `compile` is `query.syntax` too, with no place and the
  class of the exception alone.
- **A failure at run time.** `value`, `split` and `parse` throw a `QueryException` whose message shows nothing of the
  document. dc fails the step.

`css` shows both. A selector that names no attribute is a syntax error with its place:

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

A page that jsoup cannot read fails with its size and the class of the failure. jsoup's exception is not the cause,
since its message may show a part of the page:

```java
} catch (IOException | RuntimeException e) {
    throw new QueryException("Error parsing " + (bytes == null ? "no body" : bytes.length + " bytes") + ", "
            + HTML + ": " + e.getClass().getSimpleName());
}
```

### The media type it accepts

dc sends an `Accept` header with every request whose text sets none, decided by what reads the answer before anything
is sent (`AcceptDefaults`). When every query that reads the answer is of one language, the value is that language's
`accept()`. When nothing reads the answer, when queries of more than one language read it, or when it is read whole
(`body`), by a processor or as an item stream, the value is `*/*`.

`accept()` gives the media types the language reads, as RFC 9110 writes the value of `Accept`. By default it is
`contentType()`. A language that reads more than that says so:

| Language | `accept()` |
|---|---|
| `jq` | `application/json`, its `contentType()` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| `regex` | never asked: it reads the text of the query before it |

A language that reads anything gives `*/*`. [The headers dc adds](../language/api.md) are part of the `api` feature.

### A small language

The template's `lines 1` (`org.example.dc.lines.LinesLanguage`) is a whole query language in one class. A document is
text. As a split, `lines 'book '` gives each line that starts with the text; as a value, the rest of the first such
line:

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

A specification uses it as any other language. This is the text of the template's `LinesSpecificationTest`, with the
test's own host:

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

The check of it, and of the same text with an empty query, is in [Write a plug-in](#write-a-plug-in).

### The contract

`QueryLanguageContract` holds that:

- the language says what it is, the same each time, with a name that is a name of the text;
- a query is compiled once and runs many times with the same result, and keeps no state between runs;
- a compiled query is safe on many threads;
- a syntax error is a `QuerySyntaxException` with its range;
- a failure at run time is a `QueryException` that shows nothing of the document;
- `accept()` is a list of media ranges, the same each time.

The test gives a document that holds the contract's secret, a value query that finds it, a split query with the number
of items it gives, and a text that does not compile with the range of its problem. The template gives them so:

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

Three hooks have a default: `failing(secret)` gives a query and a document it fails on, `notADocument(secret)` bytes
that are not a document of the language, and `bound()` a query that reads a binding, with two values and what each
gives. A language that cannot fail at run time, or reads any bytes, gives none, and the contract then holds that
it does not fail. `css` gives neither: jsoup reads any bytes as HTML, and a selector never fails on a page.

## A provider of functions

A provider of functions gives specifications functions of a deployment's own, called as `provider.function(argument,
...)` as a value, or as `${provider.function(...)}` in a text. It is how a specification reaches code a deployment
writes, such as a scheme of its own for a value of a URL.

### The interface

`FunctionProvider` has `name()`, `version()`, `meaning()` and `functions()`, a map from each function's name to a
`ProvidedFunction`:

| Part | What it is |
|---|---|
| `meaning` | What the function does, in one sentence. |
| `arguments` | Its arguments in order, each a `ProvidedFunction.Argument(name, type, meaning)`. |
| `gives` | What it gives, and with which type, in one sentence. |
| `code` | The `ValueFunction`: `Object apply(List<Object> arguments)`. |

The `ArgumentType` of an argument is `TEXT` (the function gets a `String`), `WHOLE_NUMBER` (a `Long`), `BOOLEAN` or
`ANY`. `KEY` is for a signer only. A name passes the value it holds, and a setting that is not set is `null`.

The integration tests' provider `sign` (`TestFunctions`) gives `sign.hmac`:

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

A text calls it in a URL, as `FunctionsTest` does:

```dc
specification FUNCTIONS "functions" {
  uses api 1, jq 1, sign 1
  topic "functions"

  get page "https://api.example.com/${sign.hmac('x')}/items?page=2" {
  }
}
```

### How dc calls it

- **Before a run** dc checks each call: a function the provider does not give is `function.unknown`, and a call with
  another number of arguments is `function.arguments`.
- **In a run** dc calls the function each time it fills in a value that holds the call, on the thread of the step,
  with the arguments in order in a list the function cannot change. One function runs on many threads at once.
- **A value that makes a call is secret,** as is what reads it: dc masks it wherever it masks a secret.

### Failures

A function that throws fails its step. The message names the provider, the function and the class of what was thrown
("The call sign.fail in ... failed with java.lang.IllegalStateException"), never its message, and the exception is not
kept as the cause. A step that needs the value fails when the function gives `null`.

### The contract

`FunctionProviderContract` holds that names and arity are known before a run and the same each time, that no function
takes a `key`, that a function takes its arguments as given, that a secret it is given, and what it makes of one, is in
no log line or message, and that a function is safe on many threads. The test gives a call of each function with the
secret in its text arguments, and marks with `Call.failing(...)` the calls that fail:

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

A function that gives a new value each call, such as a time or a number used once, answers `false` to
`sameForSameArguments(function)`.

## A provider of request signers

A signer adds the headers that sign a request, as a service with a security scheme of its own asks: an HMAC of the
method, the path and the body, or a signature with a time and a nonce. A login or a function cannot do this, since
neither sees the request as it is sent. A text writes `signed by provider.signer(name = argument, ...)` in its
source's block (every request to the source's origin) or in one request. Where a signer's keys may go is in
[Security](../user/security.md).

### The interface

`SignerProvider` has `name()`, `version()`, `meaning()` and `signers()`, a map from each signer's name to a
`ProvidedSigner`:

| Part | What it is |
|---|---|
| `meaning` | What the signer does, in one sentence. |
| `arguments` | Its arguments, each a `ProvidedFunction.Argument`. A text gives each by its name, every one and no other. |
| `headers` | The names of the headers it adds; at least one, each a token of HTTP. |
| `code` | The `RequestSigner`: `Map<String, String> sign(SignedRequest request, Map<String, Object> arguments)`. |

`SignedRequest` is the request as it will be sent: `method()`, `url()`, `headers()` (every header it sends, those dc
adds among them) and `body()`.

An argument of the type `KEY` names a private key in the worker's secrets provider. The signer gets a `SigningKey`,
which signs bytes and never gives the private key:

| Method of `SigningKey` | What it gives |
|---|---|
| `algorithms()` | The JOSE algorithms the key signs with: `PS256`, `RS256`, `RS384`, `RS512`, `ES256` or `EdDSA`; never `none` or an HMAC. |
| `algorithm()` | The one to use when nothing asks for another: `RS256` for an RSA key that names none, else the first. |
| `keyId()` | A JWK's `kid`, or the key's JWK thumbprint (RFC 7638, SHA-256). |
| `publicKey()` | The public key. `certificates()` and `certificate()` give its certificate chain, own certificate first. |
| `sign(algorithm, content)` | The signature as JOSE writes it (for ECDSA the two numbers, not DER). |

A key that names its own algorithm (a JWK with `alg`) signs with that one only. The key is read into guarded memory for
each signature and closed when it is made. The integration tests' signer `jws.sign` uses one (shortened from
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

A text that signs every request to its source with the integration tests' `hmac.sha256` (shortened from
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

- **Before a run** dc checks each `signed by`: a signer the provider does not give is `signer.unknown`, and a missing
  or unknown argument is `signer.arguments`. A provider whose signer adds no header, a header twice, or a header whose
  name HTTP does not allow, is refused, and nothing is checked or run while it is installed (`SignerProviders`).
- **Before each attempt,** once the attempt has its place at the host's [gate](../glossary.md#gate), dc calls `sign`
  with the request as it will be sent. A request tried again is signed again, so a time or a nonce is new each time.
  The headers it gives are added after every other header.
- **The arguments are secret,** and so are the headers the signer adds: dc masks them wherever it masks a secret
  header. A [dry run](../glossary.md#dry-run) calls no signer and shows each header masked.
- **A request through another fetcher than `http` is never signed** ([A fetcher](#a-fetcher)).

### Failures

A signer that throws, gives no header, a header it does not name, or a header without a value, fails the request before
it is sent. The message names the provider, the signer and, for a header, its name: never a value, and of what was
thrown only its class ("The signer hmac.sha256 failed with ...").

### The contract

`SignerProviderContract` holds that:

- names, arguments and headers are known before a run and the same each time;
- a signature adds only the headers the signer names, each with a value, and leaves the request and the arguments as
  they were;
- a key signs and is never shown: its text and its private key, in every common encoding, are in no header, log line
  or message;
- the arguments and the headers are in no log line or message;
- a signer is safe on many threads.

The hook `signing(signer, secret, key)` gives each signer's arguments: the secret for each text argument, and the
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
takes the same line for its HTML pages.

A fetcher gives documents. It never writes the stream, and never decides scope,
order or what is seen: which requests are made, their headers, where they go, the host's limits, the attempts and what
is stored stay dc's.

### The interface

`FetcherProvider`:

| Method | What it does |
|---|---|
| `name()`, `version()`, `meaning()` | The feature. |
| `options()` | The options it takes, in order, each a `FetcherOption(name, type, meaning, required)`. |
| `check(options)` | Other problems with the options a text writes, each a sentence that names the option, never its value. |
| `sessions()` | Whether its fetchers open browser sessions for a journey. By default `false`. |
| `open(context)` | The `Fetcher` of one run. |

`Fetcher` is `AutoCloseable`:

| Method | What it does |
|---|---|
| `fetch(request)` | Fetches one attempt and gives a `Fetched`. Throws `IOException` when the fetch fails. |
| `session(request)` | Opens a browser session for a journey ([A journey's session](#a-journeys-session)). By default unsupported. |
| `close()` | Closes the fetcher and what it holds. |

The test fetcher `files 1` (`FilesFetcher` of data-collector-testutils) answers a request from a folder of files,
without a status. Its one option names the folder, and its check refuses a folder that is not there:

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

- **Before a run** dc checks each `fetch with`. A fetcher dc does not have, or `http` named, is `fetch.unknown`. A
  required option left out, an option the fetcher does not take, or a value of the wrong type is `fetch.options`,
  together with what `check` finds. `check` gets only the values the text writes; an option given as a name or a
  setting is not in the map, since only the run knows its value.
- **No credential goes to a fetcher.** A request through a fetcher that has a login, a signer, a source with a signer,
  or a secret header of its own is `fetch.credentials`, since a fetcher may make requests of its own. Such a request
  runs only through `http`. A [dry run](../glossary.md#dry-run) calls no fetcher.
- **Once a run.** dc opens the fetcher with `open(context)` the first time a request of the run needs it, and closes
  it when the run ends, whatever the end (`RunFetchers`). Two runs at once each have their own. A provider that throws
  from `open` fails the request at once, and every later request of the run through it. A provider keeps what
  outlives runs itself, as `browser` keeps its pools of browser slots.
- **Each attempt** is a `FetchRequest`: `method()`, `url()`, `headers()`, `body()`, `options()` and `attempt()` (from
  1). dc calls `fetch` on a virtual thread of its own, named `dc-fetch-<name>`, and the items of a run fetch at once.
- **A timeout.** dc interrupts an attempt that takes longer than `context.timeout()`
  (`data.collector.http.request-timeout`). The fetcher stops and throws, the attempt counts as failed, and the file of
  an answer that comes after is deleted.
- **The headers** are the request's own `header` lines, its body's `Content-Type`, and the `User-Agent`, `Accept` and
  `Accept-Language` dc adds where the text sets none. They never include the source's headers, a login's, a signature,
  a secret header or `Accept-Encoding`. A fetcher sends them only to the origin of the request's URL.
- **No redirect is followed.** A fetcher gives a redirect as its answer, with its status and `Location`. dc follows it
  one hop at a time with the same fetcher, under the [host limiter](../glossary.md#host-limiter) and the
  [address guard](../glossary.md#address-guard). A final URL that differs from the request's is checked as a hop.

### What a fetch gives

`Fetched` is made with `Fetched.bytes(...)` or `Fetched.file(...)`:

| Part | What it is |
|---|---|
| `finalUrl` | The URL the fetch ended at: the request's, or one a page's script led to. |
| `status` | The status the source gave, or `OptionalInt.empty()`. |
| `headers` | The headers of the answer. |
| `contentType` | The content type of the body, or `null`: dc then takes `Content-Type`, else `application/octet-stream`. |
| the body | Bytes, or a file only its owner can read, which dc reads, moves and deletes. |
| `details` | What the fetcher reports of the fetch, by name, as text. The manifest writes them under `fetch-info`. |

A fetch without a status is a success: `accept`, `retry while`, a busy source's wait and a login's `401` act only on a
fetch with one. dc stores a final URL at another origin than the request's by its origin alone, except in a crawl.

The body is the document itself. dc decodes a content coding only for `http`, so a fetcher that speaks HTTP asks for
the codings it can decode and decodes them. dc stores a body from a fetcher as it stores `http`'s, and reads its kind
the same way. Its manifest has `fetch-info` (the fetcher's name, the final URL, the status and the details) in place of
`http-info`; the record is `FetchInfo`.

`files 1` gives a body as bytes, no status, and the file's path in the details:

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
| `admit(page, url, method, within)` | dc's host limiter for such a request. |
| `configuration(key)` | A value of the worker's configuration, for keys of the fetcher's own. |

A request dc gives the fetcher has passed the guard already. A request the fetcher makes of its own has not: a
sub-resource a page asks for, a frame, a hop of a redirect inside a browser. Before each one the fetcher asks
`mayReach(url)`. It refuses a URL that is not `http` or `https`, and a host that is or resolves to a loopback, private,
link-local, shared or metadata address, unless the operator allows the address or the text writes the host. The name
is resolved on the thread that asks, so an engine that resolves it again on its own must refuse those addresses too.

The `browser` fetcher lets a page's sub-requests go to the page's own origin, which dc reached for the document, and
asks the guard for every other:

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

Once it may go, such a request waits for dc's host limiter, as dc's own requests do. What the limiter does with it
(caps, spacing, budgets and costs, pauses and blocks) is in [Being gentle with hosts](../user/limits.md). The
fetcher's part is this:

- `admit(page, url, method, within)` returns an `AdmittedRequest` when the limiter of the URL's host lets the request
  start. `page` is the `FetchRequest` dc gave the fetcher; `within` is what is left of the attempt's time.
- A request to the page's own host runs under the page's place, so a page under `at most 1 at once` never waits for
  itself. A request to another host takes a place there.
- A refusal is an `AdmissionRefusedException` whose `reason()` is `BLOCKED`, `BUDGET_SPENT` or `LATE`. The request is
  not sent; the fetcher fails it where it was asked for and goes on.
- The fetcher gives each place back before its fetch returns: `answered(status, headers, body)` with the answer,
  `failed()` for a connection that failed, or `close()` for a request given up. `answered` gives `false` for a block,
  which the fetcher fails. It passes the body only when `readsBody()` says a cost line reads it.
- A fetcher that handles events on one thread, as `browser` does, waits for each admission on a thread of its own, so
  a wait never holds up the page.

A context of a test gives `RequestAdmission.UNLIMITED`, which admits every request at once.

A fetcher that reads more of a document than `maxBodyBytes()` stops and throws `BodyTooLargeException`. dc fails the
request as it fails `http`'s body over the most (`response.too-large`) and does not try it again. A fetcher reads the
configuration keys it needs (`browser` reads `data.collector.browser.endpoints` and its neighbours) and never logs a
value. Its keys are listed in [Configuration](../user/configuration.md).

### Failures of a fetch

A fetch that fails throws an `IOException`, and dc tries it again while attempts are left. dc logs the class of every
failure and of each cause, never a message, which may hold a URL's query or a part of a document. So that an operator
can see why an attempt failed, a fetcher throws `FetchFailedException(reason)`, whose reason it writes itself: its own
words and names (a key of the configuration, a status, the class of an exception), never a URL's path or query, a part
of a document, a value of the configuration or another library's message. dc logs at most 300 characters of that
reason beside the class. The `browser` fetcher does so:

```java
if (pool == null) {
    throw new FetchFailedException(BrowserSettings.ENDPOINTS + " names no Lightpanda to render a page in");
}
if (!"GET".equals(request.method())) {
    throw new FetchFailedException("The browser renders a GET only; a " + request.method() + " is sent through http");
}
```

A provider that cannot open a fetcher throws an unchecked exception from `open`. dc reports it by its class only, so a
provider that wants the operator to see the reason logs it first, by the key it concerns and never the value, as
`BrowserFetcherProvider.open` does.

### A journey's session

A [journey](../glossary.md#journey) runs a login in a real browser. A fetcher whose provider answers `true` to
`sessions()` opens a `Session` for it with `Fetcher.session(SessionRequest)`. A journey through a fetcher that offers
none is refused before the run (`journey.no-sessions`). The `browser` fetcher opens sessions with
`engine = 'chromium'` (`ChromiumSession`).

`SessionRequest` has the URL the session opens first, the values of the options, and, for a login of the authorization
code grant, a `SessionRedirect`: the client's redirect URI and the state of the pushed request, which the session
catches before it leaves the browser. A `Session` takes the journey's steps one at a time:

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

dc runs every step on one thread of the journey's own, under a deadline: the opening under twice the time of an
attempt, a wait under its bound, the others under the time of an attempt. dc interrupts a step past its deadline, and
the session stops and throws. dc closes the session when the page and the cookies are read, or the journey failed. The
close may come from another thread while a step is still in a method, and it then ends that method too. A session asks
`context.mayReach(url)` before every URL it opens itself; what the browser loads on its own is held by the operator's
egress filter, and a provider opens no session when the operator gave none.

A session must keep these rules:

- **A secret stays off the heap.** `SecretInput.withSegment(workspace, action)` gives the secret's bytes as a
  read-only `MemorySegment` of guarded memory, with a writable workspace beside it, for the length of the call. The
  session builds what it sends in the workspace, and keeps no copy.
- **A secret goes only where it may.** A session types only into a field of the top document. Before it types, it asks
  `SecretInput.mayGoTo(origin)` of the top document's origin. After it typed, it checks that the document, its origin
  and the focused field are still the ones it checked, and fails when one is not.
- **No page typed into is read.** Once a session has typed, it gives the page and the cookies only when the top
  document is another one, since a script of that page may copy what was typed.
- **Nothing is recorded.** A session never logs, or puts in a message, a URL, a selector, a value, a page's content, a
  cookie, or what the browser reports of its traffic and console.
- **One redirect is stopped.** With a `SessionRedirect`, a session asks the browser to show it the requests to that URL
  alone (`SessionRedirect.pattern()`), catches a `GET` of a document that `isIt(url)` matches, and fails every other.
  The URL caught is secret.

What an operator sets for a journey is in [Walking a journey](../user/journeys.md).

### The contract

`FetcherContract` fetches from a `ContractSite` of its own (two origins on this machine and a folder) as dc calls a
fetcher: one fetcher per run, each attempt on a thread of its own, interrupted at the timeout. It holds:

- `open` and `close` once a run: two runs at once each have their own, and opening one sends nothing;
- a body as bytes or a file, never both, and a file only its owner can read, kept until dc deletes it;
- a timeout honoured, and an interrupt answered;
- no redirect followed, and the request's headers only to the request's origin;
- a secret header in no log line, message, detail or document;
- a body over `maxBodyBytes()` refused with a `BodyTooLargeException` that shows no secret;
- what is fetched has what dc and the manifest read;
- a request of its own admitted before it is sent, its answer told and its place given back before the fetch returns;
- a session that types a secret only where it may go, reads no page it typed into, and catches its redirect.

The hook `options(ask, site)` gives the options that make the fetcher answer as each test asks (`Ask.PAGE`, `FILE`,
`SLOW`, `FAIL`, `REDIRECT`, `OWN`), or empty when it cannot. `sendsRequests()` says whether it sends a request to the
URL's origin (a fetcher of files does not), and `makesRequestsOfItsOwn()` whether it makes requests of its own.
`configuration()` gives the keys a run gives it. `sessionOptions(site)` gives a session's options, and
`sessionsTypeNothing()` says why a provider's sessions type nothing. The `browser` fetcher runs the contract against
scripted browsers of its own tests (`ScriptedBrowser`, `ScriptedChromium`):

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

A connector reads one product's API in words of its own: the function of a specification is the connector's, and its
block holds lines of the connector's words. It is a feature of the language, named on the `uses` line. It runs as a
walk: the connector decides what to ask its source next and what to keep, and dc sends every request, writes the
stream and its page topic, and keeps the walk's state. What every connector shares, as an author of a specification
sees it, is in [Collecting with a connector](../user/connectors.md).

The examples below are from the test connector `catalog 1` (`CatalogConnector` and `CatalogWalk` of
data-collector-testutils), which walks a made-up catalog of books. dc's own connector `sharepoint 1` is a whole
connector on the plug-in API and Jackson alone; its words are in [its
reference](../../plugins/connector-sharepoint/docs/sharepoint.md).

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
language. One grammar reads every connector, so a connector brings no code that parses. dc makes the function word
itself, the connector's name followed by the function's id, and the block it opens.

The types of a grammar:

| Type | What it is |
|---|---|
| `Block` | A block of the connector. The first is its function's, named as the connector; every other is `<name>-<block>`. |
| `Word` | A word of a block: its section, whether it is required or repeats, what it excludes, its default, meaning, codes and `since`. |
| `Part` | What follows a word: `Keyword`, `Sign`, `Slot`, `Option`, `Choice`, `Repeat` or `Opens` (a block of the connector, last). |
| `Slot` | A value of a `SlotKind`: `name`, `data-name`, `string`, `number`, `duration`, `value` or `login`, read by its name. |
| `Taken` | A word of dc's the block takes: today only `auth`'s login line (`TakenWord.AUTH`). |
| `Code` | A code of the connector's, `<name>.<words>`, which its check or its walk gives. |

The language holds the words to rules that let one grammar read them by the next token alone
([Connectors](../language/README.md#connectors)). A connector's own words stand in its blocks only, so they may be
words of another feature. Its name is a name of the whole language, and the server refuses a plug-in whose connector
breaks a rule or takes a name the language has.

`catalog 1`'s word `files` takes a choice of `none` or `up to n MB`, with a default and a code of its own check:

```java
Word.of("files", NAME, "content", 2, "Which files' content is stored.",
        choice(List.of(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                slot("most", SlotKind.NUMBER, "most megabytes"), keyword("MB"))))).once()
        .withDefault("up to 250 MB").withCodes(OUT_OF_RANGE),
```

A text's lines reach the connector as the model's `Connector`: its logins (`Connector.logins()`) and its lines, a
tree of `Line`s. A `Line` has its word, its `Field`s by the names of the slots, the options and alternatives written,
and the lines of the block it opens. It reads a field by the slot's name: `name(slot)`, `text(slot)`, `number(slot)`,
`duration(slot)`, `login(slot)`, and `lines(word)` for the lines under it.

A slot that may hold a value of the operator's configuration (a `setting '...'` or a call) is made with `Part.hidden`,
and the connector keeps such a value secret wherever it goes. In any other slot dc refuses a setting or a call
(`connector.hidden-value`). In every slot it refuses a `secret '...'` (`connector.secret`): a connector's credentials
are its login's, which dc applies.

### More than one login

A source may need more than one credential, for example one token for its API and another, of another audience, for
a host of documents. The block's `auth` line names the login of every request. A word of the connector may name
another login, for what the word is for, in a slot of the kind `login` (`SlotKind.LOGIN`). `catalog 1` reads the pages
of its books from another host with a second login:

<!-- fragment -->
```dc
catalog books {
  auth library
  shelves all {
    pages with auth reader at "https://pages.example.com"
  }
}
```

Its word `pages` has the slot, and its walk reads the login by the slot's name and sends the ask with it:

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

dc holds the two logins apart. An ask with the block's login, or with none, goes to the source's origin or one that
login lists with `for`. An ask with another login goes only to an origin that login lists with `for`, never to the
source's (`connector.origin`), and an ask that names a login the block does not name fails the run
(`connector.login`). An ask with a login meets every other rule of that login: its session, a `401` that renews that
login alone, the address guard, the host's limits and the redirects.

A connector with a login slot builds on `auth`, so its texts name `auth` on the `uses` line. The checks a text meets,
with the whole specification, are in [The connector's logins](../user/connectors.md#the-connectors-logins).

### How dc calls it

dc reads each provider once, through `Providers`, when it makes the language: its name, version, title, meaning and
words. When it checks a specification, after its own checks of the connector's values, it calls `check` with the
model's `Connector`. Each `Problem` names one of the `Line`s it was given, by identity (`connector.unknown-line`
otherwise), a slot or none, a code its words declare (`connector.unknown-code` otherwise) and a message that names the
slot, never its value. dc gives each problem at its place in the text. A check that throws, or gives no list, is a
diagnostic at the function (`connector.check-failed`), with the class of the failure alone.

### A connector's run

`walk(connector)` gives the run of a function of the connector, a `Walk`. dc calls it once a run with a `WalkContext`,
and it returns when the pass it walks has ended:

```java
public interface Walk {
    void run(WalkContext context) throws InterruptedException;
}
```

The walk decides what to ask next and what to keep. Everything else is dc's: it sends every request with its login,
the source's headers and signer, the host's limits, the address guard and the redirects, and it writes the stream and
its page topic. The walk never sees a token, a secret, the HTTP client or the content store. It asks dc through the
`WalkContext`:

| Call | What it does |
|---|---|
| `fill(value)` | The text of a value of the block, filled as dc fills its own values. |
| `send(ask)` | Sends an `Ask` and gives the `Answer` at the end of its redirects. |
| `download(ask)` | Sends an `Ask` with the body written to a file, and gives it in parts. |
| `expect(position)` | The next place in the stream, a `StreamSlot`, after every place asked for before it. |
| `commit(changes)` | Commits the batch of places asked for since the last commit, with the parts of the state it changed. |
| `restarted(part, code)` | Tells dc that the source refused a part's state, and the walk lists the part again. |
| `state()` | The pass, whether an earlier run began it, and each part as the last commit left it. |
| `tasks()` | A group of work at once (`WalkTasks`). |
| `maxBodyBytes()` | The most bytes of a body dc stores in one message. |
| `configuration(key)` | A key of the connector's own, `data.collector.connector.<name>.<key>`, and no other. |
| `check()` | Throws when the run was stopped. |

#### Values and asks

`fill(value)` fills only the values of the block the connector was given: a template's names, and a setting or a call
in a hidden slot. dc remembers the text of a setting or a call, and wherever the walk puts it in a URL or header, a
log, a message and the manifest show it masked.

`send(ask)` sends a `GET`, `HEAD` or `POST` with headers of its own, and a body for a `POST`. Its `Answer` has the
status, the headers without the cookies the source sets, a copy of the body, and the `FetchInfo`. With the block's
login, or none, the URL is a path after the source's URL, or an absolute URL at an origin that login may go to. No
header may carry a credential or be one dc sets itself: `Authorization`, `Proxy-Authorization`, `Cookie`, a header the
configuration masks, or `Content-Type`, which `Ask.post` gives with the body (`connector.header`).

dc waits for and sends again a `429`, a `5xx` and no answer, within the host's retry budget, and then fails the run. A
`401` with a login renews that login alone. Every other answer is the walk's.

`download(ask)` writes the body to a temporary file of dc's, at most `data.collector.http.max-stream-bytes`; a larger
body fails the run (`response.too-large`). The `Download` gives its status, headers, `FetchInfo` and size, and the body
in parts of at most `maxBodyBytes()`, each stored at a place of its own. Close it to delete the file.

#### Places in the stream

The walk fills each place `expect` gives (`entry` with a record of an answer, `document` with an answer's body,
`record` with a JSON of its own) and finishes it with `done`, in any order and on any thread. dc publishes the places
in the order they were asked for. A position is at most the store's most bytes (`connector.position`), and a batch
holds at most 10 000 places (`connector.batch`).

A position is written once in a pass, at its first place. A place at a position asked for before in this run stores
nothing, is no entry of the task's limit, and says so with `repeated()`, so the walk fetches nothing for it. A position
that a run before wrote in the pass is not repeated: dc gives the place as it was then and does not write it twice,
and the walk does what it did then, so the places after it come in the same order.

#### Commits and state

A part is a unit of the walk with a small JSON state of its own, such as a shelf with the link of its next page. Its
key is 1 to 200 printable ASCII characters, with no space and no `@` (`connector.part`), made of ids and hashes since
the page topic keeps it. A state is JSON of at most 64 KiB, and the changes of one commit at most 1 MiB
(`connector.state`). dc writes a `walk` record after the batch's entries.

A run that stops goes on from the last commit: the walk is given that commit's state, asks for the batch after it
again, and dc writes no position the stopped run wrote. So a pass writes each position once, however often it is
stopped. The walk makes a position unique across the parts of a pass, adding a part's id where the source gives one
event in more than one part. When the walk returns, dc writes a checkpoint of every part and the end of the pass, and
the next run starts a new pass with the state the walk left. The records are in
[the engine](engine.md#a-connectors-walk).

`restarted(part, code)` takes a code the connector's words declare (`connector.unknown-code`); the next `walk` record
names the part and the code. dc writes no position again that the part wrote in the pass. `catalog 1` restarts a shelf
with `catalog.reset` when its source answers a shelf's link `410`.

#### Work at once and the rules of the thread

`tasks()` runs each piece of work on a virtual thread of dc's, which waits for a place of the run
(`data.collector.worker.threads`) before it starts. The first piece that fails cancels the others, and a stop of the run
cancels every piece. The walk closes each group it makes; dc closes one left open when the walk or its piece ends,
and fails the run (`connector.open-group`).

`expect`, `commit` and `restarted` are called on the thread that runs the walk only (`connector.thread`). A walk that
returns with a place not done fails the run (`connector.open-slot`). A refusal of dc's fails the run with its code, and
the walk lets it pass. A refusal, and the task's limit of entries, stop the walk for good: every call after it throws
it again, and the run ends with it when the walk returns. A walk that cannot go on throws a `WalkFailedException` with
a reason of its own, which dc logs as it is, so the reason names what went wrong and never a value.

### The contracts

`ConnectorGrammarContract` and `ConnectorContract` read, check and run texts with dc, so the connector's tests have
them on their path, with the connector registered as a deployment registers it.

`ConnectorGrammarContract` holds the words. Its hooks: `provider()`; `texts()`, specifications that together use every
word, option, alternative and taken word; `refused()`, a text for each code its check gives; `walkCodes()`, the codes
only its walk gives; `documents()`, the documents of its feature, in the module's `docs` by default;
`earlierDocuments()`, the JSON documents of the earlier minors of its major; and `loggers()`. Its tests:

| Test | Holds |
|---|---|
| `itsGrammarIsAcceptedBesideDcs` | the language includes the connector, of the kind `connector`, built on `api` |
| `itsDocumentsAreWrittenFromItsTables` | its three documents are as its tables write them |
| `theTextsUseEveryWord` | the texts use every word, option, alternative and taken word |
| `eachTextReadsAndPrintsBack` | each text reads, prints in the formatter's layout, and reads back to the same model |
| `eachTextIsChecked` | the check gives no error |
| `everyCodeIsGiven` | each code but its walk's is given by its text, at a line of the connector |
| `conflictsAreRefused` | its words under a name the language has, or a block not named after it, are refused |
| `secretsAndSettingsStayDcs` | a secret gives `connector.secret`, a setting `connector.hidden-value` unless the slot is hidden |
| `noValueInAMessageOrALog` | a random text in every value slot is in no diagnostic, problem or log line |
| `aLoginSlotNamesALoginOfTheSpecification` | a login slot that names a login the text lacks gives `connector.unknown-login` |
| `aMinorOnlyAdds` | every word of an earlier minor is kept, and a new word comes in a later minor |
| `itChangesNoOtherText` | texts of dc's built-in features read the same with the connector and without |

`ConnectorContract` holds the run, on dc's engine through the test kit, against a source the test answers at
`https://source.test` (`SpecificationCase.ORIGIN`). Its hooks:

- `provider()`, and `text()`, a specification with one function of the connector that writes two entries at least;
- `layOut()`, which lays the source out anew, `answer(request)`, the source's answer, and `change()`, a change of the
  source after a pass;
- `answerHeaders(request)`, headers of the answer besides its content type, and `origins()`, other origins the source
  answers at;
- `logins()`, the `oauth` logins of the text, each a `Login` of its secret's name, the secret, and the `OAuthIssuer`
  that takes it, served on an origin of its own;
- `settings()`, the configuration keys the text reads, `incremental()`, `false` for a source that cannot tell what
  changed, and `loggers()`.

`catalog 1` holds the contract with two logins on two issuers (`CatalogConnectorContractTest`). The two tests of a
stopped run first run the text once undisturbed, which must send each request once.

| Test | Holds |
|---|---|
| `aRunStoppedAnywhereAndTheRunAfterWriteEachPositionOnce` | a run stopped at up to 12 places, and the run after it, write each position once |
| `aRunStoppedWhenAskedEndsAndTheRunAfterCompletesTheStream` | a run stopped after its first entry ends, and the next completes the stream |
| `theStreamIsTheSameOnOnePlaceAndOnFour` | the stream on one place of the run is the stream on four |
| `aLaterPassWritesWhatChanged` | after `change()`, the next pass writes what changed, and a pass with no change writes nothing |
| `noValueOfASettingIsInAPositionThePageTopicOrALog` | no value of `settings()` is in a position, the page topic or a log line |
| `noTokenOfALoginIsInTheStreamThePageTopicOrALog` | each login gave a token, and no token or client secret is in the stream, the page topic or a log line |

## A content store

A [content store](../glossary.md#content-store) is where the engine buffers the documents of each
[position](../glossary.md#position) and publishes them to a [topic](../glossary.md#topic). dc has two: `rawdata`,
which writes rawdata-client topics, optionally encrypted, and `discarding`, which behaves as `rawdata` does and drops
the content. A worker built without `data.collector.content.store` uses `discarding`. The server opens one store, of the
provider that key names, for all its tasks. A caller cannot tell two stores apart except as the by-design table of
[Content stores](architecture.md#content-stores) says, and a provider gets no limit or feature of its own.

### The interfaces

`ContentStoreProvider` makes the store:

| Method | What it does |
|---|---|
| `name()` | The name dc chooses the provider by, unique among content stores. |
| `configurationKeys()` | The keys it requires. `open` checks each is there before it calls `initialize`. |
| `initialize(configuration)` | Makes the store from an unmodifiable map of the configuration. |
| `initializeBeside(configuration, purpose)` | Makes a store beside another on the same storage, in the same process, such as the recovery's. |
| `open(name, configuration)` | A static method: the store of the provider of a name. |
| `openBeside(name, purpose, configuration)` | A static method: the store beside, of the provider of a name. |

`initializeBeside` gives apart what two stores may not share: `rawdata` buffers its writes in `local-temp-folder` with
`-` and the purpose after it. By default it is `initialize`.

A store extends `BufferingContentStore`, which does what every store does the same way. It buffers the documents of a
position until it is published, checks topic names (by the store's own `isTopic`) and the limits of a publish
(`ContentStoreLimits`), counts what it is given for the health monitor, reads a topic back, and hands a published
position to the content stream. A provider gives the stream, a `ContentStream` with a producer per topic and a new
consumer on each call, its caller's own, so two readers of a topic never take messages from each other. One that
changes the content on the way overrides `stored(topic, position, contentKey, content)` and its inverse `given(...)`.
The `discarding` store is the whole pattern:

```java
public class DiscardingContentStore extends BufferingContentStore {

    private final DiscardingContentStream contentStream;

    public DiscardingContentStore(ContentStoreLimits limits) {
        super(limits);
        this.contentStream = new DiscardingContentStream(limits);
    }

    // the names its backend takes, which are the rawdata client's: the rule of a topic name is the store's own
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

and its provider reads the limits from the configuration, with the rawdata client's keys and defaults, and requires
nothing:

```java
@Override
public ContentStore initialize(Map<String, String> configuration) {
    return new DiscardingContentStore(limits(RawdataLimits.of(configuration)));
}
```

The `rawdata` store encrypts in `stored` and decrypts in `given` when the configuration names keys, binding each
content to its topic, position and content key:

```java
@Override
protected byte[] stored(String topic, String position, String contentKey, byte[] content) {
    return keys == null ? content : keys.encrypt(topic, position, contentKey, content);
}
```

### How dc calls it

The engine is the one writer of a topic. It calls the store in this order:

1. `lastPosition`, `last` and `read` when a run starts: the last message of the topic and of its page topic, and the
   records it resumes from. A crawl reads its page topic back with `read`, and a recrawl an earlier crawl's topics.
2. `bufferDocument` or `bufferPaginationEntryDocument` for each document of a position.
3. `publish` for the positions of a page, in their order, and `discard` for what it will not publish.
4. `addPaginationDocument(topic, position, recordKey, record, contentKey, content, fetchInfo)` for a page document, at
   once: a record under its key, a page under its own, or both in one message.
5. `discard(topic)` when the worker ends, and `closeTopic` when its topic is done.

`read` with two message ids gives the messages between them, found by their ids (UUIDv7, ordered by
`TimeOrderedIds.ORDER`), not by their positions, which a topic may hold twice. Each read closes the topic's producer
first, so it sees every publish that returned. A document without a request is a record dc writes itself, with the
resource type `record` in its manifest. The rules of each call are in the Javadoc of `ContentStore`.

### Failures

Every provider refuses the same way. A topic name the store does not take (`isTopic`), and a publish that breaks the limits,
throw `IllegalArgumentException`. A missing part throws `NullPointerException`, and every call after `close()` a
`ClosedContentStreamException`. A store whose configuration is wrong throws from `initialize`. A store that encrypts
fails closed: when a `data.collector.content.rawdata.encryption.*` key is set and a key or its secret is missing,
`rawdata` is not created, and content is never written in clear instead.

### The contract

`ContentStoreContract` holds that a caller cannot tell the stores apart, except in what a store says of itself with
the hooks: `keepsContent()` (what is published can be read back), `keepsPositionsAfterClose()` (the last positions
outlive the store) and `encrypts()` (its stored lengths differ from what it was given). Every test makes its own store
with `store(limits)` and closes it. Locking a topic is not part of the contract. `rawdata` runs the contract three
times: on the memory provider, on the filesystem provider, and encrypted.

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
force, and the leases by which several instances of dc divide each host's budget. A store only stores. What the records
mean, how a budget is divided and when a lease expires are the limiter's, the same for every store
([Several servers on one store](../user/limits.md#several-servers-on-one-store)). dc has `memory` (core's default),
`local` (the server's LMDB, its default) and the plug-in `postgres`.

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
| `hosts()`, `count()` | The hosts kept, sorted, and their number, those in a form this dc does not read too. |
| `deleteStale(writtenBefore, now)` | Forgets every host written before a time with no block, hold or units that still count in force (`StoredHost.keptUntil()`). |
| `update(key, change)` | Reads the `Budget` (state and every `Lease`), applies the change, and keeps the result, in one transaction. |
| `read(key)` | Reads the `Budget` as `update` does and changes nothing; `Budget.EMPTY` when nothing is kept. |
| `close()` | Closes the store. |

A store keeps each state as the bytes of `HostStateForm`, a small JSON object whose `version` says how to read the
rest. `HostStateForm.write` and `read` turn a `StoredHost` into a form and back, and `writeLeases`, `readLeases`,
`writeAllotments` and `readAllotments` do the same for leases and their allotments. `written`, `keptUntil` and `stale`
read what a store needs for its bound and its sweep. A form of a version this dc does not read is ignored and logged by
the host's name, never a failure and never stale, since a later dc may read it.

On a shared store dc also keeps the units of a host's budgets under the key `units <host>`. The space in it is one no
host name has. The store keeps it as it keeps a host: `update` changes it, `read` reads it, `hosts()` lists it and
`deleteStale` forgets it. Other keys with a space hold leases alone, such as the lock of a refresh token's renewal: the
store keeps them, and neither counts, lists nor sweeps them.

### How dc calls it

- **The limiter reads** a host's state when it makes the host's gate. It writes it at once on a block (before the
  request that met it fails) and on its clear, at most once a minute otherwise, and when it drops the gate. It never
  calls the store under its registry's lock.
- **A store is bounded** at `data.collector.limits.hosts-kept` hosts (10 000 by default, `HostStateStore.HOSTS_KEPT`).
  A save of a new host past the bound drops the host written longest ago, a form it cannot read first, never one with
  a live lease.
- **On a shared store** the limiter takes a lease when it makes a gate and renews every lease each lease period with
  `update`, on its thread `dc-host-leases`. Requests on other threads call `update` too. `update` is one transaction
  that no other update of the key interleaves with, also one of another instance. The change is a pure function of
  the budget, so a store may call it again when it retries; a change that throws changes nothing.
- **`read` changes nothing.** The server's `GET /limits` reads a host's units with one `read`: never a write, a renewal
  or a lock past the read. A `read` that fails never starts a store's outage; only a call the leases depend on does.
- **A store that fails** throws an unchecked exception. The limiter logs it by the host's name and goes on in memory,
  and no run fails for it. A renewal that fails drops the host to 1 at once until a renewal succeeds. So a shared
  store fails fast: `postgres` refuses every call, a `read` too, for one lease period after it could not reach its
  database.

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
reaches a log or a message. How an operator deploys `postgres` is in [Running dc](../user/operations.md).

### The contract

`HostStateStoreContract` holds that:

- a state is kept, replaced and forgotten, and a form of another version is ignored;
- the bound drops the host written longest ago, and a stale host is forgotten unless its block holds;
- saves from many threads are all kept;
- an update grants and renews one instance's lease and keeps the others', and gives back an expired lease as written;
- a change that throws changes nothing, and concurrent renewals lose nothing, the units they spent included;
- a key of leases alone is no host, and is gone when its leases are given back;
- a host's units key is kept, listed, counted and swept as a host is;
- a read gives what is kept, expired leases too, and changes nothing.

`writeForm(store, host, form)` puts a form in the store as a later dc might have written it. `keepsAfterClose()` says
whether a store made after it is closed reads what it kept, and `sameStorage(store)` gives a second store on the same
storage, as another instance opens it, or `null` for a store of one process. `postgres` runs the contract against the
PostgreSQL that `DC_LIMITS_POSTGRES_HOST` and its neighbours name, and skips without one:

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

An engine observer hears what the engine does, for monitoring: workers and runs, requests and their retries, feeds and
their pages, the fan-out of items, the content store, and the host limiter. dc's Prometheus metrics
(`PrometheusEngineObserver`) and the health of a running worker (`HealthWorkerMonitor`) are observers.

### The interface

`EngineObserver` has a method for each event, and each does nothing by default, so a provider overrides what it needs.
The main ones:

| Methods | When |
|---|---|
| `workerStarted`, `workerFinished` | A worker starts, and finishes with `COMPLETED`, `CANCELED` or `FAILED`. |
| `runStarted`, `runEnded` | A run starts with its settings (`RunEvent`), and ends with its status, time and failure. |
| `requestStarted` | A request is sent. It gives a `RequestObservation`, told `responded` or `failed`, then closed. |
| `requestRetried` and others | The attempts of a request: also `attemptFailed`, `requestCompleted`, `operationFailed`. |
| `feedStarted` and others | A feed and its pages: also `pageStarted`, `pageCompleted`, `pageEntriesCompleted`. |
| `positionsExpected` and others | Positions and items: also `positionsCompleted`, `positionsReleased`, `entryFannedOut`. |
| `addingPage`, `publishing` | Writes of the content store. Each gives an `Observation`, closed when the write ends. |
| `entryBuffered` | Buffers of the content store: also `documentBuffered`. |
| `limitChanged` and others | The host limiter: also `limitWindowEnded`, `hostPaused`, `hostBlocked`, `hostBudgetWaited`, `hostBudgetEnded`, `retryRefused`. |

The events carry no bodies and no request headers. The start of a run carries its settings, with the values of secret
headers masked. The worker, run, function and position events carry the worker's id; the request and content events
do not.

### How dc calls it

dc finds every provider of `EngineObserver`, its own and the plug-ins', once in the process (`EngineObservers`). It
calls them in the order of their class names, then the observers added for a while, such as a worker's health monitor.
An observer that cannot be made is logged with its class and left out. dc calls an observer on the thread that does
the work, so an observer must not block. The items of a run send events on many threads at once, and an observer hears
every worker of the JVM, also one it never heard start.

A `RuntimeException` an observer throws is logged once for that observer and event, with its class only, and never
fails a run or changes its stream (`ThrowingObserverTest`). An `Error` is not caught. An observer has no name and no
version, and is registered as every provider is:

```java
provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.core.metrics.PrometheusEngineObserver;
```

### The contract

`EngineObserverContract` holds that no exception reaches the engine for every event of a run in the engine's order,
whether the run completed, failed, was cancelled or never started. It holds that events it did not expect are heard,
and events from many threads at once. It holds that `requestStarted`, `addingPage` and `publishing` give an
observation, never `null`, and that the observer does not block. The one hook makes the observer for a worker:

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

`ProcessorProvider` registers a processor under a name: `name()` is the name a `process` step gives, and
`processorClass()` the class of the processor. `Processor` has one method, `Map<String, Object>
process(Processor.Input input)`. `Processor.Input` is a record of plain values:

| Part | What it is |
|---|---|
| `url` | The URL the answer came from. |
| `status` | The status, or `-1` for a fetch that has none. |
| `headers` | The headers of the answer by name, in the order they came. |
| `body` | The body, or empty when it was written to a file. Each call gives a new copy, so read it once. |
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

- **Once, when the worker is built,** dc resolves the name of each `process` step (`ProcessorRegistry`): the name of a
  provider, or the qualified name of a class registered with `WorkerBuilder.processor(Class)`
  ([Embedding dc](embedding.md)). A name no provider or class has stops the build (`process.unknown-processor`).
  A name two providers give, or a provider and a registered class of different classes, throws
  `IllegalStateException`, so a second jar cannot replace a processor unnoticed.
- **For each step that runs,** dc makes a new processor with the class's public constructor. So the class is public,
  and its package is exported or open to dc (`io.descoped.dc.core`): the one plug-in class a module exports. The server
  refuses a plug-in that does not do so, as `PluginCheck.assertLoads` does in its own test.
- **On the thread of the step.**

### Failures

`process` returns a map, never `null`, holding every name the step `yields`. A processor that gives `null`, leaves out
a name, or throws, fails the step.

### The contract

`ProcessorContract` holds that the provider has a name that is not blank and the same each time, and a public class
that is not abstract, with a public constructor without parameters. It holds that `process` gives a map, never `null`,
with no `null` name, and leaves its input as it was given. Processors run at once on many threads give what each gives
alone. An input that holds a secret (`input(secret)`) is processed with no log line holding it. That the package is
exported or open to dc is held where the plug-in loads (`PluginCheck.assertLoads`).

## A reader of API documents

A reader of API documents reads an API's own document, such as an OData service's `$metadata` or an OpenAPI
document, into an outline of the resources a person names. dc drafts a specification from the outline for that person
to review, with the image's draft command ([Drafting from an API document](../user/drafts.md)). A reader takes no part
in a run. It says what the document declares, and dc writes the text, with comments where the document is silent.

### The interface

`io.descoped.dc.api.draft.ApiDocumentReader`:

| Method | What it gives |
|---|---|
| `name()` | The name `--reader` gives: a lower-case letter, then lower-case letters, digits and `-`, unique among readers. |
| `title()` | A line that says which format and versions it reads. |
| `reads(head)` | Whether the first bytes of a document (at most 4,096) are of its format. |
| `resources(document)` | The paths of the document's resources, in its own order, as a person names them. |
| `read(document, resources)` | The outline of those resources: an `ApiOutline`. |

dc asks every reader with `reads(head)` and uses the one that says yes. When none or more than one does, the command
names the readers and asks for `--reader`.

The outline is plain records on the JDK alone:

- `ApiOutline`: the title, the format, the service's root, its variables, the resources, the logins and notes;
- `Resource`: its name, path and path parameters, the shape of its items, its `Paging`, page size and `Changes`, the
  query options it leaves unset, what it can expand, its logins and notes;
- `ItemShape`: where the items are, their key and version, and the field a removed one carries;
- the sealed `Paging` (`NextLink`, `Cursor`, `Offset`, `PageNumber`, `LinkHeader`, `NoPaging`), `Changes`
  (`DeltaLink`, `NoChanges`) and `LoginOption` (`ClientCredentials`, `PersonLogin`, `ApiKey`, `HttpAuth`, `MutualTls`).

What the reader found says how with `Found`: `DECLARED` when the document declares it, `BY_NAME` when a name suggests
it, which the draft says in a comment. The records hold names and short sentences, never a text of the document as a
whole. A name, an enum value or a number is at most 80 characters, a path or a URL 1,000, and a sentence of the
reader's own 300. None is blank or holds a line break or a character that does not show, and the records refuse
anything else when they are made.

### How dc calls it

dc reads the file (`ApiDocument`, at most 64 MiB, with the service's root when the person gives it) and calls the
reader on the command's thread, once for the resources or once for the outline. The reader reads the bytes it is given
and nothing else. It fetches no URL the document names and reads no file.

A document it cannot read is refused with an `ApiDocumentException`, whose message says why in the reader's words,
never quotes the document or a parser's message, and has no cause. A reader of XML refuses a DOCTYPE and an external
entity, since the JDK's parser would otherwise read them. A reader of YAML refuses an anchor and an alias, since an
alias makes a small document large. A reader of documents with references follows only those within the document and
refuses the others. A failure of any other kind is reported by its class alone.

### The contract

`ApiDocumentReaderContract` holds that:

- the reader has a name and a title, and knows its own document by its first bytes but not a plain text;
- the same bytes give the same resources and outline;
- an outline holds names, not text: the bounds above, walked through every record;
- what it must refuse (`refused(marker)`: a DOCTYPE, an external entity, a document that is not well-formed, one of
  another version) is refused with no cause and without the marker in the message;
- a resource the document does not have is refused;
- a document that names a URL (`referencing(url)`) is read or refused with no request to it;
- `ApiDocument` refuses a document over 64 MiB, so no reader is given one.

`Drafts.draft` in the same package drafts, prints, reads back and checks a resource as the command does, and
`Drafts.assertGolden` keeps the text and its codes as golden files ([Golden files](testkit.md#golden-files)). So a
reader's tests hold the drafts of its documents. The OData reader `odata` and the OpenAPI reader `openapi` pass the
contract, keep golden drafts of their documents, and each runs a draft on dc's engine against a scripted service.

A library a reader needs and dc does not have is its own. The OpenAPI reader's YAML library (Jackson's YAML module with
SnakeYAML) is required by no other module of dc, so the server brings it onto its module path with the plug-in. A
plug-in of yours keeps such a library in its folder ([The folder of a plug-in](#the-folder-of-a-plug-in)).

A reader has no feature of the language, so it has none of the documents of
[a plug-in's feature](#the-documents-of-a-plug-ins-feature) and no `docs` folder: the site lists every
`plugins/*/docs/*.md` under Extension languages, which a reader is not. A reader of this repository keeps its guide in
[Drafting from an API document](../user/drafts.md).
