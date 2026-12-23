package io.descoped.dc.core.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.credential.SigningKeys;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Signs what an {@code oauth} login signs, with nimbus-jose-jwt and the key its client line names
 * ({@link SigningKey}): the grant of the JWT bearer kind (RFC 7523 2.1) and the client assertion of
 * {@code private_key_jwt} (RFC 7523 2.2, as RFC 7523bis has it). Both hold {@code iat} now, {@code exp}
 * {@link #LIFETIME} after it and {@code jti} a new random UUID, so none is ever sent twice; their header holds
 * {@code alg}, {@code typ}, and for a {@code client certificate} the key's certificates ({@code x5c}, each checked for
 * validity) and the SHA-256 thumbprint of the first ({@code x5t#S256}, RFC 7515 4.1.8), or for a {@code client key} its
 * key id ({@code kid}). Their {@code aud} is the login's {@link Audience}: the issuer, or with
 * {@code audience token endpoint} the token endpoint of the issuer's metadata ({@link #audience}).
 * <ul>
 *     <li>The grant ({@code typ} {@code JWT}) holds the claims Digdir lists for Maskinporten and no other: {@code aud},
 *     {@code iss} the client id, {@code scope} when the login has one, {@code resource} when it has some (one a
 *     string, more an array), and each {@code claim} line, as text.</li>
 *     <li>The client assertion holds {@code iss} and {@code sub} the client id and {@code aud}, as a string; its
 *     {@code typ} is {@code client-authentication+jwt} with the issuer as audience (RFC 7523bis), and {@code JWT} with
 *     the token endpoint (RFC 7523 as first published).</li>
 * </ul>
 * The algorithm is the key's ({@link #algorithm}): the first of those it signs with that the issuer's metadata takes,
 * never {@code none} and never an HMAC. Every value is filled in over the names a login sees, as every value is
 * ({@link Values#fill}), and the secrets it reads are told, so that the token request is checked against the
 * origins they are bound to.
 */
public final class GrantSigner {

    /**
     * How long a grant or an assertion holds: within Digdir's 120 seconds, and long enough for a clock that is a little
     * off.
     */
    static final Duration LIFETIME = Duration.ofSeconds(60);

    /**
     * The algorithms FAPI 2.0 allows (its section 5.4.1), which a login under {@code profile fapi 2} signs with.
     */
    static final List<String> FAPI_ALGORITHMS = List.of("PS256", "ES256", "EdDSA");

    /**
     * The fewest bits of an RSA key FAPI 2.0 allows.
     */
    static final int FAPI_RSA_BITS = 2048;

    /**
     * The fewest bits of an elliptic curve key FAPI 2.0 allows.
     */
    static final int FAPI_EC_BITS = 224;

    private static final String FIELD = "logins.";
    private static final JOSEObjectType CLIENT_AUTHENTICATION = new JOSEObjectType("client-authentication+jwt");

    private final CertificateFactory certificates;
    private final CredentialStore credentials;
    private final Values values;

    public GrantSigner(CertificateFactory certificates, CredentialStore credentials, Values values) {
        this.certificates = certificates;
        this.credentials = credentials;
        this.values = values;
    }

    /**
     * The key a client line names: the key of a certificate bundle, or a private key in the secrets provider.
     *
     * @param id    the id of the login, for a failure
     * @param proof the client line
     * @return the key
     * @throws RunFailedException when the bundle is not loaded, or the key cannot be read or is not one dc signs with
     */
    SigningKey key(String id, ClientProof proof) {
        try {
            return switch (proof.kind()) {
                case CERTIFICATE -> {
                    if (certificates == null || !certificates.getBundleNames().contains(proof.name())) {
                        throw new RunFailedException("The certificate bundle '" + proof.name() + "' of the login '"
                                + id + "' is not loaded");
                    }
                    yield SigningKeys.of(proof.name(), certificates.getCertificateContext(proof.name()));
                }
                case KEY -> SigningKeys.of(proof.name(), credentials);
                case SECRET, TLS -> throw new IllegalStateException("The client of the login '" + id + "' signs"
                        + " nothing");
            };
        } catch (IllegalStateException | EvaluationException e) {
            throw new RunFailedException("The key of the login '" + id + "' cannot sign: " + e.getMessage());
        }
    }

    /**
     * The algorithm a key signs with for an issuer: the first of the key's ({@link SigningKey#ALGORITHMS} order) that
     * the issuer's metadata takes; without that list in the metadata, {@link SigningKey#algorithm()}. Under
     * {@code profile fapi 2} only {@link #FAPI_ALGORITHMS}, and only those the metadata lists.
     *
     * @param id      the id of the login, for a failure
     * @param key     the key
     * @param offered the algorithms the issuer's metadata takes, or {@code null} when it does not say
     * @param fapi    whether the login is under {@code profile fapi 2}
     * @return the algorithm
     * @throws RunFailedException when the issuer takes none of the key's, or, under {@code fapi 2}, none FAPI 2.0
     *                            allows
     */
    static String algorithm(String id, SigningKey key, List<String> offered, boolean fapi) {
        if (fapi) {
            for (String algorithm : key.algorithms()) {
                if (FAPI_ALGORITHMS.contains(algorithm) && offered != null && offered.contains(algorithm)) {
                    return algorithm;
                }
            }
            throw new RunFailedException("The login '" + id + "' cannot sign with an algorithm FAPI 2.0 allows ("
                    + String.join(", ", FAPI_ALGORITHMS) + "): its key signs with " + String.join(", ",
                    key.algorithms()) + ", and the issuer's metadata accepts "
                    + (offered == null ? "none it names" : String.join(", ", offered)));
        }
        if (offered == null) {
            return key.algorithm();
        }
        for (String algorithm : key.algorithms()) {
            if (offered.contains(algorithm)) {
                return algorithm;
            }
        }
        throw new RunFailedException("The issuer of the login '" + id + "' accepts no algorithm its key signs with: the"
                + " key signs with " + String.join(", ", key.algorithms()));
    }

    /**
     * Checks the strength of the key a login under {@code profile fapi 2} proves its client with, as FAPI 2.0 has it
     * (its section 5.4.1): an RSA key of at least {@value #FAPI_RSA_BITS} bits, an elliptic curve key of at least
     * {@value #FAPI_EC_BITS} bits, or Ed25519. The key of a {@code client key} or a {@code client certificate} signs,
     * and that of a {@code client tls} goes in the TLS handshake; a client secret has none.
     *
     * @param id    the id of the login, for a failure
     * @param proof the client line
     * @param key   the key that signs, or {@code null} for a {@code client tls}
     * @throws RunFailedException when the key is weaker, or the bundle of a {@code client tls} is not loaded
     */
    void requireFapiStrength(String id, ClientProof proof, SigningKey key) {
        PublicKey publicKey;
        if (key != null) {
            publicKey = key.publicKey();
        } else if (proof.kind() == ClientProof.Kind.TLS) {
            if (certificates == null || !certificates.getBundleNames().contains(proof.name())) {
                throw new RunFailedException("The certificate bundle '" + proof.name() + "' of the login '" + id
                        + "' is not loaded");
            }
            publicKey = certificates.getCertificateContext(proof.name()).keyPair().getPublic();
        } else {
            return;
        }
        boolean strong = switch (publicKey) {
            case RSAPublicKey rsa -> rsa.getModulus().bitLength() >= FAPI_RSA_BITS;
            case ECPublicKey ec -> ec.getParams().getCurve().getField().getFieldSize() >= FAPI_EC_BITS;
            case EdECPublicKey _ -> true;
            default -> false;
        };
        if (!strong) {
            throw new RunFailedException("The key of the login '" + id + "' is weaker than FAPI 2.0 allows: an RSA key"
                    + " of at least " + FAPI_RSA_BITS + " bits, an elliptic curve key of at least " + FAPI_EC_BITS
                    + " bits, or Ed25519");
        }
    }

    /**
     * The audience of what a login signs: its issuer, or with {@code audience token endpoint} the token endpoint of
     * the issuer's metadata.
     *
     * @param login         the login
     * @param issuer        its issuer, filled in
     * @param tokenEndpoint the {@code token_endpoint} of the issuer's metadata
     * @return the audience
     */
    static String audience(OAuthLogin login, String issuer, String tokenEndpoint) {
        return switch (login.audience()) {
            case ISSUER -> issuer;
            case TOKEN_ENDPOINT -> tokenEndpoint;
        };
    }

    /**
     * Signs a JWT bearer grant.
     *
     * @param login     the login
     * @param audience  the audience of the grant ({@link #audience})
     * @param variables the names its values are filled with
     * @param key       the client's key
     * @param algorithm the algorithm ({@link #algorithm})
     * @param read      told the name of each secret a value of the grant reads
     * @return the signed grant
     */
    String grant(OAuthLogin login, String audience, Map<String, Object> variables, SigningKey key, String algorithm,
                 Consumer<String> read) {
        String at = FIELD + login.id() + ".";
        JWTClaimsSet.Builder claims = times(new JWTClaimsSet.Builder()
                .audience(audience)
                .issuer(values.fill(login.clientId(), variables, at + "clientId", read)));
        if (login.scope() != null) {
            claims.claim("scope", values.fill(login.scope(), variables, at + "scope", read));
        }
        List<Value> resources = login.resources();
        if (resources.size() == 1) {
            claims.claim("resource", values.fill(resources.getFirst(), variables, at + "resources[0]", read));
        } else if (resources.size() > 1) {
            String[] filled = new String[resources.size()];
            for (int i = 0; i < filled.length; i++) {
                filled[i] = values.fill(resources.get(i), variables, at + "resources[" + i + "]", read);
            }
            claims.claim("resource", List.of(filled));
        }
        login.claims().forEach((name, value) -> claims.claim(name, values.fill(value, variables,
                at + "claims[" + name + "]", read)));
        return sign(login.id(), key, algorithm, JOSEObjectType.JWT, claims.build());
    }

    /**
     * Signs a client assertion of {@code private_key_jwt}.
     *
     * @param id        the id of the login, for a failure
     * @param clientId  the client id, filled in
     * @param kind      which audience the login has, which gives the type
     * @param audience  the audience ({@link #audience})
     * @param key       the client's key
     * @param algorithm the algorithm ({@link #algorithm})
     * @return the signed assertion
     */
    String assertion(String id, String clientId, Audience kind, String audience, SigningKey key, String algorithm) {
        JWTClaimsSet claims = times(new JWTClaimsSet.Builder().issuer(clientId).subject(clientId).audience(audience))
                .build();
        return sign(id, key, algorithm, kind == Audience.ISSUER ? CLIENT_AUTHENTICATION : JOSEObjectType.JWT, claims);
    }

    // iat now, exp the lifetime after, and a new jti
    private static JWTClaimsSet.Builder times(JWTClaimsSet.Builder claims) {
        Instant now = Instant.now();
        return claims.issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(LIFETIME)))
                .jwtID(UUID.randomUUID().toString());
    }

    private static String sign(String id, SigningKey key, String algorithm, JOSEObjectType type,
                               JWTClaimsSet claims) {
        JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.parse(algorithm)).type(type);
        if (key.certificates().isEmpty()) {
            header.keyID(key.keyId());
        } else {
            header.x509CertChain(key.certificates().stream().map(GrantSigner::encoded).toList())
                    .x509CertSHA256Thumbprint(thumbprint(key.certificates().getFirst()));
        }
        SignedJWT jwt = new SignedJWT(header.build(), claims);
        try {
            jwt.sign(new KeySigner(key));
        } catch (EvaluationException | IllegalStateException e) {
            throw new RunFailedException("The login '" + id + "' could not sign with its key: " + e.getMessage());
        } catch (JOSEException e) {
            // nimbus-jose-jwt wraps what the key threw. The key is read again for each signature and may fail then:
            // its message names the key, never a value; anything else is named by its class
            Throwable cause = e.getCause();
            throw new RunFailedException("The login '" + id + "' could not sign with its key: "
                    + (cause instanceof EvaluationException || cause instanceof IllegalStateException
                    ? cause.getMessage() : e.getClass().getSimpleName()));
        }
        return jwt.serialize();
    }

    // the SHA-256 thumbprint of a certificate's DER, base64url: the header's x5t#S256
    private static Base64URL thumbprint(X509Certificate certificate) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (CertificateEncodingException | NoSuchAlgorithmException e) {
            throw new RunFailedException("A client certificate cannot be attached to the signature: "
                    + e.getClass().getSimpleName());
        }
    }

    private static Base64 encoded(X509Certificate certificate) {
        try {
            certificate.checkValidity();
            return Base64.encode(certificate.getEncoded());
        } catch (CertificateEncodingException | CertificateExpiredException | CertificateNotYetValidException e) {
            throw new RunFailedException("A client certificate cannot be attached to the signature: "
                    + e.getClass().getSimpleName());
        }
    }

    // nimbus-jose-jwt's signer over a SigningKey, which never gives its private key
    private record KeySigner(SigningKey key) implements JWSSigner {

        @Override
        public Base64URL sign(JWSHeader header, byte[] signingInput) {
            return Base64URL.encode(key.sign(header.getAlgorithm().getName(), signingInput));
        }

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            Set<JWSAlgorithm> algorithms = new LinkedHashSet<>();
            key.algorithms().forEach(algorithm -> algorithms.add(JWSAlgorithm.parse(algorithm)));
            return algorithms;
        }

        @Override
        public JCAContext getJCAContext() {
            return new JCAContext();
        }
    }
}
