# Architecture

This document describes how Data Collector (dc) is built: its modules, how a specification runs, the server, and
the metrics it exports. A specification is written in the [specification language](language/README.md), which
also says what each part of a specification does when it runs. For running the server see [Getting started](getting-started.md), [REST API](rest-api.md) and [Administration](administration.md). For
building, testing and extending dc see the [Developer guide](developer-guide.md).

- [Overview](#overview)
- [Modules](#modules)
- [Execution model](#execution-model)
- [The server](#the-server)
- [Metrics and monitoring](#metrics-and-monitoring)
- [Class diagrams](#class-diagrams)

## Overview

Data Collector is a specification driven HTTP crawler. A specification is a text of functions, requests (`get`,
`post`, `put`, `delete`) and feeds (`feed`: a start, the steps of each page, a next and a stop), and the steps
(`items`, `store`, `call`, `each`, `process`), with queries (jq, XPath, regular expressions, CSS selectors for HTML) and values (texts with `${name}`, settings, calls of functions). A `Worker` runs a specification: it pages
through an API, and publishes each entry as a position on a content stream. A content store connector writes the stream; the
`rawdata` connector writes it to rawdata-client topics. The server runs specifications as tasks over HTTP.

Prerequisites:

- JDK 27. Every class file targets Java 27 (`maven.compiler.release` 27), and CI builds and tests on JDK 27.
  JDK 27's preview features are on (`--enable-preview`), for structured concurrency. A JVM that reads secrets (the
  encryption keys, a certificate bundle) gives the secrets client native access
  (`--enable-native-access=io.descoped.safe`), which keeps them in guarded native memory.
- Docker with Compose v2, to build and run the server image and the setups in [`examples/`](../examples/README.md).
  The image (`data-collector-server/Dockerfile`) is a `jlink` runtime of Eclipse Temurin 27 on distroless Debian 13
  with OpenSSL 3, for amd64 and arm64.

## Modules

dc is one Maven reactor. Every module has the group `io.descoped.dc` and the version of the root POM. Every module
except the test libraries and the samples is a named JPMS module.

| Maven artifact | JPMS module | Role |
|---|---|---|
| `data-collector-project` | n/a | Parent and aggregator. Holds the dependency versions as properties. |
| `data-collector-bom` | n/a | BOM. Manages the SDK's modules, the ones on Maven Central. |
| `data-collector-api` | `io.descoped.dc.api` | The plug-in API ([The SDK](sdk.md)): the service interfaces a plug-in implements and the plain values they take and give, in stable packages: the processors (`Processor`, `ProcessorProvider`), the functions a deployment gives specifications (`io.descoped.dc.api.function`), the request signers (`io.descoped.dc.api.signing`), the fetchers (`io.descoped.dc.api.fetch`, with `FetchInfo`, what a fetch gives the content store), the query languages (`io.descoped.dc.api.query`), the content stores (`io.descoped.dc.api.content`), the stores of host state (`io.descoped.dc.api.limits`), the engine observers, health, ids, and the model of a specification as an author writes it (`model`). The checks on the model and their diagnostics (`plan`) are stable too. No type of another library is in an exported signature. |
| `data-collector-dsl` | `io.descoped.dc.dsl` | The text language of specifications: a lexer and a parser that read a text into a syntax tree (`io.descoped.dc.dsl.syntax`), which keeps the comments and blank lines, and report the mistakes in it as `SyntaxDiagnostic`s, and a formatter that prints a text in one fixed layout (`SpecificationFormatter`), with `Tokens`, which writes a text as a name, a string or a raw literal for a tree built to be printed; the tables of the language, the words of the core and of `api` as data (`io.descoped.dc.dsl.language`), which the parser reads and which write the JSON document of each feature (`FeatureDocument`) and the tables of its Markdown document (`FeatureTables`). It depends on nothing but the JDK. See [Specification language](language/README.md). |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | Reads the text of a specification into the model of `data-collector-api` (`SpecificationReader`): it parses the text with `data-collector-dsl`, turns the syntax tree into the records of `io.descoped.dc.api.model`, reports what the model cannot hold as `Diagnostic`s with `model.` codes and their places in the text, and gives a `SourceMap` from the model's functions, steps and fields to the text; and prints a model as text (`SpecificationPrinter`): it builds the syntax tree, formats it, and reports what the text cannot say as `Diagnostic`s with `print.` codes. The server reads the body of a task with the reader. See [The language in Java](developer-guide.md#reading-a-text-into-the-model) and [Printing a model](developer-guide.md#printing-a-model). |
| `data-collector-core` | `io.descoped.dc.core` | The embedding API ([Embedding dc](sdk.md#embedding-dc)): `Worker`, the check of a specification (`SpecificationCheck`) and the dry run of a page (`io.descoped.dc.core.executor`), and the client certificate bundle a caller gives (`io.descoped.dc.core.certificate`, with `SecretManagerSSLResource`); the other packages are for the server alone or not exported. Behind them: the compile of the model (`io.descoped.dc.core.compile`, not exported), the engine, which runs the model (`io.descoped.dc.core.engine`, not exported), the query languages `jq`, `xpath` and `regex` and the lookup of every language by its name (`io.descoped.dc.core.query`, not exported), the document parsers, the values of a specification and the functions deployments give (`io.descoped.dc.core.value`, not exported), the HTTP client and its `java.net.http` implementation (`io.descoped.dc.core.http`), the masking of secrets in what is logged and the client certificates of a directory (`io.descoped.dc.core.security`), the Maskinporten JWT grant, worker health, the engine observers and their Prometheus metrics. |
| `data-collector-connector-content-stream-discarding` | `io.descoped.dc.content.discarding` | Content store provider `discarding`: behaves as `rawdata` does and drops the content. The default of a `Worker` built without a connector setting (tests and samples); the server image does not contain it. |
| `data-collector-connector-content-stream-rawdata` | `io.descoped.dc.content.rawdata` | Content store provider `rawdata`: writes content to rawdata-client topics, optionally encrypted. |
| `data-collector-query-css` | `io.descoped.dc.query.css` | Query language provider `css`: CSS selectors for HTML, with jsoup. It exports nothing; the server image ships it. See [css 1](language/css.md). |
| `data-collector-fetcher-browser` | `io.descoped.dc.fetcher.browser` | Fetcher provider `browser` (`browser 1`): a page rendered by Lightpanda, a headless browser in containers of its own, over the Chrome DevTools Protocol with the JDK's WebSocket. It exports nothing; the server image ships it. See [The browser fetcher](#the-browser-fetcher). |
| `data-collector-server-base` | `io.descoped.dc.application` | The Undertow application: discovery of components, services and controllers, authentication, routing, CORS, health, Prometheus metrics. |
| `data-collector-server` | `io.descoped.dc.server` | The server: tasks, the check and the dry run of specifications, the features of the language (`/language`), integrity check (LMDB), recovery of topics, raw data dump. The `main` class is `io.descoped.dc.server.Server`. |
| `data-collector-testutils` | none (class path) | JUnit harness: embedded test server with mock data, test client, configuration profiles, the check of the language's documents against their JSON Schema (`JsonSchemaCheck`), and the contracts of the plug-ins (`io.descoped.dc.test.contract`: `FetcherContract`, `QueryLanguageContract`, `FunctionProviderContract`, `SignerProviderContract`, `EngineObserverContract`, `ContentStoreContract`, `HostStateStoreContract`; see [The SDK](sdk.md#the-contracts-of-the-plug-ins)). |
| `data-collector-testkit` | none (class path) | The test kit ([The SDK](sdk.md#the-test-kit)): a case that runs the text of a specification against a scripted or recorded source, tries a page, and reads what the run did, with the check of the guarantees of the stream. Core's own tests compile its sources. |
| `data-collector-simulators` | none (class path) | The closed sources the examples read (Maskinporten, FREG, Sirius, Toll, Altinn, MOVEit), and HelseID's shape of the scripted issuer, for dc's own tests. Not published. |
| `data-collector-samples` | none | Example specifications run as tests. Not published. |

### Module dependencies

Solid arrows are `requires` in `module-info.java` (and compile dependencies in the POM). Dashed arrows are Maven
`test` scope dependencies, and the server's `runtime` dependencies on the providers `css` and `browser`, which dc
finds with `ServiceLoader` (`uses` of `QueryLanguage` and `FetcherProvider` in the API) and no module requires.
`data-collector-testutils`, `data-collector-testkit`, `data-collector-simulators` and `data-collector-samples` are not
JPMS modules; their arrows are Maven dependencies.

```mermaid
flowchart BT
    api["data-collector-api<br/>io.descoped.dc.api"]
    dsl["data-collector-dsl<br/>io.descoped.dc.dsl"]
    dslmodel["data-collector-dsl-model<br/>io.descoped.dc.dsl.model"]
    core["data-collector-core<br/>io.descoped.dc.core"]
    discarding["data-collector-connector-content-stream-discarding<br/>io.descoped.dc.content.discarding"]
    rawdata["data-collector-connector-content-stream-rawdata<br/>io.descoped.dc.content.rawdata"]
    css["data-collector-query-css<br/>io.descoped.dc.query.css"]
    browser["data-collector-fetcher-browser<br/>io.descoped.dc.fetcher.browser"]
    base["data-collector-server-base<br/>io.descoped.dc.application"]
    server["data-collector-server<br/>io.descoped.dc.server"]
    testutils["data-collector-testutils<br/>(class path)"]
    simulators["data-collector-simulators<br/>(not published)"]
    testkit["data-collector-testkit<br/>(class path)"]
    samples["data-collector-samples<br/>(not published)"]

    dslmodel -->|requires transitive| api
    dslmodel -->|requires| dsl
    core -->|requires transitive| api
    discarding -->|requires transitive| api
    rawdata -->|requires transitive| api
    css -->|requires| api
    browser -->|requires| api
    base -->|requires transitive| api
    server -->|requires transitive| core
    server -->|requires transitive| base
    server -->|requires| rawdata
    server -->|requires| dslmodel
    testutils --> base
    simulators --> testutils
    testkit --> core
    testkit --> dslmodel
    testkit --> testutils
    testkit -.->|runtime| rawdata
    samples --> server
    core -.->|test| testutils
    core -.->|test| simulators
    core -.->|test| discarding
    core -.->|test| rawdata
    core -.->|test| dslmodel
    core -.->|test| css
    server -.->|runtime| css
    server -.->|runtime| browser
    server -.->|test| testutils
    samples -.->|test| testutils
    samples -.->|test| testkit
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
| `io.descoped.dc.api` | none | |
| `io.descoped.dc.dsl` | none | |
| `io.descoped.dc.dsl.model` | none | |
| `io.descoped.dc.core` | `io.descoped.service.provider.api`, `io.descoped.safe`, `io.descoped.secrets.api` | secrets `safe-configuration` |
| `io.descoped.dc.content.discarding` | none | |
| `io.descoped.dc.content.rawdata` | `io.descoped.service.provider.api`, `io.descoped.rawdata.api` (transitive), `io.descoped.encryption.util`, `io.descoped.safe` (transitive), `io.descoped.secrets.api` | |
| `io.descoped.dc.query.css` | none (`io.descoped.dc.api` and jsoup's `org.jsoup`) | |
| `io.descoped.dc.fetcher.browser` | none (`io.descoped.dc.api`, Jackson, SLF4J and `java.net.http`) | |
| `io.descoped.dc.application` | `io.descoped.dynamic.config` (transitive) | |
| `io.descoped.dc.server` | `io.descoped.dynamic.config` (transitive), `io.descoped.rawdata.api`, `io.descoped.secrets.api` | rawdata `filesystem`, `gcs`, `s3`, `postgres`; secrets `safe-configuration`, `mounted`, `google-secret-manager`, `aws-secrets-manager` |

The providers are never `requires`d. They are found with `ServiceLoader`, through the `uses` their API modules declare.

dc finds every provider of its own plug-in API in one place, `io.descoped.dc.api.internal.Providers` (exported to core
and the server alone): its own, in the boot layer and on the class path, and those of the plug-ins an operator put in
`data.collector.plugins.dir`. The API module declares `uses` for each of the eight services. The server
(`io.descoped.dc.server.plugins.Plugins`, before anything looks a provider up; `CheckSpecifications` the same way)
loads each folder of that directory into a module layer of its own above dc's, with one class loader whose parent is
the platform's, so a module dc has is dc's, two plug-ins can bring two versions of a library, and dc's class path is
not seen. It makes and checks every provider of every plug-in, with core's own rules for the features of the language
(`LanguageFeatures.check`), before it installs any: a start has all of them or fails, naming the folder. See
[Installing a plug-in](sdk.md#installing-a-plug-in).

`SdkBoundaryTest` (`data-collector-samples/enhetsregisteret-worker`, built last, with every module of the reactor on
its class path) holds the boundary between the SDK and the plug-ins from the built modules' descriptors, classes and
resources: a plug-in requires no module of dc but `io.descoped.dc.api`; the plug-in API, the language and core
require no plug-in, name no plug-in's module or package, and hold no name of a closed source of the samples. See
[The SDK](sdk.md#what-is-the-sdks-and-what-is-a-plug-in).

### Using the BOM

`data-collector-bom` manages the modules a release puts on Maven Central: `data-collector-api`, `data-collector-dsl`,
`data-collector-dsl-model`, `data-collector-core`, `data-collector-connector-content-stream-rawdata`,
`data-collector-server-base`, `data-collector-testutils` and `data-collector-testkit` ([The SDK: the
artifacts](sdk.md#the-artifacts)). It does not manage third-party versions, nor the modules that are in the image only. See [Using dc as a library](developer-guide.md#using-dc-as-a-library).


## Execution model

### The model of a specification

A specification is a text of the [specification language](language/README.md). `SpecificationReader`
(`data-collector-dsl-model`) reads it into the model of `io.descoped.dc.api.model`: the specification with its topic,
parameters, source (`Source`: a URL, headers and a certificate), logins (`Login`: a `RequestLogin`, its
`LoginRequest`s and its headers, or an `OAuthLogin`, its issuer, client and grant), its functions (`Request`, and `Feed` with its `Start`, `Next` and `Stop`, each with the names of its
parameters) and the steps (`Items` with one split and one key, `Store`, `Call`, `Each`,
`ProcessStep`), as records in
sealed families that depend on nothing but the JDK. The start function is the first function of the text. A model is
immutable data: no run writes to it, so one model can be run any number of times, also by several workers at once.
`SpecificationDump` prints a model as its canonical text, one line per record and per field.

The engine runs the model as it is: a specification takes one path, from the text to the model, through the check
of the model and the worker to the engine. Core does not depend on the text modules: its entries are
`SpecificationCheck.of(model)` and `Worker.newBuilder().specification(model)`.

```mermaid
flowchart LR
    T[text] -->|SpecificationReader| M[model]
    M -->|SpecificationCheck.of| C{errors?}
    C -->|yes| D[diagnostics, no worker]
    C -->|no| W["Worker: compiled texts and queries, processors, client, topic, store"]
    W -->|Worker.run| E[ModelEngine]
```

### The check of a specification

`SpecificationCheck.of(model)` (`io.descoped.dc.core.executor`) is the check of a specification: the compile of the
model, `CompiledModel.compile(model)` (`io.descoped.dc.core.compile`, not exported). `SpecificationCheck.of(model,
parameters)` checks it for a worker that is given those values of its parameters, as a task gives them. It builds no worker,
opens no topic, makes no HTTP client and resolves no processor or certificate bundle, so it can be run on any model, as
often as wanted; it gives the diagnostics (`diagnostics()`) and whether one is an error (`hasErrors()`). The compile
has five steps, and a step runs only when the one before it found no error, so such an error hides what a later step would
find; the warnings of an earlier step come first:

1. **The conformance of the specification** (`ModelFeatures`, codes `spec.*` of `SpecCodes`, data-collector-dsl): each
   feature the model's `uses` names is one dc has (`spec.unknown-feature`, whose message names the features dc has),
   in a version dc reads (`spec.unknown-version`), the core is not named (`spec.core-named`), and `api` is named,
   `crawl` when the model has a crawl and `auth` when it has a login or a function that names one
   (`spec.not-in-uses`). The features dc has are `LanguageFeatures` (`io.descoped.dc.core.language`): the core and
   `api` of the tables of data-collector-dsl, each query language, each provider of functions, each provider of
   signers and each fetcher (`FetcherProviders`, beside `http`, which is part of `api`). The field is
   `uses[feature]`, or `uses`, which the server places at the `uses` line. See
   [Specification language](language/README.md).
2. **The checks on the model** (`ModelChecks.check`, data-collector-api, `io.descoped.dc.api.plan`, codes `check.*` of
   `ModelCheckCodes`): whether the records of the model fit together, as far as its structure decides it (the start
   function and the target of each call are functions of the specification, no cycle of calls, a request's `auth`, or
   a login request's, names a login of it, no logins that use each other in a ring (`auth.cycle`), an `oauth` login's
   issuer written whole is an issuer and none of its claims is one dc sets (`auth.*`, `AuthCodes`), at most one `items` in a function and none inside `items` or `each`, a `next`
   directly in its function, a `store` inside `items` on every call path, `json-items` and `xml-items` only as the
   split of `items` directly in a request, each call gives the parameters of its function and nothing else, the start
   function takes none, no name is two values, `key` and the settings of a task are no parameter's name, a URL
   written with `/` first, or a request with a signer of its own, has a source, a request whose URL its text says goes
   to an origin its login or its own signer is for (`check.not-for-host`, `HostBinding`), and a login's `for` written
   whole is an origin (`check.not-an-origin`)). A function nothing reaches and header names that differ only in case
   are warnings. See [Specification language](language/api.md#checks-on-the-model). Beside them, the checks of a
   crawl (`CrawlChecks`, codes `crawl.*` of `CrawlCodes`): a crawl is the only function, reads no secret, setting or
   call, its `within` and `except` lines are prefixes of URLs, and its URL, sitemaps and `robots allow` lines are in its
   scope, by the canonical form of a URL (`io.descoped.dc.core.crawl.CanonicalUrl`, rule 1) and `Scope`; see
   [crawl](language/crawl.md#checks-on-the-model). And the checks of a journey (`JourneyChecks`, codes `journey.*` of
   `JourneyCodes`): a journey is the start, the selector of each step in the browser is one query of `css`, and no
   value but the secret of a `type` reads a secret, a setting or a call; see
   [journey](language/journey.md#checks-on-the-model).
3. **The limits of dc** (`ModelLimits`, codes of `LimitCodes`, which start with `lower.`): what the engine cannot run
   although the records fit together. A query of a language the `uses` does not name (`spec.not-in-uses`, the one code of
   this step that is not a `lower.` code); a query of a language that reads the document (jq, XPath, CSS) with an
   input (`lower.input-not-taken`); a query of a language that reads its input (a regular expression) without one
   (`lower.input-missing`); bindings on a language that takes none (regex, CSS: `lower.bindings-not-taken`); a body on a `get` or a `delete`
   (`lower.body-not-sent`); a retry on a request that is not a `get` (`lower.retry-not-taken`); a part of a multipart
   body that names a charset the
   JDK does not have (`lower.unknown-charset`); a time between the tries of a retry that is not a whole number, that
   an `int` holds, of one time unit (`lower.out-of-range`). Every function and every
   login is looked at, reached from the start function or not; a request of a login has the limits of a request
   function.
4. **The values and queries a run evaluates** (`ModelTexts`, codes `function.*`, `signer.*`, `fetch.*`, `query.*` and
   `spec.not-in-uses`): each call of a function in a value is looked up among the functions the deployment gives
   (`FunctionProviders`), of a provider the `uses` names, with as many arguments as the function takes; each
   `signed by` among the signers the deployment gives (`SignerProviders`), of a provider the `uses` names, with the
   arguments the signer takes, each once and none else; each `fetch with` among the fetchers the deployment gives
   (`FetcherProviders`), named by the `uses`, with the options the fetcher takes, of their types, and what its own
   check finds, and with no login or signer on the request (the fetcher of a journey offers browser sessions,
   `journey.no-sessions`); and each query
   is compiled into the table a run reads, `CompiledQueries` (`io.descoped.dc.core.query`), by its language
   ([Query languages](#query-languages)). The functions looked at are those the start function reaches, each once,
   then the logins they use, then the topic, the source's URL, headers and signer, and the parameters' defaults. A value is
   not compiled: it is a text with names and calls in it, a whole number, a boolean, a setting or a call.

5. **The names a run reads** (`ModelVariables`, codes of `VariableCodes`): the values a task gives, each a parameter
   of the specification (`variable.unknown-parameter`) read as the type of its default (`variable.parameter-type`);
   the topic, the source and each parameter's default, against the parameters (a default against those written before
   it); then each function the start function reaches, once, on its own: every name of a value (in a string or as an
   argument of a call), every binding and every name alone in a query, and the `start`, `next` and `stop` of a feed,
   against what the function sees (the specification's parameters and its own, a feed's paging value, an item's `key`
   and `var` lines, nothing of its caller) (`variable.unset`); a feed's URL must read its paging value
   (`variable.paging-unread`). A setting is never a finding, and nothing after a `process` step in its function is.
   Each login a reached request uses is checked once, in its own scope: the specification's parameters and the
   `next` values of its requests before; its `for` lines against the parameters. The names the arguments of a signer
   read are checked as the request it signs sees them, the source's signer against the parameters, and the names the
   options of a fetcher read as the request it fetches sees them. See [Specification language](language/api.md#a-variable-that-is-not-set).

A crawl's values that a parameter fills are checked when its run starts (`CrawlPlan`), with the same words, in a run
and in a dry run. A journey's are checked when its run starts too (`JourneyRun`): each URL its browser opens or waits
for has an origin the operator allows (`journey.origin-not-allowed`), and the topic of a journey that gives a login
its session is encrypted (`journey.not-encrypted`); see [A journey's run](#a-journeys-run).

| Code | When |
|---|---|
| `spec.not-in-uses` | a value a run fills in, or the topic, the source or a parameter's default, calls a provider the `uses` does not name, or one of another kind (`jq is a query language, not a provider of functions`); or a query names a language the `uses` does not name, or a provider of functions (found with the limits of dc, step 3, the field `language`); the message names the version dc has to write on the line |
| `function.unknown` | a value a run fills in, or the topic, the source or a parameter's default, calls a function its provider does not give; the message names the call and the functions the provider has |
| `function.arguments` | a call gives another number of arguments than its function takes, as its provider says |
| `signer.unknown` | a `signed by` names a signer its provider does not give; the message names the signers the provider has |
| `signer.arguments` | a `signed by` lacks an argument its signer takes, or gives one it does not take, as its provider says |
| `fetch.unknown` | a `fetch with` names `http`, which is never named, or a name of the `uses` line that is no fetcher dc has; the message names the fetchers dc has |
| `fetch.options` | a `fetch with` lacks an option its fetcher requires, gives one it does not take, writes a value of another type than the option's, or its fetcher's own check finds a problem with the options the text writes; one diagnostic with every problem, named by option, never by value |
| `fetch.credentials` | a request through another fetcher than `http` names a login or a signer, goes to the origin of a source with a signer, or has a secret header of its own: a fetcher may make requests of its own, which dc cannot sign, and no secret goes to it |
| `query.syntax` | a query its language does not compile: a jq query, an XPath expression, a regular expression or a CSS selector; the field is `text`, the range the character the language names (none when it does not say, as XPath and jsoup do not), and the message names the language and shows the query's text and the language's problem |
| `query.not-a-split` | the split of an `items` or an `each` step gives one value, not a list (a query whose compiled query does not split, `CompiledQuery.splits()`: a regular expression, a CSS query that gives an attribute; `body`; a name alone; a whole number or a boolean); the address is the step's, the field `split` |
| `query.template` | the text of a query that reads the document (jq, XPath, CSS) holds a `${`: a query's text is not a template, and a value reaches a jq or XPath query through a binding; the range is the `${...}`, and the text is not compiled |
| `query.binding-name` | a binding of a query has a name the query cannot read as `$name` (a letter or an underscore, then letters, digits and underscores); the field is `bindings` |
| `query.binding-out-of-scope` | the split of an `each`, or a query under it, which is evaluated without the step's names, has bindings; the field is `bindings` |
| `variable.unset` | a name is read where it is not seen, also by a feed's `start`, `next` or `stop`, the topic, the source or a parameter's default; the address is that of what reads it (none for the specification's lines), and the field that of the text or the binding (`bindings`) |
| `variable.paging-unread` | the URL of a feed does not read its paging value, the name its `start` sets: every page would ask for the same URL; the address is the feed's, the field `url` |
| `variable.unknown-parameter` | a value is given for a name the specification has no parameter of; the field is `parameters` |
| `variable.parameter-type` | a value given for a parameter does not read as the type of its default (a whole number, `true` or `false`); the field is `parameters[name]`, and the message names the type, never the value |

A `Diagnostic` has a severity (`ERROR`, `WARNING`), a code, an address (`StepAddress`, or none for the whole
specification), the field, an offset range in the field's text, a message, and an origin (file, line, column) that a
front end fills. Every address is in the model's terms: a function's id, the index path of a step through the steps
of its function and of the `items` and `each` steps it is in (`list#0.1`), then the parts down to what is wrong
(`list#0:split`), and for a finding that depends on the call path, the calls on it (`list#1/document#0`). The source
map of the text finds each address, so the server places each diagnostic at its text: a wrong URL at the URL, a wrong
key of a store at the key. A message names ids, kinds and fields, never a text of the specification, except the text
of a query that does not compile. A parameter value given to the worker is a value the caller gave, which is never
filled in, and no part of it is shown.

The compile is a pure function of the model: it looks at each record a bounded number of times, also for a model whose
functions call each other very often, and loads nothing by name. `WorkerBuilder.build()` runs the same check; when it
finds an error, `build()` throws `PlanException`, which carries the diagnostics and lists them in its message, one per
line. So a specification the check accepts is never refused by `build()` for a diagnostic. The server runs the check
alone for `POST /specifications/validate`, and answers a specification `PUT /tasks` refuses with its diagnostics (see
[REST API](rest-api.md#put-tasks)).

### Worker

`io.descoped.dc.core.executor.Worker` runs one specification. `Worker.newBuilder()` returns a `WorkerBuilder`, which
takes the model with `specification(model)`; `build()` prepares the run:

1. Registers the `ConfigurationMap` (`io.descoped.dc.core.util`) and the `CommittedPositions` in the worker's services.
2. Runs the check of the specification ([above](#the-check-of-a-specification)), and refuses a model it finds an
   error in with a `PlanException`. With `printConfiguration()`, it logs the canonical text of the model, with the
   values of secret names masked (`MaskedModel`), when the check finds no error. It registers the compiled
   queries.
3. Resolves the processors: for each `process` step the start function reaches, the name it gives is looked up among
   the `ProcessorProvider`s (found with `ServiceLoader`) and the classes registered with `WorkerBuilder.processor(Class)`
   (each under its qualified name), into a `ProcessorRegistry`. A name that is neither fails `build()` with an
   `UnresolvedNameException` (code `process.unknown-processor`); a name is never turned into a class by loading it.
   The engine is given a function from a name to a new processor of the registry, made with the worker's services
   (`ObjectCreator`), and calls the processor's one method on plain values, `process(Processor.Input)`.
4. Creates the HTTP `Client` through `Client.newClientBuilder()`, with the configured HTTP version, connect timeout
   and, when a certificate bundle is selected, its `SSLContext`; the client follows no redirect (dc follows each hop,
   `RequestSender`). It makes the `AddressGuard` of the configuration (`data.collector.http.allowed-addresses`, the
   host mapping, and a resolver, the system's but in core's own tests), which also refuses what the builder's
   `DestinationCheck` does, when it was given one. A bundle name that is not among the
   bundles loaded fails `build()` with an `UnresolvedNameException` (code `security.unknown-bundle`). The client is
   wrapped in an `ObservedClient`. See [The HTTP client](developer-guide.md#the-http-client).
5. Reads the specification's parameters, once, in the written order: a value given with
   `WorkerBuilder.parameter(name, text)` is read as the type of the parameter's default and wins, never filled in; a
   default that cannot be had fails `build()` with a `ParameterException` (an `IllegalArgumentException`) that names
   the parameter. Then
   resolves the topic: the one given to `WorkerBuilder.topic(String)`, else the specification's, filled with the
   parameters. It is the topic of
   everything the run does: the producers it opens, the page mark and the committed positions it reads, and what it
   publishes.
6. Uses the `ContentStore` given to `WorkerBuilder.contentStore(ContentStore)`. Without one, it logs a warning and
   creates one with `ContentStoreInitializer.open(name, configuration)`, using the provider named by
   `content.stream.connector` (default `discarding`). A store made this way belongs to that worker: each `build()`
   makes its own, and the worker closes it when the run ends. The store is wrapped in an `ObservedContentStore`.
7. Gives the engine its setup (`ModelEngine.Setup`): the model, the topic, the store, the client, the configuration,
   the compiled tables, the certificates, the parameters' values and the headers given to the worker, the entry limit, the
   committed positions and the processors. `ModelEngineRun` holds it, and what the event of the run's start tells.

`Worker.services()`, which is package-private and read by core's tests, gives the worker's services: the configuration, the content store, the HTTP client, the
certificate factory when certificates are scanned, the processors, the compiled texts and queries and the committed
positions.

`Worker.run()` runs on the calling thread and returns nothing; `Worker.runAsync()` runs it on a thread of its own
(`dc-worker-<worker id>`), never on the JVM's common pool, and gives a `CompletableFuture<Void>`. The worker does
everything around the run itself, in this order:

1. Calls each `WorkerObserver.start(WorkerObservable)`.
2. Tells the engine observers that the run starts (`runStarted`), with its settings.
3. Opens the producer of the topic, and of the page topic (`<topic>-pages`) when the start function reaches a feed,
   and reads what earlier runs of the topic committed: the last page mark and the last position.
4. Runs the engine (`ModelEngine.run()`): it runs the start function, with the parameters' values `build()` gave it.
   It returns when nothing of the run runs any more.
5. Sets the `WorkerStatus`: `COMPLETED`, `CANCELED` when a `TerminationException` ended the run, or `FAILED`, and
   tells the engine observers (`runEnded`). On `FAILED` the health monitor takes a thread dump and keeps the stack
   trace.
6. Closes the client, so that its connections do not outlive the run; a request a server never answered is aborted.
7. Discards what the run buffered and did not publish. Then, unless `keepContentStoreOpenOnWorkerCompletion(true)`
   was set, closes the topic and the page topic on the content store, and closes the content store if the worker made
   it. A store given to the builder is never closed by the worker.
8. Calls each `WorkerObserver.finish(WorkerObservable, WorkerStatus)`, in reverse order.

`Worker.terminate()` stops the run; a stop before the run starts stops it at once. A failure is rethrown by `run()`,
a checked exception wrapped in a `WorkerException`.

### The engine

`io.descoped.dc.core.engine.ModelEngine` (not exported) runs the model directly. It stands on plain values: the
model, the compiled queries, the values of the run (`Values`: its settings and the functions of the providers), the
HTTP client, the content store. It shares with nothing but the worker the values (`io.descoped.dc.core.value`), the
queries (`io.descoped.dc.core.query`), the
document parsers and file bodies (`io.descoped.dc.core.document`), the HTTP client (`io.descoped.dc.core.http`), the
certificates and the committed positions.

Everything that runs at once runs in a structured task scope (`java.util.concurrent.StructuredTaskScope`, a preview
API of JDK 27), on virtual threads. `TaskGroup` is the one class that names the scope: the tasks one owner thread
forks, each on a virtual thread of its own; only the thread that opened a group forks into it and joins it, and
closing the group cancels what still runs and waits until every task has ended, so nothing of a group outlives it.
The run is a group: the start function runs in it, and every page and item runs on a virtual thread of a group under
it. A stop or a failure cancels everything the run started, every wait of the run ends then, and when
`ModelEngine.run()` returns, nothing of the run still runs. The run starts no platform thread of its own.

The cancel reaches the run's threads one after the other, each by its interrupt, so for a moment after a stop a
thread can still go on. What must not happen after a stop does not wait for the interrupt: every thread of the run
asks `RunControl.check()` before each step and before each write to the stream, so once `stop()` has returned no step
starts and nothing more is written; a write that had begun ends. Whichever comes first, the stop or the end of the
run's work, decides how the run ends: a stopped run ends as `CANCELED`, whichever of its threads was first to end on
the stop. A stop while a feed runs is a `CompletionException` around the `TerminationException`, as a feed gives every
failure of its pages.

**Places.** The most items a run works on at once is `data.collector.worker.threads` (default: the processors plus
two), counted by `Places`. An item takes a place before it starts and gives it back when it is done; whatever the item
calls, to any depth, runs under its place, so a holder of a place never waits for another one, and a run cannot lock
itself up, also with one place. A page takes no place: a page read ahead can be asked for beside the items of the page
before it. Places are taken in the order they are asked for.

**The host limiter.** One place decides how hard dc presses a host: `io.descoped.dc.core.limits` (not exported).
Every attempt of every request, to any host, from any page, item, login (a signer's grant request is a login's
request) or retry, through any fetcher, takes a place at the `Gate` of its host before it is sent and gives it back
when its answer is in or it is given up; a dry run takes none. The host is the budget key: its name in lower case
(scheme and port do not make another host). A run sees the limiter as its `RunLimits`: it joins the gate of a host the
first time it reaches it, with what its text says of that host (`HostRules`: the caps, the start and the signals of
the source's `limits` block for the host of the source's URL, or of a `limits for` block for the host of its origin,
which `ModelEngine.rules` fills in when the run starts), and leaves every gate when it ends, so its caps go with it;
a host the run never sends to joins no gate, so what the text says of it limits nothing. The gates
are held by `HostLimiters`, the registry: the server's tasks share the JVM's (`HostLimiters.shared()`, with
`WorkerBuilder.shareHostLimits()`), so the caps of the tasks on a host combine and a block of the host holds for
every task until its cool-down ends; a worker built alone has a registry of its own. The caps are those of the runs
registered now, recomputed when one joins or leaves: the lowest `at most n at once` a run declares, never more than
the places of the runs together, and the longest spacing; what a run declared never binds a later run. A host no run
uses and no attempt is at is dropped after `data.collector.limits.idle` (10 minutes); where its controller starts is
the run's that reaches the host first, and holds only when the gate is made. `HostLimiters` also gives one host's state,
clears a block in force as its cool-down would (`DELETE /limits/<host>`, logged at INFO), and previews the limits a run
would meet on a host (the caps combined with the runs registered, the start when it has no gate, the signals), which a
dry run shows.

**What the host limiter keeps.** What it learned of a host and a block outlive the gate, the run and a restart of the
server in a `HostStateStore` (`io.descoped.dc.api.limits`, with `StoredHost`, the state kept, and `HostStateForm`, the
versioned form every store keeps it in). The state is the limit, `ssthresh`, the ceiling a block left, the latency
baseline, a block in force (until, why in dc's words, its count), the host's blocks so far, when the host last
blocked dc and when it was written; the key is the host name (with an egress, `host@egress`), and nothing of a request
or a run is kept (no URL, header or body, no count in flight, window, waiter or pause). Beside it a store keeps the
budget's leases (`Lease`, `Budget`; `HostStateForm.writeLeases` for a store that keeps them as one value). The form is
JSON with a `version` (1); a field that is not known is ignored, so a later dc may add one without a new version, and
a version this dc does not read is ignored and logged by the host's name (once per host in the process, so a listing
does not log it again), never a failure. A store is bounded (`data.collector.limits.hosts-kept`,
the host written longest ago dropped first) and safe for threads; its contract is `HostStateStoreContract`
(data-collector-testutils), which every store passes (`memory`, `local`, `postgres`), leases included. `HostLimiters` keeps its store: `MemoryHostStateStore` by default
(a worker built alone, tests, samples), the server's `LmdbHostStateStore` (`local`) once `HostStateComponent` gives it
when the application is made (`HostLimits.useStore`; released when the server stops, after every gate's state is
written and the gates no task uses are dropped). No call of the store is made under the registry's lock, so a slow
store holds no run on another host: the registry reads a host's state before it takes the lock, and drops what it read
when another run made the gate meanwhile; a state handed to be written (a dropped gate's, a cleared block's) is held
by the registry until it is written, so a gate made meanwhile starts from it and not from the store; the gates found
idle are written, and the store swept, after the lock is released. The gate starts where it was (`Controller.restored`: the
limit within the caps and the ceiling, slow start while it is under `ssthresh`, the baseline, a block in force until
its time, and the count of its blocks, so the next block after a restart counts on), and a text's `start with` counts
only when nothing is kept. Each answer's pass, when it closes, writes
through `HostLimiters.answered`: at once on a block (so before the request that met it fails, which happens after its
pass is closed), else at most once a minute when the state changed; also on a clear and when a gate is dropped. The
gate hands a snapshot under its lock (`Gate.toKeep`) and the registry writes it outside it, one write of a gate at a
time in the order taken (`Gate.writing`), never on the way of an attempt's start. What is read is fresh: a block past
its time is dropped (the count of blocks stays); the ceiling rises again `data.collector.limits.forget` (7 days) after
the last block, when read and in memory (`Controller` forgets it as time passes). The registry's forget time is the
server's, given with its store and read by the one parser of the key (`LimitSettings.forget`); a run's settings never
replace it; a host not written for twice that long with no block in force
is forgotten, when read and by a sweep of the store at most once an hour. A store that fails is logged at WARN by the
host's name and the kind of failure, and counted (`host-state-store` in the health); the limiter goes on in memory.
The health counts the store's hosts without reading them (`HostStateStore.count`). The LMDB store is one environment in
`_host-limits` under the directory of the indexes (no topic can have that name, and the recovery and the integrity
check list only the directories named as topics, `SequenceDbHelper.topicDirectories`), one database `host-limits`; every read and write runs on one platform thread of its own (an LMDB transaction is tied to
its thread, and a virtual thread may change carriers), each save, delete and sweep one committed transaction; a
directory is opened once in a process, and a second server on it gets it with the first's settings. It is opened when
the server starts, and one that cannot be opened fails the
start.

**Several instances share a host's budget** (the leased shares of Google's Doorman). With a store that says it is
`shared()` (the provider `postgres`, module `data-collector-limits-postgres`, chosen by `data.collector.limits.store`
and found as a `HostStateStoreInitializer` with `ServiceLoader`), each host has one budget per egress, keyed
`host@egress` (`Sharing`: `data.collector.limits.egress` and `data.collector.limits.lease`), and each registry of host
limiters, an instance with an id of its own (a UUIDv7), holds a lease on a share of it. The store gives one atomic
step, `HostStateStore.update(key, change)`: it reads the budget (the host's state and every lease), applies a pure
change, and writes what it gives, in one transaction (the LMDB store in one write transaction, the memory store under
its lock, `postgres` with the budget's row locked, `SELECT ... FOR UPDATE`); a change may be applied again after a
conflict. What a lease means is core's alone, in `Leases` (not exported), a pure function of the budget, the
instance's report and the time, tested without threads (`LeasesTest`):

- the budget is the ceiling in force (the lowest a block left, until `data.collector.limits.forget`) and the strictest
  `at most n at once` of the live leases, in parts of one request at once; with neither but a spacing (the longest of
  the live leases), a thousand parts of the rate; with neither, nothing is divided and each lease holds the whole;
- each renewal divides the parts max-min fairly by demand (an instance that waited for a place its share held back
  wants all; one that did not wants what it used in its last lease, so an idle one gives its part away), the parts
  left over first to those that had least, so a budget smaller than the instances goes round in turns;
- a renewal grants the renewer only what is free: the shares of the live leases never add up to more than the
  budget, and a lease holds the places its instance has in flight when that is more than its part, until it reports
  them answered (the gate starts nothing new while a renewal is on its way). A part given up is the others' at their
  next renewal;
- a lease expires `3 x` the lease after its renewal; a renewal drops the expired ones, and the release of a lease
  (a host dropped from memory, the store released when the server stops) removes it;
- the host's state is merged: what the renewer learned (its limit, `ssthresh`, baseline) is written, the ceiling is
  the lowest seen, a new block is the later one with the higher count, and a block in the budget holds until it is
  cleared or ends; `DELETE /limits/<host>` clears it in the budget (`Leases.cleared`), or fails.

The registry's renewer (one platform daemon thread, `dc-host-leases`) renews every gate's lease when it is due: each
lease period, every second while an attempt waits for a part its share holds back, and at once on a block. A gate
begins a renewal under its lock (`Gate.beginRenewal`: its report, and no start past those in flight until the renewal
is applied), the registry runs the store's step outside every lock, and the gate
applies the share (a cap, as the runs' caps are), adopts a block it does not hold (`Controller.onBlockedElsewhere`,
which pauses the host as a block met here would, telling no run's events), and drops a block it wrote that the budget
no longer holds (cleared on another instance). A gate is made from the budget's state with its first lease, taken
before the registry's lock. A lease given back reads the gate (`Gate.snapshot`) and changes nothing of it. When the
registry leaves a shared store for one that is not (`useStore`, `releaseStore`), every gate takes the whole budget at
once, and the leases are given back after the lock, best effort (one that cannot be given back expires). When the store cannot be reached, each host falls to the safe share
(`Share.fallback`: one at once, the spacing of the runs times the instances last seen) until a renewal succeeds; the
first failure of an outage is logged at WARN with the kind of failure only, its end at INFO, and the health shows
`reachable` and the hosts in `fallback`. A shared store fails fast in an outage (`postgres` refuses every call at
once for a lease period after it could not reach the database), so a join or a block's write is not held by a
timeout. A lease's end is written on the renewer's wall clock and read on the others': the instances need clocks in
step (NTP), the difference well under a lease period. The three-instance test (`SharedHostsTest`: three registries on one shared
memory store, against the capacity model) holds the budget across the instances, a stopped instance's share handed on,
a killed one's lost by expiry, a block taken within one lease, and the safe share during an outage and back. A store
that is not shared (`local`, `memory`) never leases: the instance holds the whole budget, as before.

The gate is the one concurrent part. An attempt asks for a place and a start time and gets both, or waits: only the
first in line may start (fair, in the order the attempts came), when fewer than the limit are in flight, its start
time has come (the last start plus the spacing in force) and no pause or block holds. It applies each `Decision` of
the controller at once: a lower limit gives no new place until the count in flight is below it (a place held is never
taken back); a pause stops every start until its time; a new spacing moves the next start. One lock per gate, held
only to update the counts and the decision; every wait releases it, is on the request's own virtual thread, and ends
on its interrupt, so a stop ends it at once and the attempt holds nothing. A place is held for one attempt's send and
answer only, never across a login (a login's requests take places of their own), a back-off, a pause or a wait for
another place, so a run with one place at once and a login renewed on a `401` cannot lock itself up. An item holds its
item place while its request waits at a gate; a page takes none, so pages read ahead and items wait at a gate alike.
The answer of each attempt is told to the controller as its `Outcome`, decided in one place (`Outcomes`): 2xx, 3xx,
404, 410 and a fetch without a status that succeeded are `OK`; 429 and 503 with a `Retry-After` `BUSY_TOLD`, without
it `BUSY`, and 500, 502, 504, a timeout or a failed connection `BUSY`; 401 and 403 `REFUSED` (a `401` that renews the
request's login is the login's expiry, `OTHER`); a `cf-mitigated` header, or a 2xx HTML page (by its `Content-Type` or
its first bytes, never its URL) to a request whose `Accept` takes only JSON or XML (one the text writes, never one dc
added), `BLOCKED`; anything else `OTHER`.
The text of the run adds its own signals for the host (`Signals`, which `RunLimits.signals` gives the request): a
`blocked when status` is `BLOCKED`, a `busy when status` is `BUSY_TOLD` or `BUSY` as a 429 is, and a 2xx answer under
the `blocked when body under` size `BLOCKED` (but a 204 or a 205, and never the answer of a login's request, which
`Signals.ofALogin` reads with the statuses alone); each run's signals read its own answers, while what they cause is
the host's. A dry run is given the rules as the engine filled them in (`Rehearsal.Outcome.hostRules`), and fills
nothing in again to show them. A status the request's `accept` takes is still its kind. A host whose first run says `start with n at once`
starts at n in slow start and learns up to the caps (`Controller.startingWith`); one whose first run declares
`at most n at once` starts at n and recovers to n (`Controller.declared`); one that says neither starts at the run's
places (`data.collector.worker.threads`, `Controller.startingAt`), and cuts on the first bad signal; each grows back
within the caps. A `BUSY_TOLD` pauses the host until its `Retry-After`; the request's next try waits for that at the
gate, and a `BUSY` without one backs off (full jitter) before it. A `Retry-After` longer than
`data.collector.http.retry-after.max` fails its request and still pauses the host for that maximum, since the host
asked for a wait. A failed attempt is tried again only when the host's retry budget allows. A `BLOCKED` answer fails
its request, and while a block holds every attempt to that host fails at once with a `HostBlockedException` that
names the host and why (`data.collector.limits.wait-for-block` makes it wait out the cool-down instead); the run ends
`FAILED`, and other hosts are not held. Every block lifts after its cool-down. The gate counts, for each run
registered, the blocks of the host that started while it was: the run that meets
`data.collector.limits.blocks-per-run` (2) of them has ended its work on the host, and each of its later attempts
there fails at once, saying the block holds for the rest of the run, while other runs, and runs that start later,
probe the host after the cool-down. What a gate decides is told as engine events (`limitChanged`, `hostPaused`,
`hostBlocked`, `retryRefused`) through the run whose answer made it, and logged by the host's name: a block and a
pause at INFO, a change of the limit at DEBUG; a change of the limit that the caps of the runs make is only logged,
never told, so `dc_host_limit_cut` counts the cuts an answer made. Each window of the controller that ends by its
answers or its time is told too (`limitWindowEnded`, a `LimitWindow`: the limit in it and after it, its answers, the
most in flight, its p50 and p90 latency, the baseline it was judged against, as `NORMAL`, `HOLD` or `CUT`, and the
spacing the limiter decided when it ended), and not logged: the controller keeps the windows it ended until the gate
takes them, which changes no decision. The gate takes them only on a path with a run to tell: an attempt, its answer,
a run that joins or leaves; a window that a renewal of a lease ended waits in the controller (the last 16 are kept)
and is told with the next, so a window may be told later than it ended, never twice. A run counts the places it
holds; every one is given back by the time it ends (the tests assert it after every case).

**The host limiter's controller.** `Controller` holds the decisions of the limiter for one host. It is a pure state
machine with no threads, no clock and no I/O of its own: the gate calls it under its lock, and it is told each
answer (`Sample`: when it was sent and its first byte came, its `Outcome`, a `Retry-After`, the attempts in flight and
the generation when it was sent) and that time passed, with the time as a value, and answers with a `Decision`: the
attempts at once (L), the spacing between two starts, a pause and a block, always within the `Caps` (what the text
declares, a `crawl-delay`, a ceiling remembered for the host). It starts from 1 in slow start (`probing`), from the
text's `start with n at once` in slow start (`startingWith`), at the declared `at most n at once` (`declared`), or at
a number (`startingAt`); its ceiling comes only from blocks, and
the caps bound it. L doubles per clean
window of answers, then grows by 1, only while at least L/2 were in flight; a window cuts L at most once, by its
strongest answer (`BUSY` x 0.7, `BUSY_TOLD` x 0.5 and a pause until its `Retry-After`, a window slower than twice the
baseline latency x 0.9; a window at most 10 ms over the baseline is the noise of dc's machine, never slow), and an
answer to an attempt sent before the last cut never cuts again. A challenge, or three refusals in a window from a host
that answered before, is a block: no start for the cool-down, then 1 at once under a ceiling of half the L at the
block, which rises again only `forget` after the block (`Defaults.Blocks`); every block lifts after its cool-down (how
many end a run's work is the gate's count, per run). Starts are spaced by the median latency over L (or
the caps' spacing, the longer), with 10 % jitter either way from a seeded random. The baseline is the lowest median of
the last 5 minutes, measured again with at most 2 in flight when it was not refreshed for a minute; the retry budget
is a tenth of the host's answers in 2 minutes plus 3, or plus the places of the runs registered on the host together
when they are more (`onRetryAllowance`, which the gate gives as runs join and leave), so the first attempts at once of
every run on the host may each be retried. Every constant is in `Defaults`, with its source. A block is cleared before
its cool-down only by an operator (`onClear`): the host is then as after the cool-down. Clearing tells the runs
nothing: it is logged at INFO, no engine event is told, and no run's count of the blocks it met changes, so a run
whose work on the host its blocks ended stays ended.

The parts of the engine, each in a class of its own:

| Class | Does |
|---|---|
| `ModelEngine` | the run: the start function, in the run's group, with the parameters' values; the parameters' values and the topic, which `build()` and a dry run call; the names a specification makes secret, in the run and in each function (`Secrets`) |
| `Functions` | runs the functions and their steps: a request function fetches its response and runs its steps on it; `store`, `call`, `each` and `process` ([Specification language](language/api.md#steps)); with the task's `debug`, each response it fetches is logged |
| `RequestSender`, `RequestBodies`, `Acceptance`, `GrantSigner` | one request: its headers (the source's, filled from the parameters, then the login's, then its own, then those dc adds when none of them sets one: `User-Agent` and `Accept-Language` from `HeaderDefaults`, `Accept` from what reads the answer, `AcceptDefaults`, `Accept-Encoding` to `http`), the body of each answer decoded and held to its most as it arrives (`DecodingBodyHandler`: `MemoryBodyHandler`, `FileBodyHandler`; `ResponseRefusedException`), its kind (`DocumentKind`), its URL (after the source's URL when it starts with `/` once filled) and body, its attempts, `accept`, `retry while` and the timeout; the fetch of each attempt, through `http`, the client, or through the fetcher of a provider that the request names (`fetch with`), on a virtual thread of its own, given the request's own headers only, cancelled at the timeout (the file of a later answer deleted), opened once a run by `RunFetchers` (a failed open fails every later request through it at once) and closed when the run ends, a fetch without a status passing `accept` and `retry while`, and what it gave recorded as a `FetchInfo`; a body made once before the first attempt (a request dc makes for an `oauth` login is made anew for each, `sendForOAuth`); the names of the secrets its URL, headers, body, fetcher options and signer arguments read (`Values.fill` tells each before it reads it, through a name that holds a `SecretText` and through a call too), with those of its login's session, checked against the origins the operator binds each to (`CredentialStore.requireBound`, `data.collector.credentials.<name>.origins`) before it is sent, and every `secret` of the model bound to some origin at the start of the run (`requireSecretsBound`, `SecretPlaces`); the key a signer's argument of the type `key` names bound so too, at the start of the run (`requireKeyBound`) and to the origin of each request before it is signed (`requireSigns`); a `401` to a request with a login renews the login and sends it again once; a `429` or `503` it does not take waits for the host's pause (its `Retry-After`), or backs off, before the next attempt; each attempt through the limiter of its host (`RunLimits`), its answer told to it, a retry only within the host's retry budget, and a block page failing the request; a redirect followed by dc, never the client, one hop at a time (`data.collector.http.redirects.max`): each hop an exchange of its own at the gate of its own host, checked first by the `AddressGuard` (a host the text does not write, filled in from a value or reached by a redirect, on every address dc must not reach, the first hop included; one it writes, `Origins.named`, for a metadata service only), carrying only what may go to its origin (what it leaves out logged by name), with the same fetcher for a fetcher of a provider, and refused from `https` to `http`, in a loop, past the most, or when a body, a URL or a fetcher's options would carry a secret where it may not go ([Redirects](language/api.md#redirects)); the manifest's `final-url` and `redirects` when one was followed |
| `Logins`, `GrantSigner` | the logins of a run ([auth 1](language/auth.md)): each runs before the first request that uses it. A login by requests sends its requests through `RequestSender`, each with the session of the login it names (`auth` in a login's request), which runs first; an `oauth` login has its credential checked against the operator's binding (`CredentialStore`, `data.collector.credentials.<name>.issuers`) at the start of the run, before anything is sent, and the secrets its token request reads (its client id, scope, resources and claims) against the token endpoint's origin before each attempt; it reads its issuer's metadata once (RFC 8414, else OpenID Connect discovery on a `404` or `410`; the metadata's issuer must be the text's exactly, its endpoints `https`), and posts its token request to the metadata's token endpoint (its mTLS alias for `client tls`, through a client of the login's own that offers the bundle): a JWT bearer grant, or the client credentials grant with a client assertion (`private_key_jwt`), HTTP Basic or mutual TLS, `GrantSigner` signing with nimbus-jose-jwt over a `SigningKey` (`SigningKeys`: a bundle's key or a key in the secrets provider), the algorithm the key's first that the issuer takes, never `none` or an HMAC; dc's own requests of an `oauth` login (`RequestSender.sendForOAuth`) are tried at most 3 times, again only after a `429`, a `5xx` other than `501` or a failure without an answer, with the back-off or `Retry-After` and within the host's retry budget, each grant and client assertion signed anew, and a login whose attempts are spent stays failed for the run; a redirect fails the login, and an error answer fails it with its status and code, its description logged with what the request sent masked; its session is `Authorization: Bearer <access_token>`. Where its credentials go: the token request goes only to the token endpoint the issuer's own metadata names, which may be at another origin, and an assertion's `aud` binds it to the issuer; the session goes to the source's origin and those the login lists with `for`, never to the token endpoint unless it is listed. A session holds the headers it gave and when they expire, and is renewed before the next request when less is left than a tenth of its time or 30 seconds, whichever is less. One lock for each login: a request that finds no session, or one that expired, takes it and runs the login unless another request ran it while it waited; a renewal on a `401` runs it only when the session is still the one the refused request was sent with (by its generation), so the requests refused at once wait for one login. A login that fails is kept as the failure of every later request that needs it. Its `next` values stay in it, and the names of its headers are added to the run's `Masking`. In a dry run it runs nothing and gives each header as `****` |
| `FeedLoop`, `Page`, `Stops` | one run of a feed: its start, or the page mark it resumes from; its pages, each on a thread of its own, read ahead and completed in order on the thread that runs the feed; its `next` and its `stop when` ([Feeds](language/api.md#feeds)) |
| `ItemFanOut`, `Places`, `EntryLimit` | the `items` step: it counts the items, gives each its slot in the stream in order, and starts each on a thread of its own once it has a place; the entry limit |
| `StreamWriter`, `Slot` | the one writer of the stream ([The content stream](#the-content-stream)) |
| `QueryRunner`, `Processes` | queries (and the whole number a `next` adds) and `process` steps, on plain values; a value is filled in by `Values` (`io.descoped.dc.core.value`) |
| `RunControl`, `TaskGroup` | the stop, and the scopes of the run |
| `EngineEvents` | what the engine tells about a run, as plain values |
| `Rehearsal` | the dry run of one page: what the engine records of it |

**The body of an answer** goes through a body handler of `io.descoped.dc.core.document`, which the client tells the
answer's headers and waits for: `DecodingBodyHandler` decodes `gzip` or `deflate` with Methanol's decoders, given 8 KiB
at a time so a bomb stays small in memory, counts the decoded bytes, and on a body over its most, or another coding,
cancels the subscription and fails the answer before the source has sent the rest. `DocumentKind` decides the kind
from the content type, or else the first bytes (the names in a ZIP's directory, with nothing decompressed);
`QueryRunner` refuses a query of a binary one, and the kind goes to the content store in `FetchInfo`
([The body of an answer](language/api.md#the-body-of-an-answer)).

The `json-items` and `xml-items` splits read a body from a temporary file (`TempFileBodyHandler`) with the token
parsers of `io.descoped.dc.core.document` (`JsonTokenParser`, `XmlTokenParser`), so the items are never all in
memory; the file is read twice, once to count the items and once to start them, and is deleted when the steps of its
function have ended, however they end, and when its request fails.

**The dry run.** `DryRun` (`io.descoped.dc.core.executor`) tries one request function, or one page of a feed,
against a saved response,
with nothing sent and nothing stored ([Specification language](language/api.md#a-dry-run-of-one-page)). It
runs the engine's own steps, through `ModelEngine.rehearse(function)`, which builds the parts of a run as `run()`
does and runs the one function under a `Page` that no feed reads; a feed runs one page, from the paging value given
or its start's value.
The client and the store of the setup are the dry run's: a client that answers the function's request with the saved
response and sends nothing else, and a store that keeps what the items buffer by position and stores nothing. The
engine has one seam for it, used by the dry run only: `Functions` holds a `Rehearsal`, `null` in a run, and with one,
a `call` is told to it with the request its function would send first (`RequestSender.request`, the method a run
sends through) instead of running the function, and no response is logged. With a `Rehearsal`, `Logins` runs no
login: a request that uses one is made with each of its headers as `****`, and the dry run names the login in the
request it tells (`SentRequest.auth`). With a `Rehearsal`, `RequestSender` tells it the URL of each request it makes as
the dry run shows it: filled in, with each name that is secret, each setting and each call written as `****`, the
source's URL too; the dry run shows that URL, never the one sent. The positions of the page's items
reach the `Rehearsal` as they reach a feed, through `Page.Listener.expected`, which is given the positions where it
was given their count. A run sees none of it.

**Values and queries.** A value is never run as code: `Values` (`io.descoped.dc.core.value`) holds the rules of a
value in one place. A template is filled in from its parts (`Template.parts()`: text, names and calls), a literal
gives its `Long` or `Boolean`, a setting the configuration key `spec.<name>` (no other key can be read), and a call
what its function gives. The functions are those of the `FunctionProvider`s (api, `io.descoped.dc.api.function`),
loaded once with the `ServiceLoader` (`FunctionProviders`) and found by the provider's name and their own: dc loads no
class by a name of a specification and calls nothing by reflection. A value filled into a text dc uses fails with an
`EvaluationException` when a name, a setting or a call in it gives `null`, so a `null` never becomes the text `null`,
and a function that throws fails the step with the class of what it threw, never its message. The compile of the
model fills `CompiledQueries`: each query compiled once by its language (`CompiledQuery`, immutable and safe for
threads), keyed by the text and its language. The engine finds every query it evaluates in the table; one the table
does not hold is compiled when it is asked for and counted (`CompiledQueries.misses()`), and the golden runs and every
run of the engine tests assert that the count stays 0. A value of the run reaches a jq or an
XPath query through its bindings: `QueryBindings` gives the query each bound name's value (`QueryBinding`), and
fails when the run has not set it; a name alone in a query (`Reference`) is the value of that name; the language holds the value typed (jackson-jq's `Scope.setValue`, an
`XPathVariableResolver`). How each part of a specification is evaluated is in
[Specification language](language/core.md#values).

### Query languages

A query language is a provider of `io.descoped.dc.api.query.QueryLanguage`, found by its name: the name a
specification writes before the query's text (`jq '.id'`). `QueryLanguages` (`io.descoped.dc.core.query`) loads the
providers once (dc's own and the plug-ins'), and looks a name up among them only, so a specification
never names a class. A name two providers give, a name the text cannot write as a name, a word of the core or of
`api` (`body`, `json-items` and `xml-items`, the terms of a query, among them; `LanguageWords`), a word kept for later,
`core`, `api`, or the name of a provider of functions, refuse every check, with an error that names it. A language is
a feature of the language, which a specification names on its `uses` line with its version
([Specification language](language/README.md)). Core provides `jq`, `xpath` and
`regex` (`JqLanguage`, `XPathLanguage`, `RegexLanguage`, with `provides` in its `module-info.java` and in
`META-INF/services`); `data-collector-query-css` provides `css`.

A language has the roles the engine needs, and no more:

| Role | Method | jq | xpath | regex | css |
|---|---|---|---|---|---|
| its name, and how a message names a query | `name()`, `title()` | `jq query` | `XPath query` | `regular expression` | `CSS query` |
| its version as a feature, what a query reads and what it gives | `version()`, `meaning()`, `gives()` | 1 | 1 | 1 | 1 |
| what it reads | `readsInput()` | the document | the document | the text of the query before it | the document |
| whether it takes bindings | `takesBindings()` | yes | yes | no | no |
| whether a query of it can be a split | `splits()` | yes | yes | no | yes |
| compile a text, or say what is wrong and where | `compile(text)`, `QuerySyntaxException` | a `JsonQuery` | checked; compiled at each evaluation | a `Pattern` | jsoup's `Evaluator` and the attribute of `::attr(name)` |
| split a document into items, in order, and say whether it does | `CompiledQuery.split`, `CompiledQuery.splits()` | each result, a JSON node | each node, a document of its own | splits nothing | each element, a copy of its own; a query that gives an attribute splits nothing |
| give one value, with its type | `CompiledQuery.value` | `Long`, `BigDecimal`, `String`, `Boolean` or `null` | text | text or `null` | text or `null` |
| its own items, which it reads as they are | `isItem(document)` | a JSON node | an XML document | a text | an element |
| read a document from bytes | `parse(bytes)` | a JSON object | XML without namespaces or DOCTYPE | the text, UTF-8 | HTML, as a browser parses it |
| write an item as the bytes stored | `serialize(item)`, `contentType()` | JSON | XML | UTF-8 text | the element's HTML |

The engine (`QueryRunner`) evaluates a query by its language: a language that reads its input gets the text of the
query before it; any other reads the document at hand, the item as it is when it is one of its own, and else the
document's bytes. So `|` passes the text of one language to the next, and an item split by one language reaches the
queries of another as the bytes the first wrote for it. An item keeps its bytes from the language that split it, and
they are what `store` stores for it; the manifest's content type stays the response's, as before. A query that fails
on a document, and bytes that are not a document of the language, fail with a `QueryException` (an attribute query of
`css` asked to split, with an `UnsupportedOperationException`, as the API says). A provider's
failure never shows the document: a message names the query, its text or the size of the document only, and a parser's
failure by its class and its line and column (`Error parsing 39 bytes, application/json: JsonParseException at line 1,
column 35`); the parser's own message, which may show a token of the document, is never in it, and the parser's
exception is never its cause (`ParseFailure`). Every
language passes `QueryLanguageContract` ([The SDK](sdk.md#the-contracts-of-the-plug-ins)). The check
asks the language whether a query may have an input or bindings (`lower.input-not-taken`, `lower.input-missing`,
`lower.bindings-not-taken`), refuses a `${` in the text of a language that reads the document (`query.template`),
checks the names of bindings, and compiles the text, which reports a wrong one as `query.syntax`; a provider whose
compile fails with any other exception is a `query.syntax` error too, whose message names the exception's class and
not its message, which could hold anything. It refuses the split of `items` or `each` that gives one value
(`query.not-a-split`), so no split fails in a run for that. Adding a language
is one class and one service line: see [Developer guide](developer-guide.md#adding-a-query-language).

**Events.** The engine tells what happens through its own small interface, `EngineEvents`, in plain values only: a
function is named by its kind and its id as the model has them (`Get page`, `Feed loop`; the kind of a request
function is its method, and the request of a feed's page is `Get` with the feed's id). The worker gives it `EngineObserverEvents` (`io.descoped.dc.core.executor`), which tells the
engine observers, with the worker's id: a feed started with its read-ahead (`feedStarted`), a page started, its steps done and it
complete, the positions expected and released, an item started (`entryFannedOut`, with the kind `Items` and the id of
its function), an attempt failed, a request tried again and done, and a `get` failed. The worker
tells the run's start and end itself, and the HTTP client and the content store tell what they do by themselves
(`ObservedClient`, `ObservedContentStore`). An event never carries a secret: a URL is masked (`Masking.url`) before it
leaves the engine, and the observers are told its location only. See [Metrics and monitoring](#metrics-and-monitoring).

### Odd behaviours the engine keeps

The engine does these on purpose for now, each held by a test, where a later decision may change them:

- A position twice, in a page or across pages, is published twice (`EngineEdgePinsTest`,
  `StorePinsTest.thatAPositionAgainOnALaterPageIsPublishedAgain`).
- A form body's filled values are not URL-encoded (`RequestBodyPinsTest`).
- The entry limit counts one for each `items` step after the first, so a limit writes fewer entries than it says
  (`StopPinsTest`, `DurableStreamTest`, `IterationLimitPinsTest`).
- A `store` under a call, or in an `each`, stores its function's response without state (`StorePinsTest`).
- Every request under a `get` with `retry while` follows its rule, whatever its method (`EngineShapePinsTest`).
- The wait between attempts also follows the last failed attempt
  (`RequestStatusPinsTest.thatTheEngineWaits150MillisecondsAfterEachFailedAttemptTheLastToo`).
- jq needs an object at the top of a document; an XPath value that finds nothing fails (`ErrorPinsTest`).
- A filled URL that is not a URI fails at once, without attempts
  (`ErrorPinsTest.thatAnInvalidUrlFailsAtOnceWithoutARequest`).
- `json-items` and `xml-items` in a request that is not a `get` fail with `NoSuchElementException` (no test).
- The manifest's correlation id is an empty list (the golden runs).
- A multipart body drops the charset a part names (a text part is sent in UTF-8), and a file part has no
  `Content-Type` (`RequestPinsTest.thatAMultipartBodyFillsItsPartsAndDropsTheirCharset`,
  `EngineNodeKindPinsTest.thatAFormBodyAndAMultipartBodyAreFilledIn`).
- Only a `get` that fails is told as a failed step (`operationFailed`, `dc_client_request_failure`); a `post`, `put`
  or `delete` is not (`EngineObserverMetricsTest.thatAFailedPostPutOrDeleteIsNotCountedAsAFailedStep`).
- A `get` is told as failed when its request fails or a step on its own thread fails, so a `get` whose call fails is
  told as well as the `get` it called; the failure of one of its items is not its own (`EngineEventsPinTest`,
  `EngineObserverMetricsTest.thatAFailedGetIsCounted`, the request only).
- A failure or a stop inside a feed is wrapped in one `CompletionException` (`ItemsFanOutTest`,
  `StopPinsTest.thatAStopOfAStreamedItemIsCanceled`, `StopPinsTest.thatAStopOfAFeedCalledFromAFunctionIsCanceled`).
- An item stream waits for its items at each thousand, and a split by a query at each
  `data.collector.parallel.queueBuffer.threshold` when it is set (`ConcurrencyPinsTest.thatJsonItemsWaitsForEachThousandItems`,
  `ItemsFanOutTest.thatBufferedFanOutWaitsAtEachThreshold`).
- A crawl's resume counts an entry it fetches again but does not write by the new fetch, so a topic can hold more failed
  records in a row than `failures-in-a-row` when entries that failed before the stop answer on the resume
  (`GeneratedCasesTest`, the made-up crawls).

### The content stream

A content store holds content per topic and position until the position is published. `StreamWriter` is the one
writer of a run's stream: nothing else of the engine calls a method of the content store that writes.

1. `items` gives each item a `Slot`, in the order its page gives the items, and pages in the order they come.
2. A `store` buffers content at the item's position at once: directly in `items` the item itself
   (`bufferPaginationEntryDocument`), with the state of its `with` block in its metadata; in a function called from
   the item, or in an `each`, the function's response (`bufferDocument`). The item is done when its steps are.
3. A slot is released when it and every slot before it are done, so the stream is in the source's order whatever
   order the items finish in; the slots released together are published in one publish. A slot that stored nothing is
   no message and holds nothing back. The entries of a page that a feed read ahead wait behind a gate until the page
   before it is complete ([Durable stream](#durable-stream)).
4. `ContentStore.publish(topic, positions...)` turns each position's buffers into one message on the topic.

### Durable stream

A stream is durable, and a position committed in the store is never written again (#71, #72):

- **A page is kept when it is complete.** A feed completes its pages in order, each when every item of it is done;
  its items, and those of every page before it, are then published. Only then does `StreamWriter` write the page's
  document to `<topic>-pages`, under its page mark (`PageMark`: the feed's id, a hash of the values its request reads
  besides its paging value, the page's paging value and the next one, as a JSON object). The hash leaves out every
  value under a secret name (`FeedLoop.values`), and a mark longer than a position of the store fails the feed there
  (`FeedLoop.requireMarkFits`). A page in flight, a failed
  page, a page with no items and a page the entry limit cut are not kept, so the page topic's last position is always
  the mark of the last complete page. The page's body is held in memory until then, for every page that is read
  ahead.
- **A page's mark comes before the entries of the page after it.** A page that is read ahead has a gate in the
  stream before its entries (`StreamWriter.gate`), which the feed opens once the page before it is complete: after its
  mark is kept, or once it is known not to be kept (no items, cut by the entry limit, kept by an earlier run). So no
  entry of a page is published before the mark of the page before it, and a stop or a crash leaves the topic's last
  position at most in the page after the last page mark, where a resumed run looks for it. Only the page boundary
  waits, the entries of a page held until the page before it is complete: inside a page, entries are published as
  they are done, and the pages after it are still read ahead.
- **A feed resumes from its page mark.** When the worker starts, `CommittedPositions` reads the page topic's last
  position and the topic's last position. A feed whose id and values are the mark's starts from the mark's next
  paging value, or from the page itself when the feed ended there; any other feed starts from its `start`. The
  specification has no say in it. A page at the last complete page's mark is not written again (the page topic keeps
  the document as first written). Its entries are not written again up to and including
  the last committed entry when that entry is in the page, so entries a grown last page gained are written; when it is
  not, all of them are skipped. In the first page that holds the last committed entry, the entries up to and including
  it, in the page's order, are not written. Positions are compared by equality and page order only, never sorted. A
  skipped entry still runs its steps and holds its slot; only the writer leaves it out and `discard`s its content.
- **A refused publish ends the run's publishing** (#78). Once a release fails (the store refused the publish), the
  writer releases nothing more and every later item that is done fails. So the topic ends before the refused
  positions, never with a gap, and a run that resumes after its last position writes them. The rawdata connector
  publishes what one publish holds in as many calls as rawdata-client's publish limit needs, in order, so a gap cannot
  open between those calls either.
- **An ended worker's unpublished content is discarded.** When a run ends, whatever its status, the engine has ended
  everything it started, and the worker calls `ContentStore.discard(topic)` before its observers' `finish`, so a later
  run never publishes content of an earlier one.

With one writer per topic this holds however a feed resumes: from the next page, or on the last page when the feed
ended there.

**A crawl** keeps the same guarantees with commit records in place of page marks (`CrawlLoop`,
[A run](language/crawl.md#a-run)). Its frontier F is cut into batches of 16 by a rule of F's size alone
(`Frontier.cut`: a whole batch, or the rest of F once the batch before it is committed), so a run and a resumed run
cut the same batches whatever the timing. The slots of a batch are behind a gate that the commit of the batch before
it opens, and a batch commits when every entry of it is released: its record goes to `<topic>-pages` (content key
`commit`, under a `CrawlMark`: the crawl's id, its fingerprint and the commit's number), and then the next gate
opens. So the topic's last position is at most one batch past the last commit record. A resumed crawl reads the page
topic back from its first record (`ContentStore.read`) and replays F (`CrawlReplay`); the entries of the batch after
the last commit up to the topic's last position are fetched again and not written (`CommittedPositions`), and a last
position in no batch the records reach fails the run. The seeding writes its entries as records of at most 16 384
appends, and a seeding that did not end is read again, writing only what it had not. A crawl's records are dc's own:
a document with no request (`ContentStore.bufferDocument` and `addPaginationDocument` with a `null` request) has the
resource type `record` in the manifest, with no URL, kind or HTTP info.

**Links** keep it so. F grows only at a commit: the links of an entry pass the filters that need no frontier (the
scope and its excepts, `nofollow`, robots.txt; `LinkFilter`) when it is fetched, and get the fates that depend on F
(seen, too deep, cut) when it is released, on the crawl's thread, in F's order (`CrawlLoop.decided`): the links that
pass wait in the frontier (`Frontier.link`), are seen at once, and are appended at the commit of their page's batch
(`appendLinks`), in the commit record's `appended`. The final URL of an entry's redirects is seen at its release too,
and its position is in the commit record's `seen`, which a resumed run replays. So F, the cut of its batches, each
record's fates, and the stream are a function of the text and the site, whatever the timing and the threads;
`SiteCrawlGoldenRunTest` runs the example with 1, 4 and 16 threads and resumes it at five places.

**A recrawl** ([A recrawl](language/crawl.md#a-recrawl)) is the same loop. Before anything is sent it reads the earlier
crawl's two topics (`ContentStore.read`) into an `EarlierCrawl`: of each entry with a document, where it is, what the
source said of it and when it was asked for, in memory, and the links its record lists, in an encrypted temporary file.
An entry is then decided from that, the text, `robots.txt` and, for `revisit after`, the time the crawl started, which
its first commit record keeps, so the stream is still no function of timing or threads. Its conditions are part of the
one hop to the URL that gave them (`RequestSender.Conditions`), and the links of a page with no body go through the
same filters and frontier as a page's own (`LinkFilter.again`).

It also holds across a crash of the process. rawdata-client 3.2 guarantees in every provider that a publish that
returned survives a crash of the process, and that once a producer of a topic exists, its last message holds
everything published before, a crashed process's publishes included. So the worker opens the producers of its topic,
and of the page topic when it reaches a feed (behind a call, in `items` or in an `each` alike), before it reads what
is committed.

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

A connector is a `ServiceLoader` provider of `io.descoped.dc.api.content.ContentStoreInitializer`, a plug-in on the
plug-in API ([The SDK](sdk.md)). Its `name()` is the name it is chosen by.
`ContentStoreInitializer.open(name, configuration)` picks the provider with that name (none, or two, is an error),
checks the keys it requires (`configurationKeys()`), and calls `initialize(configuration)`. The name comes from the
configuration key `content.stream.connector`.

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
| Reading a topic back (`read`) | gives each message's content, decrypted | fails: no message comes, so a crawl resumes only from a store that keeps content |

`content-length` in a manifest entry is the length of the content as the connector was given it. With encryption on,
the stored content is longer. A page or a document, which is a source's answer as it came, has also its `kind`, `size`
and `sha-256` (of the content as given), and the answer's `Last-Modified`, `ETag` and `Content-Encoding` when it gave
them (the content is stored decoded, whatever coding it travelled in); an entry, which is an item written anew, has
none of them. `BufferingContentStore` writes them, so every
connector does. An entry's manifest describes the request that fetched the page the entry was cut from
(its URL, status and headers) with the entry's own length. A content fetched through `http` has `http-info` (its
status and headers); one fetched through another fetcher has `fetch-info` in its place: the fetcher's name, the URL
it ended at, its status when it had one, and what the fetcher reports ([Fetchers](language/api.md#fetchers)). When dc
followed redirects to it, the metadata keeps the URL the request asked for (`url`) and has `final-url`, the URL of the
last hop, and `redirects`, how many there were ([Redirects](language/api.md#redirects)); the status and the headers
given are the last hop's.

The `rawdata` connector:

- Writes one message per published position. The message holds every content key buffered for the position, and a
  `manifest.json` entry: a JSON array with the metadata of each content item. The request and response headers in it
  keep their names; the values of secret headers are masked (see
  [Administration](administration.md#secrets-in-logs-messages-and-health)).
- Writes a page document to `<topic>-pages` and publishes it at once when the engine commits the page (when the page
  is complete).
- `discard(topic, positions...)` and `discard(topic)` drop buffered content without writing it.
- Encrypts content and manifest with XAES-256-GCM (encryption-util 4's format 3, through OpenSSL) when encryption is
  configured (`ContentKeys`): with the first of the keys `rawdata.encryption.keys` names, newest first, which each
  ciphertext names by its id; each content bound, as associated data, to its place (the topic, the position, the
  content's name, each with its length before it), so a ciphertext moved to another place does not decrypt. A
  ciphertext is decrypted with the key it names, and one that names a key not listed fails the read, no other key
  tried. The keys are secrets that secrets-client reads into guarded memory from the provider named by
  `rawdata.encryption.secrets.provider` (`mounted`, `google-secret-manager`, `aws-secrets-manager`,
  `safe-configuration`), configured with the `rawdata.encryption.secrets.*` keys, and copied (or decoded from Base64)
  into the store's guarded memory; they are never in dc's configuration. Without any `rawdata.encryption.*` key,
  content is not encrypted; once one is set, encryption fails closed: no provider or an unknown one, a provider that
  cannot start, no key named, or a key that is not found or not 32 bytes stops the store from being created. A copy
  (`ContentStreamProducer.copy`, a recovery's) is decrypted at the topic it was read from and encrypted again for the
  one it goes to. See [Administration](administration.md#encryption-of-rawdata-content).
- Keeps a lock per topic, so concurrent publishes to a topic are serialized.

The server's defaults select the `rawdata` connector with the rawdata-client `memory` provider. The rawdata providers
on the server's module path are `filesystem`, `gcs`, `s3` and `postgres` (run-time dependencies), plus `memory` and
`discard`, which ship in rawdata-client-api.

### The readers of robots.txt and sitemaps

`io.descoped.dc.core.crawl` (not exported) reads the two standards a crawl starts from. A crawl's run fetches them
(`CrawlLoop`), and `api` requests never read a `robots.txt`. The readers take bytes and give values.

`RobotsTxt` is what a `robots.txt` says to one crawler (RFC 9309), for dc the product token `data-collector`:

| Part | Rule |
|---|---|
| Groups | those that name the token, combined; else those of `*`; else every path is allowed |
| `Allow`, `Disallow` | the longest matching pattern decides, `Allow` when two are as long; `*` and a last `$`; path and pattern are percent-encoded alike before the comparison, and in a query `%2F` is `/` and `%3A` is `:` |
| `Sitemap` | every absolute `http` or `https` URL, wherever the line is |
| `Crawl-delay` | not in the RFC: seconds, for the crawlers its group names above it; the longest counts |
| Status (`answered`) | the status at the end of the redirects, which the caller follows (five at least): 2xx is read; 4xx but `429` allows everything; `429` (the host asks to be left alone for a while), a 3xx (a redirect not followed to an end), any other, and no answer, allow nothing for now (`isUnreachable`) |
| Limit | the first 500 KiB; a line the limit cuts is not read, and a line that cannot be read is skipped |

`SitemapReader` reads a sitemap (sitemaps.org) as a stream and gives one entry at a time: a `urlset` of pages, a
`sitemapindex` of sitemaps (the caller reads those, to a depth it chooses), or a plain list of URLs in UTF-8. Gzip and
XML are told by the content, never by a name. Only elements in the root's namespace count, so an extension's `loc` is
no entry. An entry is its `loc` and its `lastmod`, a W3C date or date-time; a `lastmod` in another form is none, and an
entry whose `loc` is not an absolute `http` or `https` URL of less than 2,048 characters is skipped and counted. More
than 50,000 entries, or 50 MB uncompressed, fails the read, so only a read that returns has listed the whole sitemap.

It reads XML as dc reads every XML, `xpath` and `xml-items` too (`XmlParsers`): the JDK's own parser, with a DOCTYPE
refused, so no entity is declared and nothing outside the document is read, and with the JDK's entity size limits off,
which count each `&amp;` and stop at 100,000 characters, as a large document passes. A failure names the parser's
exception by its class, line and column, never its message or anything of the document.

### The browser fetcher

`data-collector-fetcher-browser` is the fetcher `browser` (`browser 1`), a plug-in on `io.descoped.dc.api.fetch`
alone. It renders a page in [Lightpanda](https://lightpanda.io), a headless browser that runs unchanged in containers
of its own (never in dc's image), and speaks to it over the Chrome DevTools Protocol (CDP) with the JDK's WebSocket.
A text names it for the HTML pages of a crawl ([Through a fetcher](language/crawl.md#through-a-fetcher)), or for a
request (`fetch with browser(...)`):

| Option | Meaning |
|---|---|
| `wait` | When the page is taken: `load`, `domcontentloaded` or `networkidle` (the default: no request of the page open for half a second). |
| `selector` | A CSS selector the page must match before it is taken, looked for every 100 ms after `wait`. |
| `engine` | `lightpanda`, the default, which renders the pages above, or `chromium`, which opens the browser session of a journey ([A journey's session](#a-journeys-session-in-chromium)) and renders no page. |

**One page, one browser.** Each attempt takes a slot of the pool (`data.collector.browser.endpoints`, each with
`.slots-per-endpoint` slots; the pool is shared by every run of the process, fair, and the endpoint with fewest pages
first; one that cannot be reached is passed over for ten seconds), opens a WebSocket of its own to the endpoint
(Lightpanda gives each connection a fresh browser: no cookie, storage or cache from another page), creates a page, and
pauses every request the page makes before it is sent (`Fetch.enable`, the request stage), and the document's answer
before the browser reads it (the response stage). What holds:

| Point | How it holds |
|---|---|
| A redirect of the document | The document's answer is paused: a `301`, `302`, `303`, `307` or `308` with a `Location` is given to dc as the answer, its body empty, and the browser's request is failed, so the browser follows nothing. dc follows the redirect one hop at a time, with the same fetcher, under its scope, `robots.txt`, the limiter and the guard. |
| A navigation of the page | A second document request of the page's main frame (a script that sets `location`, a `meta refresh`, a form) is failed, and the browser's answer waited for; the page is taken as it stood before it (`LP.dump`), with the request's URL, and the details say `navigation: blocked`. A navigation the page starts after it was taken is never made either: no request is let through without the fetcher, and the connection is closed when the fetch ends. A document of another frame or window (`iframe`, `window.open`) is never loaded. So the final URL is always the request's, and nothing out of the scope or disallowed is stored. |
| Addresses dc does not reach | A request of the page goes only to the page's own origin (which dc reached for the document) or where `FetcherContext.mayReach` lets it: dc's address guard, with the operator's `data.collector.http.allowed-addresses` and the hosts the text writes, so never a loopback, private, link-local, shared or metadata address. Each hop of a sub-request's redirect is paused and checked again. The guard resolves the name in dc's JVM; Lightpanda resolves it again when it connects, so it runs with `--block-private-networks`, which checks the address it connects to (DNS rebinding). |
| No credentials | dc gives a fetcher no login, signer or secret header (`fetch.credentials` before the run), and the source's headers only go through `http`. The request's own headers go on the document's request only; every other request of the page has dc's `User-Agent` and the browser's own headers. The browser keeps no cookie past the page. |
| What the limiter counts | The limiter counts the document's attempt, at its host's gate, as any request (and a crawl's `HEAD` before it). The page's own requests (scripts, styles, images, `fetch`) are not dc's attempts: the limiter does not count them, nor do they slow a host. They are bounded instead: at most `data.collector.browser.page-requests` (100) a page, the rest failed, and only to the origins above. The details of the fetch say how many went (`requests`) and how many were refused (`requests-refused`). |
| The most of a body, and the deadline | The rendered page, or a body given unrendered, is at most dc's most (`FetcherContext.maxBodyBytes`), else the fetch fails with a `BodyTooLargeException` (`response.too-large`); a CDP message over twice the most closes the connection. Everything happens within the attempt's time (`data.collector.http.request.timeout.seconds`), less a tenth (at most a second), so the fetch fails with its reason before dc interrupts it. However it ends, the WebSocket is aborted (the browser drops the page and its requests) and the slot is given back. |

**What it gives.** A success that is HTML (`text/html`, `application/xhtml+xml`) is rendered: the document is the page
as the browser has it at `wait` and `selector`, as UTF-8 HTML (`text/html; charset=utf-8`), with the answer's status
and headers, but for those that describe the body: `Content-Type` is the rendered page's, and `Content-Length` and
`Content-Encoding`, which describe what the browser read, are left out. The validators (`ETag`, `Last-Modified`) are
kept: they describe the source's document, which a later crawl asks about, not the rendering. Any other answer (a
PDF, JSON, a 404) is given as the source gave it, unrendered, from the browser's buffer (`Fetch.getResponseBody`). The
details: `rendered`, `wait`, `requests`, `requests-refused`, `navigation`, `js-errors`, `bot-challenge` (what
Lightpanda tells of the page), and `browser` (its product and version). A fetch through the browser is a `GET`;
another method fails.

**Tests.** `ScriptedBrowser` (data-collector-testutils) is a CDP server on this machine that speaks the part of the
protocol the fetcher uses as Lightpanda speaks it, fetches with the JDK's client, and plays a page's scripts from
elements of its HTML (a request, a navigation, a window, content added late, a network never idle); the fetcher's
tests and its `FetcherContract` run against it. `LightpandaTest` runs the fetcher against the pinned Lightpanda image
that CI starts (`DC_BROWSER_ENDPOINT`; skipped without it): real scripts that add links, a redirect, a navigation by a
script and by a `meta refresh`, a window, a request to a metadata address, a PDF, and a selector.

#### A journey's run

A [journey](language/journey.md) is the start of its specification, and its run is `JourneyRun` (core's engine):

1. **Before anything is sent**, when the run starts: each URL the browser opens (the journey's, each `go to`) or waits
   for (`wait for url`) is filled in, the source's URL before one that starts with `/`, and its origin must be one of
   `data.collector.journey.allowed-origins`, the operator's list of the sites and their identity providers; one that
   is not, or a list that is not set, refuses the run (`journey.origin-not-allowed`). A journey that gives a login its
   session (`auth name from journey`) stores what that session reads, and one that types a secret stores what follows
   it: the run of either requires an encrypted topic, `rawdata.encryption.keys` (`journey.not-encrypted`). A secret an option of its fetcher reads must be bound to the origin of the journey's URL,
   and the secret of each `type` must be bound to origins (`data.collector.credentials.<name>.origins`), as every
   `secret '...'` is, or the run is refused before anything is sent.
2. **The steps in the browser.** The fetcher opens the session (`Fetcher.session`) at the journey's URL with the
   options of `fetch with`, and every step runs on one thread of the journey's own (`dc-journey-<id>`), in order,
   under dc's deadline: the opening under twice the time of an attempt (`data.collector.http.request.timeout.seconds`,
   since it takes a browser and opens the first page), a `wait for` under its bound and the time of an attempt (its
   last look takes a step's time), any other step under the time of an attempt. A step past its deadline is
   interrupted, and the run fails with `journey.timeout`; so does a `wait for` the page did not match within its bound.
   A step that fails fails the run; its failure names the step by its number and kind, and carries the session's
   reason, which names no selector, URL or value. A stop of the run interrupts the step. A `type` reads its secret on
   the journey's thread, from the worker's secrets provider into guarded memory (`CredentialStore.typing`, a
   `TypedSecret`), gives it to the session as a `SecretInput`, which hands the session its bytes and a workspace of
   guarded memory inside one callback, and asks of an origin whether the secret is bound to it; the secret is wiped
   when the step ends, however it ends ([A typed secret](#a-typed-secret)).
3. **The page and the cookies.** The page the browser ends on (`Session.page`) is the journey's response: no status,
   its type (`text/html`), its kind from its type or its first bytes, held to the most of a body
   (`response.too-large`). Then, for each login from the journey, the cookies the browser would send to the origin of
   the source's URL and the origins the login lists (`Session.cookies`), which are the login's session (`LoginCookies`,
   as a login by requests keeps its own: in memory, sent only where both a cookie's rules and the login's origins
   allow). A login the browser holds no cookie for, of those origins, fails the run there (`journey.no-session`), before
   anything reads the source: the person did not log in, or the steps end before the login does. Then the session is
   closed, and its browser with it: the steps on the page need no browser. It is closed too when a step fails or the
   run stops. A step past its deadline may still be inside the session then: the journey's thread is given a second to
   end, and the session is closed after it, ended or not (`Session.close` may come while another of its methods runs,
   and ends it). What the journey's thread opens is held as it comes, so a session that opens after its opening was
   given up is closed then, and the file of a page that a later failure keeps from being read is deleted.
4. **The steps on the page** run as a request function's steps run on its response (`Functions`): `items`, `each`,
   `store`, `call`, `process`. The manifest's `fetch-info` names the fetcher, the journey's URL and the URL the browser
   ended at, with no status, and the details the fetcher gave.
5. **A login from a journey never runs again.** It needed a person, who is not there: its session ends at the earliest
   end of its cookies, or when a request sent with it is answered `401`, and that request fails with `login.expired`,
   which ends the run; every later request with the login fails the same. A later run, with the person, runs the
   journey again and resumes from the pages this one committed, as any run does (a feed from its page mark).

A dry run refuses a journey: it would open a browser. `JourneyRunTest` (samples) runs journeys through the fetcher
`browser` against the scripted Chromium of the tests (`ScriptedChromium`, testutils, no container): a login by a
choice, a click and a wait for the person's approval, whose cookies reach the source and no other origin; a wait past
its bound; the operator's origins and the encrypted topic, refused before a browser opens; a session that ends
with a `401`, whose run ends and whose later run resumes the feed; a journey that leaves its login no cookie; and,
through the test fetcher `scripted` (whose sessions run no browser), a session that opens after its opening was given
up, and a page file that a failure keeps from being read.

#### A journey's session in Chromium

A [journey](language/journey.md) runs in a browser session the fetcher opens with `fetch with browser(engine =
'chromium')`: a Chromium of its own (the `chromedp/headless-shell` image, unchanged, pinned by digest), driven over CDP
with commands only, whose session ends with its browser.

**One browser, used once.** The session takes an endpoint of `data.collector.browser.chromium.endpoints` for itself (a
slot of one: an endpoint has one session at a time), asks its DevTools server for the browser's WebSocket
(`/json/version`, whose path changes each time the browser starts; Chromium answers only a `Host` that is an address or
`localhost`, so dc connects to the endpoint's address), and refuses a browser that has a browser context already: one a
session was in is closed, and its fresh one waited for. It opens a browser context of its own (downloads denied), a
page in it, and goes to the journey's URL. At the end, however the journey ends, it closes the browser
(`Browser.close`): the process exits, the orchestrator starts a fresh one (compose's `restart: always`, a Kubernetes
Deployment), and the endpoint is free once the connection has ended. dc never gets Docker's socket.

**Where it goes.** The session's browser context goes out through the operator's egress proxy
(`data.collector.browser.chromium.egress-proxy`, set on the context with `<-loopback>`, so even the loopback address
goes through it); without one no session opens. The proxy allows the hosts the operator lists (the source and the
identity providers) and refuses loopback, private, link-local, shared and metadata addresses whatever name leads there.
Each URL the session opens itself (the journey's URL and each `go to`) is also one dc's guard lets through
(`FetcherContext.mayReach`), asked before the browser is. The redirects the browser follows and what a page loads are
the browser's, held by the proxy alone: to stop them one by one the session would have to have the browser report its
traffic, which carries what was typed (below). The browser runs on a network of its own that reaches nothing but the
proxy, and its CDP port is published nowhere ([the compose setup](../examples/README.md#a-journey-through-a-browser)).

**The rule of the protocol: nothing a page does comes back.** Chromium reports what a page does only in the events of a
domain the client enables, and those carry what was typed into the page. Checked against Chromium 159 with a login page
that copies a typed value everywhere it can:

| Enabled | Event that carried the typed value |
|---|---|
| `Fetch` | `Fetch.requestPaused`: a form's posted body (`postData`), a `fetch` body and header, a URL the page built |
| `Network` | `Network.requestWillBeSent` (body, headers, URL), `requestWillBeSentExtraInfo`, `responseReceived` (URL) |
| `Runtime`, `Console`, `Log` | `Runtime.consoleAPICalled`, `Runtime.exceptionThrown`, `Console.messageAdded`: what a script logs or throws |
| `DOM` | `DOM.attributeModified`, `DOM.childNodeInserted`: a copy in an attribute or a text node |
| `Page` | `Page.javascriptDialogOpening` (an `alert`'s message; the page then waits for an answer), `Page.navigatedWithinDocument` (a URL with the value in it) |
| `DOMStorage` | `DOMStorage.domStorageItemAdded` |
| `Target.setDiscoverTargets` | `Target.targetInfoChanged`: the page's title and URL |
| none | nothing: no event and no answer carried it, and an `alert` is dismissed by the browser |

So the session enables no domain that reports what a page does (`Fetch`, of a login's redirect, pauses one URL alone):
it sends only the commands of `ChromiumSession.COMMANDS` (`Browser.getVersion`,
`.setDownloadBehavior`, `.close`; `Target.getBrowserContexts`, `.createBrowserContext`, `.createTarget`,
`.attachToTarget`; `Emulation.setUserAgentOverride`; `Page.navigate`, `.createIsolatedWorld`; `Runtime.callFunctionOn`;
`Input.dispatchMouseEvent`; `Storage.getCookies`; `Input.insertText`, on the typing connection alone; and
`Fetch.enable` and `Fetch.failRequest` of a session that catches a login's redirect, below), and drops what the
browser sends unasked. A step runs a function of
the plug-in's own in a world of its own beside the page's scripts (`Page.createIsolatedWorld`), which no script of the
page can change, with the selector or text as an argument (never spliced into code), and gets back a code,
coordinates or a yes or no, never what the page holds. A click is a press and a release of the mouse at the middle of
the element (one that has no size, or that another element covers, fails the click); a choice sets the option and
fires `input` and `change`. A wait looks every 100 ms; a page the browser could not load (Chromium's error page) or one
that answered 400 or more fails it. The page (`page()`) is the document's HTML with its doctype, as the browser has it, without a
status, and the cookies (`cookies(origins)`) are those of the session's browser context the browser would send to the
origins (`Storage.getCookies`), each with its domain as the browser holds it (a leading dot for a domain cookie, none
for a host's alone). The browser sends a `User-Agent` of Chromium's followed by dc's: it says it is Chromium, and that
dc drives it.

**A login's redirect: one pattern of `Fetch`.** A login of the authorization code grant
([auth](language/auth.md#the-authorization-code-grant)) ends when the issuer sends the browser to the client's
redirect URI with the code, and the code must not leave the browser: dc serves nothing there, and whatever answers at
that address must never get it. The one way to catch that navigation is to have the browser pause it, so a session
opened with a `SessionRedirect` sends `Fetch.enable` with one pattern and nothing else: `requestStage` `Request`,
`resourceType` `Document`, and a `urlPattern` of the redirect URI (its scheme and host in lower case, the default port
left out, `\`, `*` and `?` escaped) followed by `*state=<state>*`, the state of the login's request. The login pushed
its request to the issuer (PAR), so the state is never in the browser before the issuer sends it there: no script of a
page can build a request the pattern matches, and a request it does not match (a form, a `fetch`, a beacon, an image
or a frame aimed at the redirect URI without the state) is never paused and never reported, so the table above holds
for every other request. Of the browser's events the session keeps `Fetch.requestPaused` alone (`Cdp` drops the rest
as they come), and of it reads only the URL and the request's id; it fails the request (`Fetch.failRequest`,
`Aborted`), so the navigation is cancelled and the page stays where it was, and checks the URL
(`SessionRedirect.isIt`: the same scheme, host, port and path, the redirect URI's own query first, one `state`, the
request's). `ChromiumTest` holds it against Chromium 159, with an issuer's page whose scripts post, beacon, load an
image and send a form in a frame to the redirect URI before the person approves: one event, the navigation with the
state; the site never got the code; no message carried what was typed. What the event also carries is the
navigation's URL and its headers: a page that put a secret into the redirect's own URL (as it could into any URL it
opens) would have it there, the same residual a URL a page builds has everywhere. After the catch the session gives
no page and no cookies, and dc closes it.

#### A typed secret

A `type` puts a secret (a password, a national identity number) into a login page, and the secret stays off the Java
heap on its way there. End to end:

1. **Read.** The worker's secrets provider reads the secret into guarded memory (secrets-client: locked, guard pages,
   left out of core dumps); `mounted` reads its file straight into it. dc makes no `String`, `char[]` or `byte[]` of
   it.
2. **A connection of its own.** The JDK's WebSocket copies a text into heap buffers it reuses and never wipes, and
   encodes it on a thread of its own after the callback has returned, so the secret does not go over the session's
   connection. The session first opens a second, short connection, to the page's own WebSocket
   (`/devtools/page/<target>`, `TypingConnection`): an RFC 6455 handshake over a blocking `SocketChannel`.
3. **Where it may go.** With that connection open, the session runs a function of its own in its isolated world that
   chooses the field in the top document (an `input`, a `textarea` or an editable element, neither disabled nor
   read-only; the top document's `querySelector` does not look into a frame, so a field in a frame, of the same
   origin or another, is never typed into), focuses it, keeps it in the world, selects what it held, and gives back
   the origin of the document and the time the document began (`performance.timeOrigin`). The secret must be bound to
   that origin (`SecretInput.mayGoTo`, from `data.collector.credentials.<name>.origins`), or nothing is typed and the
   step fails without reading it.
4. **Typed.** Then the one message that carries the secret, `Input.insertText`, which the browser types into the
   focused field: it is the only thing between the check and the typing. It does not
   attach to the page from the browser's WebSocket: `Target.attachToTarget` is answered with the page's title and URL
   (`Target.attachedToTarget`), which a script may have filled with what was typed before (a second `type` on the same
   page; `ChromiumTest` saw it). Inside `SecretInput.withSegment` the message is built in a workspace of guarded memory: a text frame's
   header, its mask, and the payload masked in place, the secret written into the JSON string byte by byte (a quote,
   a backslash and a control character escaped). The frame is written from the workspace as a direct buffer, which
   NIO writes in place, without a copy on the heap; the workspace is wiped, and secrets-client wipes and frees it and
   the secret's copy after the callback. The browser's answer carries nothing of what it typed; the connection closes.
5. **Checked after.** A second function checks, in one call, that the document (its `timeOrigin`), its origin and
   the focused element are still the ones checked. When one is not, the step fails, and with it the run, and the
   document the browser is on now is not read either. This check finds out, it does not prevent: the browser types
   into whatever has the focus when the message comes, so a page that moves the focus to another field, or leaves its
   document for another, in the moment between the check and the message has the secret before the check after runs.
   The window is one message long, and what can take the secret in it is a page of an origin the secret is bound to,
   or a page that page opened; the proxy holds where that page can send it. The run fails, so nothing of that page is
   stored.
6. **In the browser.** From there the secret is in the kernel's socket buffer and in Chromium, whose page scripts read
   it and send it to the site. The egress proxy limits where it can go; the browser ends with the session.
7. **Never read back.** A script of the page may copy what was typed into the page, its title, its URL or storage. So
   once a step has typed into a document, the session gives neither the page nor the cookies while the top document
   is that document, even after a wait on it matched: the page's function gets the times the documents typed into
   began and gives nothing of one of them, so the check and the reading are one call in the browser; the cookies are
   read only when the document is another. A journey that types ends on another page (a click that sends the form, a
   `wait for url`), or fails.

What is not kept off the heap, and why: a script of the login page that puts the secret into a cookie, or into what
the next page shows (from `localStorage`, say), puts it into what dc reads after the login, as the cookies of the
session and the page; and a site that sends a form with `GET` puts it into a URL the browser shows. A secret is
typed only into pages of origins the operator binds it to, so such a site is the operator's choice.

**Proven by tests.** `ChromiumTest` types a canary of 48 letters and digits, read from its file into native memory,
in a JVM of its own, into a real Chromium's page that copies it everywhere it can, sends the form and reads the page
and the cookies after the login; the JVM then dumps its heap, and the dump holds no copy of the canary, as bytes,
UTF-16, hex or Base64 (`HeapCanary` of data-collector-testutils). `JourneyRunTest` does the same with a whole worker,
whose secrets provider `mounted` reads the canary, against the scripted Chromium. A copy put on the heap on purpose
is found. `FetcherContract` holds every fetcher that offers sessions to the same: a secret read only for an origin it
may go to, once, on the thread that types; no page or cookies of a document typed into; the secret in no message or
log line.

**Tests.** `ChromiumTest` runs against the pinned image behind the egress proxy CI starts (`DC_CHROMIUM_ENDPOINT`;
skipped without it): a login by a choice and a click that ends with its page and its `HttpOnly` cookie, and a fresh
browser after; a secret typed into a page that copies it into an attribute, a text node, the console, an exception,
the title, the URL, `localStorage`, a `fetch` body and header, an image's URL and an `alert`, of which nothing comes
back over the session's connections, and which is on no part of the typing JVM's heap; a page typed into that is not
read after a wait on it matched; a secret not typed into an origin it is not bound to; a form posted to an origin the proxy refuses, and a
metadata address refused by dc's guard and by the proxy, each failing its step; a `go to` the guard refuses; and steps
that fail without naming their selector.

## Secrets in memory

A secret dc reads from a secrets provider (secrets-client) is in guarded native memory, outside the Java heap, until
dc reads it inside a callback. Java's HTTP client and TLS take a header and a URL as a `String` and a body as bytes, so
a secret that goes into a request is on the heap for a while. dc copies it as late as it can, and wipes the arrays that
are its own once they are used. It cannot wipe the rest. `SecretsWipedTest` holds what dc wipes, with a heap canary
that the refresh token a secrets provider holds is on no part of the heap of the JVM whose login sends it, and
`JourneyOAuthTest` (data-collector-samples, where a journey runs) what a login of the authorization code grant wipes.

**What can never be wiped.** A `String` cannot be overwritten; it is garbage once nothing refers to it, and its
characters stay in memory until the memory is used again (a copying collector may leave a copy behind too). The JDK
and the libraries make copies dc cannot reach: `java.net.http` holds the headers and the URL of a request as `String`s
(a body dc makes as bytes it sends as it is, with no copy: in plain HTTP the JDK copies it into native memory, outside
the heap, to write it; a multipart body's publisher keeps copies of its parts) and reads an answer into buffers of its
own; TLS encrypts and decrypts through buffers on the heap; a compressed answer is decoded through buffers of the
decoder; Jackson, which reads a token endpoint's answer and jq's input, makes a `String` of each value and reuses its
parse buffers without wiping them. A heap dump, `/proc/<pid>/mem` or an
out-of-memory dump of a server with a run in progress, or soon after one, can therefore hold what the table says is on
the heap. A client that proves itself with a key (`client key`, `client certificate`, `client tls`) sends no client
secret, and a token bound with `bind dpop` or `bind tls` is of no use to who reads it.

| Secret | Outside the heap | On the heap, wiped by dc | On the heap, not wiped: until when it is garbage |
|---|---|---|---|
| A secret a journey types (`type ... from secret`) | read into guarded memory for its step, typed from a workspace of guarded memory over a connection of its own, and closed when the step ends | | none, unless the login page copies it into a cookie or into the page after the login, which dc reads ([A typed secret](#a-typed-secret)) |
| A `secret '...'` value | read into guarded memory each time a text is filled in, and closed at once | the array a text is put together in, and the one it is encoded in; the bytes of a body that reads it, which `java.net.http` sends with no copy of its own, when its request is over (every attempt and redirect) | in a URL or a header: `String`s of the request, until the request is over (the manifest, the logs and `/health` show the URL with what the secret wrote masked, `Values.fillStored` and `RequestSender.Prepared`); in a header of a login by requests: the session's header, until the login is renewed or the run ends. Given to a signer or a function: the plug-in's `String` and what it makes of it. In a multipart body: the publisher's parts |
| A client secret (`client secret`) | opened for each attempt of a token request, held until the token request is over (to mask an error's description), then closed | the arrays `Authorization: Basic` is made in | the `Authorization: Basic` header of the token request, a `String`, until the token request is over |
| A refresh token | held from the read under the lock until the token request is over and a rotated one is written, then closed; proved writable once a process by writing it back from guarded memory; a rotated one goes back through an array that is wiped | the bytes of the token request's form, which `java.net.http` sends with no copy of its own, when the attempt is over; the bytes of the answer; the array a rotated one is written from | none of the one the secrets provider holds, over plain HTTP (a heap canary, `SecretsWipedTest`; TLS encrypts it through buffers of its own); the rotated one as the answer's JSON gives it, a `String`, until the token request is over |
| The authorization code of a person's login (`grant authorization code`) | | the bytes of the token request's form, when the attempt is over | in the browser fetcher's paused event (a `String` of the protocol's message) and the URL the session hands over, which it then drops; the redirect's query parameters and the token request's form values, `String`s, until the code is exchanged. A code is used once, with the PKCE verifier |
| The refresh token of a person's login | held in guarded memory (`HeldToken`, made by `CredentialStore.hold`) from the token endpoint's answer until the run ends, and never written to the secrets provider; a rotated one is held the same way, and the one before closed | the bytes of the token request's form, when the attempt is over; the bytes of each answer | as the answer's JSON gives it, a `String`, until the token request is over |
| The PKCE verifier, the state and the nonce of a person's login | | the bytes of the pushed request's and the token request's forms, when each attempt is over | `String`s from the pushed request until the code is exchanged (`Logins.Authorizing`, dropped then); the state also in the pattern of the redirect the browser session holds until it is closed |
| The ID token of a person's login | | the bytes of the token endpoint's answer, once it is read | the `String` of the answer's JSON and its parsed claims, until it is checked |
| The access token of an `oauth` login | | the bytes of the token endpoint's answer, once it is read | the `String`s of the answer's JSON, until the login ends; the `Authorization` header of the session, until the login is renewed or the run ends (of a DPoP login the session keeps the header and the token's hash) |
| What a login by requests gets: tokens, `next` values | | the bytes of each answer, once its `next` values and `expires` are read; the bytes of its requests' bodies, when each is over | the `next` values, until the login ends; the session's headers, until the login is renewed or the run ends |
| Login cookies, session cookies | | the bytes of the answers, as above; the array a `Cookie` header is put together in | the cookies of the session and its `Cookie` headers, `String`s, until the login is renewed or the run ends; never written anywhere |
| Signed grants, client assertions, DPoP proofs | | the bytes of the token request's form | `String`s, until the login or the request is over; a grant and an assertion hold for 60 seconds |
| A signing key (`client key`, a signer's `key`) | read into guarded memory for each signature, and closed | the copy secrets-client hands over | the key parsed for the signature (a `String` of a JWK or of a PEM, its DER, the key objects of the JDK), until the signature is made |
| The DPoP key | | | made on the heap, there for the run |
| A certificate bundle: key, passphrase | read into guarded memory when the bundle is loaded, and closed: the passphrase, and from a secrets provider the whole bundle (the files of a scanned directory are read straight into arrays) | the passphrase, PEM and PKCS#12 arrays, once the `SSLContext` is built | the private key in the `SSLContext` and its bundle, for as long as the worker |
| The content encryption keys (`rawdata.encryption.keys`) | read into guarded memory, copied (or decoded from Base64) into the content store's guarded memory (safe-buffers) and closed; there for as long as the content store, encryption-util encrypting with them in place through OpenSSL, and wiped when the store closes | | |
| The password of the store of host state `postgres` | held for as long as the store | | a `String` while a connection opens, as the JDBC driver takes one (the driver wipes the arrays it makes of it, not the `String`) |
| The server's API token (`http.authentication.bearer.secret`) | read into guarded memory at start, its SHA-256 made there (safe-buffers' `Sha256`), and closed | | the digest, for as long as the server; a request's token is a `String` of the request, compared by its SHA-256 |

What a secrets provider does to fetch a secret before it is in guarded memory is secrets-client's own. Values from
`setting '...'` and the configuration are not secrets in this sense: they are `String`s of the configuration for as
long as the server.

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
| `Component` | `initialize()`, `isOpen()`, `getDelegate()`, `close()` | the `DynamicConfiguration`, earlier components | `initialize()` at creation, `close()` at `stop()` |
| `Service` | `isEnabled()`, `start()`, `stop()` | the above, plus the `HealthResourceFactory` | only enabled services are kept; `start()` at `start()`, `stop()` at `stop()` |
| `Controller` | `contextPath()`, `allowedMethods()`, and Undertow's `handleRequest(HttpServerExchange)` | the above, plus the enabled services | handles requests under its context path |

Each class is created by `io.descoped.dc.application.server.InjectionParameters`: it picks the first public
constructor whose parameter types are all registered. See [Extending the server](developer-guide.md#extending-the-server).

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
  resource that reports `isUp()` is up. The `configuration` resource lists the keys of the configuration, each with
  `****` in place of its value.
- `MetricsController` on `/metrics`: the Prometheus text format of the default `PrometheusRegistry`, filtered by
  `name[]` query parameters.

`io.descoped.dc.application.server.Configurations` builds the configuration sources: class path and file properties,
environment variables with a prefix, system properties. Values are literal. See [Administration](administration.md).

The endpoints are described in [REST API](rest-api.md).

### The server (data-collector-server)

`io.descoped.dc.server.Server.main` builds the configuration (in order:
`application-defaults.properties` from the class path, `/conf/application-defaults.properties`,
`/conf/application.properties`, `/conf/application-override.properties`, environment variables with the prefix `DC_`,
system properties) and starts the `UndertowApplication`.

The server registers these classes in `META-INF/services`:

| Kind | Class | Role |
|---|---|---|
| Component | `BusinessSSLResourceComponent` | When `data.collector.sslBundle.secrets.provider` is set, holds a `BusinessSSLResourceSupplier` that reads the certificate bundle from that secrets provider (`SecretManagerSSLResource`); else null. |
| Component | `ContentStoreComponent` | Creates the server's one `ContentStore` from `content.stream.connector`. |
| Component | `RecoveryContentStoreComponent` | A second `ContentStore` for recovery, with the same encryption keys, so an encrypted message is decrypted at the topic it was read from and encrypted again for the one it is copied to. |
| Service | `WorkerService` | Creates and tracks workers. |
| Service | `RawdataFileSystemService` | Enabled by `data.collector.rawdata.dump.enabled`: consumes a topic and writes its messages to files. |
| Service | `IntegrityCheckService` | Integrity check jobs. |
| Service | `RecoveryService` | Recovery jobs. |
| Controller | `TaskController` | `/tasks` |
| Controller | `IntegrityCheckController` | `/check-integrity` |
| Controller | `RecoveryController` | `/recovery` |
| Controller | `SpecificationController` | `/specifications` |
| Controller | `LanguageController` | `/language` |
| Controller | `LimitsController` | `/limits` |

Tasks: `TaskController` takes the body of `PUT /tasks`, the text of a specification, on a worker thread: Undertow
hands over a body that was not all there at the first read on the connection's I/O thread, and the controller then
dispatches, because reading, compiling and building the worker may block. `SpecificationBody.check` (package
`io.descoped.dc.server.specification`) reads the text into the model (`SpecificationReader`) and stops at the
reader's mistakes; otherwise it runs `SpecificationCheck.of(model)` and gives each diagnostic of the check its place
in the text (`DiagnosticPlaces`, through the reader's `SourceMap`), as its origin. A text with an error is refused
with every diagnostic, warnings too; otherwise the controller calls `WorkerService.createOrRejectTask` with the model.
`WorkerService` builds the worker, which opens no topic, to learn its topic, filled with the parameters' values;
a task whose topic, or page topic, a running task writes to is rejected with 409, so one text runs for two topics at
once (`PUT /tasks?event=utkast` and `?event=fastsatt`). A default of a parameter that cannot be had is
answered `400` with a message that names the parameter. A processor or a certificate bundle the
server does not have makes `build()` refuse it (`UnresolvedNameException`). Each refusal reaches the controller as a
`RefusedSpecificationException` with its diagnostics, and `DiagnosticsAnswer` writes them as the JSON of the `400`
answer ([REST API](rest-api.md#put-tasks)). No message of the reader or the checks shows a string or a raw literal of
the text, which may hold a credential; the answer and the log show the messages and codes only.
`SpecificationController` serves `POST /specifications/validate`: it checks the body the same way and answers with
the same diagnostic objects; it builds no worker. It serves `POST /specifications/dry-run` too: the body is one JSON
object (`DryRunBody`) with the text, the saved response, the values of the specification's parameters and the
arguments of the function; the text is checked the same way, with the parameters, and
`DryRun.run` tries the function, with a configuration that holds the server's secret headers only, so no setting is
set; `DryRunAnswer` writes the result as JSON. `LanguageController` (package `io.descoped.dc.server.language`) serves
`GET /language` and `GET /language/<feature>/<version>`: the features `LanguageFeatures.installed()` gives, the core
and `api` and one for each query language and provider of functions the engine loaded, each written by
`FeatureDocument` ([REST API](rest-api.md#language)). The version a path asks for is read as a `uses` line is:
`LanguageFeatures.reading(name, version)` gives the feature when the version the server has reads it, by the same
rule `ModelFeatures` checks a text's `uses` line with (`LanguageFeatures.reads`), so `/language/jq/1` on a server with
`jq 1.2` gives the `1.2` document. `LimitsController` (package `io.descoped.dc.server.limits`) serves `GET /limits`,
`GET /limits/<host>` and `DELETE /limits/<host>` from the host limiter the server's tasks share, through
`HostLimits` (`io.descoped.dc.core.health`), the exported view of it: each host's state as the health section
`host-limits` has it, the hosts the store of host state keeps that have no gate (marked `stored`), and the clearing of
a block in force, in memory and in the store ([REST API](rest-api.md#limits)); the dry run's answer shows the limits
of its request's host the same way. `HostStateComponent` (the same package) opens the server's store of host state
and gives it to the limiter.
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
`data.collector.integrityCheck.database.location` (default `lmdb` in the working directory; the image sets
`/var/lib/dc/lmdb`), one directory per topic.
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
| a run starts, with its settings (`runStarted`), and ends, with its outcome (`runEnded`) | `Worker`: after the worker observers have started; when the outcome is known, after the engine has ended everything it started and before the worker closes its topics and tells its worker observers, so `runEnded` is the last event of the run |
| a request is sent, answered or fails | `ObservedClient`, which `Worker` wraps around the client it registers |
| an attempt fails, a request is tried again, the request of a function completes, with its duration; a `get` fails | the engine (`RequestSender`), through `EngineObserverEvents` |
| a feed starts, with its read-ahead (`feedStarted`); a page starts, its steps are done, it completes | the engine (`FeedLoop`) |
| a page expects positions, positions complete | the engine (`FeedLoop`) |
| an item starts (`entryFannedOut`, with the kind `Items` and the id of its function) | the engine (`ItemFanOut`) |
| positions are released in order and published | the engine (`StreamWriter`) |
| the most requests at once to a host changes (`limitChanged`), a window of the limiter ends (`limitWindowEnded`, with a `LimitWindow`), a host is paused (`hostPaused`) or blocks dc (`hostBlocked`), a retry is refused (`retryRefused`), each with a `HostEvent` (the worker's id and the host's name) | the host limiter (`RunLimits`), through the run whose answer made it decide |
| the content store adds a page, buffers, publishes | `ObservedContentStore`, which `Worker` wraps around the store it registers |

The engine calls the observers synchronously, on the thread that does the work, in the order of their class names, and then those
added for a while with `EngineObservers.instance().add(observer)` (until `remove`; the server's, not a part of the
embedding API), in the order they were added. A
`RuntimeException` an observer throws is logged once per observer and event, with its class only, and never fails the
engine; an `Error` is not caught. The events
carry ids, the kinds of functions, the request's location, topics, positions, counts and durations; never bodies or request
headers. The start of a run (`RunEvent`) carries its settings as the health output shows them: the HTTP timeouts, the
number of items the run works on at once, the certificate bundle's name and the source's headers, with the
values of secret headers masked. The worker, run, function and position events carry the worker's id, so that an
observer can tell the workers of one JVM apart. A function is a `NodeEvent`: its kind (`Feed`, the method of a
request, or `Items`) and the id of the function. An event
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
| `dc_pagination_page` | counter | `node` | Pages completed by feeds, by the feed's id |
| `dc_parallel_entry` | counter | | Items whose steps started |
| `dc_host_limit_cut` | counter | `host` | Cuts of the most requests at once to a host, each made by an answer of the host (a change the caps of the tasks make is not one) |
| `dc_host_pause` | counter | `host` | Pauses of a host, as its `Retry-After` asked |
| `dc_host_block` | counter | `host` | Blocks of dc by a host |
| `dc_host_retry_refused` | counter | `host` | Failed requests not tried again: the host's retry budget was spent, or it blocked dc |
| `dc_host_limit` | gauge | `host` | The most requests at once to a host the server's tasks share; a callback gauge |
| `dc_host_in_flight` | gauge | `host` | The requests in flight to such a host; a callback gauge |
| `dc_host_spacing_seconds` | gauge | `host` | The time between two starts to such a host; a callback gauge |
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
| `HealthHostLimitsResource` | `host-limits` | core | always: each host the server's tasks reach, by its name, with its limit, the requests in flight and waiting, the spacing, how long it is still paused, its block and why, the tasks that use it and the ceiling a block left; and each host the store of host state keeps that has no gate, marked `stored` |
| `HealthHostStateStoreResource` | `host-state-store` | core | always: the store of host state (`local`, `memory`, or a shared one such as `postgres`), the hosts it keeps, the reads and writes of it that failed, whether it is shared, whether it can be reached, the hosts held to the safe share, and the egress |

A worker's `HealthWorkerMonitor` is an engine observer, made for that worker and fed by its events only: it hears
every event and keeps those that carry its worker's id. From them it records the specification, status, timestamps,
the number of items worked on at once (`thread-pool`), request counts and durations, failed attempts, the
read-ahead (`prefetch-threshold`) and the pages started and not yet done (`prefetch-count`), expected and completed
positions, and the first and last released position. The one part that is not an event is the content store's own
`HealthContentStreamMonitor` (counts, sizes and write durations of pages, entries, documents and publishes), which the
monitor is given when it is made and shows from the start of the run. Each value is an atomic reference or counter of
its own: the events come on the worker's thread and on the run's virtual threads, and `/health` reads them on
another.

| Health field | Event |
|---|---|
| `status`, `specificationId`, `name`, `started`, `start-function`, `start-function-id`, `security`, `thread-pool`, `request-info` timeouts and headers, `content-stream.topic` | `runStarted` |
| `status`, `ended`, `failure-cause`, `thread-dump` | `runEnded` |
| `request-count`, `last-request-duration-millis`, `avg-request-duration-millis` | `requestCompleted` |
| `retry-on-failure-count` | `attemptFailed` |
| `prefetch-threshold` | `feedStarted` |
| `prefetch-count` | `pageStarted` (up), `pageEntriesCompleted` (down) |
| `expected-count`, `completed-count` | `positionsExpected`, `positionsCompleted` |
| `content-stream.start-position`, `content-stream.last-position` | `positionsReleased` |

## Class diagrams

The diagrams show the main types and their relations. They leave out most methods.

### The worker and the engine

The worker, the check of a specification and the engine in data-collector-core. `ModelEngine` and the classes beside
it are in `io.descoped.dc.core.engine`, which the module does not export.

```mermaid
classDiagram
    direction LR
    class Worker {
        newBuilder()
        services()
        run()
        runAsync()
        terminate()
    }
    class WorkerBuilder["Worker.WorkerBuilder"] {
        specification(model)
        build()
    }
    class SpecificationCheck {
        of(model)
        diagnostics()
        hasErrors()
    }
    class CompiledModel {
        compile(model)
        texts()
        queries()
        diagnostics()
    }
    class ModelEngineRun
    class ModelEngine {
        run()
        stop()
    }
    class EngineEvents
    <<interface>> EngineEvents
    class EngineObserverEvents
    class Functions
    class FeedLoop
    class ItemFanOut
    class RequestSender
    class StreamWriter
    class RunControl
    class TaskGroup
    class Places

    WorkerBuilder ..> SpecificationCheck : runs
    SpecificationCheck --> CompiledModel
    WorkerBuilder ..> Worker : builds
    Worker --> ModelEngineRun
    ModelEngineRun --> ModelEngine
    ModelEngineRun ..> EngineObserverEvents : gives the engine
    EngineObserverEvents ..|> EngineEvents
    ModelEngine --> Functions
    ModelEngine --> RunControl
    ModelEngine --> StreamWriter
    Functions --> RequestSender
    Functions ..> FeedLoop : a feed
    Functions ..> ItemFanOut : an items step
    ItemFanOut --> Places
    FeedLoop ..> TaskGroup : pages
    ItemFanOut ..> TaskGroup : items
```

### HTTP client

The client abstractions and their `java.net.http` implementation, both in `io.descoped.dc.core.http`. They are
core's own, not a part of the plug-in API: a plug-in that fetches is a fetcher (`io.descoped.dc.api.fetch`). The
static factories (`Client.newClientBuilder()`, `Request.newRequestBuilder()`, `Response.newResponseBuilder()`)
create the implementation.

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
    class DecodingBodyHandler~T~
    <<abstract>> DecodingBodyHandler
    class MemoryBodyHandler
    class FileBodyHandler
    class TempFileBodyHandler

    HttpClientDelegate ..|> Client
    ClientBuilder ..|> ClientBuilderApi
    HttpRequestDelegate ..|> Request
    RequestBuilder ..|> RequestBuilderApi
    HttpResponseDelegate ..|> Response
    ResponseBuilder ..|> ResponseBuilderApi
    DecodingBodyHandler ..|> BodyHandler
    MemoryBodyHandler --|> DecodingBodyHandler
    FileBodyHandler --|> DecodingBodyHandler
    TempFileBodyHandler --|> FileBodyHandler
    ClientBuilder ..> HttpClientDelegate : builds
    RequestBuilder ..> HttpRequestDelegate : builds
    ResponseBuilder ..> HttpResponseDelegate : builds
    Request --> Headers
    Response --> Headers
```

The body handlers are in `io.descoped.dc.core.document`, with the document parsers and `DocumentKind`. `HttpErrorException` is in `io.descoped.dc.core.http`.

### Content store

```mermaid
classDiagram
    direction BT
    class ContentStoreInitializer {
        name()
        configurationKeys()
        initialize(Map)
        open(name, Map)$
    }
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
