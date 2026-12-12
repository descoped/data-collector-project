package io.descoped.dc.examples.embedding;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * An application that embeds dc: it reads the text of a specification from its resources, checks it, tries one page of
 * it against a saved response, runs it into a content store, and reads back what the run collected.
 */
public final class Collect {

    private Collect() {
    }

    /**
     * Collects from a source: {@code Collect <base URL>}, the URL that stands in for the origin the text names.
     *
     * @param args the base URL of the source
     * @throws InterruptedException when the reading of the store is interrupted
     */
    public static void main(String[] args) throws InterruptedException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Collect <base URL of the source>");
        }
        Specification specification = specification();

        DryRun.Result page = tryPage(specification, resource("/page.json"));
        page.items().forEach(item -> System.out.println("would store " + item.position()));

        Collected collected = collect(specification, configuration("https://api.example.com=" + args[0]));
        System.out.println(collected.status() + " " + collected.positions());
    }

    // the specification of the application, read into its model and checked: nothing is built or sent
    static Specification specification() {
        // read in the language dc has: its own features and those of the providers on the module path
        ReadResult read = SpecificationReader.read("events.dc",
                new String(resource("/events.dc"), StandardCharsets.UTF_8), SpecificationCheck.language());
        if (read.hasErrors()) {
            throw new PlanException(read.diagnostics());
        }
        SpecificationCheck check = SpecificationCheck.of(read.specification());
        if (check.hasErrors()) {
            throw new PlanException(check.diagnostics());
        }
        return read.specification();
    }

    // a rawdata store in memory; the host mapping sends the requests for the text's origin to the source at hand
    static Map<String, String> configuration(String hostMapping) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.host-mapping", hostMapping);
        return configuration;
    }

    // one page of the feed against a saved response: nothing is sent and nothing stored
    static DryRun.Result tryPage(Specification specification, byte[] page) {
        return DryRun.run(specification, "events",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")), page),
                Map.of(), Map.of(), Map.of());
    }

    // what a run collected: how it ended, and the position and content of each entry of the stream
    record Collected(WorkerStatus status, List<String> positions, List<String> entries) {
    }

    // runs the specification into a store the application opens and closes, and reads the stream back
    static Collected collect(Specification specification, Map<String, String> configuration)
            throws InterruptedException {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(specification)
                    .configuration(configuration)
                    .contentStore(store)
                    .workerObserver(new WorkerObserver(_ -> {
                    }, (_, ended) -> status.set(ended)))
                    .build();
            worker.run(); // returns when nothing of the run runs any more, and throws its failure

            List<String> positions = new ArrayList<>();
            List<String> entries = new ArrayList<>();
            try (ContentStreamConsumer consumer = store.contentStream().consumer(worker.topic())) {
                ContentStreamBuffer buffer;
                while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                    positions.add(buffer.position());
                    entries.add(new String(buffer.get("entry"), StandardCharsets.UTF_8));
                }
            }
            return new Collected(status.get(), positions, entries);
        }
    }

    static byte[] resource(String name) {
        try (InputStream in = Objects.requireNonNull(Collect.class.getResourceAsStream(name), name)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
