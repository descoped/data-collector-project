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
import java.io.UncheckedIOException;
import java.lang.module.ResolvedModule;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The boundary between a plug-in and dc, held by the plug-in's own test: what the plug-in and its tests may take of dc
 * is the plug-in API, and in its tests the test kit. Read from what the build made, so it is never older than the
 * test that reads it:
 * <ul>
 *     <li>the classes and resources of the plug-in's module and of its tests (META-INF/services among them) name no
 *     class of dc but the plug-in API's (not its internal package), the kit's in the tests, and the plug-in's own,
 *     whether a class file names it or a text names it with dots, as {@code Class.forName} would take it;</li>
 *     <li>the dependencies the build resolved ({@code target/dc-dependencies.json}, the build's dependency tree with
 *     every transitive dependency and every active profile) take of dc's artifacts the plug-in API and, in test scope,
 *     the test kit, and every other artifact of dc only through those two;</li>
 *     <li>the effective POM ({@code target/effective-pom.xml}: the POM with its parents, properties and profiles
 *     applied) gives no plug-in of the build and no {@code additionalClasspath} of a test plug-in an artifact or a
 *     folder of dc, and no profile, active or not, a dependency on dc but the API and the kit;</li>
 *     <li>and in it, the arguments of a JVM or a compiler (an {@code argLine}, a compiler's {@code arg} or
 *     {@code compilerArgument}, a {@code jvmArguments}) change no module of dc and put no artifact of dc on a path:
 *     no {@code --add-opens}, {@code --add-exports}, {@code --add-reads} or {@code --patch-module} of a module of dc,
 *     no {@code --add-reads} or {@code --add-modules} that gives a module of dc but the API and the kit, and no
 *     {@code --module-path}, {@code --upgrade-module-path}, {@code --class-path} or their short forms that name an
 *     artifact or a folder of dc. The one thing allowed is the plug-in's own module: its packages may be opened or
 *     exported to any module (dc's too, which then reaches the plug-in), and it may be patched and read what it
 *     likes of the JDK and its libraries.</li>
 * </ul>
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
    private static final String INTERNAL = "io.descoped.dc.api.internal";
    private static final String TEST_KIT = "io.descoped.dc.testkit";
    private static final String API_ARTIFACT = "data-collector-api";
    private static final Set<String> TEST_KIT_ARTIFACTS = Set.of("data-collector-testkit", "data-collector-testkit-base");

    private static final Set<String> TEST_KIT_MODULES = Set.of("io.descoped.dc.testkit", "io.descoped.dc.testkit.base");
    // the elements of an effective POM that hold the arguments of a JVM or a compiler
    private static final Set<String> ARGUMENTS = Set.of("argLine", "arg", "compilerArgument", "jvmArguments");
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
     * @param build  the build's folder, with {@code classes}, {@code test-classes} and the two files the build wrote
     */
    public static void assertHeld(String module, Path build) {
        Set<String> own = ownPackages(module);
        List<String> found = new ArrayList<>();
        found.addAll(names(directory(build.resolve("classes")), own, false));
        found.addAll(names(directory(build.resolve("test-classes")), own, true));
        JsonNode tree = tree(file(build.resolve(DEPENDENCIES), "the dependency plugin's tree"));
        found.addAll(dependencies(tree));
        found.addAll(effectivePom(file(build.resolve(EFFECTIVE_POM), "the help plugin's effective-pom"),
                tree.path("groupId").asText(), tree.path("artifactId").asText(), module));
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
    private static List<String> names(Path folder, Set<String> own, boolean tests) {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(folder)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> found = new TreeSet<>();
        for (Path file : files) {
            String entry = folder.relativize(file).toString().replace(File.separatorChar, '/');
            String text;
            try {
                text = entry + "\n" + new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            for (Pattern pattern : List.of(SLASHED, DOTTED)) {
                Matcher named = pattern.matcher(text);
                while (named.find()) {
                    String pkg = DC + "." + named.group(1).replace('/', '.');
                    pkg = pkg.substring(0, pkg.length() - 1);
                    if (!allowed(pkg, own, tests)) {
                        found.add(folder.getFileName() + "/" + entry + " names " + pkg + "." + named.group(2));
                    }
                }
            }
        }
        return List.copyOf(found);
    }

    private static boolean allowed(String pkg, Set<String> own, boolean tests) {
        return within(pkg, API) && !within(pkg, INTERNAL)
                || tests && within(pkg, TEST_KIT)
                || own.stream().anyMatch(ownPackage -> within(pkg, ownPackage));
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

    private static List<String> dependencies(JsonNode root) {
        List<String> found = new ArrayList<>();
        for (JsonNode child : root.path("children")) {
            String artifact = child.path("artifactId").asText();
            String scope = child.path("scope").asText();
            if (!DC.equals(child.path("groupId").asText())) {
                walk(child, child.path("artifactId").asText(), found);
            } else if (!(artifact.equals(API_ARTIFACT) && !scope.equals("test")
                    || TEST_KIT_ARTIFACTS.contains(artifact) && scope.equals("test"))) {
                found.add("the build depends on " + artifact + " in scope " + scope);
            }
        }
        return found;
    }

    private static void walk(JsonNode node, String path, List<String> found) {
        for (JsonNode child : node.path("children")) {
            String artifact = child.path("artifactId").asText();
            if (DC.equals(child.path("groupId").asText())) {
                found.add("the build has " + artifact + " through " + path);
            } else {
                walk(child, path + " > " + artifact, found);
            }
        }
    }

    // what the effective POM gives of dc outside its dependencies: a plug-in of the build's, a test plug-in's added
    // class path, and the dependencies of a profile
    private static List<String> effectivePom(Path pom, String groupId, String artifactId, String module) {
        Element project;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            project = factory.newDocumentBuilder().parse(pom.toFile()).getDocumentElement();
        } catch (Exception e) {
            return fail("The effective POM " + pom + " is not read: " + e.getClass().getName());
        }
        // in a build of several projects the help plugin writes each one's, under projects
        if (project.getTagName().equals("projects")) {
            project = projectOf(project, groupId, artifactId);
        }
        List<String> found = new ArrayList<>();
        visit(project, "project", module, found);
        return found;
    }

    private static void visit(Element element, String path, String module, List<String> found) {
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
                if (DC.equals(text(child, "groupId"))) {
                    String artifact = text(child, "artifactId");
                    boolean declared = path.equals("project/dependencies")
                            || path.equals("project/profiles/profile/dependencies");
                    String scope = text(child, "scope");
                    boolean test = "test".equals(scope);
                    boolean allowed = declared && (test ? TEST_KIT_ARTIFACTS.contains(artifact)
                            : artifact.equals(API_ARTIFACT));
                    if (!allowed) {
                        found.add(at + " is " + artifact + (scope == null ? "" : " in scope " + scope));
                    }
                }
                continue;
            }
            if (ARGUMENTS.contains(name)) {
                for (String refused : arguments(child.getTextContent(), module)) {
                    found.add(at + " " + refused);
                }
                continue;
            }
            if (name.equals("additionalClasspathElement")) {
                String text = child.getTextContent();
                if (text.contains("data-collector-") || text.contains("io/descoped/dc")) {
                    found.add(at + " is " + text.strip());
                }
                continue;
            }
            visit(child, at, module, found);
        }
    }

    // the options of a JVM's or a compiler's arguments that change a module of dc, give one, or put dc on a path
    static List<String> arguments(String text, String module) {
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
                if (value.contains("data-collector-") || value.contains("io/descoped/dc")
                        || value.contains("io" + File.separator + "descoped" + File.separator + "dc")) {
                    found.add("puts dc on a path: " + option + " " + value);
                }
                continue;
            }
            // the module an option changes: before the slash of --add-opens and --add-exports, before the = of
            // --add-reads and --patch-module
            int end = option.equals("--add-opens") || option.equals("--add-exports") ? value.indexOf('/')
                    : value.indexOf('=');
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
                    if (dc(each) && !each.equals(module) && !each.equals(API) && !TEST_KIT_MODULES.contains(each)) {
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
