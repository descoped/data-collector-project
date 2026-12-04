package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.security.Masking;

import java.time.Duration;

/**
 * What the configuration sets for a run, with today's defaults.
 *
 * @param requestTimeout how long an attempt waits for its answer ({@code data.collector.http.request.timeout.seconds},
 *                       15 seconds)
 * @param retryCount     how many attempts a request has ({@code data.collector.http.request.retryCount}, 3)
 * @param nap            the wait after a failed attempt ({@code data.collector.http.request.napOnRetryInMillis},
 *                       150 milliseconds)
 * @param places         the most items worked on at once ({@code data.collector.worker.threads}, the processors
 *                       plus two)
 * @param masking        what is masked in a manifest, a log and a message
 */
record Settings(Duration requestTimeout, int retryCount, Duration nap, int places, Masking masking) {

    private static final String REQUEST_TIMEOUT = "data.collector.http.request.timeout.seconds";
    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";
    private static final String NAP = "data.collector.http.request.napOnRetryInMillis";
    private static final String THREADS = "data.collector.worker.threads";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @return the settings
     */
    static Settings of(ConfigurationMap configuration) {
        return new Settings(
                Duration.ofSeconds(number(configuration, REQUEST_TIMEOUT, 15)),
                number(configuration, RETRY_COUNT, 3),
                Duration.ofMillis(number(configuration, NAP, 150)),
                places(number(configuration, THREADS, -1)),
                Masking.of(configuration));
    }

    // -1, as today's pool takes it, or no setting: the processors plus two
    private static int places(int threads) {
        return threads < 1 ? Runtime.getRuntime().availableProcessors() + 2 : threads;
    }

    private static int number(ConfigurationMap configuration, String key, int otherwise) {
        return configuration.contains(key) ? Integer.parseInt(configuration.get(key)) : otherwise;
    }
}
