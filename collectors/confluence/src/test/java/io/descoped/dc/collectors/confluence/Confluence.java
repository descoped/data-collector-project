package io.descoped.dc.collectors.confluence;

import io.descoped.dc.collectors.confluence.simulator.Atlassian;
import io.descoped.dc.collectors.confluence.simulator.AtlassianIssuer;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceGateway;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the tests of the collector share: the texts of its specifications, the case an operator's setup gives a worker
 * that runs one against the simulated Atlassian (its sources served, the cloud id the task gives, the client id as a
 * setting, the client secret and the scoped token as secrets, the bindings of each to where it may go, and the
 * simulator's clock), the snapshot of a topic, and the comparison with a golden file.
 */
public final class Confluence {

    /** The specification of the service account's OAuth 2.0 login. */
    public static final String OAUTH = "confluence";

    /** The specification of the service account's scoped API token. */
    public static final String TOKEN = "confluence-token";

    /** The topic of the made-up site, which both specifications write to. */
    public static final String TOPIC = "confluence-" + ConfluenceSite.CLOUD_ID;

    /** The golden files of a full harvest, which a run that resumed one or waited for its quota ends with too. */
    public static final String FULL = "confluence-full";

    /** The golden files, a folder for each run. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    private Confluence() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@link #OAUTH}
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
     * The case of a test against the simulated Atlassian, on its clock, with the secrets the texts read and the cloud
     * id of the made-up site, which a task gives the texts.
     *
     * @param atlassian  the simulated Atlassian, whose sources the case serves
     * @param secretsDir an empty folder the secrets are written in
     * @return the case
     */
    public static SpecificationCase open(Atlassian atlassian, Path secretsDir) {
        return serving(atlassian, secretsDir, Map.of()).parameter("cloudId", ConfluenceSite.CLOUD_ID);
    }

    /**
     * The case of a text that is not the collector's against the simulated Atlassian, on its clock, with the secrets
     * the collector's texts read and more of the test's own, and no value of a parameter.
     *
     * @param atlassian  the simulated Atlassian, whose sources the case serves
     * @param secretsDir an empty folder the secrets are written in
     * @param more       more secrets, by name
     * @return the case
     */
    public static SpecificationCase serving(Atlassian atlassian, Path secretsDir, Map<String, String> more) {
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("confluence-client-secret", AtlassianIssuer.CLIENT_SECRET);
        secrets.put("confluence.token", ConfluenceGateway.SCOPED_TOKEN);
        secrets.putAll(more);
        // the setting the OAuth text reads, the secrets the texts read, and where each may go: the client secret only
        // to Atlassian's issuer, the token only to the gateway
        return SpecificationCase.open().serve(atlassian.sources()).clock(atlassian.clock())
                .configure("data.collector.settings.confluence.clientId", AtlassianIssuer.CLIENT_ID)
                .secrets(secretsDir, secrets)
                .bindIssuers("confluence-client-secret", AtlassianIssuer.HOST)
                .bindOrigins("confluence.token", ConfluenceGateway.GATEWAY);
    }

    /**
     * The snapshot of a topic of the case's store.
     *
     * @param engineCase the case
     * @param topic      the topic
     * @return the snapshot
     * @throws InterruptedException when the test is interrupted
     */
    public static String snapshot(SpecificationCase engineCase, String topic) throws InterruptedException {
        return StreamSnapshot.read(engineCase.store(), topic);
    }

    /**
     * The positions of a snapshot, in the order of the stream.
     *
     * @param snapshot the snapshot
     * @return the positions
     */
    public static List<String> positions(String snapshot) {
        return snapshot.lines().filter(line -> line.startsWith("position ")).map(line -> line.substring(9)).toList();
    }

    /**
     * Asserts that a snapshot is a golden file.
     *
     * @param snapshot the snapshot
     * @param golden   the folder of the run's golden files, such as {@code confluence-full}
     * @param file     the file, such as {@code stream.txt}
     */
    public static void assertGolden(String snapshot, String golden, String file) {
        StreamSnapshot.assertGolden(snapshot, GOLDEN.resolve(golden).resolve(file));
    }
}
