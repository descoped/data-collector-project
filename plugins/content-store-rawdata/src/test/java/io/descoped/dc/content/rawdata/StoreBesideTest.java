package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A store beside another (the recovery's): on the same storage, its writes buffered in a folder of its own, the folder
 * of the first with "-" and the purpose after it, so two rawdata clients of one process never share one. What the
 * store beside writes, the first reads.
 */
class StoreBesideTest {

    @TempDir
    Path folder;

    @Test
    void theStoreBesideBuffersInAFolderOfItsOwn() {
        assertEquals(Map.of("local-temp-folder", "/rawdata/temp-recovery", "rawdata.client.provider", "filesystem"),
                RawdataContentStoreProvider.beside(Map.of("local-temp-folder", "/rawdata/temp",
                        "rawdata.client.provider", "filesystem"), "recovery"));
        assertEquals(Map.of("rawdata.client.provider", "memory"),
                RawdataContentStoreProvider.beside(Map.of("rawdata.client.provider", "memory"), "recovery"),
                "a provider without the folder is given the configuration as it is");
    }

    @Test
    void whatTheStoreBesideWritesTheFirstReads() throws Exception {
        Path temp = folder.resolve("temp");
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("rawdata.client.provider", "filesystem");
        configuration.put("filesystem.storage-folder", Files.createDirectories(folder.resolve("store")).toString());
        configuration.put("local-temp-folder", Files.createDirectories(temp).toString());
        configuration.put("avro-file.max.seconds", "3600");
        configuration.put("avro-file.max.bytes", "67108864");
        configuration.put("avro-file.sync.interval", "200");
        configuration.put("listing.min-interval-seconds", "0");
        try (ContentStore first = ContentStoreProvider.open("rawdata", configuration)) {
            try (ContentStore beside = ContentStoreProvider.openBeside("rawdata", "recovery", configuration)) {
                WriterFailureTest.publish(beside, "copy", "a", WriterFailureTest.small("A"));
                assertTrue(Files.isDirectory(folder.resolve("temp-recovery")), "the store beside buffers apart");
            }
            assertEquals(List.of("a"), WriterFailureTest.positions(first, "copy", "a"));
        }
    }

    @Test
    void aPurposeIsLowerCaseWordsJoinedByADash() {
        for (String purpose : List.of("", "Recovery", "re covery", "../recovery", "recovery-", "-recovery",
                "re--covery")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ContentStoreProvider.openBeside("rawdata", purpose, Map.of()), purpose);
        }
    }
}
