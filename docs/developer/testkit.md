---
title: "The test kit"
description: >-
  How to test a specification or a plug-in against dc itself, with a scripted source or a simulator of its own.
order: 4
section: Extend
---

# The test kit

This document tells how to test a [specification](../glossary.md#specification), or a [plug-in](../glossary.md#plug-in)
that a specification uses, with the module `data-collector-testkit`. It covers what the kit is for, how to add it to a
build, how a case is made and which sources it maps, how to run a case and assert on what it did, the simulators of
closed sources a test can serve, golden files, how to test a plug-in with the kit and its contracts, and what of it is
stable. It is for authors of specifications, plug-ins and collectors who want tests, and for those who change the
kit. How a collector keeps its tests is in [collectors](collectors.md).

## What the kit is for

The kit runs the text of a specification against dc itself, the same engine the server runs, and lets a test read
back what a caller of dc can see:

- the stream of the [topic](../glossary.md#topic) and its [pages](../glossary.md#page),
- the requests the source got,
- how the run ended.

A test written with the kit knows nothing of the engine's classes. It holds what a specification collects, whatever
the engine does inside. The kit has three packages. `io.descoped.dc.testkit` runs specifications, with these types:

| Type | What it is |
|---|---|
| `SpecificationCase` | One case: a text, the sources the test answers for, and a content store in memory that the test reads back. It builds, runs and dry-runs workers. |
| `Run` | A run of a worker on a thread of its own, which a test can stop and await. |
| `Ending` | How a run ended: its `RunStatus` (`COMPLETED`, `FAILED` or `CANCELED`) and what it threw. `RunStatus` also has `RUNNING`, as dc's status of a worker has, which an `Ending` never holds. |
| `BuiltWorker` | A worker a case built and has not run: its id and its topic. |
| `TriedPage` | What one page would do, tried with nothing sent: the request, the entries, the next page. |
| `Message` | A message of a topic: its position and its contents by key. |
| `StreamGuarantees` | What three streams of one specification (undisturbed, interrupted, resumed) break of dc's guarantees. |
| `SpecificationTexts` | The texts a module keeps, such as a collector's `specs`, held as dc's own are: in the formatter's layout, printed back to the same model, and passing dc's check. |

`io.descoped.dc.testkit.connector` holds the contracts of a connector, `ConnectorGrammarContract` and
`ConnectorContract`, and `io.descoped.dc.testkit.draft` the contract of a reader of API documents,
`ApiDocumentReaderContract`, with `Drafts` ([contracts and drafts](#contracts-and-drafts)). These three contracts read,
check and run texts with dc, so they are in the kit and not in its base.

Beside the runner, the kit has a base, `data-collector-testkit-base`, which runs no specification and so depends on no
engine. The kit brings it; a plug-in whose tests run no specification depends on it alone. Its packages:

| Package | What it holds |
|---|---|
| `io.descoped.dc.testkit.simulator` | the simulated sources and their host: `ScriptedSource`; the interface `SimulatedSource`, which a simulator of a test's own implements; `SourceHost`, which serves them on loopback; the recorded answers of a real source (`RecordedSource`); a web site for a crawl (`SimulatedSite`); a host with a capacity (`Capacity`); the helpers of a simulator's documents (`Documents`); and an OAuth 2.0 issuer (`OAuthIssuer`) |
| `io.descoped.dc.testkit.contract` | the contracts of the plug-ins that run no specification |
| `io.descoped.dc.testkit.key` | `TestKey`, keys made for a test and their certificates |
| `io.descoped.dc.testkit.golden` | `Golden`, golden files |
| `io.descoped.dc.testkit.stream` | `StreamSnapshot`, the golden file of a stream |
| `io.descoped.dc.testkit.content` | `RefusingContentStore`, a content store that refuses a publish |
| `io.descoped.dc.testkit.language` | `FeatureDocuments`, the documents of a plug-in's feature, and `JsonSchemaCheck` |
| `io.descoped.dc.testkit.log` | `CapturedLog`, which reads what is logged through SLF4J or Log4j 2, through java.util.logging, and through `System.Logger`, which the JDK sends to java.util.logging |
| `io.descoped.dc.testkit.plugin` | `PluginCheck`, the check that a plug-in loads as the server loads it, and `PluginBoundary`, which holds that it takes of dc the plug-in API and the kit alone |
| `io.descoped.dc.testkit.heap` | `HeapCanary`, which proves that a path of dc keeps a secret off the Java heap |

A test written with the kit needs nothing of `data-collector-testutils`, the harness of dc's own tests.

## Adding the kit to a build

The kit is two named modules, `io.descoped.dc.testkit` and its base `io.descoped.dc.testkit.base`. Add it with test
scope:

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-testkit</artifactId>
    <scope>test</scope>
</dependency>
```

The version comes from the BOM, `data-collector-bom`, which manages the kit and its base with the other modules of
the SDK. [The SDK](sdk.md#the-artifacts) tells where the artifacts are published and how to import the BOM.

The kit's POM brings, with compile scope, `data-collector-api`, `data-collector-core`, `data-collector-dsl-model` (the
reader of a text), `data-collector-testkit-base`, Jackson's databind, SLF4J and JUnit Jupiter. It brings with runtime
scope the content store `rawdata`, which a case keeps in memory, and the secrets provider `mounted`, which a case's
secrets of more than one line need. The host of the kit's sources is an HTTP/1.1 server of the kit's own on loopback,
a `ServerSocket` and a virtual thread for each connection, so no HTTP server of a library is on a plug-in's test path.

The JVM of the tests needs the flags of every JVM that runs dc. JDK 27's preview features are on
(`--enable-preview`), for the engine's structured concurrency. A text that reads a `secret '...'` needs native access
for the secrets client, whose guarded memory is the module `io.descoped.safe`. Without it a login or a secret fails
the run with `Guarded memory needs native access`.

A plug-in's tests run on the module path, as a module of their own that requires the kit
(`src/test/java/module-info.java`; [Loaded as the server loads it](plugins.md#loaded-as-the-server-loads-it)). The
template's Surefire `argLine` is the one to copy:

```xml
<argLine>
    --enable-preview --enable-native-access=io.descoped.safe
</argLine>
```

A build that gives Surefire an agent through the property `argLine`, as JaCoCo's `prepare-agent` does, starts the
line with `@{argLine}`, which Surefire fills in when it starts the tests; without such a plug-in, as in the template,
`@{argLine}` is left out, since Surefire would pass it on as it is written. The `argLine` names no module of dc:
`PluginBoundary` refuses an `--add-opens`, `--add-exports`, `--add-reads` or `--patch-module` of one, and dc's jars put
on a path ([Testing a plug-in](#testing-a-plug-in)).

A plug-in whose tests read its package-private code runs them in its own module instead (patch mode: no
`module-info.java` under `src/test/java`), as `rawdata`, `browser` and `postgres` do. That costs the kit's
encapsulation: Surefire puts on the module path only what the plug-in's module requires, the plug-in API among them,
and the kit on the class path, in the unnamed module, where every package of the kit is open to the tests, not only the
ones it exports. And Surefire exports to the class path every package a module of the module path exports to another
module by name (`--add-exports ...=ALL-UNNAMED` in the file of arguments it writes), the API's internal package among
them, which is how `PluginCheck` reaches the API's loader there with no flag of the `argLine`'s. What holds a patched
test to the boundary is then `PluginBoundary` alone, which reads what the build made and what the tests run with
rather than what the module system allows: a test that names a class of a package the kit does not export, or a
library of the test's that does, fails it. On the module path the kit's modules are not open: only the packages of the
contracts are, for JUnit, and a package the kit does not export cannot be reached, by reflection either. On the class
path reflection reaches every member of the kit, so the kit's jars hold nothing that gives out a class of dc's engine,
whatever its visibility: a case keeps its worker behind what runs it, stops it and tells how it ended, and what only
dc's own tests reach of it is not in the jars ([below](#testing-a-plug-in)). `TestKitApiTest` holds every class of both
jars to that.

On the class path alone, where the kit and the secrets client are in the unnamed module, the native access is
`--enable-native-access=ALL-UNNAMED` instead. This repository's integration tests run so
(`data-collector-integration-tests/pom.xml`).

## A first case

A case is opened with `SpecificationCase.open()`, which starts a scripted source of its own on a host of its own on
loopback, and is closed at the end of the test, which stops them. This is the
specification of the kit's own `SpecificationCaseTest`, a [feed](../glossary.md#feed) of two pages of events:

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
| `data.collector.content.store` | `rawdata` | the store of the case |
| `rawdata.client.provider` | `memory` | the store lives in the JVM, opened with the case and closed with it |
| `data.collector.http.retry-wait` | `PT0S` | a retry does not wait |
| `data.collector.http.host-mapping` | `https://source.test=<the scripted source>` | the origin `SpecificationCase.ORIGIN` is mapped from the start |

The keys are described in [the configuration](../user/configuration.md).

## The sources a case maps

A request of a run goes to a source of the test when its origin is mapped. A mapping is a pair of the setting
`data.collector.http.host-mapping`, `origin=URL`, which sends the requests for the origin to the URL and keeps the
origin in the manifest. A case maps an origin in one of these ways:

| Method | Where the requests go |
|---|---|
| (none) | `SpecificationCase.ORIGIN`, `https://source.test`, goes to the scripted source from the start. Its name never resolves. |
| `scripted(origin)` | to the scripted source, which `source()` gives |
| `scripted(origin, under)` | to the scripted source under a path of its own, so a test tells the origins apart: with `rest`, `https://rest.example.com/items` comes as `/rest/items` |
| `serve(sources...)` | to a simulated source that says which origins it answers for (`SimulatedSource.origins()`), on a host of the case's own |
| `map(pairs)` | to any URL, as pairs of the host mapping, several joined with `;`, such as a simulator of the test's own on a `SourceHost` |

An origin is served or mapped, never both. `serve` refuses an origin another source answers for, and
`SpecificationCase.ORIGIN`, with `IllegalArgumentException`; a case that has an origin both served and mapped builds no
worker and throws `IllegalStateException`. A text may also name `sourceUrl()` itself, the scripted source's address
on `127.0.0.1`, which needs no mapping.

**The scripted source.** `source()` gives the case's `ScriptedSource`, which `sourceUrl()` is the address of. A test
gives it a script, a function from the request (a `Received`) to its `Answer`. With no script it answers `404`, and a
request the script throws on gets `500`. `Answer.json`, `Answer.xml` and `Answer.text` make an answer, and
`after(duration)` delays it. An answer gives more than a body: `header(name, value)` adds a header, and a name given
twice is sent twice (two `Set-Cookie`, `WWW-Authenticate`, `Link`); `Answer.noAnswer()` ends the connection with no
answer, for dc's retry or a refresh of a token that fails on no answer; `chunked(bytes, pause)` sends the body in chunks
with a pause between, a body that trickles for a timeout; and `cutShortAfter(bytes)` gives the whole body's
`Content-Length` and ends the connection within it, a failure in the middle of a body. A header's name or value with a
CR or an LF is refused. A `Received` has the method, the target (path and query), the headers, the body, `repeat` (how
many requests of the same line came before it) and helpers (`line()`, `path()`, `query(name)`, `header(name)`,
`bodyText()`). `answerHeaders` adds headers to each answer, such as a `Date` of the source's own clock in place of the
host's. `hold(method, target)`, or `hold(lines)` with a predicate on the request line, holds requests back until the
test releases them, the source is reset, or 30 seconds have passed. The source keeps every request it got: `requests()`
and `lines()` (each request as its method and target), `inFlight()` and `maxInFlight()`, and `abandoned()`, the requests
the client gave up on before their answer.

**Sources served for their origins.** A source that answers as a product does, such as SharePoint's tenant, says which
origins it answers for, and the case serves it: `serve(sources...)` sends each origin of each source to a host of the
case's own on the loopback address, which gives each request to its source and tells it the origin it was sent to
(`SourceExchange.origin()`). Each case serves the instances it is given, so tests that run at once share nothing; an
origin is served once, and `SpecificationCase.ORIGIN` is the scripted source's. A source that answers for more origins
once the test has laid it out, such as a site, is asked again each time the case builds a worker. SharePoint's tests
serve the tenant's Graph and files (dc's simulator `GraphTenant`, whose `source()` keeps the requests it got and
takes a test's own script over its answers) and Entra ID's login (`EntraIssuer`) so, in `SharePointRunTest`:

```java
entra = new EntraIssuer(TENANT).client(CLIENT_ID, CLIENT_SECRET);
tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(2).downloadUrls();
...
try (SpecificationCase engineCase = SpecificationCase.open().serve(entra, tenant)
        .configure("data.collector.settings.entra.clientId", CLIENT_ID)
        .bindIssuers("sharepoint-client-secret", entra.issuer())
        .secrets(secrets, Map.of("sharepoint-client-secret", CLIENT_SECRET))
        .parameter("tenant", TENANT)) {
    engineCase.run(example()).assertCompleted();
    assertEquals(1, entra.issued());
    assertEquals(List.of(), entra.refusals());
}
```

The kit has these sources, beside the scripted one:

| Source | What it answers |
|---|---|
| `OAuthIssuer` | an OAuth 2.0 issuer at its origin ([below](#giving-the-worker-what-a-caller-gives-it)) |
| `RecordedSource.of(folder, origins...)` | the recorded answers of a real source, read from a folder with a `recording.json` (a list of exchanges, each its `method`, `target`, `status`, `headers` and the file of its `body`): each request line its answers in order, the last again once they are used; a line it has no answer for `404`, listed by `misses()`; `requests()` lists every line, `hold(method, target)` holds one back, `reset()` starts over |
| `SimulatedSite` | a web site a test lays out for a crawl, `page(url, answers...)` on any host: pages, files, `robots.txt`, sitemaps (gzip too), any status and redirects; a page with an `ETag` or a `Last-Modified` is answered `304` to a request that has it; `requests()` lists each as its method and URL, `onRequest` tells a listener of each |

`Capacity` makes the scripted source a host with a capacity, which answers slower under load, `503` above its
capacity, `429` above its rate, a challenge to a burst, and meters a quota (`Capacity.of(capacity, base,
content).rate(n).quota(...)`, given the source with `install(source)`). `Documents` writes one made-up document as XML
or as JSON, and reads what a request asks for (its query, `wantsXml`, `acceptable`).

A simulator that needs a host of its own implements `SimulatedSource` and is served by a `SourceHost`, whose
`mapping(origin, name)` the test gives `map(...)`. Its `SourceExchange` answers whole (`answer(status, headers, body)`,
the headers a name with its values; a `Connection: close` among them ends the connection after the answer, and a `HEAD`
keeps the `Content-Length` they give), streams a body it writes as it likes (`stream(status, headers)`: as it is with a
`Content-Length`, chunked without one), or ends the connection (`abort()`), before an answer or within its body.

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
    mapped -- yes --> test["the case's scripted source, or a mapped URL"]
    mapped -- no --> literal{"is the host a loopback address written as one?"}
    literal -- yes --> sent["sent as written"]
    literal -- no --> real{"allowRealRequests()?"}
    real -- yes --> service["the real service, behind the address guard"]
    real -- no --> refused["address.refused, nothing sent, the name not resolved"]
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

The refusal is a `DestinationCheck` that the case gives its worker ([embedding dc](embedding.md) describes the check).
It sees only dc's own requests. A fetcher of a plug-in that is given a mapped origin connects where it connects. A
[journey](../glossary.md#journey)'s browser goes where its own redirects and pages lead. A function, a processor or
another plug-in that opens a connection by itself is not asked.

## Giving the worker what a caller gives it

A case gives each worker it builds what a caller of dc gives a worker beside the text. Each method applies to the
workers built after it is called.

| Method | What it gives |
|---|---|
| `configure(key, value)` | a key of configuration, such as `data.collector.worker.threads`, or `data.collector.settings.token`, which a text reads as `setting 'token'` |
| `parameter(name, value)` | a value of a parameter of the text, as a task's `PUT /tasks?<name>=<value>` gives it |
| `header(name, value)` | a header of the worker's requests to the source's origin (to every request when the text has no source), sent only when the text's source sets no headers of its own, as `WorkerBuilder.header` does ([embedding dc](embedding.md#building-a-worker)) |
| `topic(topic)` | the topic the worker writes to, in place of the text's |
| `limit(entries)`, `readAhead(pages)`, `previous(topic)` | what a task's `limit`, `read-ahead` and `previous` give; `noLimit()` lifts the limit again |
| `processor(type)` | a processor's class, which a `process` step names, as an application that embeds dc registers one |
| `secrets(directory, secrets)` | a secrets provider that holds the secrets, written to files of the directory: `safe-configuration` (the file `dc.secrets`) when each is one line, which can write a rotated refresh token back; `mounted` (a file for each, held exactly) when one has more lines, such as a key as PEM, which cannot |
| `bindOrigins(secret, origins...)` | `data.collector.credentials.<name>.origins`: the origins a `secret '...'` or a signer's key may go to |
| `bindIssuers(credential, issuers...)` | `data.collector.credentials.<name>.issuers`: the issuers a credential of an `oauth` login may go to |
| `configure(keys)` | keys of configuration in bulk, a map, each as `configure(key, value)` sets one |
| `certificates(folder)` | a folder of certificate bundles, as the server gives one: a text's `certificate "name"` or a login's client certificate is the bundle of that name |
| `clock(clock)` | the worker's clock, which the time a feed's pass started (`carry ... = started`) and a crawl's `revisit after` count by |

A secret that is not bound to an origin refuses the run, in a case as in a deployment.
[Security](../user/security.md) tells what the operator binds and why. This test of `SpecificationCaseTest` gives the
worker a value of the parameter `kind` and another topic, and builds the worker before it runs it:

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
[diagnostics](../glossary.md#diagnostic) when the text has errors. `build(text)` builds the worker and does not run
it, for a test of what a build alone does or refuses; it gives a `BuiltWorker`, which `start(worker)` runs.

Two tools of the base serve a run with a login or a signer:

- `TestKey` (`io.descoped.dc.testkit.key`) makes a private key for the test, never stored: `ec()` (P-256, `ES256`),
  `rsa()` (2048 bits, `PS256` and `RS256`) or `ed25519()` (`EdDSA`). Its `pem()` is the secret a case gives for a
  login's `client key` or a signer's argument of type `key`, and `TestKey.verifies(publicKey, algorithm, content,
  signature)` checks what it signed. A key may have a certificate, valid from a day ago to a day ahead:
  `certified(commonName)` is an RSA key that signs its own, and `issue(commonName)` a new key whose certificate a
  certified key signs. `certificate()` and `certificatePem()` give it, and `bundle(folder, name)` writes the bundle
  folder dc's certificate scanner reads (a `secret.properties` that names the passphrase, `key.pem` and `cert.pem`),
  which `certificates(folder)` gives the workers.
- `OAuthIssuer` (`io.descoped.dc.testkit.simulator`) is an OAuth 2.0 issuer, a simulated source of its origin, one
  instance for each test: its metadata by RFC 8414, by OpenID Connect discovery or both (`Discovery`), its keys at its
  `jwks_uri`, and the client credentials and JWT bearer grants at its token endpoint, for a client proven by a client
  secret (`client(id, secret)`, HTTP Basic; in the form only with `secretInForm(true)`) or by a key
  (`clientKey(id, publicKey)`, `private_key_jwt`: the signature with an algorithm of `algorithms(...)`, never `none` or
  an HMAC, `iss`, `sub`, the audience (`audience(Audience.ISSUER)` or `TOKEN_ENDPOINT`), the lifetime (`maxLifetime`,
  120 seconds by default) and a `jti` used once are checked, and on a test's word the `typ` (`requireType`), the
  certificate's `x5t#S256` (`requireThumbprint`) and the `client_id` beside the assertion (`requireClientId`)). What
  else a test turns on: refresh tokens (`refreshToken`, rotated with `rotate`, a family revoked when a used token comes
  again), the authorization code grant with pushed requests, PKCE and an ID token (`authorize(url)` approves as the
  person, `redirect`, `idToken` and `idTokenAlgorithm` spoil what it gives), DPoP with the issuer's nonce
  (`requireDpop`, `requireNonce`), and `tls_client_auth` with certificate-bound tokens (`bindTls`) on a TLS endpoint of
  its own (`startTls()`, which gives the host mapping of its mTLS alias and its resource origin; `issuerOverTls()` puts
  the whole issuer there; the endpoint trusts only the certificates of the clients registered before it starts, and
  `close()` stops it). A clock skew of 10 seconds is allowed, and a refusal is RFC 6749's error, `401` for
  `invalid_client` and `400` for the others. It keeps every request it got (`requests()`), counts the tokens it gave
  (`issued()`, and `tokens()` lists them), the refusals by their descriptions (`refusals()`) and the assertions it took
  (`assertions()`). `metadata(...)`, `jwks(...)` and `script(...)` change what it answers, and `tokenPrefix(prefix)`
  tells the tokens of two issuers apart where they are sent. A case serves it for its origin (`serve(issuer)`); two
  issuers have two origins. A simulator of a particular issuer extends it and gives its own paths, metadata, errors,
  checks and answer, as `EntraIssuer` and `HelseIdIssuer` do ([below](#the-simulators-of-closed-sources)).

The kit's `OAuthIssuerTest` runs an `oauth` login whose client is proven by a key. Its text declares the login and
reads the records with it:

```dc
specification RECORDS "Records by the client credentials grant" {
  uses api 1, auth 1, jq 1
  topic "records"

  source "https://api.example.test"

  auth api oauth {
    issuer "https://login.example.test/tenant"
    client id "dc-collector"
    client key "client-key"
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

The test makes the key, registers its public half with the issuer, gives the case the private half as a secret bound
to the issuer, and reads what the issuer took (`loginCase` serves the issuer and scripts the source at `API`):

```java
TestKey key = TestKey.ec();
OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").clientKey("dc-collector", key.publicKey());
try (SpecificationCase engineCase = loginCase(issuer).secrets(directory, Map.of("client-key", key.pem()))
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

`OAuthIssuerTest` runs the client secret too, `OAuthIssuerGrantsTest` (the base's) holds each grant and check of the
issuer, and `ServedSourcesTest` serves an issuer and a recording for their origins.

## The simulators of closed sources

A closed source is one no test may reach: a login of a public service or a product's API behind an account. The tests
of more than one module need some of them, so each of those is a simulator of its own under `simulators/`, written
from the provider's public documentation only, on the kit's base alone. Of dc, a simulator requires the plug-in API
and `io.descoped.dc.testkit.base`, never the kit that runs dc, core or a plug-in (`SdkBoundaryTest`). Each is a
simulated source that a case serves for its origins, one instance for each test.

| Folder | Artifact and module | Simulator | Used by the tests of |
|---|---|---|---|
| `simulators/maskinporten` | `data-collector-simulator-maskinporten`, `io.descoped.dc.simulator.maskinporten` | `MaskinportenIssuer`: Maskinporten in its two environments, `https://maskinporten.no` and `https://test.maskinporten.no`, which checks a JWT grant as Digdir documents it and refuses a claim Digdir does not list; other sources check a token with `scopeOf` | core, the integration tests, the collectors `altinn3`, `freg` and `toll-tvinn` |
| `simulators/entra` | `data-collector-simulator-entra`, `io.descoped.dc.simulator.entra` | `EntraIssuer`: the login of a tenant of Microsoft Entra ID at `login.microsoftonline.com`, by its v2.0 OpenID discovery, which takes a client secret or an assertion as Microsoft documents it and gives tokens for Graph or a SharePoint host | core, the integration tests, `sharepoint` |
| `simulators/helseid` | `data-collector-simulator-helseid`, `io.descoped.dc.simulator.helseid` | `HelseIdIssuer`: an issuer of HelseID's shape, `private_key_jwt` of its type alone, DPoP with its nonce on every token request | core, the integration tests |
| `simulators/graph` | `data-collector-simulator-graph`, `io.descoped.dc.simulator.graph` | `GraphTenant`: a tenant of SharePoint Online as Microsoft Graph v1.0 and SharePoint's REST API show it, laid out by the test (sites, drives, files, lists, pages, permissions), with its file host | the integration tests, `sharepoint`, the collector `graph` |

`EntraIssuer` and `HelseIdIssuer` extend `OAuthIssuer`. `MaskinportenIssuer` implements `SimulatedSource` itself. The
simulators are not published. They serve the tests of this repository.

A test uses one in three steps. Its POM depends on the simulator in test scope, with the reactor's version:

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-simulator-graph</artifactId>
    <version>${project.version}</version>
    <scope>test</scope>
</dependency>
```

Its tests' `module-info.java` requires the simulator's module, as the tests of `sharepoint` do:

```java
open module io.descoped.dc.connector.sharepoint.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.graph;
    requires io.descoped.dc.simulator.entra;
    requires com.fasterxml.jackson.databind;
}
```

And a case serves a new instance of it in each test (`SpecificationCase.open().serve(entra, tenant)`, as above).
`PluginBoundary` allows a plug-in's or a collector's tests the packages of `io.descoped.dc.simulator.*` beside the
plug-in API and the kit. A simulator that one module alone needs stays in that module's tests, as a collector's
simulator does in its package `simulator` ([collectors](collectors.md)).

## Running a case

| Method | What it does |
|---|---|
| `run(text)` | runs the text on the case's store until it ends, and gives its `Ending` |
| `run(text, store)` | the same, on another store |
| `start(text)`, `start(text, store)`, `start(model)`, `start(worker)` | starts a run on a thread of its own and gives its `Run` |
| `build(text)`, `build(model, store)` | builds the worker and does not run it, and gives a `BuiltWorker` |

Every run of a case writes to the case's store, so a second run [resumes](../glossary.md#resume) where the first
left off. Each worker has host limits of its own. One model can start many runs, also at once.

A `Run` has `stop()`, which asks the worker to stop as the server stops a task, `hasEnded()`, `thread()` for a test that
interrupts it, `workerId()`, by which an engine observer hears the run, and `awaitEnd()`, which waits at most 30 seconds
and fails the test when the run has not ended. To act while a request is in flight, a test holds the request line on the
scripted source, starts the run, waits until the request has come, and stops the run.
`SpecificationCase.await(condition, what)` waits at most 20 seconds for a state the test can see. Core's `StopPinsTest`
stops a chain of three calls so (its `EngineCase` is a `SpecificationCase`, described in [Testing a
plug-in](#testing-a-plug-in), and `CHAIN` stands for its text):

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
assertEquals(RunStatus.CANCELED, ending.status());
assertEquals(get("/first", "/second"), engineCase.source().lines());
```

`close()` releases every held request, stops the runs that have not ended and waits for them, interrupts one that a
stop does not end, resets the scripted source, closes the store and stops the case's host. A failed test leaves no
thread behind.

Each case of `open()` has its own source and host, so cases may run in parallel.

## How the run ended

An `Ending` is the status the worker's observer heard, a `RunStatus` (`COMPLETED`, `FAILED` or `CANCELED`), and what
the run threw, or `null` (`status()` and `failure()`). The status is `null` when the observers heard none.

| Method | What it gives |
|---|---|
| `assertCompleted()` | asserts the status `COMPLETED`; a failure shows the causes |
| `assertFailed(inMessage)` | asserts the status `FAILED`, and that the failure or one of its causes holds the text, such as a code of dc's (`response.too-large`) |
| `isCompleted()`, `isFailed()` | whether the status is `COMPLETED` or `FAILED`, for a test that goes on either way |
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

The requests the source got are the third thing a test asserts on: `source().requests()` and `source().lines()`. A
test never asserts an order that dc does not
fix. Two requests that two items send at once are compared sorted, or as a set and a count.

## One page without a run

`dryRun(text, function, answer)` tries one page of a request function or a feed against an answer, as dc's dry run
does. Nothing is sent and nothing is stored. The [dry run](../glossary.md#dry-run) reads the case's configuration. It
gives a `TriedPage`: the request's method, URL and headers (a secret masked), the entries with what each would store,
the next page as its text, whether the stream would end, the mark of the page it would keep in `<topic>-pages`, and
the failure. A second form takes values for the specification's parameters and for the function's:

```java
TriedPage page = events.dryRun(EVENTS, "events", Answer.json(FIRST));

assertNull(page.failure(), page.failure());
assertEquals(API + "/events?kind=all&page=1", page.url());
assertEquals(List.of("a", "b"), page.positions());
assertEquals("2", page.next());

TriedPage second = events.dryRun(EVENTS, "events", Answer.json(LAST), Map.of("kind", "new"),
        Map.of("page", 2));
assertEquals(API + "/events?kind=new&page=2", second.url());
assertEquals(List.of(), events.source().lines());
```

## The guarantees of the stream

dc guarantees of the stream of a topic, however a run ends, that it holds one message per position, in the source's
order, each position once, also after a resume ([concepts](../user/concepts.md#what-the-stream-guarantees) tells what
they mean to a user). `assertResumes(text, topic, position)` checks this for a specification. It runs the text three
times:

1. undisturbed, on a store of its own, as the reference;
2. on the case's store, which refuses the publish of the position, so the run fails there;
3. again on the case's store, which resumes it.

It then asserts that the topic was empty before the first run, that the text writes the position, that the refused
run failed and wrote nothing at or after the position, that `StreamGuarantees.broken` finds nothing, and that no page
is kept twice in `<topic>-pages`. The source answers each run as it answered the first. The embedding example tests
its specification so, in `CollectTest`:

```java
String text = new String(Collect.resource("/events.dc"), StandardCharsets.UTF_8);
try (SpecificationCase events = SpecificationCase.open().scripted("https://api.example.com")) {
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
with `RefusingContentStore.refusingFrom(store, topic, position)` of the kit, which wraps a store and refuses the
publish of a position and every later publish to the topic. It leaves out the manifest of each message. It gives each
guarantee broken as a text, and an empty list when every one holds:

| Guarantee | Its text when broken |
|---|---|
| the undisturbed stream holds each position once | `the run without a fault writes each position once: [...]` |
| the stream of the run that ended early is a prefix of the undisturbed stream | `the stream of the run that ended early is a prefix of the stream without it: [...]` |
| after the resume, the stream is the undisturbed stream | `the resume completes the stream: [...]` |

A second form takes messages of the test's own type and a function to their positions, for a test that leaves out
what differs between two runs of its source. dc's made-up cases (`CaseGuarantees` of `GeneratedCasesTest`,
[the build](build.md#test-tiers)) use it, and so does the collector `confluence`'s `HarvestGoldenRunTest`. The first
form holds `ConnectorContract`'s stops and the resumes of `sharepoint`'s tests.

## Golden files

A golden file is a text a test writes from what it checks, kept beside the code and compared on each run.
`Golden.assertGolden(text, file)` (`io.descoped.dc.testkit.golden`) compares a text with its file. With the system
property `golden.update` set to `true` (`-Dgolden.update=true`), or when the file does not exist, it writes the file
instead, and a file that did not exist fails the test once, so a new file is read before it is committed. Every golden
test of dc and of a plug-in reads the same property; name the test to write only its files.

`StreamSnapshot` (`io.descoped.dc.testkit.stream`) writes what a run published to a topic as such a text: one block
for each message in stream order, with its position, each content key with the SHA-256 and length of its content, and
its manifest. It masks what differs between runs (correlation ids, durations, the `date` header, dc's version in its
`User-Agent`, and where the stream was when a page's record was written). A golden run of a collector runs its text
against recorded answers and holds the stream so. The collector `brreg`'s `DownloadGoldenRunTest`:

```java
RecordedSource brreg = Brreg.recording(RECORDING);
try (SpecificationCase engineCase = SpecificationCase.open().serve(brreg)) {
    engineCase.run(Brreg.spec(SPEC)).assertCompleted();
    assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
    assertEquals(List.of(LASTNED), brreg.requests());
    Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
}
```

`Brreg.assertGolden` is one line of the collector's own,
`StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), topic), GOLDEN.resolve(spec).resolve(file))`.
The page topic is held the same way, `StreamSnapshot.read(store, topic + "-pages")`, with each record's mark shown as
JSON, as the collector `graph`'s `DriveDeltaGoldenRunTest` does. How a collector keeps its golden runs is in
[collectors](collectors.md).

## Testing a plug-in

A plug-in under test is a module of the test, found through its `provides` as the server finds it
(`PluginCheck.provider` gives it to a test), and a text names it on its `uses` line. The template's tests are a whole
example ([Write a plug-in](plugins.md#write-a-plug-in)). The integration tests of this repository show the same on
the class path, where the provider is registered in `META-INF/services`. Their query language `rows` is one class,
`RowsLanguage`, and one line in `src/test/resources/META-INF/services/io.descoped.dc.api.query.QueryLanguage`. Its
test, `QueryLanguageProviderTest`, runs a text that uses it:

```dc
specification ROWS "rows" {
  uses api 1, regex 1, rows 1
  topic "rows"

  get list "https://api.example.test/list" {
    items rows 'book ' key rows 'book ' | regex '^[0-9]+' {
      store item
    }
  }
}
```

```java
try (SpecificationCase rows = SpecificationCase.open().scripted(ORIGIN)) {
    rows.source().script(request -> Answer.text(200, BODY));

    rows.run(SPECIFICATION).assertCompleted();

    assertEquals(List.of("1", "2"), rows.positions("rows"));
    assertEquals(List.of("book 1 Dune", "book 2 Emma"),
            rows.messages("rows").stream().map(message -> message.text("item")).toList());
    assertEquals(List.of("GET /list"), rows.source().lines());
}
```

A plug-in's tests do two things. They extend the contract of the plug-in's kind, which holds what every plug-in of
that kind does ([contracts and drafts](#contracts-and-drafts)). A case of the kit holds what a
specification does with the plug-in. They use only the plug-in API, the kit and their own code: never
`data-collector-testutils` or a class of core (`PluginBoundary`); they may use dc's
simulators of closed sources ([above](#the-simulators-of-closed-sources)). What a test needs of a
run is reached through the kit, whose signatures name no type of core (`TestKitApiTest`): `RunStatus` in place of the
worker's status, `parameter(name, value)` and the other methods of a case in place of the worker's builder.
`DestinationCheckFetcherTest` of dc's integration tests is a case for a fetcher: it runs
the test fetcher `scripted` with a destination check of its own and asserts that the request the fetcher is given is
refused before the fetcher is called.

A plug-in that dc's core tests use cannot test with the kit. The kit depends on core, so core cannot depend on the
kit. Core's build compiles the kit's sources into its own test classes instead (`compileSourceRoots` in
`data-collector-core/pom.xml`), and the kit uses no dependency that core's tests do not have. Core's tests use the
query language `css` (`data-collector-query-css`, a test dependency of core), so a dependency of `css` on the kit would
make a cycle in the reactor. `css`, `discarding` and `rawdata` are tested with their contracts and `PluginCheck`, which
are in the base.

dc's own engine tests use the kit too. Core's `EngineCase` extends `SpecificationCase` through its protected constructor
and `runs()`, and reaches the worker's builder and the worker through `CaseEngine`, which is not in the kit's jars: it
is in `data-collector-testkit/src/engine/java`, with a variant of the kit's package-private `CaseWorkers`, the class
that builds a case's worker, which also gives the builder what a test gives it and keeps the worker. Core compiles the
kit's sources without the kit's `CaseWorkers` and with that folder; the integration tests, on the class path, compile
the folder into their tests, whose classes come before the kit's jar. A plug-in's tests have nothing of it to reach, on
the module path or the class path. It adds what only dc's tests ask of the engine, such as shared host limiters and a
resolver of its own. [The build](build.md) describes those tests.

## Contracts and drafts

Each kind of plug-in has a contract, an abstract JUnit class whose tests hold what dc relies on of every plug-in of
that kind. The plug-in's test class extends it, gives what its hooks ask for, and passes; no test of a contract is
skipped. The contracts and their hooks are described in [writing plug-ins](plugins.md#the-contracts). Where each is:

| Contract | Module and package |
|---|---|
| `QueryLanguageContract`, `FunctionProviderContract`, `SignerProviderContract`, `FetcherContract` (with its site `ContractSite`), `ContentStoreContract`, `HostStateStoreContract`, `EngineObserverContract`, `ProcessorContract` | `data-collector-testkit-base`, `io.descoped.dc.testkit.contract` |
| `ConnectorGrammarContract`, `ConnectorContract` | `data-collector-testkit`, `io.descoped.dc.testkit.connector` |
| `ApiDocumentReaderContract` | `data-collector-testkit`, `io.descoped.dc.testkit.draft` |

`ConnectorContract` runs the connector on dc's engine through a case of its own (`SpecificationCase.open()`), so the
source its hooks answer for is at `SpecificationCase.ORIGIN`, `https://source.test`, and a login of its `logins()`
hook is an `OAuthIssuer` the case serves.

`Drafts` (`io.descoped.dc.testkit.draft`) drafts a specification from an API document as the image's `draft` command
does: the reader reads the outline of the resources, dc drafts the model with its notes and warnings, prints it, reads
the text back to the same model and checks it as the server checks a body. `Drafts.assertGolden` holds the text and
its codes as golden files. The reader `odata`'s `ODataDraftsTest` holds its drafts of Microsoft Graph's metadata so
(`OData` is a helper of its tests that gives the reader, a document and the folder of golden files):

```java
@Test
void graphsUsersByTheirDelta() throws ApiDocumentException {
    golden("graph-users", Drafts.draft(OData.reader(), OData.document(OData.GRAPH, GRAPH_SERVICE),
            List.of("/users/delta"), "GRAPH-USERS", null));
}

private static void golden(String name, Drafts.Drafted drafted) {
    Drafts.assertGolden(drafted, OData.GOLDEN.resolve(name + ".dc"));
}
```

`Drafts.draft` takes the reader, the document, the resources, the specification's id and its topic (`null` for the id
in lower case). It fails the test when the draft does not print or does not read back to the same model. The codes of
its warnings and of the check (an error marked `(error)`) are kept beside the text, in `<name>.codes`.

## The texts a module keeps

A module that keeps texts of specifications, such as a collector's `specs`, holds them as dc's own examples are held,
with `SpecificationTexts`: each is in the formatter's layout, reads without an error, prints to a text that reads back
to the same model, and passes dc's check of a model, as the server checks a task's text. Each is read in the language
of the features dc has, the plug-ins on the test's path among them. `assertHeld(file)` holds one and gives its model;
`eachIn(folder)` gives a test of each `.dc` file of a folder, in the order of their names, and fails a folder without
one:

```java
@TestFactory
Stream<DynamicTest> eachTextIsHeld() {
    return SpecificationTexts.eachIn(Path.of("specs"));
}
```

## What is stable

The packages of the kit and its base are stable: from the first SDK release a minor version only adds to them, and a
removal or a change needs a major. That holds for the contracts too (`io.descoped.dc.testkit.contract` in the base,
`io.descoped.dc.testkit.connector` and `io.descoped.dc.testkit.draft` in the kit), which
[writing plug-ins](plugins.md#the-contracts) describes. `data-collector-testutils` is the harness of dc's own tests,
with its test server, and may change in any version; a test that uses it, as the integration tests' `JourneyOAuthTest`
does for its site, depends on types that are not stable.

Not finished: `HeapCanary` is a small harness of dc's own until safe-buffers publishes its heap canary, which will
replace it.

`TestKitApiTest` holds the kit's signatures and `TestKitBaseApiTest` its base's. Each reads every class of its
module's exported packages as it was built, and every class a caller sees there (public, or protected in a class open
to subclasses, nested ones too) has in its supertypes, fields, record components, methods and constructors only types
of the JDK, of the plug-in API (`io.descoped.dc.api`, not its internal package), of JUnit, and of the kit. No type of
core, not even of its embedding API, and no type of a logging library or of Jackson is in a signature, so a plug-in's
tests name only the plug-in API and the kit, and the kit is held as stable as the plug-in API is. The kit's module
requires core without `transitive`, so a plug-in's tests do not read it.
