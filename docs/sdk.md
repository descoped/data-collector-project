# The SDK

dc is an SDK as well as a server: a core that runs specifications, and plug-ins that give it what a deployment or a
domain needs. A plug-in is a module of its own that implements a service interface of the **plug-in API**
(`data-collector-api`, module `io.descoped.dc.api`) and needs nothing else of dc. It is added to the server by putting
it in a folder ([Installing a plug-in](#installing-a-plug-in)), without building dc or its image. A Java application
can also use dc without the server ([Embedding dc](#embedding-dc)). Whoever writes a specification or a plug-in tests
it against dc with [the test kit](#the-test-kit).

## The artifacts

The SDK's artifacts are on Maven Central, under the group `io.descoped.dc`, from 4.0.0 on: Maven's default
repository, so a build needs nothing but the dependency. Every module is built and released with one version, so a
plug-in is built for one version of dc; import the BOM to align them.

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.descoped.dc</groupId>
            <artifactId>data-collector-bom</artifactId>
            <version>4.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

| Artifact | For | Stability |
|---|---|---|
| `data-collector-bom` | one version for all of them | - |
| `data-collector-api`, the plug-in API | every plug-in | the stable packages below: semver from the first SDK release |
| `data-collector-testkit` | the tests of a specification or a plug-in: run a text against a source the test answers for, try a page, and assert on what a run did ([The test kit](#the-test-kit)) | stable: semver from the first SDK release |
| `data-collector-testutils` | every plug-in's tests: the contracts a plug-in passes ([The contracts of the plug-ins](#the-contracts-of-the-plug-ins)), the test server and the simulated sources | semver for the contracts and for the types [the test kit](#the-test-kit) gives; the rest may change |
| `data-collector-dsl`, `data-collector-dsl-model` | tools that read or print the text of a specification (editors, linters, generators) | what they accept follows the language's features and their versions ([language](language/README.md)); their Java API semver |
| `data-collector-core` | embedding dc in an application: `SpecificationReader` (dsl-model) reads a text, `SpecificationCheck` checks it, `Worker.newBuilder()` runs it with a content store, `DryRun` tries one page | the embedding API ([Embedding dc](#embedding-dc)): semver from the first SDK release; nothing else of it is an API |
| `data-collector-connector-content-stream-rawdata` | the content store `rawdata`, which the test kit runs a case with and an embedding application may write with | its provider name and configuration keys ([Administration: content store](administration.md#content-store)) |
| `data-collector-server-base` | the Undertow application that testutils' test server runs on | not stable in 4.x |

Nothing else is on Central. The server, `data-collector-server`, and the plug-ins it ships (`data-collector-query-css`,
`data-collector-fetcher-browser`) are in the image, `descoped/data-collector` on Docker Hub
([Administration: the Docker image](administration.md#the-docker-image)). The content store `discarding` and the store
of host state `postgres` are built from the tag of the version
(`./mvnw package -pl data-collector-limits-postgres -am`). SNAPSHOTs of every module but the samples and the
simulators are at `https://maven.descoped.io/` ([Developer guide: dependencies](developer-guide.md#dependencies)).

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
| `io.descoped.dc.api.fetch` | yes | the fetchers (`fetch with name(...)`): `FetcherProvider`, `Fetcher`, `FetchRequest`, `Fetched`, `FetcherOption`, `FetcherContext` (with the most of a body and `mayReach`, dc's guard for the requests a fetcher makes of its own), `FetchFailedException`, a failure with a reason dc logs, and `BodyTooLargeException`, and `FetchInfo`, what a fetch gave, which a content store is given with each content; and the browser session of a journey ([journey](language/journey.md)), which a fetcher whose provider says `sessions()` opens with `Fetcher.session(SessionRequest)`: `Session` (`go`, `type`, `click`, `select`, `waitFor` a `SessionWait`, `waitForRedirect`, the redirect of a login a session opened with a `SessionRedirect` (`SessionRequest.redirect()`) catches before it leaves the browser, `page`, `cookies` and `close`) and `SecretInput`, a secret to type, whose bytes a session reads inside `withSegment` as a `MemorySegment` off the Java heap, with a workspace of guarded memory to build what it sends in, and whose `mayGoTo` says the origins it is bound to; `close` may come from another thread while a step that did not stop at its interrupt is still in a method, and ends it |
| `io.descoped.dc.api.query` | yes | the query languages, found by name: `QueryLanguage`, `CompiledQuery`, `QueryBinding`, `QuerySyntaxException`, `QueryException` |
| `io.descoped.dc.api.content` | yes | the content stores (`content.stream.connector`): `ContentStoreInitializer`, `ContentStore`, `ContentStream` and its producers, consumers and buffers, `BufferingContentStore`, what every store does the same way, `MetadataContent`, the limits and the topic names |
| `io.descoped.dc.api.limits` | yes | the stores of host state (`data.collector.limits.store`): `HostStateStoreInitializer`, `HostStateStore` and the values it keeps |
| `io.descoped.dc.api.observer` | yes | the engine observers: `EngineObserver` and the events it is told |
| `io.descoped.dc.api.health` | yes | the health resources: `HealthResource` and its annotations (the server shows its own; it looks for none in a plug-in) |
| `io.descoped.dc.api.ids` | yes | the ids of messages: `TimeOrderedIds`, UUIDv7 and their order |
| `io.descoped.dc.api.error` | yes | `ExecutionException`, the failure of a run |
| `io.descoped.dc.api.model` | yes | the model of a specification as an author writes it, which a plug-in reads: records in sealed families |
| `io.descoped.dc.api.plan` | yes | the checks of a model and their diagnostics (`ModelChecks`, `Diagnostic`, `StepAddress`, `PlanException`, `Origin`), which tools read and the embedding API gives |

The module's package `io.descoped.dc.api.internal`, which finds the providers for dc, is exported to core and the
server alone: a plug-in cannot read it, and it is no part of the plug-in API.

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
API alone (and on `data-collector-testutils` and [the test kit](#the-test-kit) in its tests), never on core, and it names
no word of the core.

The direction is one way: core never depends on a plug-in, never names one, and knows no domain. When it is unclear
where a thing goes: if a second, unrelated source would use it as it is, it is the SDK's; if it exists for one
vendor, product or domain, it is a plug-in.

The plug-ins of this repository hold to it: `data-collector-query-css` (the query language `css`, on jsoup), the
content stores `data-collector-connector-content-stream-discarding` and `-rawdata`, and the store of host state
`data-collector-limits-postgres` each require `io.descoped.dc.api` and their own libraries, nothing of core.

The build holds the boundary: `SdkBoundaryTest` (in `data-collector-samples/enhetsregisteret-worker`, which is built
last and has every module of the reactor on its class path) reads the module descriptor, the classes and the resources
of each built module, and fails when

- a plug-in (every module of dc but `io.descoped.dc.api`, `.dsl`, `.dsl.model`, `.core`, `.application` and
  `.server`, so a new module is a plug-in unless it is named there) requires a module of dc other than
  `io.descoped.dc.api`;
- the plug-in API, the language (`io.descoped.dc.dsl`, `io.descoped.dc.dsl.model`) or core requires a plug-in, or a
  class or resource of theirs names a plug-in's module or package;
- a class or resource of the plug-in API, the language or core holds the name of a closed source of the samples (an
  agency or a vendor, a short list in the test); their tests may;
- a module at the top of the repository with a `module-info.java` is not on its class path, so none is left unread
  (the sample `data-collector-samples/embedding` is an application, not a part of dc, and is not read).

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
`data-collector-testutils` (and on [the test kit](#the-test-kit) to run a specification with it). The service is
registered both ways: with `provides` in `module-info.java` for the module path, and in `src/main/resources/META-INF/services/<the interface's name>` for the class path. Its class is public,
with a public constructor without parameters that is cheap and does no I/O; it does not need to be exported. A
**processor** is the exception: dc makes the processor's own class (`ProcessorProvider.processorClass()`) for each
`process` step, so that class is public and its package exported or open to dc.

Then:

- A query language, a provider of functions or signers, and a fetcher are features of the language: each gives its
  name, its version and the meaning of what it adds, which the server serves as the feature's JSON document
  (`GET /language/<name>/<version>`), and a specification names it on its `uses` line.
- A query language says what a request whose answer it reads accepts ([below](#the-media-type-of-a-query-language)).
- A content store extends `BufferingContentStore`.
- Its tests extend the contract of its kind and pass ([The contracts of the plug-ins](#the-contracts-of-the-plug-ins)):
  every plug-in of a kind behaves the same from the caller's view.
- The server loads it from the folder of the plug-ins ([Installing a plug-in](#installing-a-plug-in)); an application
  that embeds dc puts it on its module path or class path. The server image ships `rawdata`, `css` and `browser`.

See [Writing a content store connector](developer-guide.md#writing-a-content-store-connector) for a worked example,
and [Fetchers](developer-guide.md#fetchers) for the fetcher interface.

A fetcher gives each body decoded. dc decodes a content coding (`gzip`, `deflate`) only for its own `http`, and sends
a fetcher no `Accept-Encoding`: a fetcher that speaks HTTP negotiates the codings it can decode and decodes them
itself. dc holds what a fetcher gives to the most of a body, and reads its kind as it reads that of `http`'s answer
([The body of an answer](language/api.md#the-body-of-an-answer)).

## The media type of a query language

dc sends an `Accept` with every request whose text sets none, from what reads the answer
([The headers dc adds](language/api.md#the-headers-dc-adds)). `QueryLanguage.accept()` is a language's part of that:
the value of the header for a request whose answer only queries of that language read. By default it is
`contentType()`, the form the language writes its items in; a language that reads more says so, as `xpath` does
(`application/xml, text/xml;q=0.9`) and `css` (`text/html, application/xhtml+xml;q=0.9`). A language that reads
anything gives `*/*`; one that reads its input (`readsInput()`) is never asked. `QueryLanguageContract` holds that it
is a list of media ranges, the same each time.

## Embedding dc

The records the embedding API gives are for an application to read: a minor version may add a component to one, so
build none and match none by record pattern.

A Java application uses dc without the server: `SpecificationReader` reads the text of a specification,
`SpecificationCheck` checks it, a `Worker` runs it with a content store, and `DryRun` tries one page against a saved
response. [`data-collector-samples/embedding`](../data-collector-samples/embedding) is such an application, a named
module, whose test runs it against a scripted source.

It depends on `data-collector-core`, `data-collector-dsl-model` and a content store connector, which it opens by name
([Using dc as a library](developer-guide.md#using-dc-as-a-library) has the Maven dependencies):

```java
module com.example.collector {
    requires io.descoped.dc.core; // gives the plug-in API, io.descoped.dc.api, too
    requires io.descoped.dc.dsl.model;
}
```

In short, what the sample does:

```java
ReadResult read = SpecificationReader.read("events.dc", text);
if (read.hasErrors()) {
    throw new PlanException(read.diagnostics());
}
Specification specification = read.specification();
SpecificationCheck check = SpecificationCheck.of(specification);
if (check.hasErrors()) {
    throw new PlanException(check.diagnostics());
}

// one page of the feed "events" against a saved response: nothing is sent and nothing stored
DryRun.Result page = DryRun.run(specification, "events",
        new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")), savedPage),
        Map.of(), Map.of(), Map.of());

Map<String, String> configuration = Map.of(
        "content.stream.connector", "rawdata",
        "rawdata.client.provider", "memory");
AtomicReference<WorkerStatus> status = new AtomicReference<>();
try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
    Worker worker = Worker.newBuilder()
            .specification(specification)
            .configuration(configuration)
            .contentStore(store)
            .workerObserver(new WorkerObserver(_ -> {
            }, (_, ended) -> status.set(ended)))
            .build();
    worker.run();
    // read what the run published: store.contentStream().consumer(worker.topic())
}
```

### The embedding API

Core exports two packages to an application. Both are stable: from the first SDK release a minor version only adds to
them, and a removal or a change needs a major. Their signatures have types of the JDK, of the plug-in API and of these
two packages only.

| Package | What it holds |
|---|---|
| `io.descoped.dc.core.executor` | `Worker` and `Worker.WorkerBuilder`; `WorkerObserver`, `WorkerObservable` and `WorkerStatus`; `SpecificationCheck`; `DryRun` with its records, and `HostStatus`; `DestinationCheck`; the failures `WorkerException`, `TerminationException`, `ParameterException`, `UnresolvedNameException` and `DryRunRefusedException` |
| `io.descoped.dc.core.certificate` | the client certificate bundle a caller gives a worker: `BusinessSSLResource`, and `SecretManagerSSLResource`, which reads one from a secrets provider ([Client certificates](developer-guide.md#client-certificates)) |

Nothing else of core is an API. On the module path an application cannot read the rest (a few packages are exported to
dc's server alone); on the class path Java holds nothing back, and what is in another package may change in any
version. `EmbeddingApiTest`, of core, holds the exports, the types of the two packages and their signatures. The
builder's methods are listed in the [developer guide](developer-guide.md#running-a-specification), and the
configuration a worker reads in [Worker configuration](developer-guide.md#worker-configuration).

An application that must hold a run to some destinations gives the builder a `DestinationCheck`
(`destinationCheck`): why an origin may not be reached, or nothing. It is asked before anything is sent to an origin,
and before its name is resolved: for every request and hop of a redirect, a login's requests (an `oauth` issuer's
too), `robots.txt` and sitemaps, the URLs of a journey, the request a fetcher of a plug-in is given and the URL it
ends on, and what such a fetcher asks `FetcherContext.mayReach` about. It can only refuse: what it lets through is
held to [the address guard](administration.md#redirects-and-the-address-guard) as without it. It is not asked about an
origin `data.collector.http.hostMapping` sends elsewhere, and it does not see where a journey's browser goes by
itself (its redirects, what its pages load) or what a plug-in connects to by itself.

### How a run ends, and what it did

- `build()` refuses a specification this worker cannot run with a `PlanException` (the check found an error), an
  `UnresolvedNameException` or a `ParameterException`.
- `run()` returns when nothing of the run runs any more, and throws the run's failure, an unchecked exception (a
  checked one inside a `WorkerException`); `runAsync()` gives a future of the run.
- A `WorkerObserver` is told the status: `COMPLETED`, `FAILED` or `CANCELED`. A run stopped with `terminate()`
  throws too: its status tells it from a failure.
- What the run collected is in the content store.
- To follow a run as it goes, provide an `EngineObserver` (`io.descoped.dc.api.observer`), which hears the events of
  every worker of the JVM ([Metrics](developer-guide.md#metrics)). core's own records Prometheus metrics.

An application's plug-ins (a query language, functions, signers, a fetcher, a processor, a content store, an engine
observer) are on its module path or class path, where dc finds them. What the server does besides is its own: it
loads plug-ins from a folder, keeps what the host limiter learns in a store of host state and lets an operator end a
block, and serves the documents of the language's features.

### The flags of the JVM

- `--enable-preview`, always: dc is compiled with JDK 27's preview features on (structured concurrency).
- `--enable-native-access=io.descoped.safe` where a secrets client is used (`ALL-UNNAMED` on the class path):
  a specification with a `secret '...'` or a login with a key or a client secret, a content store that encrypts, a
  certificate bundle from a directory's `secret.properties` or a secrets provider. Without it the secrets client
  refuses to start.

```sh
java --enable-preview --module-path mods --module com.example.collector/com.example.Collector
```

On the module path, a content store or a query language in `mods` is resolved without a `requires`: the plug-in API
declares `uses` for every service it has.

## Installing a plug-in

The server loads plug-ins from the folder `data.collector.plugins.dir`. The image sets it to `/opt/dc/plugins`, which
is there in all three variants, empty and owned by root, so the server cannot write in it. When the setting is not set
or blank, or the folder is not there, there are no plug-ins.

**Each folder in it is one plug-in**: its jar and the libraries it brings, all directly in that folder.

```text
/opt/dc/plugins/
  bank-signer/
    bank-signer-1.4.0.jar
    some-library-2.0.jar
  limits-postgres/
    data-collector-limits-postgres-MAJOR.MINOR.PATCH.jar
```

The libraries of a plug-in are its runtime dependencies
(`mvn dependency:copy-dependencies -DincludeScope=runtime`, beside its own jar); the modules dc has already may be left
out. Mount the folder on the image, or build an image of your own on dc's:

```sh
docker run --volume "$PWD/plugins:/opt/dc/plugins:ro" ... descoped/data-collector:MAJOR.MINOR.PATCH
```

```dockerfile
FROM descoped/data-collector:MAJOR.MINOR.PATCH
COPY plugins/ /opt/dc/plugins/
```

At its start the server, and the image's [check of specification files](administration.md#checking-a-specification-file),
loads them:

- Each plug-in has a **module layer of its own**, above dc's, so two plug-ins can bring two versions of one library.
- **A module dc has is taken from dc** (the plug-in API, SLF4J, Jackson, the secrets client, ...): the plug-in's copy
  of it is not read. What dc has only on its class path is not seen by a plug-in, which brings its own.
- Every kind of provider is found: content stores, stores of host state, processors, fetchers, functions, signers,
  query languages and engine observers. A plug-in's query language, functions, signers and fetcher are listed by
  `GET /language` with their documents, as dc's own are, and a specification names a feature and a version, never a
  class.
- **All of them or none.** Every provider of every plug-in is made and checked before any is installed, and one that
  cannot be installed stops the start, with a message that names its folder and says why in names of modules, classes
  and providers. What a plug-in throws is named by its class alone.

The start is refused when

- a jar lies directly in the folder of the plug-ins, a plug-in's folder holds no jar or holds a folder, or two of its
  jars are the same module;
- a jar cannot be read as a module, or the plug-in does not resolve: a module it requires is not there (also a module
  of the JDK that the runtime lacks), or a package is split;
- a jar that gives a provider has no `module-info`, or a module of the plug-in requires a module of dc other than
  `io.descoped.dc.api` (a library the plug-in brings may be without a `module-info`; this rule covers named modules
  only, since a library without one reads every module of dc: a plug-in runs with dc's rights either way);
- the plug-in gives dc no provider;
- a provider cannot be made, or cannot give its name;
- two providers, of two plug-ins or of one plug-in and dc, give one name: a feature of the language, a content store,
  a store of host state (`local` is dc's) or a processor; or the language's rules refuse a provider (a name that is a
  word of the language, a signer that names no header, ...);
- dc cannot make a processor's class.

Hidden files and folders (a name that starts with `.`) and files that are not jars are not read.

### What a plug-in must know

- dc calls a provider with the application's class loader as the thread's context class loader. A library that looks
  its own services up with that loader (JDBC's `DriverManager`, some XML and JSON libraries) does not find what the
  plug-in brought: give it the plug-in's class loader or module layer (`ServiceLoader.load(layer, ...)`), as the store
  `postgres` does for its JDBC driver.
- Only the kinds above are loaded from the folder. A secrets provider, a rawdata provider, an authentication provider
  and a health resource of a plug-in are not: dc looks for them on its own module path and class path alone.

### The modules of the JDK

The image's runtime holds the modules of the JDK that dc and its libraries use, and these for plug-ins, so a plug-in
may require any of them:

`java.base`, `java.logging`, `java.management`, `java.naming`, `java.net.http`, `java.security.jgss`,
`java.security.sasl`, `java.sql`, `java.transaction.xa`, `java.xml`, `java.xml.crypto`, `jdk.crypto.cryptoki`,
`jdk.crypto.ec`, `jdk.unsupported`

`java` resolves every module of the runtime (`--add-modules ALL-SYSTEM`). A plug-in that requires a module the runtime
does not hold is refused at start; a library without a `module-info` that uses one fails only when it uses it, so list
in the plug-in's `module-info` what its libraries need.

### Trust

**A plug-in is code that runs with the server's rights.** It can read what the server reads, its configuration and its
secrets included, reach what the server reaches, and write what it writes. dc checks no signature of a plug-in. Install
only plug-ins you trust, and mount them read-only.

## The test kit

`data-collector-testkit` is how a specification, or a plug-in a specification uses, is tested against dc itself,
without knowing what is inside it. A test names the text of a specification, answers for its source, runs it, and
asserts what a caller of dc can see: the stream and its pages, the requests the source got, and how the run ended.
The kit is a library for a test's class path (JUnit 6), and its POM brings core, the reader of a text, testutils and
the `rawdata` content store, which a case keeps in memory:

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-testkit</artifactId>
    <scope>test</scope>
</dependency>
```

The test's JVM has the flags of every JVM that runs dc ([The flags of the JVM](#the-flags-of-the-jvm)). A plug-in
under test is on the test's class path, registered in `META-INF/services`, as a deployment's is.

```java
@ExtendWith(TestServerExtension.class)
class EventsTest {

    @Inject
    TestServer testServer;

    @Test
    void thatEveryEventIsCollected() throws InterruptedException {
        try (SpecificationCase events = SpecificationCase.of(testServer)) {
            events.scripted("https://api.example.com"); // the origin the text names goes to the scripted source
            events.source().script(request -> Answer.json("1".equals(request.query("page"))
                    ? """
                      {"entries": [{"id": "a"}, {"id": "b"}], "next": 2}"""
                    : """
                      {"entries": [{"id": "c"}], "next": null}"""));

            // one page, with nothing sent and nothing stored
            DryRun.Result page = events.dryRun(text, "events", Answer.json("""
                    {"entries": [{"id": "a"}], "next": 2}"""));
            assertEquals(List.of("a"), page.items().stream().map(DryRun.Item::position).toList());

            // a run, a run interrupted at "c", and its resume: the same stream, each entry once
            events.assertResumes(text, "events", "c");

            assertEquals(List.of("a", "b", "c"), events.positions("events"));
            assertEquals(List.of("1", "2"), events.pages("events"));
        }
    }
}
```

**Map every origin the text names.** A request goes to the test's source when its origin is mapped. One for an origin
that is not mapped fails with `address.refused` before anything is sent or its name resolved, and the message names
the origin: a test reaches no real service by accident. A loopback address written as one (`127.0.0.1`, `[::1]`;
`localhost` is a name) needs no mapping, and `allowRealRequests()` is how a test that means to call the real service
says so. The mapping is of dc's own requests: a fetcher of a plug-in given a mapped origin connects where it connects,
a journey's browser goes where its own redirects and pages lead, and a function, a processor or another plug-in that
connects by itself is not asked about (the case gives its worker a `DestinationCheck`, which
[The embedding API](#the-embedding-api) describes).

| What | How |
|---|---|
| a source the test scripts | `scripted(origin)`, then `source()`: `script`, `hold`, `answerHeaders`, and `requests()` and `lines()`, what it got. `SpecificationCase.ORIGIN` (`https://source.test`) is mapped from the start |
| a recorded source | `recorded(origin, name)`: the folder `recorded/<name>/` on the class path (`RecordedSource` says its form); `RecordedSource.requests(name)` is what it got |
| another URL | `map("origin=URL")`, the setting `data.collector.http.hostMapping` |
| the real service | `allowRealRequests()`: an origin that is not mapped is then the real one |
| what a caller gives a worker | `configure(key, value)`, and `worker(builder -> ...)` for a parameter, a header, a topic, a processor or a limit |
| secrets | `secrets(directory, values)`, and `bindOrigins` and `bindIssuers`, which an operator's configuration says in a deployment |
| the check of a text | `SpecificationCase.read(text)` fails on a diagnostic; `build(text)` builds the worker and does not run it |
| a run | `run(text)` until it ends; `start(text)` gives a `Run` to stop while the source holds a request (`SpecificationCase.await` waits for a state the test sees) |
| how it ended | `Ending`: `assertCompleted()`, `assertFailed(inMessage)`, `status()`, `causes()`, `isStopped()` |
| what it wrote | `positions(topic)`, `messages(topic)` (each `Message`'s position and contents), `pages(topic)`, the paging values of the pages a feed completed; `store()` |
| one page without a run | `dryRun(text, function, answer)`, with values of parameters and arguments |
| the guarantees of the stream | `assertResumes(text, topic, position)`: the store refuses the publish of the position, and the run that resumes must give the stream of a run nothing disturbed. `StreamGuarantees.broken` checks three streams a test made its own way |
| a store that fails | `run(text, RefusingContentStore.refusingFrom(store, topic, position))` |

A plug-in's test also extends the contract of its kind ([below](#the-contracts-of-the-plug-ins)): the contract holds
what every plug-in of the kind does, and a case of the kit holds what a specification does with it.
[`data-collector-samples/embedding`](../data-collector-samples/embedding) tests its specification with the kit, and
the sample query language `lines` of the enhetsregisteret sample (`QueryLanguageProviderTest`) is run by a case.

**What is stable.** From the first SDK release a minor version only adds to these, and a removal or a change needs a
major:

| Module | Stable |
|---|---|
| `data-collector-testkit` | the package `io.descoped.dc.testkit`: `SpecificationCase`, `Run`, `Ending`, `Message`, `StreamGuarantees`. `TestKitApiTest` holds that no class of the engine is in a signature |
| `data-collector-testutils` | what the kit's signatures and the table above name: `ScriptedSource` with its `Answer`, `Received` and `Hold` (`io.descoped.dc.test.simulator`), `RecordedSource` (`.recorded`), `RefusingContentStore` (`.content`), `TestServer`, `TestServerExtension` and `TestUriResolver` (`.server`); and the contracts (`.contract`) |

The rest of testutils may change in any version: it is what dc's own tests need, the simulated site, OAuth provider and
browsers among it. The kit's own signatures take types of the plug-in API and of the embedding API, so they are held
as those are.

## The contracts of the plug-ins

Each kind of plug-in has a contract in `data-collector-testutils` (package `io.descoped.dc.test.contract`): an abstract
JUnit class whose tests hold what dc relies on of every plug-in of that kind, from the caller's side, and nothing a
plug-in may decide for itself. A plug-in's test class extends its kind's contract, gives the plug-in and what the
contract asks of it (a sample document, a call, the options of a request), and passes. A plug-in that cannot do what a
test asks (a fetcher that never gives a file, a language that cannot fail at run time) says so through the contract's
own hook, and the test then holds what follows from it; no test is skipped. Every contract that reads for a secret
reads a failure's message and its causes', and the plug-in's log at every level (`CapturedLog.open(loggers...)`): the
loggers of the contract's hook `loggers()`, the plug-in's package by default, to which a plug-in adds those of the
libraries it works with (the test of `http` adds the client's, `io.descoped.dc.core.http`, and its body handlers',
`io.descoped.dc.core.document`).

| Kind | Contract | The plug-in's test gives | What the contract holds |
|---|---|---|---|
| fetcher (`FetcherProvider`) | `FetcherContract` | the provider; the options that make its fetcher answer as each test asks (`Ask`: a page, a body in a file, an answer slower than the timeout, a failure, a redirect), or none when it cannot; whether it sends requests to the URL's origin | `open` and `close` once a run, and closing one run's fetcher leaves another run's at work; a body as bytes or a file, decoded of any content coding (the fetcher's own work, which the contract's site does not ask for), the file its owner's alone and still there after `close` until dc deletes it; an attempt slower than the timeout ends soon after dc interrupts it; an interrupt answered (an `InterruptedException`, or the thread's interrupt kept); no redirect followed: a redirect is given as the answer, its status and `Location`, and nothing is sent to where it leads (dc follows it, with the same fetcher, under its host limiter, the origins of the credentials and its address guard); the request's headers only to its origin; a secret header never in a log line, a failure's message, the details or the text of what is fetched; what is fetched, with a status or without, has what dc and the manifest's `FetchInfo` read; a fetcher whose provider offers sessions gives their options (`sessionOptions`), or says why they type nothing (`sessionsTypeNothing`, a test's double that runs no browser), and its session asks a `SecretInput` where it may go before it reads it, reads one that may once, on the thread that types, gives neither the page nor the cookies of the document it typed into, even after a wait on it matched, and both once it went to another page, and the secret is in no message or log line. The contract fetches from a site of its own (`ContractSite`: two origins on this machine and a folder, and a session's pages `/session/login` and `/session/next`) |
| query language (`QueryLanguage`) | `QueryLanguageContract` | the language; a document that holds a secret; a value query, a split query (or none), a text that is not a query with the place of its problem, and, where the language has them, a query that fails at run time, bytes that are not a document and a query with a binding | its name, version, meaning, what it gives and its `Accept`, the same each time, and what it says of itself holds for its queries; compiled once and run many; no state between runs (two documents, two values of a binding); the same compiled query safe on many threads; a syntax error a `QuerySyntaxException` with its range; a failure at run time, and bytes that are not a document (the test's own, a document cut inside a string, and a bare word, each holding a secret), a `QueryException` that shows nothing of the document in its message, its causes' or a line the language logs at any level (a parser's message may show a token of the document, so a parser's exception is never the cause), and a query that splits nothing, asked to split, an `UnsupportedOperationException` |
| functions (`FunctionProvider`) | `FunctionProviderContract` | the provider; a call of each function, with a secret in its text arguments, and whether the call fails; whether a function gives the same for the same values | names and arity known before a run, the same each time, no `key` argument; the arguments as given, each of its type, in a list it cannot change; a value it is given, and what it gives, never in a log line or a failure's message; safe on many threads |
| signers (`SignerProvider`) | `SignerProviderContract` | the provider; the arguments of each signer, with a secret in its text arguments and the contract's key for each `key` argument | names, arguments and headers known before a run, each header a token of HTTP once; a signature adds only the headers the signer names, each with a value, and leaves the request and the arguments as they were; a `SigningKey` is used to sign and its text and private key (PKCS#8 in Base64, and the scalar `d` as JOSE writes it, 32 bytes, in hex and Base64url) are never in a header, a log line or a message; the arguments and the headers never in a log line or a message; safe on many threads |
| engine observer (`EngineObserver`) | `EngineObserverContract` | the observer, made for a worker | no exception for every event of a run in the engine's order, of a run that completed, failed, was cancelled or never started; events it did not expect (a worker it never heard start, another worker, what the engine leaves empty); events from many threads at once; an observation, never `null`, for each request and write; it does not block. The engine's side, that an observer that throws changes nothing of a run, is core's `ThrowingObserverTest` |
| content store (`ContentStoreInitializer`) | `ContentStoreContract` | how a store is made with given limits; whether it keeps the content, whether its last positions outlive it, whether it encrypts | what every content store does from the caller's view ([Content store connectors](architecture.md#content-store-connectors)) |
| store of host state (`HostStateStoreInitializer`) | `HostStateStoreContract` | how a store is made; how a form is put in it as it is; whether it keeps what it holds after it is closed; a second store on the same storage, where there is one | what every store of host state does, its leases included ([Host limits](architecture.md#the-engine)) |

The plug-ins of this repository pass their contracts: the fetchers `http` (core's own, which is no provider: its test
calls the worker's `Client` as the engine does), `FilesFetcher` and `ScriptedFetcher`; the query languages `jq`,
`xpath`, `regex` and `css`; the sample providers of functions and signers of the enhetsregisteret sample; the engine
observers of core (`PrometheusEngineObserver`, `HealthWorkerMonitor`, and `EngineObservers`, all of them as one); and
every content store and store of host state.

A processor (`ProcessorProvider`) has no contract yet: no provider of processors exists outside the tests, and the
`process` step calls a processor through its one method on plain values, `process(Processor.Input)`.
