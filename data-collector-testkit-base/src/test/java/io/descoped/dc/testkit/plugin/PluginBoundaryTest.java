package io.descoped.dc.testkit.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The boundary a plug-in's test holds, read from a build laid out here: a module of the test that is not dc's stands
 * for the plug-in, so its packages are the plug-in's own.
 */
class PluginBoundaryTest {

    static final String MODULE = "org.junit.jupiter.api";

    static final String POM = """
            <project>
              <dependencyManagement><dependencies>
                <dependency><groupId>io.descoped.dc</groupId><artifactId>data-collector-core</artifactId></dependency>
              </dependencies></dependencyManagement>
              <dependencies>
                <dependency><groupId>io.descoped.dc</groupId><artifactId>data-collector-api</artifactId>
                  <scope>provided</scope></dependency>
                <dependency><groupId>io.descoped.dc</groupId><artifactId>data-collector-testkit</artifactId>
                  <scope>test</scope></dependency>
              </dependencies>
              %s
            </project>
            """;

    static final String TREE = """
            {"groupId": "%s", "artifactId": "plugin", "children": [
              {"groupId": "io.descoped.dc", "artifactId": "data-collector-api", "scope": "provided", "children": []},
              {"groupId": "io.descoped.dc", "artifactId": "data-collector-testkit", "scope": "test", "children": [
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-core", "scope": "test", "children": []}
              ]}%s
            ]}
            """;

    @Test
    void aPlugInThatTakesTheApiAndTheKitAloneHoldsIt(@TempDir Path build) throws IOException {
        layOut(build, "", "");
        write(build.resolve("classes/org/example/Language.class"), "io/descoped/dc/api/query/QueryLanguage");
        write(build.resolve("classes/META-INF/services/io.descoped.dc.api.query.QueryLanguage"),
                "io.descoped.dc.api.query.QueryLanguage org.junit.jupiter.api.Test");
        write(build.resolve("test-classes/org/example/LanguageTest.class"),
                "io/descoped/dc/testkit/plugin/PluginCheck io.descoped.dc.testkit.contract.QueryLanguageContract");

        PluginBoundary.assertHeld(MODULE, build);
    }

    @Test
    void whatItTakesOfDcBeyondTheApiAndTheKitIsReported(@TempDir Path build) throws IOException {
        layOut(build, """
                <build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>
                  <dependencies><dependency><groupId>io.descoped.dc</groupId>
                    <artifactId>data-collector-testutils</artifactId></dependency></dependencies>
                  <configuration>
                    <additionalClasspathDependencies><additionalClasspathDependency>
                      <groupId>io.descoped.dc</groupId><artifactId>data-collector-server</artifactId>
                    </additionalClasspathDependency></additionalClasspathDependencies>
                    <additionalClasspathElements><additionalClasspathElement>../../data-collector-core/target/classes
                    </additionalClasspathElement></additionalClasspathElements>
                  </configuration>
                </plugin></plugins></build>
                <profiles><profile><dependencies><dependency><groupId>io.descoped.dc</groupId>
                  <artifactId>data-collector-core</artifactId><scope>test</scope></dependency></dependencies></profile>
                </profiles>
                """, """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-core", "scope": "test", "children": []},
                {"groupId": "org.example", "artifactId": "library", "scope": "compile", "children": [
                  {"groupId": "io.descoped.dc", "artifactId": "data-collector-dsl", "scope": "compile", "children": []}
                ]}
                """);
        write(build.resolve("classes/org/example/Language.class"),
                "io/descoped/dc/api/internal/Providers io/descoped/dc/testkit/simulator/SourceHost");
        write(build.resolve("test-classes/org/example/LanguageTest.class"),
                "io.descoped.dc.core.engine.RequestSender io/descoped/dc/testkitx/Near");
        write(build.resolve("test-classes/META-INF/services/io.descoped.dc.core.query.Hidden"), "");
        write(build.resolve("test-classes/org/example/Reach.class"),
                "io.descoped.dc.testkit.engine.CaseEngine io/descoped/dc/testkit/http/LoopbackServer"
                        + " io/descoped/dc/api/model/core/Fields");

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));

        String message = failed.getMessage();
        for (String expected : List.of(
                "classes/org/example/Language.class names io.descoped.dc.api.internal.Providers",
                "classes/org/example/Language.class names io.descoped.dc.testkit.simulator.SourceHost",
                "test-classes/org/example/LanguageTest.class names io.descoped.dc.testkitx.Near",
                "test-classes/org/example/LanguageTest.class names io.descoped.dc.core.engine.RequestSender",
                "test-classes/META-INF/services/io.descoped.dc.core.query.Hidden names io.descoped.dc.core.query.Hidden",
                "test-classes/org/example/Reach.class names io.descoped.dc.testkit.engine.CaseEngine",
                "test-classes/org/example/Reach.class names io.descoped.dc.testkit.http.LoopbackServer",
                "test-classes/org/example/Reach.class names io.descoped.dc.api.model.core.Fields",
                "the build depends on data-collector-core in scope test",
                "the build has data-collector-dsl through library",
                "project/build/plugins/plugin/dependencies/dependency is data-collector-testutils",
                "additionalClasspathDependency is data-collector-server",
                "additionalClasspathElement is ../../data-collector-core/target/classes",
                "project/profiles/profile/dependencies/dependency is data-collector-core in scope test")) {
            assertTrue(message.contains(expected), () -> expected + " in " + message);
        }
    }

    // the arguments of a JVM or a compiler change no module of dc but the plug-in's own, give none but the API and
    // the kit, and put no artifact of dc on a path
    @Test
    void anArgumentThatReachesIntoDcIsReported(@TempDir Path build) throws IOException {
        String own = "io.descoped.dc.example";
        layOut(build, """
                <build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId><configuration><argLine>
                  @{argLine} --enable-preview --enable-native-access=io.descoped.safe
                  --add-exports io.descoped.dc.api/io.descoped.dc.api.internal=ALL-UNNAMED
                  --add-opens=io.descoped.dc.core/io.descoped.dc.core.engine=ALL-UNNAMED
                  --add-reads io.descoped.dc.example=io.descoped.dc.core
                  --patch-module io.descoped.dc.core=target/test-classes
                  --add-modules io.descoped.dc.server
                  --module-path /m2/io/descoped/dc/data-collector-core/4.0.0/data-collector-core-4.0.0.jar
                  -cp ../data-collector-server/target/classes
                  --add-opens io.descoped.dc.example/io.descoped.dc.example.lines=io.descoped.dc.core
                  --add-reads io.descoped.dc.example=io.descoped.dc.api,io.descoped.dc.testkit
                  --patch-module io.descoped.dc.example=target/test-classes
                </argLine><environmentVariables>
                  <JDK_JAVA_OPTIONS>--add-opens io.descoped.dc.testkit/io.descoped.dc.testkit.engine=ALL-UNNAMED</JDK_JAVA_OPTIONS>
                  <JAVA_TOOL_OPTIONS>--add-modules io.descoped.dc.core</JAVA_TOOL_OPTIONS>
                </environmentVariables></configuration></plugin>
                <plugin><artifactId>maven-compiler-plugin</artifactId><configuration><compilerArgs>
                  <arg>--add-exports=io.descoped.dc.dsl/io.descoped.dc.dsl.core=io.descoped.dc.example</arg>
                </compilerArgs></configuration></plugin></plugins></build>
                """, "");

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        List<String> refused = PluginBoundary.arguments("""
                --add-opens io.descoped.dc.example/io.descoped.dc.example.lines=io.descoped.dc.core
                --add-reads io.descoped.dc.example=io.descoped.dc.api,io.descoped.dc.testkit
                --patch-module io.descoped.dc.example=target/test-classes --enable-native-access=io.descoped.safe
                """, own);

        assertEquals(List.of(), refused, "the plug-in's own module is the one allowed");
        String message = failed.getMessage();
        for (String expected : List.of(
                "argLine changes a module of dc: --add-exports io.descoped.dc.api/io.descoped.dc.api.internal",
                "argLine changes a module of dc: --add-opens io.descoped.dc.core/io.descoped.dc.core.engine",
                "argLine changes a module of dc: --add-reads io.descoped.dc.example=io.descoped.dc.core",
                "argLine changes a module of dc: --patch-module io.descoped.dc.core=target/test-classes",
                "argLine gives a module of dc: --add-modules io.descoped.dc.server",
                "argLine puts dc on a path: --module-path /m2/io/descoped/dc/data-collector-core",
                "argLine puts dc on a path: -cp ../data-collector-server/target/classes",
                "arg changes a module of dc: --add-exports io.descoped.dc.dsl/io.descoped.dc.dsl.core",
                "JDK_JAVA_OPTIONS changes a module of dc: --add-opens io.descoped.dc.testkit/io.descoped.dc.testkit.engine",
                "JAVA_TOOL_OPTIONS gives a module of dc: --add-modules io.descoped.dc.core")) {
            assertTrue(message.contains(expected), () -> expected + " in " + message);
        }
        assertEquals(List.of("gives a module of dc: --add-reads io.descoped.dc.example=io.descoped.dc.core"),
                PluginBoundary.arguments("--add-reads io.descoped.dc.example=io.descoped.dc.core", own));
    }

    // the exports of a module are read from its descriptor: the base's own exported packages, and none of a package it
    // does not export or of a module the test does not have
    @Test
    void theKitsExportedPackagesAreReadFromItsDescriptor() {
        assertTrue(PluginBoundary.exported("io.descoped.dc.testkit.base").contains("io.descoped.dc.testkit.contract"));
        assertFalse(PluginBoundary.exported("io.descoped.dc.testkit.base").contains("io.descoped.dc.testkit.http"));
        assertTrue(PluginBoundary.exported("io.descoped.dc.api").contains("io.descoped.dc.api.query"));
        assertFalse(PluginBoundary.exported("io.descoped.dc.api").contains("io.descoped.dc.api.internal"));
        assertEquals(Set.of(), PluginBoundary.exported("org.example.none"));
    }

    // a build of several projects writes the effective POM of each: the plug-in's is the one the tree is of
    @Test
    void aBuildOfSeveralProjectsIsReadForThePlugInsOwnPom(@TempDir Path build) throws IOException {
        layOut(build, "", "");
        String plugin = POM.formatted("").replace("<project>",
                "<project><groupId>org.example</groupId><artifactId>plugin</artifactId>");
        write(build.resolve(PluginBoundary.EFFECTIVE_POM), "<projects><project><groupId>org.example</groupId>"
                + "<artifactId>other</artifactId><dependencies><dependency><groupId>io.descoped.dc</groupId>"
                + "<artifactId>data-collector-core</artifactId></dependency></dependencies></project>" + plugin
                + "</projects>");

        PluginBoundary.assertHeld(MODULE, build);
    }

    // a module without main code, a collector's, is its tests' module: its build has no classes and its tests a
    // descriptor of their own, and what its tests name is held as a plug-in's tests' is; a build without classes or
    // such a descriptor is not made
    @Test
    void aModuleWithoutMainCodeIsHeldOnItsTests(@TempDir Path build) throws IOException {
        layOut(build, "", "");
        Files.delete(build.resolve("classes"));
        AssertionFailedError unmade = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        assertTrue(unmade.getMessage().contains("the build has not made it"), unmade::getMessage);

        write(build.resolve("test-classes/module-info.class"), "module org.example.collector.tests");
        write(build.resolve("test-classes/org/example/CollectorTest.class"),
                "io/descoped/dc/testkit/key/TestKey io.descoped.dc.testkit.simulator.ScriptedSource");

        PluginBoundary.assertHeld(MODULE, build);

        write(build.resolve("test-classes/org/example/Reach.class"), "io/descoped/dc/core/executor/Worker");
        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        assertTrue(failed.getMessage().contains(
                "test-classes/org/example/Reach.class names io.descoped.dc.core.executor.Worker"), failed::getMessage);
    }

    // an artifact of dc is known by its group in a repository of Maven, and in dc's reactor by the POM beside what a
    // module built, of dc's groups by its own group or its parent's, whatever the module's folder is called; a build of
    // another group is not dc's, nor a folder no module built
    @Test
    void anArtifactOfDcIsKnownByItsGroupInARepositoryAndInDcsReactor(@TempDir Path folder) throws IOException {
        assertTrue(PluginBoundary.dc(Path.of("/m2/io/descoped/dc/data-collector-simulator-graph/4.0.0"
                + "/data-collector-simulator-graph-4.0.0.jar")));
        assertTrue(PluginBoundary.dc(Path.of("/m2/io/descoped/dc/collectors/moveit/4.0.0/moveit-4.0.0-tests.jar")));
        assertFalse(PluginBoundary.dc(Path.of("/m2/org/example/lines/1.0/lines-1.0.jar")));

        Path dc = folder.resolve("dc");
        write(dc.resolve("simulators/graph/pom.xml"), "<project><parent><groupId>io.descoped.dc</groupId>"
                + "<artifactId>data-collector-project</artifactId></parent><artifactId>graph</artifactId></project>");
        write(dc.resolve("plugins/query-css/pom.xml"), "<project><groupId>io.descoped.dc</groupId>"
                + "<artifactId>query-css</artifactId></project>");
        write(dc.resolve("collectors/moveit/pom.xml"), "<project><parent><groupId>io.descoped.dc.collectors</groupId>"
                + "</parent><artifactId>moveit</artifactId></project>");
        Path other = folder.resolve("other");
        write(other.resolve("pom.xml"), "<project><parent><groupId>io.descoped.dc</groupId></parent>"
                + "<groupId>org.example</groupId><artifactId>lines</artifactId></project>");
        assertTrue(PluginBoundary.dc(dc.resolve("simulators/graph/target/classes")));
        assertTrue(PluginBoundary.dc(dc.resolve("plugins/query-css/target/query-css-4.0.0.jar")));
        assertTrue(PluginBoundary.dc(dc.resolve("collectors/moveit/target/test-classes")));
        assertFalse(PluginBoundary.dc(dc.resolve("simulators/graph/src/main/java")));
        assertFalse(PluginBoundary.dc(other.resolve("target/classes")));
        assertFalse(PluginBoundary.dc(folder.resolve("unbuilt/target/classes")));

        // a path is dc's by what it holds too (the test's folder lies in dc's build, whose name says dc)
        assertEquals(List.of("puts dc on a path: -cp " + dc.resolve("simulators/graph/target/classes")),
                PluginBoundary.arguments("-cp " + dc.resolve("simulators/graph/target/classes"), MODULE));
    }

    // a plug-in's tests may run against dc's simulators of closed sources: name their classes, depend on them in test
    // scope and add their modules; the plug-in's own classes may not, nor may it depend on them beyond its tests
    @Test
    void thePlugInsTestsMayUseDcsSimulators(@TempDir Path build) throws IOException {
        layOut(build, """
                <dependencies><dependency><groupId>io.descoped.dc</groupId>
                  <artifactId>data-collector-simulator-graph</artifactId><scope>test</scope></dependency>
                </dependencies>
                """, """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-simulator-graph", "scope": "test",
                 "type": "jar", "classifier": "", "children": [
                  {"groupId": "io.descoped.dc", "artifactId": "data-collector-testkit-base", "scope": "test",
                   "children": []}
                ]}
                """);
        write(build.resolve("test-classes/org/example/TenantTest.class"),
                "io/descoped/dc/simulator/graph/GraphTenant io.descoped.dc.simulator.entra.EntraIssuer");

        PluginBoundary.assertHeld(MODULE, build);
        assertEquals(List.of(), PluginBoundary.arguments(
                "--add-modules io.descoped.dc.simulator.graph,io.descoped.dc.simulator.entra", MODULE));

        write(build.resolve("classes/org/example/Language.class"), "io/descoped/dc/simulator/graph/GraphTenant");
        write(build.resolve(PluginBoundary.DEPENDENCIES), TREE.formatted("org.example", """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-simulator-graph", "scope": "compile",
                 "children": []}
                """));
        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        assertTrue(failed.getMessage().contains(
                "classes/org/example/Language.class names io.descoped.dc.simulator.graph.GraphTenant"),
                failed::getMessage);
        assertTrue(failed.getMessage().contains(
                "the build depends on data-collector-simulator-graph in scope compile"), failed::getMessage);
    }

    // no build depends on the jar of a module's tests: what a test of dc's needs of another's is in the kit or a
    // simulator
    @Test
    void aJarOfAModulesTestsIsRefused(@TempDir Path build) throws IOException {
        layOut(build, """
                <dependencies><dependency><groupId>io.descoped.dc</groupId>
                  <artifactId>data-collector-testkit-base</artifactId><type>test-jar</type><scope>test</scope>
                </dependency></dependencies>
                """, """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-simulator-graph", "scope": "test",
                 "type": "jar", "classifier": "tests", "children": []}
                """);

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));

        assertTrue(failed.getMessage().contains("the build depends on the tests of data-collector-simulator-graph"),
                failed::getMessage);
        assertTrue(failed.getMessage().contains("project/dependencies/dependency is the tests of"
                + " data-collector-testkit-base"), failed::getMessage);
    }

    // a collector, of the group io.descoped.dc.collectors, runs its texts with dc's plug-ins: it may depend on them in
    // test scope and add their modules; a plug-in may not, and a collector takes no more of dc's SDK than a plug-in
    @Test
    void aCollectorsTestsMayUseDcsPlugIns(@TempDir Path build) throws IOException {
        String pom = """
                <dependencies><dependency><groupId>io.descoped.dc</groupId>
                  <artifactId>data-collector-apidoc-openapi</artifactId><scope>test</scope></dependency>
                </dependencies>
                """;
        String tree = """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-apidoc-openapi", "scope": "test",
                 "children": []},
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-query-css", "scope": "test",
                 "children": []}
                """;
        layOut(build, "io.descoped.dc.collectors", pom, tree);

        PluginBoundary.assertHeld(MODULE, build);
        assertEquals(List.of(), PluginBoundary.arguments("--add-modules io.descoped.dc.apidoc.openapi", MODULE, true));

        layOut(build, "org.example", pom, tree);
        AssertionFailedError plugIn = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        assertTrue(plugIn.getMessage().contains("the build depends on data-collector-apidoc-openapi in scope test"),
                plugIn::getMessage);
        assertTrue(plugIn.getMessage().contains("project/dependencies/dependency is data-collector-apidoc-openapi"),
                plugIn::getMessage);
        assertEquals(List.of("gives a module of dc: --add-modules io.descoped.dc.apidoc.openapi"),
                PluginBoundary.arguments("--add-modules io.descoped.dc.apidoc.openapi", MODULE));

        layOut(build, "io.descoped.dc.collectors", "", """
                ,
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-core", "scope": "test", "children": []},
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-server", "scope": "test", "children": []},
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-testutils", "scope": "test",
                 "children": []},
                {"groupId": "io.descoped.dc", "artifactId": "data-collector-dsl", "scope": "test", "children": []}
                """);
        AssertionFailedError collector = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));
        for (String artifact : List.of("core", "server", "testutils", "dsl")) {
            assertTrue(collector.getMessage().contains("the build depends on data-collector-" + artifact
                    + " in scope test"), collector::getMessage);
        }
        assertEquals(List.of("gives a module of dc: --add-modules io.descoped.dc.core"),
                PluginBoundary.arguments("--add-modules io.descoped.dc.core", MODULE, true));
    }

    @Test
    void aBuildWithoutTheClassesOfItsTestsIsRefused(@TempDir Path build) throws IOException {
        layOut(build, "", "");
        Files.delete(build.resolve("test-classes"));

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));

        assertTrue(failed.getMessage().contains("test-classes"), failed::getMessage);
    }

    @Test
    void aBuildWithoutItsFilesIsRefused(@TempDir Path build) throws IOException {
        Files.createDirectories(build.resolve("classes"));
        Files.createDirectories(build.resolve("test-classes"));

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));

        assertTrue(failed.getMessage().contains(PluginBoundary.DEPENDENCIES), failed::getMessage);
    }

    private static void layOut(Path build, String pom, String tree) throws IOException {
        layOut(build, "org.example", pom, tree);
    }

    private static void layOut(Path build, String group, String pom, String tree) throws IOException {
        Files.createDirectories(build.resolve("classes"));
        Files.createDirectories(build.resolve("test-classes"));
        write(build.resolve(PluginBoundary.EFFECTIVE_POM), POM.formatted(pom));
        write(build.resolve(PluginBoundary.DEPENDENCIES), TREE.formatted(group, tree));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
