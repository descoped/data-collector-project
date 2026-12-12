package io.descoped.dc.server;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every configuration key dc reads is under {@code data.collector.}, but for the keys of the libraries it hands its
 * configuration to: a key a module reads outside that prefix fails here, since a key nobody sets is ignored without a
 * word. The test reads the main sources of the modules the image ships (the API, the language, core, server-base, the
 * server and every plug-in of {@code plugins/}) and their properties files, and finds a key where the code reads
 * one: the first argument of {@code find}, {@code get}, {@code getOrDefault}, {@code containsKey}, {@code contains}
 * or {@code evaluateTo...} on a configuration, a map of settings or of secrets, or {@code asMap()}; the argument of
 * {@code configuration(key)}; a key given to a method with a configuration or a context as its first argument; and a
 * constant used in one of those places, or that a key compares its start with. A key holds a dot; a word of the
 * libraries without one, such as {@code local-temp-folder}, is theirs.
 */
class ConfigurationKeysTest {

    private static final String DC = "data.collector.";

    /**
     * The libraries' keys, which dc gives them as they are: rawdata-client and its providers (dc's
     * {@code ContentStoreLimits} reads {@code rawdata.limits.*} by the same rule), and the secrets client and guarded
     * memory, whose {@code secrets.*} and {@code safe.*} dc's own keys hold under a prefix of dc's and hand on without
     * it.
     */
    private static final List<String> LIBRARIES = List.of("rawdata.client.", "rawdata.limits.", "rawdata.postgres.",
            "postgres.", "filesystem.", "local-temp-folder", "avro-file.", "listing.", "gcs.", "s3.", "secrets.",
            "safe.");

    private static final List<String> MODULES = List.of("data-collector-api", "data-collector-dsl",
            "data-collector-dsl-model", "data-collector-core", "data-collector-server-base", "data-collector-server");

    private static final String CALL = "(?:find|get|getOrDefault|containsKey|contains|evaluateTo[A-Za-z]+)";
    private static final String RECEIVER = "[\\w$]*(?i:config|settings|secrets|asmap)[\\w$]*(?:\\(\\))?";
    private static final String HELPER = "\\b\\w+\\(\\s*\\w*(?i:config|context)\\w*\\s*,\\s*";
    private static final String LITERAL = "\"([^\"]+)\"";
    private static final List<Pattern> READS = List.of(
            Pattern.compile(RECEIVER + "\\." + CALL + "\\(\\s*" + LITERAL),
            Pattern.compile("\\.configuration\\(\\s*" + LITERAL),
            Pattern.compile(HELPER + LITERAL));
    private static final Pattern CONSTANT = Pattern.compile("\\bString\\s+([A-Z][A-Z0-9_]*)\\s*=\\s*" + LITERAL
            + "\\s*;");
    private static final Pattern KEY = Pattern.compile("[a-z][A-Za-z0-9-]*(\\.[A-Za-z0-9_-]+)*\\.?");

    @Test
    void everyKeyDcReadsIsUnderItsPrefixOrALibrarys() throws IOException {
        Map<String, Set<String>> keys = keys();
        Map<String, Set<String>> outside = new TreeMap<>();
        keys.forEach((key, places) -> {
            if (!key.startsWith(DC) && LIBRARIES.stream().noneMatch(key::startsWith)) {
                outside.put(key, places);
            }
        });
        assertEquals(Map.of(), outside, "keys dc reads outside " + DC + " that no library owns");
        // the scan finds each kind of place a key is read, or it would pass by finding nothing
        assertTrue(keys.keySet().containsAll(Set.of("data.collector.server.port", "data.collector.server.host",
                "data.collector.server.max-body-bytes", "data.collector.server.authentication.bearer.secret",
                "data.collector.server.cors.allow.origin", "data.collector.content.store", "data.collector.settings.",
                "data.collector.content.rawdata.encryption.", "data.collector.metrics.jvm.disabled",
                "data.collector.dump.enabled", "data.collector.browser.endpoints", "rawdata.client.provider")),
                () -> "the scan misses a known key: " + keys.keySet());
    }

    // every key read in the main sources and set in the properties files, with the files it is in
    private static Map<String, Set<String>> keys() throws IOException {
        Path repository = SpecificationTexts.REPOSITORY;
        List<Path> modules = new ArrayList<>(MODULES.stream().map(repository::resolve).toList());
        try (Stream<Path> plugins = Files.list(repository.resolve("plugins"))) {
            plugins.filter(Files::isDirectory).sorted().forEach(modules::add);
        }
        Map<String, Set<String>> keys = new TreeMap<>();
        for (Path module : modules) {
            Map<Path, String> sources = sources(module.resolve("src/main/java"));
            String all = String.join("\n", sources.values());
            sources.forEach((file, text) -> {
                String place = repository.relativize(file).toString();
                for (Pattern read : READS) {
                    Matcher matcher = read.matcher(text);
                    while (matcher.find()) {
                        add(keys, matcher.group(1), place);
                    }
                }
                Matcher constant = CONSTANT.matcher(text);
                while (constant.find()) {
                    if (readAsKey(constant.group(1), className(file), text, all)) {
                        add(keys, constant.group(2), place);
                    }
                }
            });
            for (Path properties : properties(module)) {
                Properties read = new Properties();
                try (Reader reader = Files.newBufferedReader(properties)) {
                    read.load(reader);
                }
                read.stringPropertyNames().forEach(key -> add(keys, key, repository.relativize(properties).toString()));
            }
        }
        return keys;
    }

    // a constant is a key when its file uses it, or another file names it by its class, where a key is read
    private static boolean readAsKey(String name, String className, String text, String all) {
        String own = "(?<![\\w.])" + name + "\\b";
        String qualified = "\\b" + className + "\\." + name + "\\b";
        return reads(own, text) || all.contains(className + "." + name) && reads(qualified, all);
    }

    private static boolean reads(String reference, String text) {
        return Stream.of(RECEIVER + "\\." + CALL + "\\(\\s*" + reference,
                        "\\.configuration\\(\\s*" + reference,
                        HELPER + reference,
                        "\\b(?:key|name)\\.startsWith\\(\\s*" + reference,
                        "\\bString\\s+[A-Z][A-Z0-9_]*\\s*=\\s*" + reference + "\\s*\\+")
                .anyMatch(use -> Pattern.compile(use).matcher(text).find());
    }

    private static void add(Map<String, Set<String>> keys, String key, String place) {
        if (key.contains(".") && KEY.matcher(key).matches()) {
            keys.computeIfAbsent(key, _ -> new TreeSet<>()).add(place);
        }
    }

    private static String className(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".java".length());
    }

    private static Map<Path, String> sources(Path folder) throws IOException {
        Map<Path, String> sources = new TreeMap<>();
        if (!Files.isDirectory(folder)) {
            return sources;
        }
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                sources.put(file, Files.readString(file));
            }
        }
        return sources;
    }

    // the module's main properties files, and the image's defaults beside the server's Dockerfile
    private static List<Path> properties(Path module) throws IOException {
        List<Path> found = new ArrayList<>();
        for (Path folder : List.of(module.resolve("src/main/resources"), module.resolve("docker"))) {
            if (Files.isDirectory(folder)) {
                try (Stream<Path> files = Files.walk(folder)) {
                    files.filter(path -> path.toString().endsWith(".properties")).sorted().forEach(found::add);
                }
            }
        }
        return found;
    }
}
