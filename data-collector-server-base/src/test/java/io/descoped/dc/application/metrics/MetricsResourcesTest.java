package io.descoped.dc.application.metrics;

import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsResourcesTest {

    // S9: the uptime is the time since the application started when the metrics are read; before, nothing set it
    @Test
    void thatTheUptimeIsReadAtEachScrape() {
        MetricsApplicationResource.started();

        double first = MetricsApplicationResource.uptime();
        // the uptime grows without anyone setting it
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        double second = MetricsApplicationResource.uptime();
        while (second <= first && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            second = MetricsApplicationResource.uptime();
        }

        assertTrue(first >= 0 && first < 60_000, "milliseconds since the start: " + first);
        assertTrue(second > first, "the uptime at a later read is greater: " + first + ", " + second);
        assertTrue(PrometheusTextFormatWriter.create().toDebugString(PrometheusRegistry.defaultRegistry.scrape()).contains("dc_application_uptime"));
    }
}
