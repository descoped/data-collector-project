package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.document.FileBodyHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a recrawl keeps of the earlier crawl it compares with, one message of its topic at a time ({@link #add}): of
 * each entry whose document that crawl stored ({@code stored}), or found unchanged, what the next request asks with and
 * compares to, where the document is, and the page's links. Of any other entry nothing is kept: a recrawl asks for it as
 * if it never had.
 * <p>
 * <b>Memory.</b> A few short texts an entry are kept in memory. The links of a page are written to a temporary file of
 * the run's own that only its owner can access, each page's encrypted with a key that is only in memory (the store they
 * come from may encrypt them), and read back when the page is unchanged; {@link #close} deletes the file.
 * <p>
 * Every entry is added by one thread before any is read; {@link #get} and {@link #links} may then be called by many.
 */
public final class EarlierCrawl implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EarlierCrawl.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DOCUMENT = "document";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int KEY_BITS = 256;
    private static final int TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;

    private final String topic;
    private final Map<String, Entry> entries = new HashMap<>();
    // one text of each topic that holds documents, shared by the entries
    private final Map<String, String> topics = new HashMap<>();
    private SecretKey key;
    private Path file;
    private RandomAccessFile spill;
    private long pages;

    /**
     * What a recrawl keeps of an earlier crawl's topic, with nothing added.
     *
     * @param topic the topic of the earlier crawl
     */
    public EarlierCrawl(String topic) {
        this.topic = Objects.requireNonNull(topic, "topic");
    }

    /**
     * What is kept of an entry of the earlier crawl.
     *
     * @param kind       the kind of its document
     * @param kept       where its document is, and what the source said of it
     * @param lastmod    the {@code lastmod} its sitemap gave then, or {@code null}
     * @param requested  when it was last asked for, or {@code null} when that crawl kept no time
     * @param overridden whether its record says the override let it through or lifted a directive of its page
     * @param links      where its page's links are, or {@code null} when its record has none
     */
    public record Entry(String kind, CrawlRecord.Kept kept, String lastmod, String requested, boolean overridden,
                        Listed links) {
    }

    /**
     * Where the links of a page are in the file, and whether its record lists them all.
     *
     * @param at     where they start
     * @param length how many bytes they are
     * @param nonce  the number their encryption was given
     * @param all    whether the record lists every link of the page
     */
    public record Listed(long at, int length, long nonce, boolean all) {
    }

    /**
     * Adds a message of the earlier crawl's topic.
     *
     * @param position the message's position
     * @param crawl    its record ({@code crawl}), or {@code null} when it has none
     * @param manifest its manifest, or {@code null}
     * @throws IllegalStateException when the message is not an entry of a crawl of this rule; the message holds nothing
     *                               of it
     */
    public void add(String position, byte[] crawl, byte[] manifest) {
        JsonNode node = read(crawl);
        if (node.path("rule").asInt(-1) != CanonicalUrl.RULE || !node.path("outcome").isTextual()) {
            throw unreadable();
        }
        String outcome = node.get("outcome").asText();
        CrawlRecord.Kept kept;
        if (CrawlRecord.Outcome.STORED.label().equals(outcome)) {
            kept = stored(manifest);
        } else if (CrawlRecord.Outcome.UNCHANGED.label().equals(outcome)) {
            String holds = text(node.path(DOCUMENT), "topic");
            String sha256 = text(node, "sha-256");
            kept = holds == null || sha256 == null ? null : new CrawlRecord.Kept(shared(holds), text(node, "etag"),
                    text(node, "last-modified"), sha256, text(node, "final-url"));
        } else {
            return;
        }
        String kind = text(node, "kind");
        if (kept == null || kind == null) {
            return;
        }
        entries.put(position, new Entry(shared(kind), kept, text(node, "lastmod"), time(node.get("requested")),
                "overridden".equals(text(node, "robots")), links(node.get("links"))));
    }

    /**
     * What is kept of an entry.
     *
     * @param position the entry's position
     * @return what is kept, or {@code null} when the earlier crawl had no document of it
     */
    public Entry get(String position) {
        return entries.get(position);
    }

    /**
     * The links the record of an unchanged page lists, in the page's order.
     *
     * @param listed where they are
     * @return the links
     */
    public List<Links.Link> links(Listed listed) {
        byte[] bytes = new byte[listed.length()];
        try {
            synchronized (this) {
                spill.seek(listed.at());
                spill.readFully(bytes);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String text = new String(crypt(Cipher.DECRYPT_MODE, listed.nonce(), bytes), StandardCharsets.UTF_8);
        List<Links.Link> links = new ArrayList<>();
        // a line a link: its fate, a tab and its URL, which a canonical URL holds no line break or tab of
        text.lines().forEach(line -> {
            int tab = line.indexOf('\t');
            String url = line.substring(tab + 1);
            links.add(new Links.Link(url.isEmpty() ? null : url, fate(line.substring(0, tab))));
        });
        return links;
    }

    /**
     * Forgets what is kept and deletes the temporary file. A file that cannot be closed or deleted is logged, and fails
     * nothing: the crawl has what it needed of it, and what the file holds is encrypted with a key that is gone.
     */
    @Override
    public synchronized void close() {
        entries.clear();
        try {
            if (spill != null) {
                spill.close();
            }
        } catch (IOException e) {
            LOG.warn("The temporary file of an earlier crawl's links cannot be closed: {}", file, e);
        }
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            LOG.warn("The temporary file of an earlier crawl's links cannot be deleted: {}", file, e);
        }
        spill = null;
        file = null;
    }

    // the temporary file of the links, or null while there is none; for the tests
    synchronized Path file() {
        return file;
    }

    // the document of a stored entry, as the manifest of its message has it
    private CrawlRecord.Kept stored(byte[] manifest) {
        if (manifest == null) {
            return null;
        }
        for (JsonNode content : read(manifest)) {
            JsonNode metadata = content.path("metadata");
            if (DOCUMENT.equals(text(metadata, "content-key"))) {
                String sha256 = text(metadata, "sha-256");
                String finalUrl = text(metadata, "final-url");
                if (sha256 == null) {
                    return null;
                }
                return new CrawlRecord.Kept(topic, text(metadata, "etag"), text(metadata, "last-modified"), sha256,
                        finalUrl == null ? null : CanonicalUrl.of(finalUrl));
            }
        }
        return null;
    }

    private Listed links(JsonNode links) {
        if (links == null) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        int listed = 0;
        for (JsonNode link : links.path("listed")) {
            String url = text(link, "url");
            // checked now, before anything is sent: the line is read back when the page is unchanged
            if (url != null && (url.indexOf('\n') >= 0 || url.indexOf('\r') >= 0 || url.indexOf('\t') >= 0)) {
                throw unreadable();
            }
            text.append(fate(text(link, "fate")).label()).append('\t').append(url == null ? "" : url).append('\n');
            listed++;
        }
        long nonce = ++pages;
        byte[] bytes = crypt(Cipher.ENCRYPT_MODE, nonce, text.toString().getBytes(StandardCharsets.UTF_8));
        try {
            if (spill == null) {
                file = FileBodyHandler.createOwnerOnlyTempFile();
                spill = new RandomAccessFile(file.toFile(), "rw");
            }
            long at = spill.length();
            spill.seek(at);
            spill.write(bytes);
            return new Listed(at, bytes.length, nonce, listed == links.path("total").asInt(-1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // each page under the run's key with a number of its own, which no other page has
    private byte[] crypt(int mode, long nonce, byte[] bytes) {
        try {
            if (key == null) {
                KeyGenerator keys = KeyGenerator.getInstance("AES");
                keys.init(KEY_BITS);
                key = keys.generateKey();
            }
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS,
                    ByteBuffer.allocate(NONCE_BYTES).putLong(NONCE_BYTES - Long.BYTES, nonce).array()));
            return cipher.doFinal(bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The JDK cannot encrypt with AES", e);
        }
    }

    private String shared(String text) {
        return topics.computeIfAbsent(text, same -> same);
    }

    private static Links.Fate fate(String label) {
        for (Links.Fate fate : Links.Fate.values()) {
            if (fate.label().equals(label)) {
                return fate;
            }
        }
        throw unreadable();
    }

    private static JsonNode read(byte[] json) {
        if (json == null) {
            throw unreadable();
        }
        try {
            JsonNode node = JSON.readTree(json);
            if (node == null) {
                throw unreadable();
            }
            return node;
        } catch (IOException _) {
            throw unreadable();
        }
    }

    // when an entry was last asked for, or null when its record says none: checked now, before anything is sent, as a
    // recrawl reads the time only when it decides on the entry
    private static String time(JsonNode value) {
        if (value == null) {
            return null;
        }
        if (!value.isTextual()) {
            throw unreadable();
        }
        try {
            Instant.parse(value.asText());
        } catch (DateTimeParseException _) {
            throw unreadable();
        }
        return value.asText();
    }

    // the text of a field, or null when it has none
    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }

    private static IllegalStateException unreadable() {
        return new IllegalStateException("A message of the earlier crawl's topic is not an entry of a crawl of rule "
                + CanonicalUrl.RULE);
    }
}
