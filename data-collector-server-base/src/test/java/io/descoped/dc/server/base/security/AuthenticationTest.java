package io.descoped.dc.server.base.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.base.UndertowApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticationTest {

    static final String TOKEN = "authentication-test-token-0123456789abcdef";

    static final HttpClient client = HttpClient.newHttpClient();
    static UndertowApplication server;

    @BeforeAll
    static void beforeAll() {
        DynamicConfiguration configuration = BearerTokens.mounted(DynamicConfiguration.builder()
                .value("data.collector.metrics.jvm.disabled", "true"), TOKEN)
                .build();
        server = UndertowApplication.initializeUndertowApplication(configuration, 0);
        server.start();
    }

    @AfterAll
    static void afterAll() {
        server.stop();
    }

    static HttpResponse<String> send(String method, String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://" + server.getHost() + ":" + server.getPort() + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void thatEveryEndpointRequiresTheToken() throws Exception {
        for (String path : new String[]{"/ping", "/health", "/health/alive", "/health/ready", "/metrics"}) {
            HttpResponse<String> response = send("GET", path);
            assertEquals(401, response.statusCode(), path);
            assertEquals("Bearer realm=\"data-collector\"", response.headers().firstValue("WWW-Authenticate").orElse(null), path);
            assertEquals(401, send("GET", path, "Authorization", "Bearer wrong-token").statusCode(), path);
            assertEquals(401, send("GET", path, "Authorization", "Basic " + TOKEN).statusCode(), path);
            assertEquals(200, send("GET", path, "Authorization", "Bearer " + TOKEN).statusCode(), path);
        }
    }

    // initialized on port 0, the server reports the port it is bound to, and so does the health output (#62)
    @Test
    void thatTheBoundPortIsReported() throws Exception {
        assertTrue(server.getPort() > 0, "the port the listener is bound to");
        HttpResponse<String> health = send("GET", "/health", "Authorization", "Bearer " + TOKEN);
        JsonNode application = new ObjectMapper().readTree(health.body()).path("application");
        assertEquals(server.getPort(), application.path("port").asInt(), health.body());
    }

    @Test
    void thatTheSchemeIsReadWithoutCase() throws Exception {
        assertEquals(200, send("GET", "/ping", "Authorization", "bearer " + TOKEN).statusCode());
    }

    @Test
    void thatCorsIsOffByDefault() throws Exception {
        HttpResponse<String> preflight = send("OPTIONS", "/ping", "Origin", "https://example.org",
                "Access-Control-Request-Method", "GET");
        assertEquals(401, preflight.statusCode());
        assertFalse(preflight.headers().firstValue("Access-Control-Allow-Origin").isPresent());

        HttpResponse<String> response = send("GET", "/ping", "Origin", "https://example.org", "Authorization", "Bearer " + TOKEN);
        assertEquals(200, response.statusCode());
        assertFalse(response.headers().firstValue("Access-Control-Allow-Origin").isPresent());
    }

    @Test
    void thatTheServerDoesNotStartWithoutAToken() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.metrics.jvm.disabled", "true")
                .build();
        assertRefused("data.collector.server.authentication.bearer.secret is not set: every endpoint requires"
                + " authentication with a token the secrets client reads", configuration);
    }

    // a token written in the configuration is not read: the server needs it named and read as a secret
    @Test
    void thatATokenInTheConfigurationIsNotRead() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.metrics.jvm.disabled", "true")
                .value("data.collector.server.authentication.bearer.token", TOKEN)
                .build();
        assertRefused("data.collector.server.authentication.bearer.secret is not set: every endpoint requires"
                + " authentication with a token the secrets client reads", configuration);
    }

    // 31 bytes, and 31 bytes with the line break a file ends with, which is left out
    @Test
    void thatTheServerDoesNotStartWithAShortToken() {
        for (String token : new String[]{"0123456789abcdef0123456789abcde", "0123456789abcdef0123456789abcde\n",
                "0123456789abcdef0123456789abcde\r\n"}) {
            assertRefused("The token data.collector.server.authentication.bearer.secret names is shorter than 32 bytes",
                    BearerTokens.mounted(DynamicConfiguration.builder()
                            .value("data.collector.metrics.jvm.disabled", "true"), token).build());
        }
    }

    // the line break a file ends with is not part of the token
    @Test
    void thatAFinalLineBreakIsNotPartOfTheToken() throws Exception {
        DynamicConfiguration configuration = BearerTokens.mounted(DynamicConfiguration.builder()
                .value("data.collector.metrics.jvm.disabled", "true"), TOKEN + "\n").build();
        UndertowApplication other = UndertowApplication.initializeUndertowApplication(configuration, 0);
        other.start();
        try {
            URI ping = URI.create("http://" + other.getHost() + ":" + other.getPort() + "/ping");
            assertEquals(200, client.send(HttpRequest.newBuilder(ping).header("Authorization", "Bearer " + TOKEN)
                    .build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        } finally {
            other.stop();
        }
    }

    @Test
    void thatAMissingSecretIsRefused() {
        DynamicConfiguration configuration = BearerTokens.mounted(DynamicConfiguration.builder()
                        .value("data.collector.metrics.jvm.disabled", "true"), TOKEN)
                .value("data.collector.server.authentication.bearer.secret", "no-such-token")
                .build();
        assertRefused("The secret no-such-token that data.collector.server.authentication.bearer.secret names is not found",
                configuration);
    }

    @Test
    void thatAnUnknownSecretsProviderIsRefused() {
        DynamicConfiguration configuration = BearerTokens.mounted(DynamicConfiguration.builder()
                        .value("data.collector.metrics.jvm.disabled", "true"), TOKEN)
                .value("data.collector.server.authentication.secrets.provider", "no-such-provider")
                .build();
        assertRefused("No secrets provider has the name in data.collector.server.authentication.secrets.provider, with which"
                + " data.collector.server.authentication.bearer.secret is read", configuration);
    }

    static void assertRefused(String message, DynamicConfiguration configuration) {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> UndertowApplication.initializeUndertowApplication(configuration, 0));
        assertEquals(message, e.getMessage());
        assertNull(e.getCause(), "the cause may name what the provider read");
    }

    @Test
    void thatTheServerDoesNotStartWithAnUnknownProvider() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.metrics.jvm.disabled", "true")
                .value("data.collector.server.authentication.provider", "none")
                .build();
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> UndertowApplication.initializeUndertowApplication(configuration, 0));
        assertEquals("No authentication provider named: none", e.getMessage());
    }

    @Test
    void thatConfiguredCorsAnswersPreflightsBeforeAuthentication() throws Exception {
        DynamicConfiguration configuration = BearerTokens.mounted(DynamicConfiguration.builder()
                        .value("data.collector.metrics.jvm.disabled", "true")
                        .value("data.collector.server.cors.allow.origin", "https://example\\.org"), TOKEN)
                .build();
        UndertowApplication corsServer = UndertowApplication.initializeUndertowApplication(configuration, 0);
        corsServer.start();
        try {
            String base = "http://" + corsServer.getHost() + ":" + corsServer.getPort();
            HttpResponse<String> preflight = client.send(HttpRequest.newBuilder(URI.create(base + "/ping"))
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Origin", "https://example.org")
                    .header("Access-Control-Request-Method", "GET")
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(204, preflight.statusCode());
            assertEquals("https://example.org", preflight.headers().firstValue("Access-Control-Allow-Origin").orElse(null));

            HttpResponse<String> unauthenticated = client.send(HttpRequest.newBuilder(URI.create(base + "/ping"))
                    .header("Origin", "https://example.org")
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauthenticated.statusCode());
        } finally {
            corsServer.stop();
        }
    }
}
