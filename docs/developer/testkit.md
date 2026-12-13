---
title: "The test kit"
description: >-
  How to test a specification or a plug-in against dc itself, with a scripted source or a simulator of its own.
order: 4
---

# The test kit

The test kit runs the text of a [specification](../glossary.md#specification) on dc's own engine, against sources a
test serves on loopback, and lets the test read back what a caller of dc sees. This page is for authors of
specifications, [plug-ins](../glossary.md#plug-in) and collectors who want tests: a first case, how to run it and
assert, the sources a case serves, golden files and contracts. How a collector keeps its tests is in
[Writing a collector](collectors.md).

## What the kit is for

A test written with the kit reads back three things a caller of dc can see:

- the stream of the [topic](../glossary.md#topic) and its [pages](../glossary.md#page);
- the requests the source got;
- how the run ended.

The test knows nothing of the engine's classes. The kit's package `io.descoped.dc.testkit` runs specifications with
these types:

| Type | What it is |
|---|---|
| `SpecificationCase` | one case: the sources a test answers for, and a content store in memory; it builds, runs and dry-runs workers |
| `Run` | a run on a thread of its own, which a test can stop and await |
| `Ending` | how a run ended: its `RunStatus` and what it threw |
| `BuiltWorker` | a worker a case built and has not run: its id and its topic |
| `TriedPage` | what one page would do, tried with nothing sent |
| `Message` | a message of a topic: its position and its contents by key |
| `StreamGuarantees` | what three streams of one specification break of dc's guarantees |
| `SpecificationTexts` | the texts a module keeps, held as dc holds its own |

The packages `io.descoped.dc.testkit.connector` and `io.descoped.dc.testkit.draft` hold the contracts that read and
run texts with dc ([contracts and drafts](#contracts-and-drafts)).

The kit has a base, `data-collector-testkit-base`, which runs no specification and so depends on no engine. The kit
brings it, and a plug-in whose tests run no specification depends on the base alone. Its packages, each under
`io.descoped.dc.testkit`:

| Package | What it holds |
|---|---|
| `simulator` | the simulated sources and the host that serves them on loopback |
| `contract` | the contracts of the plug-ins that run no specification |
| `key` | `TestKey`, keys made for a test and their certificates |
| `golden` | `Golden`, golden files |
| `stream` | `StreamSnapshot`, the golden file of a stream |
| `content` | `RefusingContentStore`, a content store that refuses a publish |
| `language` | `FeatureDocuments`, the documents of a plug-in's feature, and `JsonSchemaCheck` |
| `log` | `CapturedLog`, what is logged through SLF4J, Log4j 2, java.util.logging and `System.Logger` |
| `plugin` | `PluginCheck`, which loads a plug-in as the server does, and `PluginBoundary` |
| `heap` | `HeapCanary`, which proves that a path of dc keeps a secret off the Java heap |

A test written with the kit needs nothing of `data-collector-testutils`, the harness of dc's own tests.

## Adding the kit to a build

The kit is two named modules, `io.descoped.dc.testkit` and its base `io.descoped.dc.testkit.base`. Add it with test
scope, its version from the BOM ([Depending on the SDK](sdk.md#depending-on-the-sdk)):

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-testkit</artifactId>
    <scope>test</scope>
</dependency>
```

The kit brings, with compile scope, the plug-in API, core, `data-collector-dsl-model`, its base, Jackson's databind,
SLF4J and JUnit Jupiter. It brings with runtime scope the content store `rawdata`, which a case keeps in memory, and
the secrets provider `mounted`. The test JVM needs the flags of every JVM that runs dc, given in
[The module and the flags of the JVM](embedding.md#the-module-and-the-flags-of-the-jvm). Without native access, a
login or a secret fails the run with `Guarded memory needs native access`.

A plug-in's tests run on the module path, as a module of their own that requires the kit. The template's Surefire
`argLine` is the one to copy:

```xml
<argLine>
    --enable-preview --enable-native-access=io.descoped.safe
</argLine>
```

A build that gives Surefire an agent through the property `argLine`, as JaCoCo does, starts the line with
`@{argLine}`. The `argLine` opens, exports or patches no module of dc: `PluginBoundary` refuses that.

A plug-in whose tests read its package-private code runs them in its own module instead (patch mode: no
`module-info.java` under `src/test/java`), as `rawdata`, `browser` and `postgres` do. Surefire then puts the kit on
the class path, where every package of the kit is open to the tests, so `PluginBoundary` alone holds them to the
boundary: it reads what the build made and what the tests run with. On the class path alone, the native access is
`--enable-native-access=ALL-UNNAMED`, as in this repository's integration tests.

## A first case

`SpecificationCase.open()` opens a case, with a scripted source and a host of its own on loopback. The case is closed
at the end of the test, which stops them. This is the specification of the kit's own `SpecificationCaseTest`, a
[feed](../glossary.md#feed) of two pages of events:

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

The test maps the origin the text names to the scripted source, scripts the two pages, runs the text, and asserts on
the stream, the pages and the requests. Here its helper `events()`, which opens the case and scripts the source, is
written out:

```java
class SpecificationCaseTest {

    static final String API = "https://api.example.com";

    static Answer page(Received request) {
        return switch (request.query("page")) {
            case "1" -> Answer.json(FIRST);
            case "2" -> Answer.json(LAST);
            default -> Answer.text(404, "no such page");
        };
    }

    @Test
    void thatARunIsReadAsACallerSeesIt() throws InterruptedException {
        try (SpecificationCase events = SpecificationCase.open().scripted(API)) {
            events.source().script(SpecificationCaseTest::page);

            events.run(EVENTS).assertCompleted();

            assertEquals(List.of("a", "b", "c", "d"), events.positions("events"));
            assertEquals("{\"id\":\"a\"}",
                    events.messages("events").getFirst().text("entry"));
            assertEquals(List.of("1", "2"), events.pages("events"));
            assertEquals(List.of("GET /events?kind=all&page=1",
                    "GET /events?kind=all&page=2"), events.source().lines());
        }
    }
}
```

`FIRST` is `{"entries": [{"id": "a"}, {"id": "b"}], "next": 2}`, and `LAST` holds `c` and `d` with `"next": null`.

A case makes these settings when it is created ([the configuration](../user/configuration.md) describes the keys):

| Key | Value | Why |
|---|---|---|
| `data.collector.content.store` | `rawdata` | the store of the case |
| `rawdata.client.provider` | `memory` | the store lives in the JVM, opened and closed with the case |
| `data.collector.http.retry-wait` | `PT0S` | a retry does not wait |
| `data.collector.http.host-mapping` | `https://source.test=<the scripted source>` | the origin `SpecificationCase.ORIGIN` is mapped from the start |

## Running a case

A case runs a text, or a model, in one of these ways:

| Method | What it does |
|---|---|
| `run(text)` | runs the text on the case's store until it ends, and gives its `Ending` |
| `run(text, store)` | the same, on another store |
| `start(...)` | starts a run on a thread of its own and gives its `Run`; from a text, a model or a `BuiltWorker` |
| `build(...)` | builds the worker and does not run it, and gives a `BuiltWorker` |

Every run of a case writes to the case's store, so a second run [resumes](../glossary.md#resume) where the first left
off. Each worker has host limits of its own. One model can start many runs, also at once. Each case of `open()` has
its own source and host, so cases may run in parallel.

A `Run` has `stop()`, which stops the worker as the server stops a task, `hasEnded()`, `thread()`, `workerId()` (by
which an engine observer hears the run), and `awaitEnd()`, which waits at most 30 seconds and fails the test when the
run has not ended. To act while a request is in flight, a test holds the request on the scripted source, starts the
run, waits until the request has come, and stops the run:

```java
ScriptedSource.Hold second = acme.source().hold("GET", "/orders?page=2");
Run run = acme.start(text);
Ending ending;
try {
    assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "page 2 is asked");
    run.stop();
    ending = run.awaitEnd();
} finally {
    second.release();
}
assertEquals(RunStatus.CANCELED, ending.status());
assertEquals(List.of("A-1"), acme.positions("acme-orders"));
```

`SpecificationCase.await(condition, what)` waits at most 20 seconds for a state the test can see. `close()` releases
every held request, stops the runs that have not ended and waits for them, closes the store and stops the case's host.
A failed test leaves no thread behind.

## How the run ended

An `Ending` holds the status the worker's observer heard, a `RunStatus` (`COMPLETED`, `FAILED` or `CANCELED`), and what
the run threw, or `null` (`status()` and `failure()`). The status is `null` when the observers heard none.

| Method | What it gives |
|---|---|
| `assertCompleted()` | asserts the status `COMPLETED`; a failure shows the causes |
| `assertFailed(text)` | asserts `FAILED`, with the text in the failure or a cause, such as `response.too-large` |
| `isCompleted()` | whether the status is `COMPLETED`, for a test that goes on either way |
| `isFailed()` | whether the status is `FAILED` |
| `causes()` | the failure and its causes, outermost first, each its class's simple name and message |
| `kinds()` | the same, the class names only |
| `isStopped()` | whether the run was stopped, as after `Run.stop()` |

Both assertions give back the ending, so a test goes on from it:

```java
events.source().script(request -> Answer.text(404, "gone"));

Ending ending = events.run(EVENTS);

ending.assertFailed("404");
assertEquals(List.of(), events.positions("events"));
```

## What the run wrote

The case reads its store back. While a run is still going, a read waits until no message has come for a second. Once
the runs have ended, it takes what is there.

| Method | What it gives |
|---|---|
| `positions(topic)` | the [positions](../glossary.md#position) of the topic, in stream order |
| `messages(topic)` | the `Message`s of the topic, in stream order |
| `pages(topic)` | the paging values of the pages a feed completed, kept in `<topic>-pages` |
| `store()` | the store itself, for what the methods do not give |

A `Message` has its position and its contents, each key with its bytes, and `text(key)` gives a content as UTF-8
text. `Message.read(store, topic, wait)` reads any store a test opened itself.

The requests the source got are the third thing a test asserts on: `source().requests()` and `source().lines()`. A
test never asserts an order that dc does not fix. Two requests that two items send at once are compared sorted, or as
a set and a count.

## The sources a case maps

A request of a run goes to a source of the test when its origin is mapped. A mapping is a pair of the setting
`data.collector.http.host-mapping`, `origin=URL`, which sends the requests for the origin to the URL and keeps the
origin in the manifest. A case maps an origin in one of these ways:

| Method | Where the requests go |
|---|---|
| (none) | `SpecificationCase.ORIGIN`, `https://source.test`, goes to the scripted source from the start |
| `scripted(origin)` | to the scripted source, which `source()` gives |
| `scripted(origin, under)` | to the scripted source under a path of its own, so a test tells two origins apart |
| `serve(sources...)` | to simulated sources, each on a host of the case for the origins it answers for |
| `map(pairs)` | to any URL, as pairs of the host mapping, several joined with `;` |

An origin is served or mapped, never both. `serve` refuses an origin another source answers for, and
`SpecificationCase.ORIGIN`. A text may also name `sourceUrl()`, the scripted source's address on `127.0.0.1`, which
needs no mapping.

### The scripted source

`source()` gives the case's `ScriptedSource`. A test gives it a script, a function from the request (a `Received`) to
its `Answer`. With no script it answers `404`, and a request the script throws on gets `500`.

- **Answers.** `Answer.json`, `Answer.xml` and `Answer.text` make one, and `after(duration)` delays it.
  `header(name, value)` adds a header, and a name given twice is sent twice.
- **Faults.** `Answer.noAnswer()` ends the connection with no answer. `chunked(bytes, pause)` sends the body slowly,
  and `cutShortAfter(bytes)` ends the connection inside the body.
- **The request.** A `Received` has the method, the target, the headers, the body and `repeat` (how many requests of
  the same line came before it), with `line()`, `path()`, `query(name)`, `header(name)` and `bodyText()`.
- **Holding.** `hold(method, target)` holds requests back until the test releases them, the source is reset, or 30
  seconds have passed.
- **What it got.** `requests()`, `lines()`, `inFlight()`, `maxInFlight()`, and `abandoned()`, the requests the client
  gave up on.

### Sources served for their origins

A source that answers as a product does says which origins it answers for (`SimulatedSource.origins()`), and the case
serves it with `serve(sources...)`. Each request reaches its source with the origin it was sent to
(`SourceExchange.origin()`). Each case serves the instances it is given, so tests that run at once share nothing. The
kit's `ServedSourcesTest` serves an OAuth issuer and a recording, each for its origin, to this text:

```dc
specification RECORDS "Records by the client credentials grant" {
  uses api 1, auth 1, jq 1
  topic "records"

  source "https://api.example.test"

  auth api oauth {
    issuer "https://login.example.test/tenant"
    client id "dc-collector"
    client secret "client-pw"
    grant client credentials
  }

  get records "/records" {
    auth api
    items jq '.records[]' key jq '.id' {
      store record
    }
  }
}
```

```java
OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").client("dc-collector", SECRET);
RecordedSource records = RecordedSource.of(recorded, API);

try (SpecificationCase engineCase = SpecificationCase.open().serve(issuer, records)
        .secrets(directory, Map.of("client-pw", SECRET))
        .bindIssuers("client-pw", issuer.issuer())) {
    engineCase.run(RECORDS).assertCompleted();

    assertEquals(List.of("r1", "r2"), engineCase.positions("records"));
    assertEquals(1, issuer.issued());
    assertEquals(List.of(), issuer.refusals());
    assertEquals(List.of("GET /records"), records.requests());
}
```

The kit has these sources beside the scripted one:

| Source | What it answers |
|---|---|
| `OAuthIssuer` | an OAuth 2.0 issuer at its origin ([below](#giving-the-worker-what-a-caller-gives-it)) |
| `RecordedSource` | recorded answers read from a folder with a `recording.json`; `misses()` lists the requests it had no answer for |
| `SimulatedSite` | a web site a test lays out for a crawl: pages, files, `robots.txt`, sitemaps, any status and redirects |
| `Capacity` | the scripted source as a host with a capacity: slower under load, `503` and `429` above its limits |

`Documents` writes a made-up document as JSON or XML and reads what a request asks for. A simulator of a test's own
implements `SimulatedSource`, and `SourceExchange` lets it answer whole, stream a body, or abort the connection.
[Writing a collector](collectors.md#the-source-of-the-tests) shows one.

### Every other origin is refused

A run of a case reaches no real service by accident. A request for an origin that is not mapped fails with
`address.refused` before anything is sent or its name resolved. The message names the origin and tells how to map
it. A redirect to an origin that is not mapped is refused too.

A loopback address written as one (`127.0.0.1`, `[::1]`) needs no mapping, but `localhost` is a name and is refused.
`allowRealRequests()` lifts the refusal for the workers the case builds after it, and dc's own
[address guard](../glossary.md#address-guard) holds as always.

```mermaid
flowchart TD
    accTitle: Where a request of a case goes
    accDescr: A mapped origin goes to the test's source; a loopback address goes as written; otherwise the request is refused unless the case allows real requests.
    request["a request of the run"] --> mapped{"origin mapped?"}
    mapped -- yes --> test["the test's source"]
    mapped -- no --> literal{"loopback address?"}
    literal -- yes --> sent["sent as written"]
    literal -- no --> real{"allowRealRequests()?"}
    real -- yes --> service["the real service, behind the address guard"]
    real -- no --> refused["address.refused, nothing sent"]
```

The kit's `RealServicesTest` holds each branch. Its first test runs a text for `localhost`, which the case does not
map:

```java
Ending ending = items.run(specification(at(items, "localhost")));

assertEquals(RunStatus.FAILED, ending.status());
String causes = ending.causes().toString();
assertTrue(causes.contains("address.refused: " + origin + " may not be reached"), causes);
assertTrue(causes.contains("scripted(\"" + origin + "\")"), causes);
assertTrue(causes.contains("allowRealRequests()"), causes);
assertEquals(List.of(), items.source().lines());
```

The refusal is a `DestinationCheck` that the case gives its worker ([Embedding dc](embedding.md)). It sees only dc's own
requests. A plug-in's fetcher connects where it connects, a [journey](../glossary.md#journey)'s browser goes where its
pages lead, and a function or a processor that opens a connection by itself is not asked.

## Giving the worker what a caller gives it

A case gives each worker it builds what a caller of dc gives a worker beside the text. Each method applies to the
workers built after it is called.

| Method | What it gives |
|---|---|
| `configure(key, value)` | a key of configuration; `configure(keys)` takes a map |
| `parameter(name, value)` | a value of a parameter of the text, as `PUT /tasks?<name>=<value>` gives it |
| `header(name, value)` | a header of the requests to the source's origin, as `WorkerBuilder.header` does ([Embedding dc](embedding.md#building-a-worker)) |
| `topic(topic)` | the topic the worker writes to, in place of the text's |
| `limit(entries)` | the task's `limit`; `noLimit()` lifts it again |
| `readAhead(pages)` | the task's `read-ahead` |
| `previous(topic)` | the task's `previous`, the earlier crawl a recrawl reads |
| `processor(type)` | a processor's class, which a `process` step names |
| `clock(clock)` | the worker's clock, which carried times and a crawl's `revisit after` count by |

These methods give what an operator gives the server for credentials:

| Method | What it gives |
|---|---|
| `secrets(directory, secrets)` | a secrets provider that holds the secrets, written to files of the directory |
| `bindOrigins(secret, origins...)` | the origins a `secret '...'` or a signer's key may go to |
| `bindIssuers(credential, issuers...)` | the issuers a credential of an `oauth` login may go to |
| `certificates(folder)` | a folder of certificate bundles, as the server gives one |

A secret is held by `safe-configuration` when each secret is one line, and by `mounted` (a file each) when one has more
lines, such as a key as PEM. Only `safe-configuration` can write a rotated refresh token back. A secret that is not
bound to an origin refuses the run, in a case as in a deployment ([Security](../user/security.md)).

This test of `SpecificationCaseTest` gives the worker a value of the parameter `kind` and another topic, and builds the
worker before it runs it:

```java
try (SpecificationCase events = events().parameter("kind", "new").topic("other")) {
    BuiltWorker worker = events.build(EVENTS);
    assertEquals("other", worker.topic());
    events.start(worker).awaitEnd().assertCompleted();

    assertEquals(List.of("a", "b", "c", "d"), events.positions("other"));
    assertEquals("GET /events?kind=new&page=1", events.source().lines().getFirst());
}
```

`SpecificationCase.read(text)` reads a text into the model and fails the test with the
[diagnostics](../glossary.md#diagnostic) when the text has errors.

### Keys and issuers

Two tools of the base serve a run with a login or a signer:

- **`TestKey`** makes a private key for the test, never stored: `ec()`, `rsa()` or `ed25519()`. Its `pem()` is the
  secret a case gives for a login's `client key` or a signer's `key` argument. `certified(commonName)` is an RSA key
  with a certificate it signs itself, `issue(commonName)` a new key whose certificate a certified key signs, and
  `bundle(folder, name)` writes the bundle folder that `certificates(folder)` gives the workers.
- **`OAuthIssuer`** is an OAuth 2.0 issuer at its origin, one for each test. It gives tokens by the client
  credentials and JWT bearer grants to a client proven by a secret (`client(id, secret)`) or a key
  (`clientKey(id, publicKey)`), and on a test's word refresh tokens, the authorization code grant, DPoP and
  certificate-bound tokens. It keeps what it got: `requests()`, `issued()`, `refusals()` and `assertions()`.

The kit's `OAuthIssuerTest` runs the text above with `client key "client-key"` in place of the client secret. It makes
the key, registers its public half with the issuer, gives the case the private half as a secret bound to the issuer,
and reads what the issuer took:

```java
TestKey key = TestKey.ec();
OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant")
        .clientKey("dc-collector", key.publicKey());
try (SpecificationCase engineCase = loginCase(issuer)
        .secrets(directory, Map.of("client-key", key.pem()))
        .bindIssuers("client-key", issuer.issuer())) {
    engineCase.run(text("client key \"client-key\"")).assertCompleted();

    assertEquals(List.of(), issuer.refusals());
    assertEquals(List.of("Bearer access-token-1"), authorizations(engineCase));
    Map<?, ?> header = (Map<?, ?>) issuer.assertions().getFirst().get("header");
    Map<?, ?> claims = (Map<?, ?>) issuer.assertions().getFirst().get("claims");
    assertEquals("ES256", header.get("alg"));
    assertEquals("dc-collector", claims.get("iss"));
    assertEquals(issuer.issuer(), claims.get("aud"));
}
```

`OAuthIssuerGrantsTest`, in the base, holds each grant and each check of the issuer. A simulator of a particular
issuer extends `OAuthIssuer` with its own paths, metadata, checks and errors
([below](#the-simulators-of-closed-sources)).

## One page without a run

`dryRun(text, function, answer)` tries one page of a request function or a feed against an answer, as dc's
[dry run](../glossary.md#dry-run) does. Nothing is sent and nothing is stored. It gives a `TriedPage`: the request's
method, URL and headers (a secret masked), the entries with what each would store, the next page, whether the stream
would end, the mark of the page it would keep in `<topic>-pages` (`keptPage()`), and the failure. A second form takes
values for the specification's parameters and for the function's:

```java
TriedPage page = events.dryRun(EVENTS, "events", Answer.json(FIRST));

assertNull(page.failure(), page.failure());
assertEquals(API + "/events?kind=all&page=1", page.url());
assertEquals(List.of("a", "b"), page.positions());
assertEquals("2", page.next());

TriedPage second = events.dryRun(EVENTS, "events", Answer.json(LAST),
        Map.of("kind", "new"), Map.of("page", 2));
assertEquals(API + "/events?kind=new&page=2", second.url());
assertEquals(List.of(), events.source().lines());
```

## The guarantees of the stream

dc guarantees of the stream of a topic, however a run ends, that it holds one message per position, in the source's
order, each position once, also after a resume ([Key concepts](../user/concepts.md#what-the-stream-guarantees)).
`assertResumes(text, topic, position)` checks this for a specification. It runs the text three times:

1. undisturbed, on a store of its own, as the reference;
2. on the case's store, which refuses the publish of the position, so the run fails there;
3. again on the case's store, which resumes it.

It then asserts that the refused run wrote nothing at or after the position, that `StreamGuarantees.broken` finds
nothing, and that no page is kept twice in `<topic>-pages`. The source answers each run as it answered the first. The
embedding example tests its specification so, in `CollectTest`:

```java
String text = new String(Collect.resource("/events.dc"), StandardCharsets.UTF_8);
try (SpecificationCase events = SpecificationCase.open().scripted("https://api.example.com")) {
    events.source().script(request ->
            Answer.json("1".equals(request.query("page")) ? FIRST : LAST));

    events.assertResumes(text, "events", "c");

    assertEquals(List.of("a", "b", "c"), events.positions("events"));
    assertEquals(List.of("1", "2"), events.pages("events"));
}
```

A source that answers the resume with other entries than the first run breaks the guarantees, and the assertion fails
with what was broken. A text whose `each` stores the page an entry came on does not resume to the same contents,
since a resume may ask for that page differently.

`StreamGuarantees.broken(reference, interrupted, resumed)` checks three streams that a test made its own way, such as
with `RefusingContentStore.refusingFrom(store, topic, position)`, which refuses the publish of a position and every
later publish to the topic. It leaves out each message's manifest, and gives each guarantee broken as a text:

| Guarantee | Its text when broken |
|---|---|
| each position once | `the run without a fault writes each position once: [...]` |
| a prefix | `the stream of the run that ended early is a prefix of the stream without it: [...]` |
| resumed to the same | `the resume completes the stream: [...]` |

A second form takes messages of the test's own type and a function to their positions, for a test that leaves out
what differs between two runs of its source. dc's made-up cases use it ([The build](build.md#test-tiers)).

## Golden files

A golden file is a text a test writes from what it checks, kept beside the code and compared on each run.
`Golden.assertGolden(text, file)` compares a text with its file. With `-Dgolden.update=true`, or when the file does not
exist, it writes the file instead. A file that did not exist fails the test once, so a new file is read before it is
committed. Every golden test of dc and of a plug-in reads the same property; name the test to write only its files.

`StreamSnapshot` writes what a run published to a topic as such a text. A golden run of a specification is a run and
one more line:

```java
try (SpecificationCase acme = SpecificationCase.open()
        .scripted("https://api.example.com")) {
    acme.source().script(request -> "1".equals(request.query("page"))
            ? Answer.json("{\"orders\":[{\"id\":\"A-1\"}],\"nextPage\":2}")
            : Answer.json("{\"orders\":[{\"id\":\"A-2\"}],\"nextPage\":null}"));

    acme.run(text).assertCompleted();

    String stream = StreamSnapshot.read(acme.store(), "acme-orders");
    StreamSnapshot.assertGolden(stream, GOLDEN.resolve("stream.txt"));
}
```

`text` is the Acme orders specification of [Getting started](../user/getting-started.md). The file has one block for
each message in stream order: its position, its manifest, and each content key with the SHA-256 and length of its
content. The first block of the file this test wrote:

```text
position A-1
  manifest {"http-info":{"request-headers":{"Accept-Encoding":"gzip, deflate","User-Agent":"data-collector/*","accept":"application/json"},"response-headers":{"content-length":"38","content-type":"application/json","date":"*"},"statusCode":200},"metadata":{"content-key":"order","content-length":12,"content-type":"application/json","correlation-id":"*","position":"A-1","request-duration-nano-time":"*","resource-type":"entry","topic":"acme-orders","url":"https://api.example.com/orders?page=1"}}
  content order sha256:adb4ebb31758c13e73842708a93fb29eabe67fed135bd6e55dabd18bd7175cf1 12 bytes
```

It masks what differs between runs with `*`: correlation ids, durations, the `date` header, dc's version in its
`User-Agent`, and where the stream was when a page's record was written. The page topic is held the same way,
`StreamSnapshot.read(store, topic + "-pages")`, with each record's mark shown as JSON.
[Writing a collector](collectors.md#golden-runs) shows a collector's golden runs, also as a stop and a continue.

## The simulators of closed sources

A closed source is one no test may reach, such as the login of a public service or a product's API behind an account.
When the tests of more than one module need one, it is a simulator of its own under `simulators/<provider>`: a module
`io.descoped.dc.simulator.<provider>`, artifact `data-collector-simulator-<provider>`, not published. Each is written
from the provider's public documentation only, with made-up data. Of dc it requires the plug-in API and the kit's base,
never the kit that runs dc, core or a plug-in (`SdkBoundaryTest`).

A simulator is a simulated source that a case serves for its origins, one instance for each test. An issuer among them
extends `OAuthIssuer`. A test uses one in three steps:

1. Its POM depends on `data-collector-simulator-<provider>` in test scope, at `${project.version}`.
2. Its tests' `module-info.java` requires `io.descoped.dc.simulator.<provider>`.
3. Each test serves a new instance: `SpecificationCase.open().serve(simulator)`.

`PluginBoundary` allows a plug-in's or a collector's tests the packages of `io.descoped.dc.simulator.*`. A simulator
that one module alone needs stays in that module's tests, as a collector's simulator does. The simulators there are
the folders of [`simulators/`](../../simulators): [`maskinporten`](../../simulators/maskinporten),
[`entra`](../../simulators/entra), [`helseid`](../../simulators/helseid) and [`graph`](../../simulators/graph).

## Testing a plug-in

A plug-in's tests do two things. They extend the contract of the plug-in's kind, which holds what every plug-in of that
kind does ([contracts and drafts](#contracts-and-drafts)). And a case of the kit holds what a specification does with
the plug-in. The plug-in under test is found through its `provides`, as the server finds it, and a text names it on
its `uses` line. The template's `LinesSpecificationTest` runs a text that uses its query language `lines`:

```java
@Test
void eachLineIsAnItem() throws InterruptedException {
    try (SpecificationCase books = SpecificationCase.open().scripted(ORIGIN)) {
        books.source().script(_ ->
                Answer.text(200, "book 1 Dune\nmagazine 7 Byte\nbook 2 Emma\n"));

        books.run(TEXT).assertCompleted();

        assertEquals(List.of("1 Dune", "2 Emma"), books.positions("books"));
        assertEquals(List.of("book 1 Dune", "book 2 Emma"), books.messages("books")
                .stream().map(message -> message.text("book")).toList());
        assertEquals(List.of("GET /list"), books.source().lines());
    }
}
```

`TEXT` is a specification with `uses api 1, lines 1` whose `get` step reads its items with `lines 'book '`. The whole
template is in [Write a plug-in](plugins.md#write-a-plug-in), and the contracts and their hooks in
[The contracts](plugins.md#the-contracts).

A plug-in's tests use only the plug-in API, the kit, dc's simulators and their own code: never
`data-collector-testutils` or a class of core (`PluginBoundary`). What a test needs of a run is reached through the
kit, whose signatures name no type of core: `RunStatus` in place of the worker's status, and the methods of a case in
place of the worker's builder.

The plug-ins that core's tests use (`css`, `discarding`, `rawdata`) test with the base alone. The kit depends on
core, so a test dependency of theirs on the kit would make a cycle in the reactor. Core compiles the kit's sources
into its own tests instead, and its `EngineCase` extends `SpecificationCase` ([The build](build.md)).

## Contracts and drafts

Each kind of plug-in has a contract, an abstract JUnit class whose tests hold what dc relies on of every plug-in of
that kind. The plug-in's test class extends it, gives what its hooks ask for, and passes; no test of a contract is
skipped. [The contracts](plugins.md#the-contracts) describes each and its hooks. Where each one is:

| Contract | Module | Package |
|---|---|---|
| `QueryLanguageContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `FunctionProviderContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `SignerProviderContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `FetcherContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `ContentStoreContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `HostStateStoreContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `EngineObserverContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `ProcessorContract` | `data-collector-testkit-base` | `io.descoped.dc.testkit.contract` |
| `ConnectorGrammarContract` | `data-collector-testkit` | `io.descoped.dc.testkit.connector` |
| `ConnectorContract` | `data-collector-testkit` | `io.descoped.dc.testkit.connector` |
| `ApiDocumentReaderContract` | `data-collector-testkit` | `io.descoped.dc.testkit.draft` |

`ConnectorContract` runs the connector on dc's engine through a case of its own, so the source its hooks answer for is
at `SpecificationCase.ORIGIN`, and a login of its `logins()` hook is an `OAuthIssuer` the case serves.

`Drafts` (`io.descoped.dc.testkit.draft`) drafts a specification from an API document as the image's `draft` command
does: the reader reads the outline, dc drafts the model with its notes and warnings, prints it, reads the text back to
the same model and checks it as the server checks a body. `Drafts.assertGolden` holds the text and its codes as golden
files. The OpenAPI reader's `OpenApiDraftsTest` holds its draft of a made-up help desk's tickets so (`OpenApi` is a
helper of its tests that gives the reader, a document and the folder of golden files):

```java
@Test
void theHelpDesksTicketsByACursor() throws ApiDocumentException {
    golden("helpdesk-tickets", Drafts.draft(OpenApi.reader(),
            OpenApi.document(OpenApi.HELPDESK, null),
            List.of("/tickets"), "HELPDESK-TICKETS", null));
}

private static void golden(String name, Drafts.Drafted drafted) {
    Drafts.assertGolden(drafted, OpenApi.GOLDEN.resolve(name + ".dc"));
}
```

`Drafts.draft` takes the reader, the document, the resources, the specification's id and its topic (`null` for the id
in lower case). It fails the test when the draft does not print or does not read back to the same model. The codes of
its warnings and of the check (an error marked `(error)`) are kept beside the text, in `<name>.codes`.

## The texts a module keeps

A module that keeps texts of specifications, such as a collector's `specs`, holds them with `SpecificationTexts`, as
dc holds its own: each is in the formatter's layout, reads without an error, prints to a text that reads back to the
same model, and passes dc's check, as the server checks a task's text. Each is read in the language of the features dc
has, the plug-ins on the test's path among them. `assertHeld(file)` holds one and gives its model. `eachIn(folder)`
gives a test of each `.dc` file of a folder, in the order of their names, and fails a folder without one:

```java
@TestFactory
Stream<DynamicTest> eachTextIsHeld() {
    return SpecificationTexts.eachIn(Path.of("specs"));
}
```

## What is stable

The packages of the kit and its base are stable: from the first SDK release, a minor version only adds to them, and a
removal or a change needs a major ([Stability](sdk.md#the-artifacts)). That holds for the contracts too.
`data-collector-testutils` is the harness of dc's own tests and may change in any version.

`TestKitApiTest` and `TestKitBaseApiTest` hold that every signature a caller sees in the kit and its base names only
types of the JDK, the plug-in API (not its internal package), JUnit and the kit. So a plug-in's tests name no type of
core, which the kit requires without `transitive`.

Not finished: `HeapCanary` is a small harness of dc's own until safe-buffers publishes its heap canary, which will
replace it.
