package io.descoped.dc.samples.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.testkit.heap.HeapCanary;
import io.descoped.dc.testkit.heap.HeapDump;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * The subject of {@link JourneyRunTest}'s heap canary ({@link HeapCanary}), in a JVM of its own: a worker that runs a
 * journey which types a secret its secrets provider reads, then the heap dumped. Its arguments: the dump, the worker's
 * configuration as properties, and the text of the specification.
 */
public final class JourneyTypingSubject {

    private JourneyTypingSubject() {
    }

    /**
     * Runs the journey, checks that it stored its two accounts, and dumps the heap.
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
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("bank.dc", text))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            long stored = StreamSnapshot.read(store, "bank").lines().filter(line -> line.startsWith("position "))
                    .count();
            if (stored != 2) {
                throw new IllegalStateException("The journey stored " + stored + " positions, not 2");
            }
        }
        HeapDump.dump(Path.of(args[0]));
    }
}
