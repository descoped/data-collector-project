# Developer guide

How to build and test Data Collector (dc), use it as a library, and extend it with a content store connector or a
server controller. For how dc is put together, read [Architecture](architecture.md) first. A specification is written
in the [specification language](specification-language.md); the nodes the engine runs and their Java builders are in
[Specification DSL](specification-dsl.md).

- [Building](#building)
- [Testing](#testing)
- [Using dc as a library](#using-dc-as-a-library)
- [The HTTP client](#the-http-client)
- [Writing a content store connector](#writing-a-content-store-connector)
- [Extending the server](#extending-the-server)

## Building

### Requirements

- JDK 27. The build compiles with `release 27`, and the enforcer plugin fails the build on a Java older than 27.
  JDK 27's preview features are on: the build gives `--enable-preview` to javac, Javadoc and every test JVM
  (`preview.argLine` in the root POM). dc uses them only for structured concurrency (`StructuredTaskScope`).
- Maven comes with the Maven Wrapper, `./mvnw`. The enforcer plugin requires Maven 3.6.3 or later and below 4.
- Docker with Compose v2, only to build and run the server image. See [Getting started](getting-started.md).

### Commands

```sh
./mvnw verify                    # compile with -Xlint:all -Werror, run the tests
./mvnw verify javadoc:javadoc    # also build the Javadoc with doclint; warnings fail the build
./mvnw verify -P coverage        # also write a JaCoCo report per module, in <module>/target/site/jacoco
./mvnw verify -P live            # only the tests tagged live, against real public APIs (brreg, google.com)
```

To build one module and what it needs, use `-pl <module> -am`, for example
`./mvnw -pl data-collector-core -am verify`.

### Maven Wrapper

`./mvnw` downloads the Maven version pinned in `.mvn/wrapper/maven-wrapper.properties` (type `only-script`, so there is
no wrapper jar in the repository). It checks the download against `distributionSha256Sum`; a wrong checksum fails the
build. When Maven is bumped, `distributionSha256Sum` is set to the SHA-256 of the new `apache-maven-<version>-bin.zip`,
after that zip is checked against the `.sha512` file Maven publishes next to it.

### Lint and Javadoc rules

- javac runs with `-Xlint:all,-classfile,-this-escape -Werror`. `-classfile` is off because dependencies' class files
  reference annotation classes they do not ship. `-this-escape` is off because some classes that stay open for
  subclassing call their own overridable methods, or hand out `this`, from their constructors: the operation and
  paginate builders, `BufferingContentStore`, two classes of the server, a health resource and a template engine of
  the test utilities. The nodes are sealed records and do not.
- No annotation processors run (`<proc>none</proc>`).
- Javadoc runs with doclint `all` and `failOnWarnings`.
- A module that is not yet revised lists the lint categories it still breaks in the properties `lint.exclusions` and
  `doclint.exclusions` in its POM. A revision of the module empties them; nothing is added to them.
- Test classes are compiled with two more lint categories off: `exports` and `missing-explicit-ctor`. Test classes are
  not API.

### Continuous integration

`.github/workflows/ci.yml` runs on pushes to `master`, release tags, pull requests to `master`, and by hand. It builds
on JDK 27 (Temurin) with `./mvnw --batch-mode --no-transfer-progress verify javadoc:javadoc`. For pushes to `master`
and release tags, it adds the `coverage` profile and a SonarCloud analysis (project
`descoped_data-collector-project`, profile `sonar`); the analysis does not fail the build, and a pull request is not
analysed. It also builds the three
server images (regular, distroless, debug), checks in each a valid example and the wrong specification
`data-collector-server/src/test/resources/check/wrong-expression.dc` with the image's check command, and starts each
until it is ready; it pushes none. Nothing in this repository publishes to Maven Central.

After a green build, the job `snapshot` publishes SNAPSHOTs to Descoped's AWS CodeArtifact repository, read publicly at
`https://maven.descoped.io/`:

- on a push to `master`, as `X.Y.Z-SNAPSHOT`;
- on a run by hand (`gh workflow run ci.yml --ref <branch>`): on `master` as a push does, on any other branch as
  `X.Y.Z-<branch>-SNAPSHOT`, so it never replaces master's;
- never on a pull request or a tag.

The job takes an AWS role through GitHub's OIDC token (the organization secret `CODEARTIFACT_SNAPSHOTS_ROLE_ARN`),
looks up the publishing endpoint and names it on the deploy command line
(`-DaltSnapshotDeploymentRepository=descoped-snapshots::<endpoint>`), so neither the account nor the endpoint is in
the repository. That option applies to SNAPSHOTs only, and the POM has no `<distributionManagement>`, so a release
version has no repository to deploy to and fails. The samples are not published.

A release is the server images on Docker Hub (`descoped/data-collector`), made by hand with `release.yml` and the
owner's go-ahead; no jar is released. See [Administration: releasing](administration.md#releasing).

## Testing

### Module tests

Tests are JUnit 6, run by Maven Surefire. In the named modules, the tests are compiled into the module (patch mode).
`data-collector-testutils` and `data-collector-samples` are not JPMS modules; their tests run on the class path.

The server module passes `--add-opens`, `--add-reads` and `--add-exports` switches to Surefire; see its POM. Two of
them open `java.nio` to lmdbjava, which the integrity check and recovery tests need.

A module that gives Surefire an `argLine` starts it with `@{argLine}`: the `coverage` profile puts the JaCoCo agent
there, and without it the module's tests report no coverage. The root POM defines `argLine` empty, for builds without
coverage.

Most tests run a `Worker` against an embedded server from `data-collector-testutils` on localhost. A test chooses the
content store with configuration, for example `Map.of("content.stream.connector", "discarding")` or
`Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory")`.

When a change switches on tests that never ran, run the suite about ten times before pushing:

```sh
for n in $(seq 1 10); do ./mvnw -B -q verify || break; done
```

A test is disabled only with its reason: `@Disabled("…")` says what it needs or what is wrong, so the build output
explains every skipped test.

### Live tests

A test tagged `@Tag("live")` calls a real public API. The default build leaves these tests out, so an outage at the
source never fails a pull request; `./mvnw verify -P live` runs only them. The workflow `live.yml` runs them weekly
and on demand. Today they are the brreg (Enhetsregisteret) tests: the feed and page tests in `enhetsregisteret-worker`,
the bulk download, and the JSON token parser in core that reads the bulk file. The bulk download takes over an hour
and logs some 150 MB. To run one live test, keep `-P live`, or the tag filter leaves it out and the build passes
without running it:

```sh
./mvnw verify -P live -pl data-collector-core -am -Dtest=JsonTokenTest -Dsurefire.failIfNoSpecifiedTests=false
```

The tag filter is set by the properties `surefire.groups` and `surefire.excludedGroups` (the profile `live` sets both);
Surefire's own `-Dgroups` and `-DexcludedGroups` do not override it. `-Dsurefire.excludedGroups=` runs every test,
live ones included.

### The test harness (data-collector-testutils)

`data-collector-testutils` is a class path library (no `module-info.java`). It starts an `UndertowApplication` from
`data-collector-server-base` as a test server, with the controllers, services and components found on the test class
path.

| Class | Package | Role |
|---|---|---|
| `TestServerExtension` | `io.descoped.dc.test.server` | JUnit extension. Starts the test server for a test, injects it, and resolves parameters. |
| `TestServerExecutionListener` | `io.descoped.dc.test.server` | JUnit Platform `TestExecutionListener`, registered in `META-INF/services/org.junit.platform.launcher.TestExecutionListener`. Before the tests run, it reads `@ConfigurationProfile` and `@ConfigurationOverride` on test methods and prepares one server configuration per binding. |
| `TestServer` | `io.descoped.dc.test.server` | The embedded server. `testURL(uri)` returns an absolute URL on it; `getConfiguration()` and `getApplication()` give the configuration and the `UndertowApplication`. |
| `TestClient` | `io.descoped.dc.test.client` | A `java.net.http` client for the test server: `get`, `put`, `post`, `postJson`, `postForm`, `delete`, `head`, `options`. Each returns a `ResponseHelper` with `expect200Ok()`, `expect201Created()`, `expect204NoContent()`, `expect400BadRequest()`, `expect404NotFound()`, `expectAnyOf(...)` and `body()`. |
| `ConfigurationProfile` | `io.descoped.dc.test.config` | Method annotation: also read `application-<value>.properties` (default `test`). |
| `ConfigurationOverride` | `io.descoped.dc.test.config` | Annotation with key and value pairs that override the configuration. Only method-level annotations are read. |
| `MockDataController` | `io.descoped.dc.test.controller` | The mock data API on `/api`, registered in `META-INF/services/io.descoped.dc.application.spi.Controller`. |
| `RecordedSource` | `io.descoped.dc.test.recorded` | Recorded answers of a source, served on `/recorded/<name>/` by `RecordedSourceController`, so a specification runs offline. See below. |
| `Simulator` | `io.descoped.dc.test.simulator` | Simulated closed sources, served on `/simulated/<source>/` by `SimulatorController`, with made-up data, and the scripted source of the engine tests written as text. See below. |
| `RefusingContentStore` | `io.descoped.dc.test.content` | A store that fails at a named position, for resume tests. See below. |
| `StreamSnapshot` | `io.descoped.dc.test.stream` | What a run published to a topic, as text, and `assertGolden(text, file)` to compare it with a golden file. See below. |

A test class uses the extension and gets the server and client by field injection (`javax.inject.Inject`) or as test
method parameters:

```java
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;

@ExtendWith(TestServerExtension.class)
class EventsTest {

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    @Test
    void thatEventsAreListed() {
        client.get("/api/events?position=1&pageSize=10").expect200Ok();
    }
}
```

The configuration of a test server is built from these sources, a later one winning:

1. `application-defaults.properties` and `application-test.properties` from the class path (every match);
2. `application-<profile>.properties` for the `@ConfigurationProfile` on the test method;
3. the pairs of `@ConfigurationOverride` on the test method;
4. system properties;
5. environment variables with the prefix `DC_`, without the prefix.

Tests without a profile or override share one server for the whole run. A test method with a profile or override gets
a server of its own. Each server listens on a free port that the system chooses when it starts (port 0);
`getTestServerServicePort()` gives it once the server is started.

The mock data API (`MockDataController`):

| Request | Returns | Query parameters |
|---|---|---|
| `GET /api/events` | A page of events, as JSON or XML by the `Accept` (or `Content-Type`) header; JSON by default. The page links to the next page. | `position` (default 1), `pageSize` (50), `stopAt` (25; `-1` for no end), `gzip`, `retries` |
| `GET /api/events/<id>` | One event document. | `generateRandomEventItemData`, `generateEventItemRecordSize`, `generateEventItemRecordKeySize`, `generateEventItemRecordElementSize`, `failWithStatusCode`, `failAt`, `404withResponseError` |
| `GET /api/atom` | An Atom feed page. | `marker` (default 1000; `first` means 1000), `pageSize` (50), `stopAt` (1025) |
| `POST /api/authorize` | `{"access_token": "SECRET"}` for a form URL encoded body. The credentials are ignored. | |

A module's tests can add controllers, services and components of their own: list them in
`src/test/resources/META-INF/services/io.descoped.dc.application.spi.Controller` (or `...spi.Service`,
`...spi.Component`). The core tests register `TestController`, `LoopbackController` and `TestService` that way.

### Samples

`data-collector-samples` holds example specifications for real APIs, run as tests, in five submodules:
`altinn3-test-worker`, `enhetsregisteret-worker`, `moveit-test-worker`, `ske-sirius-worker` and `toll-tvinn-worker`.
The module is not published (`maven.deploy.skip`, `maven.install.skip`).

A sample runs the text of a specification, never one built in Java: the example of its source in `examples/specs`,
the same file the golden runs replay (below), so that the example and the sample cannot drift apart, or, for what no
example shows (the MoveIt purge and upload), a text of its own in the module's test resources or in the test. Each
module has the same small helper, `io.descoped.dc.samples.ExampleSpecifications`, which finds `examples/specs` from the
working directory and reads a text into its model with `SpecificationReader`; a text with a diagnostic fails the test.

The samples that need closed sources are `@Disabled`, each with its reason: Maskinporten, business certificates, or
access to Skatteetaten, Altinn, Toll or MoveIt. Some read credentials from an `application-override.properties` that is
not in the repository. The brreg samples are live tests (see above). The ones in the default build run locally:
`SimpleFregKomplettUttrekkTest.match404ErrorMessage`, `ValidateSiriusDataTest.testDbRepository`, and the two engine
pins of `enhetsregisteret-worker` that need its class path, written as text: `ExpressionFunctionsTest`, which registers
expression functions on the class path as a deployment does, and `RunEndMadeStorePinTest`, which registers a content
store provider.

The other disabled tests in `data-collector-core`, `data-collector-server` and `data-collector-testutils` need
certificate bundles, are developer tools, or name a known defect in their reason.

### Recorded sources and golden streams

A golden run runs a specification offline and compares what it published with a file in the repository.
`RecordedSourceTest` in data-collector-core is the example.

- **The recording** is a folder on the test class path, `recorded/<name>/`, with a `recording.json`: a list of
  exchanges, each with `method`, `target` (path and query, encoded as the source receives them), `status`, `headers`
  (name to a list of values) and `body` (a file in the same folder). A request line recorded several times gets its
  answers in order, then the last one again. A request with no recorded answer, or to a recording that cannot be read,
  gets 404 and appears as `MISS ...` in `RecordedSource.requests(name)`. The request body is not matched. `RecordedSource.reset(name)` starts over.
- **A held request:** `RecordedSource.hold(name, "GET", target)` holds the answers of one request line back,
  `awaitHeld(name, ...)` waits until a request for it has arrived, and `release(name)` lets it be answered. So a
  test decides what happens while that request is in flight. A request that is never released is answered after 30
  seconds.
- **The host** stays as the specification has it. The setting `data.collector.http.hostMapping` sends the source's
  origin to the recording: `RecordedSource.hostMapping(testServer, "https://data.brreg.no", "<name>")` gives the pair.
  The manifest keeps the URL the specification asked for.
- **The comparison:** `StreamSnapshot.read(store, topic)` prints each message's position, each content key with the
  SHA-256 and length of its content, and the manifest entries with correlation ids, durations and the `date` header
  masked. `StreamSnapshot.assertGolden(text, Path.of("src/test/resources/golden/<name>/stream.txt"))` compares it
  with the file. A missing file is written and the test fails once, so a new golden file is read before it is
  committed; `-Dgolden.update=true` rewrites every golden file a run compares.

**Brreg** (`BrregGoldenRunTest` in data-collector-core) runs the three Enhetsregisteret examples unedited against
recordings in `src/test/resources/recorded/brreg-*`, fresh and as a stop and a continue on one store, which must
publish what one run does. `src/test/recording/record-brreg.py`, run from the repository root, records them again from
the public API. The repository is public, so each unit keeps only an allow-list of fields (number, name, form,
industry and sector codes, dates, bankruptcy and liquidation flags, links): no address, email, phone, website or free
text. A sole proprietorship (organisasjonsform ENK, or a foreign one) is named after its owner, so its name becomes
`ENK <number>`. After a new recording, rewrite the golden files with
`-Dgolden.update=true -Dtest=BrregGoldenRunTest` and read their diff. A run is cut with `stopAtNumberOfIterations`
where the recording ends; the count adds one for each page and one for each entry, so with pages of 20 entries,
`21 * k` publishes k pages.

**`page-test.dc`** (`PageTestGoldenRunTest`), the example task the server ships in `worker.config`, runs against the
synthetic feed of `/api/events`, with its `PORT` placeholder filled by a fixed origin that the host mapping sends to
the test server. Only its entry stream has a golden file: a page's content holds the feed's "next" link, which names
the test server's port, so the page stream is checked by its positions. `RetryWhileTest` covers `retry while` on its
own (a GET that gets 404 twice waits after each and then goes on), since the simulated sources answer polling at once.

**Model dumps** hold what a specification reads to, not what it publishes. `ModelDump.dump(specification)`
(data-collector-api) prints a built specification as text: one line per node and per property, every property also
when it is empty, in a fixed order, with text quoted and escaped. It reads the nodes' accessors only, not
the nodes' `equals` or `toString`, so it stays the same while the model's classes change.
`ModelDumpTest` compares the dump of a specification built in Java that holds every node kind and property the
examples leave out with `data-collector-api/src/test/resources/model/hand-built.txt`, and `ExampleLoweringTest`
(data-collector-core) the dump of each of the 15 examples, read and lowered, with
`data-collector-core/src/test/resources/lowering/<name>.txt`. A missing file is written and the test fails once;
`-Dgolden.update=true` rewrites them.

**Syntax trees and mistakes** of the text language (data-collector-dsl) have golden files too. `DocumentsTest`
parses the 15 example specifications (`examples/specs/<name>.dc` and the server's `worker.config/page-test.dc`),
which must have no mistake, and compares a dump of each tree with `syntax/<name>.txt`; `MistakesTest` compares the diagnostics of each
`mistakes/<name>.dc` with `mistakes/<name>.txt`, one per line with its line, column, offsets, code and message.
`CommentsTest` walks each tree and checks that it gives back every token and comment of its file, in order.
`FormatterTest` checks that each document formats to itself, byte for byte, and compares the formatted text of each
`formatting/input/<rule>.dc`, one for each rule of the layout in
[Specification language](specification-language.md#formatting), with `formatting/output/<rule>.dc`, and that of
`comments/every-place.dc` with `formatting/output/every-place.dc`. Every valid text of the module's tests must format
to a text that reads back to the same tree, with every comment, and formats to itself again (`FormatCheck`), and
`LayoutTest` damages the layout of each document, seeded, and checks that it formats back to the document.
`GrammarTest` has a test named for each production of the grammar in
[Specification language](specification-language.md#grammar), and checks that none is missing. A missing golden
file is written and the test fails once; `-Dgolden.update=true` rewrites them.

**Models read from the text** (data-collector-dsl-model) have golden files as well. `DocumentsTest` reads the 15
example specifications, which must give no diagnostic, and compares the
`SpecificationDump` of each model with `src/test/resources/model/<name>.txt`; the dumps of
`enhetsregisteret-test-spec` and `altinn3-test-spec` must also equal, byte for byte, the models built by hand in
`data-collector-api/src/test/resources/page-model`. `DiagnosticsTest` compares the diagnostics of each
`diagnostics/<code>.dc`, one text for each code of `ModelCodes`, with `diagnostics/<code>.txt`, and checks that the
parser's mistakes come through as the parser gives them. `SourceMapTest` has a test for each kind of lookup of the
source map, and checks that every function and step of the 15 models has a place in the text that starts with its
word. `RobustnessTest` damages each document, seeded, and checks that the reader never throws. `-Dgolden.update=true`
rewrites the golden files.

**Models printed as text** (data-collector-dsl-model) are checked against the law of the printer: each printed text
reads back to a model equal to the one printed, as records and in the order of every list and map, and is a fixed
point of the formatter (`Printed`). `RandomModelsTest` prints 2,000 models of a seeded generator (`RandomModels`),
names a failing model by its seed, and checks that the generator gives every record type of the model, every subtype
of each sealed family, every enum constant, every field filled and every optional field left out.
`PrintedDocumentsTest` reads, prints and reads again each of the 15 documents, and checks that the printed text is
the document formatted without its comments and blank lines (one document writes `read-ahead 0`, which the printer
leaves out). `PrintedGoldenTest` compares the text of a model built with every kind with
`src/test/resources/printer/every-kind.dc`; `PrintDiagnosticsTest` has a model and its exact diagnostics for each
code of `PrintCodes`, but `print.not-writable`, which no model reaches today and which it tests at its seam in the
writers; `PrintSecretsTest` and `PrintLimitsTest` check that no message shows a text, and the sizes and the nesting
the printer takes; `ResultsTest` checks that a print result and a read result hold their contracts. In
data-collector-dsl, `TokensTest` checks the escapes of each kind of token.

**The golden runs run from the text.** Every golden run of data-collector-core takes its example from
`SpecificationSource`: the text in `examples/specs` (or the server's `page-test.dc`), read into the model and
lowered to the engine's nodes (`Lowering`, `io.descoped.dc.core.lower`), with no diagnostic. A run that gives a
different file is a defect of the lowering, the reader or the example, never a reason to change the golden file.
`ExampleLoweringTest` lowers each of the 15 examples and compares the `ModelDump` of the nodes with its golden file
in `src/test/resources/lowering`, and `SpecificationCheckTest` checks that the model of each example checks with no
diagnostic (`SpecificationCheck`). `LoweringDiagnosticsTest` has a test for each code of `LoweringCodes`.

`BaselineTest` (data-collector-core) measures two runs by hand, never in CI: it runs only with `-Dbaseline=true`,
and its header says how to read the time and the heap. One run is the 3000-entry feed; the other streams a large JSON
array (`/api/large-array?items=&payloadBytes=`, which the mock server writes item by item) to a slowed store.

Pins hold behaviour the golden runs do not reach, on the code as it is, defects included; a change to the engine that
moves one changes its pin on purpose. `ExpressionPinsTest` (core) and `ExpressionCallSitePinsTest` pin the expression
language and where each call site uses it. `EngineShapePinsTest` pins shapes as text against the scripted source: a
request under a request with `retry while` follows the rule too, an answer with no items ends the steps, a `store`
under a paginate stores the item, and a worker topic that differs from the specification's. The same function
storing the whole answer when it is called from an item is a shape the text cannot say (`check.nested-items`): it is
pinned in `OldEngineOnlyPinsTest`.
`WorkerHealthPinTest` pins the worker's health JSON (`golden/health/worker.txt`: every property, with the values of
time and of the machine masked), `WorkerHealthEventsTest` that it is built from the engine's events alone,
`EngineEventsPinTest` the events an observer hears (`golden/events`) and `EngineObserverMetricsTest` the Prometheus
metrics of a run, all from text. What names a node of today's engine (`nodeStarted` for every node, the order the
pool's events interleave with it, the `type` label of `dc_node_duration` and `dc_node_failure`) is pinned node-built
in `OldEngineEventsPinsTest` (`golden/old-engine-events`) and goes with today's engine.

Known defects are pinned the same way, each reproduced first, so the change that fixes one changes its test:
`DefectPinsTest` (a paginate without read-ahead stops after its first page; a position without content holds back
every position after it), and in
data-collector-server `DisagreeingMarksPinTest` (a lost buffer folder of the entry topic loses a page of entries, on
the filesystem provider) and `SharedTopicPinTest` (two specifications on one topic: the first to end discards what
the other has buffered).

`RefusingContentStore` (`io.descoped.dc.test.content`) wraps a store so that it fails at a named position: the publish
that holds it writes the positions before it, then it and every later publish to the topic are refused.
`DurableStreamTest.thatNothingIsPublishedAfterARefusedPublish` uses it with a feed the test scripts, which answers any
cursor.

### Simulated sources

The sources most examples read (Maskinporten, Skatteetaten's FREG and Sirius, Toll, Altinn, MOVEit) cannot be reached
from a test, and no answer captured from them may be in the repository. `Simulator` serves them on the test server
instead, each on `/simulated/<source>/`, with made-up data. A simulated source follows the source's public
documentation where there is one, and its class names what it was built from; one without public documentation
follows the shape the specification expects and is *regression only*: it shows the engine did not change, not that
the specification matches its source. As with a recording, the specification is not edited:
`Simulator.hostMapping(testServer, origin, source)` gives the pair for `data.collector.http.hostMapping`.

- **Maskinporten** (`MaskinportenSimulator`, from Digdir's documentation of the JWT grant): `POST .../token` with
  `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=<JWT>`. It verifies the signature with the first
  `x5c` certificate (which must be valid now), and checks `aud` (one of Maskinporten's issuers), `iss`, `scope`, `jti`
  (not used before), and at most 120 seconds from `iat` to `exp`. It accepts any valid certificate, because it knows no
  client. An accepted grant gets an access token made from the issuer and the scope; a refused one gets 400 with
  `error` and `error_description`. `Simulator.maskinporten()` gives the grants it accepted and the reasons it refused,
  and `scopeOf(authorization)` tells another simulated source the scope of a bearer token.
  `JwtGrantPinTest` in data-collector-core runs a JWT grant against it with a certificate bundle from
  `TestCertificates` (core's test sources), which makes bundles as `CertificateScanner` reads them.
- **Toll** (`TollSimulator`, regression only: Toll does not document the feed): the declaration clearance feed,
  `GET .../api/declaration/declaration-clearance-feed/atom?marker=&limit=&direction=forward`, an Atom feed of 45
  made-up declarations. `marker=last` starts at the oldest; another marker is an entry id and the page starts after
  it. A page holds up to `limit` entries, oldest first, and links the next page as `rel="previous"`, with the newest id
  on the page as its marker; an empty page has no such link, which ends the feed. A request with an `Authorization`
  header needs a Maskinporten token with the scope `toll:declaration/clearance/feed.read`; one without stands for the
  client certificate. `TollGoldenRunTest` in data-collector-core runs both Toll examples, fresh and as a stop and a
  continue.
- **Folkeregisteret** (`FregSimulator`, from Skatteetaten's OpenAPI of "offentlig med hjemmel" 1.6.2 and the pages
  of its documentation site, which settle what the OpenAPI leaves open; the Svalbard register, which has no public
  documentation, is served with the same shapes and is regression only): 10 made-up persons with synthetic identity
  numbers (month plus 80, which no real person has) and 25 events. The event feed (`hendelser/feed?seq=`, Atom with
  the `ns2` prefix when the Accept header names XML, else JSON), event documents (each changed property with its value
  in `egenskapshendelse`), persons now and as of a document (`personer/{id}`, `personer/arkiv/{id}`, with `part` as the
  data minimising page describes), and the complete extract (`uttrekk/komplett?feedsekvensnr=`: every person document
  valid at that sequence number and every later change, in batches of 4 from batch 0, `{}` after the last).
  Offentlig med hjemmel takes a Maskinporten token with its scope or none (the client certificate); the Svalbard
  register needs a token. `FregGoldenRunTest` runs the five FREG examples, the bulk examples also with
  `fromFeedSequence` given to the worker, whose variable wins over the specification's.
- **Sirius** (`SiriusSimulator`, from the event lists' OpenAPI 1.0.0 on SwaggerHub and the archived 2019 page on the
  tax return, the old open API the examples were written for): 40 made-up persons and 150 events per stage
  (`utkast`, `fastsatt`). It serves the event list (`.../{stage}/hendelser/?fraSekvensnummer=&antall=`, `hendelser` XML when
  the Accept header names XML, else JSON; a short page is the end) and the tax return
  (`.../{stage}/{rettighetspakke}/{inntektsaar}/{id}?gjelderPaaTidspunkt=`). Some events lead to the answers the
  specifications accept: 404 SM-001 (an unknown person), 404 SM-002 (no tax return that year) and 410 SM-013 (deleted
  by then, an event of type `slettet`). Errors are `feil` (`kode`, `melding`, `korrelasjonsid`). The client
  certificate is the credential, which plain HTTP cannot show. `SiriusGoldenRunTest` runs both examples, and the
  `fastsatt` one cut and resumed.
- **Altinn 3** (`AltinnSimulator`, from the public documentation of Altinn Authentication and Storage on
  docs.altinn.studio): 12 made-up instances of one app, each with a form and every third with an attachment. It
  serves the token exchange (`authentication/api/v1/exchange/maskinporten`: a Maskinporten token with
  `altinn:serviceowner/instances.read` gives an Altinn token, as plain text), the instances
  (`storage/api/v1/instances?org=&appId=`: `{"count", "self", "next", "instances"}`, one page) and the data elements
  (`.../instances/{partyId}/{instanceGuid}/data/{dataGuid}`). One attachment is gone (404) and one fails (500), the
  answers the example accepts. Storage takes only a token from the exchange. `AltinnGoldenRunTest` runs the example.
- **MOVEit Transfer** (`MoveItSimulator`, from the public reference of its REST API v1): three made-up folders, of
  which `/Home/moveitapi` holds 23 text files. It serves the password grant (`POST api/v1/token`, for the made-up
  user `MoveItSimulator.USERNAME` with `MoveItSimulator.PASSWORD`), the folders (`api/v1/folders`), a folder's files
  page by page (`api/v1/folders/{id}/files?page=&perPage=&sortField=uploadStamp&sortDirection=asc`, with `paging`)
  and a file's download (`.../files/{fileId}/download`). Every call but the grant needs its token. `MoveItGoldenRunTest`
  runs the example, and cut and resumed: it starts again from the last page position stored and publishes no page
  or entry twice, so its streams are those of one whole run.
- **A scripted source** (`ScriptedSource`, `Simulator.scripted()`): no real source, but one a test scripts for one
  case. The script is a function from the request to its answer (status, content type, body, and a delay), so it can
  answer pages of entries, a status on a chosen request (`repeat()` counts the earlier requests of the same line) or
  a slow answer. `hold(method, target)` holds a request line back until the test releases it, and `hold(predicate)`
  every request line the predicate takes. `answerHeaders(function)` adds headers to the answers, such as a
  `Content-Encoding`. The source keeps every request it got, in order: method, path and query, headers, body, when it
  came, and how many requests were in flight then (`maxInFlight()` gives the most, `inFlight()` how many there are
  now). The engine tests written as text run against it (below).

### Engine tests written as text

**An engine test is written against the text of a specification and what a caller can see**, never against today's
nodes, builders or engine classes. The engine is being replaced: a test written with `Builders` or on a handler dies
with the old engine and takes its proof with it, while a test written as text runs on the old engine and on the new
one, and shows they do the same.

`EngineCase` (data-collector-core's tests) is the harness of such a test, a case:

- The specification is text, in the test as a text block. The case reads it with `SpecificationReader` and gives the
  model to `Worker.newBuilder().specification(model)`; a text with a diagnostic fails the test. One method,
  `EngineCase.worker`, builds every worker, so every case runs on the engine the development switch `dc.engine`
  picks (below), and `EngineCase.onTheModelEngine()` tells a test which one that is.
- The source is the scripted source, at `https://source.test` in the text (`EngineCase.ORIGIN`); the worker is sent
  there by `data.collector.http.hostMapping`.
- The store is a `rawdata` store in memory, opened with the case and closed with it. Every run of the case writes to
  it, so a second run resumes where the first left off.
- A test asserts only what a caller can see: `messages(topic)` and `positions(topic)` (the stream and
  `<topic>-pages`), the requests the source got, and how a run ended (`Ending`: `COMPLETED`, `FAILED` or
  `CANCELED`, and the failure with its causes).
- `start(text)` runs on a thread of its own; `Run.stop()` stops it as the server stops a task, at a moment the test
  chooses (once the stream holds n entries, while the source holds a request). Nothing waits without a bound:
  `awaitEnd()` waits at most 30 seconds, `EngineCase.await(condition, what)` at most 20, and no test sleeps to wait
  for a state. A run that hangs is shown with a bounded wait, `Run.endsWithin(duration)`, and the test then frees it
  (answers what the source holds, or interrupts the run's thread). A test that shows that something does **not**
  happen (no further request while the read-ahead holds the pages back) looks for a fixed, short time and says so
  in its comment (`ConcurrencyPinsTest.window`); that is not a wait for a state.
- `configure(key, value)` sets a configuration key for the runs a case starts after it, such as the number of worker
  threads or the request timeout (the short form of `settings().configure(key, value)`, which gives the case back).
- `buildOnly(text)` builds a worker with the case's settings and does not run it, for what a build alone does or
  refuses.

The test names no class of `io.descoped.dc.api.node`, `io.descoped.dc.api.node.builder`, `Builders`,
`io.descoped.dc.api.context`, `io.descoped.dc.core.handler` or `io.descoped.dc.core.executor`, and reads no state of
the engine. `DurableStreamTest`, `EngineEdgePinsTest`, `DefectPinsTest`, `RunEndPinsTest`, `EngineShapePinsTest`,
`EngineNodeKindPinsTest`, `RetryWhileTest`, `ItemsFanOutTest`, `SpecificationHeadersTest`, `JwtGrantPinTest`,
`WorkerHealthPinTest`, `WorkerHealthEventsTest`, `EngineEventsPinTest`, `EngineObserverMetricsTest`,
`IterationLimitPinsTest`, `CommittedPositionsPinsTest`, `GetTest`, `PostTest`, `MockDataTest`,
`RunStartVariablesTest`, `TemplateNullTest`, `SharedSpecificationTest`, `ExpressionCallSitePinsTest` and
`WorkerPageTopicTest` are written this way, and
so are the pins of what the engine does with the stream: `StorePinsTest`,
`PaginationPinsTest`, `ErrorPinsTest`, `StopPinsTest`, `VariablePinsTest` and `NestedCallPinsTest`, with
`NestedFetchTest` (the owner's case of nested fetches), and of what unit
tests of today's engine show a caller: `RunPinsTest`, `RunHealthPinsTest`, `StatusPinsTest`, `MaskingPinsTest` and
`TextQueryPinsTest`, and of what a source receives, what queries and expressions give, how much runs at once and
what a run leaves behind: `RequestPinsTest`, `SigningPinsTest`, `RequestStatusPinsTest`, `RequestBodyPinsTest`,
`QueryPinsTest`, `ExpressionRunPinsTest`, `ConcurrencyPinsTest`, `LimitPinsTest` and `LeftBehindPinsTest`. A test of
an odd behaviour of today's engine (a defect or an accident it is pinned with) carries
`@Tag("odd")`. A shape the text cannot say (two `items` in one request, a paginate with two calls, an `items` reached
from inside another, an identity without `ttl`, a position template with text around its expression, a state name that
is an expression, a state value that is a number and not text, a binding with an empty name) has no text test; its pin
stays node-built in `OldEngineOnlyPinsTest` and goes with the old engine.

Every test file is one of two kinds, and `TestsThatStayTest` (core) holds it: a file that stays names nothing of
today's engine (a node, a builder, the node-built `Specification`, an execution context, the plan of nodes, a handler,
the lowering, `Executor`, `FixedThreadPool`, `WorkerTasks`, `SpecificationRun`, `NodeEngineRun`, `ModelDump`,
`NodeWalker`, a call of `context()`), so it runs on both engines; a file that goes with today's engine is in the
test's list, by the reason it goes. A test of something that stays builds its input from the text of a specification
(`EngineCase`, or `TextModels` for a model), or calls the thing with plain values, as the engine that runs the model
calls it (`ExpressionScope.of(configuration, variables, positions)`, `CorrelationIds.create()`, the parsers of
`io.descoped.dc.core.document`, `CompiledModel.compile(model)`, `QueryBindings`); it reads a worker's services through
`Worker.services()`. The processors of the tests are in `TestProcessors` (core) and `TestProviders` (testutils), which
a text names by class name (`io.descoped.dc.core.TestProcessors$Recorder`): a processor implements
`process(ExecutionContext)` for today's engine beside `process(Input)`, so the two files are in a second list of the
test, which lets them name an execution context and nothing else of today's engine; the swap deletes that method from
each processor.

`start(model)` runs one model the test keeps, so it can run twice or in two runs at once, and
`start(text, beforeStart)` gives the run's worker id to the test before the run starts, so the test can listen for
the run's events by that id, as the server's health does. A case whose requests go to a recording instead of the
scripted source sets `data.collector.http.hostMapping` on its settings (`RecordedSourceTest.recordedCase`).

What a caller gives the worker beside the text is set on `EngineCase.settings()`: headers, variables, a topic,
processors, a directory of certificate bundles, observers (`EngineCase.Observer`), more configuration, more origins
sent to a simulated source of the test server, whether a run closes its topics at its end, the worker's own limit on
the stream (`stopAtNumberOfIterations`), and a health resource for each run as the server gives each worker one
(`health()`, read with `EngineCase.health(run)`). `EngineCase.listen(observer)` adds an engine observer, as a
deployment adds one, until the case closes; a test reads the metrics of the JVM's Prometheus registry with
`MetricSamples`.

```java
@Test
void thatAPageIsPublishedInOrder() throws Exception {
    try (EngineCase engineCase = EngineCase.of(testServer)) {
        engineCase.source().script(request -> Answer.json("""
                {"items": [{"id": "1"}, {"id": "2"}]}"""));
        Ending ending = engineCase.run("""
                specification example "one page" {
                  topic "example"

                  get list "https://source.test/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """);
        assertEquals(Status.COMPLETED, ending.status());
        assertEquals(List.of("1", "2"), engineCase.positions("example"));
        assertEquals(List.of("GET /items"), engineCase.source().lines());
    }
}
```

### The development switch `dc.engine`

Two engines live side by side while the engine that runs the model is built: today's engine, which runs the nodes
the lowering makes from the model, and the engine that runs the model directly (`io.descoped.dc.core.engine`, see
[The engine that runs the model](new-engine.md)). The system property `dc.engine` is a **development switch**, read
in one place (`EngineSwitch`, when a worker is built from a model): `nodes`, the default, runs today's engine, and
`model` runs the new one. Any other value fails the worker's build. A worker built from nodes or from a
`SpecificationBuilder` always runs today's engine. Nothing in the server, the image or the examples sets the switch;
it exists so that the same tests run on both engines, and it goes when the new engine replaces today's.

```sh
./mvnw verify -Ddc.engine=model                                   # every module's tests on the new engine
./mvnw verify -pl data-collector-core -am -Ddc.engine=model -Dtest=DurableStreamTest -Dsurefire.failIfNoSpecifiedTests=false
```

Surefire passes the property to each forked test JVM (core, server and samples). A test of a behaviour in which the
engines differ on purpose asserts each engine's own outcome with `EngineCase.onTheModelEngine()`, never a weaker
assertion that both pass; the difference is in the table of `docs/new-engine.md`. CI runs every test of every module
on the new engine too, in a job of its own beside the build (`ci.yml`, the job `model-engine`).

## Using dc as a library

### Dependencies

Import the BOM and depend on core and the connectors you use. dc is not published to Maven Central. SNAPSHOTs are at
`https://maven.descoped.io/`, which needs no credentials:

```xml
<repositories>
    <repository>
        <id>descoped-snapshots-public</id>
        <url>https://maven.descoped.io/</url>
        <releases>
            <enabled>false</enabled>
        </releases>
        <snapshots>
            <enabled>true</enabled>
        </snapshots>
    </repository>
</repositories>
```

The BOM:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.descoped.dc</groupId>
            <artifactId>data-collector-bom</artifactId>
            <version>${data-collector.version}</version>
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
        <artifactId>data-collector-connector-content-stream-rawdata</artifactId>
    </dependency>
</dependencies>
```

`data-collector-core` brings `data-collector-api` with it. It does not bring a connector: add
`data-collector-connector-content-stream-discarding` for the `discarding` provider, which the `Worker` uses when no
connector is configured, or `data-collector-connector-content-stream-rawdata` for `rawdata`. The BOM does not manage
rawdata-client providers; add the one you use (for example `io.descoped.rawdata:rawdata-client-provider-filesystem`)
with the version of the root POM's `rawdata-client.version` property.

On the module path, `requires io.descoped.dc.core;` gives the API too (`requires transitive`). `io.descoped.dc.api`
does not declare `uses` for `ContentStoreInitializer`, so a connector module is resolved only when a module requires it
or it is added with `--add-modules`. The server's start script uses `--add-modules ALL-MODULE-PATH`.

dc is compiled with JDK 27's preview features on (structured concurrency): start the JVM that runs it with
`--enable-preview`, as the server's `java.args` does.

### Running a specification

Build a specification with the DSL (see [Specification DSL](specification-dsl.md)), give it to
`Worker.newBuilder()`, and run it. This one pages through an XML feed, splits each page into entries, buffers each
entry and publishes it as a position:

```java
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;

public class Collect {

    public static void main(String[] args) throws Exception {
        SpecificationBuilder specification = Specification.start("events", "Collect events", "page-loop")
                .configure(context()
                        .topic("events")
                        .header("accept", "application/xml")
                        .variable("baseURL", "https://api.example.com")
                        .variable("nextPosition", "${contentStream.lastOrInitialPosition(1)}")
                )
                .function(paginate("page-loop")
                        .variable("fromPosition", "${nextPosition}")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .prefetchThreshold(5)
                        .until(whenVariableIsNull("nextPosition"))
                )
                .function(get("page")
                        .url("${baseURL}/events?position=${fromPosition}&pageSize=10")
                        .validate(status().successRange(200, 299).failRange(300, 599))
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id"))
                        )
                        .pipe(nextPage()
                                .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*"))
                        )
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}"))
                        )
                        .returnVariables("nextPosition")
                );

        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory");

        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class,
                configuration.get("content.stream.connector"), configuration)) {
            ExecutionContext output = Worker.newBuilder()
                    .specification(specification)
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .build()
                    .run();
        }
    }
}
```

`WorkerBuilder` also takes:

| Method | Effect |
|---|---|
| `specification(Specification)` | Runs a built specification. It is immutable, so one `Specification` can be given to many workers, also running at once. `specification(SpecificationBuilder)` builds it with `end()` first. |
| `specification(io.descoped.dc.api.model.Specification)` | Runs the model of a specification, as `SpecificationReader.read(file, text)` (data-collector-dsl-model) reads it from the [specification language](specification-language.md). `build()` checks the model, lowers it to the nodes the engine runs and compiles them. |
| `header(name, value)` | A request header sent with every request, unless the specification context sets headers of its own; then only those are sent. The value is sent as written, never evaluated. |
| `variable(name, value)` | A variable of the run. It is a value: used as it is and never evaluated, also a text that holds `${...}`, and it wins over the specification's variable of the same name for the whole run, which is then not evaluated. |
| `globalState(key, value)`, `state(key, value)` | Initial context values. |
| `topic(String)` | Replaces the specification's topic for the whole run: the producers, the committed positions and the resume marks it reads, and what it publishes. |
| `contentStore(ContentStore)` | The content store to use; the worker never closes it. Without it, each `build()` creates one, logs a warning, and the worker closes that store when the run ends. |
| `keepContentStoreOpenOnWorkerCompletion(boolean)` | Leaves the topic, the page topic and a store the worker made open when the run ends; whoever reads it then closes it. By default the run closes them. |
| `workerObserver(WorkerObserver)` | Callbacks at start and finish. |
| `buildCertificateFactory(Path)`, `buildCertificateFactory(Path, String)` | Load client certificate bundles from a directory, and optionally pick one. See [Client certificates](#client-certificates). |
| `useBusinessSSLResourceSupplier(Supplier)` | Load one certificate bundle from a `BusinessSSLResource`. |
| `stopAtNumberOfIterations(Integer)` | End the stream early: the count adds one for each page and each entry, and once it has reached the limit, the stream ends before the next entry. The page it ends in is not committed, so a later run writes the rest of it. Meant for tests. |
| `processor(Class)` | Registers a processor's class, under its qualified name, for a specification built in Java with `process(Class)` from a class no `ProcessorProvider` registers. Without it, `build()` fails for such a class. |
| `printConfiguration()` | Log the specification as its model dump (`ModelDump`), with the values of secret names masked. |

`run()` blocks and returns the output context. `runAsync()` returns a `CompletableFuture<ExecutionContext>`.
`terminate()` asks a running worker to stop; the run then ends with status `CANCELED`.

`build()` refuses a specification that does not compile with a `PlanException`, which carries the diagnostics, and one
that names a processor or a certificate bundle the worker does not have with an `UnresolvedNameException`, whose
`code()` names which. To check a specification without building a worker, call `SpecificationCheck.of(specification)`:
its `diagnostics()` are those `build()` would refuse it with, and `hasErrors()` says whether it would.
`SpecificationCheck.of(model)` checks a model as the server's `POST /specifications/validate` does: first the checks
on the model and its lowering, whose diagnostics (`modelDiagnostics()`) have addresses in the model's terms, which
the reader's `SourceMap` finds in the text, then the compile of the nodes, whose diagnostics (`compileDiagnostics()`)
have addresses in the terms of the nodes. The server turns each refusal into a `400`
answer that lists the diagnostics ([REST API](rest-api.md#put-tasks)). The server image checks specification files the
same way, with the main class `io.descoped.dc.server.CheckSpecifications`
([Administration: checking a specification file](administration.md#checking-a-specification-file)).

```java
SpecificationCheck check = SpecificationCheck.of(specification);
if (check.hasErrors()) {
    check.diagnostics().forEach(diagnostic -> System.out.println(diagnostic));
}
```

### Worker configuration

`WorkerBuilder.configuration(Map<String, String>)` sets the configuration. The worker and the handlers read these keys:

| Key | Default | Meaning |
|---|---|---|
| `content.stream.connector` | `discarding` | Provider name of the content store the worker creates when none is given. |
| `data.collector.worker.threads` | available processors + 2 | Threads in the worker's pool. |
| `data.collector.http.version` | `HTTP_2` | `HTTP_1_1` or `HTTP_2`. |
| `data.collector.http.followRedirects` | not set (the `java.net.http` default, never) | `NEVER`, `ALWAYS` or `NORMAL`. |
| `data.collector.http.hostMapping` | not set | Sends requests for an origin to another base URL: `origin=baseURL` pairs separated by `;`, such as `https://data.brreg.no=http://localhost:9999/recorded/brreg`. The manifest keeps the original URL. A mapped request keeps all its headers; the worker logs a warning with the number of mapped origins. Meant for tests against recorded sources. |
| `data.collector.http.client.timeout.seconds` | 20 | Connect timeout. |
| `data.collector.http.request.timeout.seconds` | 15 | Time to wait for a response. |
| `data.collector.http.request.retryCount` | 3 | Attempts per request. |
| `data.collector.http.request.napOnRetryInMillis` | 150 | Pause between attempts, in milliseconds. |
| `data.collector.parallel.queueBuffer.threshold` | not set | `parallel` waits for its running tasks after this many entries. |

The whole map is also passed to the content store provider; expressions see its `spec.` keys, without the prefix, as
`ENV`.

### Choosing a content store

The content store decides where published positions go:

- `discarding`: nothing is written; everything else is as with `rawdata` (the same checks, limits, counts and last
  positions; see [architecture](architecture.md)). Use it for tests and dry runs.
- `rawdata` with `rawdata.client.provider` set to a rawdata-client provider (`memory`, `discard`, `filesystem`,
  `postgres`, `gcs`, `s3`, if on the path) and that provider's configuration. Add `rawdata.encryption.*` keys to encrypt
  content; see [Administration](administration.md).

Create the store once with `ProviderConfigurator.configure(ContentStoreInitializer.class, name, configuration)`, pass
it to each worker with `contentStore(...)`, and close it when you are done. `ContentStore` is `AutoCloseable`.

### Metrics

The Prometheus metrics come with core: the engine reports to the engine observers that `ServiceLoader` finds, and
core provides `PrometheusEngineObserver`, which records in Prometheus' default registry. Nothing is installed. Another
observer, for example one that writes traces, implements `io.descoped.dc.api.observer.EngineObserver`, overrides
the events it needs, and is registered with `provides` in its module (and `META-INF/services` on the class path).
It must not block, since the engine calls it on its own threads. The events of a worker's run carry the worker's id
(`RunEvent.worker()`, `NodeEvent.workerId()`, `PositionEvent.workerId()`), so an observer can tell the workers of one
JVM apart. An observer can also be added for a while with `EngineObservers.instance().add(observer)` and removed with
`remove`: the server adds the `HealthWorkerMonitor` of each worker so, for the length of its run, and the monitor
builds the worker's health output from the events of its worker alone.
The metric names are listed in [Architecture](architecture.md#metrics-and-monitoring).

### Expression functions

A deployment gives specifications functions of its own, for example to sign a request for a service with a security
scheme of its own, as a provider of `io.descoped.dc.api.el.ExpressionFunctions` (data-collector-api). `name()` is the
name expressions call the functions by, as `${sign.hmac(body)}`, and the public methods of the object `functions()`
returns can be called, beside the sandbox's allow-list (see [Specification DSL](specification-dsl.md#security-of-expressions)).

```java
public final class SigningFunctions implements ExpressionFunctions {
    @Override
    public String name() {
        return "sign";
    }

    @Override
    public Object functions() {
        return new Signing(); // public methods only, thread-safe
    }
}
```

Register the provider as a service: `provides io.descoped.dc.api.el.ExpressionFunctions with ...SigningFunctions;` in
the deployment's `module-info.java`, and its name in `META-INF/services/io.descoped.dc.api.el.ExpressionFunctions` for
the class path. On the module path, the package of the functions' class must be exported, or opened, to
`org.apache.commons.jexl3`, which calls the methods. The engine in data-collector-core (`uses` the service) loads the
providers once, when the first expression is compiled, and shares the object among every expression of every worker.
A name that is not an identifier, is taken, or is `ENV`, `cast`, `convert` or `contentStream` makes every evaluation
fail with an error that names it, and the name hides a context variable of the same name. A test of a provider runs
on the class path (`ExpressionFunctionsTest` in the enhetsregisteret sample): the service loader skips a provider that
`META-INF/services` names when its class is in a named module, and a module's tests are patched into the module.

## The HTTP client

### Abstractions

The API (`io.descoped.dc.api.http`) defines the client the engine uses:

| Type | Role |
|---|---|
| `Client` | `send`, `sendAsync` (each with an optional `BodyHandler`), `version()`, `close()`. `Client.newClient()` and `Client.newClientBuilder()` load the implementation. A `Worker` makes its own client and closes it when the run ends; `close()` aborts requests still in flight, so it never waits for a server. |
| `Client.Builder` | `version`, `priority`, `authenticator`, `sslContext`, `sslParameters`, `x509TrustManager`, `executor`, `connectTimeout`, `followRedirects`, `proxy`. |
| `Request`, `Request.Builder` | URL, method (`GET`, `PUT`, `POST`, `DELETE`), headers, body (`byte[]` or `Flow.Publisher<ByteBuffer>`), `expectContinue`, `timeout`. `Request.newRequestBuilder()` loads the implementation. |
| `Response`, `Response.Builder` | URL, headers, status code, body as `byte[]`, the `BodyHandler` that received the body, the previous response. |
| `BodyHandler<T>` | A `Flow.Subscriber<List<ByteBuffer>>` that consumes the body and returns a result from `body()`. |
| `Headers` | Request and response headers. |

The three builders are services. `io.descoped.dc.api` declares `uses Client.Builder`, `uses Request.Builder` and
`uses Response.Builder`; the static factories call `ServiceLoader.load(...).findFirst()`.

### Implementation

`io.descoped.dc.core` provides them, with `provides` in `module-info.java` and files in `META-INF/services`:

- `HttpClientDelegate.ClientBuilder` builds an `HttpClientDelegate` around a `java.net.http.HttpClient`. The default
  version is HTTP/2. The `x509TrustManager` it is given is not used; the trust manager comes with the `SSLContext`.
- `HttpRequestDelegate.RequestBuilder` builds an `HttpRequestDelegate` around an `HttpRequest`.
- `HttpResponseDelegate.ResponseBuilder` wraps an `HttpResponse`.

Without a `BodyHandler` the body is read into a `byte[]`. With one, the client uses
`HttpResponse.BodyHandlers.fromSubscriber(bodyHandler)`, and the result is in `response.bodyHandler()`. The engine
does this for `get` followed by a token-based `sequence`: `TempFileBodyHandler` writes the body to a temporary file.

Multipart bodies (`bodyPublisher().formPart(...)`, `textPart(...)`) are built with Methanol's
`MultipartBodyPublisher`.

### Client certificates

A specification uses client certificates (business SSL) through a named bundle. The worker loads bundles into a
`CertificateFactory`, which builds a `CertificateContext` (an `SSLContext`, a trust manager and a key pair) per bundle.

Bundles come from one of two sources.

From a directory, with `WorkerBuilder.buildCertificateFactory(Path)`: the worker walks the directory for files named
`secret.properties`. Each such file defines one bundle, named after its directory. It is read with the secrets-client
provider `safe-configuration`, and holds these keys:

| Key | Bundle type | Value |
|---|---|---|
| `private.key` | PEM | File name of the private key, relative to the directory |
| `public.certificate` | PEM | File name of the certificate, relative to the directory |
| `archive.certificate` | PKCS#12 | File name of the archive, relative to the directory |
| `secret.passphrase` | both | Passphrase. Required: the walk stops at a bundle without it. |
| `trust.certificates` | both, optional | File name of a PEM file of CA certificates, the bundle's trust anchors |

A bundle with both `private.key` and `public.certificate` is PEM; one with `archive.certificate` is PKCS#12. When a
bundle name occurs twice, or a bundle has a missing key or file, the walk stops: bundles after it in the walk are not
loaded. The server uses the directory `data.collector.certs.directory`; when the key is not set it scans nothing,
and refuses a specification that names a bundle. See [`examples/README.md`](../examples/README.md) for the layout used with Docker Compose.

From Google Secret Manager, with `WorkerBuilder.useBusinessSSLResourceSupplier(Supplier)`: the supplier returns a
`io.descoped.dc.api.security.BusinessSSLResource` (bundle name, type `pem` or `p12`, certificate, private key, archive,
passphrase, and optional trust anchors, `trustCertificates()`). The server's implementation is `io.descoped.dc.application.ssl.SecretManagerSSLResource`, used when
`data.collector.sslBundle.provider` is set; it reads the `data.collector.sslBundle.*` keys. See
[Administration](administration.md).

A specification selects a bundle in two places:

- For the TLS connection: `certificate "<bundle>"` in the text of a specification, and
  `security().sslBundleName("<bundle>")` in `configure(...)` of a Java builder. The worker builds its `Client` with that bundle's `SSLContext`.
  `buildCertificateFactory(Path, String)` names the bundle from code instead. Without a bundle name, the client uses the
  JDK's default `SSLContext`.
- For a Maskinporten JWT grant: the JWT identity's header claim `sslBundleName`, set with
  `headerClaims().x509CertChain("<bundle>")`. `JwtTokenBodyPublisherProducerHandler` signs the grant with the bundle's
  private key (RS256) and puts the bundle's certificates in the `x5c` header.

The bundle's `SSLContext` uses TLSv1.2. Its trust manager is the JDK's PKIX trust manager over `cacerts`, and over the
bundle's trust anchors too when it has some (`TrustManagers`): a server's chain is verified up to a trust anchor, and is
never trusted by comparing it with the bundle's own certificate.

## Writing a content store connector

A connector is a module that provides `io.descoped.dc.api.content.ContentStoreInitializer`.

### The SPI

`ContentStoreInitializer` extends `io.descoped.service.provider.api.ProviderInitializer<ContentStore>`:

- `Set<String> configurationKeys()`: the keys the provider requires. `ProviderConfigurator` fails with an
  `IllegalArgumentException` when one is missing. Optional keys are not listed. The default is an empty set.
- `ContentStore initialize(Map<String, String> configuration)`: creates the store. The map is unmodifiable and holds
  the whole configuration given to the worker or the server.

The class needs a public no-argument constructor and `@ProviderName("<name>")`. The name is what
`content.stream.connector` selects. Two providers with the same name are an error.

```java
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.service.provider.api.ProviderName;

import java.util.Map;
import java.util.Set;

@ProviderName("my-store")
public class MyContentStoreInitializer implements ContentStoreInitializer {

    @Override
    public Set<String> configurationKeys() {
        return Set.of("my-store.location");
    }

    @Override
    public ContentStore initialize(Map<String, String> configuration) {
        return new MyContentStore(configuration.get("my-store.location"));
    }
}
```

### The ContentStore contract

The engine calls a `ContentStore` from many threads at once. What it calls and when:

| Method | Called by | Expected behaviour |
|---|---|---|
| `bufferPaginationEntryDocument(topic, position, contentKey, content, httpRequestInfo, state)` | `addContent` inside `parallel` | Keep the entry content for the position until it is published. |
| `bufferDocument(topic, position, contentKey, content, httpRequestInfo)` | `addContent` in a function run from `parallel`, or inside `forEach` | Keep the response body for the position until it is published. |
| `contentKeys(topic, position)` | `publish` | The content keys buffered for the position. An empty set means the position is not published. |
| `lock(topic)`, `unlock(topic)` | `publish` | Serialize publishing per topic. |
| `publish(topic, positions...)` | `publish`, with the positions in source order | Write each position's buffers as one message, then drop the buffers. |
| `addPaginationDocument(topic, position, contentKey, content, httpRequestInfo)` | `paginate` with `addPageContent`, when the page is complete | Write the page. The `rawdata` connector writes it to `<topic>-pages` at once. |
| `discard(topic, positions...)` | `publish`, for positions an earlier run committed | Drop the positions' buffers without writing them. |
| `discard(topic)` | the worker, when a run ends | Drop every buffer of the topic that is not published. |
| `lastPosition(topic)` | `contentStream.lastPosition()` and related expressions | The last published position, or null. |
| `limits()` | a caller that wants to know them, and the contract suite | The limits the store was built with: the longest position and the most one write carries. The store's producers check each write against the same limits. |
| `contentStream()` | the server (integrity check, recovery, raw data dump) | Producers and consumers per topic. |
| `monitor()` | the worker's health monitor | A `HealthContentStreamMonitor`. |
| `closeTopic(topic)` | the worker, at the end of a run unless kept open, for the topic and `<topic>-pages` | Release the topic's resources. |
| `isClosed()`, `close()` | the worker, the server's `ContentStoreComponent` | |

`HttpRequestInfo` carries the URL, status code, request and response headers and the request duration, for the
metadata of the content. `MetadataContent` describes one content item: correlation ids, topic, position, content key,
resource type (`PAGE`, `ENTRY` or `DOCUMENT`), content type and length, URL, status code, request and response headers,
request duration and state. The `rawdata` connector stores these in each message's
`manifest.json`. `ContentStateKey` is a (topic, position) key for buffers.

`BufferingContentStore` (data-collector-api) is what every content store does the same way: buffering, the checks,
the counts, publishing and closing. A connector extends it and gives it a `ContentStream`; its producers check each
write against the limits with `ContentStoreLimits.calls` and `requirePublishable` before they store it.
`DiscardingContentStore` (module `data-collector-connector-content-stream-discarding`) is the smallest connector,
`RawdataClientContentStore` the complete one. A new connector's tests extend `ContentStoreContract`
(data-collector-testutils, `io.descoped.dc.test.content`): the test class says how its store is made and whether it
keeps the content, and then has to pass what every content store passes.

### Registration

Register the initializer both ways, as the existing connectors do:

```java
module com.example.dc.store {
    requires io.descoped.service.provider.api;
    requires transitive io.descoped.dc.api;

    provides io.descoped.dc.api.content.ContentStoreInitializer with com.example.dc.store.MyContentStoreInitializer;

    exports com.example.dc.store;
}
```

and in `src/main/resources/META-INF/services/io.descoped.dc.api.content.ContentStoreInitializer`:

```text
com.example.dc.store.MyContentStoreInitializer
```

`provides` serves the module path; the `META-INF/services` file serves the class path and automatic modules.
`ProviderConfigurator.configure` adds the `uses` at run time, but on the module path it does not resolve modules: the
connector module must be required by a module, or added with `--add-modules`.

Then select it with `content.stream.connector=my-store`, or create it yourself with
`ProviderConfigurator.configure(ContentStoreInitializer.class, "my-store", configuration)`.

## Extending the server

`data-collector-server-base` discovers three kinds of extension: `Component`, `Service` and `Controller`, in
`io.descoped.dc.application.spi`; a fourth, `Authenticator`, is chosen by configuration (see
[Authentication](#authentication)). [Architecture](architecture.md#the-application-data-collector-server-base) describes
their lifecycle.

### Registration and injection

List the class in a `META-INF/services` file named after the interface, here
`src/main/resources/META-INF/services/io.descoped.dc.application.spi.Controller`. Write one class name per line; the
discovery reads every line as a class name, so the file cannot hold comments or blank lines:

```text
com.example.dc.StatusController
```

`UndertowApplication` reads these files with ClassGraph from the class path and the module path, and loads each class
with `Class.forName`. It does not use `ServiceLoader`, so no `provides` clause is involved. Classes are created in the
order they are found. Because they are created by reflection from `io.descoped.dc.api` (`ObjectCreator`), the class and
its constructor must be public, and its package exported; `data-collector-server` exports the packages that hold its
components, services and controllers.

`ObjectCreator` uses the first public constructor whose parameter types are all registered:

| Kind | Can take |
|---|---|
| `Component` | `DynamicConfiguration`, `BusinessSSLResourceSupplier` (null when not configured), components created before it |
| `Service` | everything a component can take, every component, `HealthResourceFactory` |
| `Controller` | everything a service can take, and every enabled service |

A service cannot take another service. A service whose `isEnabled()` returns false is dropped and cannot be injected.

### A controller

A controller handles every request whose first path segment routes to its `contextPath()` (see
[Architecture](architecture.md#the-application-data-collector-server-base)). It matches methods and paths itself, and
dispatches off the IO thread before blocking work. This one answers on `/status` and uses the server's
`WorkerService`:

```java
package com.example.dc;

import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.server.task.WorkerService;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Set;

public class StatusController implements Controller {

    private final WorkerService workerService;

    public StatusController(WorkerService workerService) {
        this.workerService = workerService;
    }

    @Override
    public String contextPath() {
        return "/status";
    }

    @Override
    public Set<Request.Method> allowedMethods() {
        return Set.of(Request.Method.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this);
            return;
        }
        if ("GET".equalsIgnoreCase(exchange.getRequestMethod().toString()) && "/status".equals(exchange.getRequestPath())) {
            exchange.setStatusCode(200);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
            exchange.getResponseSender().send(JsonParser.createJsonParser().toPrettyJSON(workerService.list()));
            return;
        }
        exchange.setStatusCode(400);
    }
}
```

`allowedMethods()` is reported in the `contexts` health resource; it does not restrict requests.

### Services and components

A `Service` is started when the application starts and stopped when it stops; `WorkerService`, `IntegrityCheckService`
and `RecoveryService` are examples. A `Component` holds a shared resource: `initialize()` runs when it is created,
`getDelegate()` returns the resource, `close()` runs at shutdown; `ContentStoreComponent` holds the server's
`ContentStore`.

### Authentication

Every request passes an `io.descoped.dc.application.spi.Authenticator` before it reaches a controller; the server uses
the provider whose `name()` is `http.authentication.provider` (`bearer`, the built-in bearer token, by default). A
service that dc runs for has its own security scheme, so a scheme of its own is added as a provider:

```java
public class ApiKeyAuthenticator implements Authenticator {
    private byte[] keyDigest;

    public ApiKeyAuthenticator() {
    }

    @Override
    public String name() {
        return "api-key";
    }

    @Override
    public void initialize(DynamicConfiguration configuration) {
        // fail closed: the server must not start without the key
        keyDigest = sha256(configuration.find("http.authentication.api-key").orElseThrow(
                () -> new IllegalStateException("http.authentication.api-key is not set")));
    }

    @Override
    public boolean authenticate(HttpServerExchange exchange) {
        String key = exchange.getRequestHeaders().getFirst("X-Api-Key");
        return key != null && MessageDigest.isEqual(sha256(key), keyDigest);
    }

    @Override
    public String challenge() {
        return "ApiKey realm=\"data-collector\"";
    }
}
```

It is a service provider: `provides io.descoped.dc.application.spi.Authenticator with ...ApiKeyAuthenticator;` in its
`module-info.java` and the class name in `META-INF/services/io.descoped.dc.application.spi.Authenticator`, on the
server's module path or class path. `authenticate` runs on a worker thread, so it may block, and it never logs the
credentials it reads. The test server of data-collector-testutils uses the provider `test`: the bearer token for dc's
endpoints, with the mock source under `/api` open, and `TestClient` sends the token.

### Health and metrics resources

Health resources are found by scanning, not by registration. `HealthResourceFactory` scans the packages under
`io.descoped.dc` with ClassGraph for implementations of `io.descoped.dc.api.health.HealthResource`, and creates each
with its no-argument constructor. A metric needs no resource: a class registers it with the Prometheus registry, as
`MetricsApplicationResource` does for `dc_application_since` and `dc_application_uptime`. A health resource must be annotated with `@HealthRenderPriority`; one annotated with
`@HealthResourceExclude` is not created at start: its owner makes it and adds it with
`HealthResourceFactory.addHealthResource(UUID, HealthResource)`, as `WorkerService` does for each worker. Classes
outside `io.descoped.dc` packages are not found.
