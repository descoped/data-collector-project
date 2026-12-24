---
title: "Embedding dc"
description: "Running specifications inside a Java application: parsing, validating, running and dry-running them."
order: 3
---

# Embedding dc

A Java application can run specifications in its own JVM, without dc's server. This page shows how, step by step,
with the embedding example of the repository: parse a specification, validate it, run it, read what it stored, and try
one page with a dry run. How a run works internally is described in [The engine](engine.md), and testing a
specification in [The test kit](testkit.md).

## Overview

An application has the text of a [specification](../glossary.md#specification). `SpecificationReader` parses the text
into the model, an immutable value of records. `SpecificationCheck` validates the model without running it. A `Worker`,
built by its builder from the model, runs it and publishes each entry as a [position](../glossary.md#position) on a
[topic](../glossary.md#topic) of a [content store](../glossary.md#content-store). `DryRun` tries one page against a
saved response, with nothing sent and nothing stored.

```mermaid
flowchart LR
    accTitle: From specification source text to a run
    accDescr: SpecificationReader parses the source text into a model. The model is validated, dry-run, printed back as text, or built into a Worker that writes to a content store.
    text["specification source text"] -->|SpecificationReader.read| model["model (Specification)"]
    model -->|SpecificationCheck.of| check["diagnostics"]
    model -->|DryRun.run| result["what one page would do"]
    model -->|Worker.newBuilder ... build| worker["Worker"]
    worker -->|run / runAsync| store["content store: topic and positions"]
    model -->|SpecificationPrinter.print| text
```

An application compiles against these packages:

| Package | What it contains |
|---|---|
| `io.descoped.dc.core.executor` | `Worker` and its builder, `SpecificationCheck`, `DryRun`, `DestinationCheck`, the worker's observers and failures |
| `io.descoped.dc.core.certificate` | the client certificate bundle a worker can be configured with |
| `io.descoped.dc.dsl.model` | `SpecificationReader`, `SpecificationPrinter` and `TextPlaces` |
| `io.descoped.dc.dsl.model.draft` | `SpecificationDrafts`, which drafts a model from the outline of an API document |
| `io.descoped.dc.dsl` | the parser, the formatter and the tables of the language |
| `io.descoped.dc.api` | the plug-in API: the model, the diagnostics (`plan`), the content store and the run's failures |

The two packages of core are stable, and `EmbeddingApiTest` verifies them ([The SDK](sdk.md#the-embedding-api)). Core
exports its other packages only to dc's server, so an application on the module path cannot read them.

## The example application

`examples/embedding` is an application that embeds dc, built like an application outside this repository: its POM has
no parent and takes dc from the BOM at the version in `dc.version`. It is a named module, and CI's job `Embedding`
builds it and runs its test against the reactor's build ([The build](build.md#ci)). Copy the folder to start your own
application.

| File | What it is |
|---|---|
| `pom.xml` | the repository, the BOM, the dependencies and Surefire's JVM flags |
| `module-info.java` | the module `io.descoped.dc.examples.embedding`, which requires core and dsl-model |
| `Collect.java` | parses, validates, dry-runs and runs the specification, and reads the stream |
| `events.dc` | the specification: a feed of JSON pages |
| `page.json` | a saved page, for the dry run |
| `CollectTest.java` | runs `Collect` against a scripted source, and tests the specification with the test kit |

The specification pages through `/events?page=1`, `/events?page=2` and so on, stores each entry under its `id`, and
ends when `next` is `null`:

```dc
specification events "Collect events" {
  uses api 1, jq 1
  topic "events"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed events "/events?page=${page}" {
    start page = 1
    items jq '.entries[]' key jq '.id' {
      store entry
    }
    next page = jq '.next'
  }
}
```

The code in the sections below is from `Collect.java`, unless a section says otherwise.

## Dependencies

An application imports the BOM and adds Descoped's repository, as [The SDK](sdk.md#depending-on-the-sdk) shows. Then it
depends on core, the specification reader and a content store. These are the dependencies of the example:

```xml
<dependencies>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-core</artifactId>
    </dependency>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-dsl-model</artifactId>
    </dependency>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-content-store-rawdata</artifactId>
        <scope>runtime</scope>
    </dependency>
</dependencies>
```

- **`data-collector-core`** provides the worker, the check and the dry run. Its transitive dependencies include the
  plug-in API, the language, the [query languages](../glossary.md#query-language) `jq`, `xpath` and `regex`, the HTTP
  client, Prometheus metrics and the secrets provider `safe-configuration`.
- **`data-collector-dsl-model`** parses a specification into the model and prints a model. Core requires it without
  `transitive`, so an application that calls the reader declares it and requires its module itself.
- **A content store** is required, since core has none: `rawdata`, which the BOM manages.

Add these as `runtime` dependencies when a specification needs them:

| What | Artifact |
|---|---|
| the query language `css` | `data-collector-query-css`, with its version, since the BOM does not manage it |
| the storage `rawdata` writes to | `memory` and `discard`, which keeps nothing, come with the content store; `io.descoped.rawdata:rawdata-client-provider-filesystem`, `-postgres`, `-gcs` or `-s3` |
| a secrets provider | `safe-configuration` comes with core; `mounted`, `google-secret-manager` or `aws-secrets-manager` of secrets-client |

A worker built without a content store opens the one that `data.collector.content.store` names. Without that key it
opens `rawdata`, on the provider `discard`, which keeps nothing, unless `rawdata.client.provider` names another. Core
does not depend on the store, so building such a worker fails unless `data-collector-content-store-rawdata` is on the
path. The example opens its own store ([Building a worker](#building-a-worker)).

## Modules and JVM flags

On the module path, an application requires core and dsl-model. Core requires the plug-in API and the language
transitively, so the application also reads `io.descoped.dc.api` and `io.descoped.dc.dsl`:

```java
module io.descoped.dc.examples.embedding {
    requires io.descoped.dc.core; // gives the plug-in API, io.descoped.dc.api, too
    requires io.descoped.dc.dsl.model;
}
```

A content store, a query language or another provider needs no `requires`. The plug-in API declares `uses` for every
service it has, so the JVM resolves a module on the module path that provides one.

Every JVM that runs dc needs two flags. This page is the only one that lists them.

| Flag | When | Why |
|---|---|---|
| `--enable-preview` | always | dc executes a run with `StructuredTaskScope`, a preview API of JDK 27. |
| `--enable-native-access=io.descoped.safe` | when a run reads a secret | the secrets client stores secrets in guarded native memory. |

A run reads a secret for a `secret '...'`, a login's client key or client secret, a refresh token, a content store
that encrypts, or a client certificate bundle. Without native access, guarded memory fails to start, with a message
that names the flag. On the class path the module is unnamed, so the flag is `--enable-native-access=ALL-UNNAMED`.

javac needs no `--enable-preview` for an application that only calls dc: a dc class that uses a preview API is loaded
at run time, never compiled against. A test's JVM needs both flags, as the example's POM passes them to Surefire:

```xml
<argLine>
    --enable-preview
    --enable-native-access=io.descoped.safe
</argLine>
```

The example reads no secret, but its POM passes the second flag anyway, since an application that reads one needs it.
Its main class runs like that of any module:

```sh
app=io.descoped.dc.examples.embedding
java --enable-preview --enable-native-access=io.descoped.safe \
    --module-path mods \
    --module "$app/$app.Collect" https://events.example.org
```

The argument is the base URL that replaces the origin in the specification ([Configuration](#configuration)).

## Parsing a specification into the model

`SpecificationReader.read(file, text, language)` parses the text and converts it into the model,
`io.descoped.dc.api.model.Specification`. The file is only a name: it appears in each diagnostic, and nothing is read
from it. The language is `SpecificationCheck.language()`: the built-in features and those of the providers on the
module path.

```java
ReadResult read = SpecificationReader.read("events.dc",
        new String(resource("/events.dc"), StandardCharsets.UTF_8), SpecificationCheck.language());
if (read.hasErrors()) {
    throw new PlanException(read.diagnostics());
}
```

`read(file, text)` parses with the built-in language only, for a tool that has no providers.
`SpecificationCheck.language(connectors)` adds connectors that are not installed yet, so a connector's tests parse a
specification as the server would.

A `ReadResult` has either a model and its `TextPlaces`, or [diagnostics](../glossary.md#diagnostic), never both:

- **A syntax error** stops parsing, with a `syntax.*` code, or `spec.*` when the specification does not conform to its
  `uses` line.
- **What the model cannot represent** is reported with a `model.*` code (`ModelCodes`): a duplicate name, a second
  line of a kind that a block allows once, a number out of range.
- **Whether the functions fit together** is validated by the check, not the reader. The start function is the first
  function of the specification.
- **No secret in a message.** The reader never throws for anything in the text, and never shows the content of a string
  or a raw literal. It names such a part by its kind.

A diagnostic has its location in the file. With a second `start` line in the example's feed, the image's check command
prints:

```text
/bad.dc: ERROR syntax.repeated (specification) [220-225] at /bad.dc:11:5: a second 'start' in the feed 'events', which has one at most; the first is at 10:5
```

`PlanException` (`io.descoped.dc.api.plan`) carries a list of diagnostics. The worker and the dry run throw it too, so
an application handles a syntax error and a validation finding in one place.

An application may rely on these members of the `Language` it passes: `features()`, `feature(name)`, each feature's
name, version, kind, title and meaning, and its JSON document (`FeatureDocument.json(feature)`), as `GET /language`
returns them. The other members of `Language` are for the parser and are not part of the embedding API.

### Source locations

A `TextPlaces` returns the location of each part of the model as a `TextPlace`: the file, the line, the column (from 1,
counted in UTF-16 units) and the offsets in the text.

- **The specification's own parts** by kind: `topic()`, `uses()`, `parameter(name)`, `source()`, `login(id)` and
  others.
- **A function** by `function(id)` and `functionName(id)`, and a step by `step(functionId, index, nested...)`.
- **Anything else** by the `StepAddress` in a diagnostic, with `find(address)`. The Javadoc of `TextPlaces` lists the
  address of every part.

A part the model has and the specification omits, such as a request without a body, has no location. For the example,
`read.places().function("events")` is `events.dc:9:3`.

## Validating the model

`SpecificationCheck.of(model)` validates a model the way a run would, and runs nothing:

```java
SpecificationCheck check = SpecificationCheck.of(read.specification());
if (check.hasErrors()) {
    throw new PlanException(check.diagnostics());
}
```

It compiles the model in five steps (`CompiledModel`). A step runs only when the previous one found no error.

1. The model's conformance to its `uses` line (`spec.*`).
2. Whether its records fit together (`check.*`, `auth.*`, `limits.*`), and the checks of each mode (`crawl.*`,
   `journey.*`, `connector.*`).
3. The limits of dc (`lower.*`).
4. The queries, the function calls, the signers and the fetchers (`query.*`, `function.*`, `signer.*`, `fetch.*`).
5. The names each value and query reads (`variable.*`).

The check creates no HTTP client, opens no topic and resolves no processor, so it can run on any model, as often as
needed. `WorkerBuilder.build()` runs the same check, so `build()` never refuses a model the check accepts because of a
diagnostic. What each code means for a specification author is in
[Collecting from an API](../user/specifications.md#check-a-specification).

`SpecificationCheck.of(model, parameters)` validates the model with values for its parameters, given as strings, as a
[task](../glossary.md#task) passes them. A name that is not a parameter of the specification is an error. Given
`size=10`, the example's check returns this diagnostic:

```text
ERROR variable.unknown-parameter (specification) (parameters): The value size is given, and the specification has no parameter of that name
```

`Worker.topic(model, parameters, configuration)` returns the topic a worker would publish to, without building one. It
throws `PlanException` for a validation error and `ParameterException` when a default cannot be evaluated or the topic
is not a valid topic name.

### Locating a diagnostic in the text

A diagnostic of the check identifies its location in the model's terms: a `StepAddress` and a field. An application that
parsed the text finds the location with `TextPlaces`, as the server does for `POST /specifications/validate`. The
field is tried first, then the step or function of the address:

```java
static Optional<TextPlace> place(Diagnostic diagnostic, TextPlaces places) {
    StepAddress address = diagnostic.address();
    if (address == null) {
        return Optional.empty(); // the whole specification: topic(), uses() ...
    }
    if (diagnostic.field() != null) {
        Optional<TextPlace> field = places.find(address.part(diagnostic.field()));
        if (field.isPresent()) {
            return field;
        }
    }
    return places.find(address);
}
```

With `jq '.next['` in place of `jq '.next'`, the image's check command prints this, with the location found that way:

```text
/wrong.dc: ERROR query.syntax events:next:query (text) [6-6] at /wrong.dc:14:20: The jq query ".next[" does not compile: Encountered "<EOF>" at line 1, column 6.
```

The server also locates a diagnostic of the whole specification by its field (`topic`, `source.url`,
`parameters[name]` and others), in `DiagnosticPlaces`, which is not part of the embedding API.

## Building a worker

`Worker.newBuilder()` returns a `WorkerBuilder`. The example builds its worker with the model, the configuration, a
content store it opened and an observer of the end of the run:

```java
AtomicReference<WorkerStatus> status = new AtomicReference<>();
try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
    Worker worker = Worker.newBuilder()
            .specification(specification)
            .configuration(configuration)
            .contentStore(store)
            .workerObserver(new WorkerObserver(_ -> {
            }, (_, ended) -> status.set(ended)))
            .build();
    worker.run(); // returns when nothing of the run runs any more, and throws its failure
    // read the stream back here
}
```

A model is immutable, so one model can be passed to any number of workers, also concurrently. The builder's methods
fall into three groups.

### What to run

These methods set what the worker runs and where it writes.

| Method | What it does |
|---|---|
| `specification(Specification)` | the model to run; required |
| `configuration(Map)` | the configuration, copied ([Configuration](#configuration)) |
| `contentStore(ContentStore)` | the content store, which the worker never closes; without one, `build()` opens and later closes its own |
| `keepContentStoreOpenOnWorkerCompletion(boolean)` | leaves the topics open when the run ends, for later readers |
| `parameter(name, value)` | a value for a parameter, as a string, parsed as the type of its default and never evaluated |
| `topic(String)` | the topic of the whole run, instead of the specification's |
| `processor(Class)` | registers a processor class under its qualified name ([Processors](#processors)) |

### The task settings

These are the [task settings](../glossary.md#task-settings) the server takes from a task. `null` means the default from
the configuration's `data.collector.task.*` keys.

| Method | What it does |
|---|---|
| `stopAtNumberOfIterations(Integer)` | `limit`: the stream ends once the count of pages and entries reaches it; less than 1 fails |
| `readAhead(Integer)` | `read-ahead`: how many positions a feed reads ahead; less than 0 fails |
| `debug(Boolean)` | `debug`: logs each response at `INFO`, with secret values masked |
| `previous(String)` | `previous`: makes a [crawl](../glossary.md#crawl) a [recrawl](../glossary.md#recrawl) against an earlier crawl's topic |

### Run environment

These methods configure what the run needs besides the specification.

| Method | What it does |
|---|---|
| `clock(Clock)` | the clock a feed's pass and a crawl's `revisit after` are computed from; the system's clock in UTC by default |
| `header(name, value)` | a header for the source's requests when the source sets none, never sent through a plug-in fetcher |
| `destinationCheck(DestinationCheck)` | refuses origins of the application's choosing ([Refusing destinations](#refusing-destinations)) |
| `shareHostLimits()` | shares the host limiters with every other worker of the JVM that shares them, as the server's tasks do |
| `buildCertificateFactory(Path)` | loads client certificate bundles from a directory ([Client certificates](#client-certificates)) |
| `useBusinessSSLResourceSupplier(...)` | takes the bundle from a supplier when no directory is set |
| `workerObserver(WorkerObserver)` | callbacks at the start and end of the run ([Observers and metrics](#observers-and-metrics)) |
| `printConfiguration()` | logs the model as text at `INFO`, secret values masked |

`build()` validates and compiles the model, evaluates the parameters' defaults, fills in the topic, resolves the
processors, and creates the HTTP client and the [address guard](../glossary.md#address-guard). The builder's
`addressResolver` and `httpClient` are package-private, for dc's tests: a resolver supplied by a caller would be a way
around the guard.

`build()` refuses what it cannot run:

| Exception | When |
|---|---|
| `PlanException` | the check finds an error; it carries the diagnostics |
| `ParameterException` | a default cannot be evaluated, the topic is not a valid topic name, or `previous` is wrong; no value is shown |
| `UnresolvedNameException` | a processor or a certificate bundle the specification names is missing; `code()` says which |
| `IllegalStateException` | no specification is set |
| `IllegalArgumentException` | a task setting or a configuration key has an invalid value |

### Configuration

The configuration is a map of string keys to string values, read literally. The worker, the engine, the content store
and the secrets provider read their keys from it. A specification reads a `setting 'name'` from the key
`data.collector.settings.name`. Every key is listed in [Configuration](../user/configuration.md). The example sets
three:

```java
static Map<String, String> configuration(String hostMapping) {
    Map<String, String> configuration = new LinkedHashMap<>();
    configuration.put("data.collector.content.store", "rawdata");
    configuration.put("rawdata.client.provider", "memory");
    configuration.put("data.collector.http.host-mapping", hostMapping);
    return configuration;
}
```

`data.collector.http.host-mapping` sends the requests for an origin to another base URL, in pairs such as
`https://api.example.com=http://localhost:9999` separated by `;`. The manifest keeps the URL the specification
requested. The example's test uses it to send `https://api.example.com` to a scripted source of the test kit.

`WorkerBuilder.requireTaskDefaults(configuration)` validates the three task defaults without building a worker, so an
application can fail at startup on an invalid default, as the server does.

Secrets are never in the configuration. Its `data.collector.secrets.*` keys configure the secrets provider, and its
`data.collector.credentials.<name>.origins` and `.issuers` keys bind each credential to the destinations it may go to.
A run that names a secret with no binding is refused at its start ([Security](../user/security.md)).

## Running a worker

`run()` runs the worker on the calling thread and returns once nothing of the run is still running. `runAsync()` runs
it on its own thread, `dc-worker-<worker id>`, never on the JVM's common pool, and returns a `CompletableFuture<Void>`.
`terminate()` asks the worker to stop.

The worker handles everything around a run itself, in this order:

1. It notifies its worker observers that it starts.
2. It opens the producers of its topic, and of `<topic>-pages` when a listing stores its pages.
3. It reads what an earlier run of the topic committed, so the run [resumes](../glossary.md#resume) where that one
   stopped.
4. It runs the engine, which runs the start function.
5. It notifies the engine observers how the run ended.
6. It closes its HTTP client and its secrets client, which wipes the secrets it has.
7. It discards what the run buffered and did not publish.
8. It closes its topics, unless they are kept open, and closes a store it created.
9. It notifies its worker observers, last added first, that it finished, with the status.

A failing step does not prevent the later ones from running. Its exception becomes the run's failure when the run had
none, and is otherwise added to it as a suppressed exception.

### How a run ends

The status passed to a `WorkerObserver` reports how the run ended:

| Status | When | What `run()` does |
|---|---|---|
| `COMPLETED` | the start function returned without failure | returns |
| `CANCELED` | `terminate()` stopped the run: its failure is, or has as a cause, a `TerminationException` | throws the failure |
| `FAILED` | anything else failed | throws the failure |

`run()` throws an unchecked failure unchanged, and a checked one wrapped in a `WorkerException`. `runAsync()` completes
its future exceptionally with the same. The failure may be wrapped in a `CompletionException`, and its cause may be a
class of a package core does not export. Every such failure extends `RunFailedException` (`io.descoped.dc.api.error`),
so an application looks for that among the causes, reads the message, and catches no class of core. A message never
shows a secret.

### What a run did

What a run collected is in the content store. The example reads its topic with a consumer of the store's content
stream:

```java
try (ContentStreamConsumer consumer = store.contentStream().consumer(worker.topic())) {
    ContentStreamBuffer buffer;
    while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
        positions.add(buffer.position());
        entries.add(new String(buffer.get("entry"), StandardCharsets.UTF_8));
    }
}
```

The example's test runs it against a source whose first page has the entries `a` and `b` and whose second has `c`.
The status is `COMPLETED`, and the stream has the positions `a`, `b` and `c`, in that order. Each position has the
content `entry`, the item as JSON (`{"id":"a"}`), and `manifest.json`, which describes each content. The stream and
its guarantees are described in [Key concepts](../user/concepts.md).

## A dry run of one page

`DryRun.run` tries a request function, a feed or a crawl against a saved response. Nothing is sent and nothing is
stored. The server's `POST /specifications/dry-run` calls it, and
[Try one page with a dry run](../user/specifications.md#try-one-page-with-a-dry-run) shows what an author sees.

```java
static DryRun.Result tryPage(Specification specification, byte[] page) {
    return DryRun.run(specification, "events",
            new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")), page),
            Map.of(), Map.of(), Map.of());
}
```

The arguments are the model, the id of the function, the saved response, the values of the specification's
parameters, the arguments of the function's own parameters (a feed's paging value under its name), and the
configuration, from which it reads settings and secret headers.

It validates the model as a worker does, and throws the check's `PlanException`. Then the engine runs the function's own
steps on the saved response. A feed runs its first page, then evaluates its `next` and its `stop`. A crawl processes one
entry, its URL or the argument `url`.

It differs from a run as [A dry run of one page](../language/api.md#a-dry-run-of-one-page) describes: one response,
nothing stored, no login, no secret read, and no plug-in fetcher, signer or processor called.

It throws `DryRunRefusedException` for what it cannot try: a journey, a function of a connector, a function the
specification does not have, a missing or unknown argument, a function with a `process` step, a response that
`retry while` would retry, and a default that cannot be evaluated without a value it does not read.

A `DryRun.Result` contains the outcome of the page:

| Component | What it contains |
|---|---|
| `function` | the id of the function tried |
| `request` | the request that was answered: method, URL, headers with secret values masked, and the headers dc adds |
| `items` | each item's position, what it would store, and the calls it made |
| `calls` | the calls made outside the items |
| `next`, `ends`, `endOfStream` | a feed's next paging value, whether it ends at the page, and whether the page had no items |
| `keptPage` | the page mark the page would be stored with in `<topic>-pages` |
| `failure` | the failure that ended the steps, or `null` |
| `limits` | the limits that would currently apply to the request's host, and the units it would cost |
| `redirect` | the origin a saved redirect leads to |
| `crawl` | what a crawl would do with its entry: its outcome, directives and links, with what happens to each link |

For the example's saved page, the test asserts the URL `https://api.example.com/events?page=1`, the items `a` and `b`,
`next` `2`, and that the scripted source got no request.


## A probe of one function

`Worker.WorkerBuilder.probe` sends the single request of a request function, or of a feed's first page, to the source,
and returns the source's response. No step runs and nothing is stored. The server's `POST /specifications/probe`
calls it. A dry run tries the steps on a saved response; a probe fetches the response to save.

```java
static Probe.Result firstPage(Specification specification, Map<String, String> configuration) {
    return Worker.newBuilder()
            .specification(specification)
            .configuration(configuration)
            .probe("events", Map.of(), Duration.ofSeconds(60));
}
```

The builder is set up as for a worker: the configuration, the parameter values, the certificates, a destination check
and the shared host limiters all apply. The arguments of `probe` are the id of the function, the arguments of the
function's own parameters (a feed's paging value under its name, when you do not want its start value), and
the probe's timeout. The call consumes the builder.

The request is sent as a run sends it: the model is validated, every secret and credential is checked against the
operator's binding, the function's login runs, and the request passes the host limiter, the address guard and the
redirects. It is sent once: a failed attempt is not retried, and a `retry while` is not followed. The status it would
wait out is accepted and its response returned unchanged. The whole body is read into memory.

It throws the check's `PlanException`, and `ProbeRefusedException` for what it cannot probe: a journey, a function of a
connector, a function whose login gets its session from a journey, a function the specification does not have, and a
missing or unknown argument.

A `Probe.Result` contains:

| Component | What it contains |
|---|---|
| `function` | the id of the function |
| `request` | the request sent: method, URL and headers, as a manifest shows them, with secret values masked; `null` when the probe failed |
| `answer` | the status code, the final URL, the number of redirects, the headers, the content type and the body; `null` when the probe failed |
| `failure` | the message of the failure and of its causes, or `null` |

## Refusing destinations

An application that must restrict a run to certain destinations passes the builder a `DestinationCheck`. It is a
functional interface with one method, `Optional<String> refusal(URI origin)`: a reason in words, or empty when the
origin may be reached.

```java
Worker.newBuilder()
        .specification(model)
        .destinationCheck(origin -> origin.getHost().endsWith(".example.com")
                ? Optional.of("not ours") : Optional.empty())
        .build();
```

It is called before anything is sent to an origin and before its name is resolved: for every request and each hop of
a redirect, a login's requests, `robots.txt` and sitemaps, the URLs a [journey](../glossary.md#journey) opens, and what
a plug-in [fetcher](../glossary.md#fetcher) receives or checks with `FetcherContext.mayReach`. A reason fails the
request with `address.refused`. A check that throws refuses. It is called concurrently from the threads of the run.

It can only refuse. An origin it allows is still subject to dc's address guard. It does not see an origin that
`data.collector.http.host-mapping` sends elsewhere, where a plug-in fetcher or a journey's browser connects on its own,
or what a function, a signer, a processor, a content store or a secrets provider connects to.
`DestinationCheckTest` (core) and `DestinationCheckFetcherTest` (the integration tests) verify it.

## Printing and formatting

A model can be printed as text, drafted from an API document, and a specification can be formatted, all without a run.

### Printing a model as text

`SpecificationPrinter.print(model)` returns the text of a model in the language's single layout, without comments.
`print(model, language)` prints in another language, such as `SpecificationCheck.language()` for a model that uses a
plug-in's feature. A `PrintResult` has either the text or diagnostics with `print.*` codes (`PrintCodes`) for what the
text cannot express, never both.

Parsing the text yields a model equal to the original, including the order of every list and map, except that the start
function is printed first. An application that builds a model in code can print it to store it, show it or send it to a
server. The example's model prints as `events.dc` without the blank line after `topic`: the printer writes only the
blank lines of the layout.

`print(model, language, notes)` prints comments too: each line of a `PrintNotes` as `// line` before the statement at
its location, given by kind or by `StepAddress`. A note with a line break (`print.note-line`), or at a location the
model does not have (`print.note-place`), is a diagnostic.

### Drafting a model from an API document

`SpecificationDrafts.draft(outline, choices)` converts the outline that an API document reader returns into a `Draft`:
the model, its notes and its warnings (`draft.*`). It fetches nothing. The application prints the draft with its notes,
parses it and validates it, as the image's `draft` command does ([Drafting from an API document](../user/drafts.md)).
The readers are plug-ins ([Writing a plug-in](plugins.md#an-api-document-reader)), and the test kit's `Drafts`
performs the same steps in a test ([The test kit](testkit.md#contracts-and-drafts)).

### Formatting a text

`SpecificationFormatter.format(file, text)` (module `io.descoped.dc.dsl`) formats a specification in the same layout and
keeps its comments and blank lines. It has no options. `format(file, text, language)` formats a specification that uses
a plug-in's feature. A specification with an error is not formatted: the `FormatResult` has its errors and no text.

`SpecificationParser.parse(file, text)` returns the syntax tree and the errors. The parser nests at most
`MAX_NESTING` (64) blocks and reports at most `MAX_DIAGNOSTICS` (100) errors. The parser, the tree, the reader and
the printer are described in [The language in code](language.md), and the layout rules in
[The core of the language](../language/core.md).

## Providers, processors and certificates

Besides the model and the configuration, a worker uses providers from the path, processors and client certificates.

### Providers of features

Functions, signers, fetchers, query languages and connectors are providers of the plug-in API. An embedded worker
discovers them on the application's module path or class path, once per JVM, and every worker shares them. It has no
plug-in folder as the server does: only what is on the path is available.

A specification names each provider with its version on its `uses` line, and one that names a provider the JVM lacks is
refused with `spec.unknown-feature`. A connector is the keyword of its function, such as `catalog books { ... }` for the
test connector `catalog 1`. To write a provider, read [Writing a plug-in](plugins.md).

### Processors

A `process` step names a processor. A `ProcessorProvider` on the path registers a processor class under a name. A
class that no provider registers is registered with `processor(MyProcessor.class)` and referenced by its qualified name.
dc never loads a class by a name from the specification: an unknown name fails `build()` with
`UnresolvedNameException`. dc creates a new processor each time a step runs, so its class is public and its package
exported or open to dc.

### Client certificates

A source that requests a client certificate receives the bundle the worker loaded.
`buildCertificateFactory(directory)` scans a directory for bundles. `useBusinessSSLResourceSupplier(supplier)` takes
one `BusinessSSLResource`, such as a `SecretManagerSSLResource` that reads the bundle from a secrets provider
([A bundle in a secret store](../user/configuration.md#a-bundle-in-a-secret-store-datacollectorssl-bundle)). The
bundle used is the one that the specification's `certificate` line names, unless the builder names one. The worker reads
it with the secrets client, so the JVM needs native access.

## Observers and metrics

A `WorkerObserver` has two callbacks, one when the worker starts and one when it finishes with its `WorkerStatus`. They
are called on the thread of the run. A start callback that throws fails the run. A finish callback that throws makes
its exception the run's failure when the run had none.

An `EngineObserver` (`io.descoped.dc.api.observer`) receives events from the runs of every worker of the JVM: runs,
requests, pages, positions, and the host limiter's changes. It is a provider, loaded once. The engine calls it on the
thread that does the work, so it must not block, and an exception it throws is logged and does not fail the run. The
events carry the worker's id, and no bodies or request headers.

Core provides one engine observer, `PrometheusEngineObserver`. It registers dc's metrics in the Prometheus client's
default registry, which an application exposes with an exporter of its choice. The metrics are listed in
[Running dc](../user/operations.md#metrics).

## Server-only features

The server is also an application that embeds dc, with more around it ([The server](server.md)). An embedded worker
has none of these unless the application builds them:

- the HTTP endpoints, the bearer token, and tasks, one per topic ([The REST API](../user/rest-api.md));
- third-party plug-ins, loaded from a folder;
- a [host state store](../glossary.md#host-state-store) that persists the
  [host limiter](../glossary.md#host-limiter)'s adaptive state across restarts and shares budgets among servers; an
  embedded worker keeps it in memory, its own unless `shareHostLimits()` is called;
- the endpoints of the host limiter, the health output, and the documents of the language features.

## Testing an embedding application

The example's test runs `Collect` against a scripted source, with `data.collector.http.host-mapping` sending the
specification's origin there. It asserts the status, the positions, the contents and the requests the source received.
It also tests the specification with the test kit's `SpecificationCase`: what it stores, and that a run interrupted at
an entry of the second page resumes to the same stream. [The test kit](testkit.md) describes how.
