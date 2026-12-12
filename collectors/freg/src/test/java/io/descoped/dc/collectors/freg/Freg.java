package io.descoped.dc.collectors.freg;

import io.descoped.dc.collectors.freg.simulator.Folkeregisteret;
import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * What the tests of the collector share: the origins of the register its specifications name, the texts of its
 * specifications, as the server takes them, the case they run in, and the folder of the golden files.
 */
public final class Freg {

    /** The origins of the register and its test environments, which the specifications name. */
    public static final List<String> ORIGINS = List.of(
            "https://folkeregisteret-api-konsument.sits.no",
            "https://folkeregisteret-api-konsument-playground.sits.no",
            "https://folkeregisteret.api.skatteetaten.no");

    /** The golden files, a folder for each specification, or each run of one with a value of its own. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    // the certificate bundles the specifications name, each with the issuer the operator binds it to, if any
    static final Map<String, String> BUNDLES = Map.of(
            "ske-test-certs", "",
            "ske-p12-certs", MaskinportenIssuer.issuer("maskinporten.no"),
            "ssb-test-certs", MaskinportenIssuer.issuer("test.maskinporten.no"));

    private Freg() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code ske-freg-playground}
     * @return the text
     */
    public static String spec(String name) {
        try {
            return Files.readString(Path.of("specs").resolve(name + "-spec.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The case of the collector's specifications: the register and Maskinporten served, the certificate bundles the
     * specifications name (made by the kit's {@link TestKey}), each bound to the issuer its grant goes to, the settings
     * the Maskinporten specifications read, and a read-ahead, as their tasks give it.
     *
     * @param register     the simulated register
     * @param maskinporten the simulated Maskinporten
     * @param bundles      a folder for the bundles
     * @param readAhead    the pages read ahead
     * @return the case
     */
    public static SpecificationCase open(Folkeregisteret register, MaskinportenIssuer maskinporten, Path bundles,
                                         int readAhead) {
        TestKey key = TestKey.certified("dc-freg-test");
        BUNDLES.keySet().forEach(bundle -> key.bundle(bundles, bundle));
        SpecificationCase engineCase = SpecificationCase.open().serve(maskinporten, register).readAhead(readAhead)
                .certificates(bundles)
                .configure(Map.of(
                        "data.collector.settings.ssb.ske.freg.clientId", "00000000-0000-0000-0000-00000000f4e9",
                        "data.collector.settings.ssb.ske.freg.prod.clientId", "00000000-0000-0000-0000-00000000f4e9"));
        BUNDLES.forEach((bundle, issuer) -> {
            if (!issuer.isEmpty()) {
                engineCase.bindIssuers(bundle, issuer);
            }
        });
        return engineCase;
    }

    /**
     * Asserts that a topic of the case's store is its golden file.
     *
     * @param engineCase the case
     * @param topic      the topic
     * @param folder     the folder of golden files, such as {@code ske-freg-playground}
     * @param file       the golden file, such as {@code stream.txt}
     * @throws InterruptedException when the test is interrupted
     */
    public static void assertGolden(SpecificationCase engineCase, String topic, String folder, String file)
            throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), topic),
                GOLDEN.resolve(folder).resolve(file));
    }
}
