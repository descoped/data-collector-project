package io.descoped.dc.simulator.entra;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.OAuthIssuer.Client;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Entra's issuer: the tenant's metadata where Microsoft serves it and not at RFC 8414's path, a client assertion taken
 * only as Microsoft documents it (the certificate's x5t#S256, typ JWT, aud the token endpoint, the client_id beside
 * it), a client secret in the form, and a scope of Graph or a SharePoint host alone. dc's logins against it are in
 * data-collector-core's OAuthClientTest and the SharePoint connector's tests.
 */
class EntraIssuerTest {

    static final String CLIENT_ID = "00001111-aaaa-2222-bbbb-3333cccc4444";
    static final String TENANT_PATH = "/" + EntraIssuer.TENANT;
    static final TestKey KEY = TestKey.certified("dc-entra");
    static final ObjectMapper JSON = new ObjectMapper();

    final EntraIssuer issuer = new EntraIssuer().client(Client.withCertificate(CLIENT_ID, KEY.certificate()))
            .sharePoint("https://contoso.sharepoint.com");
    final SourceHost host = SourceHost.start().serve("entra", issuer);

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(host.url("entra") + path));
    }

    @Test
    void thatTheMetadataIsTheTenantsAtOpenIdConnectsPathAlone() throws Exception {
        HttpResponse<String> answer = send(request(TENANT_PATH + "/v2.0/.well-known/openid-configuration").GET());

        assertEquals(200, answer.statusCode(), answer::body);
        Map<?, ?> metadata = JSON.readValue(answer.body(), Map.class);
        assertEquals(EntraIssuer.issuer(EntraIssuer.TENANT), metadata.get("issuer"));
        assertEquals("https://login.microsoftonline.com/" + EntraIssuer.TENANT + "/oauth2/v2.0/token",
                metadata.get("token_endpoint"));
        assertEquals(List.of("client_secret_post", "private_key_jwt", "client_secret_basic",
                "self_signed_tls_client_auth"), metadata.get("token_endpoint_auth_methods_supported"));
        assertFalse(metadata.containsKey("token_endpoint_auth_signing_alg_values_supported"));
        assertFalse(metadata.containsKey("grant_types_supported"));
        assertEquals(404, send(request("/.well-known/oauth-authorization-server" + TENANT_PATH + "/v2.0").GET())
                .statusCode());
        assertEquals(404, send(request("/.well-known/openid-configuration").GET()).statusCode());
        assertEquals(List.of(EntraIssuer.HOST), issuer.origins());
    }

    @Test
    void thatAnAssertionAsMicrosoftDocumentsItIsTaken() throws Exception {
        HttpResponse<String> answer = token(form(assertion("PS256", UnaryOperator.identity(),
                EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), true));

        assertEquals(200, answer.statusCode(), answer::body);
        assertEquals(List.of(), issuer.refusals());
        assertEquals(200, token(form(assertion("RS256", UnaryOperator.identity(),
                EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), true)).statusCode());
        String token = (String) JSON.readValue(answer.body(), Map.class).get("access_token");
        assertTrue(issuer.graphToken(token));
        assertFalse(issuer.sharePointToken(token));
    }

    @Test
    void thatAnAssertionWithoutTheThumbprintIsRefused() throws Exception {
        HttpResponse<String> answer = token(form(assertion("PS256", header -> {
            header.remove("x5t#S256");
            return header;
        }, EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), true));

        assertEquals(401, answer.statusCode(), answer::body);
        assertEquals(List.of("x5t#S256 is missing"), issuer.refusals());
        assertTrue(answer.body().contains("AADSTS"), answer::body);
    }

    @Test
    void thatAnAssertionWhoseAudienceIsTheIssuerIsRefused() throws Exception {
        HttpResponse<String> answer = token(form(assertion("PS256", UnaryOperator.identity(),
                EntraIssuer.issuer(EntraIssuer.TENANT)), true));

        assertEquals(401, answer.statusCode(), answer::body);
        assertEquals(List.of("aud must be " + EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), issuer.refusals());
    }

    @Test
    void thatAnAssertionWithoutTheClientIdOrOfAnotherTypeIsRefused() throws Exception {
        assertEquals(400, token(form(assertion("PS256", UnaryOperator.identity(),
                EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), false)).statusCode());
        assertEquals(401, token(form(assertion("PS256", header -> {
            header.put("typ", "client-authentication+jwt");
            return header;
        }, EntraIssuer.tokenEndpoint(EntraIssuer.TENANT)), true)).statusCode());
        assertEquals(List.of("client_id is missing", "typ must be JWT"), issuer.refusals());
    }

    // a client secret in the form, as Entra takes it, for the scope of a SharePoint host the test named, and no
    // other scope; SharePoint takes a token only an assertion proved
    @Test
    void thatASecretInTheFormIsTakenForAScopeOfGraphOrSharePointAlone() throws Exception {
        issuer.client("secret-app", "the-secret");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", OAuthIssuer.CLIENT_CREDENTIALS);
        form.put("client_id", "secret-app");
        form.put("client_secret", "the-secret");
        form.put("scope", "https://contoso.sharepoint.com/.default");
        HttpResponse<String> answer = token(form);

        assertEquals(200, answer.statusCode(), answer::body);
        String token = (String) JSON.readValue(answer.body(), Map.class).get("access_token");
        assertFalse(issuer.sharePointToken(token), "a secret does not prove the app to SharePoint");

        form.put("scope", "https://other.example/.default");
        HttpResponse<String> refused = token(form);
        assertEquals(400, refused.statusCode());
        assertTrue(refused.body().contains("AADSTS1002012"), refused::body);
    }

    HttpResponse<String> token(Map<String, String> form) throws Exception {
        String body = form.entrySet().stream().map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(),
                StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        return send(request(TENANT_PATH + "/oauth2/v2.0/token")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    static Map<String, String> form(String assertion, boolean clientId) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("scope", EntraIssuer.GRAPH_SCOPE);
        if (clientId) {
            form.put("client_id", CLIENT_ID);
        }
        form.put("client_assertion_type", OAuthIssuer.ASSERTION_TYPE);
        form.put("client_assertion", assertion);
        form.put("grant_type", OAuthIssuer.CLIENT_CREDENTIALS);
        return form;
    }

    // the assertion of the certificate credentials page: x5t#S256, typ JWT, x5c beside them as dc sends it, no kid; a
    // change of the header before it is signed
    static String assertion(String algorithm, UnaryOperator<Map<String, Object>> change, String audience)
            throws Exception {
        byte[] certificate = KEY.certificate().getEncoded();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", algorithm);
        header.put("typ", "JWT");
        header.put("x5t#S256", Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(certificate)));
        header.put("x5c", List.of(Base64.getEncoder().encodeToString(certificate)));
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("aud", audience);
        claims.put("iss", CLIENT_ID);
        claims.put("sub", CLIENT_ID);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("nbf", now);
        claims.put("iat", now);
        claims.put("exp", now + 60);
        Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
        String content = url.encodeToString(JSON.writeValueAsBytes(change.apply(header))) + "."
                + url.encodeToString(JSON.writeValueAsBytes(claims));
        Signature signature;
        if (algorithm.equals("PS256")) {
            signature = Signature.getInstance("RSASSA-PSS");
            signature.setParameter(new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
        } else {
            signature = Signature.getInstance("SHA256withRSA");
        }
        signature.initSign(KEY.privateKey());
        signature.update(content.getBytes(StandardCharsets.US_ASCII));
        return content + "." + url.encodeToString(signature.sign());
    }
}
