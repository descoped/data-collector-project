package io.descoped.dc.testkit.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.module.FindException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.module.ResolvedModule;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The boundary between a plug-in and dc, held by the plug-in's own test: what the plug-in and its tests may take of dc
 * is the plug-in API, and in its tests the test kit and dc's simulators of closed sources (the modules
 * {@code io.descoped.dc.simulator.*}, artifacts {@code data-collector-simulator-*}). A collector, a module of tests of
 * the group {@code io.descoped.dc.collectors}, may also run its texts with dc's plug-ins, in test scope. Read from what
 * the build made, so it is never older than the test that reads it:
 * <ul>
 *     <li>the classes and resources of the plug-in's module and of its tests (META-INF/services among them) name no
 *     class of dc but those of a package the plug-in API exports to every module, in the tests those of a package the
 *     kit's modules export so or of a simulator's module, and the plug-in's own, whether a class file names it or a
 *     text names it with dots, as {@code Class.forName} would take it; the exports are read from the modules'
 *     descriptors, so a package of the kit it does not export (what dc's own tests reach of the engine) is
 *     refused;</li>
 *     <li>the libraries the tests run with, every jar and folder of their class path and module path that is not an
 *     artifact of dc or the plug-in's build, name no other class of dc either, in their classes and services: a
 *     library of the test's cannot reach for the plug-in what the plug-in may not. An artifact of dc is a jar of dc's
 *     groups ({@code io.descoped.dc} and the groups under it) in a repository of Maven, or what a module of dc's own
 *     reactor built ({@code target/classes}, {@code target/test-classes} or a jar in {@code target}, beside a POM of
 *     dc's groups, its own or its parent's), whatever the module's folder is called;</li>
 *     <li>the dependencies the build resolved ({@code target/dc-dependencies.json}, the build's dependency tree with
 *     every transitive dependency and every active profile) take of dc's artifacts the plug-in API and, in test scope,
 *     the test kit, the simulators and, for a collector, the plug-ins, never a jar of a module's tests, and every
 *     other artifact of dc only through those;</li>
 *     <li>the effective POM ({@code target/effective-pom.xml}: the POM with its parents, properties and profiles
 *     applied) gives no plug-in of the build and no {@code additionalClasspath} of a test plug-in an artifact or a
 *     folder of dc, and no profile, active or not, a dependency on dc but those;</li>
 *     <li>and in it, the arguments of a JVM or a compiler (an {@code argLine}, a compiler's {@code arg} or
 *     {@code compilerArgument}, a {@code jvmArguments}, and the variables {@code JDK_JAVA_OPTIONS},
 *     {@code JAVA_TOOL_OPTIONS} and {@code _JAVA_OPTIONS} of Surefire's {@code environmentVariables}) change no
 *     module of dc and put no artifact of dc on a path:
 *     no {@code --add-opens}, {@code --add-exports}, {@code --add-reads} or {@code --patch-module} of a module of dc,
 *     no {@code --add-reads} or {@code --add-modules} that gives a module of dc but the API, the kit, a simulator and,
 *     for a collector, a plug-in, and no
 *     {@code --module-path}, {@code --upgrade-module-path}, {@code --class-path} or their short forms that name an
 *     artifact or a folder of dc. The one thing allowed is the plug-in's own module: its packages may be opened or
 *     exported to any module (dc's too, which then reaches the plug-in), and it may be patched and read what it
 *     likes of the JDK and its libraries.</li>
 * </ul>
 * A module without main code, such as a collector's, whose module is that of its tests, is held the same way: its
 * build has {@code test-classes} with the tests' {@code module-info.class} and no {@code classes}, and the name given
 * is that of its tests' module. Any other build without {@code classes} fails, as one the build has not made.
 * <p>
 * The plug-in's POM writes the two files before its tests run, with the dependency plugin's {@code tree}
 * ({@code outputType} {@code json}) and the help plugin's {@code effective-pom}; the template's POM shows both
 * ({@code docs/developer/plugins.md}). The test's working directory is the plug-in's folder, as Surefire's is:
 * <pre>{@code
 * @Test
 * void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
 *     PluginBoundary.assertHeld("org.example.dc.lines");
 * }
 * }</pre>
 */
public final class PluginBoundary {

    // a class of dc as a class file names it, or a text with dots: its package and its name
    private static final Pattern SLASHED = Pattern.compile("io/descoped/dc/((?:[a-z0-9_]+/)+)([A-Z][A-Za-z0-9_$]*)");
    private static final Pattern DOTTED = Pattern.compile("io\\.descoped\\.dc\\.((?:[a-z0-9_]+\\.)+)([A-Z][A-Za-z0-9_$]*)");

    private static final String DC = "io.descoped.dc";
    private static final String API = "io.descoped.dc.api";
    private static final String TEST_KIT = "io.descoped.dc.testkit";
    private static final String TEST_KIT_BASE = "io.descoped.dc.testkit.base";
    // the modules of dc's simulators of closed sources, by the start of their names
    private static final String SIMULATOR = "io.descoped.dc.simulator";
    // the group of the collectors
    private static final String COLLECTORS = "io.descoped.dc.collectors";
    // a jar of dc's groups in a repository of Maven: <group>/<artifact>/<version>/<artifact>-....jar
    private static final Pattern DC_ARTIFACT = Pattern.compile(
            "/io/descoped/dc/(?:[a-z0-9_-]+/)*([a-z0-9][a-z0-9._-]*)/[^/]+/\\1-[^/]*\\.jar$");
    // what a module's build made: its classes, its tests' classes or its jar
    private static final Pattern BUILT = Pattern.compile("/target/(classes|test-classes|[^/]+\\.jar)$");
    private static final String API_ARTIFACT = "data-collector-api";
    private static final Set<String> TEST_KIT_ARTIFACTS = Set.of("data-collector-testkit", "data-collector-testkit-base");
    private static final String SIMULATOR_ARTIFACT = "data-collector-simulator-";
    // the plug-ins of dc, by the kinds of the plug-in API: their artifacts and their modules
    private static final Pattern PLUG_IN_ARTIFACT = Pattern.compile(
            "data-collector-(content-store|query|fetcher|connector|apidoc|limits)-[a-z0-9-]+");
    private static final Pattern PLUG_IN_MODULE = Pattern.compile(
            "io\\.descoped\\.dc\\.(content|query|fetcher|connector|apidoc|limits)\\.[a-z0-9_.]+");

    private static final Set<String> TEST_KIT_MODULES = Set.of("io.descoped.dc.testkit", "io.descoped.dc.testkit.base");
    // the elements of an effective POM that hold the arguments of a JVM or a compiler
    // (Surefire's environmentVariables among them: the variables a JVM reads its options from)
    private static final Set<String> ARGUMENTS = Set.of("argLine", "arg", "compilerArgument", "jvmArguments",
            "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS");
    // the options that change a module, give one, or name a path
    private static final Set<String> CHANGES = Set.of("--add-opens", "--add-exports", "--add-reads", "--patch-module");
    private static final Set<String> GIVES = Set.of("--add-modules");
    private static final Set<String> PATHS = Set.of("--module-path", "-p", "--upgrade-module-path", "--class-path",
            "-cp", "-classpath");

    /** The file of the build's dependency tree, under the build's folder. */
    public static final String DEPENDENCIES = "dc-dependencies.json";
    /** The file of the effective POM, under the build's folder. */
    public static final String EFFECTIVE_POM = "effective-pom.xml";

    private PluginBoundary() {
    }

    /**
     * Holds the boundary of the plug-in whose module is named, built in {@code target} of the working directory.
     *
     * @param module the name of the plug-in's module
     */
    public static void assertHeld(String module) {
        assertHeld(module, Path.of("target"));
    }

    /**
     * Holds the boundary of the plug-in whose module is named, built in the given folder.
     *
     * @param module the name of the plug-in's module
     * @param build  the build's folder, with {@code test-classes}, {@code classes} unless the module has no main code,
     *               and the two files the build wrote
     */
    public static void assertHeld(String module, Path build) {
        Set<String> own = ownPackages(module);
        Set<String> api = exported(API);
        Set<String> kit = new TreeSet<>(exported(TEST_KIT));
        kit.addAll(exported(TEST_KIT_BASE));
        kit.add(SIMULATOR);
        List<String> found = new ArrayList<>();
        // a module without main code, such as a collector's, whose module is its tests': the build made no classes,
        // and its tests have a module descriptor of their own; any other build without classes is not made
        Path testClasses = directory(build.resolve("test-classes"));
        Path classes = build.resolve("classes");
        if (Files.isDirectory(classes) || !Files.isRegularFile(testClasses.resolve("module-info.class"))) {
            found.addAll(names(directory(classes), own, api, Set.of()));
        }
        found.addAll(names(testClasses, own, api, kit));
        found.addAll(libraries(build, api, kit));
        JsonNode tree = tree(file(build.resolve(DEPENDENCIES), "the dependency plugin's tree"));
        boolean collector = COLLECTORS.equals(tree.path("groupId").asText());
        found.addAll(dependencies(tree, collector));
        found.addAll(effectivePom(file(build.resolve(EFFECTIVE_POM), "the help plugin's effective-pom"),
                tree.path("groupId").asText(), tree.path("artifactId").asText(), module, collector));
        assertEquals(List.of(), found, "the plug-in takes of dc the plug-in API, and in its tests the test kit, alone");
    }

    // the packages of the plug-in's module, read from the module of the test
    private static Set<String> ownPackages(String module) {
        ResolvedModule resolved = ModuleLayer.boot().configuration().findModule(module).orElse(null);
        if (resolved == null) {
            return fail("The module " + module + " is no module of the test: a plug-in's tests run on the module"
                    + " path");
        }
        return new TreeSet<>(resolved.reference().descriptor().packages());
    }

    private static Path directory(Path path) {
        if (!Files.isDirectory(path)) {
            return fail("No folder " + path.toAbsolutePath() + ": the build has not made it, or the test runs in"
                    + " another folder than the plug-in's");
        }
        return path;
    }

    private static Path file(Path path, String what) {
        if (!Files.isRegularFile(path)) {
            return fail("No file " + path.toAbsolutePath() + ": the POM writes it with " + what + " before the tests"
                    + " run (docs/developer/plugins.md)");
        }
        return path;
    }

    // the classes of dc a folder's files name that the plug-in may not take: each file's bytes, one byte a character,
    // and its path, which names a service
    private static List<String> names(Path folder, Set<String> own, Set<String> api, Set<String> kit) {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(folder)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> found = new TreeSet<>();
        for (Path file : files) {
            String entry = folder.relativize(file).toString().replace(File.separatorChar, '/');
            try {
                found.addAll(named(folder.getFileName() + "/" + entry, entry + "\n"
                        + new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1), own, api, kit));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return List.copyOf(found);
    }

    // what a text names of dc that is neither the plug-in's own, nor exported by the API or the kit, nor in the tests
    // a simulator's (the kit's set holds the start of their modules' names)
    private static Set<String> named(String where, String text, Set<String> own, Set<String> api, Set<String> kit) {
        Set<String> found = new TreeSet<>();
        if (!text.contains("io/descoped/dc/") && !text.contains("io.descoped.dc.")) {
            return found;
        }
        for (Pattern pattern : List.of(SLASHED, DOTTED)) {
            Matcher named = pattern.matcher(text);
            while (named.find()) {
                String dotted = DC + "." + named.group(1).replace('/', '.');
                String pkg = dotted.substring(0, dotted.length() - 1);
                if (!api.contains(pkg) && !kit.contains(pkg)
                        && !(kit.contains(SIMULATOR) && within(pkg, SIMULATOR))
                        && own.stream().noneMatch(ownPackage -> within(pkg, ownPackage))) {
                    found.add(where + " names " + pkg + "." + named.group(2));
                }
            }
        }
        return found;
    }

    // the packages a module of dc exports to every module, read from its descriptor: the module's in the test's
    // module graph, or the one a jar or a folder of the class path holds (the kit, in a test patched into the
    // plug-in's module); none for a module the test does not have
    static Set<String> exported(String module) {
        ModuleDescriptor descriptor = ModuleLayer.boot().findModule(module).map(Module::getDescriptor)
                .orElseGet(() -> onTheClassPath(module));
        if (descriptor == null) {
            return Set.of();
        }
        return descriptor.exports().stream().filter(exports -> !exports.isQualified())
                .map(ModuleDescriptor.Exports::source).collect(Collectors.toCollection(TreeSet::new));
    }

    private static ModuleDescriptor onTheClassPath(String module) {
        for (Path entry : paths("java.class.path")) {
            boolean moduleFolder = Files.isRegularFile(entry.resolve("module-info.class"));
            if (!moduleFolder && !(Files.isRegularFile(entry) && entry.toString().endsWith(".jar"))) {
                continue;
            }
            try {
                ModuleDescriptor found = ModuleFinder.of(entry).find(module).map(ModuleReference::descriptor)
                        .orElse(null);
                if (found != null) {
                    return found;
                }
            } catch (FindException _) {
                // no module there
            }
        }
        return null;
    }

    private static List<Path> paths(String property) {
        String value = System.getProperty(property, "");
        return value.isEmpty() ? List.of()
                : Stream.of(value.split(File.pathSeparator)).filter(each -> !each.isEmpty()).map(Path::of).toList();
    }

    // what the libraries the test runs with, the jars and folders of its class path and module path that are not
    // dc's own artifacts or the plug-in's build, name of dc but the API's and the kit's exported packages: their
    // classes and their services
    private static List<String> libraries(Path build, Set<String> api, Set<String> kit) {
        Path own = build.toAbsolutePath().normalize();
        Set<String> found = new TreeSet<>();
        List<Path> entries = new ArrayList<>(paths("jdk.module.path"));
        entries.addAll(paths("java.class.path"));
        for (Path entry : entries) {
            Path absolute = entry.toAbsolutePath().normalize();
            if (absolute.startsWith(own) || dc(absolute)) {
                continue;
            }
            if (Files.isDirectory(absolute)) {
                found.addAll(names(absolute, Set.of(), api, kit));
            } else if (Files.isRegularFile(absolute) && absolute.toString().endsWith(".jar")) {
                found.addAll(jar(absolute, api, kit));
            }
        }
        return List.copyOf(found);
    }

    // an artifact of dc: a jar of dc's groups in a repository of Maven, or what a module of dc's reactor built, whose
    // POM beside its target is of dc's groups (its own group, or the group of its parent, dc's root POM or the
    // collectors'), whatever the module's folder is called
    static boolean dc(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        String text = absolute.toString().replace(File.separatorChar, '/');
        if (DC_ARTIFACT.matcher(text).find()) {
            return true;
        }
        return BUILT.matcher(text).find() && dcPom(absolute.getParent().getParent().resolve("pom.xml"));
    }

    // a POM of dc's groups: its project's group, or else its parent's
    private static boolean dcPom(Path pom) {
        if (!Files.isRegularFile(pom)) {
            return false;
        }
        Element project;
        try {
            project = parse(pom);
        } catch (Exception e) {
            return fail("The POM " + pom + " is not read: " + e.getClass().getName());
        }
        String group = text(project, "groupId");
        if (group == null) {
            NodeList parents = project.getElementsByTagName("parent");
            group = parents.getLength() == 0 ? null : text((Element) parents.item(0), "groupId");
        }
        return dcGroup(group);
    }

    private static Element parse(Path xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        return factory.newDocumentBuilder().parse(xml.toFile()).getDocumentElement();
    }

    private static Set<String> jar(Path jar, Set<String> api, Set<String> kit) {
        Set<String> found = new TreeSet<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                String name = entry.getName();
                if (entry.isDirectory() || !(name.endsWith(".class") || name.startsWith("META-INF/services/"))) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    found.addAll(named(jar.getFileName() + "!/" + name, name + "\n"
                            + new String(in.readAllBytes(), StandardCharsets.ISO_8859_1), Set.of(), api, kit));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The jar " + jar + " is not read", e);
        }
        return found;
    }

    // a package and those under it, at a dot
    private static boolean within(String pkg, String parent) {
        return pkg.equals(parent) || pkg.startsWith(parent + ".");
    }

    // the artifacts of dc the tree has but through the plug-in API and the test kit
    private static JsonNode tree(Path file) {
        try {
            return new ObjectMapper().readTree(file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> dependencies(JsonNode root, boolean collector) {
        List<String> found = new ArrayList<>();
        for (JsonNode child : root.path("children")) {
            String artifact = child.path("artifactId").asText();
            String scope = child.path("scope").asText();
            if (!dcGroup(child.path("groupId").asText())) {
                walk(child, child.path("artifactId").asText(), found);
            } else if (!allowed(artifact, scope.equals("test"), collector)) {
                found.add("the build depends on " + artifact + " in scope " + scope);
            } else if (tests(child.path("type").asText(), child.path("classifier").asText())) {
                found.add("the build depends on the tests of " + artifact);
            }
        }
        return found;
    }

    // what of dc a build may depend on: the API, and in test scope the kit, the simulators and, for a collector, the
    // plug-ins
    private static boolean allowed(String artifact, boolean test, boolean collector) {
        if (!test) {
            return artifact.equals(API_ARTIFACT);
        }
        return TEST_KIT_ARTIFACTS.contains(artifact) || artifact.startsWith(SIMULATOR_ARTIFACT)
                || collector && PLUG_IN_ARTIFACT.matcher(artifact).matches();
    }

    // a jar of a module's tests, whose classes are none of the module's API
    private static boolean tests(String type, String classifier) {
        return "test-jar".equals(type) || "tests".equals(classifier);
    }

    // dc's group, or a group under it (the collectors')
    private static boolean dcGroup(String groupId) {
        return groupId != null && within(groupId, DC);
    }

    private static void walk(JsonNode node, String path, List<String> found) {
        for (JsonNode child : node.path("children")) {
            String artifact = child.path("artifactId").asText();
            if (dcGroup(child.path("groupId").asText())) {
                found.add("the build has " + artifact + " through " + path);
            } else {
                walk(child, path + " > " + artifact, found);
            }
        }
    }

    // what the effective POM gives of dc outside its dependencies: a plug-in of the build's, a test plug-in's added
    // class path, and the dependencies of a profile
    private static List<String> effectivePom(Path pom, String groupId, String artifactId, String module,
                                             boolean collector) {
        Element project;
        try {
            project = parse(pom);
        } catch (Exception e) {
            return fail("The effective POM " + pom + " is not read: " + e.getClass().getName());
        }
        // in a build of several projects the help plugin writes each one's, under projects
        if (project.getTagName().equals("projects")) {
            project = projectOf(project, groupId, artifactId);
        }
        List<String> found = new ArrayList<>();
        visit(project, "project", module, collector, found);
        return found;
    }

    private static void visit(Element element, String path, String module, boolean collector, List<String> found) {
        NodeList nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (!(nodes.item(i) instanceof Element child)) {
                continue;
            }
            String name = child.getTagName();
            String at = path + "/" + name;
            if (name.equals("dependencyManagement") || name.equals("pluginManagement")) {
                continue;
            }
            if (name.equals("dependency") || name.equals("additionalClasspathDependency")) {
                if (dcGroup(text(child, "groupId"))) {
                    String artifact = text(child, "artifactId");
                    boolean declared = path.equals("project/dependencies")
                            || path.equals("project/profiles/profile/dependencies");
                    String scope = text(child, "scope");
                    if (!declared || !allowed(artifact, "test".equals(scope), collector)) {
                        found.add(at + " is " + artifact + (scope == null ? "" : " in scope " + scope));
                    } else if (tests(text(child, "type"), text(child, "classifier"))) {
                        found.add(at + " is the tests of " + artifact);
                    }
                }
                continue;
            }
            if (ARGUMENTS.contains(name)) {
                for (String refused : arguments(child.getTextContent(), module, collector)) {
                    found.add(at + " " + refused);
                }
                continue;
            }
            if (name.equals("additionalClasspathElement")) {
                String text = child.getTextContent().strip();
                if (onPath(text)) {
                    found.add(at + " is " + text);
                }
                continue;
            }
            visit(child, at, module, collector, found);
        }
    }

    // the options of a JVM's or a compiler's arguments that change a module of dc, give one, or put dc on a path
    static List<String> arguments(String text, String module) {
        return arguments(text, module, false);
    }

    static List<String> arguments(String text, String module, boolean collector) {
        List<String> found = new ArrayList<>();
        String[] tokens = text.strip().split("\\s+");
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            int equals = token.indexOf('=');
            String option = token.startsWith("--") && equals > 0 ? token.substring(0, equals) : token;
            if (!CHANGES.contains(option) && !GIVES.contains(option) && !PATHS.contains(option)) {
                continue;
            }
            String value;
            if (!option.equals(token)) {
                value = token.substring(equals + 1);
            } else if (i + 1 < tokens.length) {
                value = tokens[++i];
            } else {
                continue;
            }
            if (PATHS.contains(option)) {
                if (onPath(value)) {
                    found.add("puts dc on a path: " + option + " " + value);
                }
                continue;
            }
            // the module an option changes: before the slash of --add-opens and --add-exports, before the = of
            // --add-reads and --patch-module
            int end = value.indexOf(option.equals("--add-opens") || option.equals("--add-exports") ? '/' : '=');
            String changed = CHANGES.contains(option) && end > 0 ? value.substring(0, end) : null;
            if (changed != null && dc(changed) && !changed.equals(module)) {
                found.add("changes a module of dc: " + option + " " + value);
                continue;
            }
            // the modules an option gives: what --add-reads lets read, what --add-modules adds
            if (option.equals("--add-reads") || option.equals("--add-modules")) {
                String given = option.equals("--add-reads") ? value.substring(Math.max(0, value.indexOf('=') + 1))
                        : value;
                for (String each : given.split(",")) {
                    if (dc(each) && !each.equals(module) && !each.equals(API) && !TEST_KIT_MODULES.contains(each)
                            && !within(each.strip(), SIMULATOR)
                            && !(collector && PLUG_IN_MODULE.matcher(each.strip()).matches())) {
                        found.add("gives a module of dc: " + option + " " + value);
                        break;
                    }
                }
            }
        }
        return found;
    }

    private static boolean dc(String moduleName) {
        return within(moduleName.strip(), DC);
    }

    // a path of the class path or the module path, or a folder, that holds an artifact of dc: a jar of dc's groups,
    // what dc's reactor built, or a text that names dc's group or one of its artifacts
    private static boolean onPath(String value) {
        if (value.contains("data-collector-") || value.contains("io/descoped/dc")
                || value.contains("io" + File.separator + "descoped" + File.separator + "dc")) {
            return true;
        }
        for (String each : value.split(File.pathSeparator)) {
            if (!each.isBlank() && dc(Path.of(each.strip()))) {
                return true;
            }
        }
        return false;
    }

    private static Element projectOf(Element projects, String groupId, String artifactId) {
        NodeList nodes = projects.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element project && project.getTagName().equals("project")
                    && artifactId.equals(text(project, "artifactId"))
                    && (groupId.equals(text(project, "groupId")) || text(project, "groupId") == null)) {
                return project;
            }
        }
        return fail("The effective POM has no project " + groupId + ":" + artifactId + ", the dependency tree's");
    }

    private static String text(Element parent, String name) {
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element && element.getTagName().equals(name)) {
                return element.getTextContent().strip();
            }
        }
        return null;
    }
}
