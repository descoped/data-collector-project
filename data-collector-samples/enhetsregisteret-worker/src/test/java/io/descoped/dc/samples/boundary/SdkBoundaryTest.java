package io.descoped.dc.samples.boundary;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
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
 * - A plug-in's tests stand on the plug-in API and the test kit alone, as those of a plug-in written outside this
 *   repository do: its POM's dependencies on dc are the plug-in API, and in test scope the test kit
 *   (data-collector-testkit, data-collector-testkit-base); and its test classes (its folder's target/test-classes,
 *   which the reactor built before the samples) name no class of dc but the plug-in API's, the kit's and its own.
 */
class SdkBoundaryTest {

    static final String DC = "io.descoped.dc.";
    static final String API = "io.descoped.dc.api";
    static final String CORE = "io.descoped.dc.core";

    // the SDK's modules: what every collection needs; every other module of dc is a plug-in
    static final Set<String> SDK = Set.of(API, "io.descoped.dc.dsl", "io.descoped.dc.dsl.model", CORE,
            "io.descoped.dc.application", "io.descoped.dc.server");

    // the modules that know no plug-in and no domain: the plug-in API, the language and core
    static final Set<String> GENERIC = Set.of(API, "io.descoped.dc.dsl", "io.descoped.dc.dsl.model", CORE);

    // the plug-ins of the reactor today, which must be found, so the test never passes on nothing
    static final Set<String> KNOWN_PLUG_INS = Set.of("io.descoped.dc.query.css", "io.descoped.dc.content.discarding",
            "io.descoped.dc.content.rawdata", "io.descoped.dc.limits.postgres", "io.descoped.dc.fetcher.browser",
            "io.descoped.dc.connector.sharepoint");

    // the agencies and vendors of the sources the collectors and the samples simulate, and of the products the
    // connectors read, in lower case
    static final List<String> DOMAINS = List.of("altinn", "maskinporten", "digdir", "moveit", "skatteetaten",
            "sirius", "tvinn", "tolletaten", "brreg", "enhetsregister", "folkeregister", "helseid", "sharepoint",
            "microsoft");

    // the artifacts of dc a plug-in's POM may depend on: the plug-in API, and in its tests the test kit
    static final String DC_GROUP = "io.descoped.dc";
    static final String API_ARTIFACT = "data-collector-api";
    static final Set<String> TEST_KIT = Set.of("data-collector-testkit", "data-collector-testkit-base");
    static final String TEST_KIT_PACKAGE = "io.descoped.dc.testkit";

    // a class of dc as a class file names it: its package, with the slash after it, and its name
    static final Pattern DC_CLASS = Pattern.compile("io/descoped/dc/((?:[a-z0-9_]+/)+)([A-Z][A-Za-z0-9_$]*)");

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
            Path descriptor = dir.resolve("src/main/java/module-info.java");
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
    void thatAPlugInsTestsDependOnThePlugInApiAndTheTestKitAlone() throws Exception {
        Map<String, Path> folders = folders();
        List<String> found = new ArrayList<>();
        for (String plugIn : plugIns()) {
            found.addAll(pomBreaks(plugIn, folders.get(plugIn).resolve("pom.xml")));
        }
        assertEquals(List.of(), found, "a plug-in depends on the plug-in API, and in its tests on the test kit, alone"
                + " of dc's artifacts");
    }

    @Test
    void thatAPlugInsTestsNameNoClassOfDcButThePlugInApisAndTheTestKits() throws IOException {
        Map<String, Path> folders = folders();
        List<String> found = new ArrayList<>();
        for (String plugIn : plugIns()) {
            found.addAll(classBreaks(plugIn, folders.get(plugIn).resolve("target/test-classes")));
        }
        assertEquals(List.of(), found, "a plug-in's tests name no class of core, testutils or simulators: what they need"
                + " of dc is in the plug-in API and the test kit");
    }

    // what the dependencies of a plug-in's POM on dc break: a dependency of its main code on another module of dc
    // than the plug-in API, or one of its tests on another than the test kit
    private static List<String> pomBreaks(String plugIn, Path pom) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Element project = factory.newDocumentBuilder().parse(pom.toFile()).getDocumentElement();
        List<String> found = new ArrayList<>();
        for (Element dependency : children(child(project, "dependencies"), "dependency")) {
            String group = text(dependency, "groupId");
            String artifact = text(dependency, "artifactId");
            if (!DC_GROUP.equals(group)) {
                continue;
            }
            boolean test = "test".equals(text(dependency, "scope"));
            boolean allowed = test ? TEST_KIT.contains(artifact) : artifact.equals(API_ARTIFACT);
            if (!allowed) {
                found.add(plugIn + " depends on " + artifact + (test ? " in its tests" : ""));
            }
        }
        return found;
    }

    // the classes of dc a plug-in's test classes name that are not the plug-in API's, the test kit's or the plug-in's
    // own: its module's packages and the packages of its tests under them
    private static List<String> classBreaks(String plugIn, Path testClasses) throws IOException {
        assertTrue(Files.isDirectory(testClasses), () -> "the tests of " + plugIn + " are built: " + testClasses
                + "; the reactor builds them before the samples");
        Set<String> own = new TreeSet<>(modules.get(plugIn).descriptor().packages());
        List<Path> classes;
        try (Stream<Path> files = Files.walk(testClasses)) {
            classes = files.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        for (Path file : classes) {
            String name = testClasses.relativize(file.getParent()).toString().replace(File.separatorChar, '.');
            if (own.stream().anyMatch(name::startsWith)) {
                own.add(name);
            }
        }
        Set<String> found = new TreeSet<>();
        for (Path file : classes) {
            Matcher named = DC_CLASS.matcher(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1));
            while (named.find()) {
                String pkg = DC + named.group(1).replace('/', '.');
                pkg = pkg.substring(0, pkg.length() - 1);
                if (!pkg.equals(API) && !pkg.startsWith(API + ".") && !pkg.equals(TEST_KIT_PACKAGE)
                        && !pkg.startsWith(TEST_KIT_PACKAGE + ".") && !own.contains(pkg)) {
                    found.add(plugIn + " " + testClasses.relativize(file) + " names " + pkg + "." + named.group(2));
                }
            }
        }
        return List.copyOf(found);
    }

    private static Element child(Element parent, String name) {
        List<Element> found = children(parent, name);
        return found.isEmpty() ? null : found.getFirst();
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        if (parent == null) {
            return found;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element element && element.getTagName().equals(name)) {
                found.add(element);
            }
        }
        return found;
    }

    private static String text(Element parent, String name) {
        Element found = child(parent, name);
        return found == null ? null : found.getTextContent().strip();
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

    // the root of the repository: the folder above that holds examples/specs
    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("examples").resolve("specs"))) {
                return dir;
            }
        }
        throw new IllegalStateException("examples/specs not found above " + Path.of("").toAbsolutePath());
    }
}
