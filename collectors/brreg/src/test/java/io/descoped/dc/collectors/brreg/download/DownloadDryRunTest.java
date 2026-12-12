package io.descoped.dc.collectors.brreg.download;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.TriedPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The dry run of enhetsregisteret-download against the gzip file its golden run's recording gives: the item stream
 * read from it is what the golden run published.
 */
class DownloadDryRunTest {

    @Test
    @Timeout(60)
    void theDownloadIsWhatItsGoldenRunPublished() {
        TriedPage page;
        try (SpecificationCase engineCase = SpecificationCase.open()) {
            page = engineCase.dryRun(Brreg.spec(DownloadGoldenRunTest.SPEC), "enheter-download",
                    Brreg.answer(DownloadGoldenRunTest.RECORDING, "/enhetsregisteret/api/enheter/lastned"));
        }

        assertNull(page.failure(), page.failure());
        assertEquals(Brreg.golden(DownloadGoldenRunTest.SPEC, "stream.txt"), Brreg.contents(page));
        assertNull(page.keptPage(), "a request that is no feed keeps no page");
    }
}
