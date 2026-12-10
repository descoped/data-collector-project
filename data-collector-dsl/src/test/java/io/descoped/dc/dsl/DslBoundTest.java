package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The module is split by the features of the language: each feature has a package of its own with its table, its
 * grammar, its printing and the records of its words, and what every feature shares is in the packages beside them.
 * <ul>
 *   <li>The root is the composition: it names every feature, in {@code BuiltIn}, and nothing names the root.</li>
 *   <li>{@code core} (not exported) holds the lexer, the parser and the printer, with the seams the features plug
 *   into; it names no feature.</li>
 *   <li>{@code language} holds the tables' types and the language; it names no feature and not the core.</li>
 *   <li>{@code syntax} holds the core's nodes and the sealed families that span features; it names a feature only in
 *   the {@code permits} of a sealed family.</li>
 *   <li>A feature package takes from {@code core}, {@code language}, {@code syntax} and the features it builds on, and
 *   from no other feature.</li>
 * </ul>
 */
class DslBoundTest {

    static final String ROOT = "io.descoped.dc.dsl";
    static final Path SOURCES = Path.of("src/main/java/io/descoped/dc/dsl");

    // each feature of the built-in language, but the core, and the features it builds on, as its table says, and the
    // package of the one grammar of every connector, which builds on no feature's code
    static final Map<String, Set<String>> BUILDS_ON = packages();

    static final Set<String> SHARED = Set.of("core", "language", "syntax");

    static final Pattern PACKAGE_NAME = Pattern.compile(
            "\\bio\\.descoped\\.dc\\.dsl\\.(" + alternatives() + ")\\.([A-Z]\\w*|\\*)");
    static final Pattern ROOT_NAME = Pattern.compile("\\bio\\.descoped\\.dc\\.dsl\\.([A-Z]\\w*)");
    static final Pattern PERMITS = Pattern.compile("\\bpermits\\s+([^{]*)\\{");

    @Test
    void thatEveryFeatureBuildsOnlyOnFeaturesOfTheLanguage() {
        assertTrue(BUILDS_ON.size() > 1, "the features of the language are read");
        BUILDS_ON.forEach((feature, builds) -> assertTrue(BUILDS_ON.keySet().containsAll(builds),
                feature + " builds on " + builds));
    }

    @Test
    void thatTheModuleHasOnePackageForEachFeatureAndThoseTheyShare() throws IOException {
        Set<String> packages = new TreeSet<>();
        try (Stream<Path> directories = Files.list(SOURCES)) {
            directories.filter(Files::isDirectory)
                    .forEach(directory -> packages.add(directory.getFileName().toString()));
        }
        Set<String> expected = new TreeSet<>(BUILDS_ON.keySet());
        expected.addAll(SHARED);
        assertEquals(expected, packages);
        for (String name : packages) {
            assertTrue(Files.exists(SOURCES.resolve(name).resolve("package-info.java")), name + " has no package-info");
        }
    }

    @Test
    void thatTheModuleExportsEveryPackageButTheCore() throws IOException {
        String module = Files.readString(Path.of("src/main/java/module-info.java"));
        Set<String> exported = new TreeSet<>();
        Matcher exports = Pattern.compile("exports\\s+" + Pattern.quote(ROOT) + "\\.?(\\w*)\\s*;").matcher(module);
        while (exports.find()) {
            exported.add(exports.group(1));
        }
        Set<String> expected = new TreeSet<>(BUILDS_ON.keySet());
        expected.add("language");
        expected.add("syntax");
        expected.add("");
        assertEquals(expected, exported);
    }

    @Test
    void thatAFeaturePackageTakesOnlyFromTheSharedPackagesAndWhatItBuildsOn() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Map.Entry<String, Set<String>> feature : BUILDS_ON.entrySet()) {
            for (Path file : sources(feature.getKey())) {
                for (String named : packagesNamed(file)) {
                    if (!named.equals(feature.getKey()) && !SHARED.contains(named)
                            && !feature.getValue().contains(named)) {
                        breaks.add(feature.getKey() + " takes from " + named + ": " + file.getFileName());
                    }
                }
                rootNamed(file).forEach(named -> breaks.add(feature.getKey() + " names the root's " + named + ": "
                        + file.getFileName()));
            }
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatNoClassOfAnExportedPackageHidesAnExportsWarning() throws IOException {
        // a feature's grammar and printing take types of the core, so they are package-private and installed through
        // core.Features; a class that suppresses the exports lint would be public and unusable outside the module
        List<String> breaks = new ArrayList<>();
        for (String name : BUILDS_ON.keySet()) {
            for (Path file : sources(name)) {
                if (Files.readString(file).contains("@SuppressWarnings(\"exports\")")) {
                    breaks.add(name + " suppresses the exports lint: " + file.getFileName());
                }
            }
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheCoreNamesNoFeatureAndNotTheRoot() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Path file : sources("core")) {
            for (String named : packagesNamed(file)) {
                if (BUILDS_ON.containsKey(named)) {
                    breaks.add("core takes from " + named + ": " + file.getFileName());
                }
            }
            rootNamed(file).forEach(named -> breaks.add("core names the root's " + named + ": " + file.getFileName()));
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheLanguageNamesNoFeatureNotTheCoreAndNotTheRoot() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Path file : sources("language")) {
            for (String named : packagesNamed(file)) {
                if (BUILDS_ON.containsKey(named) || named.equals("core")) {
                    breaks.add("language takes from " + named + ": " + file.getFileName());
                }
            }
            rootNamed(file).forEach(named -> breaks.add("language names the root's " + named + ": "
                    + file.getFileName()));
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheSyntaxNamesAFeatureOnlyInPermits() throws IOException {
        List<Path> syntax = sources("syntax");
        assertTrue(syntax.size() > 20, "the files of the syntax are read");
        List<String> breaks = new ArrayList<>();
        for (Path file : syntax) {
            String text = Files.readString(file);
            Set<String> permitted = new LinkedHashSet<>();
            Matcher permits = PERMITS.matcher(text);
            while (permits.find()) {
                for (String each : permits.group(1).split(",")) {
                    permitted.add(each.trim());
                }
            }
            Matcher named = PACKAGE_NAME.matcher(text);
            while (named.find()) {
                if (BUILDS_ON.containsKey(named.group(1)) && !permitted.contains(named.group(2))) {
                    breaks.add(file.getFileName() + " names " + named.group(1) + "." + named.group(2)
                            + " outside a permits");
                }
            }
            rootNamed(file).forEach(root -> breaks.add(file.getFileName() + " names the root's " + root));
        }
        assertEquals(List.of(), breaks);
    }

    private static Map<String, Set<String>> packages() {
        Map<String, Set<String>> packages = BuiltIn.LANGUAGE.features().stream()
                .filter(feature -> !feature.name().equals(CoreFeature.NAME))
                .collect(Collectors.toMap(Feature::name, feature -> new TreeSet<>(feature.buildsOn()), (a, b) -> a,
                        TreeMap::new));
        packages.put("connector", Set.of());
        return packages;
    }

    // the files of a package of the module, its package-info apart, which only describes
    private static List<Path> sources(String name) throws IOException {
        try (Stream<Path> files = Files.list(SOURCES.resolve(name))) {
            return files.filter(file -> file.getFileName().toString().endsWith(".java"))
                    .filter(file -> !file.getFileName().toString().equals("package-info.java"))
                    .sorted()
                    .toList();
        }
    }

    // the packages of the module a file names, by an import or by a full name
    private static Set<String> packagesNamed(Path file) throws IOException {
        Set<String> packages = new TreeSet<>();
        Matcher named = PACKAGE_NAME.matcher(Files.readString(file));
        while (named.find()) {
            packages.add(named.group(1));
        }
        return packages;
    }

    // the classes of the root package a file names
    private static Set<String> rootNamed(Path file) throws IOException {
        Set<String> classes = new TreeSet<>();
        Matcher named = ROOT_NAME.matcher(Files.readString(file));
        while (named.find()) {
            classes.add(named.group(1));
        }
        return classes;
    }

    // the packages of the module but the root: the features of the language and those they share
    private static String alternatives() {
        Set<String> names = new TreeSet<>(BUILDS_ON.keySet());
        names.addAll(SHARED);
        return String.join("|", names);
    }
}
