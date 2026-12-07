package io.descoped.dc.core.crawl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/**
 * One entry of a crawl's frontier: a canonical URL, how it was found, its depth, the {@code lastmod} its sitemap gave,
 * whether the override let it past its origin's {@code robots.txt}, and the position of the page that linked it.
 * <p>
 * Its position on the stream is the first 128 bits of the SHA-256 of its URL's UTF-8 bytes, as 32 lower-case hex
 * digits ({@link #position(String)}): a fixed length, far under any limit of a position, for a URL of up to 2 048
 * characters. Two URLs with one position are one entry to the crawl: the second is seen.
 *
 * @param url        the canonical URL ({@link CanonicalUrl})
 * @param found      how it was found
 * @param depth      its depth: 0 for the crawl's URL and a sitemap's entry
 * @param lastmod    the {@code lastmod} its sitemap wrote, or {@code null}
 * @param overridden whether its origin's {@code robots.txt} disallows it and the override let it through
 * @param from       the position of the page whose link it is, or {@code null} when it is no link (or the entry of a
 *                   dry run)
 */
public record CrawlEntry(String url, Found found, int depth, String lastmod, boolean overridden, String from) {

    private static final HexFormat HEX = HexFormat.of();
    private static final int POSITION_BYTES = 16;

    /**
     * How an entry was found.
     */
    public enum Found {
        /**
         * The crawl's own URL.
         */
        START,
        /**
         * An entry of a sitemap.
         */
        SITEMAP,
        /**
         * A link of a page.
         */
        LINK;

        /**
         * The word a record writes.
         *
         * @return the word, in lower case
         */
        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * The value a record's word names.
         *
         * @param label the word
         * @return the value
         * @throws IllegalArgumentException when the word names none
         */
        public static Found of(String label) {
            return valueOf(label.toUpperCase(Locale.ROOT));
        }
    }

    /**
     * Checks the entry.
     *
     * @param url        the canonical URL
     * @param found      how it was found
     * @param depth      its depth
     * @param lastmod    the {@code lastmod}, or {@code null}
     * @param overridden whether the override let it through
     * @param from       the position of the page that linked it, or {@code null}
     * @throws NullPointerException     if the URL or how it was found is {@code null}
     * @throws IllegalArgumentException if the depth is below 0
     */
    public CrawlEntry {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(found, "found");
        if (depth < 0) {
            throw new IllegalArgumentException("depth is below 0");
        }
    }

    /**
     * An entry that is no link.
     *
     * @param url        the canonical URL
     * @param found      how it was found
     * @param depth      its depth
     * @param lastmod    the {@code lastmod}, or {@code null}
     * @param overridden whether the override let it through
     */
    public CrawlEntry(String url, Found found, int depth, String lastmod, boolean overridden) {
        this(url, found, depth, lastmod, overridden, null);
    }

    /**
     * The entry's position on the stream.
     *
     * @return 32 lower-case hex digits
     */
    public String position() {
        return position(url);
    }

    /**
     * The position of a canonical URL: the first 128 bits of the SHA-256 of its UTF-8 bytes, in lower-case hex.
     *
     * @param canonical the canonical URL
     * @return 32 hex digits
     */
    public static String position(String canonical) {
        return HEX.formatHex(digest(canonical), 0, POSITION_BYTES);
    }

    /**
     * The 128 bits of a position, as two longs, for a set of positions.
     *
     * @param position 32 hex digits, as {@link #position(String)} gives them
     * @return the high and the low 64 bits
     * @throws IllegalArgumentException when it is not 32 hex digits
     */
    static long[] positionBits(String position) {
        if (position.length() != 2 * POSITION_BYTES) {
            throw new IllegalArgumentException("A position of a crawl is 32 hex digits");
        }
        return new long[]{HexFormat.fromHexDigitsToLong(position, 0, POSITION_BYTES),
                HexFormat.fromHexDigitsToLong(position, POSITION_BYTES, 2 * POSITION_BYTES)};
    }

    /**
     * The 128 bits of a canonical URL's position, as two longs, for a set of positions.
     *
     * @param canonical the canonical URL
     * @return the high and the low 64 bits
     */
    static long[] bits(String canonical) {
        byte[] digest = digest(canonical);
        return new long[]{word(digest, 0), word(digest, Long.BYTES)};
    }

    private static long word(byte[] bytes, int from) {
        long word = 0;
        for (int i = from; i < from + Long.BYTES; i++) {
            word = word << Byte.SIZE | bytes[i] & 0xFF;
        }
        return word;
    }

    private static byte[] digest(String canonical) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }
}
