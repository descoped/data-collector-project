package io.descoped.dc.collectors.brreg.download;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.RecordedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of enhetsregisteret-download-spec.dc, unedited, offline against a cut of the register's whole download
 * (recorded/enhetsregisteret-download: 30 units, gzip, as the register sends it), its JSON array streamed with
 * json-items, compared with the golden stream in golden/enhetsregisteret-download.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class DownloadGoldenRunTest {

    static final String SPEC = "enhetsregisteret-download";
    static final String RECORDING = "enhetsregisteret-download";
    static final String TOPIC = "enhetsregister";
    static final String LASTNED = "GET /enhetsregisteret/api/enheter/lastned";

    @Test
    @Timeout(60)
    void download() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(brreg)) {
            engineCase.run(Brreg.spec(SPEC)).assertCompleted();
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            assertEquals(List.of(LASTNED), brreg.requests());
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
        }
    }

    // without a feed there is no page mark: the second run asks for the whole file again, and the positions the
    // first run committed are not written twice
    @Test
    @Timeout(60)
    void downloadStopAndContinue() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(brreg)) {
            engineCase.limit(11).run(Brreg.spec(SPEC));
            assertEquals(11, engineCase.positions(TOPIC).size(), "the limit counts the entries: 11 are published, of 30");
            engineCase.noLimit().run(Brreg.spec(SPEC)).assertCompleted();
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            assertEquals(List.of(LASTNED, LASTNED), brreg.requests());
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
        }
    }
}
