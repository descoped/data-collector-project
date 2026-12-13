---
title: "Architecture"
description: >-
  The map of the code: the modules, the path of a specification from text to stream, the server, the ideas that hold
  the code together and the rules a change keeps.
order: 0
section: Overview
---

# The architecture of Data Collector

This document is the map of the code of Data Collector (dc): the modules and folders of the repository and how they
depend on each other, the path a specification takes from its text to a topic, the server around it, the ideas that
hold the code together, the rules a change keeps, the odd behaviours the engine keeps on purpose, the content stores,
and where each secret is in memory. It is for a developer who builds a plug-in, embeds dc in an application, or
changes dc itself. It does not hold the detail: each part has a document of its own, listed at the end.

## What dc is

dc is a specification driven HTTP crawler. A [specification](../glossary.md#specification) is a text that says how
to page through a source: its [functions](../glossary.md#function), each a request and its
[steps](../glossary.md#step) (`items`, `each`, `call`, `store`, `process`), its
[queries](../glossary.md#query-language) in jq, XPath, regular expressions or CSS selectors, and its
[logins](../glossary.md#login). Its [`uses` line](../glossary.md#uses-line) names the
[features](../glossary.md#feature) of the language it is written in, each with its version (`uses api 1, jq 1`). dc
runs the text and publishes each entry it finds as a [position](../glossary.md#position) on a
[topic](../glossary.md#topic) of the [content stream](../glossary.md#content-stream). A
[content store](../glossary.md#content-store) writes the stream; the `rawdata` store writes it to rawdata-client
topics. A specification collects in one of four [modes](../glossary.md#collection-mode): from an API (`api 1`), by a
[crawl](../glossary.md#crawl) of a web site (`crawl 1`), after a [journey](../glossary.md#journey) through a login,
in a real browser or by requests (`journey 1`), or by the walk of a [connector](../language/README.md#connectors), a
feature a plug-in gives that reads one product in words of its own (`sharepoint 1`).

dc is a server and a set of libraries. The server runs specifications as [tasks](../glossary.md#task) over HTTP. An
application can embed the same engine without the server ([Embedding dc](embedding.md)), and a
[plug-in](../glossary.md#plug-in) adds a query language, functions, a signer, a [fetcher](../glossary.md#fetcher), a
connector, a content store, a [store of host state](../glossary.md#store-of-host-state), a
[processor](../glossary.md#processor), an engine observer or a reader of API documents ([The SDK](sdk.md)). These
words are explained for a user in [the concepts](../user/concepts.md).

The code has some words of its own:

| In the code | Means |
|---|---|
| model | The records of `io.descoped.dc.api.model` that a text is read into: `Specification`, its functions, requests, steps, values, logins, crawls and journeys. The engine runs the model, never the text. |
| `Worker` | One run of one model against one topic, built with `Worker.newBuilder()`. A task of the server is a worker. |
| compile | `CompiledModel.compile`: the checks of a model and the queries it runs, done once when a worker is built. |
| `Diagnostic` | One finding of the reader or the compile, with a code (`check.store-outside-items`), a severity and an address in the model (`StepAddress`). |
| slot | The place of one item in the stream (`Slot`), or of a record of the page topic (`RecordSlot`). The one writer releases the slots in the source's order. |
| [page mark](../glossary.md#page-mark) | What says where a feed is: the mark of the record of a complete page in `<topic>-pages`, from which a later run resumes. |
| commit record | What a crawl writes to `<topic>-pages` when a batch of 16 entries is complete (`CommitRecord`, its mark's fields `CrawlMark`). |
| [listing](../glossary.md#listing) | An `items` step as a run reaches it, with a key of its call path (`Listing`); it writes a `pass` record before its first entry, a `page` record after each page a feed keeps, and an `end` record after its last entry. |
| record | A message of `<topic>-pages`, in layout 1 (`RecordPosition`, `PageTopic`): its position numbers it and names its kind and key; its mark holds its fields and the state of every key. |
| [frontier](../glossary.md#frontier) | The URLs a crawl has seen and will fetch, in order (`Frontier`). |
| walk | A connector's run (`Walk`, run by `WalkLoop`): a `pass` record before its first entry, a `walk` record at each commit of a batch, a `checkpoint` of its state and an `end` record after its last entry. |
| start run | The run of a function that starts its specification and sends its own requests: a crawl (`CrawlLoop`), a journey (`JourneyRun`, `ApiJourneyRun`) or a walk (`WalkLoop`), each a `StartRun` the engine calls. |
| login session | What a request asks of its login (`LoginSessions`): its session, and a renewal after a `401`. The logins of `auth` (`Logins`) give it. |
| [gate](../glossary.md#gate), place | The host limiter's door for one host (`Gate`); every attempt of a request takes a place at the gate of its host and gives it back. |
| provider | A class that implements a service of the plug-in API, found through `Providers`. |

## The modules

dc is one Maven reactor with the group `io.descoped.dc` and one version, which every module has. Every module with
main code is a named JPMS module, except the test harness of dc's own tests (testutils), which runs on the class
path. The integration tests and the collectors have tests only.

| Maven module | JPMS module | What it is for |
|---|---|---|
| `data-collector-project` (root) | none | The parent and aggregator. Holds every dependency version as a property. |
| `data-collector-bom` | none | Manages the versions of the SDK's modules (the API, the language, `dsl-model`, core, `rawdata` and the two modules of the test kit) and of safe-buffers, and nothing else. |
| `data-collector-api` | `io.descoped.dc.api` | The plug-in API: the service interfaces a plug-in implements and the plain values they take and give, the model of a specification (`model` and a package for each feature), and the checks of a model (`plan`: `ModelChecks`, `Diagnostic`, `PlanException`). Its package `internal` (`Providers`, `PluginLoader`) is exported to core, the server and the test kit's base only. |
| `data-collector-dsl` | `io.descoped.dc.dsl` | The text language, standing alone: the lexer and parser (`SpecificationParser`), the syntax tree (`syntax`), the formatter (`SpecificationFormatter`), and the tables of the language's features (`language`), with a package for each feature (`api`, `crawl`, `journey`, `auth`) that holds its table, grammar, printing and syntax records, and `connector`, the one grammar that reads every connector by its tables. It depends on the JDK alone. |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | A text read into the model (`SpecificationReader`, with a `TextPlaces` back to the text; the readers and writers of each feature are in a package of the feature, as in data-collector-dsl), a model printed as text (`SpecificationPrinter`), the feature a provider gives (`ProvidedFeatures`), and a draft from the outline of an API document (`draft`, `SpecificationDrafts`). |
| `data-collector-core` | `io.descoped.dc.core` | The engine and what an application embeds: `executor` (`Worker`, `SpecificationCheck`, `DryRun`, `DestinationCheck`) and `certificate`. Behind them, not exported: the compile, the engine every run shares (`engine`), the run of each feature in a package of its own (`api`, `crawl`, `journey`, `auth`, `connector`), the credentials, the values, the query languages `jq`, `xpath` and `regex`, the HTTP client, the host limiter. |
| `data-collector-content-store-rawdata` (`plugins/content-store-rawdata`) | `io.descoped.dc.content.rawdata` | Content store `rawdata`: content to rawdata-client topics, optionally encrypted. |
| `data-collector-content-store-discarding` (`plugins/content-store-discarding`) | `io.descoped.dc.content.discarding` | Content store `discarding`: behaves as `rawdata` does and drops the content. The default of a `Worker` built without `data.collector.content.store`. |
| `data-collector-query-css` (`plugins/query-css`) | `io.descoped.dc.query.css` | Query language `css`: CSS selectors for HTML, with jsoup. |
| `data-collector-fetcher-browser` (`plugins/fetcher-browser`) | `io.descoped.dc.fetch.browser` | Fetcher `browser`: a page rendered by Lightpanda over the Chrome DevTools Protocol, its own requests admitted by dc's host limiter, and a journey's session in Chromium. |
| `data-collector-connector-sharepoint` (`plugins/connector-sharepoint`) | `io.descoped.dc.connector.sharepoint` | Connector `sharepoint 1`: the sites of SharePoint Online through Microsoft Graph, their drives and files by delta links, lists, pages and versions, and who has access, through Graph and SharePoint's REST API. |
| `data-collector-limits-postgres` (`plugins/limits-postgres`) | `io.descoped.dc.limits.postgres` | Store of host state `postgres`: the budgets and leases of several instances of dc in PostgreSQL 18. |
| `data-collector-apidoc-odata` (`plugins/apidoc-odata`) | `io.descoped.dc.apidoc.odata` | The OData reader (`odata`): an OData CSDL XML `$metadata` read into the outline a draft is made from. |
| `data-collector-apidoc-openapi` (`plugins/apidoc-openapi`) | `io.descoped.dc.apidoc.openapi` | The OpenAPI reader (`openapi`): an OpenAPI 3.0 or 3.1 document, JSON or YAML, read into the same outline. |
| `data-collector-server-base` | `io.descoped.dc.server.base` | The Undertow application: discovery of components, services and controllers, authentication, routing, CORS, health and Prometheus metrics. |
| `data-collector-server` | `io.descoped.dc.server` | The server: plug-in layers, tasks, the check and the dry run of specifications, the language's features, the host limiter's endpoints, the store of host state, integrity check and recovery. The main class is `io.descoped.dc.server.Server`; the image's other commands are `CheckSpecifications` and `DraftSpecification`. |
| `data-collector-testutils` | none (class path) | The test harness of dc's own tests: the embedded test server, its client and authenticator, the event feed of core's and the server's tests (`EventFeed`), a site of the kit on a host of a test (`Sites`), the test fetchers `files 1` and `scripted 1`, and the test connectors `catalog 1` and `probe 1`. No plug-in's or collector's tests use it. |
| `data-collector-testkit-base` | `io.descoped.dc.testkit.base` | The part of the test kit that runs no specification: the scripted source, the host of simulated sources, an OAuth issuer, recorded answers, a simulated web site and a host with a capacity (`simulator`), keys and their certificates (`key`), the contracts of the plug-ins (`contract`), the documents of a plug-in's feature (`language`), the plug-in's boundary and its load as the server loads it (`plugin`), golden files and the golden file of a stream, a content store that refuses a publish, the captured log and the heap canary. It depends on the plug-in API and the language, not on core, and serves its sources with an HTTP/1.1 server of its own (`io.descoped.dc.testkit.http`, not exported), so no HTTP server of a library is on a plug-in's test path. |
| `data-collector-testkit` | `io.descoped.dc.testkit` | The test kit for authors of specifications and plug-ins ([The test kit](testkit.md)): it runs texts with dc against simulated sources on a host of its own, and holds the contracts of a connector (`connector`) and of a reader of API documents (`draft`). It builds on the base, and needs nothing of testutils. |
| `data-collector-simulator-<provider>` (`simulators/<provider>`) | `io.descoped.dc.simulator.<provider>` | The simulators of closed sources that the tests of more than one module need, framework of the tests on the kit's base alone: Maskinporten in its two environments (`maskinporten`), a tenant of Microsoft Entra ID's v2.0 endpoints (`entra`), an issuer of HelseID's shape (`helseid`) and a tenant of SharePoint Online as Microsoft Graph shows it (`graph`), each from the provider's public documentation and served by a case for its origins. Not published. |
| `data-collector-collectors-<name>` (`collectors/<name>`, group `io.descoped.dc.collectors`) | `io.descoped.dc.collectors.<name>.tests` (altinn3's is `io.descoped.dc.collectors.altinn.tests`, toll-tvinn's `io.descoped.dc.collectors.tolltvinn.tests`) | The collectors, each a module of tests alone on the test kit, read in its one folder: the specifications of one domain, its tests by feature, its recordings or the simulator of its source, its golden runs and its live tests ([Collectors](collectors.md)). No part of dc, not published. |
| `data-collector-integration-tests` | none (class path) | dc run as tests on the class path, with every plug-in and the test providers installed from `META-INF/services`, by feature (`io.descoped.dc.integration.engine`, `.connector`, `.signing`, `.functions`, `.query`, `.fetch`), and `SdkBoundaryTest` (`.boundary`). Not published. |
| `data-collector-coverage` | none | Build only: the reactor's coverage report, every module's classes from every module's tests, which SonarCloud imports. Not published. |

Every plug-in exports nothing: dc finds it as a provider. Every plug-in of `plugins/` is in the image.

### The folders of the repository

Each unit of the repository is read in one folder. A plug-in, a collector or a simulator has there what a reader
needs to understand it: its README or its documents, its code, its tests by feature and its golden files. Code that
units share lives in the framework (the test kit, and `simulators/` for a closed source that more than one unit's
tests need), never in another unit.

| Folder | What it holds |
|---|---|
| `data-collector-*` | dc's own modules: the API, the language, core, the server, the test kit, the test harness, the integration tests and the coverage. |
| `plugins/<kind>-<name>` | The plug-ins of this repository, each with its documents in `docs` when it adds a feature of the language ([Plug-ins](plugins.md)). |
| `simulators/<provider>` | The simulators of closed sources ([The test kit](testkit.md)). |
| `collectors/<name>` | The collectors, each with its own README; `collectors/README.md` gives an overview of them all ([Collectors](collectors.md)). |
| `examples/` | No Maven module: the compose setups (`compose/crawl`, `compose/journey`), the plug-in template (`plugin-template`, the query language `lines` written as an outsider writes one) and an application that embeds dc (`embedding`). CI builds the last two against the SDK the build installed. |
| `editors/vscode` | The VS Code extension of the language, built with Node and pnpm ([The build](build.md#the-vs-code-extension)). |
| `docs/` | The documentation in Markdown, which the site shows; `docs/language` holds the documents of dc's own features. |
| `site/` | The documentation site ([The build](build.md#the-documentation-site)). |

### How the modules depend on each other

Solid arrows are `requires` in `module-info.java`, the label `transitive` where it is `requires transitive`. Dashed
arrows are dependencies in the POM that no module requires: the server's and the test kit's `runtime` dependencies,
which dc finds as providers through the `uses` of the API module, and the dependencies of the test harness, the
integration tests and the collectors. Every plug-in requires the API alone of dc's modules.

```mermaid
flowchart BT
    api["api<br/>io.descoped.dc.api"]
    dsl["dsl<br/>io.descoped.dc.dsl"]
    dslmodel["dsl-model<br/>io.descoped.dc.dsl.model"]
    core["core<br/>io.descoped.dc.core"]
    subgraph plugins["plugins/"]
        direction LR
        rawdata["content-store-rawdata"]
        discarding["content-store-discarding"]
        css["query-css"]
        browser["fetcher-browser"]
        sharepoint["connector-sharepoint"]
        postgres["limits-postgres"]
        odata["apidoc-odata"]
        openapi["apidoc-openapi"]
    end
    base["server-base<br/>io.descoped.dc.server.base"]
    server["server<br/>io.descoped.dc.server"]
    testkitbase["testkit-base<br/>io.descoped.dc.testkit.base"]
    simulators["simulators/*<br/>io.descoped.dc.simulator.*"]
    testkit["testkit<br/>io.descoped.dc.testkit"]
    testutils["testutils (class path)"]
    collectors["collectors/*"]
    integration["integration-tests"]
    dslmodel -->|transitive| api
    dslmodel -->|transitive| dsl
    core -->|transitive| api
    core -->|transitive| dsl
    core --> dslmodel
    plugins --> api
    base -->|transitive| api
    server -->|transitive| core
    server -->|transitive| base
    server --> dsl
    server --> dslmodel
    server -.->|runtime| plugins
    testkitbase -->|transitive| api
    testkitbase --> dsl
    testkitbase --> dslmodel
    simulators -->|transitive| testkitbase
    testkit -->|transitive| testkitbase
    testkit --> core
    testkit --> dsl
    testkit --> dslmodel
    testkit -.->|runtime| rawdata
    testutils -.-> base
    testutils -.-> testkitbase
    collectors -.-> testkit
    collectors -.-> simulators
    collectors -.->|test| discarding
    collectors -.->|test| odata
    collectors -.->|test| openapi
    integration -.-> server
    integration -.-> testkit
    integration -.-> testutils
    style core fill:#dbeafe,stroke:#2563eb,color:#0f172a
    style api fill:#dcfce7,stroke:#16a34a,color:#0f172a
    linkStyle default stroke:#64748b,stroke-width:2px
```

- The plug-in API depends on no dc module. It uses SLF4J and Jackson's databind inside itself, and no type of either
  is in an exported signature (`PluginApiTest`).
- The language, `data-collector-dsl`, requires nothing but `java.base`. `data-collector-dsl-model` joins it to the
  model: it requires both the language and the API transitively.
- Core requires the API and the language transitively (`EmbeddingApiTest` holds that it requires no other module so),
  and `dsl-model` plainly, for the feature each provider gives (`ProvidedFeatures`). It provides the query languages
  `jq`, `xpath` and `regex` and the Prometheus engine observer. Its exported packages are `executor` and
  `certificate` (stable, held by `EmbeddingApiTest`); `health`, `http`, `language`, `observer`, `security` and `util`
  are exported to the server only.
- Each plug-in (`rawdata`, `discarding`, `css`, `browser`, `postgres`, `sharepoint`, `odata`, `openapi`) requires the
  API and no other dc module, and exports nothing: dc finds it as a provider. Its tests depend on the test kit alone:
  `css`, `discarding`, `rawdata`, `browser` and `postgres` on `data-collector-testkit-base`, which holds the contract
  of their kind; `sharepoint`, `odata` and `openapi` on `data-collector-testkit` too, which runs a text on dc's engine
  and holds the contracts of a connector and a reader. `sharepoint`'s tests also use the simulators of Microsoft
  Graph and Entra ID. No plug-in's tests name a class of core or testutils: each plug-in's own test holds it
  (`PluginBoundary`), and `SdkBoundaryTest` holds that every plug-in has that test.
- The tests of `css`, `discarding`, `sharepoint`, `odata` and `openapi` are a module of their own
  (`src/test/java/module-info.java`) on the module path, so a class of the engine does not compile there. Those of
  `rawdata`, `browser` and `postgres` test package-private code and run in patch mode.
- The server requires core and the application transitively, and the language and `dsl-model` plainly. Every plug-in of
  `plugins/` is on its module path at run time, with the rawdata providers (`filesystem`, `gcs`, `s3`, `postgres`) and
  the secrets providers (`safe-configuration`, `mounted`, `google-secret-manager`, `aws-secrets-manager`); an operator
  adds the plug-ins of others in `/opt/dc/plugins`.
- A simulator requires of dc the kit's base, transitively, and through it the API, and nothing else
  (`SdkBoundaryTest`). A collector's tests require the test kit and a simulator where they need one, and may take
  dc's plug-ins in test scope (`brreg` the content store `discarding`, `graph` and `confluence` a reader of API
  documents).
- Core's tests use `testutils`, `testkit-base`, the simulators of Maskinporten, Entra ID and HelseID, both content
  stores and `css`. Core compiles the test kit's sources into its own test classes, so the kit can only use what
  core's tests have. That is why the kit has a base that depends on no engine: the plug-ins core's tests use (`css`,
  `rawdata`, `discarding`) test with the base, and a test dependency of theirs on the kit, which depends on core,
  would be a cycle of the reactor.
- `data-collector-integration-tests` is built after every module but the coverage. It has every module of the reactor
  on its test path, the collectors among them, for `SdkBoundaryTest`.
- The plug-in template and the embedding example are no modules of the reactor: CI builds each as someone outside
  the repository builds it, against the version of dc the reactor builds ([Plug-ins](plugins.md),
  [Embedding dc](embedding.md)).

The Descoped libraries the modules require are service-provider-api (`io.descoped.service.provider.api`: core,
`rawdata`, server-base), secrets-client (`io.descoped.secrets.api`: core, `rawdata`, `postgres`, server-base),
safe-buffers (`io.descoped.safe`, guarded memory: core, `rawdata`, `postgres`, server-base), rawdata-client
(`io.descoped.rawdata.api`: `rawdata`), encryption-util (`rawdata`) and dynamic-configuration
(`io.descoped.dynamic.config`: server-base and the server, transitively).

## The path of a specification

This is the way a text takes from the body of `PUT /tasks` to messages on a topic. The same path, without the
server, is what an application runs when it embeds dc.

```mermaid
flowchart TB
    text[["the text of a specification"]]
    subgraph read["data-collector-dsl and dsl-model"]
        direction TB
        parse["SpecificationParser<br/>syntax tree, syntax.*"]
        reader["SpecificationReader<br/>the model, model.*, TextPlaces"]
        parse --> reader
    end
    subgraph compile["data-collector-core: the compile"]
        direction TB
        spec["ModelFeatures<br/>the uses line, spec.*"]
        checks["ModelChecks and each feature's checks<br/>check.*, auth.*, limits.*, crawl.*, journey.*, connector.*"]
        limits["ModelLimits<br/>lower.*"]
        texts["ModelTexts<br/>queries, calls, signers, fetchers"]
        vars["ModelVariables<br/>variable.*"]
        spec --> checks --> limits --> texts --> vars
    end
    subgraph run["data-collector-core: the run"]
        direction TB
        worker["Worker.run<br/>opens the topics, reads what is committed"]
        engine["ModelEngine<br/>Functions, FeedLoop or a StartRun:<br/>CrawlLoop, JourneyRun, ApiJourneyRun, WalkLoop"]
        worker --> engine
        engine --> sender["RequestSender<br/>login, signer, gate of the host, address guard"]
        sender --> fetcher["http or a plug-in fetcher"]
        engine --> writer["StreamWriter<br/>the one writer, slots in the source's order"]
    end
    store["ContentStore<br/>rawdata or discarding"]
    topic[("topic<br/>one message per position")]
    pages[("topic-pages<br/>the records of listings, crawls, journeys and walks")]
    text --> parse
    reader --> spec
    vars --> worker
    writer --> store
    store --> topic
    store --> pages
    style text fill:#fef9c3,stroke:#ca8a04,color:#0f172a
    linkStyle default stroke:#64748b,stroke-width:2px
```

1. **The text is parsed.** `SpecificationParser.parse(file, text)` reads the text with a hand-written lexer and a
   recursive descent parser into a syntax tree that keeps the comments and blank lines. The parser reads the core of
   the language and hands each line to the grammar of the feature that owns its word (`ApiGrammar`, `CrawlGrammar`,
   `JourneyGrammar`, `AuthGrammar`, and `ConnectorGrammar`, which reads every connector by its tables). A mistake is
   a `SyntaxDiagnostic` with a `syntax.*` code.
2. **The tree becomes the model.** `SpecificationReader.read(file, text, language)` parses the text and turns the
   tree into the records of `io.descoped.dc.api.model`. The server reads in the language of every feature dc has,
   its plug-ins' among them (`SpecificationCheck.language()`); `read(file, text)` reads in the built-in features
   alone. The first function is the start function. What the model cannot hold is a `Diagnostic` with a `model.*`
   code. The `TextPlaces` it gives finds the place in the text of each function, login, step and field, by its
   `StepAddress`.
3. **The model is compiled.** `SpecificationCheck.of(model, parameters)` runs `CompiledModel.compile`, which has five
   steps. A step runs only when the steps before it found no error, so an early error hides what a later step would
   find:
   1. conformance to the `uses` line (`ModelFeatures`, `spec.*`): each feature is one dc has, in a version it reads;
   2. the checks of the model (`ModelChecks`, `check.*`, `auth.*` and `limits.*`), and those of each feature, in its
      package of core: of a crawl (`CrawlChecks`, `crawl.*`), of what a feed carries (`CarryChecks`, `check.*`), of
      a journey (`JourneyChecks`, `journey.*`) and of a connector (`ConnectorChecks`, `connector.*`, with the
      connector's own check of what its block wrote);
   3. the limits of dc (`ModelLimits`, `lower.*`);
   4. the queries a run evaluates, each compiled by its language, and the calls of functions, the signers and the
      fetchers, each checked against the providers (`ModelTexts`, `query.*`, `function.*`, `signer.*`, `fetch.*`);
   5. the names each value reads, each where it is read (`ModelVariables`, `variable.*`).

   The compile is a pure function of the model and the providers dc has. It loads nothing by a name the text gives.
4. **The worker is built.** `Worker.newBuilder().specification(model)...build()` runs the same check and refuses a
   model with an error, so a model `SpecificationCheck` accepts is never refused by `build()` for a diagnostic. It
   also resolves what the check does not: a processor, a certificate bundle, the values of the parameters, the
   content store and the topic.
5. **The worker runs.** `Worker.run()` (or `runAsync()`, on a thread of its own) opens the producers of the topic,
   then reads what an earlier run committed (`TopicState`), then runs `ModelEngine` (in `executor`), which puts the
   run together from the packages of the features. The engine runs the start function: a request or a feed with its
   steps (`Functions`, a feed in `FeedLoop`), or a start run (`StartRun`) that sends its own requests: a crawl in
   `CrawlLoop`, a journey in `JourneyRun` (in a browser) or `ApiJourneyRun` (by requests, whose last answer api's
   steps then read), or a connector's walk in `WalkLoop`. Each request goes through `RequestSender`: its login (asked
   through `LoginSessions`), its signer, its place at the gate of its host, the address guard on every hop, and the
   fetcher (`http`, or the plug-in fetcher `fetch with` names).
6. **The stream is written.** Every item gets a slot in `StreamWriter`, in the order its page gives the items. What
   an item stores is buffered in the content store at its position at once. A slot is released when it and every
   slot before it are done, and the released slots go to the store in one `publish`. A feed's complete page goes to
   `<topic>-pages` with its page mark; a crawl's complete batch with its commit record; a journey by requests writes a
   record after each answer, and a walk a record at each commit and a checkpoint of its state.
7. **The run ends.** When the engine returns, nothing of the run still runs. The worker tells the observers the
   outcome, closes the HTTP client and the credentials, discards what was buffered and not published, and closes the
   topics.

The check can be run on its own. The image has a command that reads a file and runs steps 1 to 3, with no server and
no topic. A text whose URL reads a name it does not have:

```dc
specification broken "a mistake" {
  uses api 1, jq 1
  topic "broken"

  get page "https://example.test/${missing}" {
    items jq '.[]' key jq '.id' {
      store item
    }
  }
}
```

This uses the debug image built from the repository, tagged `data-collector:debug`
([The server](server.md#the-images-build)):

```console
$ docker run --rm -v "$PWD/broken.dc:/spec.dc:ro" --entrypoint java data-collector:debug @/opt/dc/check.args /spec.dc
/spec.dc: ERROR variable.unset page (url) at /spec.dc:5:12: The variable missing is read by the URL of the request page: a function sees the parameters of the specification and its own, its paging value in a feed, and the key and the variables of an item; nothing of its caller
```

The command ends with exit code 1. Without the `items` block the same text gives `check.store-outside-items`
instead, from step 2, and the variable is never checked:

```console
$ docker run --rm -v "$PWD/broken.dc:/spec.dc:ro" --entrypoint java data-collector:debug @/opt/dc/check.args /spec.dc
/spec.dc: ERROR check.store-outside-items page#0 at /spec.dc:6:5: A store step is reached outside any items step on this call path, so it has no item to store for
```

The image has one more command, which drafts a specification from an API document with a reader of API documents
(`DraftSpecification`, [Drafting from an API document](../user/drafts.md)). [The engine](engine.md) has the compile, the
engine, feeds, crawls, logins, the host limiter and the HTTP client in detail; [the language in code](language.md) has
the parser, the reader and the printer.

## The server around it

The server is the engine behind HTTP. `Server.main` builds the configuration (the class path's
`application-defaults.properties`, then `/conf/application-defaults.properties`, `/conf/application.properties`,
`/conf/application-override.properties`, environment variables with the prefix `DC_`, and system properties), loads
the plug-ins (`Plugins.load(configuration).install()`) before anything looks a provider up, and starts the
`UndertowApplication`.

`UndertowApplication` (data-collector-server-base) reads the files `META-INF/services/<interface>` of three
extension points, `Component`, `Service` and `Controller`, and makes each class it finds with the first public
constructor whose parameters it has (`InjectionParameters`). It chooses the authenticator `bearer`
(`BearerTokenAuthenticator`); every endpoint requires it. `DispatchController` gives a request to the controller of
its first path segment, and answers `/ping` itself.

| Kind | Classes of the server |
|---|---|
| Component | `BusinessSSLResourceComponent`, `ContentStoreComponent`, `RecoveryContentStoreComponent`, `HostStateComponent` |
| Service | `WorkerService`, `TopicDumpService`, `IntegrityCheckService`, `RecoveryService` |
| Controller | `TaskController` (`/tasks`), `SpecificationController` (`/specifications`), `LanguageController` (`/language`), `LimitsController` (`/limits`), `IntegrityCheckController` (`/check-integrity`), `RecoveryController` (`/recovery`) |

server-base adds `HealthController` (`/health`) and `MetricsController` (`/metrics`). A task takes the path above:
`TaskController` reads the body off the I/O thread, `SpecificationBody` reads and checks it and gives each
diagnostic its place in the text, and `WorkerService` builds the worker, which its `WorkManager` runs with
`runAsync()`. One topic has one task at a time. The server's tasks share one content store and one host limiter,
whose state is kept in the store of host state (`local`, in LMDB, unless `data.collector.limits.store` names a
provider).

[The server](server.md) has the application, its components and controllers, the plug-in layers and the image; every
endpoint is in [the REST API](../user/rest-api.md).

## The ideas that hold the code together

### A specification is a value, checked before it runs

The text is read into records, and the records are checked and compiled before anything is sent. A run never meets
a word it does not know, a query that does not compile or a name that is not set. Every finding is a `Diagnostic`
with a code and an address in the model, which the server turns into a place in the text. The engine runs the model
and nothing else: there is no expression language, no class named in a text is loaded, and nothing in a text runs
code but the query languages and the functions of the providers a deployment installs.

### A core and versioned features, as data

The language is a core (`core 1`) and features (`api 1`, `crawl 1`, `journey 1`, `auth 1`, and one for each query
language, each provider of functions or signers, each fetcher and each connector). Every word is declared as data in
the tables of `CoreFeature` (`io.descoped.dc.dsl.language`) and of `ApiFeature`, `CrawlFeature`, `JourneyFeature`
and `AuthFeature` (each in the package of its feature). A connector gives its words as data too
(`ConnectorProvider.grammar()`), which `ConnectorTables` (data-collector-dsl-model) turns into the tables of its
feature. The parser, the conformance check and the documents of the language all read the same tables: each
feature's JSON document in `docs/language/<name>-<version>.json` (a plug-in's in its module's `docs`) and the tables
of its Markdown document are written from them, and `LanguageDocumentsTest` holds them to it. A feature may build on
another and take its words into its blocks (`auth` takes `api`'s request words); the word stays its owner's.
[The language in code](language.md) has the detail.

### One writer of the stream

The stream has guarantees that no plug-in, thread or timing can break: one message per position, in the source's
order, each position once, also after a resume, and nothing after a refused publish. `StreamWriter` is the one
writer: nothing else of the engine calls a method of the content store that writes. A record of `<topic>-pages` (a
listing's `pass`, a feed's `page`, a listing's `end`, a crawl's commit record, a journey's record or a walk's record)
is a slot of the writer like an entry (`RecordSlot`), written in the stream's order. A feed keeps a page in
`<topic>-pages` only when it is complete, and no entry of a page is published before the record of the page before
it, so the topic is never more than one page past its last record, the open page. A later run resumes each listing by
its own records (`TopicState`, `Listing`). A crawl does the same with batches of 16 and commit records, a journey by
requests with a record after each answer, and a connector's walk with the batches it commits and its checkpoints.
[The engine](engine.md) has resume, the crawl's frontier and the walk; [the concepts](../user/concepts.md) have the
guarantees as a user meets them.

### Structured concurrency on virtual threads

A run is a tree of task groups. The start function runs in one, and every page and item runs on a virtual thread of
a group under it (`TaskGroup`, over `StructuredTaskScope`). A stop or a failure cancels everything the run started,
and when `ModelEngine.run()` returns, nothing of the run still runs. How many items work at once is
`data.collector.worker.threads` (by default the processors plus two). Long work and work that waits never runs on the
JVM's common pool; main code that uses `CompletableFuture.supplyAsync` or `runAsync` names its executor
(`OwnThread`).

### Every request through the gate of its host

Every attempt of every request takes a place at the `Gate` of its host, and gives it back; a request a fetcher makes
of its own (a page's script in the `browser` fetcher, `FetcherContext.admit`) runs under the place of its page at the
page's host, where the controller is told its outcome but not its latency (`Sample.timed`), and takes a place at
another host. The host's `Controller` decides how many attempts run at once, their spacing, a pause and a block,
from each answer's `Outcome`. A text can set caps, a budget of the host's units, the cost of a request and signals
for a host in its `limits` blocks, and the runs on one host share them. What the limiter learns is kept in a
`HostStateStore`. Instances that share a store share each host's budget by [leases](../glossary.md#lease), and its
units by the [allotments](../glossary.md#allotment) their leases carry (`Allotments`). dc
follows redirects itself, one hop at a time, each at its own host's gate, through the address guard, with only the
credentials bound to the hop's origin. [The engine](engine.md) has the gates, controllers, leases and redirects.

### Providers in one place

dc finds every provider of its plug-in API through `io.descoped.dc.api.internal.Providers`: its own, in the boot layer
and on the class path, and those of the plug-ins the server loads from `data.collector.plugins.directory`, each folder
in a module layer of its own. The API module declares `uses` for the ten services (`ProcessorProvider`,
`ConnectorProvider`, `ContentStoreProvider`, `ApiDocumentReader`, `FetcherProvider`, `FunctionProvider`,
`HostStateStoreProvider`, `EngineObserver`, `QueryLanguage`, `SignerProvider`). `PluginLoader`, in the same package,
makes and checks every provider of every plug-in before the server installs any, so the server starts with all of them
or none, and the test kit's `PluginCheck` loads a plug-in under test with it. A provider found by its name (a content
store, a store of host state) has a cheap constructor and `name()`, and one that fails to load stops the choice.
[The SDK](sdk.md) and [plug-ins](plugins.md) have the detail.

### Secrets stay in guarded memory

A secret is read with secrets-client into guarded native memory, used inside a callback and closed. It never goes
into the configuration, a variable of the run, the stream, a page mark, a query, a log or a dry run's answer. A value
that reads a secret is kept unfilled (`SecretText`) until a request is made, and the request is checked against the
origins the secret is bound to. Where a secret must pass the heap, dc copies it as late as it can and wipes the
arrays it owns ([Secrets in memory](#secrets-in-memory)).

## The rules a change keeps

These are the rules of dc. New and changed code meets them.

- **JDK 27, and its preview APIs in one class.** dc is built for, tested on and runs on JDK 27 only
  (`maven.compiler.release` 27). Preview features are on everywhere (`--enable-preview` for javac, Javadoc, every
  test JVM, the server and the image) for structured concurrency. A preview API is used only in
  `io.descoped.dc.core.engine.TaskGroup`, which names `StructuredTaskScope` by its full name with
  `@SuppressWarnings("preview")` (an import of a preview API cannot carry the suppression). The secrets client needs
  `--enable-native-access=io.descoped.safe`.
- **JPMS.** Every module with main code but testutils is a named module, and so are the tests of a collector and of the
  plug-ins that need only what the plug-in gives dc. A module whose exported API exposes another module's types
  `requires transitive` it; the plug-in API has no `requires transitive` and no type of Jackson or service-provider-api
  in an exported signature. No `requires` a module does not use, except one that only puts a module in the graph, with
  the reason beside it. A service is registered with `provides` in `module-info.java` and in `META-INF/services`. The
  application's components, services and controllers take constructor arguments, which `provides` does not allow, so
  they are listed in `META-INF/services` only.
- **Providers through `Providers` only.** No code of dc calls `ServiceLoader` for a service of the plug-in API
  anywhere else.
- **Code by feature.** The model of the API (`ModelBoundTest`), the language (`DslBoundTest`), `dsl-model`
  (`DslModelBoundTest`) and core (`CoreBoundTest`) are split by the features of the language. A feature's package
  takes only from what every feature shares and from the features it builds on. In core the rule is what a
  feature's code builds on: `journey` takes from `api` (a journey by requests runs api's steps) and from `auth` (a
  journey in a browser gives the logins their session), and the other features take from none. Core's `engine`
  names no feature: a feature's run is a `StartRun`, a login is asked through `LoginSessions`, and `ModelEngine`, in
  `executor`, puts a run together from them all.
- **Each unit in one folder.** A plug-in is under `plugins/`, a collector under `collectors/`, a simulator of a
  closed source that more than one unit's tests need under `simulators/`. Code that units share lives in the
  framework (the test kit and the simulators), never in another unit.
- **The SDK boundary.** A plug-in requires no dc module but `io.descoped.dc.api`. The plug-in API, the language,
  `dsl-model` and core require no plug-in, name no plug-in's module or package, and name no closed source of the
  collectors. `SdkBoundaryTest` reads this from the built modules' descriptors, classes and resources. Core names the
  language `css`, which a crawl's `follow links in` takes, and no class or module of it. A plug-in's and a
  collector's tests take of dc the plug-in API, the test kit and the simulators alone, and a collector's dc's
  plug-ins too (`PluginBoundary`, [The SDK](sdk.md#the-boundary)).
- **Plug-ins behave the same.** Every plug-in's tests extend the contract of its kind in
  `io.descoped.dc.testkit.contract` (data-collector-testkit-base), or a connector's in
  `io.descoped.dc.testkit.connector` and a reader's of API documents in `io.descoped.dc.testkit.draft`
  (data-collector-testkit), and pass. No package of the kit is in two artifacts. A plug-in that cannot meet a point
  says so through the contract's hook, never by skipping a test ([Plug-ins](plugins.md)).
- **One reactor, one version.** Every module inherits the root POM and is released with it. Modules depend on each other
  with `${project.version}`. Dependency versions are properties in the root POM, not `dependencyManagement`, so the BOM
  manages dc's modules only, and safe-buffers. The Descoped libraries move together: a new major of one moves all of
  them in one pull request.
- **No compatibility code.** No backward-compatibility shims, deprecated aliases, data-migration code or migration
  guides. What a change replaces is removed in the same pull request.
- **What dc collects is held, how it is said is not.** The golden runs (`*GoldenRunTest` in core, their files in
  `src/test/resources/golden`) run every specification in core's `src/test/specs` and the server's `page-test.dc`,
  and each collector's golden runs run its own, each from its text, and hold what it collects. A pull request that
  moves a golden file says why. Java names, the words of the language, configuration keys, endpoints and the layout
  of the stream may change where that makes dc simpler.
- **One form of a configuration key.** Every key dc reads is under `data.collector.`, but for the keys of the
  libraries it hands its configuration to (`rawdata.*`, `secrets.*` and a few more). A key is lower case words joined
  by `-`, and a duration is one ISO-8601 value with no unit in the key's name (`ConfigurationDuration`).
  `ConfigurationKeysTest` (the server) reads the main sources of every module the image ships and holds both.
- **Features change with their documents.** A change to a feature's words changes its JSON document and its Markdown
  tables in the same pull request; both are written from the tables, never by hand.
- **Ids are UUIDv7** (`io.descoped.dc.api.ids.TimeOrderedIds`), as rawdata-client gives messages, and they are
  ordered with `TimeOrderedIds.ORDER`, which compares the 16 bytes as unsigned numbers, never with `UUID.compareTo`.
- **Tests on simulated sources.** A test runs against sources simulated on loopback, and no test needs a closed
  source. A test that calls a real public API is tagged `live` and runs apart ([The build](build.md#live-tests)).
- **Lint.** `-Xlint:all -Werror` and Javadoc doclint `all` with warnings as errors, except `-classfile` and
  `-this-escape`. No annotation processor runs (`-proc:none`). A module lists in `lint.exclusions` what it cannot
  change, with the reason, and nothing is added to the lists ([The build](build.md)).
- **The latest stable version** of every library, plugin, action, base image and engine, except where a rule holds
  one back. Old code and configuration are removed, not carried along.
- **A release is the jars on maven.descoped.io and the image on Docker Hub.** The jars of every published module go
  to `https://maven.descoped.io/releases/` (Descoped's AWS CodeArtifact), never to Maven Central. The image,
  `descoped/data-collector`, is how the server and the plug-ins it ships are run. A release is made only on the
  owner's word, from `master`, by `release.yml` ([Releasing](../releasing.md)).
  SNAPSHOTs go to `https://maven.descoped.io/` from CI only, and the POM has no `<distributionManagement>`
  ([The build](build.md#snapshots)).
- **Nothing from a private code base.** The repository is public; nothing in it names or copies a private one.

The security rules, in summary. [Security](../user/security.md) has what the operator sets.

- **Credentials go only where they are bound.** A source's headers and signer go to the origin of its URL; a login's
  headers to its origin and the origins it lists with `for`; an `oauth` login's grant and client proof only to the
  https token endpoint of an issuer the operator bound the credential to; a `secret '...'` and a signer's `key` only
  to the origins `data.collector.credentials.<name>.origins` binds. A secret bound to no origin refuses the run. A
  request with a login to another origin fails before it is sent, and a redirect carries a credential only to an
  origin it is bound to. A connector's walk sends its requests through dc, which adds the login: the walk never sees
  a credential, and a header of its own that would carry one is refused (`connector.header`).
- **The address guard.** dc reaches no loopback, private, link-local, shared or metadata address for a host the text
  does not write (`AddressGuard`, on every hop), and a written host never reaches a metadata address. The guard's
  resolver is never public.
- **Nothing secret is shown.** Secrets, `Authorization` headers, configuration values and what a login gives never
  reach logs, exception messages, health, manifests or a dry run's answer. A query language's failure at run time
  never shows the document it read (`QueryException`); a query that does not compile is reported (`query.syntax`)
  with its own text and the language's words about it, and nothing of a run. A redirect to
  another origin than the request's is stored and shown by its origin alone, a pre-signed download's signature being a
  credential while it lasts; a crawl keeps its final URL whole, as the document's identity (`RedirectsTest`,
  `CrawlRunTest`).
- **Secrets in guarded memory.** Secret values are read into guarded memory, used inside a callback and closed. A
  text that may hold a secret is put together in a `WipedText`, never a `StringBuilder`. A change to the path of a
  secret changes the table of [Secrets in memory](#secrets-in-memory).
- **No spliced identifiers.** Topic names and positions are validated and never joined into file paths, SQL or
  object names.
- **Fail closed.** Encryption fails closed when a key or a secret is missing; a store of host state or a plug-in
  that cannot be loaded stops the start. Every server endpoint requires authentication, and CORS and JMX are off by
  default. TLS chains are verified.

## The odd behaviours the engine keeps

The engine does these on purpose for now. Each is held by a test, tagged `@Tag("odd")` in data-collector-core's tests
where it is one test. One that is removed goes from this list and gets an entry in `CHANGELOG.md`.

| Behaviour | Held by |
|---|---|
| A position that comes twice, in a page or on a later page, is published twice, each with its own item. | `EngineEdgePinsTest.thatAPositionTwiceInAPageIsPublishedTwice`, `StorePinsTest.thatAPositionAgainOnALaterPageIsPublishedAgain` |
| On the open page, an entry the source puts before the last committed entry is taken as committed and never written, though no run wrote it. A feed's last page and a list read again after they ended skip exactly the positions they released (up to their last entry past 10,000). | `CommittedPositionsPinsTest.thatANewEntryBeforeTheEntryMarkOfTheOpenPageIsNeverWritten` |
| A listing that a feed's page calls outside its `items` step runs once for each page on one call path, so its pages share one key: a later run that lists one of them again skips by the records of the last one, and may write entries of the others again. No example has the shape. | `ListingResumeTest` (the shapes it holds), the made-up listings of `GeneratedCasesTest` |
| The entry limit (task setting `limit`) counts each item and each page after the first, so a limit of 26 on pages of 10 writes 24 entries and a limit of 30 writes 28. | `StopPinsTest.thatALimitOf26WritesTwentyFourEntries`, `StopPinsTest.thatALimitOf30WritesTwentyEightEntries`, `IterationLimitPinsTest`, `ItemsFanOutTest.thatEachWorkerCountsItsOwnIterations` |
| What a `store` stores depends on the path to it: an item in `items` stores itself with its state; a `store` under a call stores the function's response and drops the state; a `store` in an `each` without a call stores the page as the source sent it. | `StorePinsTest.thatAStoreUnderACallDropsItsState`, `StorePinsTest.thatAStoreInAnEachWithoutACallStoresThePage`, `StorePinsTest.thatAStoreInAFeedStoresTheItem` |
| A request under a `get` with `retry while` follows the rule too. | `InheritedRetryPinsTest.thatAGetUnderAGetWithRetryWhileFollowsTheRuleToo` |
| `retry while` has no limit: while the source answers its status, the request is sent again. | `RequestStatusPinsTest.thatRetryWhileAsksAgainWithoutALimit` |
| The wait between attempts also follows the last failed attempt, before the run fails. | `RequestStatusPinsTest.thatTheEngineWaits150MillisecondsAfterEachFailedAttemptTheLastToo` |
| A filled URL that is not a URI fails the step at once, with no attempt; the failure names the place, not the URL. | `ErrorPinsTest.thatAnInvalidUrlFailsAtOnceWithoutARequest` |
| jq needs an object at the top of a document: a split of a page that is an array fails. | `ErrorPinsTest.thatAJqSplitOfAnArrayFails` |
| An XPath query that finds nothing fails, where jq gives null: a `next` in XPath that finds nothing fails the page instead of ending the feed. An XPath value is the text of its first node, and an expression that is not a node set fails. | `ErrorPinsTest.thatAnXPathNextThatFindsNothingFailsThePage`, `QueryPinsTest.thatAnXPathQueryGivesTheTextOfItsFirstNode` |
| `json-items` and `xml-items` in a request that is not a `get` fail the run with `NoSuchElementException`: only a `get` streams its body. | `RequestBodyPinsTest.thatJsonItemsInAPostFailsTheRun` (`json-items`; `xml-items` has no test) |
| The manifest's correlation id is an empty text. | `StorePinsTest.thatAStoreUnderACallDropsItsState` |
| A form body's filled values are not URL-encoded, so a space, `&` or `=` in a value is sent raw. | `StepKindPinsTest.thatAFormBodyAndAMultipartBodyAreFilledIn` |
| A multipart body drops the charset a part names (its text is sent in UTF-8), and a file part has no `Content-Type`. | `RequestPinsTest.thatAMultipartBodyFillsItsPartsAndDropsTheirCharset`, `StepKindPinsTest.thatAFormBodyAndAMultipartBodyAreFilledIn` |
| Only a `get` that fails is told as a failed step (`operationFailed`, `dc_client_request_failure`); a `post`, `put` or `delete` is not. | `EngineObserverMetricsTest.thatAFailedPostPutOrDeleteIsNotCountedAsAFailedStep` |
| A `get` is told as failed when its request fails or a step on its own thread fails, so a `get` whose call fails is told as well as the `get` it called; the failure of one of its items is not its own. | `EngineEventsPinsTest`, `EngineObserverMetricsTest.thatAFailedGetIsCounted` (the request only) |
| A failure or a stop inside a feed is wrapped in one `CompletionException`; outside a feed it is not. | `ItemsFanOutTest.thatAFailingEntryFailsThePagination`, `StopPinsTest.thatAStopOfAStreamedItemIsCanceled`, `StopPinsTest.thatAStopOfAFeedCalledFromAFunctionIsCanceled` |
| An item stream waits for its items at each thousand, and a split by a query at each `data.collector.worker.item-batch` when it is set. | `ConcurrencyPinsTest.thatJsonItemsWaitsForEachThousandItems`, `ItemsFanOutTest.thatBufferedFanOutWaitsAtEachThreshold` |
| A run's status is decided before its topics close: a close that then throws makes the run throw, but the observers and health heard `COMPLETED`. A discard that fails at the end still closes both topics. | `EngineEventsPinsTest.thatARunWhoseTopicFailsToCloseIsHeardAsCompletedAndThrows`, `EngineEventsPinsTest.thatARunWhoseDiscardFailsStillClosesItsTopics` |
| A worker that is built and not run has made its HTTP client and starts no thread. | `LeftBehindPinsTest.thatAWorkerBuiltAndNotRunStartsNoThread` |
| A JWT bearer grant holds exactly the claims the issuer lists, and its token request is a form of `grant_type` and the assertion, with no `Authorization` header. | `JwtGrantPinsTest.thatTheGrantIsSignedWithTheBundleAndHoldsDigdirsClaimsOnly`, `SigningPinsTest.thatTheTokenRequestIsAFormOfTheGrantTypeAndTheAssertion`, `SigningPinsTest.thatTheGrantHoldsTheLinesOfTheLoginFilledIn` |
| A crawl's resume counts an entry it fetches again and does not write by its new fetch, so the failed entries in a row count on across the resume. | `GeneratedCasesTest` (the made-up crawls, held to `CrawlOracle`) |

## Content stores

A content store is a provider of `ContentStoreProvider`. Its `name()` is the name `data.collector.content.store` chooses
it by, and `ContentStoreProvider.open(name, configuration)` finds the one provider with that name, checks the keys it
requires and initializes it. `ContentStoreProvider.openBeside(name, purpose, configuration)` opens a second store on the
same storage in the same process, as the server's recovery does, with what the two may not share kept apart (`rawdata`'s
`local-temp-folder`). Both content stores extend `BufferingContentStore` (data-collector-api), which holds what stores
do the same way: the buffers, the manifest (`manifest.json`, one entry per content), the page topic (`<topic>-pages`),
the limits (`ContentStoreLimits`: a position of at most `rawdata.limits.max-position-bytes`, 2000 bytes, and a write of
at most `rawdata.limits.max-publish-bytes`, 256 MiB) and the rule of topic names (`ContentTopics`). The limits and the
topic name rule are rawdata-client's.

Every content store behaves the same from the caller's view. `ContentStoreContract` (data-collector-testkit-base) is the
test of it, and each content store's tests extend it. A caller can tell the stores apart only by what the contract's
hooks let a store say of itself: whether it keeps the content (`keepsContent`), whether its last positions outlive
the store (`keepsPositionsAfterClose`), and whether it encrypts (`encrypts`). A difference a caller can see is in this
table or it is a defect; a provider gets no limit or feature of its own.

| | `rawdata` | `discarding` |
|---|---|---|
| Content | Written, one message per published position, with every content key buffered for it and its manifest. | Dropped: no last message, and a consumer receives nothing. |
| Last positions | In the topic, so they outlive the store (with rawdata-client's `memory` provider, for as long as its client lives). | In memory, gone with the store. |
| Message ids | UUIDv7, as rawdata-client gives them. | None: there is no message. |
| Encryption | Optional, with the keys `data.collector.content.rawdata.encryption.keys` names. The stored lengths, and so the sizes the limits and the monitor count, are then more than the lengths given. | None. |
| Required configuration | `rawdata.client.provider`. | None. |
| Reading a topic back (`read`) | Gives each message's contents, decrypted: from the first message to a position, or, with each message's id, between two message ids. | Fails: no message comes, so a crawl resumes and recrawls only from a store that keeps content. |
| The last message (`last`) | Gives the topic's last message, decrypted, as soon as the publish returns. | None: every topic is empty, so a run on it starts from nothing. |

The server's image ships `rawdata`, its default (`data.collector.content.store=rawdata`), and `discarding`, which does
nothing unless an operator names it. `discarding` is the default of a `Worker` built without
`data.collector.content.store`, which tests use. A record dc writes itself, such as a crawl's commit record, has no
request: its manifest entry has the resource type `record` and no URL, kind or HTTP info. [Plug-ins](plugins.md) tells
how to write a content store; [Security](../user/security.md) has the encryption of content.

## Secrets in memory

A secret dc reads from a secrets provider is in guarded native memory, outside the Java heap, until dc reads it inside a
callback. Java's HTTP client and TLS take a header and a URL as a `String` and a body as bytes, so a secret that goes
into a request is on the heap for a while. dc copies it as late as it can and wipes the arrays that are its own once
they are used. It cannot wipe the rest. `SecretsWipedTest` (data-collector-core) holds what dc wipes, with a heap canary
that the refresh token a secrets provider holds is on no part of the heap of the JVM whose login sends it, and
`JourneyOAuthTest` (data-collector-integration-tests, where a journey runs) what a login of the authorization code grant
wipes.

A `String` cannot be overwritten. It is garbage once nothing refers to it, and its characters stay in memory until
the memory is used again; a copying collector may leave a copy behind too. The JDK and the libraries make copies dc
cannot reach: `java.net.http` holds the headers and the URL of a request as `String`s (a body dc makes as bytes it
sends as it is, with no copy, through `RequestBodies.InPlace`: in plain HTTP the JDK copies it into native memory,
outside the heap, to write it; a multipart body's publisher keeps copies of its parts) and reads an answer into buffers
of its own; TLS encrypts and decrypts through buffers on the heap; a compressed answer is decoded through buffers of
the decoder; Jackson, which reads a token endpoint's answer and jq's input, makes a `String` of each value and reuses
its parse buffers without wiping them. A heap dump, `/proc/<pid>/mem` or an out-of-memory dump of a server with a run
in progress, or soon after one, can therefore hold what the table says is on the heap. A client that proves itself
with a key (`client key`, `client certificate`, `client tls`) sends no client secret, and a token bound with
`bind dpop` or `bind tls` is of no use to whoever reads it.

| Secret | Outside the heap | On the heap, wiped by dc | On the heap, not wiped, until it is garbage |
|---|---|---|---|
| A secret a journey types (`type ... from secret`) | Read into guarded memory for its step (`TypedSecret`), typed from a workspace of guarded memory over a connection of its own (`TypingConnection`), and closed when the step ends. | | None, unless the login page copies it into a cookie or into the page after the login, which dc reads. |
| A `secret '...'` value | Read into guarded memory each time a text is filled in, and closed at once. | The array a text is put together in (`WipedText`), and the one it is encoded in; the bytes of a body that reads it, which `java.net.http` sends with no copy of its own, when its request is over (every attempt and redirect). | In a URL or a header, `String`s of the request until the request is over; the manifest, the logs and `/health` show the URL with what the secret wrote masked (`Values.fillStored`, `RequestSender.Prepared`). In a header of a login by requests, the session's header, until the login is renewed or the run ends. Given to a signer or a function, the plug-in's `String` and what it makes of it. In a multipart body, the publisher's parts. |
| A client secret (`client secret`) | Opened for each attempt of a token request, held until the token request is over (to mask an error's description), then closed. | The arrays `Authorization: Basic` is made in. | The `Authorization: Basic` header of the token request, a `String`, until the token request is over. |
| A refresh token | Held from the read under the lock until the token request is over and a rotated one is written, then closed; proved writable once a process by writing it back from guarded memory; a rotated one goes back through an array that is wiped. | The bytes of the token request's form, which `java.net.http` sends with no copy of its own, when the attempt is over; the bytes of the answer; the array a rotated one is written from. | None of the one the secrets provider holds, over plain HTTP (a heap canary, `SecretsWipedTest`; TLS encrypts it through buffers of its own); the rotated one as the answer's JSON gives it, a `String`, until the token request is over. |
| The authorization code of a person's login (`grant authorization code`) | | The bytes of the token request's form, when the attempt is over. | In the browser fetcher's paused event (a `String` of the protocol's message) and the URL the session hands over, which it then drops; the redirect's query parameters and the token request's form values, `String`s, until the code is exchanged. A code is used once, with the PKCE verifier. |
| The refresh token of a person's login | Held in guarded memory (`HeldToken`, made by `CredentialStore.hold`) from the token endpoint's answer until the run ends, and never written to the secrets provider; a rotated one is held the same way, and the one before closed. | The bytes of the token request's form, when the attempt is over; the bytes of each answer. | As the answer's JSON gives it, a `String`, until the token request is over. |
| The PKCE verifier, the state and the nonce of a person's login | | The bytes of the pushed request's and the token request's forms, when each attempt is over. | `String`s from the pushed request until the code is exchanged (`Logins.Authorizing`, dropped then); the state also in the pattern of the redirect the browser session holds until it is closed. |
| The ID token of a person's login | | The bytes of the token endpoint's answer, once it is read. | The `String` of the answer's JSON and its parsed claims, until it is checked. |
| The access token of an `oauth` login | | The bytes of the token endpoint's answer, once it is read. | The `String`s of the answer's JSON, until the login ends; the `Authorization` header of the session, until the login is renewed or the run ends (of a DPoP login the session keeps the header and the token's hash). |
| What a login by requests gets: tokens, `next` values | | The bytes of each answer, once its `next` values and `expires` are read; the bytes of its requests' bodies, when each is over. | The `next` values, until the login ends; the session's headers, until the login is renewed or the run ends. |
| Login cookies, session cookies | | The bytes of the answers, as above; the array a `Cookie` header is put together in (`WipedText`). | The cookies of the session and its `Cookie` headers, `String`s, until the login is renewed or the run ends; never written anywhere. |
| Signed grants, client assertions, DPoP proofs | | The bytes of the token request's form. | `String`s, until the login or the request is over; a grant and an assertion hold for 60 seconds. |
| A signing key (`client key`, a signer's `key`) | Read into guarded memory for each signature, and closed. | The copy secrets-client hands over. | The key parsed for the signature (a `String` of a JWK or of a PEM, its DER, the key objects of the JDK), until the signature is made. |
| The DPoP key (`Dpop`) | | | Made on the heap, there for the run. |
| A certificate bundle: key, passphrase | Read into guarded memory when the bundle is loaded, and closed: the passphrase, and from a secrets provider the whole bundle (the files of a scanned directory are read straight into arrays). | The passphrase and PEM arrays, once the `SSLContext` is built. | The private key in the `SSLContext` and its bundle, for as long as the worker. |
| The content encryption keys (`data.collector.content.rawdata.encryption.keys`) | Read into guarded memory, copied (or decoded from Base64) into the content store's guarded memory (`ContentKeys`) and closed; there for as long as the content store, encryption-util encrypting with them in place through OpenSSL, and wiped when the store closes. | | |
| The password of the store of host state `postgres` | Held for as long as the store. | | A `String` while a connection opens, as the JDBC driver takes one (the driver wipes the arrays it makes of it, not the `String`). |
| The server's API token (`data.collector.server.authentication.bearer.secret`) | Read into guarded memory at start, its SHA-256 made there (safe-buffers' `Sha256`), and closed. | | The digest, for as long as the server; a request's token is a `String` of the request, compared by its SHA-256 in constant time. |

A connector's block reads no secret (`connector.secret`), so a walk handles none: what its logins hold is in the rows
above. What a secrets provider does to fetch a secret before it is in guarded memory is secrets-client's own. Values
from `setting '...'` and the configuration are not secrets in this sense: they are `String`s of the configuration for as
long as the server.

## Where to read next

- [The SDK](sdk.md):
  The artifacts, the plug-in API and its stable packages, the boundary between dc and a plug-in, and what a plug-in
  must know when the server loads it.
- [Plug-ins](plugins.md):
  How to write each kind of plug-in, how it is registered, and the contract its tests extend.
- [Embedding dc](embedding.md):
  dc as a library: reading a text into the model, `SpecificationCheck`, `Worker` and its builder, `DryRun`,
  `DestinationCheck`, and the JVM flags.
- [The test kit](testkit.md):
  `SpecificationCase`, `Run`, `Ending`, `Message` and `StreamGuarantees`, for authors of specifications and plug-ins,
  and the simulators of closed sources.
- [Collectors](collectors.md):
  Writing a collector: its folder, its tests on the kit alone, its golden runs and its live tests.
- [The engine](engine.md):
  How a run works: the compile, the engine, feeds and read-ahead, page marks and resume, items, the crawl loop,
  journeys, a connector's walk, logins and their renewal, the host limiter, redirects and the address guard, the HTTP
  client and the kinds of documents.
- [The language in code](language.md):
  The parser, the syntax tree, the formatter, the tables of the features, the reader, the printer and the source
  map, the codes, and how a feature changes.
- [The server](server.md):
  The Undertow application, its components and controllers, tasks, the plug-in layers, the store of host state and
  the image.
- [The build](build.md):
  The reactor, the Maven wrapper, lint and Javadoc, the tests and their tiers (golden runs, made-up cases, live tests,
  few processors), CI, SNAPSHOTs, how a release is made, the documentation site and the VS Code extension.
