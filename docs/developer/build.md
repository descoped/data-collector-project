---
title: "The build"
description: >-
  How dc is built and tested: the Maven reactor, the build's own rules, the test tiers, CI and Renovate.
order: 10
---

# The build

This page tells how dc is built and tested: the Maven reactor, the rules the build enforces, the test tiers, and the
workflows of CI. It is for whoever changes a POM, a module descriptor, a workflow or the setup of a test. What each
module holds is in [the architecture](architecture.md#the-modules), and how a release is made is in
[Releasing](../releasing.md).

## What the build is for

The build makes every module of dc from one repository, with one version, on one JDK. It compiles each module as a
named module with every compiler warning as an error. It runs the tests against sources simulated on localhost. It
puts together the jars the server image is made of.

A build publishes nothing. CI publishes the SNAPSHOTs ([SNAPSHOTs](#snapshots)), `release.yml` publishes a release
(the jars on <https://maven.descoped.io/releases/> and the images on Docker Hub), and `pages.yml` publishes the
documentation site.

## What is needed

The build needs these tools:

| Tool | Needed for |
|---|---|
| JDK 27 | Everything. The enforcer plugin fails the build on an older JDK. |
| Docker | The server image, and the services a few tests need ([Tests that need a service](#tests-that-need-a-service)). |
| Node and pnpm | The documentation site in `site/` and the VS Code extension in `editors/vscode`. Maven builds neither. |
| `just` | Optional: the recipes of the root's `justfile` run the commands below for you. |

Maven comes with the wrapper, `./mvnw`. No test calls an outside service except the tests tagged `live`
([Live tests](#live-tests)), which the default build leaves out.

## Where things are

The build is read from these files. The folders of the modules are in
[the architecture](architecture.md#the-folders-of-the-repository).

| File | What it holds |
|---|---|
| `pom.xml` (root) | The modules, the JDK, every dependency's version, the plugins, the profiles and the counts of the test tiers. |
| `data-collector-bom/pom.xml` | The BOM: the SDK's modules and safe-buffers, nothing else. |
| `<module>/pom.xml` | The module's dependencies, its `lint.exclusions`, and its tests' `argLine` where it needs one. |
| `module-info.java` | Each module's descriptor, in `src/main/java`; the test kit's is in `src/main/module`, a collector's in `src/test/java`. |
| `.mvn/wrapper/` | Which Maven the wrapper uses, and the checksum of its download. |
| `.mvn/maven.config` | The options of every build: `-T 1C`, the modules in parallel. |
| `justfile` | Recipes for a developer's machine (`just --list` shows them). |
| `.gitattributes` | LF line ends for every text file but `*.cmd`, so every checkout builds the same sources jar. |
| `.github/workflows/` | `ci.yml`, `codeql.yml`, `live.yml`, `claude.yml`, `release.yml` and `pages.yml`. |
| `.github/renovate.json` | What Renovate moves, merges by itself and groups. |

## The reactor

The root POM is the parent of every module and lists them in the order of their dependencies: the BOM, the API, the
DSL, the DSL model, the test kit's base, the simulators, the server base, testutils, the plug-ins but `sharepoint`,
`odata` and `openapi`, core, the test kit, those three plug-ins, the server, the collectors, the integration tests
and the coverage. The integration tests come after every module of dc, so they have each one on their class path, and
`SdkBoundaryTest` runs there.

Every module is published, as SNAPSHOTs and in releases, except the simulators, the collectors, the integration tests and the
coverage, which set `maven.deploy.skip`. The collectors have their own parent, `collectors/pom.xml`. It gives them
their group, `io.descoped.dc.collectors`, and nothing else: each collector declares its own dependencies.

Two folders of `examples` are built as someone outside this repository builds against dc, and are not modules of the
reactor: the plug-in template (`examples/plugin-template`, [Writing a plug-in](plugins.md)) and the embedding example
(`examples/embedding`, [Embedding dc](embedding.md)). Each has a POM of its own with no parent, the BOM and
`dc.version`. A job of CI builds each against the reactor's build.

### One reactor, one version

Every module takes its version from the root POM. A module depends on another dc module with `${project.version}`,
never on a released version, and `versions:set` sets the version of every module at once. The root POM stops Maven
from adding a module's `artifactId` to the inherited `url` and `scm`, because the modules are folders of one
repository.

### Dependency versions are properties

The version of every library is a property in the root POM (`jackson.version`, `undertow.version`, and so on). Each
module writes `<version>${jackson.version}</version>` where it uses the library. The root POM has no
`dependencyManagement`, because the BOM inherits the root POM and would then manage every library too.

The Descoped libraries move together: service-provider-api, dynamic-configuration, secrets-client and rawdata-client
on 3.x, encryption-util on 4.x, and safe-buffers on 0.x. `safe-buffers.version` pins the guarded memory that
secrets-client and encryption-util share, so both get one version. A major of one of them moves all of them in one
pull request.

The versions of the plugins are in `pluginManagement`. A few plugins have theirs where they are used: antrun,
release and enforcer in `<build><plugins>`, JaCoCo in the profile `coverage` and the Sonar scanner in `sonar`.

### The BOM

`data-collector-bom` manages the seven artifacts of the SDK at `${project.version}` (the API, the DSL, the DSL
model, core, the content store `rawdata`, the test kit and its base) and safe-buffers at `${safe-buffers.version}`.
Adding a module to the SDK is the owner's decision. How a plug-in or an application uses the BOM is in
[the SDK](sdk.md#depending-on-the-sdk).

### Where the build reads from

Release versions of dependencies come from Maven Central. SNAPSHOTs come from <https://maven.descoped.io/>, read
without credentials under the id `descoped-snapshots-public`. That id differs from `descoped-snapshots`, the server CI
publishes to, so Maven never sends the publishing token when it reads.

## The Maven wrapper

`./mvnw` is a script alone (`distributionType=only-script`), with no jar in the repository. On first use it downloads
the Maven that `.mvn/wrapper/maven-wrapper.properties` names, compares the download with `distributionSha256Sum`, and
stops when they differ. A stale checksum fails the build and never skips the check.

The checksum is the SHA-256 of the zip that `distributionUrl` names:

```console
$ base=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven
$ curl -sS -f -L -O $base/3.10.2/apache-maven-3.10.2-bin.zip
$ shasum -a 256 apache-maven-3.10.2-bin.zip
7d69999d218e025cf1c14691ba748a09706e47999bd505009403cef9d757c2df  apache-maven-3.10.2-bin.zip
```

When Maven is raised, by Renovate or by hand, set `distributionSha256Sum` to the new zip's SHA-256, after comparing
the zip with the `.sha512` file Maven publishes next to it. Renovate does not change the checksum: its pull request
gets the label `maven-wrapper` and a note that says so. The enforcer asks for Maven from 3.9.0 and below 4
(`[3.9.0,4.0.0-alpha)`), and a rule of Renovate holds the wrapper at 3.

## What a build does

A build runs the modules in parallel, one thread for each core (`-T 1C` from `.mvn/maven.config`), so a module starts
as soon as the modules it needs are built. `-T 1` on the command line builds one module at a time, when a log must
be read in order.

For each module, in reactor order:

1. `enforcer:enforce` checks the JDK (27 or newer) and Maven.
2. The main code is compiled, as a named module, with the rules of [Compiling](#compiling).
3. The test code is compiled into the module (patch mode), or as a module of its own where the tests have a
   `module-info.java`.
4. Surefire runs the tests ([How the tests run](#how-the-tests-run)).
5. The jar is made. Every entry has the time in `project.build.outputTimestamp`, so a commit always builds the same
   bytes.
6. In `data-collector-server`, the phase `package` also copies every runtime library to `target/dependency`, which
   the `Dockerfile` copies with the server's jar ([the image's build](server.md#the-images-build)).

These are the commands of the build:

```sh
./mvnw verify                              # compile, test: the fast tier
./mvnw verify -P full                      # the full tier
./mvnw verify javadoc:javadoc              # also the Javadoc, as CI
./mvnw verify javadoc:javadoc -P coverage  # also JaCoCo
./mvnw verify -P live                      # only the live tests
./mvnw package -DskipTests                 # the jars, for the image
./mvnw verify -pl data-collector-core -am  # one module and what it needs
./mvnw test -pl data-collector-core -am -Dtest=RetryWhileTest \
    -Dsurefire.failIfNoSpecifiedTests=false
```

With `-pl <module> -am` and `-Dtest`, the modules the named one needs have no test of that name.
`-Dsurefire.failIfNoSpecifiedTests=false` keeps them from failing for it. `just test <module> -Dtest=<name>` does the
same.

## The rules of the build

The rules a change keeps, for the code and the build alike, are listed in
[the architecture](architecture.md#the-rules-a-change-keeps). This section tells where the build enforces them.

### JDK 27

dc is built for, tested on and runs on JDK 27 only. `java.version` in the root POM is 27. It gives
`maven.compiler.release` and the version the enforcer asks for. The number is written in these places, and they
change together:

| Where | What |
|---|---|
| root `pom.xml` | `java.version`, for the compiler and the enforcer. |
| the workflows | `actions/setup-java` with `java-version: '27'` (Temurin), and the job name `Build (JDK 27)`, which `release.yml` asks for. |
| `Dockerfile` | The stage `runtime`, `FROM eclipse-temurin:27...`, whose `jlink` makes the image's runtime. |
| `renovate.json` | `java-jdk` switched off in the workflows; `eclipse-temurin` held to 27. |
| `.claude/CLAUDE.md` | The baseline, as an invariant. |

### Preview features and native access

JDK 27's preview features are on everywhere, for the structured concurrency of the engine. The root POM gives
`--enable-preview` to javac (`<enablePreview>`), to Javadoc, and to every test JVM through `preview.argLine`. The
profile `sonar` sets `sonar.java.enablePreview`. The code uses preview APIs only in
`io.descoped.dc.core.engine.TaskGroup`. The tests of core compile with `-Xlint:-preview`, because javac warns where a
test names `TaskGroup`, and no annotation suppresses that warning.

The secrets client keeps secrets in guarded native memory, and needs native access. The root POM's
`native-access.argLine` is `--enable-native-access=io.descoped.safe`. A module whose tests make no secrets client sets
it empty: the API, the DSL, the DSL model, the plug-ins `discarding`, `css` and `browser`, testutils, testkit-base
and the simulators. The integration tests, which run on the class path, set it to `ALL-UNNAMED`.

The flags a JVM that runs dc needs, for an application or the server, are in
[Embedding dc](embedding.md#the-module-and-the-flags-of-the-jvm).

### The argLine of the tests

The root POM's Surefire `argLine` is `@{argLine} ${preview.argLine} ${native-access.argLine} ${tmpdir.argLine}`.

- `@{argLine}` is where the profile `coverage` puts the JaCoCo agent. A module that leaves it out reports no
  coverage.
- `tmpdir.argLine` is `-Djava.io.tmpdir=${project.build.directory}/tmp`, so builds that run at once never see each
  other's files. It is a JVM option because the JDK reads the property once, at its start. `TestTmpDirTest` holds it,
  and a test that starts a JVM passes it on.
- A module that gives Surefire an `argLine` of its own starts it the same way, then adds what its tests need, such as
  `-Xmx1500m` in core, testutils, the server and the integration tests.

### Compiling

The compiler gives javac `-Xlint:all,-classfile,-this-escape${lint.exclusions}` and `-Werror`, so every warning fails
the build. `-classfile` is off because dependencies' class files name annotation classes those dependencies do not
ship. `-this-escape` is off because some classes that stay open for subclassing call overridable methods from their
constructors. No annotation processor runs (`<proc>none</proc>`).

A module lists in `lint.exclusions` what it cannot change, each with its reason in a comment. Two kinds qualify:
`requires-automatic` (and `requires-transitive-automatic`) for a dependency without a `module-info`, and `opens` for
a package of resources only. Nothing else is added.

| Module | `lint.exclusions` | Why |
|---|---|---|
| core | `,-requires-automatic` | jackson-jq and the Prometheus client are automatic modules. |
| testkit-base | `,-requires-automatic` | Stale: no module it requires is automatic. |
| server-base | `,-requires-automatic,-requires-transitive-automatic` | Undertow and the Prometheus client. |
| server | `,-requires-automatic,-requires-transitive-automatic` | Tika, Undertow and lmdbjava. |

The tests compile with `-Xlint:-exports,-missing-explicit-ctor` added, because test classes are not API.

### Javadoc

The Javadoc plugin runs with doclint `all${doclint.exclusions}` and `failOnWarnings`. No module sets
`doclint.exclusions`. The Javadoc runs only when `javadoc:javadoc` is named, as CI's job `Javadoc` and `just verify`
do, so a plain `./mvnw verify` does not check it.

### JPMS

Every module with main code but testutils is a named module. The build checks the rules of the modules in four
places:

- the compiler, which reads each descriptor;
- `PluginApiTest` (the API), what the plug-in API may expose;
- `EmbeddingApiTest` (core), `TestKitApiTest` and `TestKitBaseApiTest`, the embedding API and the test kit;
- `SdkBoundaryTest` (the integration tests), the boundary between the SDK and the plug-ins and collectors, with each
  plug-in's and collector's own `PluginBoundary` test.

A plug-in's or collector's POM sets `plugin-boundary.phase` to `generate-test-resources`. The root POM's dependency
`tree` and `effective-pom` executions then write the two files `PluginBoundary` reads before the tests run.

### Configuration keys

`ConfigurationKeysTest` (the server) reads the main sources of every module the image ships and finds each
configuration key the code reads. Every key of dc is under `data.collector.`, in lower case words joined by `-`, with
no unit of time in its name. The form is in [Configuration](../user/configuration.md#the-form-of-a-key).

## The profiles

The root POM has five profiles. None is active by default, and nothing in the POM uploads anywhere: there is no
`<distributionManagement>`.

| Profile | What it does |
|---|---|
| `coverage` | JaCoCo: a report per module, and one for the reactor in `data-collector-coverage` (`report-aggregate`). |
| `sonar` | SonarCloud's project `descoped_data-collector-project`, one for the whole reactor, and its scanner. |
| `full` | The full tier of the tests ([Test tiers](#test-tiers)). |
| `live` | The tests tagged `live` and only those, with longer timeouts ([Live tests](#live-tests)). |
| `outside-builds` | In `release:prepare` only: sets `dc.version` of the two outside builds ([Releasing](../releasing.md)). |

A module added to the reactor is added to the dependencies of `data-collector-coverage` too: `provided` when
SonarCloud analyses its main code, `test` when only its tests count. The test harness (testutils, the test kit and
the simulators) is analysed as tests.

## How the tests run

The tests are JUnit 6, run by Surefire. How a test of a case is written, with its sources and golden files, is in
[the test kit](testkit.md).

### Test tiers

The tests run in one of three tiers, so a round trip while a change is made is short, and the long runs still run
often.

| Tier | Where | What |
|---|---|---|
| fast | `./mvnw verify`; CI on a pull request | Every test but those tagged `load` or `live`, the made-up suites at about a tenth of their cases. |
| full | `-P full`; CI on master, nightly, and with the label `full-tests` | Every test but `live`: full counts, the tests tagged `load`, the engine's cases on one processor. |
| live | `-P live`; `live.yml` weekly | Only the tests tagged `live`. |

Each made-up suite's count is a property of the root POM, given to every test JVM. `-P full` changes it, and `-D` on
the command line wins:

| Suite | Property | Fast | Full |
|---|---|---|---|
| `GeneratedCasesTest` (core) | `engine.cases` | 40 | 400 |
| `GeneratedCasesTest` (core) | `engine.crawls` | 20 | 200 |
| `GeneratedCasesTest` (core) | `engine.listings` | 20 | 200 |
| `SpendingCasesTest` (core) | `limits.spendings` | 30 | 300 |
| `GeneratedWalksTest` (integration tests) | `connector.walks` | 20 | 200 |
| `GeneratedGrammarTest` (dsl-model) | `grammar.cases` | 20 | 200 |
| `GeneratedDraftsTest` (dsl-model) | `draft.cases` | 20 | 200 |
| `SharePointWalksTest` (`connector-sharepoint`) | `sharepoint.walks` | 10 | 100 |

The full counts are the tests' own defaults, so a test run from an IDE is full. Case n is made from the seed and n
alone, so it is the same case in either tier: a case that fails in a full run runs again alone with its
`-D...case=n`. What a suite checks of its whole set, that its cases cover every shape and fault, holds only at the
full count.

A test tagged `@Tag("load")` repeats or stresses what other tests already prove. No test has the tag yet. The tag
filter is Surefire's `excludedGroups`, from `surefire.excludedGroups`: `live,load` by default, `live` in `-P full`,
and empty in `-P live`, which sets `surefire.groups` to `live`.

### Patch mode and test modules

In a named module the tests are compiled into the module and run on the module path, patched into it. testutils and
the integration tests are not modules, and their tests run on the class path.

The tests of a plug-in that need only what the plug-in gives dc are a module of their own instead, as a collector's
tests are: `css`, `discarding`, `sharepoint`, `odata`, `openapi` and the template. Their
`src/test/java/module-info.java` requires the test kit, and the tests reach the plug-in through its `provides`, as dc
does. A class of dc's engine is not readable there, so a test that imports one does not compile. The other plug-ins
(`rawdata`, `browser`, `postgres`) test package-private code and stay in patch mode.

Every test has a timeout of 5 minutes (`test.timeout`) and a thread dump when it runs out. A test JVM that hangs
outside a test ends after 900 seconds (`test.fork.timeout`). A test that needs longer says so with `@Timeout`.

A test that needs something it does not have is disabled with its reason in `@Disabled("...")`. When a change
switches on tests that never ran, run the suite about ten times before you push:

```sh
for n in $(seq 1 10); do ./mvnw -B -q verify || break; done
```

### The embedded test servers

`data-collector-testutils` starts dc's Undertow application as a test server (`TestServer`), for core's and the
server's tests. A test class takes it with `@ExtendWith(TestServerExtension.class)`. The classes of a JVM share one
server; a test that needs another configuration makes one itself. The test servers keep their LMDB under the module's
`target/test-server`. The first test server of a JVM removes the store of host state there, so no block of an earlier
build holds.

### Engine tests are written as text

An engine test is written against the text of a specification and what a caller can see: the stream and its pages,
the requests the source got, and how the run ended. It never names a class of the engine. `EngineCase` (core's tests)
is the test kit's `SpecificationCase` with what only dc's own tests ask of the engine. Core compiles the kit's
sources into its own test classes, since the kit depends on core.

Every `EngineCase` shares the JVM's host limiters and clears them when it starts. When it closes, it asserts that
every run gave back every place it took. A test of an odd behaviour the engine keeps on purpose carries
`@Tag("odd")` ([the list](architecture.md#the-odd-behaviours-the-engine-keeps)).

### The golden runs

The golden runs hold the feature set, and run in every tier. How a golden file is made and compared is in
[the test kit](testkit.md#golden-files). Core's golden runs start from its made-up specifications in
`data-collector-core/src/test/specs` and the server's `page-test.dc`:

| Test | Specification |
|---|---|
| `HtmlListGoldenRunTest` | `html-list-spec.dc`, the query language `css` |
| `ExtractJobGoldenRunTest` | `extract-job-spec.dc`, a journey by requests, stopped after its hand-over |
| `ChangedRecordsGoldenRunTest` | `changed-records-spec.dc`, three runs that each carry a time |
| `SiteCrawlGoldenRunTest` | `site-crawl-spec.dc`, a crawl |
| `PageTestGoldenRunTest` | the server's `page-test.dc` |

Each collector has golden runs of its own ([Writing a collector](collectors.md#golden-runs)).
`-Dgolden.update=true` rewrites every golden file a run compares. A pull request that moves a golden file shows the
difference and says why.

The tests of the DSL and the DSL model read every made-up specification too (`DocumentsTest`), and core checks each
with no diagnostic (`SpecificationCheckTest`). Each finds the repository's root by
`.mvn/wrapper/maven-wrapper.properties`. So a change that breaks an example fails the build.

### The made-up cases

`GeneratedCasesTest` (core) runs made-up specifications, crawls and specifications of more than one listing, each
held to the guarantees of the stream or to an oracle that works the run out on one thread. A case that breaks a
guarantee is made smaller (`CaseShrinker`) and printed with its seed and number. These properties run other cases:

```sh
# one case again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dengine.seed=1 -Dengine.case=137
# one crawl again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dengine.seed=1 -Dengine.crawl=42
# another seed, and more cases and crawls
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dengine.seed=7 \
    -Dengine.cases=2000 -Dengine.crawls=1000
```

The test is never weakened to hide a broken case. What each suite makes is in [the engine](engine.md#tests).

### Few processors

An engine test holds on a machine with one processor and on one with many. It never asserts an order the engine does
not fix: two requests sent at the same time are asserted sorted, or as a set and a count. A test whose outcome
depends on how many items run at once sets `data.collector.worker.threads` itself. Before a new engine test is pushed,
run it with 1, 2 and 4 processors:

```sh
JDK_JAVA_OPTIONS="-XX:ActiveProcessorCount=1" \
    ./mvnw test -pl data-collector-core -am -Dtest=MyNewTest \
    -Dsurefire.failIfNoSpecifiedTests=false
```

`JDK_JAVA_OPTIONS` reaches every JVM the `java` launcher starts, the test JVMs among them (`-DargLine` does not). CI's
full tier runs `GeneratedCasesTest` a second time this way, on one processor.

Long work, and work that waits, never runs on the JVM's common pool, which has one thread on a machine with one or two
processors. A `CompletableFuture.supplyAsync` or `runAsync` in main code names its executor (`OwnThread`).

### Tests that need a service

Three tests need a service that the build does not start. Each skips when its environment variable is not set, so a
build without the services passes. CI starts all three in the test job `browser and PostgreSQL`.

| Test | Service | Variables |
|---|---|---|
| `PostgresHostStateStoreContractTest` | PostgreSQL 18 | `DC_LIMITS_POSTGRES_HOST`, `_PORT`, `_USER`, `_DATABASE`, `_PASSWORD` |
| `LightpandaTest` | Lightpanda's DevTools endpoint | `DC_BROWSER_ENDPOINT`, `DC_BROWSER_SITE_HOST`, `DC_BROWSER_SITE_BIND` |
| `ChromiumTest` | Chromium behind a Squid egress proxy | `DC_CHROMIUM_ENDPOINT`, `DC_CHROMIUM_EGRESS`, and the two `DC_BROWSER_SITE_*` |

To run them on a workstation, start the services as the steps `PostgreSQL`, `Lightpanda` and `Chromium` of `ci.yml`
do, and give the same variables. A PostgreSQL 18 on localhost is enough for the first:

```sh
docker run -d --name dc-postgres -e POSTGRES_USER=dc -e POSTGRES_DB=dc \
    -e POSTGRES_PASSWORD=dc -p 127.0.0.1:5432:5432 postgres:18
DC_LIMITS_POSTGRES_HOST=localhost DC_LIMITS_POSTGRES_USER=dc \
    DC_LIMITS_POSTGRES_DATABASE=dc DC_LIMITS_POSTGRES_PASSWORD=dc \
    ./mvnw verify -pl plugins/limits-postgres -am
```

### Live tests

A test tagged `@Tag("live")` calls a real public API. Only the collectors have live tests: today one collector,
against a public register, whose [page](../../collectors/brreg/README.md) lists them. The default build leaves
them out, so an outage at the source never fails a pull request. `-P live` runs only them, and
`-Dsurefire.excludedGroups=` runs every test.

To run one live test, keep `-P live`, or the tag filter leaves it out and the build passes without running it:

```sh
./mvnw verify -P live -pl collectors/<name> -am -Dtest=<LiveTest> \
    -Dsurefire.failIfNoSpecifiedTests=false
```

### The soak run of the host limiter

`HostLimiterSoakTest` is a live test that runs the host limiter against a real host, with the low caps its text
declares, for a bounded time: `-Dsoak.duration`, an ISO-8601 duration, `PT20M` by default and at most `PT30M`. It
asserts only what a real host cannot make flaky: no block, the limit never above the caps, and every request the run
sent ended. It never asserts a latency. Every decision of the limiter is written to `target/limits-soak/<host>.jsonl`,
with numbers and the host only, which `live.yml` keeps for 30 days.

The collector that holds it, and its command, are on [that collector's page](../../collectors/brreg/README.md).
How the limiter decides is in [the engine](engine.md#the-host-limiter).

## CI

dc has six workflows. `ci.yml` builds and tests; the others scan, run the live tests, review, release and publish the
site.

### ci.yml

`.github/workflows/ci.yml` splits the build into jobs that run at once, so a round trip takes about as long as the
longest of them. It runs on:

- a push to `master`;
- a pull request to `master`: when it is opened, reopened, pushed to, or labelled;
- every night at 02:17 UTC, on `master`;
- a start by hand, on any branch, with the input `tier` (`fast` by default).

The tests run in the full tier on a push to `master`, the nightly run, a pull request with the label `full-tests`, and
a start by hand with `tier` `full`. To run the full tier on a pull request, put the label on it
(`gh pr edit <number> --add-label full-tests`). Another label starts a run that runs no job, since GitHub has no
filter on a label's name.

A change of Markdown alone, `LICENSE`, `.claude/`, `renovate.json`, `.gitignore`, `site/` or another workflow starts
no run. A newer push to the same pull request ends the run in progress. Runs on a branch queue instead, so a
publication of SNAPSHOTs is never stopped halfway. It does not run on a tag: `release:prepare` built and tested the
release.

The jobs, in the order they start:

| Job | What it does |
|---|---|
| `Compile` | Builds the reactor once, with `-P coverage`, and hands it on as the artifact `build`. Saves the Maven cache. |
| `VS Code extension` | Builds and tests `editors/vscode` with Node alone, and keeps the `.vsix` for 7 days. |
| `Test (...)` | Seven jobs at once, each a share of the modules; the last takes every module the others do not name. |
| `Made-up cases on one processor` | Full tier only: `GeneratedCasesTest` again, with `-XX:ActiveProcessorCount=1`. |
| `Javadoc` | `./mvnw javadoc:javadoc` of every module. |
| `Plug-in template` | Builds `examples/plugin-template` on the artifacts `Compile` installed. |
| `Embedding` | Builds `examples/embedding` in the same way. |
| `Images` | Builds the three images, checks each, and starts the stack. |
| `SonarCloud` | After the tests, on a pull request and on `master`: the analysis with their coverage. |
| `Build (JDK 27)` | Passes when every job above passed or was left out on purpose; `release.yml` asks for it. |
| `Publish SNAPSHOTs` | After `Build (JDK 27)` ([SNAPSHOTs](#snapshots)). |

Each job after `Compile` restores the build with `.github/actions/restore-build` (JDK 27, the Maven cache and the
artifact) and compiles nothing again. Every job that runs tests keeps its `target/surefire-reports/` for 7 days when
it fails.

The two outside builds use `--no-snapshot-updates` and `-Ddc.version=<the reactor's version>`, so they build on the
branch's artifacts, never on a newer SNAPSHOT. On a machine of your own, install the artifacts into a folder you throw
away first:

```sh
./mvnw -Dmaven.repo.local=/tmp/dc-m2 --no-snapshot-updates install \
    -pl data-collector-bom,data-collector-testkit -am -DskipTests
```

Then build the template with `-f examples/plugin-template/pom.xml` and the same two options. For the embedding
example, add `data-collector-core,data-collector-dsl-model,plugins/content-store-rawdata` to `-pl`.

On a pull request, SonarCloud waits for its quality gate and fails the build when the gate fails, so its findings are
fixed in the same pull request. On `master` it records only. The gate, `dc without coverage`, is a setting of
SonarCloud: on new code, reliability, security and maintainability rated A, duplication at most 3 %, and every
hotspot reviewed.

The job `Images` checks, for each of the three images, that:

- it has OpenSSL 3 (`libssl.so.3`), which the Google and AWS secret stores need;
- nothing under `/opt/dc` belongs to another user than root or can be written by others;
- its check command passes a few specifications (among them a collector's and the SharePoint example) and refuses
  `check/unknown-feature.dc` with `spec.unknown-feature`;
- its draft command drafts with the readers `odata` and `openapi`;
- it starts with the content encrypted, answers `/health/ready`, and runs a task whose stored files hold the run's
  word nowhere.

For the regular image it also loads a test plug-in from `/opt/dc/plugins`
(`data-collector-server/src/test/resources/image-plugin`). Then it starts the stack with the setups `postgres` and
`encrypted`, as `just up postgres encrypted` does, and removes it. The actions of every workflow are pinned by commit,
and Renovate moves them.

### codeql.yml

`.github/workflows/codeql.yml` is GitHub's code scanning, in three jobs: `java-kotlin`, `actions` (the workflows) and
`python` (the repository's Python scripts). It runs on a push and a pull request to `master`, weekly, and by hand. The Java is
built by hand (`./mvnw ... test-compile` on JDK 27), because the default setup reads every `module-info.java` at once
and scans only one of each. GitHub's default setup must stay off, or GitHub refuses the upload.

### live.yml

`.github/workflows/live.yml` runs the live tests weekly, on Monday at 05:17 UTC, and by hand, within 180 minutes:

```sh
./mvnw --batch-mode --no-transfer-progress verify -P live \
    -Dsurefire.redirectTestOutputToFile=true
```

Each test's output goes to a file, because a live run's log is large. On a failure the reports are kept for 7 days.
After every run the soak run's records, `target/limits-soak/`, are kept for 30 days. It publishes nothing.

### claude.yml

`.github/workflows/claude.yml` has two jobs, both with the secret `CLAUDE_CODE_OAUTH_TOKEN`:

- `review` reads a pull request when it is opened or reopened, and posts one review against `.claude/CLAUDE.md`. Its
  token cannot write to the repository, and it runs no test. Reopening a pull request has it reviewed again.
- `respond` answers an `@claude` mention from the owner, a member or a collaborator. It may build with `./mvnw` and
  push a fix.

Not finished: the instructions of `respond` name a script `src/it/consumer/run.sh` to run after the build, "once it
exists". There is no such script.

## Renovate

`.github/renovate.json` runs once a week, in the night to Monday (Oslo time). It batches what it finds: every minor,
patch and digest update in one pull request, `all non-major dependencies`, and every major in another,
`all major dependencies`. A vulnerability alert comes at once, labelled `security`, and is never merged by itself.

| Rule | What it does |
|---|---|
| `maven`, `github-actions` | Minor, patch and digest from 1.0 merge by themselves when CI passes. |
| `maven`, major | Waits for review. |
| `maven`, 0.x | Never merged by itself: a 0.x minor may break. |
| `io.descoped.*` majors | One pull request, `Descoped libraries (major)`. |
| `java-jdk` | Switched off in the workflows: the JDK is raised by hand. |
| `eclipse-temurin` | Only versions of 27. |
| `postgres` | Only versions of 18. |
| `typescript` | Below 7.1, for the documentation site. |
| `maven-wrapper` | Maven 3 only, with the label `maven-wrapper` and a note to set the checksum. |
| npm packages | Wait a day after their release, except krantho's. |
| Lightpanda, Chromium | Custom managers move their images, pinned by digest, in the workflows and `docs/*.md`. |

Four versions are held on purpose: JDK 27, PostgreSQL 18, Maven 3 and TypeScript below 7.1. The owner says when one
is raised.

## SNAPSHOTs

The job `snapshot` of `ci.yml` publishes the SNAPSHOTs of the modules, each jar with its sources jar, to Descoped's
repository in AWS CodeArtifact, read publicly at <https://maven.descoped.io/>. They are for a plug-in or an
application built against the SDK ([the SDK](sdk.md#depending-on-the-sdk)). Only CI publishes.

It runs when `Build (JDK 27)` has passed, and only:

- on a push to `master`, with the version of the POMs (`X.Y.Z-SNAPSHOT`);
- on a start by hand (`gh workflow run ci.yml --ref <branch>`): on `master` as a push does, and on another branch
  with the version `X.Y.Z-<branch>-SNAPSHOT`, so it never replaces master's.

It never runs on a pull request or a tag, and two runs on one branch never overlap. When the version is not a
SNAPSHOT, the job stops before it takes any credentials.

Otherwise it takes short-lived AWS credentials by OpenID Connect, for the role the organisation secret
`CODEARTIFACT_SNAPSHOTS_ROLE_ARN` names. It looks up the publishing endpoint, masks it in the log, binds the server
`descoped-snapshots` to that origin alone, and deploys:

```sh
./mvnw --batch-mode --no-transfer-progress \
    -Dmaven.repository.credentialScope=strict \
    -DaltSnapshotDeploymentRepository="descoped-snapshots::$url" \
    -DdeployAtEnd=true -DskipTests -DskipITs source:jar-no-fork deploy
```

The account and the endpoint are never written in the repository. `-DaltSnapshotDeploymentRepository` applies to
SNAPSHOTs only, and **the POM has no `<distributionManagement>`**, so this job cannot deploy a release version. Never
add one: a release deploys only from `release.yml`, with a target for release versions only.

## How a release is made

A release, `X.Y.Z`, is made only on the owner's word, from `master`, by `release.yml`. It deploys the modules that
are published to Descoped's CodeArtifact repository `maven-releases` (read at <https://maven.descoped.io/releases/>,
never Maven Central), pushes the server's images to Docker Hub, and makes a release on GitHub. Its deploy is the one
of [SNAPSHOTs](#snapshots), with the role of the organisation secret `CODEARTIFACT_RELEASES_ROLE_ARN` and
`-DaltReleaseDeploymentRepository`, a target for release versions only. [Releasing](../releasing.md) has the steps.

## The documentation site

The documents of `docs/` are also the web site at <https://dc.descoped.io>, built from `site/` with krantho by
`.github/workflows/pages.yml`; [`site/README.md`](../../site/README.md) tells how it is built and run.

## The VS Code extension

`editors/vscode` is the VS Code extension that colours specifications, built and tested by CI's job
`VS Code extension` and never published; its [README](../../editors/vscode/README.md) tells how it is built.
