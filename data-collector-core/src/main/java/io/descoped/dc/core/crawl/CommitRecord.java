package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A commit of a crawl's frontier, as its page topic keeps it under its {@link CrawlMark}, content key {@code commit}:
 * a JSON object of rule 1 of a crawl's records ({@link CanonicalUrl#RULE}).
 * <p>
 * A record of the seeding has the entries appended (the crawl's URL, then the sitemaps' entries, at most
 * {@value #MOST_APPENDS} a record), the sitemaps the crawl came to since the record before, and {@code seeded}, true
 * on its last record. A record of a batch has the batch, F[s, e), whose every entry was then released to the stream,
 * what it appended (the links of its pages it follows), the positions it saw without appending them (the final URLs
 * of its entries that were redirected), and how many entries in a row that failed it ends with, counted on from the
 * batch before it, so a resumed run goes on counting them. The last record of a crawl that F's end ended has
 * {@code ended}.
 * <p>
 * The first record of a recrawl, and of a crawl with {@code revisit after}, also has {@code base}, the crawl's
 * {@link Fingerprint} without the earlier topic and the revisit, by which a recrawl knows whether an earlier crawl was of
 * the same values; with {@code revisit after}, {@code started} too, when the crawl started, which its records and a
 * resumed run count from.
 * <p>
 * The fields, in this order: {@code rule}; {@code commit}; {@code base} and {@code started}, of a first record that has
 * them; {@code batch}, {@code [s, e]}, of a batch's record only;
 * {@code appended}, each entry's {@code url}, {@code found}, {@code depth}, and its {@code lastmod},
 * {@code "robots":"overridden"} and {@code from} (the position of the page whose link it is) when it has them;
 * {@code seen}, of a batch's record that saw any; {@code failing}, of a batch's record that ends with an entry that
 * failed; {@code seeded}, of a seeding's record only; {@code sitemaps}, of a seeding's record with any; and
 * {@code ended}.
 *
 * @param commit   the number of the commit, from 1
 * @param batch    the batch, its start and its end, or {@code null} for a record of the seeding
 * @param appended the entries appended, in F's order
 * @param seen     the positions seen and not appended, in the order they were seen
 * @param failing  the entries in a row that failed, in F's order, that the batch ends with, those of the batches
 *                 before it counted on; 0 for a record of the seeding
 * @param seeded   of a record of the seeding: whether the seeding ended with it; {@code null} for a batch's record
 * @param sitemaps the sitemaps the seeding came to since the record before, in order
 * @param ended    whether the crawl ended with it: F was exhausted
 * @param base     of the first record of a recrawl or of a crawl with {@code revisit after}, the crawl's fingerprint
 *                 without those, or {@code null}
 * @param started  of the first record of a crawl with {@code revisit after}, when it started, or {@code null}
 */
public record CommitRecord(long commit, int[] batch, List<CrawlEntry> appended, List<String> seen, int failing,
                           Boolean seeded, List<SitemapReport> sitemaps, boolean ended, String base, String started) {

    /**
     * The most entries one record of the seeding appends.
     */
    public static final int MOST_APPENDS = 16_384;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RULE = "rule";
    private static final String COMMIT = "commit";
    private static final String BATCH = "batch";
    private static final String APPENDED = "appended";
    private static final String SEEN = "seen";
    private static final String FAILING = "failing";
    private static final String FROM = "from";
    private static final String SEEDED = "seeded";
    private static final String SITEMAPS = "sitemaps";
    private static final String ENDED = "ended";
    private static final String BASE = "base";
    private static final String STARTED = "started";
    private static final String URL = "url";
    private static final String DEPTH = "depth";
    private static final String STATUS = "status";
    private static final String FOUND = "found";
    private static final String LASTMOD = "lastmod";
    private static final String ENTRIES = "entries";

    /**
     * Copies the lists.
     *
     * @param commit   the number of the commit
     * @param batch    the batch, or {@code null}
     * @param appended the entries appended
     * @param seen     the positions seen
     * @param failing  the entries in a row that failed that it ends with
     * @param seeded   whether the seeding ended, or {@code null}
     * @param sitemaps the sitemaps
     * @param ended    whether the crawl ended
     * @param base     the fingerprint without the earlier topic and the revisit, or {@code null}
     * @param started  when the crawl started, or {@code null}
     * @throws IllegalArgumentException when the entries that failed are below 0, or a record of the seeding has any
     */
    public CommitRecord {
        if (failing < 0 || failing > 0 && batch == null) {
            throw new IllegalArgumentException("A batch ends with 0 or more entries that failed, and the seeding with"
                    + " none");
        }
        batch = batch == null ? null : batch.clone();
        appended = List.copyOf(appended);
        seen = List.copyOf(seen);
        sitemaps = List.copyOf(sitemaps);
    }

    /**
     * A record without a base and a start: every record but the first of a recrawl or of a crawl with
     * {@code revisit after}.
     *
     * @param commit   the number of the commit
     * @param batch    the batch, or {@code null}
     * @param appended the entries appended
     * @param seen     the positions seen
     * @param failing  the entries in a row that failed that it ends with
     * @param seeded   whether the seeding ended, or {@code null}
     * @param sitemaps the sitemaps
     * @param ended    whether the crawl ended
     */
    public CommitRecord(long commit, int[] batch, List<CrawlEntry> appended, List<String> seen, int failing,
                        Boolean seeded, List<SitemapReport> sitemaps, boolean ended) {
        this(commit, batch, appended, seen, failing, seeded, sitemaps, ended, null, null);
    }

    /**
     * The batch, its start and its end.
     *
     * @return a copy, or {@code null} for a record of the seeding
     */
    @Override
    public int[] batch() {
        return batch == null ? null : batch.clone();
    }

    /**
     * Whether it is a record of the seeding.
     *
     * @return {@code true} when it has no batch
     */
    public boolean isSeeding() {
        return batch == null;
    }

    /**
     * The record as the page topic keeps it.
     *
     * @return JSON, in UTF-8
     */
    public byte[] json() {
        JsonNodeFactory nodes = JsonNodeFactory.instance;
        ObjectNode node = nodes.objectNode();
        node.put(RULE, CanonicalUrl.RULE);
        node.put(COMMIT, commit);
        if (base != null) {
            node.put(BASE, base);
        }
        if (started != null) {
            node.put(STARTED, started);
        }
        if (batch != null) {
            node.putArray(BATCH).add(batch[0]).add(batch[1]);
        }
        ArrayNode entries = node.putArray(APPENDED);
        appended.forEach(entry -> written(entry, entries.addObject()));
        if (!seen.isEmpty()) {
            ArrayNode positions = node.putArray(SEEN);
            seen.forEach(positions::add);
        }
        if (failing > 0) {
            node.put(FAILING, failing);
        }
        if (seeded != null) {
            node.put(SEEDED, seeded);
        }
        if (!sitemaps.isEmpty()) {
            ArrayNode reports = node.putArray(SITEMAPS);
            sitemaps.forEach(report -> written(report, reports.addObject()));
        }
        node.put(ENDED, ended);
        try {
            return JSON.writeValueAsBytes(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A commit record is plain JSON", e);
        }
    }

    private static void written(CrawlEntry entry, ObjectNode written) {
        written.put(URL, entry.url());
        written.put(FOUND, entry.found().label());
        written.put(DEPTH, entry.depth());
        if (entry.lastmod() != null) {
            written.put(LASTMOD, entry.lastmod());
        }
        if (entry.overridden()) {
            written.put("robots", "overridden");
        }
        if (entry.from() != null) {
            written.put(FROM, entry.from());
        }
    }

    private static void written(SitemapReport report, ObjectNode written) {
        written.put(URL, report.url());
        written.put(DEPTH, report.depth());
        written.put("outcome", report.outcome().label());
        if (report.status() != null) {
            written.put(STATUS, report.status());
        }
        if (report.entries() != null) {
            written.put(ENTRIES, report.entries());
        }
        if (report.code() != null) {
            written.put("code", report.code());
        }
    }

    /**
     * Reads a record the page topic keeps.
     *
     * @param json the record, in UTF-8
     * @return the record
     * @throws IllegalStateException when it is not a commit record of rule 1; the message holds nothing of it
     */
    public static CommitRecord parse(byte[] json) {
        try {
            JsonNode node = JSON.readTree(json);
            if (node == null || !node.isObject() || node.path(RULE).asInt(-1) != CanonicalUrl.RULE
                    || !node.path(COMMIT).isIntegralNumber() || !node.path(APPENDED).isArray()
                    || !node.path(ENDED).isBoolean()) {
                throw unreadable();
            }
            int[] batch = batch(node);
            List<CrawlEntry> appended = new ArrayList<>();
            for (JsonNode entry : node.get(APPENDED)) {
                appended.add(entry(entry));
            }
            List<String> seen = new ArrayList<>();
            for (JsonNode position : node.path(SEEN)) {
                if (!position.isTextual()) {
                    throw unreadable();
                }
                seen.add(position.asText());
            }
            List<SitemapReport> sitemaps = new ArrayList<>();
            for (JsonNode report : node.path(SITEMAPS)) {
                sitemaps.add(report(report));
            }
            Boolean seeded = node.has(SEEDED) ? node.get(SEEDED).booleanValue() : null;
            if (batch == null && seeded == null || batch != null && seeded != null) {
                throw unreadable();
            }
            if (node.has(FAILING) && !node.get(FAILING).isInt()) {
                throw unreadable();
            }
            return new CommitRecord(node.get(COMMIT).longValue(), batch, appended, seen, node.path(FAILING).asInt(0),
                    seeded, sitemaps, node.get(ENDED).booleanValue(),
                    node.has(BASE) ? text(node, BASE) : null, node.has(STARTED) ? text(node, STARTED) : null);
        } catch (IOException | IllegalArgumentException | NullPointerException _) {
            throw unreadable();
        }
    }

    // the batch of a batch's record, or null for a record of the seeding
    private static int[] batch(JsonNode node) {
        if (!node.has(BATCH)) {
            return null;
        }
        JsonNode written = node.get(BATCH);
        if (!written.isArray() || written.size() != 2 || !written.get(0).isInt() || !written.get(1).isInt()) {
            throw unreadable();
        }
        return new int[]{written.get(0).intValue(), written.get(1).intValue()};
    }

    private static CrawlEntry entry(JsonNode entry) {
        if (CrawlEntry.Found.LINK.label().equals(entry.path(FOUND).asText()) && !entry.hasNonNull(FROM)) {
            throw unreadable();
        }
        return new CrawlEntry(text(entry, URL), CrawlEntry.Found.of(text(entry, FOUND)),
                entry.path(DEPTH).asInt(), entry.hasNonNull(LASTMOD) ? entry.get(LASTMOD).asText() : null,
                "overridden".equals(entry.path("robots").asText(null)),
                entry.hasNonNull(FROM) ? text(entry, FROM) : null);
    }

    private static SitemapReport report(JsonNode report) {
        return new SitemapReport(text(report, URL), report.path(DEPTH).asInt(),
                SitemapReport.Outcome.of(text(report, "outcome")),
                report.hasNonNull(STATUS) ? report.get(STATUS).intValue() : null,
                report.hasNonNull(ENTRIES) ? report.get(ENTRIES).intValue() : null,
                report.hasNonNull("code") ? report.get("code").asText() : null);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw unreadable();
        }
        return value.asText();
    }

    private static IllegalStateException unreadable() {
        return new IllegalStateException("A record of the page topic is not a commit record of rule "
                + CanonicalUrl.RULE + " of a crawl");
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CommitRecord(long otherCommit, int[] otherBatch, var otherAppended, var otherSeen,
                int otherFailing, var otherSeeded, var otherSitemaps, boolean otherEnded, var otherBase,
                var otherStarted)
                && commit == otherCommit && Arrays.equals(batch, otherBatch)
                && appended.equals(otherAppended) && seen.equals(otherSeen) && failing == otherFailing
                && Objects.equals(seeded, otherSeeded) && sitemaps.equals(otherSitemaps) && ended == otherEnded
                && Objects.equals(base, otherBase) && Objects.equals(started, otherStarted);
    }

    @Override
    public int hashCode() {
        return Objects.hash(commit, Arrays.hashCode(batch), appended, seen, failing, seeded, sitemaps, ended, base,
                started);
    }

    /**
     * The commit, its batch and its counts, without a URL.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "CommitRecord[commit=" + commit + (batch == null ? ", seeded=" + seeded
                : ", batch=[" + batch[0] + ", " + batch[1] + "]") + ", appended=" + appended.size() + ", seen="
                + seen.size() + ", failing=" + failing + ", sitemaps="
                + sitemaps.size() + ", ended=" + ended + "]";
    }

    /**
     * The record's JSON as text, for a test.
     *
     * @return the text
     */
    String text() {
        return new String(json(), StandardCharsets.UTF_8);
    }
}
