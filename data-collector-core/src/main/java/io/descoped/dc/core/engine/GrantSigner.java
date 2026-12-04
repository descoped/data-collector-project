package io.descoped.dc.core.engine;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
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
 * Signs the JWT grant of an identity with the key of its certificate bundle, RS256, as today's engine signs it (what
 * a closed source receives is kept exactly): the header holds {@code alg} and {@code x5c} (each certificate checked
 * for validity); {@code iss} is the issuer filled in; {@code aud} is the audience as written; then every claim and
 * every field of the identity under its own name, as written, by name; then {@code iat} now, {@code exp} that plus
 * the time to live filled in, and {@code jti} a new random id.
 */
final class GrantSigner {

    private static final Logger LOG = LoggerFactory.getLogger(GrantSigner.class);
    private static final String TIME_TO_LIVE = "timeToLiveInSeconds";

    private final CertificateFactory certificates;
    private final Expressions expressions;

    GrantSigner(CertificateFactory certificates, Expressions expressions) {
        this.certificates = certificates;
        this.expressions = expressions;
    }

    /**
     * Signs a grant.
     *
     * @param identity  the identity
     * @param variables the variables its issuer and time to live are filled with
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
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("x5c", Arrays.stream(certificate.clientCertificates()).map(GrantSigner::encoded).toList());
        JWTCreator.Builder grant = JWT.create().withHeader(header);
        grant.withIssuer(expressions.fill(identity.issuer(), variables, "identity.claims.issuer"));
        grant.withAudience(Expressions.text(identity.audience()));
        claims(identity).forEach(grant::withClaim);
        long timeToLive = Long.parseLong(expressions.fill(identity.timeToLive(), variables,
                "identity.claims." + TIME_TO_LIVE));
        Instant now = Instant.now();
        grant.withIssuedAt(now);
        grant.withExpiresAt(now.plusSeconds(timeToLive));
        grant.withJWTId(UUID.randomUUID().toString());
        String signed = grant.sign(algorithm);
        LOG.info("Produce signed JwtGrant");
        return signed;
    }

    // the claims and the fields of the identity, each as written, sorted by name
    private static Map<String, String> claims(JwtIdentity identity) {
        Map<String, String> claims = new TreeMap<>();
        identity.claims().forEach((name, value) -> claims.put(name, Expressions.text(value)));
        claims.put("issuer", Expressions.text(identity.issuer()));
        claims.put("audience", Expressions.text(identity.audience()));
        claims.put("scope", Expressions.text(identity.scope()));
        claims.put(TIME_TO_LIVE, Expressions.text(identity.timeToLive()));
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
