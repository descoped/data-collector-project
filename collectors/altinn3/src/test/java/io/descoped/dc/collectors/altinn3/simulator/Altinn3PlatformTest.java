package io.descoped.dc.collectors.altinn3.simulator;

import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The refusals of the simulated Altinn 3 platform that the golden run does not reach. The platform is served on the
 * kit's host, and asked with a plain client.
 */
class Altinn3PlatformTest {

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final Altinn3Platform platform = new Altinn3Platform("https://platform.example.com", maskinporten);
    final SourceHost host = SourceHost.start().serve("altinn", platform);

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> send(HttpRequest.Builder request, String... headers) throws IOException, InterruptedException {
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    int status(String target, String... headers) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(host.url("altinn") + target)).GET(), headers).statusCode();
    }

    @Test
    void thatOnlyIssuedTokensAreTaken() throws Exception {
        assertEquals(401, status(Altinn3Platform.EXCHANGE));
        assertEquals(401, status(Altinn3Platform.EXCHANGE, "Authorization", "Bearer not-from-maskinporten"));
        maskinporten.issue("write-only", "altinn:serviceowner/instances.write");
        assertEquals(401, status(Altinn3Platform.EXCHANGE, "Authorization", "Bearer write-only"), "a token without instances.read");
        maskinporten.issue("read", Altinn3Platform.SCOPE_READ);
        assertEquals(200, status(Altinn3Platform.EXCHANGE, "Authorization", "Bearer read"));
        assertEquals(401, status(Altinn3Platform.INSTANCES_PATH + "?org=ssb&appId=" + Altinn3Platform.APP_ID));
        assertEquals(401, status(Altinn3Platform.INSTANCES_PATH + "?org=ssb&appId=" + Altinn3Platform.APP_ID,
                "Authorization", "Bearer " + Altinn3Platform.TOKEN_PREFIX + "made-up"));
    }

    @Test
    void thatStorageRefusesBadQueriesAndUnknownData() throws Exception {
        platform.issue("test-token");
        String[] auth = {"Authorization", "Bearer test-token"};
        assertEquals(200, status(Altinn3Platform.INSTANCES_PATH + "?org=ssb&appId=" + Altinn3Platform.APP_ID, auth));
        assertEquals(400, status(Altinn3Platform.INSTANCES_PATH + "?org=ssb", auth));
        assertEquals(403, status(Altinn3Platform.INSTANCES_PATH + "?org=skatt&appId=skatt/app", auth));
        String instance = Altinn3Platform.partyId(0) + "/" + Altinn3Platform.guid("instance", 0);
        assertEquals(200, status(Altinn3Platform.INSTANCES_PATH + "/" + instance + "/data/" + Altinn3Platform.guid("form", 0), auth));
        assertEquals(404, status(Altinn3Platform.INSTANCES_PATH + "/" + instance + "/data/" + Altinn3Platform.guid("form", 1), auth));
        assertEquals(405, send(HttpRequest.newBuilder(URI.create(host.url("altinn") + Altinn3Platform.INSTANCES_PATH))
                .DELETE()).statusCode());
    }
}
