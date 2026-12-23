package io.descoped.dc.core.crawl;

import io.descoped.dc.api.query.QueryException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.SequenceInputStream;
import java.io.Writer;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SitemapReaderTest {

    // the example of sitemaps.org
    private static final String URLSET = """
            <?xml version="1.0" encoding="UTF-8"?>
            <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
               <url>
                  <loc>http://www.example.com/</loc>
                  <lastmod>2005-01-01</lastmod>
                  <changefreq>monthly</changefreq>
                  <priority>0.8</priority>
               </url>
               <url>
                  <loc>http://www.example.com/catalog?item=12&amp;desc=vacation_hawaii</loc>
                  <changefreq>weekly</changefreq>
               </url>
               <url>
                  <loc>http://www.example.com/catalog?item=73&amp;desc=vacation_new_zealand</loc>
                  <lastmod>2004-12-23</lastmod>
                  <changefreq>weekly</changefreq>
               </url>
               <url>
                  <loc>http://www.example.com/catalog?item=74&amp;desc=vacation_newfoundland</loc>
                  <lastmod>2004-12-23T18:00:15+00:00</lastmod>
                  <priority>0.3</priority>
               </url>
               <url>
                  <loc>http://www.example.com/catalog?item=83&amp;desc=vacation_usa</loc>
                  <lastmod>2004-11-23</lastmod>
               </url>
            </urlset>
            """;

    private static final String INDEX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
               <sitemap>
                  <loc>http://www.example.com/sitemap1.xml.gz</loc>
                  <lastmod>2004-10-01T18:23:17+00:00</lastmod>
               </sitemap>
               <sitemap>
                  <loc>http://www.example.com/sitemap2.xml.gz</loc>
                  <lastmod>2005-01-01</lastmod>
               </sitemap>
            </sitemapindex>
            """;

    private final List<SitemapEntry> pages = new ArrayList<>();
    private final List<SitemapEntry> sitemaps = new ArrayList<>();

    private SitemapReader.Summary read(InputStream document) throws IOException {
        return SitemapReader.read(document, pages::add, sitemaps::add);
    }

    private SitemapReader.Summary read(byte[] document) throws IOException {
        return read(new ByteArrayInputStream(document));
    }

    private SitemapReader.Summary read(String document) throws IOException {
        return read(document.getBytes(StandardCharsets.UTF_8));
    }

    private List<String> locs(List<SitemapEntry> entries) {
        return entries.stream().map(entry -> entry.loc().toString()).toList();
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(compressed)) {
            out.write(bytes);
        }
        return compressed.toByteArray();
    }

    @Test
    void thatTheUrlsetOfTheStandardIsRead() throws IOException {
        SitemapReader.Summary summary = read(URLSET);

        assertEquals(new SitemapReader.Summary(false, 5, 0), summary);
        assertEquals(List.of("http://www.example.com/",
                "http://www.example.com/catalog?item=12&desc=vacation_hawaii",
                "http://www.example.com/catalog?item=73&desc=vacation_new_zealand",
                "http://www.example.com/catalog?item=74&desc=vacation_newfoundland",
                "http://www.example.com/catalog?item=83&desc=vacation_usa"), locs(pages));
        assertEquals(new LastModified("2005-01-01", Instant.parse("2005-01-01T00:00:00Z")), pages.get(0).lastmod());
        assertNull(pages.get(1).lastmod());
        assertEquals(new LastModified("2004-12-23T18:00:15+00:00", Instant.parse("2004-12-23T18:00:15Z")),
                pages.get(3).lastmod());
        assertTrue(sitemaps.isEmpty());
    }

    @Test
    void thatAnIndexGivesSitemaps() throws IOException {
        SitemapReader.Summary summary = read(INDEX);

        assertEquals(new SitemapReader.Summary(true, 2, 0), summary);
        assertEquals(List.of("http://www.example.com/sitemap1.xml.gz", "http://www.example.com/sitemap2.xml.gz"),
                locs(sitemaps));
        assertEquals(Instant.parse("2004-10-01T18:23:17Z"), sitemaps.getFirst().lastmod().instant());
        assertTrue(pages.isEmpty());
    }

    @Test
    void thatAListOfUrlsIsRead() throws IOException {
        SitemapReader.Summary summary = read("﻿http://www.example.com/catalog?item=1\r\n\n"
                + "  http://www.example.com/catalog?item=11  \n"
                + "/relative\n"
                + "https://www.example.com/blåbær");

        assertEquals(new SitemapReader.Summary(false, 4, 1), summary);
        assertEquals(List.of("http://www.example.com/catalog?item=1", "http://www.example.com/catalog?item=11",
                "https://www.example.com/blåbær"), locs(pages));
        assertNull(pages.getFirst().lastmod());
    }

    @Test
    void thatBytesThatAreNotUtf8MakeNoUrlOfALine() throws IOException {
        byte[] list = "http://example.com/ø\nhttp://example.com/a".getBytes(StandardCharsets.ISO_8859_1);

        assertEquals(new SitemapReader.Summary(false, 2, 1), read(list));
    }

    @Test
    void thatTheEscapedUrlOfTheStandardIsRead() throws IOException {
        // sitemaps.org, entity escaping: UTF-8 encoded, URL escaped and entity escaped
        read("<urlset><url><loc>http://www.example.com/%C3%BCmlat.php&amp;q=name</loc></url></urlset>");

        assertEquals(List.of("http://www.example.com/%C3%BCmlat.php&q=name"), locs(pages));
    }

    @Test
    void thatNothingIsAnEmptyList() throws IOException {
        assertEquals(new SitemapReader.Summary(false, 0, 0), read(""));
        assertEquals(new SitemapReader.Summary(false, 0, 0), read(" \n\n"));
    }

    @Test
    void thatGzipIsReadByItsContent() throws IOException {
        assertEquals(5, read(gzip(URLSET.getBytes(StandardCharsets.UTF_8))).entries());
        assertTrue(read(gzip(INDEX.getBytes(StandardCharsets.UTF_8))).index());
        assertEquals(1, read(gzip("http://example.com/a\n".getBytes(StandardCharsets.UTF_8))).entries());
        assertEquals(6, pages.size());
        assertEquals(2, sitemaps.size());
    }

    @Test
    void thatABrokenGzipFails() throws IOException {
        byte[] compressed = gzip(URLSET.getBytes(StandardCharsets.UTF_8));
        byte[] half = Arrays.copyOf(compressed, compressed.length / 2);
        byte[] halfList = Arrays.copyOf(gzip("http://example.com/a\n".repeat(100)
                .getBytes(StandardCharsets.UTF_8)), 30);

        for (byte[] broken : List.of(half, halfList, new byte[]{0x1f, (byte) 0x8b, 0, 0, 0})) {
            SitemapException failure = assertThrows(SitemapException.class, () -> read(broken));
            assertTrue(failure.getMessage().startsWith("A gzip sitemap cannot be uncompressed"), failure.getMessage());
        }
    }

    @Test
    void thatUtf16IsRead() throws IOException {
        assertEquals(5, read(URLSET.replace("UTF-8", "UTF-16").getBytes(StandardCharsets.UTF_16)).entries());
    }

    @Test
    void thatOnlyTheElementsOfTheSitemapCount() throws IOException {
        SitemapReader.Summary summary = read("""
                <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
                        xmlns:image="http://www.google.com/schemas/sitemap-image/1.1"
                        xmlns:x="urn:x">
                  <!-- <url><loc>http://example.com/commented</loc></url> -->
                  <x:url><x:loc>http://example.com/theirs</x:loc></x:url>
                  <url>
                    <image:image><image:loc>http://example.com/image.png</image:loc></image:image>
                    <x:loc>http://example.com/x</x:loc>
                    <loc><![CDATA[http://example.com/a?b&c]]></loc>
                    <loc>http://example.com/second-loc</loc>
                    <news><loc>http://example.com/deeper</loc></news>
                    <lastmod>2026-12-07<x:note>x</x:note></lastmod>
                  </url>
                </urlset>
                """);

        assertEquals(new SitemapReader.Summary(false, 1, 0), summary);
        assertEquals(List.of("http://example.com/a?b&c"), locs(pages));
        assertEquals("2026-12-07", pages.getFirst().lastmod().text());
    }

    @Test
    void thatASitemapWithoutANamespaceIsRead() throws IOException {
        assertEquals(new SitemapReader.Summary(false, 1, 0),
                read("\n  <urlset><url><loc>\n    http://example.com/a\n  </loc></url></urlset>"));
        assertEquals(List.of("http://example.com/a"), locs(pages));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/relative", "example.com/a", "ftp://example.com/a", "mailto:a@example.com",
            "http:relative", "http:///no-host", "http://:80/", "http://user@/", "http://example.com/a b",
            "javascript:alert(1)"})
    void thatALocThatIsNoWebUrlIsSkippedAndCounted(String loc) throws IOException {
        SitemapReader.Summary summary = read("<urlset><url><loc>" + loc + "</loc></url>"
                + "<url><loc>https://example.com/good</loc></url></urlset>");

        assertEquals(new SitemapReader.Summary(false, 2, 1), summary);
        assertEquals(List.of("https://example.com/good"), locs(pages));
    }

    @Test
    void thatAnEntryWithoutALocAndALocTooLongAreSkipped() throws IOException {
        String start = "http://example.com/";
        String longest = start + "a".repeat(2047 - start.length());

        SitemapReader.Summary summary = read("<urlset><url><lastmod>2026-01-01</lastmod></url>"
                + "<url><loc>" + longest + "a</loc></url>"
                + "<url><loc>" + longest + "a".repeat(100_000) + "</loc></url>"
                + "<url><loc>  " + longest + " ".repeat(5000) + "</loc></url></urlset>");

        assertEquals(new SitemapReader.Summary(false, 4, 3), summary);
        assertEquals(List.of(longest), locs(pages));
    }

    @ParameterizedTest
    @CsvSource({
            "2026, 2026-01-01T00:00:00Z",
            "2026-12, 2026-12-01T00:00:00Z",
            "2026-12-07, 2026-12-07T00:00:00Z",
            "2026-12-07T10:15Z, 2026-12-07T10:15:00Z",
            "2026-12-07T10:15:30+01:00, 2026-12-07T09:15:30Z",
            "2026-12-07T10:15:30.45-02:30, 2026-12-07T12:45:30.450Z",
            "2026-12-07T10:15:30.1234567891234Z, 2026-12-07T10:15:30.123456789Z",
    })
    void thatAW3cDateIsTheLastmod(String lastmod, Instant instant) throws IOException {
        read("<urlset><url><loc>http://example.com/</loc><lastmod>" + lastmod + "</lastmod></url></urlset>");

        assertEquals(new LastModified(lastmod, instant), pages.getFirst().lastmod());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "yesterday", "07.12.2026", "2026-13-01", "2026-02-30", "2026-12-07T10:15:30",
            "2026-12-07 10:15:30Z", "2026-12-07T25:00Z", "2026-12-07T10:15+99:00", "20261207"})
    void thatABadLastmodIsNone(String lastmod) throws IOException {
        SitemapReader.Summary summary =
                read("<urlset><url><loc>http://example.com/</loc><lastmod>" + lastmod + "</lastmod></url></urlset>");

        assertEquals(new SitemapReader.Summary(false, 1, 0), summary);
        assertNull(pages.getFirst().lastmod());
    }

    @Test
    void thatABillionLaughsIsRefused() {
        StringBuilder document = new StringBuilder("""
                <?xml version="1.0"?>
                <!DOCTYPE urlset [
                <!ENTITY lol0 "lol">
                """);
        for (int i = 1; i <= 9; i++) {
            document.append("<!ENTITY lol").append(i).append(" \"")
                    .append(("&lol" + (i - 1) + ";").repeat(10)).append("\">\n");
        }
        document.append("]>\n<urlset><url><loc>&lol9;</loc></url></urlset>");

        String laughs = document.toString();
        SitemapException failure = assertThrows(SitemapException.class, () -> read(laughs));

        assertTrue(failure.getMessage().startsWith("Not a readable XML sitemap: XMLStreamException at line 2"),
                failure.getMessage());
        assertFalse(failure.getMessage().contains("lol"));
        assertTrue(pages.isEmpty());
    }

    @Test
    void thatAnExternalEntityIsRefused(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("outside.txt"), "http://example.com/from-outside");
        for (String doctype : List.of(
                "<!DOCTYPE urlset [<!ENTITY e SYSTEM \"" + file.toUri() + "\">]><urlset><url><loc>&e;</loc></url>",
                "<!DOCTYPE urlset SYSTEM \"" + file.toUri() + "\"><urlset><url><loc>&e;</loc></url>",
                "<!DOCTYPE urlset [<!ENTITY % p SYSTEM \"" + file.toUri() + "\"> %p;]><urlset>")) {

            SitemapException failure = assertThrows(SitemapException.class, () -> read(doctype + "</urlset>"));

            assertFalse(failure.getMessage().contains("outside"), failure.getMessage());
        }
        assertTrue(pages.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<!DOCTYPE html><html><body>secret</body></html>",
            "<html><body>secret</body></html>",
            "<rss><channel><link>http://example.com/secret</link></channel></rss>",
            "<urlset><url><loc>http://example.com/secret</loc></url>",
            "<urlset><url><secret></url></urlset>",
            "<urlset><url><loc>&secret;</loc></url></urlset>",
            "<urlset></urlset>secret",
            "<secret:urlset/>",
            "<",
    })
    void thatAFailureShowsNothingOfTheDocument(String document) {
        SitemapException failure = assertThrows(SitemapException.class, () -> read(document));

        assertFalse(failure.getMessage().contains("secret"), failure.getMessage());
        assertNull(failure.getCause());
    }

    @Test
    void thatBytesThatAreNotTheEncodingFail() {
        byte[] document = "<urlset><url><loc>http://example.com/ø</loc></url></urlset>"
                .getBytes(StandardCharsets.ISO_8859_1);

        assertThrows(SitemapException.class, () -> read(document));
    }

    @Test
    void thatAFailureOfTheSourceIsItsOwn() {
        for (String start : List.of("<urlset><url>", "http://example.com/\n", "")) {
            IOException broken = new IOException("the connection is lost");
            InputStream document = new SequenceInputStream(
                    new ByteArrayInputStream(start.getBytes(StandardCharsets.UTF_8)), new InputStream() {
                @Override
                public int read() throws IOException {
                    throw broken;
                }
            });

            assertSame(broken, assertThrows(IOException.class, () -> read(document)));
        }
    }

    @Test
    void thatAFailureOfTheReaderOfTheEntriesIsItsOwn() {
        IllegalStateException full = new IllegalStateException("full");

        InputStream document = new ByteArrayInputStream(URLSET.getBytes(StandardCharsets.UTF_8));
        assertSame(full, assertThrows(IllegalStateException.class, () -> SitemapReader.read(document, entry -> {
            throw full;
        }, sitemaps::add)));
    }

    @Test
    void thatTheDocumentIsNotClosed() throws IOException {
        for (byte[] document : List.of(URLSET.getBytes(StandardCharsets.UTF_8),
                gzip(URLSET.getBytes(StandardCharsets.UTF_8)))) {
            read(new ByteArrayInputStream(document) {
                @Override
                public void close() {
                    throw new AssertionError("closed");
                }
            });
        }
        assertEquals(10, pages.size());
    }

    @Test
    void thatNoMoreThanTheEntriesOfTheStandardAreRead() throws IOException {
        String url = "<url><loc>http://example.com/a</loc></url>";

        assertEquals(50_000, read("<urlset>" + url.repeat(50_000) + "</urlset>").entries());

        pages.clear();
        for (String over : List.of("<urlset>" + url.repeat(50_001) + "</urlset>",
                "http://example.com/a\n".repeat(50_001))) {
            SitemapException failure = assertThrows(SitemapException.class, () -> read(over));
            assertEquals("A sitemap lists more than 50000 entries, the maximum the standard allows",
                    failure.getMessage());
        }
        assertEquals(100_000, pages.size());
    }

    @Test
    void thatADocumentOfTheMostBytesIsReadAndOneByteMoreIsNot() throws IOException {
        byte[] start = "<urlset>".getBytes(StandardCharsets.UTF_8);
        byte[] end = "</urlset>".getBytes(StandardCharsets.UTF_8);
        int room = SitemapReader.MAX_BYTES - start.length - end.length;

        assertEquals(0, read(padded(start, room, end)).entries());

        String tooLarge = "A sitemap is larger than 52428800 bytes uncompressed, the maximum the standard allows";
        InputStream oneMore = padded(start, room + 1, end);
        assertEquals(tooLarge, assertThrows(SitemapException.class, () -> read(oneMore)).getMessage());
        // the byte too many after the root element, and of a list
        InputStream afterTheRoot = padded("<urlset></urlset>".getBytes(StandardCharsets.UTF_8),
                SitemapReader.MAX_BYTES, new byte[0]);
        assertEquals(tooLarge, assertThrows(SitemapException.class, () -> read(afterTheRoot)).getMessage());
        InputStream list = padded(new byte[0], SitemapReader.MAX_BYTES + 1, new byte[0]);
        assertEquals(tooLarge, assertThrows(SitemapException.class, () -> read(list)).getMessage());
        // compressed to a few kilobytes
        byte[] bomb = gzip(padded(start, SitemapReader.MAX_BYTES, end).readAllBytes());
        assertTrue(bomb.length < 100_000);
        assertEquals(tooLarge, assertThrows(SitemapException.class, () -> read(bomb)).getMessage());
    }

    private static InputStream padded(byte[] start, int spaces, byte[] end) {
        InputStream padding = new InputStream() {
            private int left = spaces;

            @Override
            public int read() {
                return left-- > 0 ? ' ' : -1;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                if (left <= 0) {
                    return -1;
                }
                int give = Math.min(length, left);
                Arrays.fill(buffer, offset, offset + give, (byte) ' ');
                left -= give;
                return give;
            }
        };
        return new SequenceInputStream(new SequenceInputStream(new ByteArrayInputStream(start), padding),
                new ByteArrayInputStream(end));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void thatTheLargestSitemapIsReadWithASmallHeap(boolean gzip, @TempDir Path folder)
            throws IOException, InterruptedException, URISyntaxException {
        Path sitemap = folder.resolve("sitemap");
        long uncompressed = writeLargest(sitemap, gzip);
        assertTrue(uncompressed <= SitemapReader.MAX_BYTES && uncompressed > SitemapReader.MAX_BYTES - 100_000,
                "bytes: " + uncompressed);

        // a JVM of its own, whose heap cannot hold the document
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-preview", "-Xmx32m", "-XX:+ExitOnOutOfMemoryError",
                "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                "-cp", String.join(System.getProperty("path.separator"), classesOf(SitemapReader.class),
                classesOf(SitemapHeapProbe.class),
                Path.of(QueryException.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString()),
                SitemapHeapProbe.class.getName(), sitemap.toString())
                .redirectErrorStream(true)
                .redirectOutput(folder.resolve("output").toFile())
                .start();
        try {
            assertTrue(process.waitFor(2, TimeUnit.MINUTES), "the probe did not end");
        } finally {
            process.destroyForcibly();
        }
        List<String> output = Files.readAllLines(folder.resolve("output"));

        assertEquals(0, process.exitValue(), String.join("\n", output));
        assertEquals("50000 pages, 0 skipped", output.getLast(), String.join("\n", output));
    }

    // 50,000 entries that together are just under 50 MB, each with entity references
    private static long writeLargest(Path file, boolean gzip) throws IOException {
        String head = """
                <?xml version="1.0" encoding="UTF-8"?>
                <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                """;
        String tail = "</urlset>\n";
        int entry = (SitemapReader.MAX_BYTES - head.length() - tail.length()) / SitemapReader.MAX_ENTRIES;
        long bytes = head.length() + tail.length();
        OutputStream out = Files.newOutputStream(file);
        try (Writer writer = new BufferedWriter(new OutputStreamWriter(
                gzip ? new GZIPOutputStream(out) : out, StandardCharsets.US_ASCII))) {
            writer.write(head);
            for (int i = 0; i < SitemapReader.MAX_ENTRIES; i++) {
                String start = "<url><loc>https://www.example.com/page/" + i + "?a=1&amp;b=2&amp;c=3&amp;d=";
                String end = "</loc><lastmod>2026-12-07T10:15:30+01:00</lastmod></url>\n";
                String line = start + "x".repeat(entry - start.length() - end.length()) + end;
                writer.write(line);
                bytes += line.length();
            }
            writer.write(tail);
        }
        return bytes;
    }

    // the folder of the class files a class is read from: the tests are patched into the module, so the class's own
    // code source names the module's folder
    private static String classesOf(Class<?> type) throws URISyntaxException {
        URI resource = type.getResource(type.getSimpleName() + ".class").toURI();
        Path path = Path.of(resource).getParent();
        for (int i = 0; i < type.getPackageName().split("\\.").length; i++) {
            path = path.getParent();
        }
        return path.toString();
    }
}
