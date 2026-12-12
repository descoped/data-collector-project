package io.descoped.dc.collectors.brreg.enheter;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.RecordedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of enhetsregisteret-test-spec.dc, unedited, offline against the units recorded from Enhetsregisteret
 * (recorded/enhetsregisteret-enheter, pages 0 to 3 of 20 units each), compared with the golden streams in
 * golden/enhetsregisteret-test. The golden files pin the behaviour of the code as it was recorded: a change to them is a
 * change of behaviour and needs its reason. Each recording ends where the iteration limit stops the run
 * (Brreg.pages), so no request goes beyond it. Resume is a stop and a continue on the same store: the two runs together
 * publish exactly what one run does.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class EnheterGoldenRunTest {

    static final String SPEC = "enhetsregisteret-test";
    static final String RECORDING = "enhetsregisteret-enheter";
    static final String TOPIC = "enhetsregister";

    // the case of the specification: its read-ahead, as its task gives it
    static SpecificationCase open(RecordedSource brreg) {
        return SpecificationCase.open().serve(brreg).readAhead(30);
    }

    @Test
    @Timeout(60)
    void enheter() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = open(brreg)) {
            engineCase.limit(Brreg.pages(3)).run(Brreg.spec(SPEC));
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            assertEquals(4, brreg.requests().size(), "pages 0..3, each once");
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            Brreg.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }

    // resumes by page: the first run publishes page 0 and stops at page 1; the second starts at page 1
    @Test
    @Timeout(60)
    void enheterStopAndContinue() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = open(brreg)) {
            engineCase.limit(Brreg.pages(1)).run(Brreg.spec(SPEC));
            engineCase.limit(Brreg.pages(2)).run(Brreg.spec(SPEC));
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            Brreg.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }
}
