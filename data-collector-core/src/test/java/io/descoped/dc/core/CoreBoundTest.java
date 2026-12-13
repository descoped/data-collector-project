package io.descoped.dc.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * The run's code is split by the features of the language: each feature has a package of its own with its run, its
 * checks and its codes, and what every feature's run shares is in {@code engine}.
 * <ul>
 *   <li>{@code engine} names no feature: a feature's run is a {@code StartRun}, and the logins are asked through
 *   {@code LoginSessions}.</li>
 *   <li>A feature package takes from no other feature but those its code builds on: a journey by requests runs api's
 *   steps, and a journey in a browser gives the logins their session.</li>
 *   <li>{@code ModelEngine}, in {@code executor}, puts a run together from them all, and the compile calls each
 *   feature's checks, which take nothing from the compile.</li>
 * </ul>
 */
class CoreBoundTest {

    static final Path SOURCES = Path.of("src/main/java/io/descoped/dc/core");

    // each feature's package, and the features its code takes from
    static final Map<String, Set<String>> TAKES_FROM = Map.of(
            "api", Set.of(),
            "crawl", Set.of(),
            "journey", Set.of("api", "auth"),
            "auth", Set.of(),
            "connector", Set.of());

    static final Pattern PACKAGE_NAME = Pattern.compile(
            "\\bio\\.descoped\\.dc\\.core\\.(" + String.join("|", TAKES_FROM.keySet()) + ")\\.([A-Z]\\w*|\\*)");

    @Test
    void thatEachFeatureHasAPackageWithItsPackageInfo() {
        for (String feature : TAKES_FROM.keySet()) {
            assertTrue(Files.exists(SOURCES.resolve(feature).resolve("package-info.java")), feature);
        }
    }

    @Test
    void thatTheEngineNamesNoFeature() throws IOException {
        List<String> breaks = new ArrayList<>();
        List<Path> engine = sources("engine");
        assertTrue(engine.size() > 20, "the files of the engine are read");
        for (Path file : engine) {
            packagesNamed(file).forEach(named -> breaks.add("engine takes from " + named + ": " + file.getFileName()));
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatAFeatureTakesOnlyFromTheFeaturesItsCodeBuildsOn() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Map.Entry<String, Set<String>> feature : TAKES_FROM.entrySet()) {
            for (Path file : sources(feature.getKey())) {
                for (String named : packagesNamed(file)) {
                    if (!named.equals(feature.getKey()) && !feature.getValue().contains(named)) {
                        breaks.add(feature.getKey() + " takes from " + named + ": " + file.getFileName());
                    }
                }
            }
        }
        assertEquals(List.of(), breaks);
    }

    // the compile calls each feature's checks, which take what they share from value, never from the compile
    @Test
    void thatNoFeatureAndNotValueNamesTheCompile() throws IOException {
        List<String> breaks = new ArrayList<>();
        List<String> packages = new ArrayList<>(TAKES_FROM.keySet());
        packages.add("value");
        for (String name : packages) {
            for (Path file : sources(name)) {
                if (Files.readString(file).contains("io.descoped.dc.core.compile.")) {
                    breaks.add(name + " takes from compile: " + file.getFileName());
                }
            }
        }
        assertEquals(List.of(), breaks);
    }

    // the files of a package, its package-info apart, which only describes
    private static List<Path> sources(String name) throws IOException {
        try (Stream<Path> files = Files.list(SOURCES.resolve(name))) {
            return files.filter(file -> file.getFileName().toString().endsWith(".java"))
                    .filter(file -> !file.getFileName().toString().equals("package-info.java"))
                    .sorted()
                    .toList();
        }
    }

    // the feature packages a file names, by an import or by a full name
    private static Set<String> packagesNamed(Path file) throws IOException {
        Set<String> packages = new TreeSet<>();
        Matcher named = PACKAGE_NAME.matcher(Files.readString(file));
        while (named.find()) {
            packages.add(named.group(1));
        }
        return packages;
    }
}
