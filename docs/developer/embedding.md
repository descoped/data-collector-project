---
title: "Embedding dc"
description: "Running specifications inside a Java application: reading, checking, running and dry-running them."
order: 3
section: Extend
---

# Embedding dc

This document tells how a Java application runs specifications without dc's server. It covers the dependencies and
the flags of the JVM, reading the text of a [specification](../glossary.md#specification) into its model, checking
the model, building and running a `Worker`, reading back what a run stored, the [dry run](../glossary.md#dry-run) of
one page, refusing destinations with a `DestinationCheck`, printing a model as text, drafting one from an API document
and formatting a text, and what an application gives a worker besides: functions, signers, fetchers, connectors,
processors, client certificates and observers. It is for developers who embed dc in an application of their own. How
a run works inside is in [the engine](engine.md), writing a plug-in is in [plug-ins](plugins.md), and testing a
specification is in [the test kit](testkit.md).

## What an application gets

An application holds the text of a specification. `SpecificationReader` reads the text into the model, a value of
records that cannot be changed. `SpecificationCheck` checks the model without running it. A `Worker`, made by its
builder from the model, runs it and publishes each entry as a [position](../glossary.md#position) on a
[topic](../glossary.md#topic) of a [content store](../glossary.md#content-store). `DryRun` tries one page of the model
against a saved response, with nothing sent and nothing stored.

```mermaid
flowchart LR
    text["text of a specification"] -->|SpecificationReader.read| model["model (Specification)"]
    model -->|SpecificationCheck.of| check["diagnostics"]
    model -->|DryRun.run| result["what one page would do"]
    model -->|Worker.newBuilder ... build| worker["Worker"]
    worker -->|run / runAsync| store["content store: topic and positions"]
    model -->|SpecificationPrinter.print| text
```

The embedding API is what an application compiles against. It is made of these packages.

| Module | Package | What it holds |
|---|---|---|
| `io.descoped.dc.core` | `io.descoped.dc.core.executor` | `Worker` and `Worker.WorkerBuilder`; `WorkerObserver`, `WorkerObservable` and `WorkerStatus`; `SpecificationCheck`; `DryRun` with its records, and `HostStatus`; `DestinationCheck`; the failures `WorkerException`, `TerminationException`, `ParameterException`, `UnresolvedNameException` and `DryRunRefusedException` |
| `io.descoped.dc.core` | `io.descoped.dc.core.certificate` | the client certificate bundle a worker can be given: `BusinessSSLResource`, and `SecretManagerSSLResource`, which reads one from a secrets provider |
| `io.descoped.dc.dsl.model` | `io.descoped.dc.dsl.model` | `SpecificationReader` with `ReadResult`, `SpecificationPrinter` with `PrintResult` and `PrintNotes`, `TextPlaces` and `TextPlace`, and the codes `ModelCodes` and `PrintCodes` |
| `io.descoped.dc.dsl.model` | `io.descoped.dc.dsl.model.draft` | `SpecificationDrafts`, which drafts a model from the outline of an API document, with `Draft`, `DraftChoices` and the codes `DraftCodes` |
| `io.descoped.dc.dsl` | `io.descoped.dc.dsl`, `.language`, `.syntax`, `.api`, `.crawl`, `.journey`, `.auth`, `.connector` | the parser, the formatter, the syntax tree and the tables of the language, with the syntax records of each feature in the package of the feature |
| `io.descoped.dc.api` | its exported packages | the plug-in API: the model (`io.descoped.dc.api.model`), the diagnostics (`io.descoped.dc.api.plan`), the content store (`io.descoped.dc.api.content`), the base of a run's failures (`io.descoped.dc.api.error`) and the services a plug-in provides ([the SDK](sdk.md)) |

Core exports `executor` and `certificate` to every module and nothing else. Six more packages are exported to dc's
server alone, so an application on the module path cannot read them. `EmbeddingApiTest`, in the tests of core, holds the
two packages to these types and no other. It holds that core requires two modules transitively, the plug-in API and the
tables of the language (`io.descoped.dc.dsl`, whose `Language` is what `SpecificationCheck.language()` gives). It holds
that no signature in the two packages has a type of another library but that `Language`. The two packages are stable:
from the first release of the SDK a minor version only adds to them.

The records of the embedding API (`DryRun.Result` and the others) are for an application to read. A minor version may
add a component to one, so an application builds none of them, except `DryRun.SavedResponse`, which it passes in, and
matches none of them with a record pattern.

## The worked example

`examples/embedding` is an application that embeds dc, built as an application outside this repository is: its POM
has no parent and takes dc at its published coordinates, with the BOM and the version of dc it is built against
(`dc.version`), so it has what an application needs and no more. It is a named module, and CI's job `Embedding`
builds it and runs its test against the reactor's build ([Building dc](build.md#ci)). Copy the folder to start an
application of your own.

| File | What it is |
|---|---|
| `pom.xml` | the repository of dc's SNAPSHOTs, the BOM, `dc.version`, release 27, the dependencies (core, dsl-model, the `rawdata` content store at scope `runtime`, and the test kit for the test) and Surefire's flags of the JVM |
| `src/main/java/module-info.java` | the module `io.descoped.dc.examples.embedding`, which requires core and dsl-model |
| `src/main/java/io/descoped/dc/examples/embedding/Collect.java` | reads, checks, dry-runs and runs the specification, and reads the stream back |
| `src/main/resources/events.dc` | the specification: a feed of JSON pages |
| `src/main/resources/page.json` | a saved page, for the dry run |
| `src/test/java/io/descoped/dc/examples/embedding/CollectTest.java` | runs `Collect` against a scripted source, and tests the specification with the test kit |

The specification pages through `/events?page=1`, `/events?page=2` and on, stores each entry under its `id`, and ends
when `next` is `null`:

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

An application imports the BOM, `io.descoped.dc:data-collector-bom`, which manages the versions of the SDK's modules
and of safe-buffers, the guarded memory they keep secrets in, and depends on the modules it uses. The SDK's modules
are in Descoped's repositories, released and as SNAPSHOTs, which [the SDK](sdk.md#depending-on-the-sdk) tells how to
add.

```xml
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

| Artifact | Why an application needs it |
|---|---|
| `data-collector-core` | the worker, the check and the dry run. It brings `data-collector-api`, `data-collector-dsl` and `data-collector-dsl-model`, the [query languages](../glossary.md#query-language) `jq`, `xpath` and `regex`, the HTTP client, the Prometheus metrics, and the secrets provider `safe-configuration` (scope `runtime`). |
| `data-collector-dsl-model` | reads a text into the model and prints a model as text. Core depends on it to make the feature of each provider, and requires its module without `transitive`, so an application that calls the reader or the printer declares the dependency and requires the module itself. |
| a content store | `data-collector-content-store-rawdata` (provider `rawdata`), which the BOM manages, or `data-collector-content-store-discarding` (provider `discarding`, which drops what it is given), whose version you give yourself, since the BOM does not manage it. Core has neither. |
| `data-collector-query-css` | the query language `css`, for a specification whose `uses` line names `css 1`. It can be a `runtime` dependency. The BOM does not manage it: give its version yourself. |
| a rawdata-client provider | where `rawdata` writes. The provider `memory` is in `rawdata-client-api`, which the content store brings. Another one (`io.descoped.rawdata:rawdata-client-provider-filesystem`, `-postgres`, `-gcs`, `-s3`) is added with the version of the root POM's `rawdata-client.version`; the BOM does not manage it. |
| a secrets provider | where a run reads its secrets, when it reads any: `safe-configuration` comes with core; another one of secrets-client (`mounted`, `google-secret-manager`, `aws-secrets-manager`) is added as a `runtime` dependency. |

A worker built without a content store makes one from the configuration key `data.collector.content.store`, which is
`discarding` when the configuration does not set it. Core does not bring that content store, so such a worker fails to
build unless `data-collector-content-store-discarding` is on the path. The example gives its worker a store
it opened itself, as the section [Building a worker](#building-a-worker) shows.

## The module and the flags of the JVM

On the module path, an application requires core and dsl-model. Core requires the plug-in API and the tables of the
language transitively, so the application reads `io.descoped.dc.api` and `io.descoped.dc.dsl` too:

```java
module io.descoped.dc.examples.embedding {
    requires io.descoped.dc.core; // gives the plug-in API, io.descoped.dc.api, too
    requires io.descoped.dc.dsl.model;
}
```

A content store, a query language or another provider needs no `requires`. The plug-in API declares `uses` for every
service it has, so the JVM resolves a module on the module path that provides one. An application that calls the
formatter or the parser itself needs no more `requires`: core and dsl-model both require `io.descoped.dc.dsl`
transitively.

The JVM that runs dc takes two flags.

| Flag | When | Why |
|---|---|---|
| `--enable-preview` | always | dc is built for JDK 27 with its preview features on. The engine runs a run with `StructuredTaskScope`, a preview API, and the JVM loads a class that uses one only with this flag. |
| `--enable-native-access=io.descoped.safe` | when a run reads a secret: a `secret '...'`, a login's client key or client secret, a refresh token, a content store that encrypts, a client certificate bundle | the secrets client keeps secrets in guarded native memory (module `io.descoped.safe`). Without the flag, guarded memory refuses to start, with a message that names the flag. On the class path the module is unnamed: `--enable-native-access=ALL-UNNAMED`. |

The example reads no secret, so its test would run without native access; its POM gives the flag all the same, as
an application that reads one needs it. javac needs no `--enable-preview` for an application that only calls dc: a
class file of dc that uses a preview API is loaded at run time, never compiled against. Its main class runs as any
module does:

```sh
java --enable-preview --enable-native-access=io.descoped.safe \
  --module-path mods \
  --module io.descoped.dc.examples.embedding/io.descoped.dc.examples.embedding.Collect https://events.example.org
```

The argument is the base URL that stands in for the origin the text names (see
[Configuration](#configuration) below).

## Reading a text into the model

`SpecificationReader.read(file, text, language)` parses the text and turns its syntax tree into the model,
`io.descoped.dc.api.model.Specification`. The file is a name only: it is shown in each diagnostic and place, and
nothing is read from it. The language is the one dc has, `SpecificationCheck.language()`: the built-in features and
those of the providers on the module path. `read(file, text)` reads in the built-in language alone, for a tool that
has no providers.

```java
ReadResult read = SpecificationReader.read("events.dc",
        new String(resource("/events.dc"), StandardCharsets.UTF_8), SpecificationCheck.language());
if (read.hasErrors()) {
    throw new PlanException(read.diagnostics());
}
```

What an application may rely on in the `Language` (`io.descoped.dc.dsl.language`) it is given is what it reads:
`features()` and `feature(name)`, each feature's name, version, kind, title and meaning, and its document for tools,
`FeatureDocument.json(feature)` with `FeatureDocument.fileName(feature)`, as `GET /language` gives them. It passes the
language on to the reader, the printer and the formatter as it got it. The rest of `Language` is what the parser and the
printer ask of it (the words of a block, the owner of a word, the words a line starts with), and its constructor builds
one from tables; neither is part of the embedding API, and both may change before the SDK's first release. A `Language`
never changes once made: dc makes it once for the installed providers. `SpecificationCheck.language(connectors)` makes a
new one with more connectors beside the installed ones, so a tool or a connector's tests read a text in it before the
connector is installed, and see each conflict the server would refuse the connector for.

A `ReadResult` has a model and its `TextPlaces`, or [diagnostics](../glossary.md#diagnostic), never both.

- When the parser finds a mistake, the reading stops there. Each mistake is a diagnostic with a `syntax.*` code, or a
  `spec.*` code when the text does not keep to its `uses` line, and there is no model.
- When the text parses, what the syntax allows and the model cannot hold is reported the same way, with the `model.*`
  codes of `ModelCodes`: a name written twice, a second line of a kind a block has one of, a number out of its range.
- The start function of the model is the first function of the text.
- The reader checks each function on its own. Whether the functions fit together, such as a call of a function the
  specification does not have, is for the check.
- It never throws for anything in the text. A message never shows the text of a string or a raw literal, which may
  hold a secret. It names such a part by its kind, and shows a name, a word or a number, at most 40 characters of it.

A diagnostic of the reader has its place in the file. With a second `start` line in the feed of the example, it prints:

```
ERROR syntax.repeated (specification) [220-225] at bad.dc:11:5: a second 'start' in the feed 'events', which has one at most; the first is at 10:5
```

`PlanException` (`io.descoped.dc.api.plan`) is the plug-in API's exception for a list of diagnostics. The worker and
the dry run throw it too, so an application can handle a mistake in the text and a finding of the check in one place.

### The places in the text

A `TextPlaces` gives the place in the text of each part of the model, as a `TextPlace`: the file, the line and the
column (from 1, the column counted in UTF-16 units), and the offsets of the part in the text.

- The parts of the specification itself are found by kind: `specification()`, `topic()`, `uses()`, `use(feature)`,
  `parameter(name)`, `source()`, `sourceUrl()`, `header(name, index)`, `signer()`, `signerArgument(name)`,
  `limits()`, `limitsFor(index)`, `certificate()`, `login(id)`.
- A function is found by `function(id)` (from its first word to its closing brace) and `functionName(id)`. A step is
  found by `step(functionId, index, nested...)`, its index path through the steps.
- Anything else is found by a `StepAddress` (`io.descoped.dc.api.plan`), as a diagnostic of the check names it, with
  `find(address)`. The Javadoc of `TextPlaces` lists the address of every part: a step is `.step("steps", i)`, a field
  of a function or a step is `.part(field)`, by the name of its record component, a login is
  `StepAddress.login(id)`, and a line of a connector's block is `.step("lines", i)`.

A part the model has and the text left out, such as a request without a body, has no place. For the example,
`read.places().function("events")` is `events.dc:9:3`.

## Checking the model

`SpecificationCheck.of(model)` checks a model the way a run would, and runs nothing. It compiles the model in five
steps (`CompiledModel`):

1. the conformance of the model to its `uses` line (`spec.*`);
2. whether its records fit together (`check.*`, `auth.*`, `limits.*`), and the checks of a crawl (`crawl.*`), of the
   `carry` lines of a feed, of a journey (`journey.*`) and of a connector's lines (`connector.*`);
3. the limits of dc (`lower.*`);
4. the queries a run evaluates, the calls of functions, the signers and the fetchers the text names (`query.*`,
   `function.*`, `signer.*`, `fetch.*`);
5. the names each value, binding and query reads (`variable.*`).

A step runs only when the one before it found no error, so an error can hide what a later step would find. The check
makes no HTTP client, opens no topic and resolves no processor or certificate bundle, so it can run on any model, as
often as wanted.

```java
SpecificationCheck check = SpecificationCheck.of(read.specification());
if (check.hasErrors()) {
    throw new PlanException(check.diagnostics());
}
```

`diagnostics()` lists every finding in the order the steps found it. `hasErrors()` tells whether one of them is an
error, which stops the specification from running; a warning does not. `WorkerBuilder.build()` runs the same check
and refuses a model it finds an error in, so a model the check accepts is never refused by `build()` for a
diagnostic.

`SpecificationCheck.of(model, parameters)` checks the model with values given for its parameters, as text, as a
[task](../glossary.md#task) gives them. A name the specification has no parameter of, and a value that does not read
as the type of its parameter's default, is an error. Given `size=10` for the example, which has no parameters, it
prints:

```
ERROR variable.unknown-parameter (specification) (parameters): The value size is given, and the specification has no parameter of that name
```

`Worker.topic(model, parameters, configuration)` gives the topic a worker built from the model with those values
would publish to, without building one. It runs the check with the values, evaluates the defaults of the other
parameters and fills in the topic. It throws `PlanException` for an error of the check and `ParameterException` when
a default cannot be evaluated or the topic filled in is not a topic name.

### Placing a finding in the text

A diagnostic of the check names its place in the model's terms: an address (`StepAddress`) and a field, never the
text of a step. An application that read the text finds the place with `TextPlaces`, as the server does for
`POST /specifications/validate`. The field is found first, then the step or function of the address:

```java
static Optional<TextPlace> place(Diagnostic diagnostic, TextPlaces places) {
    StepAddress address = diagnostic.address();
    if (address == null) {
        return Optional.empty(); // about the whole specification: places.topic(), uses(), parameter(name) ...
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

`TextPlace.place()` gives a `Diagnostic.Place`, which a new `Diagnostic` with the same other components carries.
With `jq '.next['` in place of `jq '.next'`, the check prints the first line below, and the place found is the second:

```
ERROR query.syntax events:next:query (text) [6-6]: The jq query ".next[" does not compile: Encountered "<EOF>" at line 1, column 6.
wrong.dc:14:20
```

The server does the same for a diagnostic of the whole specification, by its field (`topic`, `source.url`,
`uses[feature]`, `parameters[name]` and others). That code is in `DiagnosticPlaces` of `data-collector-server`, which
is not part of the embedding API.

## Building a worker

`Worker.newBuilder()` gives a `WorkerBuilder`. The example builds its worker with the model, the configuration, a
content store it opened and an observer of the run's end:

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
    ...
}
```

A model cannot be changed, so one model can be given to any number of workers, also at once.

| Method | What it does |
|---|---|
| `specification(Specification)` | The model to run. Required. |
| `configuration(Map<String, String>)` | The configuration, copied. See [Configuration](#configuration). |
| `contentStore(ContentStore)` | The content store. The worker never closes a store given here. Without one, each `build()` opens one from `data.collector.content.store` (default `discarding`), logs a warning, and the worker closes that store when its run ends. |
| `keepContentStoreOpenOnWorkerCompletion(boolean)` | Leaves the worker's topics, and a store the worker made, open when the run ends. Whoever reads the store afterwards closes it, or it keeps its topics' writer lock. |
| `parameter(name, value)` | A value for a parameter of the specification, as text, in place of its default, as a task gives it. The text is read as the type of the default (a whole number, `true` or `false`, or text) and is never evaluated, also when it holds `${...}`. |
| `topic(String)` | The topic of the whole run, in place of the specification's. |
| `stopAtNumberOfIterations(Integer)` | The [task setting](../glossary.md#task-settings) `limit`: the stream ends early, once the count of pages and entries reaches it. `null`: the configuration's `data.collector.task.limit`, or none. Less than 1 fails `build()`. |
| `readAhead(Integer)` | The task setting `read-ahead`: how many positions a feed reads ahead of what is released. `null`: `data.collector.task.read-ahead`, or 0. Less than 0 fails `build()`. |
| `debug(Boolean)` | The task setting `debug`: log each response at `INFO`, with secret values masked. `null`: `data.collector.task.debug`, or off. |
| `previous(String)` | The task setting `previous`: makes the run of a [crawl](../glossary.md#crawl) a [recrawl](../glossary.md#recrawl) against the topic of an earlier, ended crawl of the same name. `build()` refuses it for a specification that is no crawl, a name that is no topic name and the run's own topic. |
| `clock(Clock)` | What the run reads the time from: the time a feed's pass starts at, which `carry name = started ...` carries, and the time a crawl's `revisit after` counts its days from. Without it, the system's clock in UTC. |
| `header(name, value)` | A header for the requests to the source's origin (to every request when the specification has no source), sent only when the source sets no headers of its own, and never through a plug-in fetcher. The value is sent as written. |
| `processor(Class<? extends Processor>)` | Registers a processor's class under its qualified name, for a `process` step that names a processor no `ProcessorProvider` gives. |
| `destinationCheck(DestinationCheck)` | Refuses origins of the application's choosing. See [Refusing destinations](#refusing-destinations). |
| `shareHostLimits()` | Shares the limiters of the hosts with every other worker of the JVM that shares them, as the server's tasks do: the hosts are pressed by all of them as by one, and a block one meets holds for all. Without it, a worker has limiters of its own. |
| `buildCertificateFactory(Path)`, `buildCertificateFactory(Path, String)` | Loads client certificate bundles from a directory, and picks the one the specification's `certificate` line names, or the one given. |
| `useBusinessSSLResourceSupplier(Supplier<? extends BusinessSSLResource>)` | Takes the certificate bundle from the supplier when no directory is set. `SecretManagerSSLResource` reads one from the secrets provider `data.collector.ssl-bundle.secrets.provider` names. |
| `workerObserver(WorkerObserver)` | Adds callbacks for the start and the end of the run. See [Observers and metrics](#observers-and-metrics). |
| `printConfiguration()` | Logs the specification at `INFO`, as the text of its model with secret values masked, when the check finds no error. |
| `build()` | Checks and compiles the model, evaluates the defaults of the parameters once, fills in the topic, resolves the processors, makes the HTTP client and the [address guard](../glossary.md#address-guard), and gives the worker. |

The builder has two more methods, `addressResolver` and `httpClient`, which are package-private and set only by
dc's tests. The resolver of the address guard is never public: a resolver given by a caller would be a way around the
guard.

`build()` refuses what it cannot run.

| Exception | When |
|---|---|
| `PlanException` | The check finds an error. It carries the diagnostics. |
| `ParameterException` | The default of a parameter cannot be evaluated, or the topic filled in is `null` somewhere or is not a topic name, or `previous` is wrong. The message names the parameter or the field and shows no value. A server answers it with `400`. |
| `UnresolvedNameException` | A `process` step names a processor no provider gives and no class is registered for (`code()` is `process.unknown-processor`), or the certificate bundle named is not among those loaded (`security.unknown-bundle`). |
| `IllegalStateException` | No specification is set. |
| `IllegalArgumentException` | The limit is less than 1, the read-ahead less than 0, a task default of the configuration is not one its key takes, or the configuration of the address guard cannot be read. |

### Configuration

The configuration is a map of text keys to text values, read as they are. The worker, the engine, the content store
provider and the secrets provider read their keys from it. A specification reads a `setting 'name'` from the key
`data.collector.settings.name`, and no other key. Every key and its default is in [the configuration
reference](../user/configuration.md). The example sets three:

```java
static Map<String, String> configuration(String hostMapping) {
    Map<String, String> configuration = new LinkedHashMap<>();
    configuration.put("data.collector.content.store", "rawdata");
    configuration.put("rawdata.client.provider", "memory");
    configuration.put("data.collector.http.host-mapping", hostMapping);
    return configuration;
}
```

`data.collector.http.host-mapping` sends the requests for an origin to another base URL, as
`https://api.example.com=http://localhost:9999` pairs separated by `;`. The manifest keeps the URL the specification
asked for. It is meant for tests against recorded and scripted sources, and the example's test uses it to send
`https://api.example.com` to a scripted source of the test kit on a host of its own.

When the configuration does not set them, the connect timeout (`data.collector.http.connect-timeout`) is `PT20S` and the
request timeout (`data.collector.http.request-timeout`) `PT15S`. `WorkerBuilder.requireTaskDefaults(configuration)`
checks the three task defaults (`data.collector.task.limit`, `.read-ahead` and `.debug`) without building a worker, so
an application can fail at its start on a wrong default, as the server does.

Secrets are never in the configuration. Its `data.collector.secrets.*` keys name and configure the secrets provider a
run reads them from, and its `data.collector.credentials.<name>.origins` and `.issuers` keys bind each credential to
where it may go. A run that names a secret with no binding is refused at its start. [Security](../user/security.md)
tells what to bind.

## Running a worker

`run()` runs the worker on the calling thread and returns when nothing of the run runs any more. `runAsync()` runs
it on a thread of its own, named `dc-worker-<worker id>`, never on the JVM's common pool, and gives a
`CompletableFuture<Void>` that completes when the run has ended. `terminate()` asks the worker to stop; a stop before
the run starts stops it at once.

The worker does everything around a run itself, in this order:

1. It tells its worker observers, in the order they were added, that it starts.
2. It opens the producers of its topic, and of `<topic>-pages` when a feed keeps its pages.
3. It reads what an earlier run of the topic committed, so a run of the same topic [resumes](../glossary.md#resume)
   where that one stopped and never writes a position again.
4. It runs the engine, which runs the start function with the values of the parameters.
5. It tells the engine observers how the run ended.
6. It closes its HTTP client and the secrets client of its credentials, which wipes what it holds.
7. It discards what the run buffered and did not publish, so a later run never publishes it.
8. It closes its topics (unless the store is kept open), and closes a store it made.
9. It tells its worker observers, last added first, that it finished, with the status.

A step that fails does not keep the later ones from running. Its exception is the run's failure when the run had
none, and is suppressed under it otherwise.

### How a run ends

| Status | When | What `run()` does |
|---|---|---|
| `COMPLETED` | The start function returned without failure. | returns |
| `CANCELED` | The run was stopped with `terminate()`: its failure is a `TerminationException`, or has one as its cause. | throws the failure |
| `FAILED` | Anything else failed. | throws the failure |

A `WorkerObserver` is told the status, so an application tells a stop from a failure by the status. `run()` throws an
unchecked failure as it is, an `Error` as it is, and a checked one inside a `WorkerException`. `runAsync()` completes
its future exceptionally with the same. The failure of the engine may come wrapped in a `CompletionException`: the
example's feed, run with a `DestinationCheck` that refuses its origin (see below), threw this, and the observer was
told `FAILED`:

```
FAILED java.util.concurrent.CompletionException: io.descoped.dc.core.http.AddressGuard$AddressRefusedException: address.refused: https://api.example.com may not be reached: not ours
```

The cause is a class of a package core does not export. It extends `RunFailedException` (`io.descoped.dc.api.error`),
the plug-in API's base of a run's failures, as `WorkerException`, a failed HTTP answer, a value that cannot be
evaluated, a query that fails and a connector's refusal do. An application reads the message, which says what failed
and never shows a secret. It may look for a `RunFailedException` among the causes, and catches no failure by a class
of core.

### What a run did

What a run collected is in the content store. The example reads its topic back with a consumer of the store's content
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

Run against a source whose first page has the entries `a` and `b` and whose second has `c`, the status is
`COMPLETED`, the topic is `events`, and the stream holds the positions `a`, `b` and `c`, in that order. Each position
has the contents `entry`, the item as JSON (`{"id":"a"}`), and `manifest.json`, which describes each content. The
[content stream](../glossary.md#content-stream) and its guarantees are in [the concepts](../user/concepts.md).

A worker tells its observers only how it ended. What happened during the run (each request, page and position) is
told to the engine observers, below.

## A dry run of one page

`DryRun.run` tries a request function, a feed or a crawl of a model against a saved response. Nothing is sent and
nothing is stored. The server's `POST /specifications/dry-run` calls it.

```java
static DryRun.Result tryPage(Specification specification, byte[] page) {
    return DryRun.run(specification, "events",
            new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")), page),
            Map.of(), Map.of(), Map.of());
}
```

The arguments are the model, the id of the function, the saved response, the values of the specification's parameters as
text (as a task gives them), the arguments of the function's own parameters (as a call gives them, and a feed's paging
value under its name), and the configuration, from which it reads the settings (`data.collector.settings.*`), the secret
headers (`data.collector.secret-headers`) and the headers dc adds.

It refuses a journey and a function of a connector before anything else. It checks the model then, as a worker does
with the values given, and throws the `PlanException` of the check. Then the engine runs the function's own steps on
the saved response. A feed runs its first page, then reads its `next` and
its `stop`. A crawl fetches one entry: its URL, or the argument `url`, at the depth of the argument `depth`.

It differs from a run in these ways:

- The HTTP client answers the function's own request with the saved response, once. A `call` is reported with its
  arguments and the request its function would send first, and not followed. A redirect is reported by the origin it
  leads to, and not followed.
- Nothing is stored. What the items would store is given back by position, and the page's
  [page mark](../glossary.md#page-mark) is given back without a page being written.
- No [login](../glossary.md#login) runs. A request that uses one is shown with each header of the login as `****`.
- No secret is read, no fetcher of a plug-in is called, no signer is called, no processor runs, and no entry limit
  applies. A crawl reads no `robots.txt` and no sitemap, and follows no link.
- Every value under a secret name is shown as `****`.

It throws `DryRunRefusedException` for what it cannot try: a function the specification does not have, a journey, a
function of a connector, a missing or unknown argument, a feed whose start is a request when the arguments do not
give its paging value, a function with a `process` step, a saved response whose status `retry while` would send
again, and a default of a parameter that cannot be evaluated without a value the dry run does not read (give the
parameter a value).

| Component of `DryRun.Result` | What it holds |
|---|---|
| `function` | the id of the function tried |
| `request` | the request the saved response answered (`SentRequest`: method, URL as filled in, headers with secret values masked, the login it uses, and the headers a run would add where the text sets none, such as `User-Agent` and `Accept-Encoding`), or `null` when a value of the request failed |
| `items` | each item's position, what it would store (`Stored`: key, whether it is the entry itself, content type, size, SHA-256, the text of up to `TEXT_LIMIT`, 4096, bytes, and the state stored with an entry) and the calls it made |
| `calls` | the calls made outside the items |
| `next`, `ends`, `endOfStream` | a feed's next paging value, whether the feed ends at the page, and whether the page found no items |
| `keptPage` | the page mark the page would be kept with in `<topic>-pages`: its kind, key and fields, without the state |
| `failure` | the failure that ended the steps, with its causes, or `null`; what the steps did before it is in the other components |
| `limits` | the limits that would hold for the host of the request now (`HostLimitsPreview`, with the host limiter's `HostStatus` and the units of the host's budgets the request would cost) |
| `redirect` | the origin a saved redirect leads to |
| `crawl` | what a crawl would do with its entry (`CrawledEntry`: its outcome, kind, directives and links with their fates) |

For the example's saved page, the items are `a` and `b`, each storing its entry (`{"id":"a","title":"first"}`), `next`
is `2`, `ends` is `false`, and `keptPage` is
`{"kind":"page","key":"e73b76a4b6540642","function":"events","values":"e3b0c44298fc1c14","page":1,"next":2}`. The
example's test asserts the items, the URL `https://api.example.com/events?page=1` and `next`, and that the scripted
source got no request.

## Refusing destinations

An application that must hold a run to some destinations gives the builder a `DestinationCheck`. It is a functional
interface with one method, `Optional<String> refusal(URI origin)`: the reason in words, or empty when the origin may
be reached. The origin is the scheme, the host and a port that is not the scheme's own.

```java
Worker.newBuilder()
        .specification(model)
        .destinationCheck(origin -> origin.getHost().endsWith(".example.com")
                ? Optional.of("not ours") : Optional.empty())
        ...
```

It is asked before anything is sent to an origin and before the origin's name is resolved: for every request and
each hop of a redirect, the requests of a login (an `oauth` issuer's metadata and token endpoint too), `robots.txt`
and sitemaps, the URLs a [journey](../glossary.md#journey) opens (its authorization endpoint too), the request a
plug-in [fetcher](../glossary.md#fetcher) is given and the URL it ends on, and each URL such a fetcher asks about with
`FetcherContext.mayReach`. A reason fails the request with `address.refused`, and the reason is part of the message.
A check that throws refuses. It is called from the threads of the run, several at once.

It can only refuse. An origin it lets through is held to dc's address guard as without it, which refuses loopback,
private, link-local, shared and metadata addresses for a host the text does not write, and a metadata address for any
host. It does not see an origin that `data.collector.http.host-mapping` sends elsewhere, where a plug-in fetcher
connects by its own means, where a journey's browser goes by itself, or what a function, a signer, a processor, a
content store or a secrets provider connects to. `DestinationCheckTest`, in the tests of core, holds the ways dc reaches
an origin and the mapped origin; `DestinationCheckFetcherTest`, in the integration tests, holds a plug-in fetcher's.

## Printing and formatting

### Printing a model as text

`SpecificationPrinter.print(model)` gives the text of a model, in the one layout of the language, without comments.
It prints in the built-in language; `print(model, language)` prints in another, such as `SpecificationCheck.language()`
for a model that uses a plug-in's feature. A `PrintResult` has the text, or diagnostics with the `print.*` codes of
`PrintCodes`, never both. A diagnostic is
what the model holds that the text cannot say: a name that is not a name of the language, a text with a line break, a
duration no unit gives exactly, a model the reader would refuse, or blocks nested deeper than 64.

For every model that prints, reading the text back gives a model equal to it, also in the order of every list and
map. The one exception is the order of the functions: the start function is printed first. An application that builds
or changes a model in code can print it to store it, show it or send it to a server. The example's model prints as:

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

The printer puts only the blank lines of the layout, so the blank line the author wrote after `topic` is gone.

`print(model, language, notes)` prints comments as well: each line of a `PrintNotes` is printed as `// line` on a line
of its own before the statement at its place. A place is the specification, its topic, a parameter, the source, a
login, or a function, a step or a line of a function by its `StepAddress`. The reader reads no comment, so the text
still reads back to the model. A note with a line break (`print.note-line`), or at a place the model does not have
(`print.note-place`), is a diagnostic, and there is no text.

### Drafting a model from an API document

`SpecificationDrafts.draft(outline, choices)` (package `io.descoped.dc.dsl.model.draft`) turns the outline a reader of
API documents gives (`ApiDocumentReader.read`, of the plug-in API) into a `Draft`: the model, its notes and its warnings
(`draft.*` codes of `DraftCodes`). `DraftChoices` gives the specification's id and topic. It is a pure function and
fetches nothing. The application prints the draft with its notes, reads the text back and checks it, as the image's
`draft` command does ([drafts](../user/drafts.md)). The OData and OpenAPI readers (`odata`, `openapi`) are plug-ins
([writing plug-ins](plugins.md#a-reader-of-api-documents)), found on the path as the other providers are. The test kit's
`Drafts` does the same steps in a test ([the test kit](testkit.md#contracts-and-drafts)).

### Formatting a text

`SpecificationFormatter.format(file, text)` (module `io.descoped.dc.dsl`) prints a text in the same layout and keeps
its comments and a blank line where the author wrote one or more. It has no options. It reads the built-in language;
`format(file, text, language)` formats a text that uses a plug-in's feature. A text with a mistake is not
formatted: the `FormatResult` has its mistakes as `SyntaxDiagnostic`s and no text. Formatting the example's text gives
it back unchanged. A text with no function gives no text and this mistake:

```
messy.dc:1:1 syntax.missing: the specification has no function (get, post, put, delete, feed, crawl, journey), which it must have
```

`SpecificationParser.parse(file, text)` gives the syntax tree (`io.descoped.dc.dsl.syntax.SpecificationFile`) and the
mistakes, as much of the tree as it could read. `SpecificationFormatter.format(tree)` prints a tree without
mistakes. The parser reads a text once, nests at most `MAX_NESTING` (64) blocks and reports at most
`MAX_DIAGNOSTICS` (100) mistakes. The parser, the tree, the reader and the printer are described in
[the language in code](language.md), and the layout's rules in [the core of the language](../language/core.md).

## What an application gives a worker

### Functions, signers, fetchers, query languages and connectors

A deployment gives specifications functions, signers of requests, fetchers, query languages and connectors as
providers of the plug-in API: `FunctionProvider`, `SignerProvider`, `FetcherProvider`, `QueryLanguage` and
`ConnectorProvider`. An embedded worker finds the providers on the application's module path or class path, with the
`ServiceLoader`, once for the JVM. A provider on the module path is registered with `provides` in its
`module-info.java`, and on the class path in `META-INF/services`. Every worker of the JVM shares them, so they are
thread-safe.

Each provider is a [feature](../glossary.md#feature) of the language. A specification names it with its version on its
`uses` line, `uses api 1, sign 1`, and calls a function as `sign.hmac(body)`, a signer with `signed by
provider.signer(...)`, a fetcher with `fetch with name(...)`, and a connector by its name as the word of its function
(`sharepoint contoso { ... }`). A text that names a provider the JVM does not have is refused by the check at its `uses`
line (`spec.unknown-feature`). Two providers of one name, or a name that is a word of the language, fail every check and
every build with an error that names it. dc's walk of a connector reads the `data.collector.walk.*` keys
([configuration](../user/configuration.md)), and what a walk stores is in [connectors](../user/connectors.md). Writing a
provider is in [plug-ins](plugins.md).

The server finds the plug-ins it ships on its module path, as an embedded application finds what is on its path, and
loads other people's plug-ins from a folder, each in a module layer of its own. An embedded worker has no such folder:
what is on the path is what it has.

### Processors

A `process` step names a processor. A `ProcessorProvider` on the path registers one processor class under a name. A
class no provider registers is registered with `processor(MyProcessor.class)` and named by its qualified name. dc
never loads a class by a name the text gives: a name that is neither a provider's nor registered fails `build()` with
`UnresolvedNameException`. dc makes a new processor each time a `process` step runs, so its class is public and its
package exported or open to dc, and calls it through its one method, `process(Processor.Input)`.

### Client certificates

A source that asks for a client certificate gets the bundle the worker loaded. `buildCertificateFactory(directory)`
scans a directory for bundles, and `useBusinessSSLResourceSupplier(supplier)` takes one `BusinessSSLResource`, such as
a `SecretManagerSSLResource` made with the configuration, which reads the bundle from the secrets provider
`data.collector.ssl-bundle.secrets.provider` names, configured with its `data.collector.ssl-bundle.secrets.*` keys. The
bundle used is the one the specification's `certificate` line names, unless the builder names one. The worker reads
it with the secrets client, so the JVM needs native access.

## Observers and metrics

A `WorkerObserver` is two callbacks, one when the worker starts and one when it finishes, each given a
`WorkerObservable` with the worker's id and the specification's id; the second is given the `WorkerStatus` too. They
are called on the thread of the run. A start callback that throws fails the run; a finish callback that throws makes
its exception the run's failure when the run had none, and the other observers are still told.

An `EngineObserver` (`io.descoped.dc.api.observer`) hears what happens during the runs of every worker of the JVM:
a worker starts and finishes, a run starts and ends, a request is sent, retried or fails, a feed starts and
completes a page, positions are released, and the host limiter changes a limit, pauses or blocks a host, waits for
units of a budget or ends a window. Every method does nothing by default, so
an observer overrides what it needs. It is a provider, registered with `provides` (and `META-INF/services` on the
class path), and found once, as the other providers are. The engine calls it on the thread that does the work, so it
must not block; a `RuntimeException` it throws is logged and does not fail the run. The worker, run, function and
position events carry the worker's id, so an observer can tell the workers of one JVM apart. The events carry no
bodies and no request headers.

Core provides one engine observer, `PrometheusEngineObserver`, so an embedded worker records Prometheus metrics with
nothing installed. It registers them in the Prometheus client's default registry (`dc_client_request_started`,
`dc_worker_started`, `dc_host_limit` and the others), which an application exposes with an exporter of its own
choosing. The metrics are listed in [operations](../user/operations.md). The server's health output of a running
worker comes from an observer it adds for the length of each run, through a package of core an application does not
read.

## What only the server does

The server is an application that embeds dc too, with more around it. An embedded worker has none of these unless
the application builds them:

- the HTTP endpoints, the bearer token, tasks and one task per topic ([the REST API](../user/rest-api.md));
- other people's plug-ins loaded from a folder, each in a module layer of its own;
- a [store of host state](../glossary.md#store-of-host-state) that keeps what the
  [host limiter](../glossary.md#host-limiter) learned across restarts and shares budgets among instances. An embedded
  worker keeps it in memory, its own unless `shareHostLimits()` is called;
- the endpoints that show the host limiter and clear a block, the health output, and the documents of the language's
  features.

How the server is put together is in [the server](server.md).

## Testing an embedding application

The example's test runs `Collect` against a scripted source on a host of its own, with
`data.collector.http.host-mapping` sending the text's origin there, and asserts the status, the positions, the contents
and the requests the source got. It tests the specification with the test kit's `SpecificationCase`: what it stores, and
that a run interrupted at an entry of the second page resumes to the same stream. [The test kit](testkit.md) tells how.
