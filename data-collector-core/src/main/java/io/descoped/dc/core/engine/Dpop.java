package io.descoped.dc.core.engine;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.plan.Origin;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.ECPrivateKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The DPoP of an {@code oauth} login with {@code bind dpop} (RFC 9449): a key dc makes in memory for the run, ES256 on
 * P-256, never exported, written or logged, and a new proof for every request and every attempt. A proof is a JWT of
 * {@code typ} {@code dpop+jwt}, signed with the key, its header holding the public key ({@code jwk}), its claims a new
 * random {@code jti}, {@code iat} now, {@code htm} the method, {@code htu} the URL without its query and fragment,
 * {@code ath} the SHA-256 of the access token (base64url) for a request to a resource, and {@code nonce} the last nonce
 * the origin of the URL gave ({@code DPoP-Nonce}), when it gave one. No proof is ever cached or sent twice.
 */
final class Dpop {

    /**
     * The header of a proof.
     */
    static final String HEADER = "DPoP";

    /**
     * The header a server gives a nonce in.
     */
    static final String NONCE_HEADER = "DPoP-Nonce";

    /**
     * The one algorithm dc signs a proof with.
     */
    static final String ALGORITHM = "ES256";

    private static final JOSEObjectType TYPE = new JOSEObjectType("dpop+jwt");
    // a nonce, as RFC 9449 8.1 has it (NQCHAR), of a sensible length
    private static final Pattern NONCE = Pattern.compile("[\\x21\\x23-\\x5B\\x5D-\\x7E]{1,1024}");

    private final ECPrivateKey privateKey;
    private final ECKey publicKey;
    // the last nonce of each origin
    private final Map<String, String> nonces = new ConcurrentHashMap<>();

    private Dpop(ECPrivateKey privateKey, ECKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    /**
     * A new key for a run.
     *
     * @return the DPoP of a login
     */
    static Dpop make() {
        try {
            ECKey key = new ECKeyGenerator(Curve.P_256).generate();
            return new Dpop(key.toECPrivateKey(), key.toPublicJWK());
        } catch (JOSEException e) {
            throw new ExecutionException("A DPoP key cannot be made: " + e.getClass().getSimpleName());
        }
    }

    /**
     * A new proof for a request.
     *
     * @param method      the method
     * @param url         the URL the request goes to
     * @param accessToken the access token the request carries, or {@code null} for a request to the token endpoint
     * @return the proof
     */
    String proof(String method, String url, String accessToken) {
        return boundProof(method, url, accessToken == null ? null : ath(accessToken));
    }

    /**
     * A new proof for a request, bound to an access token by its hash, which is all a proof holds of it.
     *
     * @param method the method
     * @param url    the URL the request goes to
     * @param ath    the hash of the access token the request carries ({@link #ath}), or {@code null} for a request to
     *               the token endpoint
     * @return the proof
     */
    String boundProof(String method, String url, String ath) {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(Instant.now()))
                .claim("htm", method)
                .claim("htu", htu(url));
        if (ath != null) {
            claims.claim("ath", ath);
        }
        Origin origin = Origin.of(url);
        String nonce = origin == null ? null : nonces.get(origin.toString());
        if (nonce != null) {
            claims.claim("nonce", nonce);
        }
        SignedJWT proof = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(TYPE).jwk(publicKey).build(),
                claims.build());
        try {
            proof.sign(new ECDSASigner(privateKey));
        } catch (JOSEException e) {
            throw new ExecutionException("A DPoP proof cannot be signed: " + e.getClass().getSimpleName());
        }
        return proof.serialize();
    }

    /**
     * Keeps the nonce a server gave for the origin of a URL, which the next proof to that origin carries; a nonce that
     * is not one is not kept.
     *
     * @param url   the URL of the request the answer is to
     * @param nonce the value of {@value #NONCE_HEADER}
     * @return whether it was kept
     */
    boolean nonce(String url, String nonce) {
        Origin origin = Origin.of(url);
        if (origin == null || nonce == null || !NONCE.matcher(nonce).matches()) {
            return false;
        }
        nonces.put(origin.toString(), nonce);
        return true;
    }

    /**
     * The URL of a request as a proof names it ({@code htu}): its scheme and host in lower case, its port when it is
     * not the scheme's, and its path, {@code /} when it has none; no query and no fragment.
     *
     * @param url the URL
     * @return the URL as {@code htu}
     */
    static String htu(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean standard = port == -1 || ("https".equals(scheme) && port == 443) || ("http".equals(scheme)
                && port == 80);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (standard ? "" : ":" + port) + path;
    }

    /**
     * The hash of an access token a proof binds it with ({@code ath}): its SHA-256, base64url without padding.
     *
     * @param accessToken the token
     * @return the hash
     */
    static String ath(String accessToken) {
        byte[] token = accessToken.getBytes(StandardCharsets.US_ASCII);
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(token)).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            Arrays.fill(token, (byte) 0);
        }
    }

    /**
     * The algorithm alone, never the key.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "Dpop[" + ALGORITHM + "]";
    }
}
