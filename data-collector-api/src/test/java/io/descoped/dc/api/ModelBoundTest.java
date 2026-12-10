package io.descoped.dc.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The model is split by the features of the language: the root of {@code io.descoped.dc.api.model} holds what every
 * feature shares, and each feature has a package of its own. A feature package takes from the root, from the shared
 * {@code core} package (which is not exported) and from the features it builds on, and from no other feature. The root
 * names a feature in the {@code permits} of a sealed family, in the fields of {@code Specification} and in
 * {@code SpecificationDump}, which prints every record, and nowhere else. {@code core} names no feature.
 */
class ModelBoundTest {

    static final String ROOT = "io.descoped.dc.api.model";
    static final Path SOURCES = Path.of("src/main/java/io/descoped/dc/api/model");

    // each feature and the features it builds on (the tables of the language: CrawlFeature, JourneyFeature and
    // AuthFeature in data-collector-dsl)
    static final Map<String, Set<String>> BUILDS_ON = Map.of(
            "api", Set.of(),
            "crawl", Set.of("api"),
            "journey", Set.of("api"),
            "auth", Set.of("api", "crawl", "journey"),
            // a connector's model is a tree of io.descoped.dc.api.grammar, which is not a package of the model
            "connector", Set.of("api", "auth"));

    // the root's classes that name features beyond a permits clause
    static final Set<String> ROOT_COMPOSES = Set.of("Specification", "SpecificationDump");

    static final Pattern FEATURE_NAME = Pattern.compile(
            "\\bio\\.descoped\\.dc\\.api\\.model\\.(api|crawl|journey|auth|connector)\\.([A-Z]\\w*|\\*)");
    static final Pattern PERMITS = Pattern.compile("\\bpermits\\s+([^{]*)\\{");

    @Test
    void thatTheModelHasTheRootAndOnePackageForEachFeature() throws IOException {
        Set<String> packages = new TreeSet<>();
        try (Stream<Path> directories = Files.list(SOURCES)) {
            directories.filter(Files::isDirectory)
                    .forEach(directory -> packages.add(directory.getFileName().toString()));
        }
        Set<String> expected = new TreeSet<>(BUILDS_ON.keySet());
        expected.add("core");
        assertEquals(expected, packages);
        for (String name : packages) {
            assertTrue(Files.exists(SOURCES.resolve(name).resolve("package-info.java")), name + " has no package-info");
        }
    }

    @Test
    void thatAFeaturePackageTakesOnlyFromTheRootTheCoreAndWhatItBuildsOn() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Map.Entry<String, Set<String>> feature : BUILDS_ON.entrySet()) {
            for (Path file : sources(feature.getKey())) {
                for (String named : featuresNamed(file)) {
                    if (!named.equals(feature.getKey()) && !feature.getValue().contains(named)) {
                        breaks.add(feature.getKey() + " takes from " + named + ": " + file.getFileName());
                    }
                }
            }
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheCoreNamesNoFeature() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Path file : sources("core")) {
            featuresNamed(file).forEach(named -> breaks.add("core takes from " + named + ": " + file.getFileName()));
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheRootNamesAFeatureOnlyInPermitsTheSpecificationAndTheDump() throws IOException {
        List<Path> root = sources("");
        assertTrue(root.size() > 10, "the files of the root are read");
        List<String> breaks = new ArrayList<>();
        for (Path file : root) {
            String name = file.getFileName().toString().replace(".java", "");
            if (ROOT_COMPOSES.contains(name) || name.equals("package-info")) {
                continue;
            }
            String text = Files.readString(file);
            Set<String> permitted = new LinkedHashSet<>();
            Matcher permits = PERMITS.matcher(text);
            while (permits.find()) {
                for (String each : permits.group(1).split(",")) {
                    permitted.add(each.trim());
                }
            }
            Matcher named = FEATURE_NAME.matcher(text);
            while (named.find()) {
                if (!permitted.contains(named.group(2))) {
                    breaks.add(name + " names " + named.group(1) + "." + named.group(2) + " outside a permits");
                }
            }
        }
        assertEquals(List.of(), breaks);
    }

    // the files of a package of the model ("" is the root), its package-info apart, which only describes
    private static List<Path> sources(String name) throws IOException {
        try (Stream<Path> files = Files.list(name.isEmpty() ? SOURCES : SOURCES.resolve(name))) {
            return files.filter(file -> file.getFileName().toString().endsWith(".java"))
                    .filter(file -> !file.getFileName().toString().equals("package-info.java"))
                    .sorted()
                    .toList();
        }
    }

    // the feature packages a file names, by an import or by a full name; the package-info files only describe
    private static Set<String> featuresNamed(Path file) throws IOException {
        Set<String> features = new TreeSet<>();
        Matcher named = FEATURE_NAME.matcher(Files.readString(file));
        while (named.find()) {
            features.add(named.group(1));
        }
        return features;
    }
}
