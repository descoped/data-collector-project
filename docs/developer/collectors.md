---
title: "Writing a collector"
description: "How to make a collector: the specifications of one source, with the tests that run them on the kit."
order: 5
---

# Writing a collector

A [collector](../glossary.md#collector) is the [specifications](../glossary.md#specification) of one source, kept in
this repository with the tests that run them against dc. This page shows how to make one, through a made-up collector
of the Acme orders API, for developers who add or change a collector. The collectors there are, and what each one
collects, are listed in [Collectors](../../collectors/README.md). The kit the tests use is in
[The test kit](testkit.md).

## What a collector is

A collector is a Maven module of tests alone, under `collectors/<name>`. It has no main code. Its texts are what an
operator sends to the server in `PUT /tasks`, and its tests run those texts on dc's engine through the test kit,
against a source served on loopback. dc's main code names no collector, and no collector is published.

A collector is for a source the language can collect from. A source the language cannot say needs a
[plug-in](../glossary.md#plug-in) instead, such as a connector, which walks one product in Java
([Writing a plug-in](plugins.md#a-connector)).

The collectors' golden runs are part of dc's proof that it keeps its features. Some features, such as an `oauth` login
or a source's `certificate` line, run in a golden run only in a collector. So removing a collector, or one of its
golden runs, is decided as a change of dc's features.

## The folder of a collector

Everything a reader needs to understand a collector is in its folder. Code that more than one unit's tests need lives
in the test kit or in `simulators/`, never in another collector. The folder of the made-up `acme` collector:

| Path | What it holds |
|---|---|
| `README.md` | what it collects, how to run it against its source, what its tests hold, its open questions |
| `pom.xml` | the artifact `data-collector-collectors-acme` and its test dependencies |
| `specs/` | its texts, each named `<text>-spec.dc`, such as `acme-orders-spec.dc` |
| `module-info.java` | in `src/test/java`: the tests' module, `io.descoped.dc.collectors.acme.tests` |
| `acme/` | in `src/test/java/io/descoped/dc/collectors`: the shared class `Acme`, the boundary test and `SpecificationTextsTest` |
| `acme/<feature>/` | a package of tests for each way the source is read, such as `orders` |
| `acme/simulator/` | its simulator, `AcmeApi`, when it has one |
| `recorded/` | in `src/test/resources`: answers recorded from the source, when it has them |
| `golden/<run>/` | in `src/test/resources`: the golden files of a run, `stream.txt` and often `pages.txt` |
| `documents/` | in `src/test/resources`: an API document a draft test reads, with its notice beside it |

The tests run with the module's folder as their working directory, so they read `specs`, `src/test/resources` and
`target` by relative paths.

A module's name is made of Java identifiers, so the hyphen of a folder is dropped: a folder `acme-shop` gives the
module `io.descoped.dc.collectors.acmeshop.tests`. javac's lint, which the build turns into errors, refuses a part of a
module's name that ends in a digit. A folder `acme2` therefore needs a module name such as
`io.descoped.dc.collectors.acme.tests`, while its packages keep `acme2`.

The real collectors have this shape. Their READMEs, linked from [Collectors](../../collectors/README.md), show each
one's folder, simulator and golden runs.

## The tests' module and the boundary

A collector's tests are a named module on the module path. Its `module-info.java` is `open`, so JUnit reaches the test
classes, and it requires the test kit, which brings the plug-in API, the kit's base and JUnit's API:

```java
open module io.descoped.dc.collectors.acme.tests {

    requires io.descoped.dc.testkit;
}
```

A collector that serves a shared simulator of `simulators/` requires that simulator's module too. One whose simulator
has a test that asks it with the JDK's HTTP client requires `java.net.http`.

A collector takes of dc what a plug-in's tests take: the plug-in API, the test kit (`data-collector-testkit` and
`data-collector-testkit-base`) and the simulators of `simulators/`. It may also take dc's plug-ins in test scope, whose
features its texts use or whose providers its tests call. It takes no other artifact of dc: not core, the server, the
language's modules or `data-collector-testutils`, and never the jar of a module's tests.

Two tests hold that boundary. The collector's own boundary test calls the kit's `PluginBoundary` with the name of its
tests' module:

```java
class AcmeBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.acme.tests");
    }
}
```

`PluginBoundary` reads what the build made: the classes and resources of the tests, the libraries they run with, the
resolved dependency tree (`target/dc-dependencies.json`) and the effective POM (`target/effective-pom.xml`). The
collector's POM writes the two files by setting `plugin-boundary.phase` to `generate-test-resources`. The group
`io.descoped.dc.collectors` is what lets a collector take dc's plug-ins. What it refuses is in
[The SDK](sdk.md#the-boundary).

`SdkBoundaryTest`, in `data-collector-integration-tests`, reads every folder under `collectors/` that has a `pom.xml`.
It fails when a collector has no `src/test/java/module-info.java`, when no test class calls `PluginBoundary`, or when
its built tests are older than their sources. It also holds that the plug-in API, the language and core never name an
agency or vendor of its list `DOMAINS`.

## The texts

The texts in `specs` are what an operator runs. The collector's `SpecificationTextsTest` holds each `.dc` file of the
folder with the kit's `SpecificationTexts` ([The test kit](testkit.md#the-texts-a-module-keeps)):

```java
class SpecificationTextsTest {

    @TestFactory
    Stream<DynamicTest> eachTextIsHeld() {
        return SpecificationTexts.eachIn(Path.of("specs"));
    }
}
```

Each text must be in the formatter's layout, read without an error, print back to the same model and pass dc's check,
as the server checks the body of `PUT /tasks`. It is read in the language of the features dc has, the features of the
plug-ins on the test's path among them. So a text that uses a plug-in's feature needs that plug-in as a test dependency
of the collector. The Acme collector's one text is the orders feed of [Getting started](../user/getting-started.md):

```dc
specification AcmeOrders "Collect the orders of the Acme API" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

The image checks a text as the server does, without the layout and the printing, and runs nothing. From the
collector's folder:

```console
$ docker run --rm --volume "$PWD/specs:/specs:ro" --entrypoint java \
    data-collector:dev @/opt/dc/check.args /specs/acme-orders-spec.dc
/specs/acme-orders-spec.dc: valid
```

To run a text against its real source, send it to a server as the body of `PUT /tasks`, with the task settings and
the parameters it needs. [Getting started](../user/getting-started.md) shows how, and `just run <file> <settings>`
does it against the server of the repository's compose stack. The collector's README says what the source needs
first: an agreement with its owner, a client certificate, a login, settings and secrets, and the operator's bindings
of each credential ([Security](../user/security.md)).

## The source of the tests

No test of a collector reaches its source, except a live test of a public source. A case serves each simulated source
on a loopback host for the origins the texts name, and refuses every other origin
([The test kit](testkit.md#the-sources-a-case-maps)). Each test makes its own instance of the source. A collector's
source is one of three kinds:

- **Recorded answers.** A folder under `src/test/resources/recorded` with a `recording.json` and the files of the
  bodies, read by the kit's `RecordedSource`. A test asserts that the recording had an answer for every request
  (`misses()` is empty). Answers recorded from a real source keep no field that could name a person.
- **A simulator of its own.** A class in the package `simulator` that implements the kit's `SimulatedSource`: the
  origins it answers for, and how it answers an exchange. It is written from the source's public documentation only,
  with made-up data. An issuer of the source's own extends the kit's `OAuthIssuer`.
- **A shared simulator.** A closed source that more than one module's tests need is a module of its own under
  `simulators/` ([The test kit](testkit.md#the-simulators-of-closed-sources)). A simulator that one collector alone
  needs stays in that collector.

The Acme simulator keeps a `ScriptedSource` inside and builds its pages with the kit's `Documents`. It serves seven
made-up orders, three to a page:

```java
public final class AcmeApi implements SimulatedSource {

    static final int ORDERS = 7;
    static final int PAGE_SIZE = 3;

    private final String origin;
    private final ScriptedSource source = new ScriptedSource();

    public AcmeApi(String origin) {
        this.origin = origin;
        source.script(AcmeApi::answer);
    }

    public List<String> requests() {
        return source.lines();
    }

    @Override
    public List<String> origins() {
        return List.of(origin);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        source.serve(exchange);
    }

    static Answer answer(Received request) {
        if (!"/orders".equals(request.path())) {
            return Documents.answer(404, Documents.TEXT, "");
        }
        int page = Integer.parseInt(request.query("page"));
        List<Map<String, Object>> orders = new ArrayList<>();
        for (int n = (page - 1) * PAGE_SIZE + 1;
                n <= Math.min(page * PAGE_SIZE, ORDERS); n++) {
            Map<String, Object> order = new LinkedHashMap<>();
            order.put("id", "A-" + (1000 + n));
            order.put("status", n % 2 == 0 ? "shipped" : "open");
            orders.add(order);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orders", orders);
        body.put("nextPage", page * PAGE_SIZE < ORDERS ? page + 1 : null);
        return Answer.json(Documents.toJson(body));
    }
}
```

A map of more than one entry is a `LinkedHashMap`, so the JSON keeps its order and the golden hashes hold on every JVM.
A simulator of a real source also gets a test of its own, which serves it on the kit's `SourceHost` and asks it for
the answers the golden runs do not reach, such as refusals and unknown ids.

An API document of the provider is kept only under a licence that allows it, with its notice beside it in
`src/test/resources/documents`. Where the terms allow no copy, the collector keeps a document made up in its shape.

A credential a text reads is given to the case as an operator gives it to the server: a setting with `configure`, a
secret with `secrets`, its binding with `bindOrigins` or `bindIssuers`, a certificate bundle with `certificates`, and
a task's parameter with `parameter` ([The test kit](testkit.md#giving-the-worker-what-a-caller-gives-it)). A simulator
whose source keeps time gives the case its clock (`SpecificationCase.clock`), so the time a run carries and the time
of a change a test makes are on one clock.

## Golden runs

A golden run runs a text, unedited, against the collector's source and compares what it published with files kept in
`src/test/resources/golden/<run>`: `stream.txt` holds the [topic](../glossary.md#topic) and `pages.txt` its page topic.
How the files are written and compared is in [The test kit](testkit.md#golden-files). The collector's shared class
reads its texts and compares a topic with its file:

```java
public final class Acme {

    public static final String ORIGIN = "https://api.example.com";
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    private Acme() {
    }

    public static String spec(String name) {
        try {
            return Files.readString(Path.of("specs", name + "-spec.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void assertGolden(SpecificationCase engineCase,
            String topic, String spec, String file)
            throws InterruptedException {
        String stream = StreamSnapshot.read(engineCase.store(), topic);
        Path golden = GOLDEN.resolve(spec).resolve(file);
        StreamSnapshot.assertGolden(stream, golden);
    }
}
```

A golden run also asserts the requests the source got. Most golden runs run a second time as a stop and a continue on
one store: a first run stopped by the task's limit (`limit(n)`), and a second that [resumes](../glossary.md#resume)
(`noLimit()`). Both runs together must give the same golden files as one run that never stopped:

```java
@Test
@Timeout(120)
void ordersStopAndContinue() throws Exception {
    AcmeApi api = new AcmeApi(Acme.ORIGIN);
    try (SpecificationCase engineCase = SpecificationCase.open().serve(api)) {
        engineCase.limit(4).run(Acme.spec(SPEC));
        List<String> first = api.requests();
        engineCase.noLimit().run(Acme.spec(SPEC)).assertCompleted();
        List<String> all = api.requests();
        assertEquals(List.of(page(1), page(2)), first);
        assertEquals(List.of(page(2), page(3)),
                all.subList(first.size(), all.size()));
        Acme.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
        Acme.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
    }
}
```

The limit of four orders stops the first run within page 2, so the second run asks for page 2 again and skips the
order it already wrote. A golden folder is named by the specification, or by the run when one text has more than one
run. `-Dgolden.update=true` writes the files again after a deliberate change, and a pull request that changes a golden
file shows the difference and says why.

## Tests by feature

Beside its golden runs, a collector tests what its source needs, each in the package of its feature:

- **A dry run of a page.** One page tried against a recorded answer, held to the entries, stores and page mark its
  golden run published ([The test kit](testkit.md#one-page-without-a-run)).
- **The queries of a text.** The queries of a feed pinned on a scripted answer of its shape.
- **A draft beside the text.** A draft from the source's API document, run against the simulator beside the
  collector's own text, with their positions compared. The reader is found as dc finds it, with the kit's
  `PluginCheck.provider(ApiDocumentReader.class, module)` ([Drafts](../user/drafts.md)).
- **What a credential reaches.** A bearer token that never reaches the file host a download is redirected to.
- **The host limiter.** A `429` within `data.collector.http.retry-after.max` waited out, and one past it failing the
  run, which the next run resumes.
- **An engine observer.** A collector may provide an engine observer in its tests' `module-info.java`, and dc finds it
  as it finds a deployment's.

## Live tests

A test asks a real source only when the source is public. A source that needs an agreement or a login is never asked:
its collector's tests run against a simulator only. A live test is tagged `@Tag("live")`, and its case allows real
requests (`SpecificationCase.open().allowRealRequests()`). The build's live tier runs only those tests
([The build](build.md#live-tests)). The one collector of a public register has them, and
[its README](../../collectors/brreg/README.md) says what they run.

## How the tests run

A collector's tests run in the [test tiers](build.md#test-tiers) as every module's do. The fast and the full tier run
the same tests of a collector, since no collector has a made-up suite or a test tagged `load`. To run one collector's
tests, and to write one test's golden files again:

```sh
./mvnw verify -pl collectors/acme -am
./mvnw verify -pl collectors/acme -am -Dtest=OrdersGoldenRunTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dgolden.update=true
```

The parent `collectors/pom.xml` gives the collectors their group, `io.descoped.dc.collectors`, and sets
`maven.deploy.skip`, `maven.install.skip` and `maven.javadoc.skip`. It hands out no dependency, plug-in or test
argument; each collector declares its own. `data-collector-integration-tests` depends on each collector's POM
(`<type>pom</type>`, which brings nothing to its path), so the collector is built before `SdkBoundaryTest` reads it.
`data-collector-coverage` depends on each collector in test scope, so its tests count in the reactor's coverage.

## Adding a collector

1. Make the folder `collectors/<name>` with a `pom.xml` whose parent is `data-collector-collectors` and whose artifact
   is `data-collector-collectors-<name>`. It sets `plugin-boundary.phase`, and its dependencies are test scope at
   `${project.version}`:

   ```xml
   <properties>
       <!-- the dependency tree and the effective POM, which PluginBoundary reads -->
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

   Add a simulator of `simulators/`, a plug-in its texts use, or a library its tests need in the same way.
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
   language and core never name it.

Nothing in the repository names a private person, a customer or a private code base. Data a collector keeps is made
up, or recorded from a public source with what could name a person left out.
