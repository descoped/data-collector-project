package io.descoped.dc.server.content;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * Two workers built without a content store, one after the other, on one topic in one JVM, as the live sample tests
 * do. Each makes its own store; rawdata-client 3.2 allows one writer per topic, so the second is refused unless the
 * first closed the store it made and the producers of its topic and page topic (C1, C2). The filesystem provider is
 * used because memory and discarding detect no second writer.
 */
@ExtendWith(TestServerExtension.class)
class WorkerClosesWhatItOpenedTest {

    @Inject
    TestServer testServer;

    @Test
    void thatASecondWorkerWithoutAStoreWritesTheSameTopic() throws Exception {
        Path root = Path.of("target", "worker-closes-test", UUID.randomUUID().toString()).toAbsolutePath();
        Path store = Files.createDirectories(root.resolve("store"));
        Path temp = Files.createDirectories(root.resolve("temp"));
        Map<String, String> configuration = CrashResumeTest.configuration(store, temp);

        // no contentStore(...) and no keepContentStoreOpenOnWorkerCompletion: each worker makes its store and owns it
        Worker.newBuilder().specification(CrashResumeTest.specification(testServer, 30)).configuration(configuration).readAhead(15).build().run();
        Worker.newBuilder().specification(CrashResumeTest.specification(testServer, 50)).configuration(configuration).readAhead(15).build().run();

        Map<String, String> reading = CrashResumeTest.configuration(store, Files.createDirectories(root.resolve("temp-reader")));
        try (ContentStore reader = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", reading)) {
            assertEquals(LongStream.rangeClosed(1, 50).boxed().toList(), CrashResumeTest.positions(reader, "crash"), "every entry once, in order");
            assertEquals(CrashResumeTest.PAGES, CrashResumeTest.pages(reader, "crash"), "every page once, in order");
        }
    }

    // the server's case: a store given to the worker is shared, so the worker closes its topics but never the store
    @Test
    void thatAStoreGivenToTheWorkerStaysOpen() throws Exception {
        Path root = Path.of("target", "worker-closes-test", UUID.randomUUID().toString()).toAbsolutePath();
        Map<String, String> configuration = CrashResumeTest.configuration(
                Files.createDirectories(root.resolve("store")), Files.createDirectories(root.resolve("temp")));
        try (ContentStore shared = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder().specification(CrashResumeTest.specification(testServer, 20)).configuration(configuration)
                    .contentStore(shared).build().run();
            assertFalse(shared.isClosed(), "the given store is open after the run");
            Worker.newBuilder().specification(CrashResumeTest.specification(testServer, 30)).configuration(configuration)
                    .contentStore(shared).build().run();
            assertEquals(LongStream.rangeClosed(1, 30).boxed().toList(), CrashResumeTest.positions(shared, "crash"),
                    "a second worker on the shared store writes the same topic");
        }
    }
}
