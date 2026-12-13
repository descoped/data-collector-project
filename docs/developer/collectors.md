---
title: "Writing a collector"
description: "How a collector keeps the specifications of one source and their tests on the test kit, and how they run."
order: 5
section: Extend
---

# Writing a collector

This document tells how a collector of this repository is made and tested. A [collector](../glossary.md#collector) is
the work of collecting from one source: its [specifications](../glossary.md#specification), the tests that run them
against dc, and a simulator of the source or answers recorded from it. The document covers the collectors there are,
what is active and what is deprecated, the folder of a collector, the boundary its tests keep, its texts, its simulator
or recordings, its [golden runs](../glossary.md#golden-run) and live tests, how its tests run, and the steps to add one.
It is for developers who write or change a collector. The test kit a collector's tests use is described in
[The test kit](testkit.md); this document links there for its types.

## What a collector is

A collector is a module of tests alone under `collectors/<name>`, with no main code. It holds texts of the
specification language, as an operator sends them to the server in `PUT /tasks`, and Java tests that run those texts
on dc's engine through the test kit, against a source served on loopback. It is no part of dc. dc's main code names no
collector, and no collector is installed, deployed or published.

A collector is for a source the language can collect from. Its texts are the collector, and it has no Java beyond
its tests. A source the language cannot collect from needs a [plug-in](../glossary.md#plug-in), such as a connector,
which walks one product in Java ([Writing a plug-in](plugins.md#a-connector)). The SharePoint connector
(`plugins/connector-sharepoint`) is such a plug-in, and the collector `graph` holds the texts for one drive of the same
service.

The collectors' golden runs are part of dc's proof that it keeps its features. Some features of the language run in a
golden run only in a collector: an `oauth` login in `confluence`, `freg`, `toll-tvinn` and `altinn3`, and a source's
`certificate` line in `freg`, `sirius` and `toll-tvinn`. Removing a collector or one of its golden runs can drop that
proof, so it is decided as a change of dc's features.

## The collectors

| Collector | Source | Status | Its tests run against |
|---|---|---|---|
| [`brreg`](../../collectors/brreg/README.md) | Brønnøysundregistrene's Enhetsregisteret, a public register | active | answers recorded from the register, and the register itself in the live tests |
| [`graph`](../../collectors/graph/README.md) | Microsoft Graph, the changes of a drive by its delta link | active | answers written from Microsoft's public documentation, and the shared simulator `GraphTenant` |
| [`moveit`](../../collectors/moveit/README.md) | MOVEit Transfer, a product with a public REST API | active | its own simulator, `MoveItTransfer` |
| [`confluence`](../../collectors/confluence/README.md) | Confluence Cloud, a product with a public REST API | active | its own simulated Atlassian: issuer, gateway and file host |
| [`freg`](../../collectors/freg/README.md) | Skatteetaten's Folkeregisteret | deprecated | its own simulator, `Folkeregisteret`, and the shared `MaskinportenIssuer` |
| [`sirius`](../../collectors/sirius/README.md) | Skatteetaten's Sirius, tax return sharing | deprecated | its own simulator, `SiriusSource` |
| [`toll-tvinn`](../../collectors/toll-tvinn/README.md) | Tolletaten's Tvinn clearance feed | deprecated | its own simulator, `ClearanceFeed`, and the shared `MaskinportenIssuer` |
| [`altinn3`](../../collectors/altinn3/README.md) | Altinn 3 storage | deprecated | its own simulator, `Altinn3Platform`, and the shared `MaskinportenIssuer` |

Each collector's README says what it collects, what an operator sets up to run it against its source, and what its
tests hold. [`collectors/README.md`](../../collectors/README.md) lists them.

## Active and deprecated

An active collector is kept working. When dc changes, its texts and tests change with it, in the same pull request.

A deprecated collector is prior art, kept for reference. It has not been run against its source for want of access.
It still compiles, and its golden runs run against its simulator on every build, so a change to dc that breaks it
fails the build. Its simulator follows the source's public documentation where there is one, and the shape its texts
expect where there is none (Tolletaten's feed, the Svalbard register of `freg`). Such a run holds that dc did not
change. It does not show that the text fits the source today. Each deprecated README starts with a note that says so.

The confluence collector has a list of what its simulator had to guess, items V1 to V12 in its README. Its later runs,
which read only what changed, are not to be relied on before items V1 and V2 are answered on a real tenant.

## The folder of a collector

Everything a reader needs to understand a collector is in its folder. Code that more than one unit's tests need lives
in the test kit or in `simulators/`, never in another collector.

| Path | What it holds |
|---|---|
| `README.md` | what it collects, how to run it against its source, what its tests hold, its open questions |
| `pom.xml` | its artifact, `data-collector-collectors-<name>`, and its test dependencies |
| `specs/*-spec.dc` | its texts, each named `<text>-spec.dc`, which the shared class's `spec("<text>")` reads |
| `src/test/java/module-info.java` | its tests' module, `io.descoped.dc.collectors.<name>.tests` |
| `src/test/java/io/descoped/dc/collectors/<name>/` | a class named after the collector with what its tests share (the source's origin, `spec(name)`, the golden folder), its boundary test and its `SpecificationTextsTest` |
| `src/test/java/.../<name>/<feature>/` | its tests by feature: a package for each way the source is read, such as `brreg`'s `enheter`, `updates` and `download`, or `confluence`'s `harvest`, `changes`, `download`, `limits` and `draft` |
| `src/test/java/.../<name>/simulator/` | its simulator, when it has one, with the simulator's own test |
| `src/test/resources/recorded/<recording>/` | answers recorded from the source, when it has them |
| `src/test/resources/golden/<run>/` | the golden files of its runs, `stream.txt` and often `pages.txt` |
| `src/test/resources/documents/` | an API document a draft test reads, with its notice beside it |

The tests run with the module's folder as their working directory, so they read `specs`, `src/test/resources/...` and
`target` by relative paths.

A module's name is made of Java identifiers, so the hyphen of a folder is dropped (`toll-tvinn` has the module
`io.descoped.dc.collectors.tolltvinn.tests` and the packages `io.descoped.dc.collectors.tolltvinn`). javac's lint,
which the build turns into errors, refuses a part of a module's name that ends in a digit, so `altinn3` has the
module `io.descoped.dc.collectors.altinn.tests` while its packages and classes keep `altinn3`.

## The tests' module and the boundary

A collector's tests are a named module that runs on the module path. Its `module-info.java` is `open`, so JUnit
reaches its test classes, and requires the test kit, which brings the plug-in API, the kit's base and JUnit's API. A
collector that serves a shared simulator requires that simulator's module too. The collector `freg`'s:

```java
open module io.descoped.dc.collectors.freg.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.maskinporten;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
```

A collector takes of dc what a plug-in's tests take: the plug-in API, the test kit (`data-collector-testkit` and
`data-collector-testkit-base`) and the simulators of `simulators/`. It may also take dc's plug-ins in test scope, the
artifacts `data-collector-<kind>-<name>` of the kinds `content-store`, `query`, `fetcher`, `connector`, `draft` and
`limits`, whose features its texts use or whose providers its tests call. It takes no other artifact of dc
directly: not core, the server, the language's modules or `data-collector-testutils`, and never the jar of a module's
tests. What each active collector takes:

| Collector | Beside the kit |
|---|---|
| `brreg` | the content store `discarding`, for the live download; Jackson, to read its recordings |
| `graph` | the simulator `graph` and the OData reader (`odata`) |
| `moveit` | nothing |
| `confluence` | the OpenAPI reader (`openapi`); Jackson, for its simulator's own test |

Two tests hold the boundary. The collector's own boundary test calls the kit's `PluginBoundary` with the name of its
tests' module:

```java
class MoveItBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.moveit.tests");
    }
}
```

`PluginBoundary` reads what the build made: the classes and resources of the tests, the libraries they run with, the
resolved dependency tree (`target/dc-dependencies.json`) and the effective POM (`target/effective-pom.xml`). The
collector's POM writes the two files by setting the property `plugin-boundary.phase` to `generate-test-resources`.
A module without main code is held by its tests' module, and the group `io.descoped.dc.collectors` is what allows the
plug-ins in test scope. What it refuses is in [The SDK](sdk.md#the-boundary).

`SdkBoundaryTest`, in `data-collector-integration-tests`, reads every folder under `collectors/` that has a
`pom.xml`. It fails when a collector has no `src/test/java/module-info.java`, when no test class of it calls
`PluginBoundary`, or when its built tests are missing or older than their sources. It also holds that no class or
resource of the plug-in API, the language or core names an agency or vendor of its list `DOMAINS`: those of the
sources the collectors and the integration tests simulate, and of the products the connectors read. Atlassian, the
vendor of `confluence`'s source, is not on it.

## The texts

The texts in `specs` are what an operator runs. Each is held by the collector's `SpecificationTextsTest`, which
gives a test of each `.dc` file of the folder with the kit's `SpecificationTexts`
([The test kit](testkit.md#the-texts-a-module-keeps)):

```java
class SpecificationTextsTest {

    @TestFactory
    Stream<DynamicTest> eachTextIsHeld() {
        return SpecificationTexts.eachIn(Path.of("specs"));
    }
}
```

Each text must be in the formatter's layout, read without an error, print back to the same model and pass dc's
check, as the server checks the body of `PUT /tasks`. It is read in the language of the features dc has, those of the
plug-ins on the test's path among them, so a text that uses a plug-in's feature needs that plug-in as a test
dependency of the collector.

The image checks a text as the server does, without the layout and the printing, and runs nothing. From the
repository's root:

```console
$ docker run --rm --volume "$PWD/collectors/confluence/specs:/specs:ro" --entrypoint java data-collector:dev \
    @/opt/dc/check.args /specs/confluence-spec.dc /specs/confluence-token-spec.dc
/specs/confluence-spec.dc: valid
/specs/confluence-token-spec.dc: valid
```

To run a text against its source, send it to a server as the body of `PUT /tasks`, with the task settings and the
parameters it needs; [Getting started](../user/getting-started.md) shows how. `just run <file> <settings>` does that
against the server of the repository's compose stack, as in `just run
collectors/brreg/specs/enhetsregisteret-test-spec.dc limit=499 read-ahead=30`. The collector's README says what the
source needs first: an agreement with its owner, a client certificate, a login, settings and secrets, and the
operator's bindings of each credential to where it may go ([Security](../user/security.md)).

## The source of the tests

No test of a collector reaches its source, except a live test of a public source. A case serves each simulated source
on a loopback host of its own for the origins the texts name, and refuses every other origin
([The test kit](testkit.md#the-sources-a-case-maps)). Each test makes its own instance, which the case serves with
`SpecificationCase.open().serve(...)`. A collector's source is one of three kinds.

**Recorded answers.** A folder under `src/test/resources/recorded` with a `recording.json` and the files of the
bodies, read by the kit's `RecordedSource`. The collector `brreg` records the register's answers with
[`src/test/recording/record-brreg.py`](../../collectors/brreg/src/test/recording/record-brreg.py), run from the
repository's root; it keeps only the fields that name no private person, and gives a sole proprietorship a name of its
number. The collector `graph` keeps answers in the same form that are written from Microsoft's public documentation
of a drive's delta, not recorded from a tenant. A test asserts that the source had an answer for every request
(`misses()` is empty).

**A simulator of its own.** A class in the package `simulator` that implements the kit's `SimulatedSource`: the
origins it answers for, and how it answers an exchange. Most build their documents with the kit's `Documents`, and
several keep a `ScriptedSource` inside. An issuer of the source's own extends the kit's `OAuthIssuer`, as
`confluence`'s `AtlassianIssuer` does. A simulator is written from the source's public documentation only, with
made-up data (synthetic identity numbers in `freg` and `sirius`). Its own test (`MoveItTransferTest`,
`AtlassianTest`) serves it on the kit's `SourceHost` and asks it with the JDK's HTTP client for the answers the
golden runs do not reach, such as refusals and unknown ids. That is why those collectors require `java.net.http`.

**A shared simulator.** A closed source that the tests of more than one module need is a module of its own under
`simulators/` (Maskinporten, Entra ID, HelseID, Microsoft Graph), required by the collector's tests and served by
its case as any other ([The test kit](testkit.md#the-simulators-of-closed-sources)). A simulator that one collector
alone needs stays in that collector.

An API document of the provider is kept only under a licence that allows it, with its notice beside it in
`src/test/resources/documents`: `graph` keeps a cut of Microsoft Graph's `$metadata` under the MIT licence. Atlassian's
terms grant no licence to keep a cut of its OpenAPI file, so `confluence` keeps a document made up in its shape.

A credential a text reads is given to the case as an operator gives it to the server: a setting with `configure`, a
secret with `secrets`, its binding with `bindOrigins` or `bindIssuers`, a certificate bundle made by the kit's
`TestKey` with `certificates`, and a parameter of the task with `parameter`
([The test kit](testkit.md#giving-the-worker-what-a-caller-gives-it)). The collector `moveit`'s case:

```java
SpecificationCase open(MoveItTransfer moveIt) {
    return SpecificationCase.open().serve(moveIt).readAhead(8)
            .configure("data.collector.settings.moveIt.server.username", MoveItTransfer.USERNAME)
            .secrets(secrets, Map.of(PASSWORD, MoveItTransfer.PASSWORD))
            .bindOrigins(PASSWORD, MoveIt.ORIGIN);
}
```

A simulator whose source keeps time gives the case its clock (`SpecificationCase.clock`), so the time a run carries
and the time of a change a test makes are on one clock. The collector `confluence` does this with its
`SimulatedClock`, which a test moves by hand.

## Golden runs

A golden run runs a text, unedited, against the collector's source and compares what it published with files kept
in `src/test/resources/golden/<run>`. `stream.txt` holds the [topic](../glossary.md#topic) and `pages.txt` its page
topic, each written by the kit's `StreamSnapshot` ([The test kit](testkit.md#golden-files)). The collector's shared
class has a helper that compares a topic with its file:

```java
public static void assertGolden(SpecificationCase engineCase, String topic, String spec, String file)
        throws InterruptedException {
    StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), topic), GOLDEN.resolve(spec).resolve(file));
}
```

A golden run usually also asserts the requests the source got, and most run a second time as a stop and a continue
on one store: a first run stopped by the task's limit (`limit(n)`), a second that [resumes](../glossary.md#resume)
(`noLimit()`), and the same golden files as one run that never stopped. The collector `moveit`'s:

```java
@Test
@Timeout(120)
void filesStopAndContinue() throws Exception {
    MoveItTransfer moveIt = new MoveItTransfer(MoveIt.ORIGIN);
    try (SpecificationCase engineCase = open(moveIt)) {
        engineCase.limit(14).run(MoveIt.spec(SPEC));
        List<String> first = pageRequests(moveIt);
        engineCase.noLimit().run(MoveIt.spec(SPEC));
        List<String> all = pageRequests(moveIt);
        assertEquals(List.of(page(1), page(2), page(3)), first);
        assertEquals(List.of(page(3), page(4), page(5)), all.subList(first.size(), all.size()));
        MoveIt.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
        MoveIt.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
    }
}
```

A golden folder is named by the specification or by the run, when one text has more than one run (`graph`'s
`drive-delta` and `drive-delta-resync`, `confluence`'s `confluence-full`, `confluence-changed` and
`confluence-resumed`). The golden runs of `sirius`, of `altinn3`, of `freg`'s extracts and of `brreg`'s download
hold the stream alone, and `confluence-resumed` holds the page topic alone.

`-Dgolden.update=true` writes the files again after a deliberate change. A pull request that changes a golden file
shows the difference and says why.

## Tests by feature

Beside its golden runs, a collector tests what its source needs, each in the package of its feature:

- **A dry run of a page.** `brreg`'s `EnheterDryRunTest` and `DownloadDryRunTest` try one page against the answer its
  golden run's recording gives. `EnheterDryRunTest` holds that the page's entries, what each stores and the page's
  mark are what the golden run published; `DownloadDryRunTest` holds that the download is the golden stream and that
  the page keeps no mark, since a request that is no feed keeps no page ([dry run](../glossary.md#dry-run),
  [The test kit](testkit.md#one-page-without-a-run)).
- **The queries of a text.** `brreg`'s `UpdatesQueryPinsTest` pins the jq queries of the updates feed on a scripted
  feed of its shape.
- **A draft beside the text.** `graph`'s `DraftedDriveDeltaTest` drafts from Graph's metadata with the OData reader
  (`odata`), and `confluence`'s `DraftedPagesTest` from an OpenAPI document with the OpenAPI reader (`openapi`); each
  runs the draft against its simulator beside the collector's own text and compares their positions. The reader is found
  as dc finds it, with the kit's `PluginCheck.provider(ApiDocumentReader.class, module)`. How a draft is made is in
  [Drafts](../user/drafts.md).
- **What a credential reaches.** `confluence`'s `DownloadTest` holds that the bearer token never reaches the file host
  a download is redirected to.
- **The host limiter.** `confluence`'s `LimitsTest` holds that a `429` within `data.collector.http.retry-after.max` is
  waited out, and that one past it fails the run, which the next run resumes.
- **An engine observer.** A collector may provide an engine observer in its tests' `module-info.java`, and dc finds it
  as it finds a deployment's. `brreg`'s soak run hears the host limiter so (`provides
  io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.collectors.brreg.limits.LimitsObserver`).

## Live tests

Only a public source is asked by a test. A source that needs an agreement or a login is never asked; its collector's
tests run against a simulator only. A live test is tagged `@Tag("live")` and its case allows real requests
(`SpecificationCase.open().allowRealRequests()`). The collector `brreg` has four:

| Test | What it runs against Enhetsregisteret |
|---|---|
| `enheter.EnhetsregisteretWorkerTest` | `enhetsregisteret-test-spec.dc`, with a limit of 5 |
| `updates.EnhetsregisteretUpdatesWorkerTest` | `enhetsregisteret-updates-spec.dc` |
| `download.DownloadEnhetsregisteretWorkerTest` | `enhetsregisteret-download-spec.dc`, the whole download of more than a million units into the content store `discarding`, since the case's own store keeps every entry in memory |
| `limits.HostLimiterSoakTest` | a text of its own, for a bounded time, with every decision of the host limiter written to `target/limits-soak/<host>.jsonl` |

How they run, and the soak run, are in [The build](build.md#live-tests).

## How the tests run

A collector's tests run in the [test tiers](build.md#test-tiers) as every module's do. The fast tier and the full
tier run the same tests of a collector, since no collector has a made-up suite or a test tagged `load`. The live tier
runs only `brreg`'s live tests. In CI the collectors are in the test job that takes every module the other jobs do
not name.

To run one collector's tests, and to write one test's golden files again:

```sh
./mvnw verify -pl collectors/moveit -am
./mvnw verify -pl collectors/moveit -am -Dtest=FilesGoldenRunTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dgolden.update=true
```

The parent `collectors/pom.xml` gives the collectors their group, `io.descoped.dc.collectors`, and sets
`maven.deploy.skip`, `maven.install.skip` and `maven.javadoc.skip`. It hands out no dependency, plug-in or argument
of the tests; each collector declares its own. `data-collector-integration-tests` depends on each collector's POM
(`<type>pom</type>`, which brings nothing to its path), so the collector is built before `SdkBoundaryTest` reads it,
also in a parallel build. `data-collector-coverage` depends on each collector in test scope, so its tests count in the
reactor's coverage report.

## Adding a collector

1. Make the folder `collectors/<name>` with a `pom.xml` whose parent is `data-collector-collectors` of the group
   `io.descoped.dc.collectors`, whose artifact is `data-collector-collectors-<name>`, and which sets
   `plugin-boundary.phase`. Its dependencies are test scope, at `${project.version}`:

   ```xml
   <properties>
       <!-- the dependency tree and the effective POM, which PluginBoundary reads in the tests -->
       <plugin-boundary.phase>generate-test-resources</plugin-boundary.phase>
   </properties>

   <dependencies>
       <dependency>
           <groupId>io.descoped.dc</groupId>
           <artifactId>data-collector-testkit-base</artifactId>
           <version>${project.version}</version>
           <scope>test</scope>
       </dependency>
       <dependency>
           <groupId>io.descoped.dc</groupId>
           <artifactId>data-collector-testkit</artifactId>
           <version>${project.version}</version>
           <scope>test</scope>
       </dependency>
       <dependency>
           <groupId>org.junit.jupiter</groupId>
           <artifactId>junit-jupiter</artifactId>
           <version>${junit.version}</version>
           <scope>test</scope>
       </dependency>
   </dependencies>
   ```

   Add a simulator of `simulators/`, a plug-in its texts use or a library its tests need in the same way.
2. Add `<module><name></module>` to `collectors/pom.xml`, the collector's POM (`<type>pom</type>`, test scope) to
   `data-collector-integration-tests/pom.xml`, and the collector (test scope) to `data-collector-coverage/pom.xml`.
3. Write `src/test/java/module-info.java`: `open module io.descoped.dc.collectors.<name>.tests`, requiring
   `io.descoped.dc.testkit` and what else its tests read.
4. Put the texts in `specs`, and add `SpecificationTextsTest` and a boundary test that calls
   `PluginBoundary.assertHeld` with the module's name.
5. Add the recordings or the simulator, the golden runs (each also as a stop and a continue), and the tests of the
   source's other features. Write the golden files with `-Dgolden.update=true` and read them.
6. Write its `README.md` (what it collects, how to run it against its source, what its tests hold, its open questions)
   and add its row to `collectors/README.md`.
7. Add the source's agency or vendor, in lower case, to `DOMAINS` in `SdkBoundaryTest`, so the plug-in API, the
   language and core are held to never name it.

Nothing in the repository names a private person, a customer or a private code base. Data a collector keeps is made
up, or recorded from a public source with what could name a person left out.
