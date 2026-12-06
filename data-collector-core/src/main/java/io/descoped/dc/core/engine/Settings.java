package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.security.Masking;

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
 *                       ({@code data.collector.http.retry-after.max}, 5 minutes); a longer one fails the request
 * @param backoffFirst   the wait after the first 429 or 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.first}, 1 second), doubled after each one after it
 * @param backoffMax     the longest wait after a 429 or a 503 without a {@code Retry-After}
 *                       ({@code data.collector.http.backoff.max}, 1 minute)
 * @param userAgent      the {@code User-Agent} of every request whose source, login or own headers set none
 *                       ({@code data.collector.http.user-agent}, {@code data-collector/<version>})
 * @param places         the most items worked on at once ({@code data.collector.worker.threads}, the processors
 *                       plus two)
 * @param batch          how many items of a response split by a query start before they are waited for
 *                       ({@code data.collector.parallel.queueBuffer.threshold}, 0 for no wait, the default)
 * @param masking        what is masked in a manifest, a log and a message ({@code ModelEngine.masking})
 */
record Settings(Duration requestTimeout, int retryCount, Duration nap, Duration retryAfterMax, Duration backoffFirst,
                Duration backoffMax, String userAgent, int places, int batch, Masking masking) {

    private static final String REQUEST_TIMEOUT = "data.collector.http.request.timeout.seconds";
    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";
    private static final String NAP = "data.collector.http.request.napOnRetryInMillis";
    private static final String RETRY_AFTER_MAX = "data.collector.http.retry-after.max";
    private static final String BACKOFF_FIRST = "data.collector.http.backoff.first";
    private static final String BACKOFF_MAX = "data.collector.http.backoff.max";
    private static final String USER_AGENT = "data.collector.http.user-agent";
    private static final String THREADS = "data.collector.worker.threads";
    private static final String BATCH = "data.collector.parallel.queueBuffer.threshold";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @param masking       what the run masks
     * @return the settings
     * @throws IllegalArgumentException when a duration is not an ISO-8601 duration of zero or more, or the first wait
     *                                  of the back-off is longer than its longest; the message names the key, never
     *                                  the value
     */
    static Settings of(ConfigurationMap configuration, Masking masking) {
        Duration backoffFirst = duration(configuration, BACKOFF_FIRST, Duration.ofSeconds(1));
        Duration backoffMax = duration(configuration, BACKOFF_MAX, Duration.ofMinutes(1));
        if (backoffFirst.compareTo(backoffMax) > 0) {
            throw new IllegalArgumentException(BACKOFF_FIRST + " is longer than " + BACKOFF_MAX);
        }
        String userAgent = configuration.contains(USER_AGENT) && !configuration.get(USER_AGENT).isBlank()
                ? configuration.get(USER_AGENT) : defaultUserAgent();
        return new Settings(
                Duration.ofSeconds(number(configuration, REQUEST_TIMEOUT, 15)),
                number(configuration, RETRY_COUNT, 3),
                Duration.ofMillis(number(configuration, NAP, 150)),
                duration(configuration, RETRY_AFTER_MAX, Duration.ofMinutes(5)),
                backoffFirst,
                backoffMax,
                userAgent,
                places(number(configuration, THREADS, -1)),
                Math.max(0, number(configuration, BATCH, 0)),
                masking);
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

    // -1, or no setting: the processors plus two
    private static int places(int threads) {
        return threads < 1 ? Runtime.getRuntime().availableProcessors() + 2 : threads;
    }

    private static int number(ConfigurationMap configuration, String key, int otherwise) {
        return configuration.contains(key) ? Integer.parseInt(configuration.get(key)) : otherwise;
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
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(key + " is not an ISO-8601 duration, such as PT5M");
        }
    }
}
