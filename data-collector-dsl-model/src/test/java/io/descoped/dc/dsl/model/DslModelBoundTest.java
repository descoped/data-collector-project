package io.descoped.dc.dsl.model;

import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * The module is split by the features of the language, as data-collector-dsl is: each feature has a package with the
 * readers and writers of its words, and what they share is in {@code core}.
 * <ul>
 *   <li>The root is the composition: it holds the entry points, the dispatch of headers and functions and the value
 *   types (results, codes, the source map). Nothing but the root names its entry classes.</li>
 *   <li>{@code core} holds the state of a reading and of a printing and the readers and writers of values; it names no
 *   feature.</li>
 *   <li>A feature package takes from {@code core}, the root's value types and the features it builds on, and from no
 *   other feature; the features and what they build on are those of the built-in language's tables.</li>
 *   <li>Only the root is exported.</li>
 * </ul>
 */
class DslModelBoundTest {

    static final Path SOURCES = Path.of("src/main/java/io/descoped/dc/dsl/model");

    // each feature of the built-in language but the core, and the features it builds on, as its table says, and the
    // package of every connector, which builds on api and auth
    static final Map<String, Set<String>> BUILDS_ON = packages();

    // the value types of the root, which name nothing, and which every package may name
    static final Set<String> ROOT_VALUES = Set.of(
            "ModelCodes", "PrintCodes", "ReadResult", "PrintResult", "SourceMap", "SourcePlace");

    static final Pattern PACKAGE_NAME = Pattern.compile(
            "\\bio\\.descoped\\.dc\\.dsl\\.model\\.(" + alternatives() + ")\\.([A-Z]\\w*)");
    static final Pattern ROOT_NAME = Pattern.compile("\\bio\\.descoped\\.dc\\.dsl\\.model\\.([A-Z]\\w*)");

    @Test
    void thatTheModuleHasOnePackageForEachFeatureAndTheCore() throws IOException {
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
    void thatOnlyTheRootIsExported() throws IOException {
        String module = Files.readString(Path.of("src/main/java/module-info.java"));
        Set<String> exported = new TreeSet<>();
        Matcher exports = Pattern.compile("exports\\s+(io\\.descoped\\.dc\\.dsl\\.model[\\w.]*)\\s*;").matcher(module);
        while (exports.find()) {
            exported.add(exports.group(1));
        }
        assertEquals(Set.of("io.descoped.dc.dsl.model"), exported);
    }

    @Test
    void thatAFeaturePackageTakesOnlyFromTheCoreTheRootsValuesAndWhatItBuildsOn() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (Map.Entry<String, Set<String>> feature : BUILDS_ON.entrySet()) {
            for (Path file : sources(feature.getKey())) {
                for (String named : packagesNamed(file)) {
                    if (!named.equals(feature.getKey()) && !named.equals("core")
                            && !feature.getValue().contains(named)) {
                        breaks.add(feature.getKey() + " takes from " + named + ": " + file.getFileName());
                    }
                }
                rootEntriesNamed(file).forEach(named -> breaks.add(feature.getKey() + " names the root's " + named
                        + ": " + file.getFileName()));
            }
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheCoreNamesNoFeatureAndNoEntryOfTheRoot() throws IOException {
        List<Path> core = sources("core");
        assertTrue(core.size() >= 4, "the files of the core are read");
        List<String> breaks = new ArrayList<>();
        for (Path file : core) {
            for (String named : packagesNamed(file)) {
                if (BUILDS_ON.containsKey(named)) {
                    breaks.add("core takes from " + named + ": " + file.getFileName());
                }
            }
            rootEntriesNamed(file).forEach(named -> breaks.add("core names the root's " + named + ": "
                    + file.getFileName()));
        }
        assertEquals(List.of(), breaks);
    }

    @Test
    void thatTheRootsValueTypesNameNoPackageOfTheModule() throws IOException {
        List<String> breaks = new ArrayList<>();
        for (String value : ROOT_VALUES) {
            Path file = SOURCES.resolve(value + ".java");
            assertTrue(Files.exists(file), value + " is in the root");
            for (String named : packagesNamed(file)) {
                breaks.add(value + " takes from " + named);
            }
        }
        assertEquals(List.of(), breaks);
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

    // the classes of the root a file names, but for its value types
    private static Set<String> rootEntriesNamed(Path file) throws IOException {
        Set<String> classes = new TreeSet<>();
        Matcher named = ROOT_NAME.matcher(Files.readString(file));
        while (named.find()) {
            if (!ROOT_VALUES.contains(named.group(1))) {
                classes.add(named.group(1));
            }
        }
        return classes;
    }

    private static Map<String, Set<String>> packages() {
        Map<String, Set<String>> packages = BuiltIn.LANGUAGE.features().stream()
                .filter(feature -> !feature.name().equals(CoreFeature.NAME))
                .collect(Collectors.toMap(Feature::name, feature -> new TreeSet<>(feature.buildsOn()), (a, b) -> a,
                        TreeMap::new));
        packages.put("connector", Set.of("api", "auth"));
        return packages;
    }

    // the packages of the module but the root: the features of the language and the core
    private static String alternatives() {
        Set<String> names = new TreeSet<>(BUILDS_ON.keySet());
        names.add("core");
        return String.join("|", names);
    }
}
