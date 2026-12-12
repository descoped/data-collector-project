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
            {"groupId": "org.example", "artifactId": "plugin", "children": [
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
                      <groupId>io.descoped.dc</groupId><artifactId>data-collector-simulators</artifactId>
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
                "io.descoped.dc.core.engine.ModelEngine io/descoped/dc/testkitx/Near");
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
                "test-classes/org/example/LanguageTest.class names io.descoped.dc.core.engine.ModelEngine",
                "test-classes/META-INF/services/io.descoped.dc.core.query.Hidden names io.descoped.dc.core.query.Hidden",
                "test-classes/org/example/Reach.class names io.descoped.dc.testkit.engine.CaseEngine",
                "test-classes/org/example/Reach.class names io.descoped.dc.testkit.http.LoopbackServer",
                "test-classes/org/example/Reach.class names io.descoped.dc.api.model.core.Fields",
                "the build depends on data-collector-core in scope test",
                "the build has data-collector-dsl through library",
                "project/build/plugins/plugin/dependencies/dependency is data-collector-testutils",
                "additionalClasspathDependency is data-collector-simulators",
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
        Files.createDirectories(build.resolve("classes"));
        Files.createDirectories(build.resolve("test-classes"));
        write(build.resolve(PluginBoundary.EFFECTIVE_POM), POM.formatted(pom));
        write(build.resolve(PluginBoundary.DEPENDENCIES), TREE.formatted(tree));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
