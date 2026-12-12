package io.descoped.dc.collectors.altinn3.instances;

import io.descoped.dc.collectors.altinn3.Altinn3;
import io.descoped.dc.collectors.altinn3.simulator.Altinn3Platform;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.key.TestKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden run of altinn3-test-spec.dc, unedited: the instances of an app and their data elements, through a login by
 * requests that exchanges a Maskinporten token for an Altinn token, against the simulated Altinn 3 platform
 * (Altinn3Platform, built from the public documentation of Altinn Authentication and Storage: 12 made-up instances,
 * one attachment gone and one failing, which the specification accepts) and the simulated Maskinporten
 * (MaskinportenIssuer), compared with the golden stream in golden/altinn3-test. The certificate bundle whose key signs
 * the grant is made by the kit's TestKey, and the operator binds it to the issuer. The page topic is not held.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class InstancesGoldenRunTest {

    static final String SPEC = "altinn3-test";
    static final String BUNDLE = "ssb-test-certs";
    static final String STORAGE = "/storage/api/v1/instances";

    @TempDir
    Path bundles;

    // the token grant, the exchange, the one page of instances, and each instance's data elements: a form each, and
    // an attachment for every third, of which one is gone (404) and one fails (500)
    @Test
    @Timeout(120)
    void instances() throws Exception {
        TestKey.certified("dc-altinn-test").bundle(bundles, BUNDLE);
        MaskinportenIssuer maskinporten = new MaskinportenIssuer();
        Altinn3Platform platform = new Altinn3Platform(Altinn3.ORIGIN, maskinporten);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(maskinporten, platform)
                .certificates(bundles)
                .bindIssuers(BUNDLE, MaskinportenIssuer.issuer("test.maskinporten.no"))
                // the settings the specification reads
                .configure(Map.of(
                        "data.collector.settings.ssb.altinn.appId", "ssb/simulert-skjema",
                        "data.collector.settings.maskinporten.clientId", "00000000-0000-0000-0000-0000000a1717"))) {
            engineCase.run(Altinn3.spec(SPEC));
            assertEquals(1, maskinporten.grants().size());
            List<String> requests = platform.requests();
            assertEquals("GET /authentication/api/v1/exchange/maskinporten", requests.getFirst());
            assertEquals("GET " + STORAGE + "?org=ssb&appId=ssb/simulert-skjema", requests.get(1));
            assertEquals(2 + 12 + 4, requests.size(), requests.toString());
            Altinn3.assertGolden(engineCase, SPEC);
        }
    }
}
