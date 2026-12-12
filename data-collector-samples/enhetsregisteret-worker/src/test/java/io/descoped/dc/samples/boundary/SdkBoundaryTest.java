package io.descoped.dc.samples.boundary;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReader;
import java.lang.module.ModuleReference;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The boundary between dc's SDK and its plug-ins (docs/developer/sdk.md, "What is the SDK's and what is a plug-in's"), read from
 * the built modules: the module descriptor, the classes and the resources of each module of the reactor, as the test's
 * class path has them (its own module's target/classes or jar). It runs here, in the samples, which are built after every module of dc and
 * have every module of the reactor on their class path; it checks that every module of the repository with a
 * module-info.java is there, so a module added later is read too, and one that is not on the path fails the test.
 *
 * - A plug-in (every module of dc that is not the SDK's) requires no module of dc but the plug-in API; its own
 *   libraries are its own.
 * - The plug-in API, the language and core require no plug-in, and no class or resource of theirs names a plug-in's
 *   module or package.
 * - The plug-in API, the language and core name no domain: no class or resource of theirs holds the name of a closed
 *   source of the collectors or the samples (DOMAINS). Their tests and test resources may.
 * - A plug-in holds, in its own tests, what it takes of dc and that it loads as the server loads it, as a plug-in
 *   written outside this repository does: its tests call the test kit's PluginBoundary (its classes and resources,
 *   resolved dependencies and effective POM take of dc the plug-in API, and in its tests the kit, alone) and
 *   PluginCheck. Read from its folder's target/test-classes, which the reactor built before the samples; classes older
 *   than their sources, or missing, fail the test, so it never passes on an earlier build.
 */
class SdkBoundaryTest {

    static final String DC = "io.descoped.dc.";
    static final String API = "io.descoped.dc.api";
    static final String CORE = "io.descoped.dc.core";

    // the SDK's modules: what every collection needs, and the test kit; every other module of dc is a plug-in
    static final Set<String> SDK = Set.of(API, "io.descoped.dc.dsl", "io.descoped.dc.dsl.model", CORE,
            "io.descoped.dc.application", "io.descoped.dc.server", "io.descoped.dc.testkit.base",
            "io.descoped.dc.testkit");

    // the modules that know no plug-in and no domain: the plug-in API, the language and core
    static final Set<String> GENERIC = Set.of(API, "io.descoped.dc.dsl", "io.descoped.dc.dsl.model", CORE);

    // the plug-ins of the reactor today, which must be found, so the test never passes on nothing
    static final Set<String> KNOWN_PLUG_INS = Set.of("io.descoped.dc.query.css", "io.descoped.dc.content.discarding",
            "io.descoped.dc.content.rawdata", "io.descoped.dc.limits.postgres", "io.descoped.dc.fetcher.browser",
            "io.descoped.dc.connector.sharepoint", "io.descoped.dc.draft.odata", "io.descoped.dc.draft.openapi");

    // the agencies and vendors of the sources the collectors and the samples simulate, and of the products the
    // connectors read, in lower case
    static final List<String> DOMAINS = List.of("altinn", "maskinporten", "digdir", "moveit", "skatteetaten",
            "sirius", "tvinn", "tolletaten", "brreg", "enhetsregister", "folkeregister", "helseid", "sharepoint",
            "microsoft");

    // the kit's assertions every plug-in's tests call, as their class files name them
    static final List<String> PLUGIN_ASSERTIONS = List.of("io/descoped/dc/testkit/plugin/PluginBoundary",
            "io/descoped/dc/testkit/plugin/PluginCheck");

    static final Pattern MODULE = Pattern.compile("(?m)^\\s*(?:open\\s+)?module\\s+([\\w.]+)\\s*\\{");

    static Map<String, ModuleReference> modules;

    @BeforeAll
    static void readTheModules() throws IOException {
        modules = new TreeMap<>();
        for (URL url : Collections.list(SdkBoundaryTest.class.getClassLoader().getResources("module-info.class"))) {
            for (ModuleReference reference : ModuleFinder.of(root(url)).findAll()) {
                if (reference.descriptor().name().startsWith(DC)) {
                    modules.put(reference.descriptor().name(), reference);
                }
            }
        }
    }

    // the jar or the folder of classes a module-info.class is in
    private static Path root(URL url) throws IOException {
        try {
            if ("jar".equals(url.getProtocol())) {
                return Path.of(((JarURLConnection) url.openConnection()).getJarFileURL().toURI());
            }
            return Path.of(url.toURI()).getParent();
        } catch (URISyntaxException e) {
            throw new IOException("The class path has a URL that is no path: " + url, e);
        }
    }

    private static Set<String> plugIns() {
        Set<String> plugIns = new TreeSet<>(modules.keySet());
        plugIns.removeAll(SDK);
        return plugIns;
    }

    // the folder of each module of the repository with a module-info.java, by its module's name: the folders at the
    // root, and those under plugins/
    private static Map<String, Path> folders() throws IOException {
        Map<String, Path> folders = new TreeMap<>();
        Path repository = repository();
        List<Path> dirs = new ArrayList<>();
        try (Stream<Path> root = Files.list(repository)) {
            dirs.addAll(root.toList());
        }
        Path plugins = repository.resolve("plugins");
        if (Files.isDirectory(plugins)) {
            try (Stream<Path> under = Files.list(plugins)) {
                dirs.addAll(under.toList());
            }
        }
        for (Path dir : dirs) {
            // the test kit keeps its descriptor in a folder of its own, since core's tests compile its sources
            Path kit = dir.resolve("src/main/module/module-info.java");
            Path descriptor = Files.isRegularFile(kit) ? kit : dir.resolve("src/main/java/module-info.java");
            if (Files.isRegularFile(descriptor)) {
                Matcher module = MODULE.matcher(Files.readString(descriptor));
                assertTrue(module.find(), () -> "the module of " + descriptor);
                folders.put(module.group(1), dir);
            }
        }
        return folders;
    }

    @Test
    void thatEveryModuleOfTheRepositoryIsRead() throws IOException {
        Set<String> declared = new TreeSet<>(folders().keySet());
        assertTrue(declared.containsAll(SDK), () -> "the SDK's modules are the repository's: " + declared);
        assertEquals(declared, modules.keySet(), "every module of the repository is on the test's class path");
        assertTrue(plugIns().containsAll(KNOWN_PLUG_INS), () -> "the plug-ins are read: " + plugIns());
    }

    @Test
    void thatAPlugInRequiresNoModuleOfDcButThePlugInApi() {
        List<String> found = new ArrayList<>();
        for (String plugIn : plugIns()) {
            for (ModuleDescriptor.Requires requires : modules.get(plugIn).descriptor().requires()) {
                if (requires.name().startsWith(DC) && !requires.name().equals(API)) {
                    found.add(plugIn + " requires " + requires.name());
                }
            }
        }
        assertEquals(List.of(), found, "a plug-in requires the plug-in API alone of dc's modules");
    }

    @Test
    void thatEveryPlugInHoldsItsBoundaryAndLoadsInItsOwnTests() throws IOException {
        Map<String, Path> folders = folders();
        List<String> found = new ArrayList<>();
        for (String plugIn : plugIns()) {
            Path folder = folders.get(plugIn);
            Path testClasses = folder.resolve("target/test-classes");
            found.addAll(stale(plugIn, folder.resolve("src/test/java"), testClasses));
            StringBuilder named = new StringBuilder();
            if (Files.isDirectory(testClasses)) {
                try (Stream<Path> files = Files.walk(testClasses)) {
                    for (Path file : files.filter(each -> each.toString().endsWith(".class")).toList()) {
                        named.append(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1));
                    }
                }
            }
            PLUGIN_ASSERTIONS.stream().filter(assertion -> named.indexOf(assertion) < 0)
                    .forEach(assertion -> found.add(plugIn + " has no test that calls "
                            + assertion.substring(assertion.lastIndexOf('/') + 1)));
        }
        assertEquals(List.of(), found, "every plug-in's tests hold its boundary and load it as the server does");
    }

    // the template is built against the version of dc this repository builds, which CI's step gives it too
    // (-Ddc.version), so a copy of it never names an older dc
    @Test
    void thatThePlugInTemplateIsBuiltAgainstThisVersionOfDc() throws IOException {
        Path root = repository();
        Matcher version = Pattern.compile(
                "<artifactId>data-collector-project</artifactId>\\s*<version>([^<]+)</version>")
                .matcher(Files.readString(root.resolve("pom.xml")));
        Matcher template = Pattern.compile("<dc.version>([^<]+)</dc.version>")
                .matcher(Files.readString(root.resolve("examples/plugin-template/pom.xml")));
        assertTrue(version.find() && template.find(), "the versions are found");
        assertEquals(version.group(1), template.group(1), "the template's dc.version is this build's version");
    }

    // a test source whose class is missing or older than it: the tests were not built since it changed
    private static List<String> stale(String plugIn, Path sources, Path classes) throws IOException {
        if (!Files.isDirectory(classes)) {
            return List.of(plugIn + " has no built tests in " + classes + "; the reactor builds them before the"
                    + " samples");
        }
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path source : files.filter(file -> file.toString().endsWith(".java")
                    && !file.getFileName().toString().equals("package-info.java")).sorted().toList()) {
                String relative = sources.relativize(source).toString();
                Path built = classes.resolve(relative.substring(0, relative.length() - ".java".length()) + ".class");
                if (!Files.isRegularFile(built)
                        || Files.getLastModifiedTime(built).compareTo(Files.getLastModifiedTime(source)) < 0) {
                    found.add(plugIn + " " + relative + " is not built since it changed");
                }
            }
        }
        return found;
    }

    @Test
    void thatTheGenericModulesNameNoPlugIn() {
        Map<String, String> names = new TreeMap<>();
        for (String plugIn : plugIns()) {
            names.put(plugIn, plugIn);
            for (String name : modules.get(plugIn).descriptor().packages()) {
                names.put(name, plugIn);
                names.put(name.replace('.', '/'), plugIn);
            }
        }
        List<String> found = new ArrayList<>();
        for (String generic : GENERIC) {
            ModuleReference reference = modules.get(generic);
            reference.descriptor().requires().stream().map(ModuleDescriptor.Requires::name)
                    .filter(names::containsKey).forEach(name -> found.add(generic + " requires " + name));
            entries(reference, (entry, text) -> names.forEach((name, plugIn) -> {
                if (text.contains(name)) {
                    found.add(generic + " " + entry + " names " + name + " of " + plugIn);
                }
            }));
        }
        assertEquals(List.of(), found, "the plug-in API, the language and core know no plug-in");
    }

    @Test
    void thatTheGenericModulesNameNoDomain() {
        List<String> found = new ArrayList<>();
        for (String generic : GENERIC) {
            entries(modules.get(generic), (entry, text) -> {
                String lower = text.toLowerCase(Locale.ROOT);
                DOMAINS.stream().filter(lower::contains)
                        .forEach(domain -> found.add(generic + " " + entry + " names " + domain));
            });
        }
        assertEquals(List.of(), found, "the plug-in API, the language and core know no domain");
    }

    // each class and resource of a module, as text of its bytes, one byte a character
    private static void entries(ModuleReference reference, EntryText each) {
        try (ModuleReader reader = reference.open(); Stream<String> names = reader.list()) {
            for (String name : names.filter(name -> !name.endsWith("/")).toList()) {
                try (InputStream in = reader.open(name).orElseThrow()) {
                    each.read(name, new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @FunctionalInterface
    interface EntryText {
        void read(String entry, String text);
    }

    // the root of the repository: the folder above that holds the Maven wrapper's properties, which only the root has
    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(".mvn/wrapper/maven-wrapper.properties"))) {
                return dir;
            }
        }
        throw new IllegalStateException(".mvn/wrapper/maven-wrapper.properties not found above "
                + Path.of("").toAbsolutePath());
    }
}
