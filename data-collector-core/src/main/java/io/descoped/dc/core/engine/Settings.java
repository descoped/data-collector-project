package io.descoped.dc.core.engine;

import io.descoped.dc.api.configuration.ConfigurationDuration;
import io.descoped.dc.core.http.HeaderDefaults;
import io.descoped.dc.core.limits.LimitSettings;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;

import java.time.Duration;

/**
 * What the configuration sets for a run, with its defaults.
 *
 * @param requestTimeout how long an attempt waits for its answer ({@code data.collector.http.request-timeout},
 *                       15 seconds)
 * @param retryCount     how many attempts a request has ({@code data.collector.http.attempts}, 3)
 * @param nap            the wait after a failed attempt ({@code data.collector.http.retry-wait}, 150 milliseconds)
 * @param retryAfterMax  the longest wait a {@code Retry-After} of a 429 or a 503 may ask for
 *                       ({@code data.collector.http.retry-after.max}, 5 minutes); a longer one fails the request, and
 *                       the host is paused at most this long
 * @param backoffFirst   the most a request waits after its first 429 or 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.first}, 1 second), doubled after each one after it
 * @param backoffMax     the most a request waits after a 429 or a 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.max}, 1 minute)
 * @param headers        the headers every request sends when its source, login and own header lines set none: the
 *                       {@code User-Agent} ({@code data.collector.http.user-agent}, or
 *                       {@code data-collector/<version>} with {@code data.collector.http.contact}) and the
 *                       {@code Accept-Language} ({@code data.collector.http.accept-language}, none)
 * @param places         the most items worked on at once ({@code data.collector.worker.threads}, the processors
 *                       plus two)
 * @param batch          how many items of a response split by a query start before they are waited for
 *                       ({@code data.collector.worker.item-batch}, 0 for no wait, the default)
 * @param redirects      the most redirects a request follows ({@code data.collector.http.redirects.max}, 10); 0
 *                       follows none, and a redirect is the answer
 * @param maxBodyBytes   the most decoded bytes of a body dc holds or stores whole
 *                       ({@code data.collector.http.max-body-bytes}, 256 MiB)
 * @param maxStreamBytes the most decoded bytes of a body an item stream is read from, in its file
 *                       ({@code data.collector.http.max-stream-bytes}, 8 GiB)
 * @param masking        what is masked in a manifest, a log and a message ({@code ModelEngine.masking})
 * @param names          the headers secret by their names alone: those dc knows and the configuration's
 *                       ({@code data.collector.secret-headers}), without those the specification makes secret by what
 *                       they hold
 * @param limits         the host limiter's settings: {@code data.collector.limits.block-cool-down} (15 minutes),
 *                       {@code data.collector.limits.idle} (10 minutes), {@code data.collector.limits.wait-for-block}
 *                       ({@code false}), {@code data.collector.limits.blocks-per-run} (2),
 *                       {@code data.collector.limits.forget} (7 days),
 *                       {@code data.collector.limits.budget-wait} (1 hour), and the longest pause,
 *                       {@code retryAfterMax}
 */
public record Settings(Duration requestTimeout, int retryCount, Duration nap, Duration retryAfterMax, Duration backoffFirst,
                Duration backoffMax, HeaderDefaults headers, int places, int batch, int redirects, long maxBodyBytes,
                long maxStreamBytes, Masking masking, Masking names, LimitSettings limits) {

    /**
     * The setting of the most bytes of a body dc holds or stores whole.
     */
    public static final String MAX_BODY_BYTES = "data.collector.http.max-body-bytes";
    /**
     * The setting of the most bytes of a body an item stream is read from.
     */
    static final String MAX_STREAM_BYTES = "data.collector.http.max-stream-bytes";
    // the most an array holds, which a body in memory is
    private static final long MOST_IN_MEMORY = Integer.MAX_VALUE - 8L;

    private static final String CONNECT_TIMEOUT = "data.collector.http.connect-timeout";
    private static final String REQUEST_TIMEOUT = "data.collector.http.request-timeout";
    private static final String ATTEMPTS = "data.collector.http.attempts";
    private static final String RETRY_WAIT = "data.collector.http.retry-wait";
    private static final String RETRY_AFTER_MAX = "data.collector.http.retry-after.max";
    private static final String BACKOFF_FIRST = "data.collector.http.backoff.first";
    private static final String BACKOFF_MAX = "data.collector.http.backoff.max";
    private static final String THREADS = "data.collector.worker.threads";
    private static final String BATCH = "data.collector.worker.item-batch";
    private static final String REDIRECTS_MAX = "data.collector.http.redirects.max";
    private static final String BLOCK_COOL_DOWN = "data.collector.limits.block-cool-down";
    private static final String IDLE = "data.collector.limits.idle";
    private static final String WAIT_FOR_BLOCK = "data.collector.limits.wait-for-block";
    private static final String BLOCKS_PER_RUN = "data.collector.limits.blocks-per-run";
    private static final String BUDGET_WAIT = "data.collector.limits.budget-wait";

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
     *                                  {@code data.collector.http.redirects.max} is under 0, or a most of a body is
     *                                  not a number of bytes of 1 or more (and under 2 GiB for one held in memory),
     *                                  or a header's key is not of its form ({@link HeaderDefaults#of}); the
     *                                  message names the key, never the value
     */
    public static Settings of(ConfigurationMap configuration, Masking masking) {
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
                        ? configuration.get(LimitSettings.FORGET) : null))
                .withBudgetWait(duration(configuration, BUDGET_WAIT, LimitSettings.BUDGET_WAIT));
        return new Settings(
                requestTimeout(configuration),
                number(configuration, ATTEMPTS, 3),
                duration(configuration, RETRY_WAIT, Duration.ofMillis(150)),
                retryAfterMax,
                backoffFirst,
                backoffMax,
                HeaderDefaults.of(configuration.asMap()),
                places(number(configuration, THREADS, -1)),
                Math.max(0, number(configuration, BATCH, 0)),
                redirects(number(configuration, REDIRECTS_MAX, 10)),
                bytes(configuration, MAX_BODY_BYTES, 256L << 20, MOST_IN_MEMORY),
                bytes(configuration, MAX_STREAM_BYTES, 8L << 30, Long.MAX_VALUE),
                masking,
                Masking.of(configuration),
                limits);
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

    /**
     * How long a connection may take to open ({@code data.collector.http.connect-timeout}, 20 seconds).
     *
     * @param configuration the configuration
     * @return the time, above zero
     * @throws IllegalArgumentException when it is not an ISO-8601 duration above zero; the message names the key
     */
    public static Duration connectTimeout(ConfigurationMap configuration) {
        return ConfigurationDuration.positive(CONNECT_TIMEOUT, configuration.get(CONNECT_TIMEOUT),
                Duration.ofSeconds(20));
    }

    /**
     * How long an attempt waits for its answer ({@code data.collector.http.request-timeout}, 15 seconds).
     *
     * @param configuration the configuration
     * @return the time, zero or more: zero waits for no answer, so every attempt fails
     * @throws IllegalArgumentException when it is not an ISO-8601 duration of zero or more; the message names the key
     */
    public static Duration requestTimeout(ConfigurationMap configuration) {
        return ConfigurationDuration.read(REQUEST_TIMEOUT, configuration.get(REQUEST_TIMEOUT),
                Duration.ofSeconds(15));
    }

    // a number of bytes from 1 to the most
    private static long bytes(ConfigurationMap configuration, String key, long otherwise, long most) {
        if (!configuration.contains(key) || configuration.get(key).isBlank()) {
            return otherwise;
        }
        long bytes;
        try {
            bytes = Long.parseLong(configuration.get(key).strip());
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(key + " is not a number of bytes");
        }
        if (bytes < 1 || bytes > most) {
            throw new IllegalArgumentException(key + " is not a number of bytes from 1 to " + most);
        }
        return bytes;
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
        return ConfigurationDuration.read(key, configuration.get(key), otherwise);
    }
}
