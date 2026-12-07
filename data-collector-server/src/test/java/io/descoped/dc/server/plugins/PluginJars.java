package io.descoped.dc.server.plugins;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

/**
 * Builds the jars of a test's plug-ins from their sources, under {@code target}: a jar with a {@code module-info.java}
 * is compiled as a module against dc's modules and the jars given, one without as plain classes.
 */
final class PluginJars {

    private PluginJars() {
    }

    // a folder of this test's own under target
    static Path directory(String name) {
        try {
            return Files.createTempDirectory(Files.createDirectories(Path.of("target", "plugin-tests")), name + "-")
                    .toAbsolutePath();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // dc's modules, as the test runs with them
    static String modulePath() {
        return System.getProperty("jdk.module.path");
    }

    /**
     * Builds a jar.
     *
     * @param jar     the jar to write
     * @param files   the sources ({@code module-info.java}, {@code package/Class.java}) and the resources, each as its
     *                path in the jar and its text
     * @param against the jars of the plug-in's own libraries it is compiled against
     * @return the jar
     */
    static Path jar(Path jar, Map<String, String> files, Path... against) {
        try {
            Path work = directory("build");
            Path sources = work.resolve("src");
            Path classes = Files.createDirectories(work.resolve("classes"));
            List<String> compiled = new ArrayList<>();
            boolean module = files.containsKey("module-info.java");
            for (Map.Entry<String, String> file : files.entrySet()) {
                boolean java = file.getKey().endsWith(".java");
                Path path = (java ? sources : classes).resolve(file.getKey());
                Files.createDirectories(path.getParent());
                Files.writeString(path, file.getValue());
                if (java) {
                    compiled.add(path.toString());
                }
            }
            if (!compiled.isEmpty()) {
                StringBuilder path = new StringBuilder(modulePath());
                for (Path library : against) {
                    path.append(java.io.File.pathSeparatorChar).append(library);
                }
                List<String> arguments = new ArrayList<>(List.of("--release", "27", "-proc:none", "-d",
                        classes.toString(), module ? "--module-path" : "--class-path", path.toString()));
                arguments.addAll(compiled);
                ByteArrayOutputStream messages = new ByteArrayOutputStream();
                int status = ToolProvider.getSystemJavaCompiler().run(null, messages, messages,
                        arguments.toArray(String[]::new));
                if (status != 0) {
                    throw new IllegalStateException(messages.toString(StandardCharsets.UTF_8));
                }
            }
            Files.createDirectories(jar.getParent());
            try (OutputStream out = Files.newOutputStream(jar);
                 JarOutputStream zip = new JarOutputStream(out);
                 Stream<Path> walk = Files.walk(classes)) {
                for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
                    zip.putNextEntry(new JarEntry(classes.relativize(file).toString().replace('\\', '/')));
                    Files.copy(file, zip);
                    zip.closeEntry();
                }
            }
            return jar;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
