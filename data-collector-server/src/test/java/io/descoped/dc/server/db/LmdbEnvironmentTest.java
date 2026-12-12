package io.descoped.dc.server.db;

import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.server.integrity.IntegrityCheckIndex;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static io.descoped.dc.server.db.LmdbEnvironment.removePath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test requires vm arg: --add-opens java.base/java.nio=lmdbjava --add-exports=java.base/sun.nio.ch=lmdbjava
 */
class LmdbEnvironmentTest {

    private static final Logger LOG = LoggerFactory.getLogger(LmdbEnvironmentTest.class);

    // data.collector.lmdb.max-bytes: a number of bytes from 1 MiB, 50 MiB when it is not set; a refusal names the key
    @Test
    void theMostBytesOfADatabaseIsANumberOfBytesFromOneMebibyte() {
        assertEquals(50L << 20, LmdbEnvironment.maxBytes(null));
        assertEquals(50L << 20, LmdbEnvironment.maxBytes(" "));
        assertEquals(4L << 30, LmdbEnvironment.maxBytes(String.valueOf(4L << 30)), "2 GiB or more does not overflow");
        assertEquals("data.collector.lmdb.max-bytes is under 1048576",
                assertThrows(IllegalArgumentException.class, () -> LmdbEnvironment.maxBytes("4096")).getMessage());
        assertEquals("data.collector.lmdb.max-bytes is not a number of bytes",
                assertThrows(IllegalArgumentException.class, () -> LmdbEnvironment.maxBytes("50MB")).getMessage());
    }

    @Test
    void testSequence() {
        Path dbPath = CommonUtils.currentPath().resolve("target").resolve("lmdb");
        removePath(dbPath);

        try (LmdbEnvironment environment = new LmdbEnvironment(null, dbPath, "test-stream")) {
            try (IntegrityCheckIndex index = new IntegrityCheckIndex(environment)) {

                for (int n = 1; n < 100; n++) {
                    {
                        UUID id = TimeOrderedIds.generate();
                        index.writeSequence(id, String.valueOf(n));
                    }

                    if (n == 11 || n == 88) {
                        UUID id = TimeOrderedIds.generate();
                        index.writeSequence(id, String.valueOf(n));
                    }

                    if (n == 88) {
                        UUID id = TimeOrderedIds.generate();
                        index.writeSequence(id, String.valueOf(n));
                    }
                }
                index.commitQueue();

                AtomicReference<SequenceKey> prevSequenceKey = new AtomicReference<>();
                Map<String, Set<SequenceKey>> duplicateMap = new LinkedHashMap<>();
                index.readSequence((sequenceKey, hasNext) -> {
                    if (prevSequenceKey.get() == null) {
                        prevSequenceKey.set(sequenceKey);
                        return;
                    }
                    if (prevSequenceKey.get().position().equals(sequenceKey.position())) {
                        duplicateMap.computeIfAbsent(prevSequenceKey.get().position(), duplicateList -> new TreeSet<>()).add(prevSequenceKey.get());
                        duplicateMap.get(sequenceKey.position()).add(sequenceKey);
                    }
                    prevSequenceKey.set(sequenceKey);
                });

                duplicateMap.forEach((sequenceKey, duplicateList) ->
                        LOG.trace("{}/{}", sequenceKey, duplicateList.stream().map(key ->
                                Long.toString(TimeOrderedIds.timestamp(key.id()) + key.id().getLeastSignificantBits())).collect(Collectors.joining(",")))
                );

                index.readSequence((sequenceKey, hasNext) -> {
                    LOG.trace("{}/{}", sequenceKey.position(), sequenceKey.id());
                });

                // position 11 is written twice and 88 three times
                assertEquals(Set.of("11", "88"), duplicateMap.keySet());
                assertEquals(2, duplicateMap.get("11").size());
                assertEquals(3, duplicateMap.get("88").size());
            }
        }
    }

}
