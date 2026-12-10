package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.heap.HeapCanary;
import io.descoped.dc.testkit.heap.HeapDump;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * The subject of {@link SecretsWipedTest}'s heap canary ({@link HeapCanary}), in a JVM of its own: a worker that runs
 * an {@code oauth} login with the refresh token grant, whose refresh token its secrets provider reads (the vault's
 * copy), proves the provider can write it back, sends it to the issuer of the test's JVM and writes the one the issuer
 * rotates, then the heap dumped. Its arguments: the dump, the worker's configuration as properties, and the text of the
 * specification.
 */
public final class VaultTokenSubject {

    private VaultTokenSubject() {
    }

    /**
     * Runs the specification, which fails the subject when it fails, and dumps the heap.
     *
     * @param args the arguments
     * @throws Exception when the run fails
     */
    public static void main(String[] args) throws Exception {
        Properties properties = new Properties();
        try (Reader in = Files.newBufferedReader(Path.of(args[1]), StandardCharsets.UTF_8)) {
            properties.load(in);
        }
        Map<String, String> configuration = new LinkedHashMap<>();
        properties.stringPropertyNames().forEach(name -> configuration.put(name, properties.getProperty(name)));
        String text = Files.readString(Path.of(args[2]), StandardCharsets.UTF_8);
        Worker.newBuilder()
                .specification(TextModels.read(text))
                .configuration(configuration)
                .build()
                .run();
        HeapDump.dump(Path.of(args[0]));
    }
}
