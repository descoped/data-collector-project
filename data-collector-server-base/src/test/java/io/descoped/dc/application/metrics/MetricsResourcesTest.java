package io.descoped.dc.application.metrics;

import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsResourcesTest {

    // S9: the uptime is the time since the application started when the metrics are read; before, nothing set it
    @Test
    void thatTheUptimeIsReadAtEachScrape() throws InterruptedException {
        MetricsApplicationResource.started();
        Thread.sleep(50);

        double first = MetricsApplicationResource.uptime();
        Thread.sleep(50);
        double second = MetricsApplicationResource.uptime();

        assertTrue(first >= 50 && first < 60_000, "milliseconds since the start: " + first);
        assertTrue(second > first, "and it grows without anyone setting it");
        assertTrue(PrometheusTextFormatWriter.create().toDebugString(PrometheusRegistry.defaultRegistry.scrape()).contains("dc_application_uptime"));
    }
}
