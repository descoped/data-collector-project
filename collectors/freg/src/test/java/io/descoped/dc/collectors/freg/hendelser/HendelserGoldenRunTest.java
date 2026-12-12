package io.descoped.dc.collectors.freg.hendelser;

import io.descoped.dc.collectors.freg.Freg;
import io.descoped.dc.collectors.freg.simulator.Folkeregisteret;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of the event feeds (hendelser) of FREG, each specification unedited: ske-freg-konsument-test-spec.dc and
 * ske-freg-playground-spec.dc (offentlig med hjemmel, a business certificate, each event's document and person) and
 * ske-freg-brsv-konsument-test-spec.dc (the Svalbard register with a Maskinporten token, each person with its history),
 * against the simulated Folkeregisteret (Folkeregisteret, built from Skatteetaten's public documentation: 10 made-up
 * persons, 25 events) and the simulated Maskinporten (MaskinportenIssuer), compared with the golden streams and page
 * topics in golden/<specification>. The Svalbard register is not publicly documented, so its run is regression only.
 * The certificate bundles are made by the kit's TestKey; plain HTTP on the kit's host does not use them.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class HendelserGoldenRunTest {

    static final String OMH = Folkeregisteret.OMH;
    static final int READ_AHEAD = 1500;

    @TempDir
    Path bundles;

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final Folkeregisteret register = new Folkeregisteret(Freg.ORIGINS, maskinporten);

    SpecificationCase open() {
        return Freg.open(register, maskinporten, bundles, READ_AHEAD);
    }

    // the feed's one page of 25 events and the page past the end; each event's document and person
    @Test
    void konsumentTest() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Freg.spec("ske-freg-konsument-test"));
            assertEquals(2 + 25 + 25, register.requests().size(), register.requests().toString());
            Freg.assertGolden(engineCase, "freg-konsument-test", "ske-freg-konsument-test", "stream.txt");
            Freg.assertGolden(engineCase, "freg-konsument-test-pages", "ske-freg-konsument-test", "pages.txt");
        }
    }

    // the first run is cut inside the feed's only page, after 11 entries, so no page of the feed is complete: the second
    // starts the feed again from its start, finds the 11 entries written, and writes the rest. The stream and the pages
    // are those of one whole run: its golden files
    @Test
    void konsumentTestStopAndContinue() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.limit(11).run(Freg.spec("ske-freg-konsument-test"));
            int firstRun = register.requests().size();
            engineCase.noLimit().run(Freg.spec("ske-freg-konsument-test"));
            assertEquals("GET " + OMH + "/hendelser/feed/?seq=1", register.requests().get(firstRun));
            Freg.assertGolden(engineCase, "freg-konsument-test", "ske-freg-konsument-test", "stream.txt");
            Freg.assertGolden(engineCase, "freg-konsument-test-pages", "ske-freg-konsument-test", "pages.txt");
        }
    }

    @Test
    void playground() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Freg.spec("ske-freg-playground"));
            assertEquals(2 + 25 + 25, register.requests().size(), register.requests().toString());
            Freg.assertGolden(engineCase, "freg-playground", "ske-freg-playground", "stream.txt");
            Freg.assertGolden(engineCase, "freg-playground-pages", "ske-freg-playground", "pages.txt");
        }
    }

    // the Svalbard register with a Maskinporten token; each person with its history
    @Test
    void brsvKonsumentTest() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Freg.spec("ske-freg-brsv-konsument-test"));
            assertEquals(1, maskinporten.grants().size());
            Freg.assertGolden(engineCase, "freg-brsv-konsument-test", "ske-freg-brsv-konsument-test", "stream.txt");
            Freg.assertGolden(engineCase, "freg-brsv-konsument-test-pages", "ske-freg-brsv-konsument-test", "pages.txt");
        }
    }
}
