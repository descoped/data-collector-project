---
title: "The build"
description: >-
  The reactor, the rules of the build, the test tiers, CI, Renovate, SNAPSHOTs, releases, the site and the VS Code
  extension.
order: 9
section: Inside dc
---

# The build

This document tells how Data Collector (dc) is built: the Maven reactor and its one version, the Maven wrapper, the
rules the build enforces, how the tests run and in which tier, the workflows of CI, Renovate, the SNAPSHOTs, how a
release is made, the documentation site and the VS Code extension. It is for developers and maintainers who change a
POM, a module descriptor, a workflow or the setup of a test.

## What the build is for

The build makes every module of dc from one repository, with one version, on one JDK. It compiles the modules as
named modules with every compiler warning as an error, runs the tests against sources simulated on localhost, and
puts together the jars the server image is made of. With `javadoc:javadoc` it also checks the Javadoc.

A build publishes nothing. Three workflows publish. CI publishes the SNAPSHOTs of the modules to Descoped's Maven
repository, read at <https://maven.descoped.io/> (see [SNAPSHOTs](#snapshots)). A release is published by a workflow
the owner starts by hand: the modules on Descoped's repository of releases, read at
<https://maven.descoped.io/releases/>, the images of the server on Docker Hub, and a release on GitHub (see
[How a release is made](#how-a-release-is-made)). A third workflow publishes the documentation site to GitHub Pages
(see [The documentation site](#the-documentation-site)).

## What is needed

| What | For |
|---|---|
| JDK 27 | Everything. The enforcer plugin fails the build on an older JDK. |
| Docker | The server image (see [the server](server.md)), and the services that a few tests need: PostgreSQL, Lightpanda and Chromium behind Squid (see [Tests that need a service](#tests-that-need-a-service)). The rest of the build does not need it. |
| Node and pnpm | Only the documentation site in `site/` and the VS Code extension in `editors/vscode`. Maven builds neither. |
| `just` (optional) | The recipes of the root's `justfile`, which run the commands below for you. |

Maven comes with the wrapper, `./mvnw` (see [The Maven wrapper](#the-maven-wrapper)). No test calls an outside
service, except the tests tagged `live` (see [Live tests](#live-tests)), which the default build leaves out.

## Where things are

| File | What it holds |
|---|---|
| `pom.xml` (root) | Parent and aggregator, `io.descoped.dc:data-collector-project`. The list of modules, the JDK, the version of every dependency (properties), the versions and settings of the plugins (`pluginManagement`), the profiles, the repository of SNAPSHOTs it reads, the counts of the test tiers, and the enforcer plugin. |
| `data-collector-bom/pom.xml` | The BOM. It manages the versions of the SDK's modules and of safe-buffers, and nothing else. |
| `plugins/<kind>-<name>` | The plug-ins of this repository (`content-store-discarding`, `content-store-rawdata`, `query-css`, `limits-postgres`, `fetcher-browser`, `connector-sharepoint`, `apidoc-odata`, `apidoc-openapi`), modules of the reactor like the others, artifacts `data-collector-<kind>-<name>`, each with its documents in its `docs` when it has a feature of the language. Their parent is the root POM, two folders up (`relativePath`). |
| `collectors/<name>` | The collectors, one module each of tests alone on the test kit, artifacts `data-collector-collectors-<name>` ([the collectors](collectors.md)). Their parent is `collectors/pom.xml`, which holds only their group and settings. |
| `simulators/<provider>` | The simulators of closed sources (`maskinporten`, `entra`, `helseid`, `graph`), framework of the tests on the kit's base alone, artifacts `data-collector-simulator-<provider>`. Their parent is the root POM, two folders up. |
| `<module>/pom.xml` | The dependencies of the module, its `lint.exclusions`, and the `argLine` of its tests where it needs one. |
| `<module>/src/main/java/module-info.java` | The module descriptor of every module with main code but testutils, which has none, and testkit, whose descriptor is in `src/main/module` (core compiles its `src/main/java`). A module of tests alone, such as a collector, has its descriptor in `src/test/java`. |
| `examples/plugin-template` | A plug-in built as an outsider builds one, on the published plug-in API, test kit and BOM; no module of the reactor ([CI](#ciyml), job `Plug-in template`). |
| `examples/embedding` | An application that embeds dc, built as an outsider builds one, on the published core, dsl-model, content store `rawdata`, test kit and BOM; no module of the reactor ([CI](#ciyml), job `Embedding`). |
| `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | The Maven wrapper: which Maven is used, and the checksum of its download. |
| `.mvn/maven.config` | The options of every Maven build: `-T 1C`, the modules in parallel, one thread for each core. |
| `justfile` | Recipes for a developer's machine: `just verify` (as CI: `verify javadoc:javadoc`), `just test <module>`, `just build`, `just image`, the stack, `just site`, `just vscode-install` and `just vscode-uninstall` (the language's VS Code extension). |
| `.github/workflows/ci.yml` | The build in GitHub Actions: compile once, tests in parallel jobs, Javadoc, the outside builds, the images built and started, SonarCloud, and the publication of the SNAPSHOTs. |
| `.github/actions/restore-build` | The local action every job of `ci.yml` after `Compile` starts with. |
| `.github/workflows/codeql.yml` | Code scanning of the Java, the workflows and the Python. |
| `.github/workflows/live.yml` | The live tests, weekly. |
| `.github/workflows/claude.yml` | The review of a pull request by Claude, and its answer to an `@claude` mention. |
| `.github/workflows/release.yml` | The release: the modules on maven.descoped.io/releases/, the images on Docker Hub, the release on GitHub. |
| `.github/workflows/pages.yml` | The build of the documentation site and its publication to GitHub Pages. |
| `.github/renovate.json` | What Renovate moves, what it merges by itself, and what it groups. |
| `data-collector-server/Dockerfile`, `data-collector-server/docker/` | The image of the server (see [the server](server.md)). |
| `site/` | The documentation site. |
| `editors/vscode` | The VS Code extension of the specification language (see [The VS Code extension](#the-vs-code-extension)). |
| `.gitattributes` | LF line ends for every text file but `*.cmd` (CRLF), so a checkout on any system builds the same sources jar. |

## The reactor

The root POM is the parent of every module and lists them in `<modules>` in the order of their dependencies:

| Maven module | JPMS module | The SDK's, in the BOM | Published (SNAPSHOTs and releases) |
|---|---|---|---|
| `data-collector-bom` | none (packaging `pom`) | yes, it is the BOM | yes |
| `data-collector-api` | `io.descoped.dc.api` | yes | yes |
| `data-collector-dsl` | `io.descoped.dc.dsl` | yes | yes |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | yes | yes |
| `data-collector-testkit-base` | `io.descoped.dc.testkit.base` | yes | yes |
| `simulators/<provider>` (`data-collector-simulator-<provider>`) | `io.descoped.dc.simulator.<provider>` | no | no |
| `data-collector-server-base` | `io.descoped.dc.server.base` | no | yes |
| `data-collector-testutils` | none (class path) | no | yes |
| `data-collector-content-store-discarding` | `io.descoped.dc.content.discarding` | no | yes |
| `data-collector-content-store-rawdata` | `io.descoped.dc.content.rawdata` | yes | yes |
| `data-collector-query-css` | `io.descoped.dc.query.css` | no | yes |
| `data-collector-limits-postgres` | `io.descoped.dc.limits.postgres` | no | yes |
| `data-collector-fetcher-browser` | `io.descoped.dc.fetch.browser` | no | yes |
| `data-collector-core` | `io.descoped.dc.core` | yes | yes |
| `data-collector-testkit` | `io.descoped.dc.testkit` | yes | yes |
| `data-collector-connector-sharepoint` | `io.descoped.dc.connector.sharepoint` | no | yes |
| `data-collector-apidoc-odata` | `io.descoped.dc.apidoc.odata` | no | yes |
| `data-collector-apidoc-openapi` | `io.descoped.dc.apidoc.openapi` | no | yes |
| `data-collector-server` | `io.descoped.dc.server` | no | yes |
| `collectors` | each collector's tests a module of their own, `io.descoped.dc.collectors.<name>.tests` | no | no |
| `data-collector-integration-tests` | none (class path) | no | no |
| `data-collector-coverage` | none (packaging `pom`) | no | no |

What each module holds and how they depend on each other is in [the architecture](architecture.md).

`data-collector-integration-tests` runs dc on the class path with its plug-ins and the test providers installed from
`META-INF/services` (packages `io.descoped.dc.integration.<feature>`). It, the simulators, the collectors and the
coverage are neither installed nor deployed (`maven.install.skip`, `maven.deploy.skip`); the integration tests and
the collectors have no Javadoc (`maven.javadoc.skip`). The integration tests are built after every module of dc,
the collectors among them, and have each on their class path, which is why `SdkBoundaryTest` runs there.

Two folders of `examples` are built as someone outside this repository builds against dc, and are no modules of the
reactor: the plug-in template (`examples/plugin-template`, [Plug-ins](plugins.md)) and the embedding example
(`examples/embedding`, [Embedding dc](embedding.md)). Each has a POM of its own with no parent, the BOM and
`dc.version`, and a CI job of its own builds it against the reactor's build.

`collectors` is the parent and aggregator of the collectors, one submodule each: `brreg`, `graph`, `moveit`, `sirius`,
`toll-tvinn`, `altinn3`, `freg` and `confluence`. Its POM gives them their group, `io.descoped.dc.collectors`, and
that none is installed, deployed or documented, and nothing else: no dependency, plug-in or argument of the tests,
which each collector declares for itself. What a collector holds and how to write one is in
[the collectors](collectors.md).

### One reactor, one version

Every module takes its version from the root POM, and a module depends on another dc module with
`${project.version}`, never on a released version. The modules are released together, and `versions:set` sets the
version of every module at once. The root POM switches off Maven's habit of adding the `artifactId` of a module to the
inherited `url` and `scm` (`child.project.url.inherit.append.path="false"` and the three `child.scm...` attributes),
because the modules are folders of one repository.

### Dependency versions are properties

The version of every library is a property in the root POM (`jackson.version`, `undertow.version`,
`junit.version`, ...), and each module writes `<version>${jackson.version}</version>` where it uses the library. The
root POM has no `dependencyManagement`. The BOM inherits the root POM, so anything in the root's
`dependencyManagement` would become part of the BOM, and the BOM manages dc's own modules only, and safe-buffers.

The Descoped libraries move together: service-provider-api, dynamic-configuration, secrets-client (`secrets-client-api`
and `secrets-provider`) and rawdata-client on 3.x, encryption-util on 4.x, and safe-buffers on 0.x. safe-buffers is
the guarded memory of both secrets-client and encryption-util, and `safe-buffers.version` pins it so that both get one
version. rawdata-client 3 needs service-provider-api 3, so a major of one of them moves all of them in one pull
request, and Renovate groups their majors (see [Renovate](#renovate)).

The versions of the plugins are in `pluginManagement`. A few plugins have theirs where they are used: the antrun,
release and enforcer plugins in `<build><plugins>`, antrun again in the profile `outside-builds`, JaCoCo in the
profile `coverage` and the Sonar scanner in the profile `sonar`.

### The BOM

`data-collector-bom` manages the 7 artifacts of the SDK, all at `${project.version}`: the API, the DSL, the DSL model,
core, the content store `rawdata`, the test kit and its base. Of the libraries of other projects it manages one,
safe-buffers, at `${safe-buffers.version}`: the guarded memory (`io.descoped.safe`) that secrets-client and
encryption-util share, whose released versions name an older one, so an application and a plug-in's tests get the
version dc runs with. It manages none of the other modules: the server base, testutils, the plug-ins but `rawdata`,
and the server. A module added to the SDK is the owner's decision, and goes into `<modules>` of the root POM and the
BOM in one pull request. How a plug-in or an application uses the BOM is in [the SDK](sdk.md#the-artifacts).

### Where the build reads from

Release versions of dependencies come from Maven Central. SNAPSHOTs come from
<https://maven.descoped.io/>, read without credentials under the id `descoped-snapshots-public`, which reads SNAPSHOTs
only. The id differs from `descoped-snapshots`, the id of the server CI publishes to, so Maven never sends the
publishing token to maven.descoped.io.

## The Maven wrapper

`./mvnw` is a script and nothing else (`distributionType=only-script`): no jar of the wrapper is in the repository. On
first use it downloads the Maven that `.mvn/wrapper/maven-wrapper.properties` names, now 3.10.2, compares the
download with `distributionSha256Sum`, and unpacks it under `~/.m2/wrapper/dists`. If the checksum differs, the
script stops: a stale checksum fails the build and never skips the check. CI runs `./mvnw`.

The checksum is the SHA-256 of the zip that `distributionUrl` names:

```console
$ curl -sS -f -L -o apache-maven-3.10.2-bin.zip \
    https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.10.2/apache-maven-3.10.2-bin.zip
$ shasum -a 256 apache-maven-3.10.2-bin.zip
7d69999d218e025cf1c14691ba748a09706e47999bd505009403cef9d757c2df  apache-maven-3.10.2-bin.zip
```

When Maven is raised, by Renovate or by hand, set `distributionSha256Sum` to the SHA-256 of the new
`apache-maven-<version>-bin.zip`, after comparing that zip with the `.sha512` file Maven publishes next to it
(`<zip URL>.sha512`). Renovate does not change the checksum; its pull request gets the label `maven-wrapper` and a note
that says so. The enforcer plugin asks for Maven from 3.9.0 and below 4 (`requireMavenVersion`
`[3.9.0,4.0.0-alpha)`): the pinned help and versions plugins need 3.9.0, and dc is built and tested on Maven 3 only,
so a move to Maven 4 is a change of its own. The bound `4.0.0-alpha` also refuses Maven 4's alphas, betas and release
candidates, and a rule of `renovate.json` holds the wrapper at 3.

## What a build does

A build runs the modules in parallel, one thread for each core: `.mvn/maven.config` gives every `./mvnw` the option
`-T 1C`, so a module starts as soon as the modules it needs are built. `-T 1` on the command line builds one module at
a time, when a build's log must be read in order or a fault seems to depend on two modules building at once.

For each module, in reactor order:

1. `enforcer:enforce` checks the JDK (`requireJavaVersion` `${java.version}`, 27 or newer) and Maven. For the root, the
   BOM, the collectors' aggregator and the coverage, which have packaging `pom`, this is all without `-P coverage`.
2. The resources are copied and the main code is compiled, as a named module where there is a `module-info.java`,
   with the rules of [Compiling](#compiling).
3. The test code is compiled into the module (patch mode), or as a module of its own where the tests have a
   `module-info.java`, with the same rules and two lint categories fewer.
4. Surefire runs the tests (see [How the tests run](#how-the-tests-run)).
5. The jar is made. Every entry has the time in `project.build.outputTimestamp` of the root POM, so the same commit
   builds the same bytes and the same images.
6. In `data-collector-server`, the phase `package` also copies every library the server runs with (scope `runtime`) to
   `target/dependency`. That folder and the server's jar are what the `Dockerfile` copies into the image.

What goes out is one jar for each module in its `target`, and `data-collector-server/target/dependency`. The image is
built from them with `docker build`; the [server](server.md) document says how and what is in it.

These are the commands of the build:

```sh
./mvnw verify                                  # compile, test: the fast tier
./mvnw verify -P full                          # the full tier: every made-up case, the tests tagged load
./mvnw verify javadoc:javadoc                  # also the Javadoc; what CI runs, and just verify
./mvnw verify javadoc:javadoc -P coverage      # also JaCoCo: per module, and the reactor's in data-collector-coverage
./mvnw verify -P live                          # only the live tests
./mvnw package -DskipTests                     # the jars and target/dependency, for the image
./mvnw verify -pl data-collector-core -am      # one module and what it needs
./mvnw test -pl data-collector-core -am -Dtest=RetryWhileTest -Dsurefire.failIfNoSpecifiedTests=false
```

With `-pl <module> -am` and `-Dtest`, the modules that the named one needs find no test of that name, and
`-Dsurefire.failIfNoSpecifiedTests=false` keeps them from failing for it. `just test <module> -Dtest=<name>` does the
same.

## The rules of the build

The rules come from the invariants of the project (see [the architecture](architecture.md#the-rules-a-change-keeps))
and from the comments in the POMs. Keep them when changing the build.

### JDK 27

dc is built for, tested on and runs on JDK 27 only. `java.version` in the root POM is 27 and gives
`maven.compiler.release`, so the class files are for Java 27, and the version the enforcer asks for. The number is
written in these places, and they change together:

| Where | What |
|---|---|
| root `pom.xml`, `java.version` | `maven.compiler.release` and the enforcer rule. |
| `.github/workflows/*.yml` | `actions/setup-java` with `java-version: '27'`, distribution `temurin`, in `ci.yml` (the jobs `Compile` and `Publish SNAPSHOTs`, and `.github/actions/restore-build` for every job after `Compile`), `codeql.yml`, `live.yml`, `claude.yml` (job `respond`) and `release.yml`; the job name `Build (JDK 27)`, which `release.yml` asks for by name. |
| `data-collector-server/Dockerfile` | The stage `runtime`, `FROM eclipse-temurin:27...-jdk-resolute@sha256:...` (a release of 27, such as `27.0.1.1_4`), whose `jlink` makes the runtime of the image. |
| `.github/renovate.json` | A rule that switches off `java-jdk` in the workflows, and one that allows `eclipse-temurin` versions of 27 only. |
| `.claude/CLAUDE.md` | The invariant of the baseline. |

### Preview features and native access

JDK 27's preview features are on everywhere, for the structured concurrency of the engine. The root POM gives
`--enable-preview` to javac (`<enablePreview>true</enablePreview>`), to Javadoc (`additionalOption`), and to every test
JVM through the property `preview.argLine`. The server's `docker/java.args`, `docker/check.args` and
`docker/draft.args`, and the recipe `dev` of the root's `justfile`, give it to the server's `java`, and the profile
`sonar` sets `sonar.java.enablePreview`. The code uses preview APIs only for `StructuredTaskScope` and its types, and
only in `io.descoped.dc.core.engine.TaskGroup`, each use with `@SuppressWarnings("preview")`. `TaskGroup` names the API
by its full name, because an import of a preview API cannot carry the suppression. The tests of core compile with
`-Xlint:-preview` added: javac warns where a test names `TaskGroup`, whose class file uses a preview API, and no
annotation suppresses that warning.

The secrets client keeps secret values in guarded native memory, which safe-buffers (`io.descoped.safe`) reaches
through the Foreign Function and Memory API, and the client refuses to start without native access. The property
`native-access.argLine` is `--enable-native-access=io.descoped.safe` in the root POM and comes after
`${preview.argLine}` in every Surefire `argLine`. A module whose tests make no secrets client sets it empty: the API,
the DSL, the DSL model, the discarding content store, the CSS query language, the browser fetcher, testutils,
testkit-base and the simulators. The integration tests, on the class path, where the secrets client is in the unnamed
module, set it to `--enable-native-access=ALL-UNNAMED`. Every other module keeps `io.descoped.safe`.

The root POM's Surefire `argLine` is `@{argLine} ${preview.argLine} ${native-access.argLine} ${tmpdir.argLine}`, where
`tmpdir.argLine` is `-Djava.io.tmpdir=${project.build.directory}/tmp`: the tests of a module have a temporary directory
of their own (an antrun execution makes it), so builds that run at once never see each other's files. It is an option
of the JVM, because the JDK reads the property once, when it starts; a test that starts a JVM passes it on, and
`TestTmpDirTest` (core and testutils) holds it. A module that gives Surefire an `argLine` of its own starts it the same
way. `@{argLine}` is where the profile `coverage` puts the JaCoCo agent, late, when the tests start; the root POM
defines `argLine` empty for a build without it. A module that leaves out `@{argLine}` reports no coverage. The
`argLine`s of the modules add what their tests need: `-Xmx1500m` in core, testutils, the server and the integration
tests; `--add-modules` and `--add-reads` for `java.net.http` in the server base, the test kit's base and the
simulators; and in the server and the integration tests the opens and exports that lmdbjava needs, and in the server
what the tests that build plug-in jars need.

### Compiling

The compiler plugin of the root POM gives javac `-Xlint:all,-classfile,-this-escape${lint.exclusions}` and `-Werror`:
every warning fails the build. Two categories are off for good. `-classfile` is off because the class files of
dependencies name annotation classes those dependencies do not ship (the SpotBugs annotations of log4j-core).
`-this-escape` is off because some classes that stay open for subclassing call overridable methods from their
constructors (`BufferingContentStore`, a few server and test classes).

No annotation processor runs (`<proc>none</proc>`). log4j-core ships one; javac 23 and later run none by default, and
the setting keeps it so.

A module lists in the property `lint.exclusions` of its POM what it cannot change, each with its reason in a comment.
Two categories qualify: `requires-automatic` and `requires-transitive-automatic` for a dependency without a
`module-info` (dropped when an upgrade gives it one), and `opens` for a package of resources only, which javac does
not see. Anything else a module still breaks is listed until its revision empties the list, and nothing is added.

| Module | `lint.exclusions` | Why |
|---|---|---|
| `data-collector-core` | `,-requires-automatic` | jackson-jq and the Prometheus client are automatic modules. |
| `data-collector-testkit-base` | `,-requires-automatic` | Stale: no module it requires is automatic. Its POM's comment names Undertow, which it does not require. |
| `data-collector-server-base` | `,-requires-automatic,-requires-transitive-automatic` | Undertow and the Prometheus client are automatic modules. |
| `data-collector-server` | `,-requires-automatic,-requires-transitive-automatic` | Tika, Undertow and lmdbjava are automatic modules. |
| every other module | empty | The rule of the root POM holds. |

The tests are compiled into their module (patch mode), so the module's lint of exports would reach the test classes.
The execution `default-testCompile` of the root POM adds `-Xlint:-exports,-missing-explicit-ctor`, because test
classes are not API. The module descriptors of the API and of core carry `@SuppressWarnings("module")`: their
qualified exports name dc's modules that are built after them.

### Javadoc

The Javadoc plugin runs with doclint `all${doclint.exclusions}` and `failOnWarnings` `true`, with
`--enable-preview` and the release of the compiler. Every public element has Javadoc, and a fault in it fails the
build. No module sets `doclint.exclusions` now. The Javadoc is not part of the lifecycle: it runs when
`javadoc:javadoc` is named, as CI's job `Javadoc` and `just verify` do, so a plain `./mvnw verify` does not check it.
testutils, which runs on the class path, sets `detectOfflineLinks` to `false`.

### JPMS

Every module with main code but testutils is a named module. The test kit's two modules are
`io.descoped.dc.testkit.base` and `io.descoped.dc.testkit`; the second has its `module-info.java` in `src/main/module`,
because core compiles the kit's `src/main/java` into its own tests, where javac would read a descriptor it found there.
Which module requires which, and the rules of `requires transitive`, `provides`, `uses` and `META-INF/services`, are in
[the architecture](architecture.md). The build checks them in four places: the compiler, which reads each descriptor;
`PluginApiTest` (data-collector-api), which holds what the plug-in API may expose; `EmbeddingApiTest`
(data-collector-core), `TestKitApiTest` (data-collector-testkit) and `TestKitBaseApiTest` (data-collector-testkit-base),
which hold the embedding API and the test kit; and `SdkBoundaryTest` (data-collector-integration-tests), which reads the
descriptor, classes and resources of every module from the built reactor and holds the boundary between the SDK and the
plug-ins and collectors, with each plug-in's and collector's own `PluginBoundary` test, which reads its classes,
resolved dependencies and effective POM. A plug-in's or collector's POM sets `plugin-boundary.phase` to
`generate-test-resources`, so the root POM's executions of the dependency plugin's `tree` and the help plugin's
`effective-pom` write those two files before its tests run (`none` elsewhere). `SdkBoundaryTest` also checks that
every module of the repository with a `module-info.java` is on its class path, so a new module is read too.

### Configuration keys

`ConfigurationKeysTest` (data-collector-server) reads the main sources of every module the image ships and finds each
configuration key the code reads. Every key of dc is under `data.collector.`, in lower case words joined by `-`, with
no unit of time in its name, since a duration is one ISO-8601 value. Only the keys of the libraries dc hands its
configuration to keep their own form (`rawdata.client.`, `filesystem.`, `gcs.`, `secrets.`, `safe.` and a few more).
The form is in [configuration](../user/configuration.md#the-form-of-a-key).

## The profiles

| Profile | What it does |
|---|---|
| `coverage` | JaCoCo 0.8.16: `prepare-agent` puts the agent in `argLine`, and `report` writes the report of each module in the phase `prepare-package`, in `<module>/target/site/jacoco`, except in the test harness (`data-collector-testutils`, `-testkit-base`, `-testkit` and `simulators/*`), which SonarCloud analyses as tests. `data-collector-coverage`, the reactor's last module, joins every module's classes and every module's execution data in one report (`report-aggregate`, in `data-collector-coverage/target/site/jacoco-aggregate`), so a class is covered by the tests of any module that runs it. A module added to the reactor is added to its dependencies too: provided when SonarCloud analyses its main code, test when only its tests count. |
| `sonar` | The address, the organisation (`descoped`), the project key (`descoped_data-collector-project`) of SonarCloud, and the version of the scanner. One SonarCloud project covers the whole reactor. Its coverage is the report of `data-collector-coverage` (`sonar.coverage.jacoco.aggregateXmlReportPaths`), and each module's own report, at the importer's default `target/site/jacoco/jacoco.xml`. The test harness sets `sonar.sources` to its POM and `sonar.tests` to its sources, so its code is analysed as tests. `sonar.issue.ignore.multicriteria` switches rules off for the files they do not fit, each with its reason in a comment above it. The scanner runs only when its goal is named, as CI does. |
| `full` | The full tier of the tests (see [Test tiers](#test-tiers)): the made-up suites at their full counts, and the tests tagged `load`. |
| `live` | Runs the tests tagged `live` and only those, with a test timeout of 45 minutes and a fork timeout of an hour (see [Live tests](#live-tests)). |
| `outside-builds` | Only in `release:prepare`, active when the property `outside-builds` is set: sets `dc.version` of the plug-in template and the embedding example to the reactor's version and stages both POMs with `git add` ([Releasing](../releasing.md#1-prepare-the-version-and-the-tag)). |

No profile is active by default, and nothing in the POM uploads anywhere: there is no `<distributionManagement>`.

## How the tests run

### Test tiers

The tests run in one of three tiers, so a round trip while a change is made is short, and the long runs still run
often enough to find what they find.

| Tier | Where | What |
|---|---|---|
| fast | `./mvnw verify`, and CI on a pull request and on a run by hand | Every test but those tagged `load` or `live`: every quick test, every engine test and golden run, and the made-up suites with the same seed and about a tenth of their cases. The tests that need a service run where the service is. |
| full | `./mvnw verify -P full`, and CI on a push to `master`, every night on `master`, on a pull request with the label `full-tests`, and on a run by hand with the input `tier` `full` | Every test but those tagged `live`: the made-up suites at their full counts, the tests tagged `load`, and in CI the made-up cases of the engine again on one processor. |
| live | `./mvnw verify -P live`, and `live.yml` every week | Only the tests tagged `live` (see [Live tests](#live-tests)). |

The made-up suites and their counts, fast and full; each property is a system property of every test JVM, set from
the root POM's property of the same name, which `-P full` changes and `-D` on the command line overrides:

| Suite | Module | Property | Fast | Full |
|---|---|---|---|---|
| `GeneratedCasesTest`, made-up specifications | data-collector-core | `engine.cases` | 40 | 400 |
| `GeneratedCasesTest`, made-up crawls | data-collector-core | `engine.crawls` | 20 | 200 |
| `GeneratedCasesTest`, made-up listings | data-collector-core | `engine.listings` | 20 | 200 |
| `SpendingCasesTest`, made-up budgets | data-collector-core | `limits.spendings` | 30 | 300 |
| `GeneratedWalksTest`, made-up walks of `catalog 1` | data-collector-integration-tests | `connector.walks` | 20 | 200 |
| `GeneratedGrammarTest`, made-up connectors | data-collector-dsl-model | `grammar.cases` | 20 | 200 |
| `GeneratedDraftsTest`, made-up outlines | data-collector-dsl-model | `draft.cases` | 20 | 200 |
| `SharePointWalksTest`, made-up walks of a tenant | plugins/connector-sharepoint | `sharepoint.walks` | 10 | 100 |

The full counts are the tests' own defaults, so a test run from an IDE is full. Case n is made from the seed and n
alone, so it is the same case in either tier: a case that fails in a full run runs again alone with its `-D...case=n`
(`engine.case`, `.crawl`, `.listing`, `limits.spending`, `connector.walk`, `grammar.case`, `draft.case`,
`sharepoint.walk`). What a suite checks of the whole set, that its cases cover every shape and every kind of fault,
holds only at the full count, so the fast tier leaves it out.

A test tagged `@Tag("load")` repeats or stresses what other tests already prove; the fast tier leaves it out, and
the full tier runs it. A test that alone proves a rule is not tagged. No test has the tag yet: the slow tests outside
the made-up suites each prove one rule of their own and are slow because they wait (a time-out, a forget time, a
budget's window), not because they repeat; the made-up suites are made shorter by their counts instead.
`HeapCanaryTest` and `SecretsWipedTest`, which each search a heap dump, take about a second.

The tag filter is Surefire's `excludedGroups`, from the property `surefire.excludedGroups`: `live,load` by default,
`live` in `-P full`, and empty in `-P live`, which sets `surefire.groups` to `live`.

### JUnit 6, in patch mode

The tests are JUnit 6 (`junit.version`), run by Surefire 3.6.1. In a named module the tests are compiled into the
module and run on the module path, patched into it. testutils and the integration tests are not modules, and their
tests run on the class path.

The tests of a plug-in that need nothing but what the plug-in gives dc (the query language `css`, the content store
`discarding`, the connector `sharepoint`, the OData and OpenAPI readers (`odata`, `openapi`), and the template) are a
module of their own instead, as each collector's tests are: `src/test/java/module-info.java` names a module
`<plug-in>.tests` that requires the test kit, Surefire puts every module on the module path, and the tests reach the
plug-in through its `provides`, as dc does (`PluginCheck.provider`). A class of dc's engine is then not readable, so a
test that imports one does not compile; the kit's signatures name no type of core, and its module does not read core
transitively. The host of the kit's sources is the kit's own HTTP/1.1 server, so neither Undertow nor any other HTTP
server is on that path, and the `argLine` is the root's. The other plug-ins test their package-private code (`rawdata`'s
keys, `browser`'s DevTools frames, `postgres`'s forms and schema versions) and stay in patch mode, with the root's
`argLine` too: Surefire puts the kit on the class path there and, in the file of arguments it writes, exports to the
class path every package a module of the module path exports by name, the API's loader among them, so the kit's
`PluginCheck` reaches it with no flag of the POM's. There reflection reaches every member of the kit, so the kit's jars
hold no class that gives out a type of core, whatever its visibility (`TestKitApiTest`): what dc's own tests reach of a
case's worker (`CaseEngine`) is in `data-collector-testkit/src/engine/java`, which core and the integration tests
compile into their tests. `PluginBoundary` refuses an `argLine` or a compiler's argument that changes a module of dc.
Core opens one package to every module, `io.descoped.dc.core`, for its tests; `OpenPackagesTest` holds it to the tests'
anchor class alone. Every plug-in has a test that loads it as the server loads it (`PluginCheck.assertLoads`).

The root POM gives every test a timeout of 5 minutes (`junit.jupiter.execution.timeout.default`, from
`test.timeout`) and a thread dump when it runs out, so a hung test fails with its name and its threads. A test JVM that
hangs outside a test is ended after 900 seconds (`forkedProcessTimeoutInSeconds`, from `test.fork.timeout`). A test
that needs longer says so with `@Timeout`, as `GeneratedCasesTest` does.

Most tests run against sources simulated on localhost. A test that needs something it does not have is disabled with
its reason in `@Disabled("...")`: what it needs or the root cause. A disabled test is never a way to make the build
pass. When a change switches on tests that never ran, the suite is run about ten times before it is pushed:

```sh
for n in $(seq 1 10); do ./mvnw -B -q verify || break; done
```

### The embedded test servers

`data-collector-testutils` starts dc's Undertow application as a test server (`TestServer`), with the controllers,
services and components the test class path lists in `META-INF/services`. A test class takes it with
`@ExtendWith(TestServerExtension.class)` and gets the server and its client injected. Every such class in a JVM shares
one server, on a port the system chooses; a test that needs a server of another configuration makes one itself
(`new TestServer(configuration, port)`). The test servers serve dc's endpoints only. The sources a test runs against are
the kit's, each on a host of the test's own that closes with it (`SourceHost`): a case's scripted source, a site a crawl
test lays out (`SimulatedSite`, which testutils' `Sites` serves for every origin a test names), the recorded answers of
a source (`RecordedSource`), and the event feed that core's and the server's tests read (`EventFeed`, `/api/events` and
`/api/large-array`, `EventFeed.serve()`, testutils' own). What the kit's sources do is in [the test kit](testkit.md).

The test servers keep their LMDB under the module's `target/test-server`, the store of host state
(`lmdb/_host-limits`) among it. The first test server of a JVM removes that store, so no block or learned limit of an
earlier build holds; the servers after it in the same JVM share it. A test of what outlives a restart gives its
servers a directory of its own.

### Engine tests are written as text

An engine test is written against the text of a [specification](../glossary.md#specification) and what a caller can
see: the [stream](../glossary.md#content-stream) and its pages, the requests the source got, and how the run ended. It
never names a class of the engine. `EngineCase` (data-collector-core's tests) is the test kit's `SpecificationCase` with
what only dc's own tests ask of the engine: it runs a text against a scripted source of its own, on a host of its own
that closes with it, and the kit builds every worker from the model of the text. What an author of specifications
needs goes in the kit; what names a class of the engine stays in `EngineCase`. A test that needs a model takes it from
a text too (`TextModels`), and a test reads a worker's services through `WorkerInternals`.

core cannot depend on the test kit, since the kit depends on core. The execution `default-testCompile` of core
compiles the sources of `data-collector-testkit/src/main/java` into core's own test classes, so the kit uses only what
core's tests have.

Every run of an `EngineCase` shares the [host limiters](../glossary.md#host-limiter) of the JVM, as the server's tasks
do, and a case clears them when it starts. When it closes, it asserts that every run gave back every place it took at
a host. A test of an odd behaviour the engine keeps on purpose carries `@Tag("odd")`; the list of them is in
[the architecture](architecture.md#the-odd-behaviours-the-engine-keeps).

### The golden runs

The golden runs hold the feature set: what every example specification in core's `src/test/specs` and the server's
`src/test/resources/page-test.dc` collects, dc still collects. Each `*GoldenRunTest` class of data-collector-core starts
from the example's text, read into the model, runs it with the task settings the example has (`ExampleSettings`: its
read-ahead and its limit) against recorded or simulated answers, and compares what it published with the files in
`src/test/resources/golden/<example>/`. Most runs are also made as a stop and a continue on one store, which must
publish what one run does. A golden file (`StreamSnapshot`) shows each message's position, its contents by hash and
length, its manifest, and a record's mark as JSON; what differs from run to run is masked, among it where the stream
was when a record was written (`streamAt`, each key's `since`, and so the mark's length), which a run that continues
counts from its own start.

| Test | Examples |
|---|---|
| `HtmlListGoldenRunTest` | `html-list-spec.dc`, the example of the query language `css` |
| `ExtractJobGoldenRunTest` | `extract-job-spec.dc`, an extract job made by a journey by requests, against a recorded register of a made-up company; a run stopped after the hand-over goes on without making the job again |
| `ChangedRecordsGoldenRunTest` | `changed-records-spec.dc`, three runs four minutes apart on the worker's clock, each asking from when the pass before started less ten minutes, against a recorded made-up source of records |
| `SiteCrawlGoldenRunTest` | `site-crawl-spec.dc`, a crawl |
| `PageTestGoldenRunTest` | the server's `page-test.dc` |

Each collector has golden runs of its own specifications, against recordings or a simulator of its source, in the same
form, in `collectors/<name>/src/test/resources/golden` ([the collectors](collectors.md#golden-runs)). The golden runs
of a collector do not see core's compile of the queries (`CompiledRun`), which core's own golden runs assert.

`-Dgolden.update=true` rewrites every golden file a run compares, after a deliberate change. A pull request that moves
a golden file shows the difference and says why. The answers of Enhetsregisteret are recorded again with
`python3 collectors/brreg/src/test/recording/record-brreg.py`, run from the repository root.

The tests of data-collector-dsl and data-collector-dsl-model read every example too (each module's `DocumentsTest`,
against its golden syntax tree or model), and core checks every example with no diagnostic
(`SpecificationCheckTest`), each finding the repository root by the Maven wrapper's
`.mvn/wrapper/maven-wrapper.properties`, which only the root has. So a change that breaks an example fails the build.
`LanguageDocumentsTest` (core) checks the JSON documents and the tables of `docs/language` against the tables of the
language, and `-Dgolden.update=true` writes them (see [the language in code](language.md)).

### The made-up cases

`GeneratedCasesTest` (data-collector-core) runs 400 made-up specifications from `CaseGenerator`, seed 1: each a list
or a feed paged by position or by page, ending at a null next or a `stop when`, with a read-ahead of 0 to 5. About half
have a fault, and each of those is [resumed](../glossary.md#resume) after it. Every case must keep the guarantees of
the stream (`CaseGuarantees`, with the kit's `StreamGuarantees`). It also runs 200 made-up crawls
(`CaseGenerator.crawl`, from `CrawlGenerator`), half of them with a fault, each held message for message to
`CrawlOracle`, which works the crawl out on one thread from the site and the text alone. Each crawl that ends is
recrawled on its unchanged site, and the recrawl is held to the crawl. And it runs 200 made-up specifications of more
than one listing (`ListingGenerator`, from a random of its own, so the 400 cases stay as they are): a list then a feed,
two lists, two feeds, a job created again with a new id. Each runs three times on one topic, with a fault, resumed, and
after its source grew, held message for message to `ListingOracle`; `-Dengine.listing=…` runs one,
`-Dengine.listings=…` more. The same seed and number give the same case on every machine. These are the counts
of the full tier; the fast tier runs 40 cases, 20 crawls and 20 listings (see [Test tiers](#test-tiers)).

A case that breaks a guarantee is made smaller (`CaseShrinker`) and printed with its seed and number, its text, the
script of its source and its outcome. These system properties run other cases:

```sh
# one case again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dengine.seed=1 -Dengine.case=137
# one crawl again, alone
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dengine.seed=1 -Dengine.crawl=42
# another seed, and more cases and crawls
./mvnw test -pl data-collector-core -am -Dtest=GeneratedCasesTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dengine.seed=7 -Dengine.cases=2000 -Dengine.crawls=1000
```

The test is never weakened to hide a broken case. Only a run of at least the full set also checks that the cases
cover every shape and every kind of fault.

### Few processors

An engine test holds on a machine with one processor and on one with many. It never asserts an order the engine does
not fix: two requests that two items send at the same time are asserted sorted, or as a set and a count. A test whose
outcome depends on how many items run at once sets `data.collector.worker.threads` itself, because its default is the
number of processors plus two. Before a new engine test is pushed it is run with 1, 2 and 4 processors:

```sh
JDK_JAVA_OPTIONS="-XX:ActiveProcessorCount=1" ./mvnw test -pl data-collector-core -am \
    -Dtest=MyNewTest -Dsurefire.failIfNoSpecifiedTests=false
```

`JDK_JAVA_OPTIONS` reaches every JVM the `java` launcher starts, the test JVMs among them. CI's full tier runs
`GeneratedCasesTest` a second time this way, on one processor, at its full counts.

Long work and work that waits never runs on the JVM's common pool, which has one thread on a machine with one or two
processors: a `CompletableFuture.supplyAsync` or `runAsync` in main code names its executor (`OwnThread`).

### Tests that need a service

Three groups of tests need a service that the build does not start. Each skips (JUnit's `assumeTrue`) when its
environment variable is not set, so a build without them passes. CI starts all three in the test job
`browser and PostgreSQL`.

| Test | Service | Environment |
|---|---|---|
| `PostgresHostStateStoreContractTest` (data-collector-limits-postgres) | PostgreSQL 18 | `DC_LIMITS_POSTGRES_HOST` (without it the tests skip), `DC_LIMITS_POSTGRES_PORT` (`5432`), `DC_LIMITS_POSTGRES_USER` (`postgres`), `DC_LIMITS_POSTGRES_DATABASE` (`postgres`), `DC_LIMITS_POSTGRES_PASSWORD` (empty) |
| `LightpandaTest` (data-collector-fetcher-browser) | Lightpanda, its DevTools endpoint | `DC_BROWSER_ENDPOINT` (`ws://127.0.0.1:9222/`), `DC_BROWSER_SITE_HOST` (the host the browser reaches the test's site by, `host.docker.internal`), `DC_BROWSER_SITE_BIND` (the address the site listens on, `127.0.0.1` by default) |
| `ChromiumTest` (data-collector-fetcher-browser) | Chromium (`chromedp/headless-shell`) behind a Squid egress proxy | `DC_CHROMIUM_ENDPOINT` (`http://127.0.0.1:9223`), `DC_CHROMIUM_EGRESS` (the proxy as the browser reaches it, `http://egress:3128` by default), and the two `DC_BROWSER_SITE_*` |

To run them on a workstation, start the services as the steps `PostgreSQL`, `Lightpanda` and `Chromium` of `ci.yml`
do (the same images by digest, the same flags; Squid with `plugins/fetcher-browser/src/test/egress/squid.conf`), and
give the same variables. A PostgreSQL 18 on localhost is enough for the first:

```sh
docker run -d --name dc-postgres -e POSTGRES_USER=dc -e POSTGRES_DB=dc -e POSTGRES_PASSWORD=dc \
    -p 127.0.0.1:5432:5432 postgres:18
DC_LIMITS_POSTGRES_HOST=localhost DC_LIMITS_POSTGRES_USER=dc DC_LIMITS_POSTGRES_DATABASE=dc \
    DC_LIMITS_POSTGRES_PASSWORD=dc ./mvnw verify -pl plugins/limits-postgres -am
```

The plug-ins' tests extend the contracts of their kinds (`FetcherContract`, `HostStateStoreContract`, ...), which
[the plug-ins](plugins.md) document.

### Live tests

A test tagged `@Tag("live")` calls a real public API, Enhetsregisteret at `data.brreg.no`. The default build leaves
them out, so an outage at the source never fails a pull request, and `-P live` runs only them. The tag filter is set
through the properties `surefire.groups` and `surefire.excludedGroups` (`live,load` by default), which the root POM
gives to Surefire's `groups` and `excludedGroups`; the profile `live` sets the first to `live` and empties the second.
`-Dsurefire.excludedGroups=` runs every test, the live and load ones too.

| Test | Module |
|---|---|
| `EnhetsregisteretWorkerTest`, `EnhetsregisteretUpdatesWorkerTest`, `DownloadEnhetsregisteretWorkerTest` | `collectors/brreg` |
| `HostLimiterSoakTest` | `collectors/brreg` |

To run one live test, keep `-P live`, or the tag filter leaves it out and the build passes without running it:

```sh
./mvnw verify -P live -pl collectors/brreg -am \
    -Dtest=DownloadEnhetsregisteretWorkerTest -Dsurefire.failIfNoSpecifiedTests=false
```

The bulk download of Enhetsregisteret alone takes over an hour.

### The soak run of the host limiter

`HostLimiterSoakTest` runs the host limiter against a host dc does not script. Its text is a feed of the units of
Enhetsregisteret, twenty a page, each unit fetched by its own link, with low caps because the host is a public service:

```dc
limits {
  at most 4 at once
  at most 5 per second
  start with 1 at once
}
```

It runs for a bounded time, `-Dsoak.duration` (an ISO-8601 duration, `PT20M` by default and at most `PT30M`), and is
then stopped. It asserts only what a real host cannot make flaky: the run ends by its stop or completes, no
[block](../glossary.md#block), the limit never above the caps nor the spacing of the rate, and every request the run
sent ended, answered or failed. It never asserts a latency. Every decision of the limiter is written to
`target/limits-soak/<host>.jsonl`, one JSON object a line, with numbers and the host only (`LimitsRecord`, heard
through the engine observer the collector's tests provide, `LimitsObserver`). A short run:

```sh
./mvnw verify -P live -pl collectors/brreg -am -Dtest=HostLimiterSoakTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dsoak.duration=PT2M
```

How the limiter decides is in [the engine](engine.md).

## CI

### ci.yml

`.github/workflows/ci.yml` splits the build into jobs that run at once, all on `ubuntu-latest`, so a round trip
takes about as long as the longest of them. It runs on:

- a push to `master`;
- a pull request to `master`: when it is opened, reopened or pushed to, and when a label is put on it;
- every night at 02:17 UTC, on `master` (`schedule`);
- a start by hand (`workflow_dispatch`), on any branch, with the input `tier` (`fast` by default).

The tests run in the full tier (see [Test tiers](#test-tiers)) on a push to `master`, the nightly run, a pull request
that has the label `full-tests`, and a start by hand with `tier` `full`; in the fast tier otherwise. The env `TIER` of
the workflow says which, and the job `Compile` gives it on as its output `tier`. To run the full tier on a pull
request, put the label on it (`gh pr edit <number> --add-label full-tests`): that starts a full run, and every push
after it runs full while the label is there. Any other label starts a run too, since GitHub has no filter on a
label's name, but that run runs no job: `Compile` and `VS Code extension` are skipped (`if:` on the label's name),
and with them every job that needs them. It has a concurrency group of its own (its run id), so it never ends the run
in progress: the group is evaluated when the run is queued, before any job's condition. Its last job is skipped and
named `Build (JDK 27), not run for a label`, because a skipped check passes, and one named `Build (JDK 27)` would stand
on the commit beside, and after, the check of the run that tested it, which may have failed. The nightly run queues
apart from the pushes to `master`, publishes no SNAPSHOTs and has no SonarCloud analysis.

It does not run on a tag: `release:prepare` built and tested the release, and its two commits carry `[skip ci]` (see
[Releasing](../releasing.md)). A push or a pull request that changes only Markdown files, `LICENSE`, `.claude/`,
`renovate.json`, `.gitignore`, `site/` or one of the other workflows (`claude.yml`, `codeql.yml`, `live.yml`,
`pages.yml`, `release.yml`) does not start it. A newer push to the same pull request ends the run in progress, as the
label `full-tests` does (another label's run ends nothing). Runs on a branch queue instead, so a publication of
SNAPSHOTs is never stopped halfway. The workflow has the permission `contents: read`.

The jobs, in the order they start:

| Job | What it does |
|---|---|
| `Compile` (`compile`) | Builds the reactor once: `./mvnw --update-snapshots install -DskipTests -P coverage -Dmaven.install.skip=false`, into the runner's own local repository, which is thrown away with it; `-Dmaven.install.skip=false` installs the modules that are never published too, since later jobs need them. `--update-snapshots` takes a SNAPSHOT dependency at its newest build. It hands on the artifact `build`: every module's `target` folder and `io/descoped` of the local repository (dc's modules as installed, the Descoped libraries as resolved), each a `tar.zst`. It then takes dc's modules out of the repository and saves the Maven cache (`~/.m2/repository` and `~/.m2/wrapper`, keyed on every `pom.xml` and the wrapper's properties), once for each set of POMs; a pull request reads master's when its POMs are master's. |
| `VS Code extension` (`vscode-extension`) | Needs no other job and no Maven: Node 26 and pnpm, as the documentation site's, build and test the extension in `editors/vscode` (see [The VS Code extension](#the-vs-code-extension)) and keep `dc-language-<version>.vsix` as an artifact for 7 days, the file itself, not zipped. It publishes nothing. |
| `Test (...)` (`test`) | Seven jobs at once, each about as long as the others: core twice, its tests split by name with Surefire's `-Dtest` (`core, its golden runs, made-up cases and limits`; `core, the rest`); `SharePoint`; `server`; `browser and PostgreSQL`; `integration tests`; and `the language, the test kit, the collectors and the rest`, which takes every module the others do not name, so a new module is tested without a change to the workflow. Each restores the build, runs `./mvnw --no-snapshot-updates verify -pl <its modules>` (with `-P coverage` when the analysis runs, its JaCoCo data kept for SonarCloud, and `-P full` in the full tier), and starts only the services its tests need: `browser and PostgreSQL` starts PostgreSQL, Lightpanda and Chromium and sets the `DC_*` variables of [Tests that need a service](#tests-that-need-a-service). |
| `Made-up cases on one processor` (`made-up-cases`) | In the full tier only: `GeneratedCasesTest` of core again, at its full counts (`-P full`), with `JDK_JAVA_OPTIONS=-XX:ActiveProcessorCount=1` and `-Djacoco.skip=true`. |
| `Javadoc` | `./mvnw javadoc:javadoc` of every module, doclint's warnings failing it. |
| `Plug-in template` | Builds `examples/plugin-template` with `-f`, `--no-snapshot-updates` and `-Ddc.version=<the reactor's version>`, as an outsider builds a plug-in, on the plug-in API, the test kit and the BOM that `Compile` installed: on the branch's artifacts, never on a newer SNAPSHOT of maven.descoped.io. On a machine of your own, install them into a folder you throw away: `-Dmaven.repo.local=<folder> --no-snapshot-updates install -pl data-collector-bom,data-collector-testkit -am -DskipTests`, then the template's build with the same two options. |
| `Embedding` | Builds `examples/embedding` in the same way, on core, dsl-model, the content store `rawdata`, the test kit and the BOM that `Compile` installed; on a machine of your own, as the template, with `data-collector-core,data-collector-dsl-model,plugins/content-store-rawdata` beside the BOM and the kit in `-pl`. |
| `Images` | Builds the three images (`regular`, `distroless`, `debug`) from the build's jars for the runner's platform, pushes none, checks each (below), and starts the stack. |
| `SonarCloud` (`sonar`) | After the test jobs, on a pull request and a push to `master`: their JaCoCo data put back at each module (core's two jobs' joined), then `verify -DskipTests` with `-P sonar,coverage`, which writes each module's report and the reactor's (`data-collector-coverage`) without compiling again, and the scanner with the secret `SONARCLOUD_TOKEN`. On a pull request it waits for the quality gate (`sonar.qualitygate.wait`) and fails the build when the gate fails. On `master` it has `continue-on-error`, so an outage or a fault of the token does not fail master's build. A pull request from a fork gets no secrets, so it is built and tested but not analysed. During an outage of SonarCloud a pull request's build fails: run the job again once SonarCloud answers. |
| `Build (JDK 27)` (`build`) | Passes when every job above passed or was left out on purpose (`SonarCloud` on a fork's pull request, the nightly run and a run by hand; `Made-up cases on one processor` in the fast tier, which in the full tier must pass); the check `release.yml` asks for by name. |
| `Publish SNAPSHOTs` (`snapshot`) | After `Build (JDK 27)`; see [SNAPSHOTs](#snapshots). |

Each job after `Compile` restores the build with the local action `.github/actions/restore-build`: JDK 27, the Maven
cache, and the artifact, its `target` folders unpacked with the time of the unpacking, so they are newer than the
sources of the checkout and the compiler finds them up to date. No job after `Compile` compiles a module of dc
again. Every job that runs tests uploads every `target/surefire-reports/` for 7 days on a failure or a cancel.

A pull request gets coverage and the analysis, so SonarCloud's findings are fixed before the merge, in the same pull
request, rather than in another one after it. The analysis of `master` keeps the base that a pull request's new code is
compared with. The project's quality gate is its own, `dc without coverage`: on new code, reliability, security and
maintainability rated A, duplication at most 3 % and every hotspot reviewed. Coverage is measured and shown but is no
condition. The gate is a setting of SonarCloud.

Lightpanda runs from its official image by digest: telemetry off, `--block-private-networks` with the one exception
of the address of Docker's bridge, where the test's site listens, and its DevTools port on 127.0.0.1:9222 only.
Chromium (`chromedp/headless-shell`, by digest) runs behind Squid (`ubuntu/squid`, by digest) with the test's
`squid.conf`, which lets through the test's site alone, on a network of their own, its DevTools port on
127.0.0.1:9223 only. Each session ends its browser; the image's start script runs in a loop, so the next browser
starts at once, where Docker's `restart: always` would wait a delay that doubles with each restart.

The job `Images` checks, for each of the three images, that:

- it has OpenSSL 3 (`libssl.so.3`), which the Google and AWS secret stores need;
- nothing under `/opt/dc` belongs to another user than root or can be written by group or others;
- its check command (`java @/opt/dc/check.args`) finds `collectors/brreg/specs/enhetsregisteret-test-spec.dc`,
  `data-collector-server/src/test/resources/check/browser.dc` and the example of the connector sharepoint
  (`plugins/connector-sharepoint/specs/sharepoint.dc`) valid and ends with 0, and prints the diagnostic
  `spec.unknown-feature` for `check/unknown-feature.dc` and ends with 1, each on one line;
- its draft command (`java @/opt/dc/draft.args`) drafts with the readers the image ships, `odata` from a cut of
  Graph's `$metadata` and `openapi` from a JSON and a YAML document, nothing mounted but the document;
- it starts with the topics on the filesystem provider and the content encrypted (the content key and the bearer token
  as files in `/secrets`, read with the secrets client, and `--ulimit memlock=8388608`), set by `DC_` variables,
  answers `/health/ready` within 60 seconds, and lists the connector sharepoint in `GET /language`;
- it runs a task (`data-collector-server/src/test/resources/image/encrypted.dc`) that stores the items of a page the
  runner serves, each holding a word made for the run, until `GET /tasks` is empty; the topic's files must be on
  `/rawdata` and hold the word nowhere, so a server that stored the content in clear fails here.

For the regular image it also compiles a test plug-in, a function provider in
`data-collector-server/src/test/resources/image-plugin`, against the jars of the build, and mounts a folder with its
jar alone on `/opt/dc/plugins`: the check must find its feature, and the started server must list it in
`GET /language`. What the image holds is in [operations](../user/operations.md) and [the server](server.md).

Then it starts the stack of `data-collector-server/compose.yaml` with the setups `postgres` and `encrypted`,
as `just up postgres encrypted` does, waits until every service is healthy, asks the server's `/health/ready` with the
token, and removes the stack with its volumes.

The actions of every workflow are pinned by commit, with the version in a comment. Renovate moves them.

### codeql.yml

`.github/workflows/codeql.yml` is GitHub's code scanning, set up in the repository. GitHub's default setup must stay
off, or GitHub refuses the upload. It runs on a push to `master` and a pull request to `master`, weekly on Monday at
04:27 UTC, and by hand. A push or a pull request that changes only Markdown files, `LICENSE`, `.claude/`,
`renovate.json`, `.gitignore` or `site/` does not start it; a change of a workflow does, since the analysis of
`actions` reads the workflows. One job per language:

| Language | Build |
|---|---|
| `java-kotlin` | Manual: `./mvnw --batch-mode --no-transfer-progress --update-snapshots test-compile` on JDK 27, so the class path is Maven's and each module is extracted as it compiles, preview features included. |
| `actions` | None: the workflows. |
| `python` | None: `collectors/brreg/src/test/recording/record-brreg.py`. |

The default setup extracts Java without a build on another JDK, guesses the class path, and scans every source file at
once, so the `module-info.java` files of the modules clash and only one of each is scanned. That is why the build is
manual.

### live.yml

`.github/workflows/live.yml` runs the live tests weekly, on Monday at 05:17 UTC, and by hand, with a limit of 180
minutes:

```sh
./mvnw --batch-mode --no-transfer-progress verify -P live -Dsurefire.redirectTestOutputToFile=true
```

Each test's output goes to a file under `target/surefire-reports`, because the log of the bulk download runs to some
150 MB. On a failure the reports are kept for 7 days (`live-surefire-reports`). After every run the record of the soak
run, `target/limits-soak/`, is kept for 30 days (`limits-soak`), to be read by hand. It publishes nothing, and two runs
never overlap.

### claude.yml

`.github/workflows/claude.yml` has two jobs, both with the secret `CLAUDE_CODE_OAUTH_TOKEN`:

- `review` reads a pull request when it is opened or reopened, and posts one review against the invariants of
  `.claude/CLAUDE.md`. It reviews documentation too: only a pull request that changes nothing but `LICENSE`,
  `.claude/`, `claude.yml`, `renovate.json` or `.gitignore` is not reviewed, and neither is one that `claude[bot]`
  or Renovate opened: a version bump gives a review nothing to read, and CI's build and the quality gate check it.
  Its token cannot write to the repository, and it runs no test. The job fails when the review was not posted, which
  shows as a box left unticked in the comment it fills in. Reopening a pull request is the way to have it reviewed
  again.
- `respond` answers an `@claude` mention from the owner, a member or a collaborator, in a pull request, a review or an
  issue. It may run `./mvnw --batch-mode --no-transfer-progress verify` or `package` on JDK 27 and push a fix.

Not finished: the instructions of `respond` name a script `src/it/consumer/run.sh` to run after the build, "once it
exists". There is no such script in the repository.

## Renovate

`.github/renovate.json` extends `config:recommended` and has the dependency dashboard. It leaves out
`node_modules`, `bower_components`, `vendor` and the test folders (`**/test/**`, `**/tests/**`, `**/__tests__/**`,
`**/__fixtures__/**`).

Renovate runs once a week, in the night to Monday (`schedule` and `automergeSchedule`: from 00:00 to 06:00 on Monday,
`Europe/Oslo`). It batches what it finds: every minor, patch and digest update of the week in one pull request, `all
non-major dependencies`, and every major in another, `all major dependencies`, so each week's updates are fixed and
merged at once. A vulnerability alert does not wait for the schedule.

| Rule | What it does |
|---|---|
| every minor, patch, digest and pin update | One pull request a week, `all non-major dependencies`. |
| every major update | One pull request a week, `all major dependencies`. |
| managers `maven` and `github-actions`, minor, patch and digest, version 1.0 or later | Merged by itself when CI passes (`automerge`), once the whole batch may be. |
| manager `maven`, major | Waits for review. |
| manager `maven`, version 0.x | Never merged by itself: a 0.x minor may break, as lmdbjava 0.9.3 did when it changed its JPMS module name. |
| `io.descoped.spi`, `io.descoped.config`, `io.descoped.secrets`, `io.descoped.encryption`, `io.descoped.safe`, `io.descoped.rawdata` | Their majors come in one pull request, `Descoped libraries (major)`. |
| `java-jdk` in the workflows | Switched off. The JDK of the workflows is raised by hand. |
| image `eclipse-temurin` | Only versions of 27. |
| image `postgres` | Only versions of 18: the service of CI, the setup `postgres` of the stack and the tests of `limits-postgres`. |
| npm package `typescript` | Below 7.1, for the documentation site. |
| manager `maven-wrapper`, Maven | Only versions of 3. |
| manager `maven-wrapper` | The label `maven-wrapper` and a note to set `distributionSha256Sum` by hand. |
| npm packages but krantho's | Wait a day after their release (`minimumReleaseAge`), as pnpm does in `site/` and `editors/vscode`, whose installs are frozen to their lockfiles. |
| custom manager: `lightpanda/browser` | Moves the Lightpanda image, pinned by version and digest, in the workflows and in `docs/*.md`. |
| custom manager: `chromedp/headless-shell`, `ubuntu/squid` | Moves the Chromium image and its egress proxy the same way. |
| vulnerability alerts | Label `security`, raised at once, never merged by themselves: they skip the package rules, so automerge there would also merge majors and 0.x versions. |

The images of the `Dockerfile` and the compose files are named by digest, and Renovate's Docker manager moves those
digests. The rule that merges by itself names the managers `maven` and `github-actions` only, so those pull requests
wait for review.

Four versions are held on purpose, each by a rule above. JDK 27 is the baseline and is raised in `java.version`, the
workflows, the image and `.claude/CLAUDE.md` together. PostgreSQL 18 is the engine dc supports, Maven 3 the one dc is
built with, and TypeScript below 7.1 the one the documentation site is built with. The owner says when any of them is
raised.

## SNAPSHOTs

The job `snapshot` of `ci.yml` publishes the SNAPSHOTs of the modules, each jar with its sources jar, to Descoped's
repository of SNAPSHOTs in AWS CodeArtifact, which is read publicly at <https://maven.descoped.io/>. They are for
development across repositories: a plug-in or an application built against the SDK (see
[the SDK](sdk.md#depending-on-the-sdk)). Every module is published but the integration tests, the collectors, the
simulators and the coverage. Only CI publishes; no developer deploys by hand.

It runs when `build` has passed, and only:

- on a push to `master`, with the version of the POMs (`X.Y.Z-SNAPSHOT`);
- on a start by hand (`gh workflow run ci.yml --ref <branch>`), on `master` as a push does, and on any other branch
  with a version of the branch's own, `X.Y.Z-<branch>-SNAPSHOT`, so it never replaces the SNAPSHOT of `master`. Every
  character of the branch's name but a letter, a digit and `.` becomes `-`.

It never runs on a pull request or a tag, and two runs on one branch never run at the same time, so their uploads of
`maven-metadata.xml` do not interleave.

The steps: the step `Branch version` sets the branch's version with `versions:set`. The step `Only a SNAPSHOT` lets
the job go on only when the version is a SNAPSHOT. Should a release version be built (a run by hand on a commit of
`release:prepare`), it writes a notice and the job skips the rest, without taking any credentials. Otherwise the job
takes short-lived AWS credentials by OpenID Connect, for the role the organisation secret
`CODEARTIFACT_SNAPSHOTS_ROLE_ARN` names, given to the deploy step alone, for at most 15 minutes. That step looks up the
account, a CodeArtifact token and the publishing endpoint, masks each in the log, writes a `settings.xml` with the
server `descoped-snapshots` bound to the endpoint's origin (`repositoryOrigins`, with
`-Dmaven.repository.credentialScope=strict`, so the token goes there and nowhere else), and deploys:

```sh
./mvnw --batch-mode --no-transfer-progress -Dmaven.repository.credentialScope=strict \
  -DaltSnapshotDeploymentRepository="descoped-snapshots::$url" -DdeployAtEnd=true \
  -DskipTests -DskipITs source:jar-no-fork deploy
```

The account and the endpoint are never written in the repository. `-DaltSnapshotDeploymentRepository` names the
target on the command line and applies to SNAPSHOTs only. **The POM has no `<distributionManagement>`**, in no
profile, so a release version has no repository to deploy to and fails instead of reaching maven.descoped.io. Never
add one.

## How a release is made

A release, `X.Y.Z`, is the modules [the reactor](#the-reactor) publishes, on Descoped's AWS CodeArtifact repository
`maven-releases` (read at <https://maven.descoped.io/releases/>, never Maven Central), the three images of the server
on Docker Hub (`descoped/data-collector`), each for linux/amd64 and linux/arm64, and a release on GitHub of the tag
`vX.Y.Z` with its notes. It is made only on the owner's word, from `master`: `release:prepare` sets the version, tags
it and tests it, and the workflow `.github/workflows/release.yml` checks the tag, deploys the modules, pushes and signs
the images, and makes the GitHub release. The deploy is the one of [SNAPSHOTs](#snapshots) with a role of its own
(the organisation secret `CODEARTIFACT_RELEASES_ROLE_ARN`) and a target for release versions only
(`-DaltReleaseDeploymentRepository`), so a SNAPSHOT has no repository there. The build is reproducible, with the time
of the commit in every jar (`project.build.outputTimestamp`) and in every file and layer of the images
(`SOURCE_DATE_EPOCH`). [Releasing](../releasing.md) has the steps, the checks, what to do when something goes wrong,
and how the procedure is tested before the first release.

## The documentation site

The documents in `docs/` are also a web site, with a landing page in front of them, served at
<https://dc.descoped.io>. The site is in `site/`, outside the reactor: a static site made with krantho and Next.js,
which shows each file of `docs/` as it is, front matter and all, the same file GitHub shows. Maven does not build it.

```sh
cd site
pnpm install
pnpm dev           # http://localhost:3000, read again when a file changes; just site does the same
pnpm build         # the whole site, as static files in out/
pnpm check-links   # after a build: every link and #anchor of out/ leads somewhere
```

Each folder of `docs/` is a collection of the site (`site/krantho.collections.ts`): `docs/` itself, `docs/user/`,
`docs/language/`, `docs/extensions/` and `docs/developer/`. The `docs` folder of each module of `plugins/` that holds a
reference is a collection too (`site/extensions.ts`), shown with `docs/extensions/` as the group "Extension languages"
at `/docs/extensions/<feature>/`, so a new plug-in's reference joins it with no change to the site. The landing page is
`site/content/landing/home.md`. Each document starts with front matter that the site reads: `title` (its name in the
sidebar), `description` (for search engines and the index), `order` (its place in its folder's group) and `section`
(the group of the sidebar it is indented under). A link to another document is a relative path, and a link to a
section names the id GitHub gives the heading, so it leads to the same place on the site as on GitHub. What the site
adds to the Markdown is in [`site/README.md`](../../site/README.md).

`.github/workflows/pages.yml` builds the site and checks its links on a push to `master` and on a pull request that
changes `docs/`, a plug-in's `docs`, `site/` or the workflow, and by hand. The build is for the root of
`https://dc.descoped.io` (`KRANTHO_SITE_BASE_URL`), which every canonical link, the sitemap, `robots.txt` and
`llms.txt` name. It publishes to GitHub Pages from `master` only once the repository variable `PAGES_ENABLED` is
`true`; until then a push builds and checks the site and publishes nothing. Pages serves it on the custom domain set
in the repository's Pages settings, with no CNAME file.

## The VS Code extension

`editors/vscode` is an extension of VS Code, `dc-language`, that colours specifications: files that end in `.dc`, and
Markdown code blocks named `dc` or `dcl`. It holds no grammar of its own but the one that finds a code block in
Markdown. Its build copies in `docs/language/dc.tmLanguage.json` and every `plugins/*/docs/*.tmLanguage.json`, the
same files the site colours with and the tests of the language hold, so a plug-in that adds a grammar joins it with no
change to the extension. It lays the extension out in `editors/vscode/out/`, adds each plug-in's grammar to what it
contributes, injected into `source.dc` and into a Markdown code block, and fails when a grammar has no `scopeName`, an
injection grammar no `injectionSelector` into `source.dc`, two grammars one `scopeName`, or a path the extension
contributes names no file. Its test colours real specifications with VS Code's own TextMate engine (`vscode-textmate`
and `vscode-oniguruma`) and checks a few of the colours: a word, a string, a comment, a `css` query and a code block of
Markdown.

```sh
cd editors/vscode
pnpm install
pnpm build     # dc-language-0.0.0.vsix
pnpm test
```

The extension is built, not published: no token, no publish step, on neither the Visual Studio Marketplace nor Open
VSX until the first release of dc. Its version stays `0.0.0` until then, since a build of it is a build of `master`,
not a release; `--force` installs a later build over an earlier one. CI's job `VS Code extension` builds it on every
run (see [ci.yml](#ciyml)). How a user installs it is in
[Writing specifications](../user/specifications.md#editing-in-vs-code) and the extension's
[README](../../editors/vscode/README.md).
