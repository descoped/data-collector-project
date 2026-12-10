package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the tests of the collector share: the configuration an operator gives a worker that runs a specification of the
 * collector against the simulated Atlassian (the three origins mapped to the simulator, the client id as a setting, the
 * client secret and the scoped token in a secrets file, and the bindings of each to where it may go), the run of a
 * specification on a store that stays open, on the simulator's clock, and the comparison with a golden file.
 */
final class Harvest {

    static final String OAUTH = "confluence";
    static final String TOKEN = "confluence-token";
    static final String TOPIC = "confluence-" + ConfluenceSite.CLOUD_ID;
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    private Harvest() {
    }

    /**
     * The configuration of a worker.
     *
     * @param testServer the test server
     * @param secretsDir an empty folder the secrets file is written in
     * @param more       settings the test adds or replaces
     * @return the configuration
     */
    static Map<String, String> configuration(TestUriResolver testServer, Path secretsDir, Map<String, String> more) {
        Path secrets = secretsDir.resolve("confluence.secrets");
        try {
            Files.writeString(secrets, "confluence-client-secret=" + AtlassianIssuer.CLIENT_SECRET + "\n"
                    + "confluence.token=" + ConfluenceSimulator.SCOPED_TOKEN + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping", ConfluenceSources.hostMapping(testServer));
        // the setting the OAuth text reads, the secrets provider that holds the secrets the texts read, and where each
        // may go: the client secret only to Atlassian's issuer, the token only to the gateway
        configuration.put("spec.confluence.clientId", AtlassianIssuer.CLIENT_ID);
        configuration.put("data.collector.secrets.provider", "safe-configuration");
        configuration.put("data.collector.secrets.property-resource-path", secrets.toString());
        configuration.put("data.collector.credentials.confluence-client-secret.issuers", AtlassianIssuer.ISSUER);
        configuration.put("data.collector.credentials.confluence.token.origins", "https://api.atlassian.com");
        configuration.putAll(more);
        return configuration;
    }

    static ContentStore store(Map<String, String> configuration) {
        return ContentStoreInitializer.open("rawdata", configuration);
    }

    /**
     * One run of a specification on a store that stays open, on the simulator's clock.
     *
     * @param specification the name of the specification, without {@code -spec.dc}
     * @param configuration the worker's configuration
     * @param contentStore  the store
     * @param parameters    the values the task gives, besides the cloud id
     * @param limit         the most entries to publish, or {@code null} for no limit
     */
    static void run(String specification, Map<String, String> configuration, ContentStore contentStore,
                    Map<String, String> parameters, Integer limit) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(Specifications.load(specification))
                .configuration(configuration)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .clock(ConfluenceSources.clock())
                .parameter("cloudId", ConfluenceSite.CLOUD_ID);
        parameters.forEach(builder::parameter);
        Specifications.apply(builder, limit).build().run();
    }

    static String snapshot(ContentStore contentStore, String topic) throws InterruptedException {
        return StreamSnapshot.read(contentStore, topic);
    }

    static void assertGolden(String snapshot, String golden, String file) {
        StreamSnapshot.assertGolden(snapshot, GOLDEN.resolve(golden).resolve(file));
    }
}
