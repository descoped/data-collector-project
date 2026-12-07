package io.descoped.dc.core;

import java.util.List;
import java.util.Locale;

/**
 * The fault of a made-up crawl's first run; its resume has none.
 *
 * @param kind the kind
 * @param at   the entry limit, or the request a stop comes at (from 1); 0 for the other kinds
 * @param urls the URL a block comes at, or the URLs that answer 500 in a failing run; empty for the other kinds
 */
record CrawlFault(Kind kind, int at, List<String> urls) {

    /**
     * No fault.
     */
    static final CrawlFault NONE = new CrawlFault(Kind.NONE, 0, List.of());

    CrawlFault {
        urls = List.copyOf(urls);
    }

    /**
     * The kinds of fault.
     */
    enum Kind {
        /**
         * None.
         */
        NONE,
        /**
         * The task's entry limit ends the run after {@code at} entries started.
         */
        ENTRY_LIMIT,
        /**
         * The run is stopped at the {@code at}th request the site gets, whatever it is for: a {@code robots.txt}, a
         * sitemap, an entry or a hop of its redirects.
         */
        STOP,
        /**
         * The page of a URL answers {@value CrawlShape#BLOCK_STATUS}, which the text says is a block: the host blocks
         * the run, which fails, nothing of the entry written.
         */
        BLOCK,
        /**
         * The pages of entries next to each other in F answer 500, so that the run fails at the
         * {@value CrawlShape#FAILURES_IN_A_ROW}th failed entry in a row, before it is released.
         */
        FAILING_RUN
    }

    /**
     * Whether there is a fault.
     *
     * @return {@code true} when there is
     */
    boolean any() {
        return kind != Kind.NONE;
    }

    @Override
    public String toString() {
        return switch (kind) {
            case NONE -> "no fault";
            case ENTRY_LIMIT -> "an entry limit of " + at;
            case STOP -> "a stop at request " + at;
            default -> kind.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " at " + urls;
        };
    }
}
