package io.descoped.dc.test.closed;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.Simulator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The scripted issuer given Entra's shape: the tenant's metadata where Microsoft serves it and not at RFC 8414's path,
 * and a client assertion taken only as Microsoft documents it: the certificate's x5t#S256, typ JWT, aud the token
 * endpoint, the client_id beside it. dc's logins against it are in data-collector-core's OAuthClientTest.
 */
@ExtendWith(TestServerExtension.class)
class EntraShapeTest {

    static final String CLIENT_ID = "00001111-aaaa-2222-bbbb-3333cccc4444";
    static final String TENANT_PATH = "/" + EntraShape.TENANT;

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-entra-shape");
    }

    @BeforeEach
    void shape() {
        Simulator.oauth().reset();
        EntraShape.apply(Simulator.oauth());
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
    }

    @AfterEach
    void forget() {
        Simulator.oauth().reset();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/oauth" + path)));
    }

    @Test
    void thatTheMetadataIsTheTenantsAtOpenIdConnectsPathAlone() throws Exception {
        HttpResponse<String> answer = send(request(TENANT_PATH + "/v2.0/.well-known/openid-configuration").GET());

        assertEquals(200, answer.statusCode(), answer::body);
        Map<?, ?> metadata = new ObjectMapper().readValue(answer.body(), Map.class);
        assertEquals(EntraShape.issuer(EntraShape.TENANT), metadata.get("issuer"));
        assertEquals("https://login.microsoftonline.com/" + EntraShape.TENANT + "/oauth2/v2.0/token",
                metadata.get("token_endpoint"));
        assertEquals(List.of("client_secret_post", "private_key_jwt", "client_secret_basic",
                "self_signed_tls_client_auth"), metadata.get("token_endpoint_auth_methods_supported"));
        assertFalse(metadata.containsKey("token_endpoint_auth_signing_alg_values_supported"));
        assertFalse(metadata.containsKey("grant_types_supported"));
        assertEquals(404, send(request("/.well-known/oauth-authorization-server" + TENANT_PATH + "/v2.0").GET())
                .statusCode());
        assertEquals(404, send(request("/.well-known/openid-configuration").GET()).statusCode());
    }

    @Test
    void thatAnAssertionAsMicrosoftDocumentsItIsTaken() throws Exception {
        HttpResponse<String> answer = token(form(assertion(JWSAlgorithm.PS256, UnaryOperator.identity(),
                EntraShape.tokenEndpoint(EntraShape.TENANT)), true));

        assertEquals(200, answer.statusCode(), answer::body);
        assertEquals(List.of(), Simulator.oauth().refusals());
        assertEquals(200, token(form(assertion(JWSAlgorithm.RS256, UnaryOperator.identity(),
                EntraShape.tokenEndpoint(EntraShape.TENANT)), true)).statusCode());
    }

    @Test
    void thatAnAssertionWithoutTheThumbprintIsRefused() throws Exception {
        HttpResponse<String> answer = token(form(assertion(JWSAlgorithm.PS256,
                header -> header.x509CertSHA256Thumbprint(null),
                EntraShape.tokenEndpoint(EntraShape.TENANT)), true));

        assertEquals(401, answer.statusCode(), answer::body);
        assertEquals(List.of("x5t#S256 is missing"), Simulator.oauth().refusals());
    }

    @Test
    void thatAnAssertionWhoseAudienceIsTheIssuerIsRefused() throws Exception {
        HttpResponse<String> answer = token(form(assertion(JWSAlgorithm.PS256, UnaryOperator.identity(),
                EntraShape.issuer(EntraShape.TENANT)), true));

        assertEquals(401, answer.statusCode(), answer::body);
        assertEquals(List.of("aud must be " + EntraShape.tokenEndpoint(EntraShape.TENANT)),
                Simulator.oauth().refusals());
    }

    @Test
    void thatAnAssertionWithoutTheClientIdOrOfAnotherTypeIsRefused() throws Exception {
        assertEquals(400, token(form(assertion(JWSAlgorithm.PS256, UnaryOperator.identity(),
                EntraShape.tokenEndpoint(EntraShape.TENANT)), false)).statusCode());
        assertEquals(401, token(form(assertion(JWSAlgorithm.PS256,
                header -> header.type(new JOSEObjectType("client-authentication+jwt")),
                EntraShape.tokenEndpoint(EntraShape.TENANT)), true)).statusCode());
        assertEquals(List.of("client_id is missing", "typ must be JWT"), Simulator.oauth().refusals());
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
        form.put("scope", "https://graph.microsoft.com/.default");
        if (clientId) {
            form.put("client_id", CLIENT_ID);
        }
        form.put("client_assertion_type", OAuthProvider.ASSERTION_TYPE);
        form.put("client_assertion", assertion);
        form.put("grant_type", OAuthProvider.CLIENT_CREDENTIALS);
        return form;
    }

    // the assertion of the certificate credentials page: x5t#S256, typ JWT, x5c beside them as dc sends it; a change
    // of the header before it is signed
    static String assertion(JWSAlgorithm algorithm, UnaryOperator<JWSHeader.Builder> change, String audience)
            throws Exception {
        Base64URL thumbprint = Base64URL.encode(MessageDigest.getInstance("SHA-256")
                .digest(material.certificate().getEncoded()));
        JWSHeader.Builder header = new JWSHeader.Builder(algorithm).type(JOSEObjectType.JWT)
                .x509CertSHA256Thumbprint(thumbprint)
                .x509CertChain(List.of(Base64.encode(material.certificate().getEncoded())));
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder().audience(audience).issuer(CLIENT_ID).subject(CLIENT_ID)
                .jwtID(UUID.randomUUID().toString()).notBeforeTime(Date.from(now)).issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(60))).build();
        SignedJWT jwt = new SignedJWT(change.apply(header).build(), claims);
        jwt.sign(new RSASSASigner(material.keyPair().getPrivate()));
        assertNull(jwt.getHeader().getKeyID());
        return jwt.serialize();
    }
}
