package io.descoped.dc.collectors.brreg.enheter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.TriedPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The dry run of the first page of enhetsregisteret-test against the answer its golden run's recording gives for that
 * page: the items, their positions and what each stores are what the golden run published for the page, and the mark
 * of the page the dry run says it keeps is the golden run's.
 */
class EnheterDryRunTest {

    static final String PAGE_0 = "/enhetsregisteret/api/enheter/?page=0&size=20";

    @Test
    @Timeout(60)
    void thePageIsWhatItsGoldenRunPublished() throws IOException {
        TriedPage page;
        try (SpecificationCase engineCase = SpecificationCase.open()) {
            page = engineCase.dryRun(Brreg.spec(EnheterGoldenRunTest.SPEC), "enheter",
                    Brreg.answer(EnheterGoldenRunTest.RECORDING, PAGE_0));
        }

        assertNull(page.failure(), page.failure());
        assertEquals(Brreg.ORIGIN + "/enhetsregisteret/api/enheter/?page=0&size=20", page.url());
        Map<String, List<String>> golden = Brreg.golden(EnheterGoldenRunTest.SPEC, "stream.txt");
        Map<String, List<String>> firstPage = new LinkedHashMap<>();
        golden.entrySet().stream().limit(20).forEach(entry -> firstPage.put(entry.getKey(), entry.getValue()));
        assertEquals(firstPage, Brreg.contents(page));
        assertEquals("1", page.next(), "the next page");
        assertFalse(page.endOfStream());

        // the first page record of the golden run's page topic: the records before it are the feed's pass
        List<String> pageRecord = Brreg.golden(EnheterGoldenRunTest.SPEC, "pages.txt").entrySet().stream()
                .filter(entry -> entry.getKey().contains("\"kind\":\"page\"")).findFirst().orElseThrow().getValue();
        // the golden mark without what only a run knows: where the stream was, the positions the page released, and
        // the state of every key
        ObjectNode mark = (ObjectNode) new ObjectMapper().readTree(pageRecord.getFirst().substring("mark ".length()));
        mark.remove(List.of("layout", "streamAt", "last", "released", "state"));
        assertEquals(mark.toString(), page.keptPage(), "the first page's mark in the golden run's page topic");
        byte[] body = Files.readAllBytes(Brreg.RECORDED.resolve(EnheterGoldenRunTest.RECORDING).resolve("page-0.json"));
        assertEquals(Brreg.content("page", body), pageRecord.get(1),
                "the page the dry run keeps is the golden run's page document");
    }
}
