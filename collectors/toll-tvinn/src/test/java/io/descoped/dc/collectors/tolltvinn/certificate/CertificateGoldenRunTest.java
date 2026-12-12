package io.descoped.dc.collectors.tolltvinn.certificate;

import io.descoped.dc.collectors.tolltvinn.TollTvinn;
import io.descoped.dc.collectors.tolltvinn.simulator.ClearanceFeed;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.key.TestKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of toll-tvinn-api-test-spec.dc, unedited: the clearance feed with a business certificate as the
 * credential and no token, against the simulated clearance feed (ClearanceFeed: 45 made-up declarations), compared
 * with the golden streams in golden/toll-tvinn-api-test. Simulated, regression only, as the feed is not documented.
 * The bundle the specification names is made by the kit's TestKey; plain HTTP on the kit's host does not use it, so
 * mutual TLS is not covered here.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class CertificateGoldenRunTest {

    static final String SPEC = "toll-tvinn-api-test";

    @TempDir
    Path bundles;

    // pages of 25: two with entries and the empty one
    @Test
    void feed() throws Exception {
        TestKey.certified("dc-toll-test").bundle(bundles, "toll-test-certs");
        ClearanceFeed feed = new ClearanceFeed(TollTvinn.ORIGIN, new MaskinportenIssuer());
        try (SpecificationCase engineCase = SpecificationCase.open().serve(feed).readAhead(150)
                .certificates(bundles)) {
            engineCase.run(TollTvinn.spec(SPEC));
            assertEquals(3, feed.requests().size(), feed.requests().toString());
            TollTvinn.assertOnlyFeedRequests(feed.requests());
            TollTvinn.assertGolden(engineCase, SPEC);
        }
    }
}
