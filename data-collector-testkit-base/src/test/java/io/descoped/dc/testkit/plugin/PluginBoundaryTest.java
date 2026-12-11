package io.descoped.dc.testkit.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

        AssertionFailedError failed = assertThrows(AssertionFailedError.class,
                () -> PluginBoundary.assertHeld(MODULE, build));

        String message = failed.getMessage();
        for (String expected : List.of(
                "classes/org/example/Language.class names io.descoped.dc.api.internal.Providers",
                "classes/org/example/Language.class names io.descoped.dc.testkit.simulator.SourceHost",
                "test-classes/org/example/LanguageTest.class names io.descoped.dc.testkitx.Near",
                "test-classes/org/example/LanguageTest.class names io.descoped.dc.core.engine.ModelEngine",
                "test-classes/META-INF/services/io.descoped.dc.core.query.Hidden names io.descoped.dc.core.query.Hidden",
                "the build depends on data-collector-core in scope test",
                "the build has data-collector-dsl through library",
                "project/build/plugins/plugin/dependencies/dependency is data-collector-testutils",
                "additionalClasspathDependency is data-collector-simulators",
                "additionalClasspathElement is ../../data-collector-core/target/classes",
                "project/profiles/profile/dependencies/dependency is data-collector-core in scope test")) {
            assertTrue(message.contains(expected), () -> expected + " in " + message);
        }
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
