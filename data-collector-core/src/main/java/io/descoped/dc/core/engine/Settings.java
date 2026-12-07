package io.descoped.dc.core.engine;

import io.descoped.dc.core.limits.LimitSettings;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;

import java.lang.module.ModuleDescriptor;
import java.time.Duration;
import java.time.format.DateTimeParseException;

/**
 * What the configuration sets for a run, with its defaults.
 *
 * @param requestTimeout how long an attempt waits for its answer ({@code data.collector.http.request.timeout.seconds},
 *                       15 seconds)
 * @param retryCount     how many attempts a request has ({@code data.collector.http.request.retryCount}, 3)
 * @param nap            the wait after a failed attempt ({@code data.collector.http.request.napOnRetryInMillis},
 *                       150 milliseconds)
 * @param retryAfterMax  the longest wait a {@code Retry-After} of a 429 or a 503 may ask for
 *                       ({@code data.collector.http.retry-after.max}, 5 minutes); a longer one fails the request, and
 *                       the host is paused at most this long
 * @param backoffFirst   the most a request waits after its first 429 or 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.first}, 1 second), doubled after each one after it
 * @param backoffMax     the most a request waits after a 429 or a 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.max}, 1 minute)
 * @param userAgent      the {@code User-Agent} of every request whose source, login or own headers set none
 *                       ({@code data.collector.http.user-agent}, {@code data-collector/<version>})
 * @param places         the most items worked on at once ({@code data.collector.worker.threads}, the processors
 *                       plus two)
 * @param batch          how many items of a response split by a query start before they are waited for
 *                       ({@code data.collector.parallel.queueBuffer.threshold}, 0 for no wait, the default)
 * @param redirects      the most redirects a request follows ({@code data.collector.http.redirects.max}, 10); 0
 *                       follows none, and a redirect is the answer
 * @param masking        what is masked in a manifest, a log and a message ({@code ModelEngine.masking})
 * @param names          the headers secret by their names alone: those dc knows and the configuration's
 *                       ({@code data.collector.secret-headers}), without those the specification makes secret by what
 *                       they hold
 * @param limits         the host limiter's settings: {@code data.collector.limits.block-cool-down} (15 minutes),
 *                       {@code data.collector.limits.idle} (10 minutes), {@code data.collector.limits.wait-for-block}
 *                       ({@code false}), {@code data.collector.limits.blocks-per-run} (2),
 *                       {@code data.collector.limits.forget} (7 days), and the longest pause,
 *                       {@code retryAfterMax}
 */
record Settings(Duration requestTimeout, int retryCount, Duration nap, Duration retryAfterMax, Duration backoffFirst,
                Duration backoffMax, String userAgent, int places, int batch, int redirects, Masking masking,
                Masking names, LimitSettings limits) {

    private static final String REQUEST_TIMEOUT = "data.collector.http.request.timeout.seconds";
    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";
    private static final String NAP = "data.collector.http.request.napOnRetryInMillis";
    private static final String RETRY_AFTER_MAX = "data.collector.http.retry-after.max";
    private static final String BACKOFF_FIRST = "data.collector.http.backoff.first";
    private static final String BACKOFF_MAX = "data.collector.http.backoff.max";
    private static final String USER_AGENT = "data.collector.http.user-agent";
    private static final String THREADS = "data.collector.worker.threads";
    private static final String BATCH = "data.collector.parallel.queueBuffer.threshold";
    private static final String REDIRECTS_MAX = "data.collector.http.redirects.max";
    private static final String BLOCK_COOL_DOWN = "data.collector.limits.block-cool-down";
    private static final String IDLE = "data.collector.limits.idle";
    private static final String WAIT_FOR_BLOCK = "data.collector.limits.wait-for-block";
    private static final String BLOCKS_PER_RUN = "data.collector.limits.blocks-per-run";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @param masking       what the run masks
     * @return the settings
     * @throws IllegalArgumentException when a duration is not an ISO-8601 duration of zero or more, or the first wait
     *                                  of the back-off is longer than its longest, or
     *                                  {@code data.collector.limits.wait-for-block} is not {@code true} or
     *                                  {@code false}, or {@code data.collector.limits.blocks-per-run} is under 1, or
     *                                  {@code data.collector.limits.forget} is not above zero, or
     *                                  {@code data.collector.http.redirects.max} is under 0; the
     *                                  message names the key, never the value
     */
    static Settings of(ConfigurationMap configuration, Masking masking) {
        Duration backoffFirst = duration(configuration, BACKOFF_FIRST, Duration.ofSeconds(1));
        Duration backoffMax = duration(configuration, BACKOFF_MAX, Duration.ofMinutes(1));
        if (backoffFirst.compareTo(backoffMax) > 0) {
            throw new IllegalArgumentException(BACKOFF_FIRST + " is longer than " + BACKOFF_MAX);
        }
        Duration retryAfterMax = duration(configuration, RETRY_AFTER_MAX, Duration.ofMinutes(5));
        LimitSettings limits = LimitSettings.of(retryAfterMax,
                duration(configuration, BLOCK_COOL_DOWN, Duration.ofMinutes(15)),
                duration(configuration, IDLE, Duration.ofMinutes(10)),
                bool(configuration, WAIT_FOR_BLOCK),
                blocksPerRun(number(configuration, BLOCKS_PER_RUN, 2)),
                LimitSettings.forget(configuration.contains(LimitSettings.FORGET)
                        ? configuration.get(LimitSettings.FORGET) : null));
        String userAgent = configuration.contains(USER_AGENT) && !configuration.get(USER_AGENT).isBlank()
                ? configuration.get(USER_AGENT) : defaultUserAgent();
        return new Settings(
                Duration.ofSeconds(number(configuration, REQUEST_TIMEOUT, 15)),
                number(configuration, RETRY_COUNT, 3),
                Duration.ofMillis(number(configuration, NAP, 150)),
                retryAfterMax,
                backoffFirst,
                backoffMax,
                userAgent,
                places(number(configuration, THREADS, -1)),
                Math.max(0, number(configuration, BATCH, 0)),
                redirects(number(configuration, REDIRECTS_MAX, 10)),
                masking,
                Masking.of(configuration),
                limits);
    }

    /**
     * The {@code User-Agent} dc sends when a configuration sets none: {@code data-collector/} and the version of dc's
     * engine module, or {@code data-collector} alone when the engine runs on the class path, without one.
     *
     * @return the user agent
     */
    static String defaultUserAgent() {
        ModuleDescriptor descriptor = Settings.class.getModule().getDescriptor();
        return descriptor == null ? "data-collector"
                : descriptor.rawVersion().map(version -> "data-collector/" + version).orElse("data-collector");
    }

    // the blocks of a host that end a run's work on it: 1 or more
    private static int blocksPerRun(int blocks) {
        if (blocks < 1) {
            throw new IllegalArgumentException(BLOCKS_PER_RUN + " is under 1");
        }
        return blocks;
    }

    // the most redirects a request follows: 0 or more
    private static int redirects(int redirects) {
        if (redirects < 0) {
            throw new IllegalArgumentException(REDIRECTS_MAX + " is under 0");
        }
        return redirects;
    }

    // -1, or no setting: the processors plus two
    private static int places(int threads) {
        return threads < 1 ? Runtime.getRuntime().availableProcessors() + 2 : threads;
    }

    private static int number(ConfigurationMap configuration, String key, int otherwise) {
        return configuration.contains(key) ? Integer.parseInt(configuration.get(key)) : otherwise;
    }

    // true or false; false when it is not set
    private static boolean bool(ConfigurationMap configuration, String key) {
        if (!configuration.contains(key) || configuration.get(key).isBlank()) {
            return false;
        }
        return switch (configuration.get(key).strip()) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(key + " is not true or false");
        };
    }

    // an ISO-8601 duration, such as PT5M, of zero or more
    private static Duration duration(ConfigurationMap configuration, String key, Duration otherwise) {
        if (!configuration.contains(key) || configuration.get(key).isBlank()) {
            return otherwise;
        }
        try {
            Duration duration = Duration.parse(configuration.get(key).strip());
            if (duration.isNegative()) {
                throw new IllegalArgumentException(key + " is below zero");
            }
            return duration;
        } catch (DateTimeParseException _) {
            throw new IllegalArgumentException(key + " is not an ISO-8601 duration, such as PT5M");
        }
    }
}
