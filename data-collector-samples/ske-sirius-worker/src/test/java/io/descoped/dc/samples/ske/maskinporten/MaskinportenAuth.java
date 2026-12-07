package io.descoped.dc.samples.ske.maskinporten;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.HttpStatus;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.samples.ske.freg.SimpleFregMaskinportenTest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.sql.Date;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MaskinportenAuth {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final Logger LOG = LoggerFactory.getLogger(SimpleFregMaskinportenTest.class);
    static final boolean LOG_ACCESS_TOKENS = false;
    public static final String TEST_MASKINPORTEN_NO = "https://test.maskinporten.no/";
    public static final String MASKINPORTEN_NO = "https://maskinporten.no/";

    private final String maskinportenURL;
    private final String clientId;
    private final CertificateContext certificateContext;
    private final Client client;

    public MaskinportenAuth(String maskinportenURL, String clientId, Path certsFolder, String sslBundleName) {
        this.maskinportenURL = maskinportenURL;
        this.clientId = clientId;
        // Load BusinessSSL
        assertTrue(certsFolder.toFile().exists());
        CertificateFactory certificateFactory = CertificateFactory.scanAndCreate(certsFolder);
        certificateContext = certificateFactory.getCertificateContext(sslBundleName);
        assertNotNull(certificateContext);

        this.client = Client.newClientBuilder().sslContext(certificateContext.sslContext()).build();
    }

    public MaskinportenAuth(String maskinportenURL, String clientId, CertificateContext certificateContext) {
        this.maskinportenURL = maskinportenURL;
        this.clientId = clientId;
        // Load BusinessSSL
        this.certificateContext = certificateContext;
        this.client = Client.newClientBuilder().sslContext(certificateContext.sslContext()).build();
    }

    public String createMaskinportenJwtGrant() {
        return createMaskinportenJwtGrant(30);
    }

    public String createMaskinportenJwtGrant(int expirationInSeconds) {
        // Sign the grant with the bundle's RSA key, RS256, its certificates in x5c
        KeyPair keyPair = certificateContext.keyPair();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .x509CertChain(List.of(certificateContext.clientCertificates()).stream()
                        .map(crt -> com.nimbusds.jose.util.Base64.encode(getEncodedCertificate(crt))).toList())
                .build();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .audience(maskinportenURL)
                .claim("scope", "folkeregister:deling/svalbardregister folkeregister:deling/offentligmedhjemmel")
                .issuer(clientId)
                .expirationTime(Date.from(Instant.now().atOffset(ZoneOffset.UTC).plusSeconds(expirationInSeconds).toInstant()))
                .issueTime(Date.from(Instant.now().atOffset(ZoneOffset.UTC).toInstant()))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        try {
            jwt.sign(new RSASSASigner(keyPair.getPrivate()));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    public String getMaskinportenJwtAccessToken(String jwtGrant) throws Exception {
        String payload = String.format("grant_type=%s&assertion=%s", "urn:ietf:params:oauth:grant-type:jwt-bearer", jwtGrant);
        Request request = Request.newRequestBuilder()
                .url(maskinportenURL + "token")
//                .header("Accept", "application/xml")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(payload.getBytes())
                .build();
        Response response = client.send(request);
        assertEquals(200, response.statusCode(), getHttpError(response));
        JsonNode jsonNode = JSON.readValue(new String(response.body(), StandardCharsets.UTF_8), JsonNode.class);
        String accessToken = jsonNode.get("access_token").asText();
        if (LOG_ACCESS_TOKENS) {
            LOG.debug("Acquired-Maskinporten-AccessToken: {}", accessToken);
        }
        return accessToken;
    }

    byte[] getEncodedCertificate(X509Certificate crt) {
        try {
            return crt.getEncoded();
        } catch (CertificateEncodingException e) {
            throw new RuntimeException(e);
        }
    }

    String getHttpError(Response response) {
        String body = new String(response.body(), StandardCharsets.UTF_8);
        return String.format("%s [%s] %s%s", response.url(), response.statusCode(), HttpStatus.valueOf(response.statusCode()).reason(), body.isEmpty() ? "" : String.format("%n%s", body));
    }

}
