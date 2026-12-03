package io.descoped.dc.application.metrics;

import io.prometheus.metrics.core.metrics.Gauge;
import io.prometheus.metrics.core.metrics.GaugeWithCallback;

import java.time.Instant;

/**
 * The server's start time and uptime as Prometheus metrics.
 */
public final class MetricsApplicationResource {

    private static final Gauge since = Gauge.builder().name("dc_application_since").help("Application started").register();
    // read at each scrape: the time since the application started, in milliseconds (S9)
    private static final GaugeWithCallback uptime = GaugeWithCallback.builder().name("dc_application_uptime").help("Application uptime")
            .callback(callback -> callback.call((double) Instant.now().toEpochMilli() - since.get())).register();

    private MetricsApplicationResource() {
    }

    /**
     * Sets the time the application started to now.
     */
    public static void started() {
        since.set((double) Instant.now().toEpochMilli());
    }

    // the uptime as the registry reads it
    static double uptime() {
        return uptime.collect().getDataPoints().getFirst().getValue();
    }
}
