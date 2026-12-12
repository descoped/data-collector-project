package io.descoped.dc.collectors.freg.uttrekk;

import io.descoped.dc.collectors.freg.Freg;
import io.descoped.dc.collectors.freg.simulator.Folkeregisteret;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of the complete extracts (uttrekk) of FREG, each specification unedited: ske-freg-bulk-uttrekk-spec.dc
 * (offentlig med hjemmel, a business certificate) and ske-freg-brsv-bulk-uttrekk-spec.dc (the Svalbard register with a
 * Maskinporten token), each as written and with the value a task gives its parameter fromFeedSequence, against the
 * simulated Folkeregisteret (Folkeregisteret: 10 made-up persons, 25 events) and the simulated Maskinporten
 * (MaskinportenIssuer), compared with the golden streams in golden/<specification> and, for a run from the last event,
 * golden/<specification>-feedsekvensnr-25. The Svalbard register is not publicly documented, so its runs are regression
 * only. The certificate bundles are made by the kit's TestKey; plain HTTP on the kit's host does not use them.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class UttrekkGoldenRunTest {

    static final String OMH = Folkeregisteret.OMH;
    static final String BRSV = Folkeregisteret.BRSV;
    static final int READ_AHEAD = 100_000;

    @TempDir
    Path bundles;

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final Folkeregisteret register = new Folkeregisteret(Freg.ORIGINS, maskinporten);

    SpecificationCase open() {
        return Freg.open(register, maskinporten, bundles, READ_AHEAD);
    }

    // the requests to the register, with job ids and document ids as <job> and <doc>, and the parts left out, sorted
    List<String> sortedRequests() {
        return register.requests().stream()
                .map(request -> request.replaceAll("uttrekk/[0-9a-f-]{36}/", "uttrekk/<job>/")
                        .replaceAll("arkiv/[0-9a-f]{32}\\?.*", "arkiv/<doc>"))
                .sorted()
                .toList();
    }

    // The requests of a complete extract: the job, then each batch of up to 4 documents with the lookups of its
    // documents, then the empty batch that ends it.
    static List<String> extractRequests(String api, int feedSequence, int documents) {
        List<String> requests = new ArrayList<>();
        requests.add("GET " + api + "/uttrekk/komplett?feedsekvensnr=" + feedSequence);
        int batches = (documents + 3) / 4;
        for (int batch = 0; batch <= batches; batch++) {
            requests.add("GET " + api + "/uttrekk/<job>/batch/" + batch);
            for (int document = 0; batch < batches && document < Math.min(4, documents - 4 * batch); document++) {
                requests.add("GET " + api + "/personer/arkiv/<doc>");
            }
        }
        return requests.stream().sorted().toList();
    }

    // as written, the example asks for the extract from sequence number 0: every person document valid then (none)
    // and every later change, so all 25 documents in batches of 4, then {} ends the run (the feed's next batch is
    // never null; the batch with no documents ends it). The order of the requests varies, as the next batch is asked
    // for while the documents of the last are still fetched
    @Test
    @Timeout(120)
    void bulkUttrekk() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Freg.spec("ske-freg-bulk-uttrekk"));
            assertEquals(extractRequests(OMH, 0, 25), sortedRequests());
            Freg.assertGolden(engineCase, "freg-uttrekk-komplett", "ske-freg-bulk-uttrekk", "stream.txt");
        }
    }

    // a value the task gives for the specification's parameter fromFeedSequence wins over its default; from the last
    // event, the extract is the 10 persons' documents valid then, and no later change
    @Test
    @Timeout(120)
    void bulkUttrekkFromTheLastEvent() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.parameter("fromFeedSequence", "25").run(Freg.spec("ske-freg-bulk-uttrekk"));
            assertEquals(extractRequests(OMH, 25, 10), sortedRequests());
            Freg.assertGolden(engineCase, "freg-uttrekk-komplett", "ske-freg-bulk-uttrekk-feedsekvensnr-25",
                    "stream.txt");
        }
    }

    @Test
    @Timeout(120)
    void brsvBulkUttrekk() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Freg.spec("ske-freg-brsv-bulk-uttrekk"));
            assertEquals(1, maskinporten.grants().size());
            assertEquals(extractRequests(BRSV, 0, 25), sortedRequests());
            Freg.assertGolden(engineCase, "freg-brsv-uttrekk-komplett", "ske-freg-brsv-bulk-uttrekk", "stream.txt");
        }
    }

    @Test
    @Timeout(120)
    void brsvBulkUttrekkFromTheLastEvent() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.parameter("fromFeedSequence", "25").run(Freg.spec("ske-freg-brsv-bulk-uttrekk"));
            assertEquals(1, maskinporten.grants().size());
            assertEquals(extractRequests(BRSV, 25, 10), sortedRequests());
            Freg.assertGolden(engineCase, "freg-brsv-uttrekk-komplett", "ske-freg-brsv-bulk-uttrekk-feedsekvensnr-25",
                    "stream.txt");
        }
    }
}
