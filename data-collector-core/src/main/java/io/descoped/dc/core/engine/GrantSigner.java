package io.descoped.dc.core.engine;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import io.descoped.dc.api.model.OAuthLogin;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.value.Values;

import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Signs the grant of the JWT bearer kind of an {@code oauth} login (RFC 7523) with the key of its client certificate
 * bundle, RS256: the header holds {@code alg} and {@code x5c}, the bundle's certificates, each checked for validity.
 * The grant holds the claims Digdir lists for Maskinporten and no other: {@code aud} the issuer, {@code iss} the client
 * id, {@code iat} now, {@code exp} {@link #LIFETIME} after it, {@code jti} a new random id, {@code scope} when the login
 * has one, {@code resource} when it has some (one a string, more an array), and each {@code claim} line, as text.
 * Every value is filled in over the names a login sees, as every value is ({@link Values#fill}).
 */
final class GrantSigner {

    /**
     * How long a grant holds: within Digdir's 120 seconds, and long enough for a clock that is a little off.
     */
    static final Duration LIFETIME = Duration.ofSeconds(60);

    private static final String FIELD = "logins.";

    private final CertificateFactory certificates;
    private final Values values;

    GrantSigner(CertificateFactory certificates, Values values) {
        this.certificates = certificates;
        this.values = values;
    }

    /**
     * Signs a grant.
     *
     * @param login     the login
     * @param issuer    its issuer, filled in, which is the audience of the grant
     * @param variables the names its values are filled with
     * @return the signed grant
     */
    String sign(OAuthLogin login, String issuer, Map<String, Object> variables) {
        if (certificates == null) {
            throw new IllegalStateException("No certificate bundles are loaded, so the grant of the login '"
                    + login.id() + "' cannot be signed");
        }
        CertificateContext certificate = certificates.getCertificateContext(login.clientCertificate());
        Algorithm algorithm = Algorithm.RSA256((RSAPublicKey) certificate.keyPair().getPublic(),
                (RSAPrivateKey) certificate.keyPair().getPrivate());
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("x5c", Arrays.stream(certificate.clientCertificates()).map(GrantSigner::encoded).toList());
        String at = FIELD + login.id() + ".";
        Instant now = Instant.now();
        JWTCreator.Builder grant = JWT.create().withHeader(header)
                .withAudience(issuer)
                .withIssuer(values.fill(login.clientId(), variables, at + "clientId"))
                .withIssuedAt(now)
                .withExpiresAt(now.plus(LIFETIME))
                .withJWTId(UUID.randomUUID().toString());
        if (login.scope() != null) {
            grant.withClaim("scope", values.fill(login.scope(), variables, at + "scope"));
        }
        List<Value> resources = login.resources();
        if (resources.size() == 1) {
            grant.withClaim("resource", values.fill(resources.getFirst(), variables, at + "resources[0]"));
        } else if (resources.size() > 1) {
            String[] filled = new String[resources.size()];
            for (int i = 0; i < filled.length; i++) {
                filled[i] = values.fill(resources.get(i), variables, at + "resources[" + i + "]");
            }
            grant.withArrayClaim("resource", filled);
        }
        login.claims().forEach((name, value) -> grant.withClaim(name, values.fill(value, variables,
                at + "claims[" + name + "]")));
        return grant.sign(algorithm);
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
