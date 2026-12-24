package io.descoped.dc.collectors.brreg.download;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/*
 * enhetsregisteret-download-spec.dc against Enhetsregisteret itself: the whole download, read with json-items, a
 * live test, run by -P live. More than a million units: the run writes to the store that drops what it is given
 * (the rawdata client's provider discard), since the case's own store keeps every entry in memory, which the test JVM does not have.
 */
class DownloadEnhetsregisteretWorkerTest {

    @Tag("live")
    @Test
    @Timeout(3600)
    void thatTheWholeDownloadIsRead() throws Exception {
        // the store first, so it is closed last: the case stops a run that still writes before its store closes
        try (ContentStore dropping = ContentStoreProvider.open("rawdata",
                Map.of("rawdata.client.provider", "discard"));
             SpecificationCase engineCase = SpecificationCase.open().allowRealRequests()
                     .configure("data.collector.http.connect-timeout", "PT3600S")
                     .configure("data.collector.http.request-timeout", "PT3600S")) {
            Run run = engineCase.start(Brreg.spec(DownloadGoldenRunTest.SPEC), dropping);
            run.thread().join(Duration.ofSeconds(3500).toMillis());
            Ending ending = run.awaitEnd();
            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertNotNull(dropping.lastPosition(DownloadGoldenRunTest.TOPIC), "the download holds entries");
        }
    }
}
