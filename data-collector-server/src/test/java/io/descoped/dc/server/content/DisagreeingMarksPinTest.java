package io.descoped.dc.server.content;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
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

/*
 * Finding N7, reproduced (plan row 0.5c), pinned as it is: when the two resume marks disagree, a page of entries is
 * lost and the run completes. On the filesystem provider, as CrashResumeTest: a process uploads pages 1 and 11 and
 * their entries; the next one writes page 21 and its entries 21 to 30 and crashes before anything of it is uploaded.
 * Then the buffer folder of the entry topic is lost and the page topic's is kept, so the page topic ends at 21 and the
 * entry topic at 20. The resumed run asks from 21 again, finds page 21 committed and the last committed entry not in
 * it, takes that entry to be in a later page (CommittedPositions.committedInPage), and discards 21 to 30 as written
 * before.
 */
@ExtendWith(TestServerExtension.class)
class DisagreeingMarksPinTest {

    static final String TOPIC = "crash";
    static final String PAGE_TOPIC = "crash-pages";

    @Inject
    TestServer testServer;

    @Test
    void thatALostEntryBufferLosesTheEntriesOfThePageThePageTopicKept() throws Exception {
        Path root = Path.of("target", "disagreeing-marks-test", UUID.randomUUID().toString()).toAbsolutePath();
        Path store = Files.createDirectories(root.resolve("store"));

        // the first process ends well: closing its store uploads pages 1 and 11 and entries 1 to 20
        Map<String, String> first = CrashResumeTest.configuration(store, Files.createDirectories(root.resolve("temp-first")));
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", first)) {
            CrashResumeTest.run(contentStore, first, CrashResumeTest.specification(testServer, 20));
        }

        // the second process writes page 21 and entries 21 to 30, and crashes: its store is left open on purpose
        Path crashedTemp = Files.createDirectories(root.resolve("temp-crashed"));
        Map<String, String> second = CrashResumeTest.configuration(store, crashedTemp);
        ContentStore crashed = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", second);
        CrashResumeTest.run(crashed, second, CrashResumeTest.specification(testServer, 30));

        // the next process starts on the page topic's buffer folder alone: the entry topic's is lost
        Path resumedTemp = root.resolve("temp-resumed");
        CrashResumeTest.copy(crashedTemp.resolve(PAGE_TOPIC), resumedTemp.resolve(PAGE_TOPIC));
        Map<String, String> third = CrashResumeTest.configuration(store, resumedTemp);
        try (ContentStore resumed = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", third)) {
            CrashResumeTest.run(resumed, third, CrashResumeTest.specification(testServer, 50));
        }

        Map<String, String> reading = CrashResumeTest.configuration(store, Files.createDirectories(root.resolve("temp-reader")));
        try (ContentStore reader = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", reading)) {
            List<Long> withoutTheLostPage = LongStream.concat(LongStream.rangeClosed(1, 20), LongStream.rangeClosed(31, 50)).boxed().toList();
            assertEquals(withoutTheLostPage, CrashResumeTest.positions(reader, TOPIC), "entries 21 to 30 are missing, and the run completed");
            assertEquals(List.of(1L, 11L, 21L, 31L, 41L), CrashResumeTest.positions(reader, PAGE_TOPIC), "every page once");
        }
    }
}
