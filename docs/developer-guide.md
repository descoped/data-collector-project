# Developer guide

How to build and test Data Collector (dc), use it as a library, and extend it with a content store connector or a
server controller. For how dc is put together, read [Architecture](architecture.md) first. A specification is written
in the [specification language](language/README.md).

- [Building](#building)
- [Testing](#testing)
- [Using dc as a library](#using-dc-as-a-library)
- [The language in Java](#the-language-in-java)
- [The HTTP client](#the-http-client)
- [Writing a content store connector](#writing-a-content-store-connector)
- [Extending the server](#extending-the-server)

## Building

### Requirements

- JDK 27. The build compiles with `release 27`, and the enforcer plugin fails the build on a Java older than 27.
  JDK 27's preview features are on: the build gives `--enable-preview` to javac, Javadoc and every test JVM
  (`preview.argLine` in the root POM). dc uses them only for structured concurrency (`StructuredTaskScope`).
- The secrets client (secrets-client 3.2, on safe-buffers) keeps secret values in guarded native memory and needs native access: every
  test JVM of a module whose tests read secrets gets `--enable-native-access=io.descoped.safe`
  (`native-access.argLine` in the root POM; the modules whose tests create no secrets client set it empty). The tests
  run with guarded memory on, as the server does, on macOS and on Linux: their key, salt and bundles are files under
  a JUnit `@TempDir`, read with the `mounted` and `safe-configuration` providers; none sets
  `safe.memory.guard=off`, and none reaches a cloud.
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
  subclassing call their own overridable methods, or hand out `this`, from their constructors:
  `BufferingContentStore`, two classes of the server, a health resource and a template engine of the test
  utilities.
- No annotation processors run (`<proc>none</proc>`).
- Javadoc runs with doclint `all` and `failOnWarnings`.
- A module that is not yet revised lists the lint categories it still breaks in the properties `lint.exclusions` and
  `doclint.exclusions` in its POM. A revision of the module empties them; nothing is added to them.
- Test classes are compiled with two more lint categories off: `exports` and `missing-explicit-ctor`. Test classes are
  not API.

### Continuous integration

`.github/workflows/ci.yml` runs on pushes to `master`, pull requests to `master`, and by hand. It builds
on JDK 27 (Temurin) with `./mvnw --batch-mode --no-transfer-progress verify javadoc:javadoc`, then runs the made-up
cases of the engine again on one processor ([Made-up cases](#made-up-cases)). For pushes to `master`, it adds the `coverage` profile and a SonarCloud analysis (project
`descoped_data-collector-project`, profile `sonar`); the analysis does not fail the build, and a pull request is not
analysed. It also builds the three
server images (regular, distroless, debug), checks in each a valid example and the wrong specification
`data-collector-server/src/test/resources/check/unknown-feature.dc` with the image's check command, and starts each
until it is ready; it pushes none. CI publishes nothing to Maven Central or Docker Hub.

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

A release is the SDK's jars on Maven Central and the server images on Docker Hub (`descoped/data-collector`), made
by `release.yml` on the owner's go-ahead. See [Releasing](releasing.md).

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

The embedded servers keep their LMDB under the module's `target/test-server`, the server's store of host state
(`_host-limits`) among it. The test servers of each test JVM start from nothing: the first of them removes that
store, so no block or learned limit of an earlier build holds; the servers after it in the JVM share what it keeps. A
test of what outlives a restart, such as `HostStateRestartTest`, gives its servers a directory of its own.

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
the bulk download, the soak run of the host limiter (below), and the JSON token parser in core that reads the bulk
file. The bulk download takes over an hour
and logs some 150 MB. To run one live test, keep `-P live`, or the tag filter leaves it out and the build passes
without running it:

```sh
./mvnw verify -P live -pl data-collector-core -am -Dtest=JsonTokenTest -Dsurefire.failIfNoSpecifiedTests=false
```

The tag filter is set by the properties `surefire.groups` and `surefire.excludedGroups` (the profile `live` sets both);
Surefire's own `-Dgroups` and `-DexcludedGroups` do not override it. `-Dsurefire.excludedGroups=` runs every test,
live ones included.

#### The host limiter's soak run

`HostLimiterSoakTest` (`enhetsregisteret-worker`) runs a feed of Enhetsregisteret's units, each fetched by its own
link, against `data.brreg.no` for 20 minutes, then stops it. Its text declares low caps (at most 4 at once, at most
5 a second, starting at 1), and the run reads ahead, so the limiter has room to decide. It asserts only what a real
host cannot make flaky: no block, the limit within the caps, every place given back. A short run, as when a change
of the limiter is tried by hand (`-Dsoak.duration` takes an ISO-8601 time, at most `PT30M`):

```sh
./mvnw verify -P live -pl data-collector-samples/enhetsregisteret-worker -am -Dtest=HostLimiterSoakTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dsoak.duration=PT2M
```

Every decision of the limiter is written to `target/limits-soak/<host>.jsonl`, one JSON object a line, and `live.yml`
keeps the directory as the artifact `limits-soak` for 30 days, after every run. Times are in milliseconds; each line
has `at`, `event` and `host`, and no URL, header or body:

| `event` | Fields | What it is |
|---|---|---|
| `window` | `limit`, `next`, `answers`, `inUse`, `p50Ms`, `p90Ms`, `baselineMs`, `latency`, `measuring`, `lastedMs`, `spacingMs` | a window of the controller ended: the limit in it and after it, its answers, the most in flight at once, the median and 90th percentile latency of its OK answers and the baseline they were judged against (`null` when not measured), the class of its p90 (`NORMAL`, `HOLD` over 1.5 x the baseline, `CUT` over 2 x), whether the baseline was measured again in it, and the spacing of starts the limiter decided when it ended |
| `limit` | `from`, `to`, `why` | an answer of the host changed the limit: a cut, or a rise after a clean window |
| `pause` | `forMs`, `why` | the host asked dc to wait (`Retry-After`) |
| `block` | `why`, `last` | the host blocked dc; the test fails |
| `retry-refused` | | a failed attempt was not tried again: the retry budget was spent |
| `end` | `status`, `ranMs`, `windows` | how the run ended, the last line |

To read it: the windows show how the limit climbs from 1 (doubling while clean, then one at a time) and whether it
stays at the caps; a `HOLD` or `CUT` window shows the 1.5 x and 2 x rules met on a real host, and how often; the
`baselineMs` of the windows shows the baseline following the host, and a `measuring` window about once a minute
shows it measured again at 2 at once. The windows as rows:

```sh
jq -c 'select(.event == "window") | [.limit, .next, .p50Ms, .p90Ms, .baselineMs, .latency]' data.brreg.no.jsonl
```

### The test harness (data-collector-testutils)

`data-collector-testutils` is a class path library (no `module-info.java`). It starts an `UndertowApplication` from
`data-collector-server-base` as a test server, with the controllers, services and components found on the test class
path. A test of a specification, or of a plug-in a specification uses, is written with the test kit on top of it
(`data-collector-testkit`, [The test kit](sdk.md#the-test-kit)).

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
| `Simulator` | `io.descoped.dc.test.simulator` | The simulated sources, served on `/simulated/<source>/` by `SimulatorController`: the scripted source, the web site a test lays out and the scripted OAuth provider, and those another module of tests adds (`SimulatedSources`). See below. |
| `RefusingContentStore` | `io.descoped.dc.test.content` | A store that fails at a named position, for resume tests. See below. |
| `FetcherContract`, `QueryLanguageContract`, `FunctionProviderContract`, `SignerProviderContract`, `EngineObserverContract`, `ContentStoreContract`, `HostStateStoreContract` | `io.descoped.dc.test.contract` | The contracts of the plug-ins, one for each kind: a plug-in's test extends its kind's and passes. See [The contracts of the plug-ins](sdk.md#the-contracts-of-the-plug-ins). |
| `CapturedLog` | `io.descoped.dc.test.log` | The lines dc logs while it is open, and with `open(loggers...)` every line of the named loggers at every level, so a test can assert that a secret never reaches the log. |
| `HeapCanary`, `HeapDump` | `io.descoped.dc.test.heap` | Proves that a path keeps a secret off the Java heap: a random canary in a file, a subject in a JVM of its own that reads it only through the path under test and ends with `HeapDump.dump`, and a search of its heap dump for the canary as bytes, UTF-16, hex and Base64 (`assertClean`; `assertLeaked` proves the search). dc's own until secrets-client publishes its heap canary, which then replaces it. |
| `StreamSnapshot` | `io.descoped.dc.test.stream` | What a run published to a topic, as text, and `assertGolden(text, file)` to compare it with a golden file. See below. |
| `LanguageDocuments`, `JsonSchemaCheck` | `io.descoped.dc.test.language` | The documents of the language in `docs/language`: `assertDocument(json, file)` checks a feature's JSON document against `feature.schema.json` and compares it with its file; `JsonSchemaCheck` is the small checker of JSON Schema 2020-12 it uses. See [The documents of the language](#the-documents-of-the-language). |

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
pins of `enhetsregisteret-worker` that need its class path, written as text: `FunctionsTest`, which registers
a provider of functions on the class path as a deployment does, and `RunEndMadeStorePinTest`, which registers a content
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

**`html-list-spec.dc`** (`HtmlListGoldenRunTest`), the example of the query language `css`, runs against
`recorded/html-list`: three made-up HTML pages of books (no real site, no personal data), each with a link to the
next but the last. It is run fresh and as a stop and a continue (the limit 4 publishes the first page of three books),
and both publish the same stream and pages.

**`page-test.dc`** (`PageTestGoldenRunTest`), the example task the server ships in `worker.config`, runs against the
synthetic feed of `/api/events`, with its `PORT` placeholder filled by a fixed origin that the host mapping sends to
the test server. Only its entry stream has a golden file: a page's content holds the feed's "next" link, which names
the test server's port, so the page stream is checked by its positions. `RetryWhileTest` covers `retry while` on its
own (a GET that gets 404 twice waits after each and then goes on), since the simulated sources answer polling at once.

**Syntax trees and mistakes** of the text language (data-collector-dsl) have golden files too. `DocumentsTest`
parses the 15 example specifications (`examples/specs/<name>.dc` and the server's `worker.config/page-test.dc`),
which must have no mistake, and compares a dump of each tree with `syntax/<name>.txt`; `MistakesTest` compares the diagnostics of each
`mistakes/<name>.dc` with `mistakes/<name>.txt`, one per line with its line, column, offsets, code and message.
`CommentsTest` walks each tree and checks that it gives back every token and comment of its file, in order.
`FormatterTest` checks that each document formats to itself, byte for byte, and compares the formatted text of each
`formatting/input/<rule>.dc`, one for each rule of the layout in
[core 1](language/core.md#formatting), with `formatting/output/<rule>.dc`, and that of
`comments/every-place.dc` with `formatting/output/every-place.dc`. Every valid text of the module's tests must format
to a text that reads back to the same tree, with every comment, and formats to itself again (`FormatCheck`), and
`LayoutTest` damages the layout of each document, seeded, and checks that it formats back to the document.
`GrammarTest` has a test named for each production of the grammar in the documents of the language,
[core 1](language/core.md#grammar), [api 1](language/api.md#grammar) and the `term` of each query language, and
checks that none is missing. A missing golden file is written and the test fails once; `-Dgolden.update=true`
rewrites them. The documents of the language are checked against its tables too
([The documents of the language](#the-documents-of-the-language)).

**Models read from the text** (data-collector-dsl-model) have golden files as well. `DocumentsTest` reads the 16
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
the document formatted without its comments and blank lines. `PrintedGoldenTest` compares the text of a model built with every kind with
`src/test/resources/printer/every-kind.dc`; `PrintDiagnosticsTest` has a model and its exact diagnostics for each
code of `PrintCodes`, but `print.not-writable`, which no model reaches today and which it tests at its seam in the
writers; `PrintSecretsTest` and `PrintLimitsTest` check that no message shows a text, and the sizes and the nesting
the printer takes; `ResultsTest` checks that a print result and a read result hold their contracts. In
data-collector-dsl, `TokensTest` checks the escapes of each kind of token.

**The golden runs run from the text.** Every golden run of data-collector-core takes its example from
`SpecificationSource`: the text in `examples/specs` (or the server's `page-test.dc`), read into the model, with no
diagnostic. A run that gives a different file is a defect of the engine, the reader or the example, never a reason to
change the golden file. `SpecificationCheckTest` checks that the model of each example checks with no diagnostic
(`SpecificationCheck`), and every golden run asserts that the engine found every text and query it evaluated in the
compiled tables (`CompiledRun`).

`BaselineTest` (data-collector-core) measures two runs by hand, never in CI: it runs only with `-Dbaseline=true`,
and its header says how to read the time and the heap. One run is the 3000-entry feed; the other streams a large JSON
array (`/api/large-array?items=&payloadBytes=`, which the mock server writes item by item) to a slowed store.

Pins hold behaviour the golden runs do not reach, on the code as it is, odd behaviours included (see
[Architecture](architecture.md#odd-behaviours-the-engine-keeps)); a change to the engine that moves one changes its
pin on purpose. `ValuesTest` (core) pins the rules of a value, and `CallSitePinsTest` how each call site fills its
text. `EngineShapePinsTest` pins shapes as text against the scripted source: a request under a
request with `retry while` follows the rule too, an answer with no items ends the steps, a `store` in a feed stores
the item, and a worker topic that differs from the specification's.
`WorkerHealthPinTest` pins the worker's health JSON (`golden/health/worker.txt`: every property, with the values of
time and of the machine masked), `WorkerHealthEventsTest` that it is built from the engine's events alone,
`EngineEventsPinTest` the events an observer hears (`golden/events`) and `EngineObserverMetricsTest` the Prometheus
metrics of a run, all from text.

Defects found by reading are pinned the same way, each reproduced first, so the change that fixes one changes its
test: `DefectPinsTest` (now holding the fixes: a feed without read-ahead reads one page at a time; a position
without content holds nothing back), and in
data-collector-server `DisagreeingMarksPinTest` (a lost buffer folder of the entry topic loses a page of entries, on
the filesystem provider) and `SharedTopicPinTest` (two specifications on one topic: the first to end discards what
the other has buffered).

`RefusingContentStore` (`io.descoped.dc.test.content`) wraps a store so that it fails at a named position: the publish
that holds it writes the positions before it, then it and every later publish to the topic are refused.
`DurableStreamTest.thatNothingIsPublishedAfterARefusedPublish` uses it with a feed the test scripts, which answers any
position.

### Simulated sources

The sources most examples read (Maskinporten, Skatteetaten's FREG and Sirius, Toll, Altinn, MOVEit) cannot be reached
from a test, and no answer captured from them may be in the repository. `data-collector-simulators` simulates them: a
module of dc's own tests, which is not published, since a source of one agency or vendor is no part of the SDK. With it
on the class path the test server serves each on `/simulated/<source>/`, with made-up data (`ClosedSources`, a
`SimulatedSources` service of `data-collector-testutils`). A simulated source follows the source's public
documentation where there is one, and its class names what it was built from; one without public documentation
follows the shape the specification expects and is *regression only*: it shows the engine did not change, not that
the specification matches its source. As with a recording, the specification is not edited:
`Simulator.hostMapping(testServer, origin, source)` gives the pair for `data.collector.http.hostMapping`.

- **Maskinporten** (`MaskinportenSimulator`, from Digdir's documentation of the JWT grant, the token and the
  metadata), strict, in its two environments, `https://maskinporten.no/` and `https://test.maskinporten.no/`:
  `MaskinportenSimulator.hostMapping(testServer)` gives the pairs that send each to a path of its own. Each serves its
  metadata (RFC 8414) at `GET /.well-known/oauth-authorization-server`, its `issuer` and its `token_endpoint`, and
  takes `POST /token` with `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=<JWT>`. It verifies the
  signature with the first `x5c` certificate (which must be valid now), and checks `aud` (the environment's issuer,
  exactly), `iss`, `scope`, `jti` (not used before), at most 120 seconds from `iat` to `exp`, and that the grant holds
  no claim Digdir does not list. Any other host (the old `ver2.maskinporten.no`) and any other path (the old
  `/token/v1/token`) get 404. It accepts any valid certificate, because it knows no client. An accepted grant gets an
  access token made from the client id and the scope; a refused one gets 400 with `error` and `error_description`.
  `ClosedSources.maskinporten()` gives the grants it accepted and the reasons it refused (the 404s among them), and
  `scopeOf(authorization)` tells another simulated source the scope of a bearer token. `answerNext(status, times)`
  answers the next token requests with a failure, as an endpoint that is down for a while, and `assertionIds()` gives
  the `jti` of every assertion it received, so a test can see that each attempt signs a grant of its own.
  `MaskinportenSimulatorTest`
  (data-collector-simulators) holds its refusals; `JwtGrantPinTest` in data-collector-core runs an `oauth` login against it with a
  certificate bundle from `TestCertificates` (core's test sources), which makes bundles as `CertificateScanner` reads
  them.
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
  `fromFeedSequence` given as a task gives it, which wins over the parameter's default.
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
  now). The engine tests written as text run against it (below). `CapacityModel` scripts it as a host with a
  capacity: its latency is `base / (1 - (load - 1) / capacity)`, it answers `503` above its capacity, `429` with
  `Retry-After: 1` above a rate, and a challenge (status 200, an HTML page, with or without `cf-mitigated`) to a burst;
  `install(source)` gives the source its answers and their headers. The tests of the host limiter run against it
  (`HostLimiterTest`).

### Engine tests written as text

**An engine test is written against the text of a specification and what a caller can see**, never against the
engine's classes: a test written as text holds what dc does, however the engine does it.

`EngineCase` (data-collector-core's tests) is the harness of such a test, a case. It is the case of the test kit
(`SpecificationCase`, [The test kit](sdk.md#the-test-kit)) with what only dc's own tests ask of the engine; core cannot
depend on the kit, which depends on core, so core's POM compiles the kit's sources into core's test classes.

- The specification is text, in the test as a text block. The case reads it with `SpecificationReader` and gives the
  model to `Worker.newBuilder().specification(model)`; a text with a diagnostic fails the test. One method,
  `SpecificationCase.build`, builds every worker, and every run of a case asserts that the engine found every text and
  query it evaluated in the compiled tables.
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
  for a state. A run that hangs is shown with a bounded wait on its thread (`Run.thread()`), and the test then frees
  it (answers what the source holds, or interrupts the thread). A test that shows that something does **not**
  happen (no further request while the read-ahead holds the pages back) looks for a fixed, short time and says so
  in its comment (`ConcurrencyPinsTest.window`); that is not a wait for a state.
- `configure(key, value)` sets a configuration key for the runs a case starts after it, such as the number of worker
  threads or the request timeout (also `settings().configure(key, value)`, which gives the settings back).
- `build(text)` builds a worker with the case's settings and does not run it, for what a build alone does or refuses.
- Every run of a case shares the JVM's host limiters, as the server's tasks do (`WorkerBuilder.shareHostLimits()`):
  two runs of a case on one host press it together. A case starts them from nothing (`HostLimiters.shared().clear()`),
  and asserts when it closes that every place a run took at a host was given back. A test whose runs must not share
  what the limiter learned of a host (its retry budget, a cut) clears it before each run, as `StatusPinsTest` does.

The test reads no state of the engine. `DurableStreamTest`, `EngineEdgePinsTest`, `DefectPinsTest`, `RunEndPinsTest`, `EngineShapePinsTest`,
`EngineNodeKindPinsTest`, `RetryWhileTest`, `ItemsFanOutTest`, `SpecificationHeadersTest`, `JwtGrantPinTest`,
`WorkerHealthPinTest`, `WorkerHealthEventsTest`, `EngineEventsPinTest`, `EngineObserverMetricsTest`,
`IterationLimitPinsTest`, `CommittedPositionsPinsTest`, `GetTest`, `PostTest`, `MockDataTest`,
`RunStartVariablesTest`, `TemplateNullTest`, `SharedSpecificationTest`, `CallSitePinsTest` and
`WorkerPageTopicTest` are written this way, and
so are the pins of what the engine does with the stream: `StorePinsTest`,
`PaginationPinsTest`, `ErrorPinsTest`, `StopPinsTest`, `VariablePinsTest` and `NestedCallPinsTest`, with
`NestedFetchTest` (the owner's case of nested fetches), and of what a caller sees of a run: `RunPinsTest`, `RunHealthPinsTest`, `StatusPinsTest`, `MaskingPinsTest` and
`TextQueryPinsTest`, and of what a source receives, what queries and values give, how much runs at once and
what a run leaves behind: `RequestPinsTest`, `SigningPinsTest`, `RequestStatusPinsTest`, `RequestBodyPinsTest`,
`QueryPinsTest`, `ValueRunPinsTest`, `ConcurrencyPinsTest`, `LimitPinsTest` and `LeftBehindPinsTest`. A test of
an odd behaviour (a defect or an accident it is pinned with) carries `@Tag("odd")`.

A test of something that is not a run builds its input from the text of a specification (`EngineCase`, or
`TextModels` for a model), or calls the thing with plain values, as the engine calls it
(`Values.of(settings, functions)`, the parsers of
`io.descoped.dc.core.document`, `CompiledModel.compile(model)`, `QueryBindings`); it reads a worker's services through
`Worker.services()`, which is package-private: a test outside `io.descoped.dc.core.executor` calls the tests'
`WorkerInternals`. The processors of the tests are in `TestProcessors` (core) and `TestProviders` (testutils),
which a text names by class name (`io.descoped.dc.core.TestProcessors$Recorder`).

`start(model)` runs one model the test keeps, so it can run twice or in two runs at once, and
`start(text, beforeStart)` gives the run's worker id to the test before the run starts, so the test can listen for
the run's events by that id, as the server's health does. A case whose requests go to a recording instead of the
scripted source sets `data.collector.http.hostMapping` on its settings (`RecordedSourceTest.recordedCase`).

What a caller gives the worker beside the text is set on `EngineCase.settings()`: headers, parameters, a topic,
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
                  uses api 1, jq 1
                  topic "example"

                  get list "https://source.test/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """);
        assertEquals(WorkerStatus.COMPLETED, ending.status());
        assertEquals(List.of("1", "2"), engineCase.positions("example"));
        assertEquals(List.of("GET /items"), engineCase.source().lines());
    }
}
```

### Made-up cases

`GeneratedCasesTest` (data-collector-core) runs made-up cases on the engine and requires that each keeps the
guarantees of the stream (`CaseGuarantees`, which takes what holds of any specification from the test kit's
`StreamGuarantees`): a run without a fault completes and its stream holds every entry of the
feed once, in the source's order; the stream of a run with a fault is a prefix of the stream without it (one message
per position, in order, no position twice, nothing at or after a refused publish); a page is in `<topic>-pages` once,
in order, and only when every entry of it is in the stream; and the resume completes the stream.

A case is the text of a specification and the script of its source, made from a seed and a number (`CaseGenerator`;
the same seed and number give the same case on every machine): one `get` of a list or a feed of up to 8 pages of
up to 12 entries (an empty page, a short last page, a page without its items field), paged by position or by page
number, ending at a page whose `next` is `null` or at its `stop when`, read ahead 0 to 5, JSON or XML, split by jq, XPath,
`json-items` or `xml-items`, keys read by a query, by a regular expression over a query, or by a query that reckons
them (jq adds one in JSON; in XML, where XPath gives nodes only, a regular expression reads it), items that store at
once or call their document and its referrals up to three deep (`get`, `post`, `put` and `delete`; text, form and multipart
bodies), `each`, variables, headers, `retry while`, `accept`, the task's entry limit and 1, 2, 4 or the default
number of threads, and a busy host (one request answered `429`, with `Retry-After: 0` or without) or a slow one (every
document answered 5 to 35 ms late), drawn from a random of their own so the cases without them are as they were.
Every run asserts that it gave back every place it took at a host. About half the cases have one fault: a refused status of a page, a document or a nested fetch, a status
`accept` takes, a `retry while` that ends in success or in a refusal, a body that is not a document, a page without
its items field, an entry without its key, every document of a page refused, a refused publish, a stop at the n-th
request, a stop inside the publish of the first entry of a page while the last entry of the page before it is late
(the stream a page ahead of the page marks, if the engine let it), or an entry limit that cuts the run. After the fault, the case runs again on the same topic and store with
no fault, resuming from its page mark, and the stream must then be the stream of the case without the fault. What a case leaves out, and why, is
in the comment of `CaseGenerator`. The default run is 400 cases of seed 1, and checks that they cover every shape and
every kind of fault (`CaseCoverage`). A case that breaks a guarantee is made as small as it can be (`CaseShrinker`),
and the failure shows its seed, number, text, script and outcome.

The same test runs made-up crawls (`crawl 1`), 200 of seed 1 by default, in a few seconds. A crawl is a site on
one or two hosts of the simulated site (`SimulatedSite`) and the text of a crawl of it (`CrawlGenerator`, through
`CaseGenerator.crawl`): pages of every kind that link each other in cycles, twice and to themselves, in many written
forms (relative, from the root, against a `<base>`, with a fragment, the host in upper case, the default port), links
out of the scope, under an `except`, to loopback, private and metadata addresses and to no URL, `rel="nofollow"`,
robots meta elements and `X-Robots-Tag`s, 404, 410, refusals, a 500 now and then, pages over the most a body may be,
redirects in the scope, out of it, to `http`, where `robots.txt` disallows, in a chain and in a loop; a `robots.txt`
that disallows `/private/` and lists sitemaps; sitemaps of every form (a `urlset`, an index, indexes nested past the
deepest that is read, a plain list, gzip, gone, out of the scope, disallowed) with entries twice, on another host and
out of the scope; `follow links` to depth 1 to 3, with a region or not, `keep`, `pages at most`, the override, and
1, 4 or 16 places for the first run and for the resume. A quarter of the sites are large, so that F is several
batches. About half the crawls have a fault in their first run: the task's entry limit, a stop at the n-th request
(in the seeding too), a block of the host at an entry, or entries next to each other in F that answer 500 until the
run fails at the third in a row (`data.collector.crawl.failures-in-a-row` is 3 here). After the fault, the crawl is
resumed on the same topic, on the site without the fault.

The reference (`CrawlOracle`) computes on one thread, from the site and the text alone, what the stream and the page
topic must hold by the rules of `crawl 1`: F, each entry's record with the fates of its links, its document, and each
commit record. `CaseGuarantees` requires each run to give the reference's stream and page topic, message for
message (a prefix of them after a stop or a block), with each commit record at its mark, in order, every entry of a
committed batch in the stream and the stream at most one batch past the last commit, and the resume to complete both
as the reference does. A crawl that breaks a guarantee is made smaller and printed with its seed, number, text, site
and runs, and `-Dcomparison.crawl=...` runs it again alone; `-Dcomparison.crawls=...` runs more. The default run
checks that the crawls cover every line of a crawl, every outcome of an entry, fate of a link and outcome and form of
a sitemap, each number of places and each kind of fault.

Each of those crawls that ends is then recrawled (`previous`) on its unchanged site, where half of the documents have an
`ETag`: the recrawl must give the crawl's entries, records and commits, except that each stored entry is `unchanged`,
without the document and with where it is; and a recrawl that an entry limit or a stop ended must resume to the same.

```sh
# one case again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcomparison.seed=1 -Dcomparison.case=13
# one crawl again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcomparison.seed=1 -Dcomparison.crawl=93
# another seed, and more cases and crawls
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcomparison.seed=7 -Dcomparison.cases=2000 -Dcomparison.crawls=2000
```

An engine test holds on a machine with one processor as on many, so CI runs the made-up cases again with one
processor (`JDK_JAVA_OPTIONS=-XX:ActiveProcessorCount=1`, the step "Made-up cases on one processor" of `ci.yml`).

## Using dc as a library

### Dependencies

Import the BOM and depend on core and the connectors you use. The SDK's modules are on Maven Central from 4.0.0 on
([The SDK: the artifacts](sdk.md#the-artifacts)), and a release needs nothing but the dependency. SNAPSHOTs, for
development across repositories, are at `https://maven.descoped.io/`, which needs no credentials: depend on
`X.Y.Z-SNAPSHOT` (builds older than the newest are deleted after 14 days) and add the repository, never with the id
`descoped-snapshots`, which in CI holds the publishing token:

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
        <artifactId>data-collector-dsl-model</artifactId>
    </dependency>
    <dependency>
        <groupId>io.descoped.dc</groupId>
        <artifactId>data-collector-connector-content-stream-rawdata</artifactId>
    </dependency>
</dependencies>
```

`data-collector-core` brings `data-collector-api` with it; `data-collector-dsl-model` reads the text of a
specification into its model. It does not bring a connector: add
`data-collector-connector-content-stream-rawdata` for `rawdata`, or, built from the tag of the version (it is not on
Central), `data-collector-connector-content-stream-discarding` for the `discarding` provider, which the `Worker` uses
when no connector is configured. The BOM does not manage
rawdata-client providers; add the one you use (for example `io.descoped.rawdata:rawdata-client-provider-filesystem`)
with the version of the root POM's `rawdata-client.version` property. Core has the query languages `jq`, `xpath` and
`regex`; for `css`, add `data-collector-query-css` (it can be a `runtime` dependency), built from the tag of the
version, or from a SNAPSHOT. `io.descoped.dc.api` declares
`uses` for every service of the plug-in API, so on the module path a provider module, a query language or a content
store, is resolved without a `requires`.

On the module path, `requires io.descoped.dc.core;` gives the plug-in API too (`requires transitive`). What an
application reads of core is the embedding API, `io.descoped.dc.core.executor` and `io.descoped.dc.core.certificate`
([The SDK: Embedding dc](sdk.md#embedding-dc), with a sample that is a named module). The server also loads
plug-ins from a folder ([Installing a plug-in](sdk.md#installing-a-plug-in)); its start script uses
`--add-modules ALL-MODULE-PATH,ALL-SYSTEM`.

dc is compiled with JDK 27's preview features on (structured concurrency): start the JVM that runs it with
`--enable-preview`, as the server's `java.args` does. A worker whose content store encrypts, or that reads a
certificate bundle (a directory of `secret.properties` or a secrets provider), reads secrets with secrets-client: give
the JVM `--enable-native-access=io.descoped.safe` too (`ALL-UNNAMED` on the class path), or the secrets client
refuses to start.

### Running a specification

Read the text of a specification into its model with `SpecificationReader.read(file, text)`
(data-collector-dsl-model), give the model to `Worker.newBuilder().specification(model)`, and run it. This one pages
through an XML feed, stores each entry and publishes it as a position:

```java
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.util.Map;

public class Collect {

    public static void main(String[] args) throws Exception {
        ReadResult read = SpecificationReader.read("events.dc", """
                specification events "Collect events" {
                  uses api 1, xpath 1, regex 1
                  topic "events"
                  parameter base = "https://api.example.com"

                  source "${base}" {
                    header accept = "application/xml"
                  }

                  feed events "/events?position=${position}&pageSize=10" {
                    start position = 1
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next position = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """);
        if (read.hasErrors()) {
            read.diagnostics().forEach(System.out::println);
            return;
        }

        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory");

        try (ContentStore contentStore = ContentStoreInitializer.open(configuration.get("content.stream.connector"),
                configuration)) {
            Worker.newBuilder()
                    .specification(read.specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .readAhead(5)
                    .build()
                    .run();
        }
    }
}
```

`WorkerBuilder` also takes:

| Method | Effect |
|---|---|
| `specification(Specification)` | The model of the specification (`io.descoped.dc.api.model.Specification`), as `SpecificationReader.read(file, text)` reads it from the [specification language](language/README.md). It is immutable, so one model can be given to many workers, also running at once. `build()` checks the model and compiles its texts and queries. |
| `header(name, value)` | A request header sent with every request, unless the specification has headers of its own; then only those are sent. The value is sent as written, never evaluated. |
| `parameter(name, text)` | A value for a parameter of the specification, as a task gives it (`PUT /tasks?name=value`): text, read as the type of the parameter's default (a whole number, `true` or `false`, or any text), never evaluated, also a text that holds `${...}`; it wins over the default, which is then not evaluated. A name the specification has no parameter of, or a text its type does not take, makes `build()` refuse it (`variable.unknown-parameter`, `variable.parameter-type`). |
| `topic(String)` | Replaces the specification's topic for the whole run: the producers, the committed positions and the page marks it reads, and what it publishes. |
| `contentStore(ContentStore)` | The content store to use; the worker never closes it. Without it, each `build()` creates one, logs a warning, and the worker closes that store when the run ends. |
| `keepContentStoreOpenOnWorkerCompletion(boolean)` | Leaves the topic, the page topic and a store the worker made open when the run ends; whoever reads it then closes it. By default the run closes them. |
| `workerObserver(WorkerObserver)` | Callbacks at start and finish. |
| `buildCertificateFactory(Path)`, `buildCertificateFactory(Path, String)` | Load client certificate bundles from a directory, and optionally pick one. See [Client certificates](#client-certificates). |
| `useBusinessSSLResourceSupplier(Supplier)` | Load one certificate bundle from a `BusinessSSLResource` (`io.descoped.dc.core.certificate`). |
| `stopAtNumberOfIterations(Integer)` | The task's entry limit (`PUT /tasks?limit=`): the stream ends early. The count adds one for each `items` step and each item started, and once it has reached the limit, the stream ends before the next item. The page it ends in is not kept, so a later run writes the rest of it. `null`, or not called: the configuration's `data.collector.task.limit`, or no limit. |
| `readAhead(Integer)` | The task's read-ahead (`PUT /tasks?read-ahead=`): how many positions a feed reads ahead of what is published. `null`, or not called: the configuration's `data.collector.task.read-ahead`, or 0. |
| `debug(Boolean)` | The task's `debug` (`PUT /tasks?debug=`): log each response the run fetches, at `INFO`, with secret values masked. `null`, or not called: the configuration's `data.collector.task.debug`, or off. |
| `previous(String)` | A crawl's `previous` (`PUT /tasks?previous=`): the topic of an earlier, ended crawl in the same content store, which this run compares with and stores only what changed since ([A recrawl](language/crawl.md#a-recrawl)). `build()` refuses it for a specification that is not a crawl, a name that is not a topic name and the run's own topic. |
| `processor(Class)` | Registers a processor's class under its qualified name, which a `process` step then names; for a class no `ProcessorProvider` registers. Without it, `build()` fails for such a name. |
| `destinationCheck(DestinationCheck)` | Refuse origins of the application's own choosing, before anything is sent to them, beside what dc's address guard refuses; it can only refuse ([The embedding API](sdk.md#the-embedding-api)). |
| `shareHostLimits()` | Share the limiters of the hosts with every other worker of the JVM that shares them, as the server's tasks do. Without it, the worker has limiters of its own. |
| `printConfiguration()` | Log the specification as the canonical text of its model, with the values of secret names masked, when the check finds no error. |

`run()` blocks until nothing of the run runs any more, and returns nothing. `runAsync()` returns a
`CompletableFuture<Void>`. `terminate()` asks a running worker to stop; the run then ends with status `CANCELED`.

`build()` refuses a specification the check finds an error in with a `PlanException`, which carries the diagnostics, and one
that names a processor or a certificate bundle the worker does not have with an `UnresolvedNameException`, whose
`code()` names which. To check a specification without building a worker, call `SpecificationCheck.of(model)`, as
the server's `POST /specifications/validate` does: its `diagnostics()` are those `build()` would refuse it with, and
`hasErrors()` says whether it would. Each diagnostic has an address in the model's terms, which the reader's
`SourceMap` finds in the text ([Architecture](architecture.md#the-check-of-a-specification)). The server turns each
refusal into a `400`
answer that lists the diagnostics ([REST API](rest-api.md#put-tasks)). The server image checks specification files the
same way, with the main class `io.descoped.dc.server.CheckSpecifications`
([Administration: checking a specification file](administration.md#checking-a-specification-file)).

```java
SpecificationCheck check = SpecificationCheck.of(read.specification());
if (check.hasErrors()) {
    check.diagnostics().forEach(diagnostic -> System.out.println(diagnostic));
}
```

To try one page against a saved response, with nothing sent and nothing stored, call `DryRun.run`, as the server's
`POST /specifications/dry-run` does. It runs the same check first and throws its `PlanException`, refuses what it
cannot try with a `DryRunRefusedException`, and gives back what the page would do: the request, the items with their
positions and what each would store, the calls, and for a feed its next paging value, whether it ends at the page
and the page mark
([Specification language](language/api.md#a-dry-run-of-one-page)). The tests of data-collector-core print a
result as text with `DryRunPrinter`. The last three arguments are the values of the specification's parameters, the
values of the function's own (here `3` for `nextPage`) and the configuration:

```java
DryRun.Result page = DryRun.run(read.specification(), "enheter-page",
        new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")), savedBody),
        Map.of(), Map.of("nextPage", 3), Map.of());
page.items().forEach(item -> System.out.println(item.position() + " " + item.stored()));
```

### Worker configuration

`WorkerBuilder.configuration(Map<String, String>)` sets the configuration. The worker and the engine read these keys:

| Key | Default | Meaning |
|---|---|---|
| `content.stream.connector` | `discarding` | Provider name of the content store the worker creates when none is given. |
| `data.collector.worker.threads` | available processors + 2 | The most items a run works on at once. A page takes no place, and nothing else of a run counts. |
| `data.collector.http.version` | `HTTP_2` | `HTTP_1_1` or `HTTP_2`. |
| `data.collector.http.redirects.max` | 10 | The most redirects a request follows; 0 follows none, and a redirect is the answer. The client follows none: dc follows each hop ([Redirects](language/api.md#redirects)). |
| `data.collector.http.allowed-addresses` | not set | The addresses that a request to a host the text does not write, or a redirect, may reach although the address guard refuses them: CIDRs, single addresses and host names ([Administration](administration.md#redirects-and-the-address-guard)). |
| `data.collector.http.hostMapping` | not set | Sends requests for an origin to another base URL: `origin=baseURL` pairs separated by `;`, such as `https://data.brreg.no=http://localhost:9999/recorded/brreg`. The manifest keeps the original URL. A mapped request keeps all its headers; the worker logs a warning with the number of mapped origins. Meant for tests against recorded sources. |
| `data.collector.http.client.timeout.seconds` | 20 | Connect timeout. |
| `data.collector.http.request.timeout.seconds` | 15 | Time to wait for a response. |
| `data.collector.http.request.retryCount` | 3 | Attempts per request. |
| `data.collector.http.request.napOnRetryInMillis` | 150 | Pause between attempts, in milliseconds. |
| `data.collector.http.retry-after.max` | `PT5M` | The longest wait a `Retry-After` of a `429` or `503` may ask for; a longer one fails the request and pauses the host this long. |
| `data.collector.http.backoff.first` | `PT1S` | The most a request waits after a `429` or `503` without a `Retry-After`, doubled after each attempt; each wait is between none and all of it. |
| `data.collector.http.backoff.max` | `PT1M` | The longest wait of the back-off. |
| `data.collector.limits.block-cool-down` | `PT15M` | How long a block of a host lasts before one request probes it. |
| `data.collector.limits.wait-for-block` | `false` | Whether a request to a blocked host waits out the block instead of failing. |
| `data.collector.limits.blocks-per-run` | `2` | The blocks of a host that end a run's work on it. |
| `data.collector.limits.idle` | `PT10M` | How long the host limiter keeps a host no run uses. |
| `data.collector.http.user-agent` | `data-collector/<version>` | The `User-Agent` of a request whose source, login and own headers set none. |
| `data.collector.http.contact` | not set | A URL or a `mailto:` address dc's `User-Agent` names. |
| `data.collector.http.accept-language` | not set | The `Accept-Language` of a request whose text sets none. |
| `data.collector.parallel.queueBuffer.threshold` | not set | `items` split by a query waits for the items it started after this many items. |

The whole map is also passed to the content store provider; a specification reads its `spec.` keys as settings,
`setting 'name'` for the key `spec.name`, and no other key.

### Choosing a content store

The content store decides where published positions go:

- `discarding`: nothing is written; everything else is as with `rawdata` (the same checks, limits, counts and last
  positions; see [architecture](architecture.md)). Use it for tests and dry runs.
- `rawdata` with `rawdata.client.provider` set to a rawdata-client provider (`memory`, `discard`, `filesystem`,
  `postgres`, `gcs`, `s3`, if on the path) and that provider's configuration. Add `rawdata.encryption.*` keys to encrypt
  content, with the keys from a secrets provider (a secrets-client provider on the path); see
  [Administration](administration.md#encryption-of-rawdata-content).

Create the store once with `ContentStoreInitializer.open(name, configuration)`, pass
it to each worker with `contentStore(...)`, and close it when you are done. `ContentStore` is `AutoCloseable`.

### Metrics

The Prometheus metrics come with core: the engine reports to the engine observers that `ServiceLoader` finds, and
core provides `PrometheusEngineObserver`, which records in Prometheus' default registry. Nothing is installed. Another
observer, for example one that writes traces, implements `io.descoped.dc.api.observer.EngineObserver`, overrides
the events it needs, and is registered with `provides` in its module (and `META-INF/services` on the class path).
It must not block, since the engine calls it on its own threads. The events of a worker's run carry the worker's id
(`RunEvent.worker()`, `NodeEvent.workerId()`, `PositionEvent.workerId()`), so an observer can tell the workers of one
JVM apart. The server also adds an observer for a while, with `EngineObservers.instance().add(observer)` (core's
`observer` package, which an application does not read): the `HealthWorkerMonitor` of each worker, for the length of
its run, which builds the worker's health output from the events of its worker alone.
The metric names are listed in [Architecture](architecture.md#metrics-and-monitoring).

### Functions

A deployment gives specifications functions of its own, for example to sign a request for a service with a security
scheme of its own, as a provider of `io.descoped.dc.api.function.FunctionProvider` (data-collector-api). A provider
is a feature of the language ([Specification language](language/README.md)): `name()` is
its name, `version()` its version, `meaning()` what its functions are for, and `functions()` maps the name of each
function to a `ProvidedFunction`: what it means, its arguments (each a name, an `ArgumentType` (`TEXT`,
`WHOLE_NUMBER`, `BOOLEAN` or `ANY`) and what it is), what it gives,
and the `ValueFunction`, whose one method, `apply(List<Object> arguments)`, gives the value for the values of the
arguments. A specification names the provider on its `uses` line, `uses api 1, sign 1`, and calls one as
`provider.function(argument, ...)`, as a value or in a string as `${sign.hmac(body)}` (see
[Specification language](language/core.md#values)). dc calls only these functions, by their names: it loads
no class by a name of a specification and calls nothing by reflection.

```java
public final class SigningFunctions implements FunctionProvider {
    @Override
    public String name() {
        return "sign";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Signs a text with the deployment's key.";
    }

    @Override
    public Map<String, ProvidedFunction> functions() {
        return Map.of("hmac", new ProvidedFunction("The HMAC of the text.",
                List.of(new ProvidedFunction.Argument("text", ArgumentType.TEXT, "the text to sign")), "text",
                arguments -> hmac(String.valueOf(arguments.getFirst())))); // thread-safe
    }
}
```

A new function is a new minor version; a function that goes, or whose arguments or meaning change, is a new major.
What the provider says of itself is its document, which a server that has the provider gives at
`GET /language/sign/1` ([REST API](rest-api.md#language)) for tools: the sample provider's is
`data-collector-samples/enhetsregisteret-worker/src/test/resources/language/sign-1.json`.

The arguments come in order, each with its type: a text in quotes is a `String`, a whole number a `Long`, `true` or
`false` a `Boolean`, a name the value it holds (as a query gave it), and a setting its text, or `null` when it is not
set. The list may hold `null`. A function gives any value, or `null`; where a text needs it, it is written as a value
is (a number in decimal, `true` or `false`), and a `null` there fails the step.

Register the provider as a service: `provides io.descoped.dc.api.function.FunctionProvider with ...SigningFunctions;`
in the deployment's `module-info.java`, and its name in
`META-INF/services/io.descoped.dc.api.function.FunctionProvider` for the class path. It needs a public constructor
without parameters. The engine in data-collector-core (`uses` the service) loads the providers once, with the
`ServiceLoader`, and shares their functions among every worker, so a function must be thread-safe. The names of a
provider and of its functions are names of the language (an ASCII letter or `_`, then ASCII letters, digits, `_` and
`-`); two providers of one name, a name that is not a name, a name that is a word of the core or of `api`, a word kept
for later, `core` or `api`, or the name of a query language, stop every worker from being built, with an error that
names it.

A specification that names a provider dc does not have is refused at its `uses` line (`spec.unknown-feature`); a call
of a provider the line does not name is an error at its place (`spec.not-in-uses`), a call of a function its provider
does not give too (`function.unknown`, the message names the functions the provider has), and so is a call with
another number of arguments than the function takes (`function.arguments`). A name used as a feature of the other
kind is an error at its place too, which says what it is: `sign is a provider of functions, not a query language`
for a query `sign '…'`, the reverse for a call `jq.f()`; and the hint to name a feature the line lacks gives the
version dc has, `name it with its version, sign 1.2`. A function that throws
fails the step it is in, with the message `The call sign.hmac in url failed with java.lang.IllegalStateException`:
the provider, the function, the field and the class of what was thrown, never its message or a value, since they may
hold a secret. A test of a provider runs on the class path (`FunctionsTest` in the enhetsregisteret sample, with
`TestFunctions`, whose `sign.hmac('x')` in a URL is sent as the path `/signed:x/`): the service loader skips a
provider that `META-INF/services` names when its class is in a named module, and a module's tests are patched into
the module. A provider's test extends `FunctionProviderContract` (data-collector-testutils), as `TestFunctionsContractTest`
does ([The contracts of the plug-ins](sdk.md#the-contracts-of-the-plug-ins)).

### Signers

A service with a security scheme of its own (an HMAC of each request, a signature of AWS's kind, a time and a nonce)
is reached with a **signer**: a provider of `io.descoped.dc.api.signing.SignerProvider` (data-collector-api) gives
signers by name, and a specification names one with `signed by provider.signer(name = argument, ...)` in its source,
for every request of a function to the origin of the source's URL, or on one request
([Signers](language/api.md#signers)). A provider is a feature of the language, as a provider of functions is:
`name()`, `version()` and `meaning()` say what it is, and `signers()` maps the name of each signer to a
`ProvidedSigner`: what it means, its arguments (each a name, an `ArgumentType` and what it is, as a function's), the
names of the headers it adds, and the `RequestSigner`, whose one method, `sign(SignedRequest request, Map<String,
Object> arguments)`, gives those headers for the request as it will be sent: its method, its URL, its headers (every
other header, those dc adds too) and its body's bytes.

```java
public final class HmacSigners implements SignerProvider {
    @Override
    public String name() {
        return "hmac";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Signs a request with HMAC-SHA256.";
    }

    @Override
    public Map<String, ProvidedSigner> signers() {
        return Map.of("sha256", new ProvidedSigner("Signs the method, the path and the body.",
                List.of(new ProvidedFunction.Argument("keyId", ArgumentType.TEXT, "the name of the key"),
                        new ProvidedFunction.Argument("secret", ArgumentType.TEXT, "the key")),
                List.of("X-Key-Id", "X-Signature"),
                (request, arguments) -> Map.of("X-Key-Id", String.valueOf(arguments.get("keyId")),
                        "X-Signature", hmac(arguments.get("secret"), request)))); // thread-safe
    }
}
```

The arguments come by their names, each as a function's argument comes (a text a `String`, a whole number a `Long`, a
setting its text or `null`); the text gives every one the signer takes, or is refused before the run. An argument of
the type `ArgumentType.KEY` comes as an `io.descoped.dc.api.signing.SigningKey`: the text names a private key in the
worker's secrets provider (`'name'`), and the signer gets a handle that signs bytes (`sign(algorithm, content)`, the
signature as JOSE writes it) and tells its algorithms, its key id, its public key and its certificates, never the
private key, which is read into guarded memory for each signature and closed when it is made. The key signs only
requests to the origins `data.collector.credentials.<name>.origins` binds it to; dc checks that before it calls the
signer. dc's `oauth` logins sign their grants and client assertions with the same handle. A signer is called before each
attempt of a request, so a signature that holds a time or a nonce is fresh on a retry; it is never called in a dry
run, which shows its headers as `****`. It must give only the headers its provider names, each with a value, and at
least one: anything else fails the request, and so does a signer that throws, with the message `The signer
hmac.sha256 failed with java.lang.IllegalStateException`, never its message. Its arguments, the names they read and
the headers it adds are secret, and masked wherever a run masks a secret header. The body a signer gets is read once
for the request and kept for its attempts: a multipart body, whose publisher gives its bytes, is read into memory
whole, once, when the request is first signed.

Register the provider as a service, `provides io.descoped.dc.api.signing.SignerProvider with ...HmacSigners;` and
`META-INF/services/io.descoped.dc.api.signing.SignerProvider`, with a public constructor without parameters. The
engine loads the providers once with the `ServiceLoader` and calls a signer by its provider's name and its own only,
never by reflection. The rules of names are those of a provider of functions, and no two features, of whatever
kind, give one name; a provider that gives a signer without headers, a header that is not an HTTP token, or one header
twice, stops every worker from being built. A new signer is a new minor version; one that goes, or whose arguments or
headers change, a new major. The server gives its document at `GET /language/<name>/<version>`: the sample provider
of the tests, `TestSigners` in the enhetsregisteret sample, gives
`data-collector-samples/enhetsregisteret-worker/src/test/resources/language/hmac-1.json`, and `SignersTest` runs it
against a source on localhost, which checks the signature of every attempt. A provider's test extends
`SignerProviderContract` (data-collector-testutils), as `TestSignersContractTest` and `TestKeySignersContractTest` do
([The contracts of the plug-ins](sdk.md#the-contracts-of-the-plug-ins)).

### Fetchers

A request gets its answer from a **fetcher**. `http`, dc's own, is the `java.net.http` client of
[The HTTP client](#the-http-client); it is part of `api 1` and every request without a `fetch with` line uses it. A
deployment that needs another way to fetch (a browser that renders a page, a store of files) gives a provider of
`io.descoped.dc.api.fetch.FetcherProvider` (data-collector-api), and a specification names it with
`fetch with name(option = value, ...)` on a request or a feed ([Fetchers](language/api.md#fetchers)). A provider is a
feature of the language, as a provider of signers is: `name()`, `version()` and `meaning()` say what it is,
`options()` lists its options (each a `FetcherOption`: a name, an `ArgumentType`, what it is, and whether a text must
give it), `check(options)` says what else is wrong with the options a text writes, before the run, and `open(context)`
opens the `Fetcher` of one run.

```java
public final class FilesFetcher implements FetcherProvider {
    @Override
    public String name() {
        return "files";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Answers a request from a folder of files by the path of its URL.";
    }

    @Override
    public List<FetcherOption> options() {
        return List.of(new FetcherOption("root", ArgumentType.TEXT, "the folder the files are read from", true));
    }

    @Override
    public List<String> check(Map<String, Object> options) {
        return options.get("root") instanceof String root && !Files.isDirectory(Path.of(root))
                ? List.of("the option root names no folder") : List.of();
    }

    @Override
    public Fetcher open(FetcherContext context) {
        return request -> {
            Path file = Path.of((String) request.options().get("root")).resolve(request.url().getPath().substring(1));
            return Fetched.bytes(request.url(), OptionalInt.empty(), Map.of(), "application/json",
                    Files.readAllBytes(file), Map.of("path", file.toString()));
        };
    }
}
```

- **What dc checks first.** Before `check` is called, dc refuses an option the fetcher does not take, a required one
  the text leaves out, and a value the text writes of another type than the option's. `check` gets the options the
  text writes as a text (`String`), a whole number (`Long`) or a boolean; one the text gives as a name or a setting is
  known only in the run. Each problem it gives is a sentence that names the option, never its value; dc reports them
  together as `fetch.options`.
- **The context** (`FetcherContext`) has the timeout of an attempt (`data.collector.http.request.timeout.seconds`),
  dc's `User-Agent`, the most of a body (`maxBodyBytes()`), `mayReach(url)`, and the worker's configuration, from
  which a fetcher reads keys of its own. A value of the configuration may be a secret: never log one. `mayReach` is
  dc's guard against addresses for a request a fetcher makes of its own (a browser's scripts): it is true for an
  `http` or `https` URL whose host the text writes and is not a metadata address, or whose addresses are none dc does
  not reach (loopback, private, link-local, shared, metadata), unless the operator allows them. A fetcher asks it
  before each such request; the request's own URL dc has checked.
- **An attempt** (`FetchRequest`) has the method, the URL, the request's own headers, its body's `Content-Type` and
  the headers [dc adds](language/api.md#the-headers-dc-adds) (`User-Agent`, `Accept`, `Accept-Language`; not
  `Accept-Encoding`, which is the fetcher's own) (never the source's or the worker's headers, and none that is secret), the body's bytes, the
  values of the options by their names (a setting that is not set is `null`) and which attempt it is, from 1. A
  fetcher sends the headers only to the origin of the request's URL, never with a sub-resource to another origin,
  and follows no redirect: it gives the redirect (its status and `Location`) as its answer, and dc follows it, a new
  attempt with the same fetcher under the host limiter, the origins of the credentials and the address guard
  ([Redirects](language/api.md#redirects)). dc keeps everything around it:
  the order of the requests, where headers go, the limits of the host, the attempts and their waits, `accept` and
  `retry while`, and what is stored. A fetcher never writes the stream.
- **What it gives** (`Fetched`): the URL it ended at, the status when the source gave one (`OptionalInt.empty()` for
  none, which is a success: `accept` and `retry while` act only on a status), the headers, the content type when it
  knows it, the body as bytes (`Fetched.bytes`) or in a file it hands to dc (`Fetched.file`; dc reads it and deletes
  it), and what it reports, by name, which the manifest records under `fetch-info.details`. The body is the document
  itself, decoded: a fetcher negotiates content codings and decodes them, since dc decodes only what its own `http`
  reads. A body over [the most](language/api.md#the-body-of-an-answer) fails the request; a fetcher that stops reading
  at the most throws `BodyTooLargeException`, which fails it the same way (`response.too-large`, no retry). A fetch
  that ends at another URL than the request's is checked by dc's guard as a redirect's hop is. dc measures the duration
  itself, and records the fetcher's name and the final URL beside it.
- **Failing.** A fetch that fails throws `IOException`: the attempt counts as failed, and dc tries it again while
  attempts are left. dc logs each failed attempt with the class of its failure and its causes, never their messages,
  which may hold a URL's query or a part of a document; a fetcher that throws `FetchFailedException` gives a reason
  it wrote itself (its own words, a key, a status, a class), which dc logs beside the class, so an operator sees why
  (`browser`: a browser that cannot be reached, or that refuses the name it is reached by). dc runs each attempt on a virtual thread of its own and interrupts it when it takes longer than
  the timeout, so a fetcher stops when interrupted; a file it still gives after is deleted. A provider whose `open`
  throws fails every request of the run through it, at once, and is not asked again in that run. A fetcher is called from many threads at once, and dc closes it
  (`close()`, nothing by default) when the run ends.
- **No credentials.** A request through another fetcher than `http` has no login, no signer and no secret header,
  and the source's signer does not sign it (`fetch.credentials`, before the run): a fetcher may make requests of its
  own, which dc cannot sign. A dry run never calls a fetcher. `ScriptedFetcher` (`scripted 1`, data-collector-testutils)
  answers as its options say (a status, a body as a file, a delay, failures, a redirect, another final URL
  (`endsAt`), a body over the most (`tooLarge`), an `ETag` (`etag`)) and keeps a journal of what it was
  given, for tests; `FetchAttemptsTest` runs it. It opens browser sessions too, which run no browser (its page the
  body, no cookie, cookies that fail to be read with `cookiesFail`), for the tests of how a journey's session ends.

Register the provider as a service, `provides io.descoped.dc.api.fetch.FetcherProvider with ...FilesFetcher;` and
`META-INF/services/io.descoped.dc.api.fetch.FetcherProvider`, with a public constructor without parameters. The engine
loads the providers once with the `ServiceLoader`, opens a fetcher the first time a run's request names it, and calls
it by its name only, never by reflection. The rules of names are those of a provider of functions, and `http` is no
provider's name; no two features, of whatever kind, give one name, and a provider that gives an option twice stops
every worker from being built. A new option is a new minor version; one that goes or changes, a new major. The server
gives its document at `GET /language/<name>/<version>`, with its options: the test fetcher `FilesFetcher`
(data-collector-testutils), registered in the enhetsregisteret sample's test resources, gives
`data-collector-samples/enhetsregisteret-worker/src/test/resources/language/files-1.json`, and `FetchersTest` runs it.
A provider's test extends `FetcherContract` (data-collector-testutils), as the tests of `FilesFetcher`,
`ScriptedFetcher` and `http` do ([The contracts of the plug-ins](sdk.md#the-contracts-of-the-plug-ins)).

### Adding a query language

A query language is one class and one service line: a provider of `io.descoped.dc.api.query.QueryLanguage`
(data-collector-api) with a public constructor without parameters, registered with `provides
io.descoped.dc.api.query.QueryLanguage with ...` in its `module-info.java` and in
`META-INF/services/io.descoped.dc.api.query.QueryLanguage` for the class path. A specification then writes a query in
it as its name and a raw literal, `lines 'book '`, after naming it with its version on its `uses` line,
`uses api 1, lines 1`; nothing else changes: the reader, the printer and the formatter take any name. A language is a
feature of the language ([Specification language](language/README.md)) and says what it is:
its version, what a query of it reads, what it gives, and whether it takes bindings and can split; the server gives
that as the language's document at `GET /language/<name>/<version>`. `data-collector-query-css` is a provider in a module of its own; core's `JqLanguage`, `XPathLanguage`
and `RegexLanguage` are the others. What each method does is in [Architecture](architecture.md#query-languages); in
short:

```java
public final class LinesLanguage implements QueryLanguage {
    public String name() { return "lines"; }               // as the text writes it
    public String title() { return "lines query"; }        // "The lines query ... does not compile"
    public FeatureVersion version() { return FeatureVersion.of(1); } // the text writes uses lines 1
    public String meaning() { return "Reads a text as its lines."; }
    public String gives() { return "As a split, each line; as a value, text."; }
    public boolean readsInput() { return false; }          // it reads the document, not the query before it
    public boolean takesBindings() { return false; }       // no with { ... }
    public boolean splits() { return true; }               // a query can be the split of items or each
    public CompiledQuery compile(String text) { ... }      // or throw QuerySyntaxException(problem, range, cause)
    public boolean isItem(Object document) { return document instanceof String; }
    public Object parse(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }
    public byte[] serialize(Object item) { return ((String) item).getBytes(StandardCharsets.UTF_8); }
    public String contentType() { return "text/plain"; }
    // accept() is contentType() unless the language reads more than it writes
}
```

`CompiledQuery.split(document, bindings)` gives the items of a document in order, each one the language reads as it
is (`isItem`) and writes (`serialize`), and `CompiledQuery.splits()` says whether the query splits at all (`true` by
default; a query that splits nothing answers `false`, and the check refuses it as a split with `query.not-a-split`).
A compile that fails with anything but a `QuerySyntaxException` is reported as `query.syntax` with the exception's
class alone. `CompiledQuery.value(document, bindings)` gives one value with its type
(`String`, `Long`, `BigDecimal`, `Boolean` or `null`). A query that fails on a document, and bytes that are not a
document of the language, fail with a `QueryException`. One provider serves every run, so it and the queries it
compiles are safe for threads; a document is input from outside, so a provider runs and fetches nothing it names, and
its failure messages never show it: a parser's exception, whose message may show a token of the document, is given by
its class and place, and never as the cause. A provider's test extends `QueryLanguageContract` (data-collector-testutils), as
the tests of `jq`, `xpath`, `regex` and `css` do ([The contracts of the plug-ins](sdk.md#the-contracts-of-the-plug-ins)). A name two providers give, a name the text cannot write as a name, a word of the
core or of `api` (such as `body`, `json-items`, `xml-items` or `items`), a word kept for later, `core` or `api`, or
the name of a provider of functions, refuses every specification. `LinesLanguage` and `QueryLanguageProviderTest` in the
enhetsregisteret sample are the test of it: registered in the sample's test resources, on the class path, found by
its name, used in a text and run.

## The language in Java

The [specification language](language/README.md) is read, formatted and printed by two modules: data-collector-dsl
(JPMS `io.descoped.dc.dsl`) reads a text into a syntax tree, reports its mistakes and prints it in the one layout; it
stands alone, with nothing but the JDK, and knows nothing of dc's model or engine. data-collector-dsl-model (JPMS
`io.descoped.dc.dsl.model`) reads a text into the model of `io.descoped.dc.api.model`, with its diagnostics and a
source map, and prints a model as text. The tables of the language, the words of each feature, are
`io.descoped.dc.dsl.language` (`CoreFeature`, `ApiFeature`, `Language`); the parser reads them, and they write the
documents tools read (`FeatureDocument`, [The documents of the language](#the-documents-of-the-language)).

### Reading a text

```java
ParseResult result = SpecificationParser.parse("enhetsregisteret.dc", text);
SpecificationFile tree = result.tree();        // as much of the tree as could be read
List<SyntaxDiagnostic> mistakes = result.diagnostics(); // empty when the text is a specification
```

`SpecificationParser.parse` never throws for a mistake in the text, whatever the text is: an empty text, a text of
only comments, binary rubbish or a very long line each give diagnostics and a tree. Each mistake is a
`SyntaxDiagnostic` (`io.descoped.dc.dsl`): its code ([core 1](language/core.md#mistakes)), the file, the span (the
offsets in the text, and the line and the column of its start, from 1) and a message; it has no severity, since every
one is a mistake. Its `toString()` is `file:line:column code: message`. A caller that needs dc's
`io.descoped.dc.api.plan.Diagnostic` maps each `SyntaxDiagnostic` to it.

### The syntax tree

The tree is in `io.descoped.dc.dsl.syntax`: sealed interfaces and records, one kind for each production that carries
meaning. It is plain data. Every node knows where it is in the text (`Span`: the start and end offset, and the line
and column of its start, from 1).

| Production | Kinds |
|---|---|
| file | `SpecificationFile` (the specification and the comments after it), `Specification` |
| uses, feature-use, version | `Uses`, `FeatureUse`, `VersionLiteral` |
| header | `Header`: `Topic`, `Parameter`, `Source`, `Auth`, `OAuth` |
| source-line | `SourceLine`: `HeaderLine`, `Certificate` |
| oauth-line | `OAuthLine`: `Issuer`, `ClientId`, `ClientCertificate`, `Grant`, `Scope`, `Resource`, `Claim`, `LoginOrigin` |
| login-request, login-step | `AuthRequest` (with its `Method`); `AuthStep`: `Next`, `Expires` |
| function | `Function`: `Request` (with its `Method`), `Feed`, each with its parameters (`Name`s) |
| request-line | `RequestLine`: `HeaderLine`, `RequestAuth`, `Body` (with its `BodyEncoding` and an optional `Sign`), `Part`, `Retry`, `Accept` |
| codes, code | `Code` |
| start, next, stop | `FeedLine`: `Start`, `Next`, `Stop` (with its `Comparison`) |
| step | `Step`: `Call`, `Items`, `Each`, `Store`, `Process` |
| argument | `Argument` |
| `var` in items | `ItemVariable` |
| `with` of store | `State`, `StateEntry` |
| `+ n` or `- n` of a next | `Offset` |
| query, term, binding | `Query`, `Term`: `LanguageTerm`, `BodyTerm`, `JsonItemsTerm`, `XmlItemsTerm`, `NameTerm`, `LiteralTerm`; `Binding` |
| value | `Value`: `StringLiteral` (its `StringPart`s: `TextPart` and `Placeholder`), `IntegerLiteral`, `BooleanLiteral`, `SettingValue`, `CallValue` (its `CallArgument`s: `Name`, `RawLiteral`, `IntegerLiteral`, `BooleanLiteral`, `SettingValue`) |
| leaves | `Name`, `DurationLiteral`, `RawLiteral` |

A value keeps what the author wrote and gives its cooked form too: a `StringLiteral` has its text as written, with
its quotes and escapes, and its parts; a `TextPart` has its text as written and unescaped; a `Placeholder` has its
text as written, from `${` to `}`, and its name or its call; a `RawLiteral` has its text as written, with `''`, and
the text it holds; an `IntegerLiteral` has its text as written and its number, which is also the number of a status
code and a `retry`; a `BooleanLiteral` has its boolean; a `SettingValue` has the raw literal of its name, and a
`CallValue` its provider, its function and its arguments. A `Name` has its text and how it is written: the word, or,
for a `data-name` written as a string, the string with its quotes and escapes (`isString()`),
its text the string's text unescaped.

### Comments and blank lines

The tree keeps every comment and the blank lines between statements, so that a text can be printed again with them.
Nothing the author wrote is lost but the layout inside a statement (white space, and where a statement breaks its
lines).

- A **statement** is a node an author writes on a line of its own: the specification, its `uses` line, a header, a
  line of an `oauth` login, a request of a login and its `next` and `expires` lines, a function, a request line, a feed's
  `start`, `next` and `stop`, a step, a `var` of an items block and an entry of a store's `with` block. Each has
  `Trivia`:
  - `leading`: the comments on lines of their own before it, each with the blank lines before it, and the blank lines
    after the last comment;
  - `inner`: the comments between its own tokens, each anchored to the token it follows (its index, from 0, among
    the statement's tokens; the tokens of the statements nested in it are not counted);
  - `lineEnd`: the comment after its last token on the same line.
- A **block** (the specification, a login and each of its requests, a request, a feed, an items or
  each block, a store's `with` block) has `close`: the comments and blank lines before its closing `}`.
- `SpecificationFile.end` holds the comments and blank lines after the specification.

### Formatting a text

`SpecificationFormatter` prints a specification in the one layout of the language, whose rules are in
[core 1](language/core.md#formatting):

```java
FormatResult result = SpecificationFormatter.format("enhetsregisteret.dc", text);
String formatted = result.text();                        // null when the text has mistakes
List<SyntaxDiagnostic> mistakes = result.diagnostics(); // empty when there is a text

String again = SpecificationFormatter.format(tree);      // a tree read without mistakes
```

**A text with a mistake is never formatted:** the result has its diagnostics and no text, since a tree read after a
mistake can lack parts, and printing it would lose what the author wrote. `format(tree)` takes a tree that
`SpecificationParser` read without mistakes, or one built to the same rules, and refuses a tree that lacks a part the
grammar requires or nests its blocks deeper than 64. The formatter reads the tree once, in time linear in the length
of the text, and its recursion is no deeper than the parser's.

`Tokens` writes the leaves of a tree built to be printed: `isName(text)` says whether a text is a name, and
`string(text)`, `template(text)` and `raw(query)` give a text written as a string without placeholders (with `"`,
`\` and a `$` before `{` escaped), as a string with placeholders (each `${` of the text starts one) and as `'...'`;
in a string a line feed, a carriage return and a tab are written `\n`, `\r` and `\t`. `name(text)` gives a
`data-name`: a name when the text is one, else a string. Each writes the token, reads it back with the lexer, and
gives it only when that gives back exactly the text; a text that no token can hold gives nothing: a raw literal with a
line break, a template with a `${` that does not start a placeholder, and a `data-name` that is empty or holds a
control character. A string without placeholders holds every text.

### Reading a text into the model

`SpecificationReader` (data-collector-dsl-model) reads a text into the model of a specification
(`io.descoped.dc.api.model`):

```java
ReadResult result = SpecificationReader.read("enhetsregisteret.dc", text);
Specification model = result.specification();      // null when there is a diagnostic
List<Diagnostic> mistakes = result.diagnostics();   // empty when there is a model
SourceMap places = result.sourceMap();              // null when there is no model
```

The reader parses the text first. When the parser reports a mistake, the reading stops there: each mistake is an
`io.descoped.dc.api.plan.Diagnostic` with the parser's code, message and place, and there is no model, since a tree
read after a mistake can lack parts. Otherwise the reader turns the tree into the model, and reports what the
grammar allows but the model cannot hold, in the same way, with a code of `ModelCodes` (`model.*`, listed in
[core 1](language/core.md#codes) and [api 1](language/api.md#codes)), at the part of the text it is about: for a name
or a line written twice, the second one. A model is given only for a text without a diagnostic. The reader never
throws for anything in the text, and its messages follow the parser's rule: they never show the text of a string or a
raw literal. It checks one function at a time and only what the model holds, and keeps each header name as written,
also two names that differ only in upper and lower case (`Accept` and `accept`). Whether the records of the model fit
together is checked on the model, after the reading ([Checks on the model](#checks-on-the-model)).

Most lines map to one record each, as their names say. Where the text alone does not say it:

- **The start function is the first function in the file.** The text has no word for it.
- **The `uses` line** is the specification's `uses`: each feature by its name with its `FeatureVersion` (a major and
  a minor, `1` is `1.0`), in the written order. The source map has the place of each (`SourceMap.use(feature)`).
- **Parameters.** `parameter name = value` is an entry of the specification's `parameters`, in the written order,
  its value the default. `source "url" { ... }` is the `Source`: its URL, a template, its `header` lines and its
  `certificate`. The names in `(...)` after a function's id are its `parameters`, in order. A call's argument written
  as a name alone, `call f(id)`, is the argument `id` with the query `Reference(id)`; so is a term that is a name
  alone in a query (`id = key`), which reads the value of that name. A name alone cannot be `true`, `false` or a word
  that starts a statement (`store`, `call`, `items`, `next`, ...).
- **A string is a `Template`**: its text, with each placeholder in it written as it is, `${name}` or
  `${provider.function(...)}`. A string that would hold a `${` the author escaped (`\${`) is refused
  (`model.escaped-placeholder`), since a template cannot hold it yet.
- **A whole number and `true` or `false`** are a `Literal`: a `Long` or a `Boolean`. `store true` stores under the
  key `true`, a `Literal` too. Alone as a query, a whole number or a boolean is a `Literal` as well, which gives itself
  (`stop when jq '.count' = 0`).
- **`setting 'name'`** is a `Setting`, and **`provider.function(...)`** a `FunctionCall` of the provider, the
  function and the arguments: a name is a `Reference`, a whole number or a boolean a `Literal`, a setting a
  `Setting`, and a raw literal a `Template` of plain text, which holds no `${`.
- **A pipeline nests.** In `a | b | c` each later term takes the one before as its input: the model holds `c`, whose
  input is `b`, whose input is `a`. `body` is `ResponseBody`; `json-items` and `xml-items` are `StreamItems`. A
  binding `with { a }` binds the variable of the same name; `with { a = b }` binds the variable `b` to the name `a`.
- **`next name = query + n`** is a `Next` whose `add` is `n`, and `- n` one whose `add` is `-n`; without a sign the
  `add` is 0.
- **`store name`** stores under the key `name`, a template of that text. `store "..."`, `store setting '...'` and a
  call have that value as the key.
- **The lines of a request.** The `header` lines of the same name collect into that name's list, in order, both in
  the source and in a request. All `part` lines of a request make one multipart body. One `accept` line is one
  `Accept`: its codes, and its `when` when it has one; a single code is a range of one code. Without an `accept`
  line, only 200 is accepted.
- **A login.** `auth name { ... }` is a `Login` of the specification's `logins`, in the written order: its requests
  are `LoginRequest`s, each with its method, URL, the lines a request has (`header`, `body` or `part`, `retry`,
  `accept`), its `next` lines and its `expires` query; its `header` lines collect by name as a request's do. A
  request's `auth name` line is its `login`, the login's id. The names of the `next` lines of one login are its own.
- **A feed.** `feed name url { ... }` is a `Feed`: its request lines as a request's, its `start` a `Start` (a value,
  or `get url query`, a request whose answer the query reads), its steps, its `next` a `Next` and its `stop` a `Stop`
  of two queries and a `Comparison`.
- **Durations.** A duration (`15s`, `500ms`, `2m`, `1h`) is a `java.time.Duration`.
- **Plain text.** The name of the specification, the certificate, the client certificate of an `oauth` login, the
  charset of a part, the processor of a `process` and the values of an `accept ... when` are plain text in the model: a string there
  holds no placeholder (`model.not-plain-text`), and all but the values must not be empty (`model.blank-text`). The
  topic is a template, which the parameters of the specification fill in, and must not be empty either.
- **A name written as a string** is its text, each escape replaced by its character: `header "X-Api.Version"` is the
  header `X-Api.Version`. The model holds no blank name, so a name of only white space is refused.

### The source map

`SourceMap` gives the place in the text (`SourcePlace`: the file, the line and the column, and the offsets) of each
part of the model it was read with, so that a later finding about the model can point into the text. A place gives
itself as a diagnostic's `origin()` and `range()`.

- The parts of the specification are found by kind: `specification()`, `topic()`, `certificate()`, `limits()` and
  `limitsFor(index)` (the source's `limits` block and its `limits for` blocks, by their index in the model),
  `header(name, index)`, `variable(name)` and `login(id)`, each the line the author wrote (a line of an `oauth` login
  is found by its address, `find(StepAddress.login(id).part("issuer"))`, `.part("claims").key(name)`, and so on); the `uses` line by `uses()`, and each feature on it by `use(feature)`.
- A function is found by its id (`function(id)`, `functionName(id)`), and a step by the function's id and the step's
  index path (`step(id, index, nested...)`): its index in the function's steps, then its index in the steps of the
  `items` or `each` block it is in. The steps of a feed are its steps, between its `start` and its `next`.
- A function, a step and their fields are found by a `StepAddress`, as a diagnostic of the compile names them
  (`find(address)`): `StepAddress.of("page").step("steps", 0).part("split")` is the split of the first step of the
  function `page`. A field is named as the model record's component; an element of a list field by its index and an
  entry of a map field by its key, as `StepAddress` writes them. A field that holds a value, a query or a name is the
  text of it; a field that holds a line of its own (`body`, `retry`, an `accept` line, a part) is that line. The
  `start`, `next` and `stop` of a feed are `.part("start")`, `.part("next")` and `.part("stop")`, each the line: the
  start's `value`, or its `url` and `query`, the next's `query` and its `+ n` or `- n` (`add`), and the stop's `left`
  and `right` are under them. The input of a query is under its `input`, and the raw literal of a language query
  under `text`.
- An address with a call path, which a check on the model gives (`list#1/document#0`), is found in the last function
  on the path: `find` gives the place of the step in that function.
- A login is found by its id (`login(id)`, its whole block) or by an address from `StepAddress.login(id)`, written
  `auth id`: its requests are `.part("requests").index(i)`, each with its fields as a request's are, its `next` lines
  `.part("next").index(j)` (their `name` and `query` under them) and the query of its `expires` `.part("expires")`;
  its headers are `.part("headers").key(name).index(i)`. The `auth` line of a request is the request's
  `.part("login")`.

### Printing a model

`SpecificationPrinter` (data-collector-dsl-model) prints a model of `io.descoped.dc.api.model` as text, the other
direction of the reader:

```java
PrintResult result = SpecificationPrinter.print(model);
String text = result.text();                        // null when there is a diagnostic
List<Diagnostic> mistakes = result.diagnostics();   // empty when there is a text
```

The printer builds the syntax tree of the text and gives it to `SpecificationFormatter.format(tree)`, so the text is
always in the [layout](language/core.md#formatting) of the language. It has no comments, and only the blank lines the
layout always has: after the headers and between functions.

**The law.** For every model `m` that prints, `SpecificationReader.read(file, print(m).text())` has no diagnostic
and gives a model equal to `m`: equal as records, and in the order of every list and map too. The one exception is
the order of the functions: the text starts at its first function, so the printer writes the start function first
and the others after it in their order, and the model read back has the start function first. Record equality does
not compare the order of a map, so the two are equal as records all the same.

Each writing is the mirror of a reading in [Reading a text into the model](#reading-a-text-into-the-model):

- The `uses` line first, then the lines of the specification in the order `topic`, `parameter`, `source`,
  `auth` (the logins, each by requests or `oauth`, in the order of the model); a source without headers and certificate is one line, `source "url"`, and one with them has its
  `header` lines, then its `certificate`, in a block. The lines of a request and of a feed are in the order `auth`,
  `header`, `body` or `part`, `retry`, `accept`. A feed has its request lines, then `start`, its steps, `next`, and
  `stop` when it has one. A login has its requests in order, each with its request lines, then its `next` lines, then
  its `expires`; then its headers. A header is one line for each of its values.
- A function's parameters follow its id in `(...)`; a function without parameters has none. An argument whose query
  is a `Reference` of its own name is the name alone (`call f(id)`); any other `Reference` is the name
  (`id = key`).
- A `Template` is a string: in the text between its placeholders a `"` and a `\` are escaped, a line feed, a
  carriage return and a tab are `\n`, `\r` and `\t`, and each `${...}` of the template is written as it is. Plain
  text (the name of the specification, the certificate, a bundle, a charset, a processor, a value of
  `accept ... when`) is a string escaped the same way, and with a `$` before `{` escaped too, so that it holds no
  placeholder. A `Literal` is its number, or `true` or `false`. A `Setting` is `setting 'name'`, and a
  `FunctionCall` is `provider.function(...)`, a text argument a raw literal.
- The name of a header, a claim, a part or a state entry is a name when it is a name of the language, the function
  words too, and else a string escaped as plain text is.
- A query with inputs is a pipeline, the innermost input first, and a binding of a variable to its own name is
  `with { a }`. A `Literal` query is its number, or `true` or `false`, and a `Next` with an `add` is its query, then
  `+ n` or `- n`.
- A store whose key is a template that is a name, but `true` and `false`, is `store name`; any other key is a string,
  a number, `true`, `false`, a setting or a call, and a template `true` is the string `"true"`. An empty state is no
  `with`.
- A multipart body is its `part` lines; one `Accept` is one `accept` line, and a range of one code is the code
  alone; a duration is written in the largest of `h`, `m`, `s` and `ms` that gives it in a whole number.

What the text cannot say is a `Diagnostic` with a code of `PrintCodes`, and then there is no text: the printer never
gives a text that reads back as another model, and never throws for anything in a model. A diagnostic has the address
of the record that holds the field, as the [source map](#the-source-map) names it (none for a field of the
specification), and the field, the record's component; it has no origin and no range, since there
is no text. A message never shows the text of a template, a setting, a call or a query: it names the field. A name or
an id is shown, at most 40 characters of it, with a control character written as its code (`U+0009`).

| Code | What the model holds |
|---|---|
| `print.not-a-name` | An id or a name that the text writes as a name (of a function, a parameter, a variable, a login, a paging value, a binding, an argument, a query language) that is not a name of the language; a `Reference` to a word that starts a statement, which a name alone in a query cannot be; a query language named `body`, `json-items` or `xml-items`, which are terms of a query; a name of a header, a claim, a part or a state entry with a control character, which a name written as a string cannot hold. |
| `print.line-break` | A line break (`\n`) in a text written as a raw literal: the text of a query, the name of a setting, or a text argument of a call, also of a call in a template. A raw literal has no escape for it; a string holds one as `\n`. |
| `print.not-writable` | A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other than a line break; and a call as the URL of a request of a login, where the text reads a method word and a name as a function: write that URL as a string, `"${provider.function(...)}"`. |
| `print.inexact-duration` | A duration with a part of a millisecond, which no unit gives in a whole number. |
| `print.out-of-range` | A duration in milliseconds, its only exact unit, past the largest `long`. |
| `print.empty-multipart` | A multipart body without a part: the text writes a multipart body as its `part` lines. |
| `print.no-function` | A specification without a function. |
| `print.unknown-start` | A start that is not a function of the specification. |
| `print.duplicate-auth` | Two logins with the same id. |
| `print.duplicate-next` | Two `next` values of one login with the same name. |
| `print.too-deep` | `Items` and `Each` steps nested deeper than 64. |
| `print.not-in-uses` | A feature the model uses that its `uses` does not name (`api`, `auth` for a login, a query language of a query, a provider of a call), or the core named in its `uses`. |

The printer takes time linear in the size of the model: it walks the inputs of a query in a loop, and its recursion
is no deeper than the items and each blocks of the model nest.

### Checks on the model

`ModelChecks.check(model)` (`io.descoped.dc.api.plan`, data-collector-api) checks whether the records of a model fit
together, as far as the structure of the model decides it: it fills in no value and compiles no query. It gives a
list of `Diagnostic`s with the codes of `ModelCheckCodes` (`check.*`, listed with what they mean in
[api 1](language/api.md#checks-on-the-model)), ordered by address, the findings about the whole specification first;
an empty list when the records fit together. The check of a specification in core runs it first (see
[Architecture](architecture.md#the-check-of-a-specification)). The 15 example documents give no diagnostic.

The address of a finding is in the model's terms, as the source map reads it: the function's id, then the index path
of the step through the `steps` of the function and of the `items` and `each` steps it is in. A finding that depends
on the call path has the address from the start function, through each call on the path (`list#1/document#0`). The
field is the model record's component at fault, or none for the whole step: `check.no-start-function` has no address
and the field `start`; `check.unknown-function` the field `target`; `check.unknown-auth` the request and the field
`login`; `auth.cycle` the first login of the ring; `auth.reserved-claim` the claim (`:claims[name]`); `check.next-name` the feed's `next` and the
field `name`; `check.misplaced-stream-items` the step's field that holds the query; `check.header-name` and
`check.header-case` the field `headers` (`source.headers` for the source); `check.missing-argument` the field
`arguments`; `check.unknown-argument` the argument (`:arguments[name]`). A login is checked at its own address
(`auth moveit`, then `:requests[0]` and its fields). The checks of the source's limits (`limits.*`, also in
`ModelCheckCodes`, made by `LimitChecks`) have no address and the field `source.limits` or `source.limitsFor[i]`,
which the server places at the block through `SourceMap.limits()` and `limitsFor(i)`.

A diagnostic of a value or a query (`function.unknown`, `query.*`, `variable.*`) has the address of the part of the
model that holds it, which the source map finds: the server places it at the text itself. A value of a record is its
record's address with the component as the field (a request's `url`, a body's `value`, a store's `key`, a language
query's `text`, a feed start's `value`); a value in a list or a map has an address of its own and no field (a
header's value `:headers[name][i]`, a state entry `:state[name]`); the lines of an `oauth` login are at the login
(`clientId`, `scope`, `resources[i]`, `claims[name]`). The topic, the source's URL and
headers and a parameter's default have no address; the field is `topic`, `source.url`, `source.headers[name]` or
`parameters[name]`, and the server places them through the source map. A finding of the variable check in a login
has the login's address (`auth api:requests[0]`).

### The documents of the language

Each feature of the language has a document for people and one for tools in [`docs/language`](language/README.md),
and both are written from the tables, never by hand. `FeatureDocument.json(feature)` (data-collector-dsl, with
nothing but the JDK) writes a feature as its JSON document, `<name>-<version>.json`, in the form of
`docs/language/feature.schema.json`; `FeatureTables.section(name, feature)` writes the tables of its Markdown
document, which stand between `<!-- generated NAME -->` and `<!-- end generated NAME -->`. `LanguageFeatures`
(data-collector-core) gives the features dc has: the core and `api`, and a feature for each query language and each
provider of functions it loaded. The server gives them at `GET /language` ([REST API](rest-api.md#language)).

`LanguageDocumentsTest` (data-collector-core, whose tests see every feature dc has, CSS included) fails when a
document in `docs/language` and the tables differ, when a JSON document does not have the form of the schema, when a
file is left of a feature dc does not have, and when a table names a code, a block or a kind of slot no feature
defines. `-Dgolden.update=true` writes the documents; a missing file is written and fails the test once. The schema
is checked with `JsonSchemaCheck` (data-collector-testutils), a small checker of the JSON Schema 2020-12 keywords the
schema uses, which refuses a schema with any other keyword. `FunctionsDocumentTest` in the enhetsregisteret sample
does the same for the sample provider of functions, `sign-1.json`. A change to the words of a feature changes its
documents in the same pull request, and is a change of its version ([the specs](language/README.md)).

## The HTTP client

The client is `http`, dc's own fetcher: every request without a `fetch with` line goes through it, and its answer is
recorded in the manifest as `http-info` ([Fetchers](#fetchers) for the others).

### Abstractions

Core (`io.descoped.dc.core.http`) defines the client the engine uses. It is core's own, not a part of the plug-in
API: a plug-in that fetches is a fetcher ([Fetchers](#fetchers)).

| Type | Role |
|---|---|
| `Client` | `send`, `sendAsync` (each with an optional `BodyHandler`), `version()`, `close()`. `Client.newClient()` and `Client.newClientBuilder()` create the implementation. A `Worker` makes its own client and closes it when the run ends; `close()` aborts requests still in flight, so it never waits for a server. |
| `Client.Builder` | `version`, `priority`, `authenticator`, `sslContext`, `sslParameters`, `x509TrustManager`, `executor`, `connectTimeout`, `proxy`. The client follows no redirect. |
| `Request`, `Request.Builder` | URL, method (`GET`, `PUT`, `POST`, `DELETE`), headers, body (`byte[]` or `Flow.Publisher<ByteBuffer>`), `expectContinue`, `timeout`. `Request.newRequestBuilder()` creates the implementation. |
| `Response`, `Response.Builder` | URL, headers, status code, body as `byte[]`, the `BodyHandler` that received the body, the previous response. |
| `BodyHandler<T>` | A `Flow.Subscriber<List<ByteBuffer>>` that consumes the body and returns a result from `body()`. |
| `Headers` | Request and response headers. |

### Implementation

The static factories create these builders:

- `HttpClientDelegate.ClientBuilder` builds an `HttpClientDelegate` around a `java.net.http.HttpClient`. The default
  version is HTTP/2. The `x509TrustManager` it is given is not used; the trust manager comes with the `SSLContext`.
- `HttpRequestDelegate.RequestBuilder` builds an `HttpRequestDelegate` around an `HttpRequest`.
- `HttpResponseDelegate.ResponseBuilder` wraps an `HttpResponse`.

Without a `BodyHandler` the body is read into a `byte[]`. With one, the client uses
`HttpResponse.BodyHandlers.fromSubscriber(bodyHandler)`, and the result is in `response.bodyHandler()`. The engine
does this for a `get` whose items are split with `json-items` or `xml-items`: `TempFileBodyHandler` writes the body to
a temporary file.

Multipart bodies (the `part` lines of a request) are built with Methanol's `MultipartBodyPublisher`.

### Client certificates

A specification uses client certificates (business SSL) through a named bundle. The worker loads bundles into a
`CertificateFactory`, which builds a `CertificateContext` (an `SSLContext`, a trust manager and a key pair) per bundle.

Bundles come from one of two sources.

From a directory, with `WorkerBuilder.buildCertificateFactory(Path)`: the worker walks the directory for files named
`secret.properties`. Each such file defines one bundle, named after its directory. It is read with the secrets-client
provider `safe-configuration` (`key=value` lines, values as written, no escapes), and holds these keys:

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

From a secret store, with `WorkerBuilder.useBusinessSSLResourceSupplier(Supplier)`: the supplier returns a
`io.descoped.dc.core.certificate.BusinessSSLResource` (bundle name, type `pem` or `p12`, certificate, private key,
archive, passphrase, and optional trust anchors, `trustCertificates()`). dc's implementation is
`io.descoped.dc.core.certificate.SecretManagerSSLResource`, made from the configuration as a map, which the server's
`BusinessSSLResourceComponent` gives the workers when `data.collector.sslBundle.secrets.provider` is set; it reads the
`data.collector.sslBundle.*` keys and gives the provider the `data.collector.sslBundle.secrets.*` keys as
`secrets.*`. Each value it returns is a copy that the certificate factory wipes once the bundle's
`SSLContext` is built. See [Administration](administration.md#from-a-secrets-provider).

A specification selects a bundle in two places:

- For the TLS connection: `certificate "<bundle>"` in the text of a specification. The worker builds its `Client`
  with that bundle's `SSLContext`.
  `buildCertificateFactory(Path, String)` names the bundle from code instead. Without a bundle name, the client uses the
  JDK's default `SSLContext`.
- For the JWT bearer grant of an `oauth` login: its `client certificate` line. The engine signs the grant with the
  bundle's private key (RS256) and puts the bundle's certificates in the `x5c` header
  ([OAuth logins](language/auth.md#oauth-logins)).

The bundle's `SSLContext` uses TLSv1.2. Its trust manager is the JDK's PKIX trust manager over `cacerts`, and over the
bundle's trust anchors too when it has some (`TrustManagers`): a server's chain is verified up to a trust anchor, and is
never trusted by comparing it with the bundle's own certificate.

## Writing a content store connector

A connector is a module that provides `io.descoped.dc.api.content.ContentStoreInitializer`: a plug-in, which needs
the plug-in API and its own libraries only ([The SDK](sdk.md)).

### The SPI

`ContentStoreInitializer` has:

- `String name()`: the name the provider is chosen by, what `content.stream.connector` selects. Two providers with
  the same name are an error.
- `Set<String> configurationKeys()`: the keys the provider requires. `ContentStoreInitializer.open` fails with an
  `IllegalArgumentException` when one is missing. Optional keys are not listed. The default is an empty set.
- `ContentStore initialize(Map<String, String> configuration)`: creates the store. The map is unmodifiable and holds
  the whole configuration given to the worker or the server.

The class needs a public no-argument constructor. dc makes every installed provider to read its name, also when it
chooses another, so the constructor and `name()` are cheap and do no I/O; the work belongs in `initialize`. A provider
whose constructor or `name()` fails stops the choice of any store (fail closed), with a `ServiceConfigurationError`
that names its class.

```java
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;

import java.util.Map;
import java.util.Set;

public class MyContentStoreInitializer implements ContentStoreInitializer {

    @Override
    public String name() {
        return "my-store";
    }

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

The engine calls a `ContentStore` from many threads at once; everything that writes goes through its one writer of the
stream (`StreamWriter`). What it calls and when:

| Method | Called by | Expected behaviour |
|---|---|---|
| `bufferPaginationEntryDocument(topic, position, contentKey, content, fetchInfo, state)` | `store` directly in `items` | Keep the entry content for the position until it is published. |
| `bufferDocument(topic, position, contentKey, content, fetchInfo)` | `store` in a function called from an item, or in an `each`; a crawl, for each entry's record (`fetchInfo` null) and its document | Keep the response body for the position until it is published. A null `fetchInfo` is a record dc writes itself: resource type `record`, no URL, kind or HTTP info. |
| `contentKeys(topic, position)` | the contract suite (`ContentStoreContract`); the engine does not call it | The content keys buffered for the position. |
| `lock(topic)`, `unlock(topic)` | the writer, around each release | Serialize publishing per topic. |
| `publish(topic, positions...)` | the writer, with the positions released together, in source order | Write each position's buffers as one message, then drop the buffers. |
| `addPaginationDocument(topic, position, contentKey, content, fetchInfo)` | a feed, when a page is complete; the position is the page mark; a crawl, for each commit record (`fetchInfo` null), under its crawl mark | Write the page. The `rawdata` connector writes it to `<topic>-pages` at once. |
| `read(topic, position, each)` | a crawl: when it resumes, for `<topic>-pages`; a recrawl, for the earlier crawl's two topics | Close the topic's producer, read the topic from its first message to the position, and give each message's position and a function of its content under a key (decrypted; the manifest under `manifest.json`), or null. One read of a topic at a time. A store that keeps no content fails: no message comes. |
| `discard(topic, positions...)` | the writer, for positions an earlier run committed | Drop the positions' buffers without writing them. |
| `discard(topic)` | the worker, when a run ends | Drop every buffer of the topic that is not published. |
| `lastPosition(topic)` | the worker, when a run starts, for the topic and `<topic>-pages` (`CommittedPositions`) | The last published position, or null. |
| `limits()` | a caller that wants to know them, and the contract suite | The limits the store was built with: the longest position and the most one write carries. The store's producers check each write against the same limits. |
| `contentStream()` | the server (integrity check, recovery, raw data dump) | Producers and consumers per topic. |
| `monitor()` | the worker's health monitor | A `HealthContentStreamMonitor`. |
| `closeTopic(topic)` | the worker, at the end of a run unless kept open, for the topic and `<topic>-pages` | Release the topic's resources. |
| `isClosed()`, `close()` | the worker, the server's `ContentStoreComponent` | |

`FetchInfo` (`io.descoped.dc.api.fetch`) carries what the fetch of the content gave, for its metadata: the fetcher's
name, the URL, the URL it ended at, the status when it has one, the request and response headers, the content type,
the duration and what the fetcher reports. `MetadataContent` describes one content item: correlation ids, topic,
position, content key, resource type (`PAGE`, `ENTRY`, `DOCUMENT` or `RECORD`), content type and length, URL, request duration
and state, and either, for `http`, the status code and the request and response headers (`http-info`), or, for
another fetcher, its name, the final URL, its status when it has one and its details (`fetch-info`). The `rawdata` connector stores these in each message's
`manifest.json`. `ContentStateKey` is a (topic, position) key for buffers.

`BufferingContentStore` (data-collector-api) is what every content store does the same way: buffering, the checks,
the counts, publishing and closing. A connector extends it and gives it a `ContentStream`; its producers check each
write against the limits with `ContentStoreLimits.calls` and `requirePublishable` before they store it.
`DiscardingContentStore` (module `data-collector-connector-content-stream-discarding`) is the smallest connector,
`RawdataClientContentStore` the complete one. A new connector's tests extend `ContentStoreContract`
(data-collector-testutils, `io.descoped.dc.test.contract`): the test class says how its store is made and whether it
keeps the content, and then has to pass what every content store passes.

### Registration

Register the initializer both ways, as the existing connectors do:

```java
module com.example.dc.store {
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
`io.descoped.dc.api` declares `uses io.descoped.dc.api.content.ContentStoreInitializer`, so on the module path the
connector module is resolved without being required.

Then select it with `content.stream.connector=my-store`, or create it yourself with
`ContentStoreInitializer.open("my-store", configuration)`.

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
order they are found. Because they are created by reflection from `io.descoped.dc.application` (`InjectionParameters`), the class and
its constructor must be public, and its package exported; `data-collector-server` exports the packages that hold its
components, services and controllers.

`InjectionParameters` uses the first public constructor whose parameter types are all registered:

| Kind | Can take |
|---|---|
| `Component` | `DynamicConfiguration`, components created before it |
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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.descoped.dc.server.task.WorkerService;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Set;

public class StatusController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final WorkerService workerService;

    public StatusController(WorkerService workerService) {
        this.workerService = workerService;
    }

    @Override
    public String contextPath() {
        return "/status";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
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
            exchange.getResponseSender().send(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(workerService.list()));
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
        // fail closed: the server must not start without the key. The key is a secret, so the configuration only
        // names it: read it with the secrets client, keep its digest, close it (as BearerTokenAuthenticator does)
        keyDigest = digestOfSecret(configuration.find("http.authentication.api-key.secret").orElseThrow(
                () -> new IllegalStateException("http.authentication.api-key.secret is not set")));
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
credentials it reads. What proves a caller is a secret, never a value of the configuration, which workers and plug-ins
are given. The test server of data-collector-testutils uses the provider `test`: a bearer token for dc's endpoints that
the test server makes up and gives in `test.server.token` (a test needs no secrets provider for it), with the mock
source under `/api` open, and `TestClient` sends the token.

### Health and metrics resources

Health resources are found by scanning, not by registration. `HealthResourceFactory` scans the packages under
`io.descoped.dc` with ClassGraph for implementations of `io.descoped.dc.api.health.HealthResource`, and creates each
with its no-argument constructor. A metric needs no resource: a class registers it with the Prometheus registry, as
`MetricsApplicationResource` does for `dc_application_since` and `dc_application_uptime`. A health resource must be annotated with `@HealthRenderPriority`; one annotated with
`@HealthResourceExclude` is not created at start: its owner makes it and adds it with
`HealthResourceFactory.addHealthResource(UUID, HealthResource)`, as `WorkerService` does for each worker. Classes
outside `io.descoped.dc` packages are not found.
