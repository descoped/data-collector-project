package io.descoped.dc.collectors.brreg.updates;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.RecordedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of enhetsregisteret-updates-spec.dc, unedited, offline against the updates recorded from
 * Enhetsregisteret (recorded/enhetsregisteret-updates: the first update, three pages, and the document of each update
 * of the first two), compared with the golden streams in golden/enhetsregisteret-updates. The feed starts from a
 * request for the first update, and each update calls for its unit's document.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class UpdatesGoldenRunTest {

    static final String SPEC = "enhetsregisteret-updates";
    static final String RECORDING = "enhetsregisteret-updates";
    static final String TOPIC = "enhetsregister-update";

    // the case of the specification: its read-ahead, as its task gives it
    static SpecificationCase open(RecordedSource brreg) {
        return SpecificationCase.open().serve(brreg).readAhead(30);
    }

    @Test
    @Timeout(60)
    void updates() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = open(brreg)) {
            engineCase.limit(Brreg.pages(2)).run(Brreg.spec(SPEC));
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            assertEquals(1 + 3 + 40, brreg.requests().size(),
                    "the first position, three pages and the documents of the two published pages, each once");
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            Brreg.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }

    // resumes by entry position: the second run asks for the page after the last position, which is recorded
    @Test
    @Timeout(60)
    void updatesStopAndContinue() throws Exception {
        RecordedSource brreg = Brreg.recording(RECORDING);
        try (SpecificationCase engineCase = open(brreg)) {
            engineCase.limit(Brreg.pages(1)).run(Brreg.spec(SPEC));
            // the same limit again: one more page
            engineCase.run(Brreg.spec(SPEC));
            assertEquals(List.of(), brreg.misses(), "requests the recording has no answer for");
            Brreg.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            Brreg.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }
}
