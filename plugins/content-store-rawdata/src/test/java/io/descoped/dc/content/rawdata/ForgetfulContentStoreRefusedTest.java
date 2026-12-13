package io.descoped.dc.content.rawdata;

import java.util.List;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.testkit.contract.ContentStoreContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The content store contract refuses a store that keeps its last positions across a restart but not what a resumed run
 * reads with them: the last message of a topic, or a topic read to a position. The store made here is the filesystem
 * store, and the second one a test makes (the store after a restart) forgets what the first wrote, in one of those
 * two calls.
 */
class ForgetfulContentStoreRefusedTest {

    @TempDir
    Path folder;

    private enum Forgets {
        NOTHING,
        THE_LAST_MESSAGE,
        A_READ_TO_A_POSITION
    }

    private final class Contract extends ContentStoreContract {

        private final Forgets forgets;
        private int opened;

        Contract(Forgets forgets) {
            this.forgets = forgets;
        }

        @Override
        protected ContentStore store(Map<String, String> limits) {
            Map<String, String> configuration = new LinkedHashMap<>(limits);
            configuration.put("rawdata.client.provider", "filesystem");
            configuration.put("filesystem.storage-folder", directory("store"));
            configuration.put("local-temp-folder", directory("temp"));
            configuration.put("avro-file.max.seconds", "3600");
            configuration.put("avro-file.max.bytes", "67108864");
            configuration.put("avro-file.sync.interval", "200");
            configuration.put("listing.min-interval-seconds", "0");
            ContentStore store = ContentStoreProvider.open("rawdata", configuration);
            return opened++ == 0 || forgets == Forgets.NOTHING ? store : forgetting(store);
        }

        private ContentStore forgetting(ContentStore store) {
            return (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(),
                    new Class<?>[]{ContentStore.class}, (proxy, method, arguments) -> {
                        if (forgets == Forgets.THE_LAST_MESSAGE && method.getName().equals("last")) {
                            return false;
                        }
                        if (forgets == Forgets.A_READ_TO_A_POSITION && method.getName().equals("read")
                                && method.getParameterCount() == 3 && method.getParameterTypes()[1] == String.class) {
                            return null;
                        }
                        try {
                            return method.invoke(store, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        @Override
        protected Map<String, String> limitsConfiguration(int maxPositionBytes, int maxPublishBytes) {
            Map<String, String> configuration = new LinkedHashMap<>();
            configuration.put(RawdataLimits.MAX_POSITION_BYTES, String.valueOf(maxPositionBytes));
            configuration.put(RawdataLimits.MAX_PUBLISH_BYTES, String.valueOf(maxPublishBytes));
            return configuration;
        }

        @Override
        protected ContentStoreLimits defaultLimits() {
            return new ContentStoreLimits(RawdataLimits.DEFAULT.maxPositionBytes(), RawdataLimits.DEFAULT.maxPublishBytes());
        }

        // the names the rawdata client refuses
        @Override
        protected List<String> notTopics() {
            return List.of("", "bad name", "-starts-with-a-dash", "a/b", "../up", "x".repeat(101));
        }

        @Override
        protected String longestTopic() {
            return "x".repeat(100);
        }

        @Override
        protected boolean keepsContent() {
            return true;
        }

        @Override
        protected boolean keepsPositionsAfterClose() {
            return true;
        }
    }

    private String directory(String name) {
        try {
            return Files.createDirectories(folder.resolve(name)).toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aStoreThatReadsWhatAnEarlierStoreWroteIsNotRefused() {
        assertDoesNotThrow(new Contract(Forgets.NOTHING)::thatTheLastPositionsOutliveTheStoreOnlyWhereItKeepsThem);
    }

    @Test
    void aStoreWhoseLastMessageForgetsWhatAnEarlierStoreWroteIsRefused() {
        assertThrows(AssertionFailedError.class,
                new Contract(Forgets.THE_LAST_MESSAGE)::thatTheLastPositionsOutliveTheStoreOnlyWhereItKeepsThem);
    }

    @Test
    void aStoreWhoseReadForgetsWhatAnEarlierStoreWroteIsRefused() {
        assertThrows(AssertionFailedError.class,
                new Contract(Forgets.A_READ_TO_A_POSITION)::thatTheLastPositionsOutliveTheStoreOnlyWhereItKeepsThem);
    }
}
