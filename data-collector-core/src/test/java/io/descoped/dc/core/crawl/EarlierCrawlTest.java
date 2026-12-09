package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a recrawl keeps of an earlier crawl: a message it cannot read is refused as it is added, before anything is
 * sent, and the temporary file of the links is its owner's alone and fails nothing when it cannot be deleted.
 */
class EarlierCrawlTest {

    private static final String LINK = "{\"url\":\"https://www.site.test/a\",\"fate\":\"followed\"}";

    private static byte[] crawlRecord(String requested, String link) {
        return ("{\"rule\":1,\"url\":\"https://www.site.test/\",\"found\":\"start\",\"depth\":0,"
                + "\"outcome\":\"unchanged\",\"status\":304,\"kind\":\"html\","
                + "\"document\":{\"topic\":\"one\",\"position\":\"p\"},\"sha-256\":\"ab\","
                + (requested == null ? "" : "\"requested\":" + requested + ",")
                + "\"links\":{\"total\":1,\"listed\":[" + link + "]}}").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void whatTheRecrawlReadsLaterIsCheckedAsItIsAdded() {
        try (EarlierCrawl earlier = new EarlierCrawl("one")) {
            earlier.add("p", crawlRecord("\"2026-12-01T10:00:00Z\"", LINK), null);
            assertEquals("2026-12-01T10:00:00Z", earlier.get("p").requested());
            assertEquals(List.of(new Links.Link("https://www.site.test/a", Links.Fate.FOLLOWED)),
                    earlier.links(earlier.get("p").links()));
            for (byte[] wrong : List.of(crawlRecord("\"yesterday\"", LINK), crawlRecord("1764583200", LINK),
                    crawlRecord("null", LINK),
                    crawlRecord(null, "{\"url\":\"https://www.site.test/a\",\"fate\":\"liked\"}"),
                    crawlRecord(null, "{\"url\":\"https://www.site.test/a\"}"),
                    crawlRecord(null, "{\"url\":\"https://www.site.test/a\\nb\",\"fate\":\"followed\"}"))) {
                IllegalStateException refused = assertThrows(IllegalStateException.class,
                        () -> earlier.add("q", wrong, null), () -> new String(wrong, StandardCharsets.UTF_8));
                assertEquals("A message of the earlier crawl's topic is not an entry of a crawl of rule 1",
                        refused.getMessage());
            }
        }
    }

    @Test
    void theFileOfTheLinksIsItsOwnersAloneAndGoesAway() throws IOException {
        Path file;
        try (EarlierCrawl earlier = new EarlierCrawl("one")) {
            earlier.add("p", crawlRecord(null, LINK), null);
            file = earlier.file();
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
            }
            assertFalse(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains("site.test"));
        }
        assertFalse(Files.exists(file));
    }

    // a directory with a file in it stands where the file was, which cannot be deleted as a file
    @Test
    void aFileThatCannotBeDeletedFailsNothing() throws IOException {
        EarlierCrawl earlier = new EarlierCrawl("one");
        earlier.add("p", crawlRecord(null, LINK), null);
        Path file = earlier.file();
        Files.delete(file);
        Files.createDirectory(file);
        Path inside = Files.createFile(file.resolve("inside"));
        try {
            earlier.close();
            assertTrue(Files.exists(inside));
        } finally {
            Files.delete(inside);
            Files.delete(file);
        }
    }
}
