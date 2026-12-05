# CLAUDE.md

Guidance for Claude Code in this repository.

## What this is

Data Collector: a specification driven HTTP crawler. A specification is a tree of nodes (get, post, paginate, sequence,
parallel, queries with jq, XPath and regex, publish) that pages through an API and publishes each entry as a
position on a content stream, which the rawdata connector writes to rawdata-client topics. The server runs
specifications as tasks over HTTP. One Maven reactor, group `io.descoped.dc`, owned by Descoped.

| Module | JPMS module | Role |
|---|---|---|
| `data-collector-project` (root) | n/a | parent and aggregator |
| `data-collector-bom` | n/a | BOM of the published modules |
| `data-collector-api` | `io.descoped.dc.api` | the nodes the engine runs and their Java builders (`node`, `node.builder`, `Builders`), which tests and a worker embedded in Java use, the model of a specification as an author writes it (`model`: records in sealed families, standing on the JDK alone, with `SpecificationDump`; data-collector-dsl-model reads a text into it, core lowers it to the nodes), the plan (`plan`: a specification compiled into addressed steps, diagnostics, and the checks of whether the records of a model fit together, `ModelChecks` with `check.*` codes), and the service interfaces for HTTP, content stores (`ContentStoreInitializer`), expression functions and health |
| `data-collector-dsl` | `io.descoped.dc.dsl` | the text language of specifications (`docs/specification-language.md`), standing alone: it depends on nothing but the JDK and knows nothing of dc's model or engine. A hand-written lexer and recursive descent parser (`SpecificationParser`), the syntax tree that keeps comments and blank lines (`syntax`), the mistakes as `SyntaxDiagnostic` (`syntax.*` codes), and the formatter (`SpecificationFormatter`), which prints a text in one fixed layout, and `Tokens`, which writes a text as a name, a string, an expression or a raw literal that the lexer reads back; data-collector-dsl-model uses it |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | the text of a specification read into the model, and a model printed as text: `SpecificationReader.read(file, text)` parses it with data-collector-dsl, turns the syntax tree into the records of `io.descoped.dc.api.model` (the start function is the first function), reports what the model cannot hold as `Diagnostic`s (`model.*` codes in `ModelCodes`; the parser's `syntax.*` pass through) with their places in the file, and gives a `SourceMap` from the model's functions, steps and fields (by `StepAddress`) to the text; `SpecificationPrinter.print(model)` builds the syntax tree and formats it, the text reading back to the same model (start function first), or reports what the text cannot say (`print.*` codes in `PrintCodes`); the server reads the body of `PUT /tasks` and `POST /specifications/validate` with the reader, and gives each diagnostic its place through the `SourceMap` |
| `data-collector-core` | `io.descoped.dc.core` | the engine: `Worker`, the node handlers, the compile of a specification into what a run needs, with its diagnostics (`compile`: `CompiledPlan` of a plan for today's engine, and `CompiledModel` of the model for the engine that runs the model: `ModelChecks`, the limits of dc with `lower.*` codes in `LimitCodes`, and the texts and queries; a worker for that engine is built with no lowering, node or plan, which `ModelPathBoundaryTest` holds), the lowering of the model of a specification to the nodes the engine runs, with its diagnostics (`lower`: `Lowering`, which runs `ModelChecks` first, `lower.*` codes in `LoweringCodes`; not exported: `SpecificationCheck.of(model)` and `WorkerBuilder.specification(model)` are the public entries for a model), the engine that runs the model directly (`engine`, not exported: `ModelEngine`, which `Worker` runs for a worker built from a model when the development switch `dc.engine` is `model`; structured concurrency on virtual threads, one writer of the stream; it tells what happens through `EngineEvents`, which the worker's `EngineObserverEvents` passes to the engine observers, and calls a `Processor` through its method on plain values, `process(Processor.Input)`; it names nothing of today's nodes, contexts or handlers, which `EngineBoundaryTest` holds; every difference from today's engine that a caller can see is in `docs/new-engine.md`), the document parsers and file bodies both engines use (`document`), the expression language (JEXL in its sandbox, `el`), the `java.net.http` client, client certificates (BusinessSSL), Maskinporten JWT, metrics |
| `data-collector-connector-content-stream-discarding` | `io.descoped.dc.content.discarding` | content store provider `discarding`: behaves as `rawdata` does and drops the content |
| `data-collector-connector-content-stream-rawdata` | `io.descoped.dc.content.rawdata` | content store provider `rawdata`: content to rawdata-client topics, optionally encrypted |
| `data-collector-server-base` | `io.descoped.dc.application` | the Undertow application: service discovery, routing, CORS, health, Prometheus metrics |
| `data-collector-server` | `io.descoped.dc.server` | the server: tasks (`PUT /tasks`, a specification as text of the specification language), integrity check (LMDB) and recovery of topics |
| `data-collector-testutils` | n/a (class path) | JUnit harness: embedded test server with mock data, recorded, simulated and scripted sources, test client, configuration profiles |
| `data-collector-samples` | n/a | example specifications run as tests; not published |

`docs/` holds the documentation (Markdown; diagrams in Mermaid) and `examples/` the compose setups, configuration
profiles and real-world specifications; neither is a Maven module. The example specifications are text,
`examples/specs/*.dc`, with the server's `worker.config/page-test.dc`; the tests of data-collector-dsl,
data-collector-dsl-model and data-collector-core read every one (finding the repository root by `examples/specs`),
lower it and run the golden runs from it, so a change that breaks an example fails the build.
`CHANGELOG.md` (Keep a Changelog) records every user-visible change: a pull request that changes behaviour,
configuration, the image or the API adds its entry under the unreleased version. Documentation that a change makes
wrong is updated in the same pull request.

Until 2026-11 every module was a repository of its own; their histories were imported here with `git filter-repo`
(old tags prefixed with the repository name, e.g. `data-collector-api/2.0.4`). 3.0.0 is the first version built from
this repository: the migration of 2.x to the 3.x libraries, current dependencies and JDK 27, with the behaviour of
2.x. Its last commit on master is the tag `base-4.0.0`; it is not released. Master is 4.0.0, the modernisation: a
specification becomes a value that is checked before it runs, a text language replaces the JSON form, one component
owns the stream, and fetchers, query languages and runners are plugged in. The plan and its order of work are in the
owner's notes; the work goes PR by PR.

## Invariants (never violate)

- **JDK 27 baseline** (`maven.compiler.release` 27; owner's decision, 2026-11-26): dc is built for, tested on and runs
  on JDK 27 only (`ci.yml`, the image). JDK 17 and JDK 28 are out of scope. Its preview features are on everywhere
  (`--enable-preview`: javac, Javadoc, every Surefire `argLine` after `@{argLine}` as `${preview.argLine}`, the
  server's `java.args` and `check.args`, `build-and-run.sh`, `sonar.java.enablePreview`), for the structured
  concurrency of the engine that runs the model. They are used only for `StructuredTaskScope` and its types, each use
  with `@SuppressWarnings("preview")`, and only in `io.descoped.dc.core.engine.TaskGroup`, which names the API by
  its full name (an import of a preview API cannot carry the suppression).
- **4.0.0 keeps what dc can do, not how it is said** (owner's decision, 2026-12-03: dc has no users, the
  modernisation is a full refurbish and breaks compatibility on purpose). Held: the stream's guarantees (one message
  per position, in the source's order, each position once, also after a resume; nothing after a refused publish; a
  page in `<topic>-pages` only when it is complete) and the feature set, which the golden runs prove: what every
  specification in `examples/specs` and `page-test.dc` collects, it still collects (the `*GoldenRunTest` classes of
  data-collector-core and their files in `src/test/resources/golden`; each run starts from the example's text, read
  into the model and lowered; the dumps of the lowered nodes are golden files in data-collector-core's
  `src/test/resources/lowering`). Not held: Java names, the names and the form of a specification, configuration
  keys, endpoints, health and metric names, the layout of the stream. They change
  where that makes dc simpler, never for its own sake. A pull request that moves a golden file or a pin shows the
  difference and says why. Dropping a capability needs the owner's decision first.
- **No compatibility code.** No backward-compatibility shims, deprecated aliases, data-migration code or migration
  guides, for 2.x, for 3.0.0 or for an earlier state of 4.0.0. What a change replaces is removed in the same pull
  request.
- **dc's own rules where a library has others.** Configuration is read through
  `io.descoped.dc.application.server.Configurations` (every class path match, environment variables and system
  properties add keys, values are literal), the content key is derived as encryption-util 2.0.1 did, and the
  `discarding` connector is the default of a `Worker` built without a connector setting (tests and samples); the server
  image ships `rawdata` only.
- **One reactor, one version.** Every module inherits the root POM and is released with it; modules depend on each
  other with `${project.version}`, never on released 2.x versions. Dependency versions are properties in the root POM,
  not `dependencyManagement`, so the BOM manages the data collector modules only.
- **The Descoped libraries move together.** service-provider-api, dynamic-configuration, secrets-client,
  encryption-util and rawdata-client are on 3.x; a later major moves all of them in one pull request (rawdata-client 3
  needs service-provider-api 3 under the JPMS module name 2 used). Renovate groups their majors. Their providers
  (rawdata `filesystem`, `gcs`, `s3`, `postgres`; secrets `safe-configuration`, `dynamic-configuration`,
  `google-secret-manager`) are `runtime` dependencies, never `requires`d: the API modules declare `uses`.
- **Content stores behave the same.** Every content store provider's tests extend `ContentStoreContract`
  (data-collector-testutils) and pass. A difference a caller can see is either in the by-design table of
  `docs/architecture.md` (*Content store connectors*) or a defect; a provider gets no limit or feature of its own.
  What stores do the same way is in `BufferingContentStore` (data-collector-api), which both connectors extend. The
  limits and the topic name rule are dc's (`ContentStoreLimits`, `ContentTopics`) and equal rawdata-client's.
- **Ids are UUIDv7** (`io.descoped.dc.api.ids.TimeOrderedIds`), as rawdata-client 3 gives messages. They are ordered
  with `TimeOrderedIds.ORDER` (unsigned), never `UUID.compareTo`.
- **JPMS.** Every module except testutils is a named module. A module whose exported API exposes another module's types
  `requires transitive` it. No `requires` a module does not use, except one that only puts a module in the module
  graph, with the reason beside it. Services loaded with `ServiceLoader` are registered with `provides` in
  `module-info.java` and in `META-INF/services`. The application's `Controller`, `Component` and `Service` classes
  take constructor arguments, which `provides` does not allow: they are listed in `META-INF/services` only, and
  `UndertowApplication` reads those files.
- **Lint.** `-Xlint:all -Werror` and Javadoc doclint `all` with warnings failing are the rule, with standing
  exceptions: `-classfile` (dependencies' class files that reference annotation classes they do not ship) and
  `-this-escape`, because some classes that stay open for subclassing call overridable methods from their constructors
  (the operation and paginate builders, `BufferingContentStore`, a few server and test classes; the nodes are sealed
  records and do not). No annotation processors run (`-proc:none`). A module lists in `lint.exclusions` in its POM,
  with the reason, what it cannot change: `requires-automatic` / `requires-transitive-automatic` for a dependency
  without a `module-info` (dropped when an upgrade gives it one) and `opens` for a package of resources only. Anything
  else a module still breaks is listed in `lint.exclusions` / `doclint.exclusions` until its revision empties it, and
  nothing is added.
- **Undertow 2.4.x** stays the HTTP server (owner's decision, 2026-11-18).
- **Security.** Specification expressions are evaluated only in a sandbox with an explicit allow-list; classes named in
  a specification are never loaded by name; every server endpoint requires authentication, and CORS and JMX are off by
  default; TLS chains are verified, never trusted by comparing certificates; topic names and positions are validated and
  never spliced into file paths, SQL or object names; encryption fails closed when a key or secret is missing; secrets,
  `Authorization` headers and configuration values never reach logs, exception messages or health output. (Known
  violations in the 2.x code are being fixed PR by PR; new code must not add any.)
- **Always the latest stable version** of every library, plugin, action, base image and engine (PostgreSQL 18), except
  where a rule above or in `renovate.json` holds one back. Pre-releases only on request. Old and outdated code and
  configuration is removed, not carried along.
- **Never to Maven Central.** Nothing in this repository publishes to Maven Central, by CI or by hand, and the POM
  has no profile for it (owner's decision, 2026-11-23). Releases only with the owner's go-ahead.
- **A release is the server image on Docker Hub** (`descoped/data-collector`), and no jar is released (owner's
  decision, 2026-11-23): dc is an application. `release.yml`, started by hand by the owner in the environment
  `release`, checks the version, the dated `CHANGELOG.md` section, that no dependency is a SNAPSHOT and that CI passed,
  then pushes the three variants (regular, distroless, debug; amd64 and arm64; SBOM, provenance, cosign) and makes the
  tag and the GitHub release. The image follows LDS's scheme: one `Dockerfile`, a `jlink` runtime of Temurin 27 on
  distroless Debian 13, every base pinned by digest, `java` as the container's process, no remote access on in any
  variant (`JAVA_TOOL_OPTIONS` turns it on). CI builds and starts the three images on every build.
- **SNAPSHOTs go to Descoped's AWS CodeArtifact repository** only (read publicly at `https://maven.descoped.io/`),
  from CI's job `snapshot`: on a push to `master`, and on a run by hand on a branch under `X.Y.Z-<branch>-SNAPSHOT`.
  The job names the target on its command line (`-DaltSnapshotDeploymentRepository`, which applies to SNAPSHOTs
  only). **The POM has no `<distributionManagement>`**, in no profile: that is what makes a release version fail to
  deploy instead of reaching maven.descoped.io. Never add one. The AWS account and the publishing endpoint never go
  into the repository: CI takes the role from the organization secret `CODEARTIFACT_SNAPSHOTS_ROLE_ARN` and looks the
  endpoint up. The POM reads maven.descoped.io under the id `descoped-snapshots-public`, never `descoped-snapshots`,
  so the publishing token is not sent there.
- **SonarCloud**: one project, `descoped_data-collector-project`, for the whole reactor.

## Testing

- Tests are JUnit 6, compiled into their module (patch mode); test compilation relaxes only `-Xlint:exports` and
  `missing-explicit-ctor`, because test classes are not API, and in data-collector-core `-Xlint:preview`, because
  javac warns, past any annotation, where a test names `TaskGroup`, whose class file uses a preview API.
- Most tests run against embedded servers from data-collector-testutils on localhost. The samples that need closed
  sources (Maskinporten, business certificates, SKE, Altinn, Toll, MoveIt) are disabled.
- An engine test is written against the text of a specification and what a caller can see (the stream and its pages,
  the requests the source got, how the run ended), never against today's nodes, builders or engine classes:
  `EngineCase` (data-collector-core's tests) runs a text against the scripted source of data-collector-testutils
  (`Simulator.scripted()`), and its one method `worker` builds every worker from the model, so every case runs on
  the engine the development switch picks: `-Ddc.engine=model` runs the tests on the engine that runs the model,
  the default (`nodes`) on today's. A test of a behaviour in which the engines differ on purpose asserts each
  engine's own outcome with `EngineCase.onTheModelEngine()`, never a weaker assertion that both pass, and the
  difference is in the table of `docs/new-engine.md`; a difference that is not there is a defect of the new engine.
  CI runs every test of every module on the new engine too, in a job of its own (`model-engine` in `ci.yml`). A
  shape the text cannot say keeps its node-built pin in `OldEngineOnlyPinsTest`, which goes with today's engine.
- Every test file is one of two kinds, which `TestsThatStayTest` (data-collector-core) holds: a file that stays names
  nothing of today's engine (a node, a builder, `Builders`, the node-built `Specification`, an execution context, the
  plan of nodes, a handler, the lowering, `Executor`, `FixedThreadPool`, `WorkerTasks`, `SpecificationRun`,
  `NodeEngineRun`, `ModelDump`, `NodeWalker`) and passes on both engines; a file that goes with today's engine is on
  the test's list, under its reason. A test of something that stays takes its input from the text of a specification
  (`EngineCase`, or `TextModels` for a model) or calls the thing with plain values, as the engine that runs the model
  calls it. A test reads a worker's services through `Worker.services()`, never `Worker.context()`. The processors of
  the tests are in `TestProcessors` (core) and `TestProviders` (testutils), on the test's second list: they implement
  `process(ExecutionContext)` beside `process(Processor.Input)` until today's engine goes, and name nothing else of
  it. Nothing is added to either list.
- The comparison of the engines: `EngineComparisonTest` (data-collector-core, goes with today's engine) runs 400
  made-up specifications (seed 1, about half with a fault, each resumed after its fault) on both engines in one JVM
  and requires what a caller sees to be the same, by the rules and the evidence in its comment; `GeneratedCasesTest`
  (stays) runs the same cases on the engine the switch picks and asserts the guarantees of the stream
  (`StreamGuarantees`). A case that differs is made smaller and printed with its seed and number:
  `-Dcomparison.seed=… -Dcomparison.case=…` runs it again, `-Dcomparison.cases=…` runs more. A difference is a
  defect of the new engine or a row of `docs/new-engine.md`; the comparison is never weakened to hide one. CI runs
  both classes on one processor too, in the job `model-engine`.
- An engine test holds on a machine with one processor and on one with many. It never asserts an order the engine
  does not fix (two requests that two threads send at the same time: assert them sorted, or as a set and a count), and
  a test whose outcome depends on how many threads are free sets `data.collector.worker.threads` itself, because the
  pool's default is the processors plus two. Before a new engine test is pushed it is also run with few processors:
  `JDK_JAVA_OPTIONS="-XX:ActiveProcessorCount=1" ./mvnw …`, then 2 and 4 (`-DargLine` does not reach the test JVM).
- A test that calls a real public API (brreg) is tagged `@Tag("live")`: the default build leaves it out, `-P live`
  runs only those, and `live.yml` runs them weekly. Never let a pull request depend on an outside service.
- When a change switches on tests that never ran, run the suite about ten times before pushing
  (`for n in $(seq 1 10); do ./mvnw -B -q verify || break; done`), and disable a test only with its reason in
  `@Disabled("…")`: what it needs, or the root cause.
- A module that gives Surefire an `argLine` starts it with `@{argLine}`, or its tests report no coverage.

## Maven Wrapper

- `./mvnw` pins Maven (`.mvn/wrapper/maven-wrapper.properties`, type `only-script`, so no jar in the repository) and
  checks the download against `distributionSha256Sum`. CI runs `./mvnw`. When Maven is bumped, by Renovate or by hand,
  set `distributionSha256Sum` to the SHA-256 of the new `apache-maven-<version>-bin.zip`, after checking that zip
  against the `.sha512` Maven publishes next to it. A stale checksum fails the build, it never skips the check.

## Commands

```sh
./mvnw verify                    # compile with -Xlint:all -Werror, tests
./mvnw verify javadoc:javadoc    # plus Javadoc with doclint, warnings fail the build
./mvnw verify -P coverage        # JaCoCo report per module in <module>/target/site/jacoco
./mvnw verify -P live            # only the live tests, against real public APIs
```
