package io.descoped.dc.core.crawl;

import java.util.Objects;

/**
 * What became of one sitemap a crawl came to, as its seeding record writes it.
 *
 * @param url     the canonical URL of the sitemap
 * @param depth   its depth: 0 for one the text or a {@code robots.txt} names, one more for each index above it
 * @param outcome what became of it ({@link Outcome})
 * @param status  the status of its answer, or {@code null} when it had none
 * @param entries the entries it gave, pages or sitemaps, or {@code null} when it was not read
 * @param code    the code of a redirect that was not followed, or of a body over the most, or {@code null}
 */
public record SitemapReport(String url, int depth, Outcome outcome, Integer status, Integer entries, String code) {

    /**
     * What became of a sitemap.
     */
    public enum Outcome {
        /**
         * Read to its end.
         */
        READ("read"),
        /**
         * Read until it broke a limit of the standard or could not be read further: the entries before count, and
         * it does not tell that a page is gone.
         */
        INCOMPLETE("incomplete"),
        /**
         * Read until the frontier was full.
         */
        CUT("cut"),
        /**
         * Answered 404 or 410.
         */
        GONE("gone"),
        /**
         * Answered another status that is no sitemap: another 4xx, or a 3xx that was not followed.
         */
        REFUSED("refused"),
        /**
         * Its redirect was not followed ({@code code}).
         */
        REDIRECT("redirect"),
        /**
         * Larger than the most of a body dc reads.
         */
        TOO_LARGE("too-large"),
        /**
         * Of an origin outside the scope: not read.
         */
        OUT_OF_SCOPE("out-of-scope"),
        /**
         * Disallowed by its origin's {@code robots.txt}: not read.
         */
        DISALLOWED("disallowed"),
        /**
         * Listed by an index at the deepest depth read: not read.
         */
        TOO_DEEP("too-deep"),
        /**
         * Past the most sitemaps of a run: not read.
         */
        TOO_MANY("too-many");

        private final String label;

        Outcome(String label) {
            this.label = label;
        }

        /**
         * The word a record writes.
         *
         * @return the word
         */
        public String label() {
            return label;
        }

        /**
         * The outcome a record's word names.
         *
         * @param label the word
         * @return the outcome
         * @throws IllegalArgumentException when the word names none
         */
        public static Outcome of(String label) {
            for (Outcome outcome : values()) {
                if (outcome.label.equals(label)) {
                    return outcome;
                }
            }
            throw new IllegalArgumentException("No outcome of a sitemap is " + label);
        }
    }

    /**
     * Checks the report.
     *
     * @param url     the URL
     * @param depth   the depth
     * @param outcome the outcome
     * @param status  the status, or {@code null}
     * @param entries the entries, or {@code null}
     * @param code    the code, or {@code null}
     * @throws NullPointerException if the URL or the outcome is {@code null}
     */
    public SitemapReport {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(outcome, "outcome");
    }
}
