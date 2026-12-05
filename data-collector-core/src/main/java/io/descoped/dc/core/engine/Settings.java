package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.security.Masking;

import java.time.Duration;
import java.util.Collection;

/**
 * What the configuration sets for a run, with its defaults.
 *
 * @param requestTimeout how long an attempt waits for its answer ({@code data.collector.http.request.timeout.seconds},
 *                       15 seconds)
 * @param retryCount     how many attempts a request has ({@code data.collector.http.request.retryCount}, 3)
 * @param nap            the wait after a failed attempt ({@code data.collector.http.request.napOnRetryInMillis},
 *                       150 milliseconds)
 * @param places         the most items worked on at once ({@code data.collector.worker.threads}, the processors
 *                       plus two)
 * @param batch          how many items of a response split by a query start before they are waited for
 *                       ({@code data.collector.parallel.queueBuffer.threshold}, 0 for no wait, the default)
 * @param masking        what is masked in a manifest, a log and a message: the configured secret headers, and the
 *                       headers the logins give
 */
record Settings(Duration requestTimeout, int retryCount, Duration nap, int places, int batch, Masking masking) {

    private static final String REQUEST_TIMEOUT = "data.collector.http.request.timeout.seconds";
    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";
    private static final String NAP = "data.collector.http.request.napOnRetryInMillis";
    private static final String THREADS = "data.collector.worker.threads";
    private static final String BATCH = "data.collector.parallel.queueBuffer.threshold";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @param loginHeaders  the names of the headers the logins give, which are secret
     * @return the settings
     */
    static Settings of(ConfigurationMap configuration, Collection<String> loginHeaders) {
        return new Settings(
                Duration.ofSeconds(number(configuration, REQUEST_TIMEOUT, 15)),
                number(configuration, RETRY_COUNT, 3),
                Duration.ofMillis(number(configuration, NAP, 150)),
                places(number(configuration, THREADS, -1)),
                Math.max(0, number(configuration, BATCH, 0)),
                Masking.of(configuration).withSecretHeaders(loginHeaders));
    }

    // -1, or no setting: the processors plus two
    private static int places(int threads) {
        return threads < 1 ? Runtime.getRuntime().availableProcessors() + 2 : threads;
    }

    private static int number(ConfigurationMap configuration, String key, int otherwise) {
        return configuration.contains(key) ? Integer.parseInt(configuration.get(key)) : otherwise;
    }
}
