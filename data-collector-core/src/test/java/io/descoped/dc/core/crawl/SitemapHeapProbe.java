package io.descoped.dc.core.crawl;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads a sitemap file and prints how many pages it gave: the program {@link SitemapReaderTest} runs in a JVM with a
 * small heap. It keeps no entry.
 */
final class SitemapHeapProbe {

    private SitemapHeapProbe() {
    }

    public static void main(String[] args) throws IOException {
        int[] pages = {0};
        try (InputStream in = Files.newInputStream(Path.of(args[0]))) {
            SitemapReader.Summary summary = SitemapReader.read(in, entry -> pages[0]++, entry -> {
                throw new IllegalStateException("not an index");
            });
            System.out.println(pages[0] + " pages, " + summary.skipped() + " skipped");
        }
    }
}
