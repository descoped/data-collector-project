package io.descoped.dc.core.engine;

import io.descoped.dc.core.util.ConfigurationMap;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * What the configuration sets for a crawl, with its defaults.
 *
 * @param maxPages        the most entries of a crawl whose text says none, and the most a text may say
 *                        ({@value #MAX_PAGES}, 10 000)
 * @param overrideHosts   the hosts on which a crawl's {@code robots allow} may apply, exact or {@code *.example.no}
 *                        ({@value #OVERRIDE_HOSTS}, none)
 * @param maxCrawlDelay   the longest {@code crawl-delay} of a {@code robots.txt} a crawl keeps to; a longer one fails
 *                        the run ({@value #MAX_CRAWL_DELAY}, 30 seconds)
 * @param failuresInARow  the entries in a row, in the frontier's order, that failed (no answer, a 5xx or a 429) at
 *                        which the run fails ({@value #FAILURES_IN_A_ROW}, 10)
 * @param defaultAtOnce   the most attempts at once to a host of a crawl's scope that the text declares no limits of
 *                        ({@value #DEFAULT_AT_ONCE}, 2)
 * @param defaultSpacing  the least time between two starts at such a host ({@value #DEFAULT_SPACING}, half a second)
 */
record CrawlSettings(long maxPages, List<String> overrideHosts, Duration maxCrawlDelay, int failuresInARow,
                     int defaultAtOnce, Duration defaultSpacing) {

    /**
     * The key of the most entries of a crawl.
     */
    static final String MAX_PAGES = "data.collector.crawl.max-pages";
    /**
     * The key of the hosts the override of robots.txt may apply on.
     */
    static final String OVERRIDE_HOSTS = "data.collector.crawl.robots-override-hosts";
    /**
     * The key of the longest crawl-delay.
     */
    static final String MAX_CRAWL_DELAY = "data.collector.crawl.max-crawl-delay";
    /**
     * The key of the failed entries in a row that fail a crawl.
     */
    static final String FAILURES_IN_A_ROW = "data.collector.crawl.failures-in-a-row";
    /**
     * The key of the most at once at a host of a crawl's scope the text says nothing of.
     */
    static final String DEFAULT_AT_ONCE = "data.collector.limits.crawl-default.at-once";
    /**
     * The key of the spacing at such a host.
     */
    static final String DEFAULT_SPACING = "data.collector.limits.crawl-default.spacing";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @return the settings
     * @throws IllegalArgumentException when a number is not a whole number of 1 or more, or a duration is not an
     *                                  ISO-8601 duration of zero or more; the message names the key, never the value
     */
    static CrawlSettings of(ConfigurationMap configuration) {
        String hosts = text(configuration, OVERRIDE_HOSTS);
        return new CrawlSettings(
                number(configuration, MAX_PAGES, 10_000),
                hosts == null ? List.of() : Arrays.stream(hosts.split(",")).map(String::strip)
                        .filter(host -> !host.isEmpty()).toList(),
                duration(configuration, MAX_CRAWL_DELAY, Duration.ofSeconds(30)),
                (int) Math.min(Integer.MAX_VALUE, number(configuration, FAILURES_IN_A_ROW, 10)),
                (int) Math.min(Integer.MAX_VALUE, number(configuration, DEFAULT_AT_ONCE, 2)),
                duration(configuration, DEFAULT_SPACING, Duration.ofMillis(500)));
    }

    private static String text(ConfigurationMap configuration, String key) {
        if (!configuration.contains(key) || configuration.get(key).isBlank()) {
            return null;
        }
        return configuration.get(key).strip();
    }

    // a whole number of 1 or more
    private static long number(ConfigurationMap configuration, String key, long otherwise) {
        String text = text(configuration, key);
        if (text == null) {
            return otherwise;
        }
        long number;
        try {
            number = Long.parseLong(text);
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(key + " is not a whole number");
        }
        if (number < 1) {
            throw new IllegalArgumentException(key + " is under 1");
        }
        return number;
    }

    // an ISO-8601 duration, such as PT30S, of zero or more
    private static Duration duration(ConfigurationMap configuration, String key, Duration otherwise) {
        String text = text(configuration, key);
        if (text == null) {
            return otherwise;
        }
        try {
            Duration duration = Duration.parse(text);
            if (duration.isNegative()) {
                throw new IllegalArgumentException(key + " is below zero");
            }
            return duration;
        } catch (DateTimeParseException _) {
            throw new IllegalArgumentException(key + " is not an ISO-8601 duration, such as PT30S");
        }
    }
}
