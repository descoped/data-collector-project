package io.descoped.dc.core.engine;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Signs the JWT grant of an identity with the key of its certificate bundle, RS256: the header holds {@code alg} and
 * {@code x5c} (each certificate checked for validity); every value of the identity is filled in over the names the
 * signing request sees, as every value is ({@link Values#fill}); {@code iss} is the issuer and {@code aud} the
 * audience; then every claim and every line of the identity under its own name, by name; then {@code iat} now,
 * {@code exp} that plus the time to live, and {@code jti} a new random id.
 */
final class GrantSigner {

    private static final Logger LOG = LoggerFactory.getLogger(GrantSigner.class);
    private static final String TIME_TO_LIVE = "timeToLiveInSeconds";
    private static final String FIELD = "identity.claims.";

    private final CertificateFactory certificates;
    private final Values values;

    GrantSigner(CertificateFactory certificates, Values values) {
        this.certificates = certificates;
        this.values = values;
    }

    /**
     * Signs a grant.
     *
     * @param identity  the identity
     * @param variables the names its values are filled with
     * @return the signed grant
     */
    String sign(JwtIdentity identity, Map<String, Object> variables) {
        if (certificates == null) {
            throw new IllegalStateException("No certificate bundles are loaded, so the grant of identity " + identity.id()
                    + " cannot be signed");
        }
        CertificateContext certificate = certificates.getCertificateContext(identity.bundle());
        Algorithm algorithm = Algorithm.RSA256((RSAPublicKey) certificate.keyPair().getPublic(),
                (RSAPrivateKey) certificate.keyPair().getPrivate());
        Map<String, String> claims = claims(identity, variables);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("x5c", Arrays.stream(certificate.clientCertificates()).map(GrantSigner::encoded).toList());
        JWTCreator.Builder grant = JWT.create().withHeader(header);
        grant.withIssuer(claims.get("issuer"));
        grant.withAudience(claims.get("audience"));
        claims.forEach(grant::withClaim);
        long timeToLive = Long.parseLong(claims.get(TIME_TO_LIVE));
        Instant now = Instant.now();
        grant.withIssuedAt(now);
        grant.withExpiresAt(now.plusSeconds(timeToLive));
        grant.withJWTId(UUID.randomUUID().toString());
        String signed = grant.sign(algorithm);
        LOG.info("Produce signed JwtGrant");
        return signed;
    }

    // the claims and the lines of the identity, each filled in, sorted by name
    private Map<String, String> claims(JwtIdentity identity, Map<String, Object> variables) {
        Map<String, String> claims = new TreeMap<>();
        claims.put("issuer", values.fill(identity.issuer(), variables, FIELD + "issuer"));
        claims.put(TIME_TO_LIVE, values.fill(identity.timeToLive(), variables, FIELD + TIME_TO_LIVE));
        claims.put("audience", values.fill(identity.audience(), variables, FIELD + "audience"));
        claims.put("scope", values.fill(identity.scope(), variables, FIELD + "scope"));
        identity.claims().forEach((name, value) -> claims.put(name, values.fill(value, variables, FIELD + name)));
        return claims;
    }

    private static byte[] encoded(X509Certificate certificate) {
        try {
            certificate.checkValidity();
            return certificate.getEncoded();
        } catch (CertificateEncodingException | CertificateExpiredException | CertificateNotYetValidException e) {
            throw new RuntimeException(e);
        }
    }
}
