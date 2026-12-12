package io.descoped.dc.collectors.sirius.skattemelding;

import io.descoped.dc.collectors.sirius.Sirius;
import io.descoped.dc.collectors.sirius.simulator.SiriusSource;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.key.TestKey;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of ske-sirius-person-spec.dc, unedited, run for each of its two events (its parameter event: utkast, its
 * default, and fastsatt, given as a task gives it), against the simulated Sirius tax return sharing (SiriusSource,
 * built from the event lists' OpenAPI 1.0.0 and the archived tax return page: 40 made-up persons, 150 events per
 * stage, some of whose tax returns answer 404 SM-001, 404 SM-002 or 410 SM-013, which the specification accepts),
 * compared with the golden streams in golden/ske-sirius-person-<event>. The certificate bundle the specification names
 * is made by the kit's TestKey; plain HTTP on the kit's host does not use it.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class SkattemeldingGoldenRunTest {

    static final String SPEC = "ske-sirius-person";
    static final String EVENTS = SiriusSource.BASE + "/fastsatt/hendelser/";

    @TempDir
    static Path bundles;

    @BeforeAll
    static void bundle() {
        TestKey.certified("dc-sirius-test").bundle(bundles, "ske-test-certs");
    }

    // the case of the specification: its read-ahead, as its task gives it, and the folder of its certificate bundle
    static SpecificationCase open(SiriusSource sirius) {
        return SpecificationCase.open().serve(sirius).readAhead(150).certificates(bundles);
    }

    static List<String> eventRequests(SiriusSource sirius) {
        return sirius.requests().stream().filter(request -> request.contains("/hendelser/")).toList();
    }

    // pages of 100 and 50 events, then the empty list past the end; each event's tax return, of which some answer
    // 404 SM-001, 404 SM-002 or 410 SM-013
    @Test
    @Timeout(120)
    void fastsatt() throws Exception {
        SiriusSource sirius = new SiriusSource(Sirius.ORIGIN);
        try (SpecificationCase engineCase = open(sirius)) {
            engineCase.parameter("event", "fastsatt").run(Sirius.spec(SPEC));
            assertEquals(List.of(
                    "GET " + EVENTS + "?fraSekvensnummer=1&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=101&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=151&antall=100"), eventRequests(sirius));
            assertEquals(3 + 150, sirius.requests().size());
            Sirius.assertGolden(engineCase, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream.txt");
        }
    }

    @Test
    @Timeout(120)
    void utkast() throws Exception {
        SiriusSource sirius = new SiriusSource(Sirius.ORIGIN);
        try (SpecificationCase engineCase = open(sirius)) {
            engineCase.run(Sirius.spec(SPEC));
            assertEquals(3 + 150, sirius.requests().size());
            Sirius.assertGolden(engineCase, "sirius-person-utkast", "ske-sirius-person-utkast", "stream.txt");
        }
    }

    // the first run is cut inside the first page, so no page of the feed is complete: the second starts the feed again
    // from its start, finds the entries written, and writes the rest: the stream of one whole run, its golden file
    @Test
    @Timeout(120)
    void fastsattStopAndContinue() throws Exception {
        SiriusSource sirius = new SiriusSource(Sirius.ORIGIN);
        try (SpecificationCase engineCase = open(sirius)) {
            engineCase.parameter("event", "fastsatt");
            engineCase.limit(21).run(Sirius.spec(SPEC));
            List<String> first = eventRequests(sirius);
            engineCase.noLimit().run(Sirius.spec(SPEC));
            List<String> all = eventRequests(sirius);
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=1&antall=100", first.getFirst());
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=1&antall=100", all.get(first.size()));
            Sirius.assertGolden(engineCase, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream.txt");
        }
    }
}
