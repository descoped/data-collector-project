package io.descoped.dc.core.crawl;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The links of a page of a crawl, as its record lists them: how many it has, and the first {@value #MOST_LISTED} in
 * the page's order, each with its fate. The record of a page lists its links only when the crawl follows links and the
 * page is HTML that was read.
 *
 * @param total  how many links the page has
 * @param listed the first {@value #MOST_LISTED} of them, in the page's order
 */
public record Links(int total, List<Link> listed) {

    /**
     * The most links a record lists; it counts the others.
     */
    public static final int MOST_LISTED = 4096;

    /**
     * Copies the list.
     *
     * @param total  how many links the page has
     * @param listed the links listed
     * @throws IllegalArgumentException when more are listed than the page has, or more than {@value #MOST_LISTED}
     */
    public Links {
        listed = List.copyOf(listed);
        if (listed.size() > total || listed.size() > MOST_LISTED) {
            throw new IllegalArgumentException("More links are listed than a page has, or than a record lists");
        }
    }

    /**
     * What became of a link.
     */
    public enum Fate {
        /**
         * It is appended to the frontier: the crawl fetches it.
         */
        FOLLOWED("followed"),
        /**
         * Its position is seen: an entry has it, a link before it, or the final URL of a redirect.
         */
        SEEN("seen"),
        /**
         * It is outside the scope: a link out, recorded and never fetched.
         */
        OUT_OF_SCOPE("out-of-scope"),
        /**
         * It is under a {@code within} and under one of its {@code except}s.
         */
        EXCEPTED("excepted"),
        /**
         * The {@code robots.txt} of its origin disallows it, and no override takes it.
         */
        DISALLOWED("disallowed"),
        /**
         * Its depth is past the depth the crawl follows links to.
         */
        TOO_DEEP("too-deep"),
        /**
         * Its {@code rel} holds {@code nofollow}, or the page's directives say {@code nofollow}.
         */
        NOFOLLOW("nofollow"),
        /**
         * The frontier holds the most entries, or the page has appended the most new entries a page appends.
         */
        CUT("cut"),
        /**
         * It is no URL of a crawl: another scheme, too long, user information, or not a URL at all.
         */
        NOT_A_URL("not-a-url");

        private final String label;

        Fate(String label) {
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
    }

    /**
     * A link and its fate.
     *
     * @param url  its canonical URL, or {@code null} when it is no URL of a crawl
     * @param fate what became of it
     */
    public record Link(String url, Fate fate) {

        /**
         * Checks the link.
         *
         * @param url  the canonical URL, or {@code null}
         * @param fate the fate
         * @throws NullPointerException when the fate is {@code null}, or the URL is and the fate is not
         *                              {@link Fate#NOT_A_URL}
         */
        public Link {
            Objects.requireNonNull(fate, "fate");
            if (url == null && fate != Fate.NOT_A_URL) {
                throw new NullPointerException("url");
            }
        }
    }

    /**
     * The links of a page as they are found: counted, and listed up to {@value #MOST_LISTED}. Not thread-safe.
     */
    public static final class Listing {
        private final List<Link> listed = new ArrayList<>();
        private int total;

        /**
         * Adds a link.
         *
         * @param url  its canonical URL, or {@code null}
         * @param fate its fate
         */
        public void add(String url, Fate fate) {
            Link link = new Link(url, fate);
            total++;
            if (listed.size() < MOST_LISTED) {
                listed.add(link);
            }
        }

        /**
         * The links found.
         *
         * @return the links
         */
        public Links links() {
            return new Links(total, listed);
        }
    }
}
