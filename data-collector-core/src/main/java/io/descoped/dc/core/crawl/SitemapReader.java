package io.descoped.dc.core.crawl;

import io.descoped.dc.core.document.ParseFailure;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * Reads a sitemap (sitemaps.org) as a stream, one entry at a time: a {@code urlset} of pages, a {@code sitemapindex}
 * of sitemaps, or a plain list of URLs in UTF-8, one a line, each compressed with gzip or not. What the document is
 * comes from its content: gzip by its first two bytes, XML by the {@code <} it starts with.
 * <p>
 * The entries are given in the document's order, as they are read. The caller decides whether to read the sitemaps of
 * an index, and how deep. An element of an XML sitemap counts in the namespace of the root element only, so the
 * {@code loc} of an extension, an image's for one, is no entry.
 * <p>
 * The limits of the standard hold: at most {@value #MAX_ENTRIES} entries, and {@value #MAX_BYTES} bytes uncompressed.
 * A document over one of them, or one that cannot be read, fails with a {@link SitemapException}. The entries before
 * the failure have been given by then, so only a read that returns has listed the whole sitemap.
 * <p>
 * A document with a DOCTYPE is refused, so no entity is declared and nothing outside the document is read.
 */
public final class SitemapReader {

    /**
     * The most entries of one sitemap or index.
     */
    public static final int MAX_ENTRIES = 50_000;

    /**
     * The most bytes of one sitemap or index, uncompressed: 50 MB.
     */
    public static final int MAX_BYTES = 52_428_800;

    // how far into a document the < of an XML one is looked for
    private static final int LOOK_AHEAD = 4096;

    private final Consumer<SitemapEntry> pages;
    private final Consumer<SitemapEntry> sitemaps;
    private boolean index;
    private int entries;
    private int skipped;

    private SitemapReader(Consumer<SitemapEntry> pages, Consumer<SitemapEntry> sitemaps) {
        this.pages = pages;
        this.sitemaps = sitemaps;
    }

    /**
     * What a read sitemap was.
     *
     * @param index   whether it is an index, whose entries are sitemaps
     * @param entries the entries it has, those skipped too
     * @param skipped the entries that were not given, as their {@code loc} is not an absolute {@code http} or
     *                {@code https} URL of less than 2,048 characters, or is not there
     */
    public record Summary(boolean index, int entries, int skipped) {
    }

    /**
     * Reads a sitemap to its end.
     *
     * @param document the bytes of the sitemap, which are not closed
     * @param pages    is given each page of a {@code urlset} or a list
     * @param sitemaps is given each sitemap of an index
     * @return what the sitemap was
     * @throws IOException      when the bytes cannot be read
     * @throws SitemapException when they are not a sitemap that can be read, or one over a limit of the standard
     */
    public static Summary read(InputStream document, Consumer<SitemapEntry> pages, Consumer<SitemapEntry> sitemaps)
            throws IOException {
        PushbackInputStream start = new PushbackInputStream(notClosing(document), 2);
        byte[] magic = start.readNBytes(2);
        start.unread(magic);
        boolean gzip = magic.length == 2 && magic[0] == (byte) GZIPInputStream.GZIP_MAGIC
                && magic[1] == (byte) (GZIPInputStream.GZIP_MAGIC >> 8);
        try (Bounded content = new Bounded(gzip ? new GZIPInputStream(start) : start);
             InputStream buffered = new BufferedInputStream(content)) {
            SitemapReader reader = new SitemapReader(pages, sitemaps);
            try {
                if (isXml(buffered)) {
                    reader.xml(buffered, content);
                } else {
                    reader.list(buffered);
                }
            } catch (IOException e) {
                if (content.tooLarge) {
                    throw tooLarge();
                }
                throw e;
            }
            return new Summary(reader.index, reader.entries, reader.skipped);
        } catch (ZipException | EOFException e) {
            if (!gzip) {
                throw e;
            }
            throw new SitemapException("A gzip sitemap cannot be uncompressed: " + e.getClass().getSimpleName());
        }
    }

    // XML starts with <, after a byte order mark and white space; UTF-16 has a zero byte beside each
    private static boolean isXml(InputStream document) throws IOException {
        document.mark(LOOK_AHEAD);
        int b = document.read();
        for (int looked = 1; looked < LOOK_AHEAD && b >= 0 && isBeforeMarkup(b); looked++) {
            b = document.read();
        }
        document.reset();
        return b == '<';
    }

    private static boolean isBeforeMarkup(int b) {
        return b == ' ' || b == '\t' || b == '\r' || b == '\n' || b == 0
                || b == 0xef || b == 0xbb || b == 0xbf || b == 0xfe || b == 0xff;
    }

    private void list(InputStream document) throws IOException {
        Reader text = new InputStreamReader(document, StandardCharsets.UTF_8);
        char[] chunk = new char[8192];
        Value line = new Value();
        boolean first = true;
        for (int length = text.read(chunk); length >= 0; length = text.read(chunk)) {
            for (int i = 0; i < length; i++) {
                char c = chunk[i];
                if (c == '\n' || c == '\r') {
                    listed(line);
                    line = new Value();
                } else if (!first || c != '﻿') {
                    line.append(c);
                }
                first = false;
            }
        }
        listed(line);
    }

    private void listed(Value line) {
        if (!line.isEmpty()) {
            count();
            give(line, null, pages);
        }
    }

    private void xml(InputStream document, Bounded content) throws IOException {
        try {
            XMLStreamReader reader = factory().createXMLStreamReader(document);
            try {
                elements(reader);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            // the parser wraps what the bytes failed with, a limit of ours too
            if (content.failure != null) {
                throw content.failure;
            }
            throw unreadable(e);
        }
    }

    private void elements(XMLStreamReader reader) throws XMLStreamException {
        String namespace = null;
        String entryName = null;
        Value loc = null;
        Value lastmod = null;
        Value open = null;
        boolean inEntry = false;
        int depth = 0;
        while (hasNext(reader)) {
            switch (next(reader)) {
                case XMLStreamConstants.START_ELEMENT -> {
                    depth++;
                    if (depth == 1) {
                        namespace = reader.getNamespaceURI();
                        entryName = entryName(reader.getLocalName());
                    } else if (depth == 2) {
                        inEntry = is(reader, namespace, entryName);
                        if (inEntry) {
                            count();
                            loc = null;
                            lastmod = null;
                        }
                    } else if (depth == 3 && inEntry) {
                        if (loc == null && is(reader, namespace, "loc")) {
                            loc = new Value();
                            open = loc;
                        } else if (lastmod == null && is(reader, namespace, "lastmod")) {
                            lastmod = new Value();
                            open = lastmod;
                        }
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (open != null && depth == 3) {
                        char[] chars = reader.getTextCharacters();
                        for (int i = 0; i < reader.getTextLength(); i++) {
                            open.append(chars[reader.getTextStart() + i]);
                        }
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    if (depth == 3) {
                        open = null;
                    } else if (depth == 2 && inEntry) {
                        give(loc, lastmod, index ? sitemaps : pages);
                        inEntry = false;
                    }
                    depth--;
                }
                default -> {
                    // comments and processing instructions say nothing of an entry
                }
            }
        }
    }

    private String entryName(String root) {
        return switch (root) {
            case "urlset" -> "url";
            case "sitemapindex" -> {
                index = true;
                yield "sitemap";
            }
            default -> throw new SitemapException("Not a sitemap: the root element is neither urlset nor"
                    + " sitemapindex");
        };
    }

    private static boolean is(XMLStreamReader reader, String namespace, String name) {
        return name.equals(reader.getLocalName()) && Objects.equals(namespace, reader.getNamespaceURI());
    }

    private void count() {
        if (++entries > MAX_ENTRIES) {
            throw new SitemapException("A sitemap lists more than " + MAX_ENTRIES
                    + " entries, the most the standard allows");
        }
    }

    private void give(Value loc, Value lastmod, Consumer<SitemapEntry> to) {
        URI url = loc == null || loc.cut ? null : WebUrls.absolute(loc.text());
        if (url == null) {
            skipped++;
            return;
        }
        to.accept(new SitemapEntry(url, lastmod == null || lastmod.cut ? null : LastModified.parse(lastmod.text())));
    }

    private static XMLInputFactory factory() {
        // the JDK's own parser, whatever else the class path holds: the properties below are its
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty("jdk.xml.dtd.support", "deny");
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        // The JDK counts each &amp; of a document towards these limits, 100,000 by default, which a large sitemap
        // passes. Without a DTD no entity grows, so the size of the document bounds them.
        factory.setProperty("jdk.xml.maxGeneralEntitySizeLimit", String.valueOf(MAX_BYTES));
        factory.setProperty("jdk.xml.totalEntitySizeLimit", String.valueOf(MAX_BYTES));
        return factory;
    }

    private static boolean hasNext(XMLStreamReader reader) throws XMLStreamException {
        try {
            return reader.hasNext();
        } catch (RuntimeException e) {
            throw unreadable(e);
        }
    }

    // some malformed documents make the JDK's parser fail with a runtime exception, whose message may show a part
    private static int next(XMLStreamReader reader) throws XMLStreamException {
        try {
            return reader.next();
        } catch (RuntimeException e) {
            throw unreadable(e);
        }
    }

    private static SitemapException unreadable(Exception failure) {
        return new SitemapException("Not a readable XML sitemap: " + ParseFailure.of(failure));
    }

    private static SitemapException tooLarge() {
        return new SitemapException("A sitemap is larger than " + MAX_BYTES
                + " bytes uncompressed, the most the standard allows");
    }

    private static InputStream notClosing(InputStream in) {
        return new FilterInputStream(in) {
            @Override
            public void close() {
                // the caller's to close
            }
        };
    }

    // the text of a loc, a lastmod or a line, without the space around it, and never longer than a loc may be
    private static final class Value {
        private final StringBuilder text = new StringBuilder();
        private boolean cut;

        void append(char c) {
            boolean space = c == ' ' || c == '\t' || c == '\r' || c == '\n';
            if (text.isEmpty() && space) {
                return;
            }
            if (text.length() < WebUrls.LENGTH_LIMIT) {
                text.append(c);
            } else if (!space) {
                cut = true;
            }
        }

        boolean isEmpty() {
            return text.isEmpty();
        }

        String text() {
            return text.toString().strip();
        }
    }

    // the uncompressed bytes: counts them, stops over the limit, and keeps what they failed with
    private static final class Bounded extends FilterInputStream {
        private long count;
        private boolean tooLarge;
        private IOException failure;

        Bounded(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int length = read(one, 0, 1);
            return length < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            try {
                int read = super.read(buffer, offset, length);
                if (read > 0) {
                    count += read;
                    if (count > MAX_BYTES) {
                        tooLarge = true;
                        throw new IOException("over the limit");
                    }
                }
                return read;
            } catch (IOException e) {
                failure = e;
                throw e;
            }
        }

        @Override
        public boolean markSupported() {
            return false;
        }
    }
}
