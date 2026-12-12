package io.descoped.dc.collectors.tolltvinn.maskinporten;

import io.descoped.dc.collectors.tolltvinn.TollTvinn;
import io.descoped.dc.collectors.tolltvinn.simulator.ClearanceFeed;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.key.TestKey;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of toll-tvinn-test-spec.dc, unedited: the clearance feed through an oauth login to Maskinporten, whose
 * JWT grant the key of a certificate bundle signs, against the simulated Maskinporten (MaskinportenIssuer) and the
 * simulated clearance feed (ClearanceFeed: 45 made-up declarations), compared with the golden streams in
 * golden/toll-tvinn-test. Simulated, regression only: Tolletaten does not document the feed, so the golden files show
 * that the engine did not change, not that the specification matches the feed. The bundle is made by the kit's TestKey,
 * and the operator binds it to the issuer it may go to.
 *
 * The iteration limit counts pages and entries, so with pages of 10 entries, 11 * k publishes k whole pages and cuts
 * the next one before its first entry. Run with -Dgolden.update=true to rewrite the golden files after a deliberate
 * change, and read their diff.
 */
class MaskinportenGoldenRunTest {

    static final String SPEC = "toll-tvinn-test";
    static final String BUNDLE = "ssb-test-certs";

    @TempDir
    static Path bundles;

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final ClearanceFeed feed = new ClearanceFeed(TollTvinn.ORIGIN, maskinporten);

    @BeforeAll
    static void bundle() {
        TestKey.certified("dc-toll-test").bundle(bundles, BUNDLE);
    }

    // the case of the specification: its read-ahead, as its task gives it, the folder of its certificate bundle, and
    // the operator's binding of the bundle to the issuer
    SpecificationCase open() {
        return SpecificationCase.open().serve(maskinporten, feed).readAhead(150).certificates(bundles)
                .bindIssuers(BUNDLE, MaskinportenIssuer.issuer("test.maskinporten.no"));
    }

    // a token, then pages of 10: five with entries and the empty one that ends the feed
    @Test
    void feed() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(TollTvinn.spec(SPEC));
            assertEquals(1, maskinporten.grants().size());
            assertEquals(6, feed.requests().size(), feed.requests().toString());
            TollTvinn.assertOnlyFeedRequests(feed.requests());
            TollTvinn.assertGolden(engineCase, SPEC);
        }
    }

    // resumes from the last position, the id of the newest entry published, which is the marker of the next page
    @Test
    void feedStopAndContinue() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.limit(11 * 2).run(TollTvinn.spec(SPEC));
            int firstRun = feed.requests().size();
            engineCase.noLimit().run(TollTvinn.spec(SPEC));
            assertEquals(2, maskinporten.grants().size(), "one grant for each run");
            assertEquals(3, firstRun, "two pages and the third, cut before its first entry");
            // the second run starts after the newest entry of page 2 (the 20th), the marker of page 3
            assertEquals("GET " + ClearanceFeed.FEED_PATH + "?marker=" + ClearanceFeed.id(19)
                    + "&limit=10&direction=forward", feed.requests().get(firstRun));
            assertEquals(firstRun + 4, feed.requests().size(), "pages 3, 4 and 5, and the empty page");
            TollTvinn.assertOnlyFeedRequests(feed.requests());
            TollTvinn.assertGolden(engineCase, SPEC);
        }
    }
}
