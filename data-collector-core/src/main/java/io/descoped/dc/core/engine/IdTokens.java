package io.descoped.dc.core.engine;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.api.error.ExecutionException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The checks of the ID token an issuer gives a login of the authorization code grant (OpenID Connect Core 1.0 3.1.3.7,
 * RFC 8725): a JWS signed with an algorithm of a public key, never {@code none} or an HMAC (under FAPI 2.0 only PS256,
 * ES256 or EdDSA, and only one the issuer's metadata offers when it names some), with a key of the issuer's
 * {@code jwks_uri} that its {@code kid} names (read once again when none does: the issuer may have changed its keys),
 * and never one the token carries or points to ({@code jwk}, {@code jku},
 * {@code x5u}, {@code x5c} are not read); its {@code iss} the issuer exactly, its {@code aud} holding the client id, and
 * {@code azp} the client id when it has more than one audience or names one; {@code exp} not past and {@code iat} not
 * ahead, each within {@link Logins#CLOCK_SKEW}; its {@code nonce} the one dc sent; its {@code acr} the login's level
 * when it has one; a {@code sub}; and its {@code at_hash}, when it has one, that of the access token. A failure names
 * what failed, never a claim's value or the token.
 */
final class IdTokens {

    private static final String ES256 = "ES256";
    private static final String EDDSA = "EdDSA";

    /**
     * The algorithms of an ID token dc takes: those of a public key.
     */
    static final Set<String> ALGORITHMS = Set.of("RS256", "RS384", "RS512", "PS256", "PS384", "PS512", ES256,
            "ES384", "ES512", EDDSA);

    /**
     * The algorithms of an ID token under FAPI 2.0.
     */
    static final Set<String> FAPI_ALGORITHMS = Set.of("PS256", ES256, EDDSA);

    // the DER of an Ed25519 public key in X.509, before its 32 bytes
    private static final byte[] ED25519_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21,
            0x00};

    /**
     * What an ID token must hold.
     *
     * @param login       the id of the login, for a failure
     * @param issuer      the issuer
     * @param clientId    the client id
     * @param nonce       the nonce dc sent
     * @param level       the level the login asks for, or {@code null}
     * @param accessToken the access token of the same answer
     * @param offered     the {@code id_token_signing_alg_values_supported} of the metadata, or {@code null}
     * @param fapi        whether the login is under FAPI 2.0
     */
    record Expected(String login, String issuer, String clientId, String nonce, String level, String accessToken,
                    List<String> offered, boolean fapi) {

        /**
         * The login alone, never a value.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Expected[" + login + "]";
        }
    }

    private IdTokens() {
    }

    /**
     * Checks an ID token.
     *
     * @param expected what it must hold
     * @param idToken  the token
     * @param jwks     the issuer's keys, read when the token's algorithm is one dc takes
     * @param now      the time now
     * @throws ExecutionException when it fails a check
     */
    static void check(Expected expected, String idToken, Keys jwks, Instant now) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(idToken);
        } catch (ParseException | RuntimeException _) {
            throw failed(expected, "is not a signed JWT");
        }
        JWSHeader header = jwt.getHeader();
        header(expected, header);
        JWK key = key(expected, header, jwks.read(false));
        if (key == null) {
            key = key(expected, header, jwks.read(true));
        }
        if (key == null) {
            throw failed(expected, "names no key of its issuer's jwks_uri for its algorithm"
                    + (header.getKeyID() == null ? ", and has no kid" : ""));
        }
        if (!verified(expected, jwt, key)) {
            throw failed(expected, "has a signature that its issuer's key does not verify");
        }
        claims(expected, jwt, now);
    }

    // the header's algorithm is one dc takes and the issuer offers, its typ JWT, and it has no crit
    private static void header(Expected expected, JWSHeader header) {
        String algorithm = header.getAlgorithm().getName();
        Set<String> taken = expected.fapi() ? FAPI_ALGORITHMS : ALGORITHMS;
        if (!taken.contains(algorithm) || expected.offered() != null && !expected.offered().contains(algorithm)) {
            throw failed(expected, "is signed with an algorithm dc does not take: " + (expected.fapi()
                    ? "FAPI 2.0 takes PS256, ES256 or EdDSA" : "dc takes those of a public key, never none or an"
                    + " HMAC") + ", that the issuer's metadata offers");
        }
        if (header.getType() != null && !"JWT".equals(header.getType().getType().toUpperCase(Locale.ROOT))) {
            throw failed(expected, "has a typ that is not JWT");
        }
        if (header.getCriticalParams() != null && !header.getCriticalParams().isEmpty()) {
            throw failed(expected, "has a crit header, which dc does not understand");
        }
    }

    // the key of the issuer's that the token's kid names, of its algorithm's kind and for signing, or null for none
    private static JWK key(Expected expected, JWSHeader header, byte[] jwks) {
        JWKSet set;
        try {
            set = JWKSet.parse(new String(jwks, StandardCharsets.UTF_8));
        } catch (ParseException | RuntimeException _) {
            throw failed(expected, "cannot be checked: the issuer's jwks_uri is not a JSON Web Key Set");
        }
        String kid = header.getKeyID();
        List<JWK> matching = set.getKeys().stream()
                .filter(key -> kid == null || kid.equals(key.getKeyID()))
                .filter(key -> key.getKeyUse() == null || KeyUse.SIGNATURE.equals(key.getKeyUse()))
                .filter(key -> key.getAlgorithm() == null || key.getAlgorithm().getName().equals(
                        header.getAlgorithm().getName()))
                .filter(key -> fits(header.getAlgorithm(), key))
                .toList();
        if (matching.size() > 1) {
            throw failed(expected, "names no one key of its issuer's jwks_uri for its algorithm"
                    + (kid == null ? ", and has no kid" : ""));
        }
        return matching.isEmpty() ? null : matching.getFirst();
    }

    /**
     * The issuer's keys: the body of its {@code jwks_uri}.
     */
    @FunctionalInterface
    interface Keys {

        /**
         * Reads the keys.
         *
         * @param again {@code true} to read them from the issuer again, {@code false} to take those read before when
         *              there are any
         * @return the body of the issuer's {@code jwks_uri}
         */
        byte[] read(boolean again);
    }

    private static boolean fits(JWSAlgorithm algorithm, JWK key) {
        String name = algorithm.getName();
        return switch (key) {
            case RSAKey _ -> name.startsWith("RS") || name.startsWith("PS");
            case ECKey ec -> name.equals(ES256) && Curve.P_256.equals(ec.getCurve())
                    || name.equals("ES384") && Curve.P_384.equals(ec.getCurve())
                    || name.equals("ES512") && Curve.P_521.equals(ec.getCurve());
            case OctetKeyPair okp -> name.equals(EDDSA) && Curve.Ed25519.equals(okp.getCurve());
            default -> false;
        };
    }

    private static boolean verified(Expected expected, SignedJWT jwt, JWK key) {
        try {
            if (key instanceof OctetKeyPair okp) {
                byte[] x = okp.getX().decode();
                byte[] der = Arrays.copyOf(ED25519_PREFIX, ED25519_PREFIX.length + x.length);
                System.arraycopy(x, 0, der, ED25519_PREFIX.length, x.length);
                PublicKey publicKey = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
                Signature signature = Signature.getInstance("Ed25519");
                signature.initVerify(publicKey);
                signature.update(jwt.getSigningInput());
                return signature.verify(jwt.getSignature().decode());
            }
            JWSVerifier verifier = key instanceof RSAKey rsa ? new RSASSAVerifier(rsa) : new ECDSAVerifier((ECKey) key);
            return jwt.verify(verifier);
        } catch (JOSEException | GeneralSecurityException | RuntimeException _) {
            throw failed(expected, "cannot be verified with its issuer's key");
        }
    }

    private static void claims(Expected expected, SignedJWT jwt, Instant now) {
        JWTClaimsSet claims;
        try {
            claims = jwt.getJWTClaimsSet();
        } catch (ParseException _) {
            throw failed(expected, "has claims that are not a JSON object");
        }
        audience(expected, claims);
        times(expected, claims, now);
        if (!(claims.getClaim("nonce") instanceof String nonce) || !MessageDigest.isEqual(
                nonce.getBytes(StandardCharsets.UTF_8), expected.nonce().getBytes(StandardCharsets.UTF_8))) {
            throw failed(expected, "is not the answer of dc's request (nonce)");
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw failed(expected, "names no person (sub)");
        }
        if (expected.level() != null && !expected.level().equals(claims.getClaim("acr"))) {
            throw failed(expected, "is not of the level the login asks for (acr)");
        }
        Object atHash = claims.getClaim("at_hash");
        if (atHash != null && !(atHash instanceof String given && MessageDigest.isEqual(
                given.getBytes(StandardCharsets.US_ASCII), atHash(jwt.getHeader().getAlgorithm().getName(),
                        expected.accessToken()).getBytes(StandardCharsets.US_ASCII)))) {
            throw failed(expected, "is not of the access token of the same answer (at_hash)");
        }
    }

    // the token is of the issuer, and for the client (alone, when it has more than one audience or names one)
    private static void audience(Expected expected, JWTClaimsSet claims) {
        if (!expected.issuer().equals(claims.getIssuer())) {
            throw failed(expected, "is of another issuer (iss)");
        }
        List<String> audience = claims.getAudience();
        if (audience == null || !audience.contains(expected.clientId())) {
            throw failed(expected, "is not for the client (aud)");
        }
        Object azp = claims.getClaim("azp");
        if ((audience.size() > 1 || azp != null) && !expected.clientId().equals(azp)) {
            throw failed(expected, "is not for the client alone (azp)");
        }
    }

    // the token has not expired, and is not issued ahead, each within the skew of the clocks
    private static void times(Expected expected, JWTClaimsSet claims, Instant now) {
        Duration skew = Logins.CLOCK_SKEW;
        Date expires = claims.getExpirationTime();
        if (expires == null || !now.isBefore(expires.toInstant().plus(skew))) {
            throw failed(expected, (expires == null ? "has no exp" : "has expired") + " (exp)");
        }
        Date issued = claims.getIssueTime();
        if (issued == null || issued.toInstant().isAfter(now.plus(skew))) {
            throw failed(expected, (issued == null ? "has no iat" : "is issued ahead of dc's clock") + " (iat)");
        }
    }

    // the left half of the hash of the access token, by the hash of the token's algorithm, base64url
    static String atHash(String algorithm, String accessToken) {
        String hash;
        if (algorithm.equals(EDDSA) || algorithm.endsWith("512")) {
            hash = "SHA-512";
        } else {
            hash = algorithm.endsWith("384") ? "SHA-384" : "SHA-256";
        }
        try {
            byte[] digest = MessageDigest.getInstance(hash).digest(accessToken.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, digest.length / 2));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ExecutionException failed(Expected expected, String what) {
        return new ExecutionException("The ID token of the login '" + expected.login() + "' " + what);
    }
}
