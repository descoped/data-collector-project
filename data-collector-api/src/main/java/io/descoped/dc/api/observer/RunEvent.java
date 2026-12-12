package io.descoped.dc.api.observer;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The start of a worker's run, with what the run is set up with.
 *
 * @param worker   the worker
 * @param started  when the run started
 * @param start    the specification's start function
 * @param topic    the topic the run publishes to
 * @param settings what the run is set up with
 */
public record RunEvent(WorkerEvent worker, Instant started, FunctionEvent start, String topic, Settings settings) {

    /**
     * What a run is set up with.
     *
     * @param clientTimeoutSeconds  the HTTP client's timeout in whole seconds, a part of a second rounded up, or 0
     *                              when the run has no configuration
     * @param requestTimeoutSeconds the HTTP request's timeout in whole seconds, a part of a second rounded up, or 0
     *                              when the run has no configuration
     * @param headers               the specification's request headers, values by name, the values of a secret
     *                              header masked as the health output shows them
     * @param sslBundleName         the name of the certificate bundle the specification names, or {@code null}
     * @param corePoolSize          the number of items the run works on at once
     * @param maximumPoolSize       the number of items the run works on at once, as {@code corePoolSize}
     */
    public record Settings(int clientTimeoutSeconds, int requestTimeoutSeconds, Map<String, List<String>> headers,
                           String sslBundleName, int corePoolSize, int maximumPoolSize) {

        /**
         * Copies the headers, in their order; the copy cannot be changed.
         */
        public Settings {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            if (headers != null) {
                headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
            }
            headers = Collections.unmodifiableMap(copy);
        }
    }
}
