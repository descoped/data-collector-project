package io.descoped.dc.server.plugins;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server and the check of specification files, each started in a JVM of its own with the arguments the image starts
 * them with ({@code docker/java.args}, {@code docker/check.args}), the test's module path and class path in place of the
 * image's, and a folder of plug-ins: what is installed is used, and a plug-in that cannot be stops the start.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class PluginServerTest {

    static final String TOKEN = "plug-in-test-token-of-32-characters";
    private static final Pattern LISTENING = Pattern.compile("Listening on 127\\.0\\.0\\.1:(\\d+)");
    // a full JDK has incubator modules, which --add-modules ALL-SYSTEM resolves too and warns of; the image's runtime
    // has none
    private static final String INCUBATOR = "WARNING: Using incubator modules";

    // what is on the test's class path and not on the server's
    private static final List<String> TEST_ONLY = List.of("data-collector-testutils", "junit", "surefire",
            "test-classes", "opentest4j", "apiguardian");

    private final Path work = PluginJars.directory("server");
    private final Path plugins = work.resolve("plugins");
    private final List<Process> processes = new ArrayList<>();

    @AfterEach
    void stopWhatWasStarted() throws InterruptedException {
        for (Process process : processes) {
            process.destroy();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
            }
        }
    }

    // java as the image runs it, with the arguments of the file, the properties and the program's arguments
    private Process java(String argumentsFile, Map<String, String> properties, Path output, String... arguments)
            throws IOException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java")
                .toString(), "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir")));
        for (String line : Files.readAllLines(Path.of("docker", argumentsFile))) {
            if (line.startsWith("-XX:")) {
                continue; // options of the JVM on Linux
            }
            if (line.startsWith("--module-path ")) {
                command.addAll(List.of("--module-path", PluginJars.modulePath()));
            } else if (line.startsWith("--class-path ")) {
                command.addAll(List.of("--class-path", classPath()));
            } else {
                if (line.startsWith("--module ")) {
                    properties.forEach((key, value) -> command.add("-D" + key + "=" + value));
                }
                command.addAll(List.of(line.split(" ")));
            }
        }
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(work.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        // no configuration but the test's: not the DC_ variables of whoever runs the build
        builder.environment().keySet().removeIf(name -> name.startsWith("DC_"));
        Process process = builder.start();
        processes.add(process);
        return process;
    }

    private static String classPath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .filter(entry -> TEST_ONLY.stream().noneMatch(entry::contains))
                .collect(Collectors.joining(File.pathSeparator));
    }

    // the server's configuration, its bearer token a secret file read with the provider mounted
    private Map<String, String> configuration(Map<String, String> more) throws IOException {
        Path secrets = Files.createDirectories(work.resolve("secrets"));
        Files.writeString(secrets.resolve("bearer-token"), TOKEN);
        Map<String, String> properties = new java.util.LinkedHashMap<>(Map.of(
                Plugins.DIRECTORY, plugins.toString(),
                "data.collector.server.host", "127.0.0.1",
                "data.collector.server.port", "0",
                "data.collector.server.authentication.secrets.provider", "mounted",
                "data.collector.server.authentication.secrets.mounted.directory", secrets.toString(),
                "data.collector.server.authentication.bearer.secret", "bearer-token",
                "data.collector.integrityCheck.database.location", work.resolve("lmdb").toString(),
                "probe.dir", work.toString()));
        properties.putAll(more);
        return properties;
    }

    private static String read(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // what the check printed, without the JDK's warning and its note of the options of JDK_JAVA_OPTIONS
    private static String printed(Path output) {
        return read(output).lines()
                .filter(line -> !line.startsWith(INCUBATOR) && !line.startsWith("NOTE: Picked up"))
                .map(line -> line + System.lineSeparator())
                .collect(Collectors.joining());
    }

    private static void await(String what, Supplier<Boolean> done, Supplier<String> otherwise)
            throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!done.get()) {
            assertTrue(System.nanoTime() - end < 0, () -> "no " + what + ": " + otherwise.get());
            Thread.sleep(50);
        }
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
            throws IOException, InterruptedException {
        return client.send(request.header("Authorization", "Bearer " + TOKEN).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void everyPlugIn() {
        Sources.words(plugins.resolve("words").resolve("words.jar"), "words", "words");
        for (String version : List.of("1", "2")) {
            Path folder = plugins.resolve("v" + version);
            Path library = Sources.library(folder.resolve("shared.jar"), version);
            Sources.functions(folder.resolve("plugin.jar"), "versioned" + version, "v" + version,
                    "shared.Library.version()", "", "requires shared;", library);
        }
        Sources.everyOtherKind(plugins.resolve("probe").resolve("probe.jar"));
    }

    @Test
    void thatTheServerListsAndUsesWhatItsPlugInsGive() throws IOException, InterruptedException {
        everyPlugIn();
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer source = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        source.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("x-mark"));
            byte[] body = "alpha beta gamma".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, body.length);
            try (exchange) {
                exchange.getResponseBody().write(body);
            }
        });
        source.start();
        Path output = work.resolve("server.log");
        try (HttpClient client = HttpClient.newHttpClient()) {
            Process server = java("java.args", configuration(Map.of()), output);
            await("server", () -> LISTENING.matcher(read(output)).find() || !server.isAlive(), () -> read(output));
            Matcher listening = LISTENING.matcher(read(output));
            assertTrue(listening.find(), () -> read(output));
            String base = "http://127.0.0.1:" + listening.group(1);

            HttpResponse<String> language = send(client, HttpRequest.newBuilder(URI.create(base + "/language")));
            assertEquals(200, language.statusCode());
            for (String feature : List.of("words", "v1", "v2", "mark", "canned")) {
                assertTrue(language.body().contains("/language/" + feature + "/1"), language.body());
                assertEquals(200, send(client, HttpRequest.newBuilder(URI.create(base + "/language/" + feature
                        + "/1"))).statusCode(), feature);
            }

            String specification = """
                    specification PLUGINS "plug-ins" {
                      uses api 1, words 1, v1 1, v2 1, mark 1, canned 1
                      topic "plug-ins"
                      parameter base = "http://localhost:9"

                      source "${base}" {
                      }

                      get start "/list?a=${v1.version()}&b=${v2.version()}" {
                        signed by mark.header()
                        items words 'all' key words 'all' {
                          store entry
                        }
                        call other()
                      }

                      get other "/other" {
                        fetch with canned()
                        process "probe"
                      }
                    }
                    """;
            HttpResponse<String> task = send(client, HttpRequest.newBuilder(URI.create(base + "/tasks?base="
                            + URLEncoder.encode("http://127.0.0.1:" + source.getAddress().getPort(),
                            StandardCharsets.UTF_8)))
                    .header("Content-Type", "text/plain; charset=utf-8")
                    .PUT(HttpRequest.BodyPublishers.ofString(specification)));
            assertTrue(task.statusCode() < 300, () -> task.statusCode() + " " + task.body() + read(output));

            Path run = work.resolve("run");
            await("end of the run", () -> Files.exists(run), () -> read(output));
            assertEquals("COMPLETED", read(run), () -> read(output));
            // the functions of two plug-ins, each with its own version of the library, and the signer of a third
            assertEquals(List.of("/list?a=1&b=2 signed"), requests);
            // the processor read what the fetcher gave
            assertEquals("from-the-fetcher", read(work.resolve("processed")));
        } finally {
            source.stop(0);
        }
    }

    @Test
    void thatTheServerOpensTheStoresOfAPlugIn() throws IOException, InterruptedException {
        Sources.everyOtherKind(plugins.resolve("probe").resolve("probe.jar"));
        for (Map.Entry<String, String> store : Map.of(
                "data.collector.content.store", "the content store of the plug-in was opened",
                "data.collector.limits.store", "the store of host state of the plug-in was opened").entrySet()) {
            Path output = work.resolve(store.getKey() + ".log");
            Process server = java("java.args", configuration(Map.of(store.getKey(), "probe")), output);
            assertTrue(server.waitFor(60, TimeUnit.SECONDS), () -> read(output));
            assertTrue(read(output).contains(store.getValue()), () -> read(output));
        }
    }

    @Test
    void thatAPlugInThatCannotBeInstalledStopsTheStart() throws IOException, InterruptedException {
        Sources.functions(plugins.resolve("good").resolve("plugin.jar"), "good", "good");
        Sources.functions(plugins.resolve("wrong").resolve("plugin.jar"), "wrong", "wrong", "\"\"",
                "throw new IllegalStateException(\"" + PluginsTest.SECRET + "\");", "");
        Path output = work.resolve("server.log");

        Process server = java("java.args", configuration(Map.of()), output);

        assertTrue(server.waitFor(60, TimeUnit.SECONDS), () -> read(output));
        assertNotEquals(0, server.exitValue());
        String printed = read(output);
        assertTrue(printed.contains("Plug-in 'wrong': the provider of functions wrong.Functions cannot be made"),
                printed);
        assertFalse(printed.contains(PluginsTest.SECRET), printed);
        assertFalse(printed.contains("Listening on"), printed);
    }

    // the plug-in CI mounts on the images, built as its job builds it, and the file it checks with it
    @Test
    void thatTheCheckReadsASpecificationWithThePlugInsOfTheServer() throws IOException, InterruptedException {
        Path source = Path.of("src", "test", "resources", "image-plugin").toAbsolutePath();
        PluginJars.jar(plugins.resolve("probe").resolve("probe.jar"), Map.of(
                "module-info.java", Files.readString(source.resolve("module-info.java")),
                "ci/probe/Probe.java", Files.readString(source.resolve("ci/probe/Probe.java"))));
        String file = source.resolve("probe.dc").toString();
        Path with = work.resolve("with.log");
        Path without = work.resolve("without.log");

        Process installed = java("check.args", Map.of(Plugins.DIRECTORY, plugins.toString()), with, file);
        assertTrue(installed.waitFor(60, TimeUnit.SECONDS), () -> read(with));
        assertEquals(file + ": valid" + System.lineSeparator(), printed(with));
        assertEquals(0, installed.exitValue());

        Process none = java("check.args", Map.of(), without, file);
        assertTrue(none.waitFor(60, TimeUnit.SECONDS), () -> read(without));
        assertTrue(read(without).contains("spec.unknown-feature"), () -> read(without));
        assertEquals(1, none.exitValue());

        Files.createDirectory(plugins.resolve("empty"));
        Path broken = work.resolve("broken.log");
        Process refused = java("check.args", Map.of(Plugins.DIRECTORY, plugins.toString()), broken, file);
        assertTrue(refused.waitFor(60, TimeUnit.SECONDS), () -> read(broken));
        assertEquals("Plug-in 'empty': holds no jar" + System.lineSeparator(), printed(broken));
        assertEquals(2, refused.exitValue());
    }
}
