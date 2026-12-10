---
title: "The test kit"
description: "How to test a specification or a plug-in against dc itself, with a scripted or recorded source."
order: 4
section: Extend
---

# The test kit

This document tells how to test a [specification](../glossary.md#specification), or a [plug-in](../glossary.md#plug-in)
that a specification uses, with the module `data-collector-testkit`. It covers what the kit is for, how to add it to a
build, how a case is made and which sources it maps, how to run a case and assert on what it did, how to test a
plug-in with it, and what of it is stable. It is for authors of specifications and plug-ins who want tests, and for
those who change the kit.

## What the kit is for

The kit runs the text of a specification against dc itself, the same engine the server runs, and lets a test read
back what a caller of dc can see:

- the stream of the [topic](../glossary.md#topic) and its [pages](../glossary.md#page),
- the requests the source got,
- how the run ended.

A test written with the kit knows nothing of the engine's classes. It holds what a specification collects, whatever
the engine does inside. The kit is one package, `io.descoped.dc.testkit`, with five types:

| Type | What it is |
|---|---|
| `SpecificationCase` | One case: a text, the sources the test answers for, and a content store in memory that the test reads back. It builds, runs and dry-runs workers. |
| `Run` | A run of a worker on a thread of its own, which a test can stop and await. |
| `Ending` | How a run ended: the worker's status and what it threw. |
| `Message` | A message of a topic: its position and its contents by key. |
| `StreamGuarantees` | What three streams of one specification (undisturbed, interrupted, resumed) break of dc's guarantees. |

The sources and the test server come from `data-collector-testutils`, which the kit brings with it. Beside the
runner, the kit has a base, `data-collector-testkit-base`, which runs no specification and so depends on no engine: the
contracts of the plug-ins (`io.descoped.dc.testkit.contract`), the documents of a plug-in's feature
(`io.descoped.dc.testkit.language.FeatureDocuments`), golden files (`io.descoped.dc.testkit.golden.Golden`), the
captured log (`io.descoped.dc.testkit.log.CapturedLog`) and the heap canary (`io.descoped.dc.testkit.heap`). The kit
brings it; a plug-in whose tests run no specification depends on it alone.

## Adding the kit to a build

The kit is a library for a test's class path. Add it with test scope:

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-testkit</artifactId>
    <scope>test</scope>
</dependency>
```

The version comes from the BOM, `data-collector-bom`, which manages the kit and testutils with the other modules of
the SDK. [The SDK](sdk.md#the-artifacts) tells where the artifacts are published and how to import the BOM.

The kit's POM brings, with compile scope, `data-collector-api`, `data-collector-core`, `data-collector-dsl-model` (the
reader of a text), `data-collector-testkit-base`, `data-collector-testutils`, Jackson's databind, SLF4J and JUnit Jupiter. It brings the content store
`rawdata` with runtime scope, which a case keeps in memory.

The JVM of the tests needs the flags of every JVM that runs dc. JDK 27's preview features are on
(`--enable-preview`), for the engine's structured concurrency. A text that reads a `secret '...'` needs native access
for the secrets client, `--enable-native-access=ALL-UNNAMED` on the class path. This repository's samples set both in
the Surefire `argLine` of `data-collector-samples/pom.xml`:

```xml
<argLine>@{argLine} --enable-preview --enable-native-access=ALL-UNNAMED</argLine>
```

## A first case

A test class runs under `TestServerExtension`, which starts the test server of testutils on loopback and injects it.
A case is made from it with `SpecificationCase.of(testServer)`, and is closed at the end of the test. This is the
specification of the kit's own `SpecificationCaseTest`, a [feed](../glossary.md#function) of two pages of events:

```dc
specification events "Collect events" {
  uses api 1, jq 1
  topic "events"

  parameter kind = "all"

  feed events "https://api.example.com/events?kind=${kind}&page=${page}" {
    start page = 1
    items jq '.entries[]' key jq '.id' {
      store entry
    }
    next page = jq '.next'
  }
}
```

The test maps the origin the text names to the scripted source, scripts the two pages, runs the text and asserts on
the stream, the pages and the requests:

```java
@ExtendWith(TestServerExtension.class)
class SpecificationCaseTest {

    static final String API = "https://api.example.com";

    @Inject
    TestServer testServer;

    static Answer page(Received request) {
        return switch (request.query("page")) {
            case "1" -> Answer.json(FIRST);
            case "2" -> Answer.json(LAST);
            default -> Answer.text(404, "no such page");
        };
    }

    @Test
    void thatARunIsReadAsACallerSeesIt() throws InterruptedException {
        try (SpecificationCase events = SpecificationCase.of(testServer).scripted(API)) {
            events.source().script(SpecificationCaseTest::page);

            events.run(EVENTS).assertCompleted();

            assertEquals(List.of("a", "b", "c", "d"), events.positions("events"));
            assertEquals("{\"id\":\"a\"}", events.messages("events").getFirst().text("entry"));
            assertEquals(List.of("1", "2"), events.pages("events"));
            assertEquals(List.of("GET /events?kind=all&page=1", "GET /events?kind=all&page=2"),
                    events.source().lines());
        }
    }
}
```

`FIRST` is `{"entries": [{"id": "a"}, {"id": "b"}], "next": 2}` and `LAST` holds `c` and `d` with `"next": null`.

A case makes these settings when it is created:

| Key | Value | Why |
|---|---|---|
| `content.store` | `rawdata` | the store of the case |
| `rawdata.client.provider` | `memory` | the store lives in the JVM, opened with the case and closed with it |
| `data.collector.http.request.napOnRetryInMillis` | `0` | a retry does not wait |
| `data.collector.http.hostMapping` | `https://source.test=<the scripted source>` | the origin `SpecificationCase.ORIGIN` is mapped from the start |

The keys are described in [the configuration](../user/configuration.md).

## The sources a case maps

A request of a run goes to a source of the test when its origin is mapped. A mapping is a pair of the setting
`data.collector.http.hostMapping`, `origin=URL`, which sends the requests for the origin to the URL and keeps the
origin in the manifest. A case maps an origin in one of four ways:

| Method | Where the requests go |
|---|---|
| (none) | `SpecificationCase.ORIGIN`, `https://source.test`, goes to the scripted source from the start. Its name never resolves. |
| `scripted(origin)` | to the scripted source, which `source()` gives |
| `recorded(origin, recording)` | to a recording on the test's class path |
| `map(pairs)` | to any URL, as pairs of the host mapping, several joined with `;` |

**The scripted source.** `source()` gives the `ScriptedSource` of testutils, one in the JVM, which every new case
resets. A test gives it a script, a function from the request (a `Received`) to its `Answer`. `Answer.json`,
`Answer.xml` and `Answer.text` make an answer, and `after(duration)` delays it. A `Received` has the method, the target
(path and query), the headers, the body, `repeat` (how many requests of the same line came before it) and helpers
(`line()`, `path()`, `query(name)`, `header(name)`, `bodyText()`). `answerHeaders` adds headers to each answer, and
`hold` holds a request line back until the test releases it. The source keeps every request it got: `requests()` and
`lines()` (each request as its method and target), and `maxInFlight()`.

**A recording.** `recorded(origin, name)` serves the folder `recorded/<name>/` on the test's class path. The folder has
a `recording.json`, a list of exchanges, and the bodies as files beside it. This is the kit's own
`src/test/resources/recorded/events/recording.json`:

```json
[
  {
    "method": "GET",
    "target": "/events?kind=all&page=1",
    "status": 200,
    "headers": {
      "Content-Type": ["application/json"]
    },
    "body": "page-1.json"
  },
  {
    "method": "GET",
    "target": "/events?kind=all&page=2",
    "status": 200,
    "headers": {
      "Content-Type": ["application/json"]
    },
    "body": "page-2.json"
  }
]
```

A request is matched by its line alone, never its body. The same line may be recorded more than once: the answers are
given in order, and the last one again when they are used up. A request without a recorded answer gets 404 and is
listed as a miss. `RecordedSource.requests(name)` gives the requests the recording got:

```java
try (SpecificationCase events = SpecificationCase.of(testServer).recorded(API, "events")) {
    events.run(EVENTS).assertCompleted();

    assertEquals(List.of("a", "b", "c"), events.positions("events"));
    assertEquals(List.of("GET /events?kind=all&page=1", "GET /events?kind=all&page=2"),
            RecordedSource.requests("events"));
}
```

**Every other origin is refused.** A run of a case reaches no real service by accident. A request for an origin that
is not mapped fails with `address.refused` before anything is sent or its name resolved. The message names the origin
and tells how to map it. A host that is a loopback address written as one (`127.0.0.1`, `[::1]`) needs no mapping.
`localhost` is a name, so it is refused like any other. A redirect is a request of its own, so a redirect to an origin
that is not mapped is refused too. `allowRealRequests()` lifts the refusal for the workers the case builds after it:
an origin that is not mapped is then the real one, and dc's own [address guard](../glossary.md#address-guard) holds
as always.

```mermaid
flowchart TD
    request["a request of the run"] --> mapped{"is its origin mapped?"}
    mapped -- yes --> test["the test server: scripted source, recording or mapped URL"]
    mapped -- no --> literal{"is the host a loopback address written as one?"}
    literal -- yes --> sent["sent as written"]
    literal -- no --> real{"allowRealRequests()?"}
    real -- yes --> service["the real service, behind the address guard"]
    real -- no --> refused["address.refused, nothing sent, the name not resolved"]
```

The kit's `RealServicesTest` holds each branch. Its first test runs a text for `localhost`, which the case does not
map:

```java
Ending ending = items.run(specification(at("localhost")));

assertEquals(WorkerStatus.FAILED, ending.status());
String causes = ending.causes().toString();
assertTrue(causes.contains("address.refused: " + origin + " may not be reached"), causes);
assertTrue(causes.contains("scripted(\"" + origin + "\")"), causes);
assertTrue(causes.contains("allowRealRequests()"), causes);
assertEquals(List.of(), items.source().lines());
```

The refusal is a `DestinationCheck` that the case gives its worker ([embedding dc](embedding.md) describes the check).
It sees only dc's own requests. A fetcher of a plug-in that is given a mapped origin connects where it connects. A
[journey](../glossary.md#journey)'s browser goes where its own redirects and pages lead. A function, a processor or
another plug-in that opens a connection by itself is not asked. A test that gives the builder a destination check of
its own, with `worker(builder -> builder.destinationCheck(...))`, replaces the case's, since the builder keeps one.

## Giving the worker what a caller gives it

A case gives each worker it builds what a caller of dc gives a worker beside the text. Each method applies to the
workers built after it is called.

| Method | What it gives |
|---|---|
| `configure(key, value)` | a key of configuration, such as `data.collector.worker.threads`, or `spec.token`, which a text reads as `setting 'token'` |
| `worker(builder -> ...)` | what the `Worker.WorkerBuilder` takes: a parameter, a header, a topic, a processor, read-ahead, a limit on the stream |
| `secrets(directory, secrets)` | a secrets provider `safe-configuration` that holds the secrets, written to the file `dc.secrets` in the directory, one line each |
| `bindOrigins(secret, origins...)` | `data.collector.credentials.<name>.origins`: the origins a `secret '...'` or a signer's key may go to |
| `bindIssuers(credential, issuers...)` | `data.collector.credentials.<name>.issuers`: the issuers a credential of an `oauth` login may go to |

A secret that is not bound to an origin refuses the run, in a case as in a deployment.
[Security](../user/security.md) tells what the operator binds and why. This test of `SpecificationCaseTest` gives the
worker a value of the parameter `kind` and another topic, and builds the worker before it runs it:

```java
try (SpecificationCase events = events().worker(builder -> builder.parameter("kind", "new").topic("other"))) {
    Worker worker = events.build(EVENTS);
    assertEquals("other", worker.topic());
    events.start(worker).awaitEnd().assertCompleted();

    assertEquals(List.of("a", "b", "c", "d"), events.positions("other"));
    assertEquals("GET /events?kind=new&page=1", events.source().lines().getFirst());
}
```

`SpecificationCase.read(text)` reads a text into the model and fails the test with the
[diagnostics](../glossary.md#diagnostic) when the text has errors. `build(text)` builds the worker and does not run
it, for a test of what a build alone does or refuses.

## Running a case

| Method | What it does |
|---|---|
| `run(text)` | runs the text on the case's store until it ends, and gives its `Ending` |
| `run(text, store)` | the same, on another store |
| `start(text)`, `start(model)`, `start(worker)` | starts a run on a thread of its own and gives its `Run` |

Every run of a case writes to the case's store, so a second run [resumes](../glossary.md#resume) where the first
left off. Each worker has host limits of its own. One model can start many runs, also at once.

A `Run` has `stop()`, which asks the worker to stop as the server stops a task, `hasEnded()`, `thread()` for a test
that interrupts it, `worker()`, and `awaitEnd()`, which waits at most 30 seconds and fails the test when the run has
not ended. To act while a request is in flight, a test holds the request line on the scripted source, starts the run,
waits until the request has come, and stops the run. `SpecificationCase.await(condition, what)` waits at most 20
seconds for a state the test can see. Core's `StopPinsTest` stops a chain of three calls so (its `EngineCase` is a
`SpecificationCase`, described in [Testing a plug-in](#testing-a-plug-in), and `CHAIN` stands for its text):

```java
ScriptedSource.Hold second = engineCase.source().hold(GET, "/second");
Run run = engineCase.start(CHAIN);
Ending ending;
try {
    assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "the second call is sent");
    run.stop();
    ending = run.awaitEnd();
} finally {
    second.release();
}
assertEquals(WorkerStatus.CANCELED, ending.status());
assertEquals(get("/first", "/second"), engineCase.source().lines());
```

`close()` releases every held request, stops the runs that have not ended and waits for them, interrupts one that a
stop does not end, resets the scripted source and closes the store. A failed test leaves no thread behind.

The scripted source and the recordings are one in the JVM, so test classes that use them must not run in parallel.

## How the run ended

An `Ending` is the status the worker's observer heard (`COMPLETED`, `FAILED` or `CANCELED`) and what the run threw, or
`null`.

| Method | What it gives |
|---|---|
| `assertCompleted()` | asserts the status `COMPLETED`; a failure shows the causes |
| `assertFailed(inMessage)` | asserts the status `FAILED`, and that the failure or one of its causes holds the text, such as a code of dc's (`response.too-large`) |
| `causes()` | the failure and its causes, outermost first, each as its class's simple name and its message |
| `kinds()` | the same, the class names only |
| `isStopped()` | whether the failure or a cause is the worker's `TerminationException`, as after `Run.stop()` |

Both assertions give back the ending, so a test goes on from it:

```java
events.source().script(request -> Answer.text(404, "gone"));

Ending ending = events.run(EVENTS);

ending.assertFailed("404");
assertEquals(List.of(), events.positions("events"));
```

## What the run wrote

The case reads its store back. While a run is still going, a read waits until no message has come for a second; once
the runs have ended, it takes what is there.

| Method | What it gives |
|---|---|
| `positions(topic)` | the [positions](../glossary.md#position) of the topic, in stream order |
| `messages(topic)` | the `Message`s of the topic, in stream order |
| `pages(topic)` | the paging values of the pages a feed completed, kept in `<topic>-pages` under their [page marks](../glossary.md#page-mark), each as its text |
| `store()` | the store itself, for what the methods do not give, such as `lastPosition(topic)` |

A `Message` has its position and its contents, each key with its bytes, in the order of the message. `text(key)` gives
a content as UTF-8 text. The `rawdata` store writes a `manifest.json` with each message, which holds the time of the
request and the like. Two messages are equal when their positions are and they hold the same bytes under the same
keys. `Message.read(store, topic, wait)` reads any store a test opened itself.

The requests the source got are the third thing a test asserts on: `source().requests()` and `source().lines()` for
the scripted source, `RecordedSource.requests(name)` for a recording. A test never asserts an order that dc does not
fix. Two requests that two items send at once are compared sorted, or as a set and a count.

## One page without a run

`dryRun(text, function, answer)` tries one page of a request function or a feed against an answer, as the core's
`DryRun` does. Nothing is sent and nothing is stored. The [dry run](../glossary.md#dry-run) reads the case's
configuration. A second form takes values for the specification's parameters and for the function's:

```java
DryRun.Result page = events.dryRun(EVENTS, "events", Answer.json(FIRST));

assertNull(page.failure(), page.failure());
assertEquals(API + "/events?kind=all&page=1", page.request().url());
assertEquals(List.of("a", "b"), page.items().stream().map(DryRun.Item::position).toList());
assertEquals("2", String.valueOf(page.next()));

DryRun.Result second = events.dryRun(EVENTS, "events", Answer.json(LAST), Map.of("kind", "new"),
        Map.of("page", 2));
assertEquals(API + "/events?kind=new&page=2", second.request().url());
assertEquals(List.of(), events.source().lines());
```

## The guarantees of the stream

dc guarantees of the stream of a topic, however a run ends, that it holds one message per position, in the source's
order, each position once, also after a resume ([concepts](../user/concepts.md#what-the-stream-guarantees) tells
what they mean to a user).
`assertResumes(text, topic, position)` checks this for a specification. It runs the text three times:

1. undisturbed, on a store of its own, as the reference;
2. on the case's store, which refuses the publish of the position, so the run fails there;
3. again on the case's store, which resumes it.

It then asserts that the topic was empty before the first run, that the text writes the position, that the refused
run failed and wrote nothing at or after the position, that `StreamGuarantees.broken` finds nothing, and that no page
is kept twice in `<topic>-pages`. The source answers each run as it answered the first. The sample `embedding` tests
its specification so, in `CollectTest`:

```java
String text = new String(Collect.resource("/events.dc"), StandardCharsets.UTF_8);
try (SpecificationCase events = SpecificationCase.of(testServer).scripted("https://api.example.com")) {
    events.source().script(request -> Answer.json("1".equals(request.query("page")) ? FIRST : LAST));

    events.assertResumes(text, "events", "c");

    assertEquals(List.of("a", "b", "c"), events.positions("events"));
    assertEquals(List.of("1", "2"), events.pages("events"));
}
```

A source that answers the resume with other entries than the first run breaks the guarantees, and the assertion fails
with what was broken. A `store` inside an entry's `each` that stores the page stores the page the entry came on, which
a resume may ask for differently, so such a text does not resume to the same contents.

`StreamGuarantees.broken(reference, interrupted, resumed)` checks three streams that a test made its own way, such as
with `RefusingContentStore.refusingFrom(store, topic, position)` of testutils, which wraps a store and refuses the
publish of a position and every later publish to the topic. It leaves out the manifest of each message. It gives each
guarantee broken as a text, and an empty list when every one holds:

| Guarantee | Its text when broken |
|---|---|
| the undisturbed stream holds each position once | `the run without a fault writes each position once: [...]` |
| the stream of the run that ended early is a prefix of the undisturbed stream | `the stream of the run that ended early is a prefix of the stream without it: [...]` |
| after the resume, the stream is the undisturbed stream | `the resume completes the stream: [...]` |

A second form takes messages of the test's own type and a function to their positions, for a test that leaves out
what differs between two runs of its source. dc's made-up cases (`GeneratedCasesTest`, [the build](build.md)) use it.

## Testing a plug-in

A plug-in under test is on the test's class path and registered in `META-INF/services`, as a deployment registers it,
and a text names it on its `uses` line. The sample query language `lines` of `enhetsregisteret-worker` is one class,
`LinesLanguage`, and one line in `src/test/resources/META-INF/services/io.descoped.dc.api.query.QueryLanguage`. Its
test, `QueryLanguageProviderTest`, runs a text that uses it:

```dc
specification LINES "lines" {
  uses api 1, regex 1, lines 1
  topic "lines"

  get list "https://api.example.test/list" {
    items lines 'book ' key lines 'book ' | regex '^[0-9]+' {
      store item
    }
  }
}
```

```java
try (SpecificationCase lines = SpecificationCase.of(testServer).scripted(ORIGIN)) {
    lines.source().script(request -> Answer.text(200, BODY));

    lines.run(SPECIFICATION).assertCompleted();

    assertEquals(List.of("1", "2"), lines.positions("lines"));
    assertEquals(List.of("book 1 Dune", "book 2 Emma"),
            lines.messages("lines").stream().map(message -> message.text("item")).toList());
    assertEquals(List.of("GET /list"), lines.source().lines());
}
```

A plug-in's tests do two things. They extend the contract of the plug-in's kind, which holds what every plug-in of
that kind does ([writing plug-ins](plugins.md) lists the contracts and their hooks). A case of the kit holds what a
specification does with the plug-in. `DestinationCheckFetcherTest` of the same sample is a case for a fetcher: it runs
the test fetcher `scripted` with a destination check of its own and asserts that the request the fetcher is given is
refused before the fetcher is called.

A plug-in that dc's core tests use cannot test with the kit. The kit depends on core, so core cannot depend on the
kit. Core's build compiles the kit's sources into its own test classes instead (`compileSourceRoots` in
`data-collector-core/pom.xml`), and the kit uses no dependency that core's tests do not have. Core's tests use the
query language `css` (`data-collector-query-css`, a test dependency of core), so a dependency of `css` on the kit would
make a cycle in the reactor. `css` and the other plug-ins of this repository are tested with their contracts.

dc's own engine tests use the kit too. Core's `EngineCase` extends `SpecificationCase` through its protected
constructor and its hooks `customize(builder, store)` and `runs()`. It adds what only dc's tests ask of the engine,
such as shared host limiters and a resolver of its own. [The build](build.md) describes those tests.

## What is stable

The packages of the kit and its base are stable: from the first SDK release a minor version only adds to them, and a
removal or a change needs a major. The types of testutils that a case gives a test are stable in the same way, and
each says so in its Javadoc:

| Type | Package |
|---|---|
| `ScriptedSource`, with `Answer`, `Received` and `Hold` | `io.descoped.dc.test.simulator` |
| `RecordedSource` | `io.descoped.dc.test.recorded` |
| `RefusingContentStore` | `io.descoped.dc.test.content` |
| `TestServer`, `TestServerExtension`, `TestUriResolver` | `io.descoped.dc.test.server` |

The contracts of the plug-ins (`io.descoped.dc.testkit.contract`: in the base, and in the kit for those that read,
check and run texts with dc, `ConnectorGrammarContract` and `ConnectorContract`) are described in
[writing plug-ins](plugins.md). The
rest of testutils is what dc's own tests need, such as the simulated web site and the scripted OAuth issuer, and may
change in any version. A case for a crawl or a journey that uses them, as the sample's
`JourneyOAuthTest` does, depends on types that are not stable.

`TestKitApiTest` holds the kit's signatures. Every public or protected method and constructor of the five types and
of `ConnectorGrammarContract` and `ConnectorContract` has
only types of the JDK, of the plug-in API (`io.descoped.dc.api`), of core's embedding API
(`io.descoped.dc.core.executor`), of the kit, and the four types of testutils it gives (`TestUriResolver`,
`ScriptedSource`, `ScriptedSource.Answer` and `ScriptedSource.Received`). No class of the engine is in a signature, so the kit is held as stable
as the plug-in API and the embedding API are.
