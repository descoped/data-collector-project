package io.descoped.dc.testkit.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.factories.DefaultJWSVerifierFactory;
import com.nimbusds.jose.jwk.AsymmetricJWK;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.testkit.http.LoopbackServer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * An OAuth 2.0 authorization server for a test, a simulated source of its origin, which a case serves on a host of its
 * own ({@code SpecificationCase.serve}); each test makes its own. It copies the standards a client of a machine API
 * meets, each check on by default and each option a test turns on:
 * <ul>
 *     <li>its metadata, by RFC 8414 at {@code /.well-known/oauth-authorization-server} and the issuer's path, by
 *     OpenID Connect Discovery at the issuer and {@code /.well-known/openid-configuration}, or both
 *     ({@link Discovery}), and its JWKS, each changeable by the test ({@link #metadata(UnaryOperator)},
 *     {@link #jwks(UnaryOperator)});</li>
 *     <li>a token endpoint for the client credentials grant (RFC 6749 4.4) and the JWT bearer grant (RFC 7523 2.1),
 *     which gives a Bearer token for an hour;</li>
 *     <li>client authentication it checks: a client secret by HTTP Basic (RFC 6749 2.3.1; in the form only when a test
 *     says so, {@link #secretInForm(boolean)}), {@code private_key_jwt} (RFC 7523 2.2: the algorithm in an
 *     allow-list, never {@code none} or an HMAC ({@link #algorithms(Set)}), the key by {@code kid}, by the
 *     {@code x5c} certificate or its {@code x5t#S256} ({@link #requireThumbprint(boolean)}), {@code iss} and
 *     {@code sub} the client, {@code aud} the issuer exactly or the token endpoint ({@link #audience(Audience)}), the
 *     lifetime ({@link #maxLifetime(Duration)}), a {@code jti} never seen before, the {@code typ} a test asks for
 *     ({@link #requireType(String)}), and the {@code client_id} beside it ({@link #requireClientId(boolean)})), and
 *     {@code tls_client_auth} (RFC 8705) on a TLS endpoint of its own ({@link #startTls()}), which trusts the
 *     certificates of its registered clients only and which the metadata names as its
 *     {@code mtls_endpoint_aliases};</li>
 *     <li>the refresh token grant (RFC 6749 6), the client authenticating as for client credentials, never none, with
 *     rotation and reuse detection (RFC 9700 4.14): a refresh token is good once, the answer gives a new one, and a
 *     refresh token used again revokes the grant, its refresh tokens and its access tokens
 *     ({@link #refreshToken(String, String)}, {@link #revoked(String)});</li>
 *     <li>DPoP (RFC 9449) at the token endpoint: a proof it checks ({@code typ}, the algorithm, the public key and the
 *     signature, {@code htm}, {@code htu}, {@code iat}, a {@code jti} never seen before), required when a test asks
 *     ({@link #requireDpop(boolean)}), with its nonce on demand ({@link #requireNonce(boolean)}: {@code 400
 *     use_dpop_nonce} and a new {@code DPoP-Nonce}); a token bound to the proof's key is of type {@code DPoP}, unless a
 *     test says otherwise ({@link #tokenType(String)}); a resource checks a proof with
 *     {@link #proofRefusal(String, String, String, String)};</li>
 *     <li>certificate-bound tokens (RFC 8705, {@link #bindTls(boolean)}): a token issued at the TLS endpoint is bound
 *     to the client's certificate ({@code x5t#S256}), and a resource on the TLS endpoint ({@link #resourceOrigin()},
 *     {@code GET /resource...}) answers only a request that carries it over TLS with that certificate;</li>
 *     <li>the authorization code grant (RFC 6749 4.1) with a pushed authorization request (RFC 9126, the client
 *     authenticating as for client credentials, a DPoP proof binding the code to its key) and PKCE ({@code S256},
 *     RFC 7636): {@link #authorize(URI)} is the person's approval at the authorization endpoint, which takes the
 *     {@code request_uri} once and gives the redirect with a code, the state and {@code iss} (RFC 9207); the code is
 *     good once, for the client, the redirect URI and the verifier of the pushed request; the answer has an ID token
 *     signed with the issuer's key when the scope has {@code openid} ({@link #idToken(UnaryOperator)} and
 *     {@link #idTokenAlgorithm(String)} spoil it), and a refresh token unless a test says not
 *     ({@link #refreshWithCode(boolean)}); {@link #redirect(UnaryOperator)} spoils the redirect;</li>
 *     <li>answers a test scripts ({@link #script(Function)}), headers of every answer
 *     ({@link #answerHeaders(Map)}), a record of every request it got ({@link #requests()}), of every token it gave
 *     ({@link #tokens()}) and of every refusal ({@link #refusals()}).</li>
 * </ul>
 * A clock skew of 10 seconds is allowed. A refusal is answered with RFC 6749's errors: {@code 401} for
 * {@code invalid_client}, else {@code 400}.
 * <pre>{@code
 * OAuthIssuer issuer = new OAuthIssuer("https://login.example.test", "/tenant")
 *         .client("dc-collector", "the secret").clientKey("dc-signer", key.publicKey());
 * engineCase.serve(issuer).bindIssuers("client-secret", issuer.issuer());
 * }</pre>
 * A simulator of a particular issuer builds on it: its place (the constructor's), the fields of its metadata
 * ({@link #metadata()}), the form of its errors ({@link #refusal(int, String, String)}), what more it checks of a
 * request ({@link #check(String, Map)}) and its token's answer ({@link #token(String, String)}).
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public class OAuthIssuer implements SimulatedSource, AutoCloseable {

    /**
     * The issuer of an issuer made without a place ({@link #OAuthIssuer()}).
     */
    public static final String ISSUER = "https://issuer.test";

    /**
     * The grant type of the client credentials grant.
     */
    public static final String CLIENT_CREDENTIALS = "client_credentials";

    /**
     * The grant type of the JWT bearer grant (RFC 7523 2.1).
     */
    public static final String JWT_BEARER = "urn:ietf:params:oauth:grant-type:jwt-bearer";

    /**
     * The grant type of the refresh token grant.
     */
    public static final String REFRESH_TOKEN = "refresh_token";

    /**
     * The grant type of the authorization code grant.
     */
    public static final String AUTHORIZATION_CODE = "authorization_code";

    /**
     * The client assertion type of {@code private_key_jwt} (RFC 7523 2.2).
     */
    public static final String ASSERTION_TYPE = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";

    /**
     * The algorithms of an assertion the issuer takes by default.
     */
    public static final Set<String> ALGORITHMS = Set.of("RS256", "RS384", "RS512", "PS256", "ES256", "EdDSA");

    /**
     * The algorithms FAPI 2.0 allows.
     */
    public static final Set<String> FAPI_ALGORITHMS = Set.of("PS256", "ES256", "EdDSA");

    /**
     * How long an assertion holds at most by default, from {@code iat} to {@code exp}.
     */
    public static final Duration MAX_LIFETIME = Duration.ofSeconds(120);

    /**
     * How the issuer's metadata is found.
     */
    public enum Discovery {

        /**
         * RFC 8414 alone: {@code /.well-known/oauth-authorization-server} between the host and the issuer's path;
         * OpenID Connect's path is a {@code 404}.
         */
        RFC_8414,

        /**
         * OpenID Connect alone: {@code /.well-known/openid-configuration} after the issuer; RFC 8414's path is a
         * {@code 404}.
         */
        OPENID,

        /**
         * Both, the same metadata at each.
         */
        BOTH
    }

    /**
     * The audience the issuer takes in an assertion, a client's or a grant.
     */
    public enum Audience {

        /**
         * The issuer identifier, as RFC 7523bis has it; the default.
         */
        ISSUER,

        /**
         * The token endpoint, as RFC 7523 section 3 has it (a text's {@code audience token endpoint}).
         */
        TOKEN_ENDPOINT
    }

    /**
     * A client the issuer knows: its id and what it proves itself with.
     *
     * @param id          the client id
     * @param secret      its client secret, or {@code null}
     * @param keys        its public keys by key id, for assertions with a {@code kid}; the key of the empty id is taken
     *                    for an assertion that names no key it has
     * @param certificate its certificate, for assertions with an {@code x5c} or an {@code x5t#S256}, and for
     *                    {@code tls_client_auth}, or {@code null}
     */
    public record Client(String id, String secret, Map<String, PublicKey> keys, X509Certificate certificate) {

        /**
         * Creates the client; the keys are copied.
         *
         * @param id          the client id
         * @param secret      the client secret, or {@code null}
         * @param keys        the public keys by key id
         * @param certificate the certificate, or {@code null}
         * @throws NullPointerException if the id or the keys are {@code null}
         */
        public Client {
            Objects.requireNonNull(id, "id");
            keys = Map.copyOf(keys);
        }

        /**
         * A client with a client secret.
         *
         * @param id     the client id
         * @param secret the secret
         * @return the client
         */
        public static Client withSecret(String id, String secret) {
            return new Client(id, Objects.requireNonNull(secret, "secret"), Map.of(), null);
        }

        /**
         * A client with a key, named by its key id.
         *
         * @param id        the client id
         * @param kid       the key id
         * @param publicKey the public key
         * @return the client
         */
        public static Client withKey(String id, String kid, PublicKey publicKey) {
            return new Client(id, null, Map.of(kid, publicKey), null);
        }

        /**
         * A client with a certificate.
         *
         * @param id          the client id
         * @param certificate the certificate
         * @return the client
         */
        public static Client withCertificate(String id, X509Certificate certificate) {
            return new Client(id, null, Map.of(), Objects.requireNonNull(certificate, "certificate"));
        }

        /**
         * The id and how it proves itself, never the secret.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Client[id=" + id + ", secret=" + (secret != null) + ", keys=" + keys.keySet() + ", certificate="
                    + (certificate != null) + "]";
        }
    }

    /**
     * A request the issuer got.
     *
     * @param method      the method
     * @param path        the path at the issuer's origin, without the query, such as {@code /token}
     * @param headers     the headers, each name as sent with its values in order
     * @param body        the body as text, empty when there is none
     * @param form        the body read as a form, the first value of each name
     * @param tls         whether it came to the TLS endpoint
     * @param peerSubject the subject of the client's certificate on the TLS endpoint, or {@code null}
     */
    public record Received(String method, String path, Map<String, List<String>> headers, String body,
                           Map<String, String> form, boolean tls, String peerSubject) {

        /**
         * The request as its method and path, such as {@code POST /token}.
         *
         * @return the line
         */
        public String line() {
            return method + " " + path;
        }

        /**
         * The first value of a header, its name in any case.
         *
         * @param name the name
         * @return the value, or {@code null}
         */
        public String header(String name) {
            return headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                    .map(header -> header.getValue().isEmpty() ? null : header.getValue().getFirst())
                    .findFirst().orElse(null);
        }

        /**
         * A value of the form.
         *
         * @param name the name
         * @return the value, or {@code null}
         */
        public String form(String name) {
            return form.get(name);
        }
    }

    /**
     * A token the issuer gave.
     *
     * @param token    the access token
     * @param clientId the client it was given to
     * @param scope    the scope asked for, or {@code null}
     * @param jkt      the thumbprint of the DPoP key it is bound to, or {@code null}
     * @param x5t      the thumbprint of the certificate it is bound to ({@code x5t#S256}), or {@code null}
     * @param family   the grant of refresh tokens it was given by, or {@code null}
     */
    public record Issued(String token, String clientId, String scope, String jkt, String x5t, String family) {
    }

    private static final long SKEW_SECONDS = 10;
    private static final int LIFETIME_SECONDS = 3600;
    private static final long PROOF_WINDOW_SECONDS = 60;
    private static final String METADATA_8414 = "/.well-known/oauth-authorization-server";
    private static final String METADATA_OPENID = "/.well-known/openid-configuration";
    private static final String INVALID_CLIENT = "invalid_client";
    private static final String INVALID_REQUEST = "invalid_request";
    private static final String INVALID_GRANT = "invalid_grant";
    private static final String BASIC = "Basic ";
    private static final String BEARER = "Bearer ";
    private static final String DPOP = "DPoP ";
    private static final String USE_DPOP_NONCE = "use_dpop_nonce";
    private static final String INVALID_DPOP_PROOF = "invalid_dpop_proof";
    // the key of a client's keys that is taken for an assertion that names no key the client has
    private static final String ANY_KEY = "";
    // the order the metadata lists the algorithms in
    private static final List<String> ALGORITHM_ORDER = List.of("RS256", "RS384", "RS512", "PS256", "ES256", "EdDSA");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {
    };

    private final String origin;
    private final String path;
    private final String tokenPath;
    private final Discovery discovery;
    private final ECKey signingKey;
    private volatile String jwksPath;
    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final Map<String, Issued> issuedTokens = new ConcurrentHashMap<>();
    private final List<String> tokens = new CopyOnWriteArrayList<>();
    private final Set<String> usedIds = ConcurrentHashMap.newKeySet();
    private final List<Received> requests = new CopyOnWriteArrayList<>();
    private final List<String> refusals = new CopyOnWriteArrayList<>();
    private final List<Map<String, Object>> assertions = new CopyOnWriteArrayList<>();
    // the number of the tokens given, and of the refresh tokens, codes and grants made
    private final AtomicLong tokenCount = new AtomicLong();
    private final AtomicLong madeCount = new AtomicLong();
    private final AtomicReference<Function<Received, Answer>> script = new AtomicReference<>(_ -> null);
    private final AtomicReference<UnaryOperator<Map<String, Object>>> metadataChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<UnaryOperator<Map<String, Object>>> jwksChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<Map<String, String>> extraHeaders = new AtomicReference<>(Map.of());
    // the refresh tokens by value, the grants revoked, the jti of DPoP proofs seen
    private final Map<String, RefreshGrant> refreshTokens = new ConcurrentHashMap<>();
    private final Set<String> revokedFamilies = ConcurrentHashMap.newKeySet();
    private final Set<String> proofIds = ConcurrentHashMap.newKeySet();
    private final AtomicReference<String> nextRefresh = new AtomicReference<>();
    private final AtomicReference<String> nonce = new AtomicReference<>();
    private final AtomicLong nonceCount = new AtomicLong();
    // the pushed requests by request_uri, the codes, and how a test spoils the redirect and the ID token
    private final Map<String, Pushed> pushed = new ConcurrentHashMap<>();
    private final Map<String, Coded> codes = new ConcurrentHashMap<>();
    private final AtomicReference<UnaryOperator<String>> redirectChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<UnaryOperator<Map<String, Object>>> idTokenChange =
            new AtomicReference<>(UnaryOperator.identity());
    private volatile Set<String> algorithms = ALGORITHMS;
    private volatile String requiredType;
    private volatile Duration maxLifetime = MAX_LIFETIME;
    private volatile Audience audience = Audience.ISSUER;
    private volatile boolean thumbprintRequired;
    private volatile boolean clientIdRequired;
    private volatile boolean secretInForm;
    private volatile String tokenPrefix = "access-token";
    private volatile boolean rotate = true;
    private volatile boolean dpopRequired;
    private volatile boolean nonceRequired;
    private volatile String forcedType;
    private volatile boolean tlsBound;
    private volatile boolean issuerOverTls;
    private volatile String idTokenAlgorithm = "ES256";
    private volatile boolean refreshWithCode = true;
    // the TLS endpoint, started when a test asks for it
    private LoopbackServer tlsServer;
    private X509Certificate tlsCertificate;

    /**
     * An issuer at {@link #ISSUER}: its metadata by both standards, its token endpoint at {@code /token}, its JWKS at
     * {@code /jwks}, its pushed authorization requests at {@code /par} and its authorization endpoint at
     * {@code /authorize}.
     */
    public OAuthIssuer() {
        this(ISSUER, "", "/token", Discovery.BOTH);
    }

    /**
     * An issuer at a path of an origin, its metadata by RFC 8414 and its token endpoint at {@code <path>/token}.
     *
     * @param origin the origin, such as {@code https://login.example.test}
     * @param path   the issuer's path, empty or such as {@code /tenant}
     */
    public OAuthIssuer(String origin, String path) {
        this(origin, path, path + "/token", Discovery.RFC_8414);
    }

    /**
     * An issuer at a path of an origin, with its token endpoint's path and how its metadata is found; its JWKS at
     * {@code <path>/jwks}, its pushed authorization requests at {@code <path>/par} and its authorization endpoint at
     * {@code <path>/authorize}.
     *
     * @param origin    the origin, such as {@code https://login.example.test}
     * @param path      the issuer's path, empty or such as {@code /tenant}
     * @param tokenPath the token endpoint's path at the origin
     * @param discovery how the metadata is found
     */
    public OAuthIssuer(String origin, String path, String tokenPath, Discovery discovery) {
        this.origin = Objects.requireNonNull(origin, "origin");
        this.path = Objects.requireNonNull(path, "path");
        this.tokenPath = Objects.requireNonNull(tokenPath, "tokenPath");
        this.discovery = Objects.requireNonNull(discovery, "discovery");
        this.jwksPath = path + "/jwks";
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(Curve.P_256.toECParameterSpec());
            KeyPair pair = generator.generateKeyPair();
            signingKey = new ECKey.Builder(Curve.P_256, (ECPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                    .keyID("issuer-1").build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The issuer's key cannot be made", e);
        }
    }

    // ---- the place

    /**
     * The issuer's origin, the one it answers for as a simulated source.
     *
     * @return the origin
     */
    @Override
    public List<String> origins() {
        return List.of(origin);
    }

    /**
     * The origin the issuer answers at, which a case sends to its source.
     *
     * @return the origin, such as {@code https://login.example.test}
     */
    public String origin() {
        return origin;
    }

    /**
     * The issuer's identifier, which a text's {@code issuer} names.
     *
     * @return the origin and the path
     */
    public String issuer() {
        return origin + path;
    }

    /**
     * The token endpoint, as the metadata names it.
     *
     * @return its URL
     */
    public String tokenEndpoint() {
        return origin + tokenPath;
    }

    /**
     * The authorization endpoint, which a person's browser opens: {@link #authorize(URI)} answers it.
     *
     * @return its URL
     */
    public String authorizationEndpoint() {
        return origin + path + "/authorize";
    }

    /**
     * The origin of the endpoints of mutual TLS, the {@code mtls_endpoint_aliases} of the metadata: {@code mtls.} and
     * the issuer's host.
     *
     * @return the origin, such as {@code https://mtls.issuer.test}
     */
    public String mtlsOrigin() {
        return "https://mtls." + URI.create(origin).getHost();
    }

    /**
     * The origin of a resource on the TLS endpoint, for certificate-bound tokens: {@code api.} and the issuer's host.
     *
     * @return the origin, such as {@code https://api.issuer.test}
     */
    public String resourceOrigin() {
        return "https://api." + URI.create(origin).getHost();
    }

    /**
     * Serves the JWKS at another path of the origin than {@code <path>/jwks}.
     *
     * @param jwks the path, such as {@code /tenant/discovery/keys}
     * @return this issuer
     */
    public OAuthIssuer jwksPath(String jwks) {
        this.jwksPath = Objects.requireNonNull(jwks, "jwks");
        return this;
    }

    // ---- the clients and the checks

    /**
     * Registers a client, in place of one of the same id.
     *
     * @param client the client
     * @return this issuer
     */
    public OAuthIssuer client(Client client) {
        clients.put(client.id(), client);
        return this;
    }

    /**
     * Gives a client a client secret, beside what it proves itself with already.
     *
     * @param clientId the client id
     * @param secret   its client secret
     * @return this issuer
     */
    public OAuthIssuer client(String clientId, String secret) {
        Objects.requireNonNull(secret, "secret");
        clients.compute(Objects.requireNonNull(clientId, "clientId"), (id, known) -> known == null
                ? Client.withSecret(id, secret) : new Client(id, secret, known.keys(), known.certificate()));
        return this;
    }

    /**
     * Gives a client a key, beside what it proves itself with already: its assertions that name no key it has are
     * checked with it, whatever their {@code kid}.
     *
     * @param clientId the client id
     * @param key      the public key of its private key, such as a {@code TestKey}'s
     * @return this issuer
     */
    public OAuthIssuer clientKey(String clientId, PublicKey key) {
        Objects.requireNonNull(key, "key");
        clients.compute(Objects.requireNonNull(clientId, "clientId"), (id, known) -> {
            Map<String, PublicKey> keys = new LinkedHashMap<>(known == null ? Map.of() : known.keys());
            keys.put(ANY_KEY, key);
            return new Client(id, known == null ? null : known.secret(), keys,
                    known == null ? null : known.certificate());
        });
        return this;
    }

    /**
     * The algorithms of the assertions the issuer takes; {@code none} and an HMAC never.
     *
     * @param taken the algorithms, such as {@code PS256}
     * @return this issuer
     */
    public OAuthIssuer algorithms(Set<String> taken) {
        algorithms = Set.copyOf(taken);
        return this;
    }

    /**
     * Requires the {@code typ} of every assertion to be this one, as {@code client-authentication+jwt}.
     *
     * @param type the type, or {@code null} for any
     * @return this issuer
     */
    public OAuthIssuer requireType(String type) {
        requiredType = type;
        return this;
    }

    /**
     * The audience the issuer takes in every assertion, a client's and a JWT bearer grant: it refuses any other.
     *
     * @param taken the audience
     * @return this issuer
     */
    public OAuthIssuer audience(Audience taken) {
        audience = Objects.requireNonNull(taken, "taken");
        return this;
    }

    /**
     * Requires an assertion whose key is a client's certificate to name it by its SHA-256 thumbprint,
     * {@code x5t#S256}, in its header, beside or without {@code x5c}. A thumbprint that is not the client's
     * certificate's is refused whether or not it is required.
     *
     * @param required whether it is required
     * @return this issuer
     */
    public OAuthIssuer requireThumbprint(boolean required) {
        thumbprintRequired = required;
        return this;
    }

    /**
     * Requires the {@code client_id} in the form beside a client assertion (RFC 7521 4.2 makes it optional). One that
     * is not the assertion's client is refused whether or not it is required.
     *
     * @param required whether it is required
     * @return this issuer
     */
    public OAuthIssuer requireClientId(boolean required) {
        clientIdRequired = required;
        return this;
    }

    /**
     * Takes a client secret in the form ({@code client_secret_post}) beside HTTP Basic; by default the issuer refuses
     * it, as dc never sends one there.
     *
     * @param takes whether it takes it
     * @return this issuer
     */
    public OAuthIssuer secretInForm(boolean takes) {
        secretInForm = takes;
        return this;
    }

    /**
     * The longest an assertion may hold, from {@code iat} to {@code exp}.
     *
     * @param lifetime the lifetime
     * @return this issuer
     */
    public OAuthIssuer maxLifetime(Duration lifetime) {
        maxLifetime = Objects.requireNonNull(lifetime, "lifetime");
        return this;
    }

    /**
     * Gives its tokens as {@code <prefix>-<n>} in place of {@code access-token-<n>}, so a test with two issuers tells
     * their tokens apart where they are sent.
     *
     * @param prefix the prefix, such as {@code graph-token}
     * @return this issuer
     */
    public OAuthIssuer tokenPrefix(String prefix) {
        tokenPrefix = Objects.requireNonNull(prefix, "prefix");
        return this;
    }

    // ---- what it serves, and how a test changes it

    /**
     * Changes the metadata served: the change is given the metadata as the issuer and the changes before it make it,
     * and gives what is served.
     *
     * @param change the change
     * @return this issuer
     */
    public OAuthIssuer metadata(UnaryOperator<Map<String, Object>> change) {
        add(metadataChange, change);
        return this;
    }

    /**
     * Changes the JWKS served, as {@link #metadata(UnaryOperator)} changes the metadata.
     *
     * @param change the change
     * @return this issuer
     */
    public OAuthIssuer jwks(UnaryOperator<Map<String, Object>> change) {
        add(jwksChange, change);
        return this;
    }

    /**
     * Answers requests before the issuer does: the script gives an answer, or {@code null} to let the issuer answer.
     *
     * @param answer the script
     * @return this issuer
     */
    public OAuthIssuer script(Function<Received, Answer> answer) {
        script.set(Objects.requireNonNull(answer, "answer"));
        return this;
    }

    /**
     * Headers of every answer the issuer gives, in place of its own of the same names ({@code Date} of the time it
     * answers, {@code Cache-Control: no-store} and {@code Pragma: no-cache}).
     *
     * @param headers the headers
     * @return this issuer
     */
    public OAuthIssuer answerHeaders(Map<String, String> headers) {
        extraHeaders.set(Map.copyOf(headers));
        return this;
    }

    // ---- refresh tokens, DPoP, bound tokens

    /**
     * Gives a client a refresh token, of a grant of its own, as a person's approval earlier would have.
     *
     * @param clientId the client
     * @param token    the refresh token
     * @return this issuer
     */
    public OAuthIssuer refreshToken(String clientId, String token) {
        refreshTokens.put(token, new RefreshGrant(clientId, "grant-" + madeCount.incrementAndGet(), false));
        return this;
    }

    /**
     * Whether the grant of a refresh token is revoked: a refresh token of it was used twice.
     *
     * @param token the refresh token
     * @return {@code true} when it is
     */
    public boolean revoked(String token) {
        RefreshGrant grant = refreshTokens.get(token);
        return grant != null && revokedFamilies.contains(grant.family());
    }

    /**
     * Whether the refresh token grant rotates the refresh token; by default it does.
     *
     * @param rotates whether it does
     * @return this issuer
     */
    public OAuthIssuer rotate(boolean rotates) {
        rotate = rotates;
        return this;
    }

    /**
     * The value of the refresh token the next rotation gives, once, in place of one the issuer makes.
     *
     * @param value the value
     * @return this issuer
     */
    public OAuthIssuer nextRefreshToken(String value) {
        nextRefresh.set(value);
        return this;
    }

    /**
     * Requires a DPoP proof with every token request.
     *
     * @param required whether it does
     * @return this issuer
     */
    public OAuthIssuer requireDpop(boolean required) {
        dpopRequired = required;
        return this;
    }

    /**
     * Requires the issuer's nonce in every DPoP proof to the token endpoint: a proof without the current one is
     * answered {@code 400 use_dpop_nonce} with a new nonce in {@code DPoP-Nonce}.
     *
     * @param required whether it does
     * @return this issuer
     */
    public OAuthIssuer requireNonce(boolean required) {
        nonceRequired = required;
        return this;
    }

    /**
     * The {@code token_type} of every token answer, in place of the issuer's ({@code DPoP} for a token bound to a
     * proof's key, else {@code Bearer}).
     *
     * @param type the type, or {@code null} for the issuer's
     * @return this issuer
     */
    public OAuthIssuer tokenType(String type) {
        forcedType = type;
        return this;
    }

    /**
     * Binds the tokens given at the TLS endpoint to the client's certificate, and says so in the metadata
     * ({@code tls_client_certificate_bound_access_tokens}).
     *
     * @param bound whether it does
     * @return this issuer
     */
    public OAuthIssuer bindTls(boolean bound) {
        tlsBound = bound;
        return this;
    }

    // ---- the authorization code grant

    /**
     * The person's approval at the authorization endpoint: the URL the browser opened, with the client id and the
     * {@code request_uri} of a pushed request, which is taken once; the redirect it gives, with a new code, the state
     * and {@code iss}, as a test spoils it ({@link #redirect(UnaryOperator)}).
     *
     * @param authorization the URL of the authorization endpoint the browser opened
     * @return the redirect, or empty when the request_uri is not one the issuer holds for the client
     */
    public Optional<String> authorize(URI authorization) {
        Map<String, String> query = form(authorization.getRawQuery() == null ? "" : authorization.getRawQuery());
        String uri = query.get("request_uri");
        Pushed asked = uri == null ? null : pushed.remove(uri);
        if (asked == null || !asked.clientId().equals(query.get("client_id"))) {
            refusals.add("the request_uri is not one the issuer holds for the client");
            return Optional.empty();
        }
        String code = "code-" + madeCount.incrementAndGet();
        codes.put(code, new Coded(asked, "family-" + madeCount.incrementAndGet()));
        String redirect = asked.redirectUri() + (asked.redirectUri().contains("?") ? "&" : "?") + "code="
                + encode(code) + "&state=" + encode(asked.state()) + "&iss=" + encode(issuer());
        return Optional.of(redirectChange.get().apply(redirect));
    }

    /**
     * Spoils the redirect of the authorization endpoint, as a test asks: another state, another {@code iss}, none.
     *
     * @param change what the redirect becomes
     * @return this issuer
     */
    public OAuthIssuer redirect(UnaryOperator<String> change) {
        redirectChange.set(Objects.requireNonNull(change, "change"));
        return this;
    }

    /**
     * Changes the claims of the ID tokens the issuer signs, as a test asks.
     *
     * @param change what the claims become
     * @return this issuer
     */
    public OAuthIssuer idToken(UnaryOperator<Map<String, Object>> change) {
        idTokenChange.set(Objects.requireNonNull(change, "change"));
        return this;
    }

    /**
     * The algorithm of the ID tokens: {@code ES256} with the issuer's key, as by default, or {@code HS256} with a
     * secret, or {@code none}, unsigned, as a broken issuer would.
     *
     * @param algorithm the algorithm
     * @return this issuer
     */
    public OAuthIssuer idTokenAlgorithm(String algorithm) {
        idTokenAlgorithm = Objects.requireNonNull(algorithm, "algorithm");
        return this;
    }

    /**
     * Whether the answer to a code has a refresh token, as by default.
     *
     * @param gives whether it has one
     * @return this issuer
     */
    public OAuthIssuer refreshWithCode(boolean gives) {
        refreshWithCode = gives;
        return this;
    }

    // ---- what a test reads

    /**
     * The requests the issuer got, in order, at its origin and at its TLS endpoint.
     *
     * @return the requests
     */
    public List<Received> requests() {
        return List.copyOf(requests);
    }

    /**
     * Why the issuer refused, in order: the description of each refusal of a token or pushed request, of a request
     * for a path it has no endpoint at, and of an approval it could not give.
     *
     * @return the descriptions
     */
    public List<String> refusals() {
        return List.copyOf(refusals);
    }

    /**
     * The access tokens the issuer has given, in order: a test asserts where each went, and where none did.
     *
     * @return the tokens
     */
    public List<String> tokens() {
        return List.copyOf(tokens);
    }

    /**
     * How many access tokens the issuer has given.
     *
     * @return the number
     */
    public int issued() {
        return tokens.size();
    }

    /**
     * The header and the claims of each assertion the issuer took, a client's or a JWT bearer grant, in order, as
     * they were sent: each a map of {@code header} and {@code claims}.
     *
     * @return the assertions
     */
    public List<Map<String, Object>> assertions() {
        return List.copyOf(assertions);
    }

    /**
     * The token in an {@code Authorization} header of {@code Bearer} or {@code DPoP}, when the issuer gave it and its
     * grant is not revoked.
     *
     * @param authorization the header's value, or {@code null}
     * @return the token, or empty
     */
    public Optional<Issued> tokenOf(String authorization) {
        String token;
        if (authorization != null && authorization.startsWith(BEARER)) {
            token = authorization.substring(BEARER.length()).trim();
        } else if (authorization != null && authorization.startsWith(DPOP)) {
            token = authorization.substring(DPOP.length()).trim();
        } else {
            return Optional.empty();
        }
        Issued issued = issuedTokens.get(token);
        return issued == null || issued.family() != null && revokedFamilies.contains(issued.family())
                ? Optional.empty() : Optional.of(issued);
    }

    /**
     * Whether an {@code Authorization} header holds a token the issuer gave, whose grant is not revoked.
     *
     * @param authorization the header's value, or {@code null}
     * @return {@code true} when it does
     */
    public boolean issued(String authorization) {
        return tokenOf(authorization).isPresent();
    }

    /**
     * Why a DPoP proof to a resource is refused, or empty when it is good: the checks of a proof to the token endpoint,
     * and {@code ath} the hash of the access token, which must be bound to the proof's key. Its {@code jti} is taken.
     *
     * @param proof         the {@code DPoP} header, or {@code null}
     * @param method        the method of the request
     * @param url           the URL of the request as the client names it
     * @param authorization the {@code Authorization} header of the request, or {@code null}
     * @return the refusal, or empty
     */
    public Optional<String> proofRefusal(String proof, String method, String url, String authorization) {
        if (authorization == null || !authorization.startsWith(DPOP)) {
            return Optional.of("the token is not sent as DPoP");
        }
        Issued issued = tokenOf(authorization).orElse(null);
        if (issued == null) {
            return Optional.of("the token is not one the issuer gave");
        }
        try {
            String jkt = proof(proof, method, url, issued.token(), null);
            return jkt.equals(issued.jkt()) ? Optional.empty()
                    : Optional.of("the token is not bound to the proof's key");
        } catch (Refusal refusal) {
            return Optional.of(refusal.getMessage());
        }
    }

    // ---- the TLS endpoint

    /**
     * Starts the TLS endpoint, unless it runs: an HTTPS listener on the loopback address that requires the client's
     * certificate, with a certificate of its own for {@code localhost} and {@code 127.0.0.1}
     * ({@link #tlsCertificate()}, which a client trusts). The handshake trusts the certificates of the clients registered when it starts, and
     * nothing else: a certificate the issuer was not given is refused in the handshake, and the issuer then checks that
     * the certificate is the client's. Register the clients first. The metadata names it as the issuer's
     * {@code mtls_endpoint_aliases} at {@link #mtlsOrigin()}.
     *
     * @return the pairs of the setting {@code data.collector.http.host-mapping} that send the mTLS alias and the
     *         resource to it, which a case adds ({@code SpecificationCase.map})
     * @throws IllegalStateException when no registered client has a certificate
     */
    public synchronized String startTls() {
        if (tlsServer == null) {
            tlsServer = LoopbackServer.startTls(tlsContext(), exchange -> handle(new TlsExchange(exchange), true,
                    exchange.peerCertificate()));
        }
        return mtlsOrigin() + "=" + tlsServer.url() + ";" + resourceOrigin() + "=" + tlsServer.url();
    }

    /**
     * Serves the issuer itself on the TLS endpoint, as FAPI 2.0 requires: its metadata, its JWKS and its token endpoint
     * at its origin over TLS, beside the mTLS alias and the resource; start the endpoint first. A client must offer the
     * certificate of a registered client in the handshake. The case then maps the issuer's origin with these pairs, and
     * does not serve the issuer.
     *
     * @return the pairs of the host mapping that send the issuer, its mTLS alias and its resource to the TLS endpoint
     * @throws IllegalStateException when the TLS endpoint has not started
     */
    public synchronized String issuerOverTls() {
        if (tlsServer == null) {
            throw new IllegalStateException("The TLS endpoint has not started");
        }
        issuerOverTls = true;
        return origin + "=" + tlsServer.url() + ";" + startTls();
    }

    /**
     * The base URL of the TLS endpoint, for a test that calls it itself.
     *
     * @return the URL, {@code https://127.0.0.1:<port>}
     * @throws IllegalStateException when the endpoint has not started
     */
    public synchronized String tlsUrl() {
        if (tlsServer == null) {
            throw new IllegalStateException("The TLS endpoint has not started");
        }
        return tlsServer.url();
    }

    /**
     * The certificate of the TLS endpoint, which a client trusts.
     *
     * @return the certificate
     * @throws IllegalStateException when the endpoint has not started
     */
    public synchronized X509Certificate tlsCertificate() {
        if (tlsCertificate == null) {
            throw new IllegalStateException("The TLS endpoint has not started");
        }
        return tlsCertificate;
    }

    /**
     * Stops the TLS endpoint, when it runs.
     */
    public synchronized void stopTls() {
        if (tlsServer != null) {
            tlsServer.close();
            tlsServer = null;
            tlsCertificate = null;
            issuerOverTls = false;
        }
    }

    /**
     * Stops the TLS endpoint, when it runs.
     */
    @Override
    public void close() {
        stopTls();
    }

    // ---- serving

    /**
     * Answers a request for the issuer's origin: a test's script first, then its metadata, its JWKS, its token and
     * pushed authorization request endpoints; {@code 404} for another path, kept with the refusals.
     *
     * @param exchange the request and where its answer goes
     * @throws IOException when the answer cannot be written
     */
    @Override
    public void serve(SourceExchange exchange) throws IOException {
        handle(exchange, false, null);
    }

    // ---- what a simulator of a particular issuer gives

    /**
     * The issuer's metadata, the fields a login reads, in order, before a test's changes
     * ({@link #metadata(UnaryOperator)}). A simulator of a particular issuer gives its own.
     *
     * @return the metadata
     */
    protected Map<String, Object> metadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("issuer", issuer());
        metadata.put("token_endpoint", tokenEndpoint());
        metadata.put("jwks_uri", origin + jwksPath);
        metadata.put("authorization_endpoint", authorizationEndpoint());
        metadata.put("pushed_authorization_request_endpoint", origin + parPath());
        metadata.put("response_types_supported", List.of("code"));
        metadata.put("code_challenge_methods_supported", List.of("S256"));
        metadata.put("authorization_response_iss_parameter_supported", true);
        metadata.put("id_token_signing_alg_values_supported", List.of("ES256"));
        metadata.put("grant_types_supported",
                List.of(CLIENT_CREDENTIALS, JWT_BEARER, REFRESH_TOKEN, AUTHORIZATION_CODE));
        metadata.put("token_endpoint_auth_methods_supported", secretInForm
                ? List.of("client_secret_basic", "client_secret_post", "private_key_jwt", "tls_client_auth")
                : List.of("client_secret_basic", "private_key_jwt", "tls_client_auth"));
        Set<String> taken = algorithms;
        metadata.put("token_endpoint_auth_signing_alg_values_supported", ALGORITHM_ORDER.stream()
                .filter(taken::contains).toList());
        metadata.put("dpop_signing_alg_values_supported", List.of("ES256", "PS256"));
        metadata.put("tls_client_certificate_bound_access_tokens", tlsBound);
        synchronized (this) {
            if (tlsServer != null) {
                Map<String, Object> aliases = new LinkedHashMap<>();
                aliases.put("token_endpoint", mtlsOrigin() + tokenPath);
                aliases.put("pushed_authorization_request_endpoint", mtlsOrigin() + parPath());
                metadata.put("mtls_endpoint_aliases", aliases);
            }
        }
        return metadata;
    }

    /**
     * What more the issuer checks of a token request whose client it knows and whose grant it takes, such as its
     * scope: a refusal ({@link #refuse(int, String, String)}), or nothing to give the token.
     *
     * @param clientId the client
     * @param form     the request's form
     * @return a refusal, or empty
     */
    protected Optional<Answer> check(String clientId, Map<String, String> form) {
        return Optional.empty();
    }

    /**
     * The answer that gives a token, before what the grant adds: the type of a bound token, the scope, a refresh
     * token and an ID token.
     *
     * @param clientId    the client
     * @param accessToken the token
     * @return the fields of the answer, in order
     */
    protected Map<String, Object> token(String clientId, String accessToken) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("access_token", accessToken);
        answer.put("token_type", "Bearer");
        answer.put("expires_in", LIFETIME_SECONDS);
        return answer;
    }

    /**
     * The body of a refusal: RFC 6749 5.2's {@code error} and {@code error_description}. A simulator of a particular
     * issuer gives its own form.
     *
     * @param status      the status
     * @param error       the error code
     * @param description the description
     * @return the fields of the answer, in order
     */
    protected Map<String, Object> refusal(int status, String error, String description) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("error", error);
        answer.put("error_description", description);
        return answer;
    }

    /**
     * Refuses a token request: keeps the refusal and answers with {@link #refusal(int, String, String)}.
     *
     * @param status      the status
     * @param error       the error code
     * @param description the description
     * @return the answer
     */
    protected final Answer refuse(int status, String error, String description) {
        refusals.add(description);
        return json(status, refusal(status, error, description));
    }

    /**
     * A JSON answer.
     *
     * @param status   the status
     * @param document the document
     * @return the answer
     */
    protected static Answer json(int status, Map<String, ?> document) {
        try {
            return Answer.json(status, JSON.writeValueAsString(document));
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- inside

    // one more change after the ones there are
    private static void add(AtomicReference<UnaryOperator<Map<String, Object>>> changes,
                            UnaryOperator<Map<String, Object>> change) {
        Objects.requireNonNull(change, "change");
        changes.updateAndGet(before -> served -> change.apply(before.apply(served)));
    }

    private String parPath() {
        return path + "/par";
    }

    // a request of either endpoint: recorded, scripted or answered, and written with the issuer's headers
    private void handle(SourceExchange exchange, boolean tls, X509Certificate peer) throws IOException {
        String body = new String(exchange.body(), StandardCharsets.UTF_8);
        String target = exchange.target();
        int question = target.indexOf('?');
        Received request = new Received(exchange.method(), question < 0 ? target : target.substring(0, question),
                Collections.unmodifiableMap(new LinkedHashMap<>(exchange.headers())), body,
                Collections.unmodifiableMap(form(body)), tls,
                peer == null ? null : peer.getSubjectX500Principal().getName());
        requests.add(request);
        Answer scripted = script.get().apply(request);
        Answer answer = scripted != null ? scripted : answer(request, peer);
        if (!answer.delay().isZero()) {
            try {
                TimeUnit.NANOSECONDS.sleep(answer.delay().toNanos());
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                answer = Answer.text(503, "Interrupted");
            }
        }
        ScriptedSource.write(exchange, answer, headers());
    }

    // the headers of every answer: the issuer's own clock's Date, no caching of a token, and the test's in place of
    // them
    private Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC)));
        headers.put("Cache-Control", "no-store");
        headers.put("Pragma", "no-cache");
        extraHeaders.get().forEach((name, value) -> {
            headers.keySet().removeIf(name::equalsIgnoreCase);
            headers.put(name, value);
        });
        return headers;
    }

    private Answer answer(Received request, X509Certificate peer) {
        boolean get = "GET".equals(request.method());
        String asked = request.path();
        boolean issuerSide = !request.tls() || issuerOverTls;
        boolean rfc8414 = discovery != Discovery.OPENID;
        boolean openId = discovery != Discovery.RFC_8414;
        if (get && issuerSide && (rfc8414 && asked.equals(METADATA_8414 + path)
                || openId && asked.equals(path + METADATA_OPENID))) {
            return json(200, metadataChange.get().apply(metadata()));
        }
        if (get && issuerSide && (asked.equals(METADATA_8414 + path) || asked.equals(path + METADATA_OPENID))) {
            // the metadata the issuer does not serve: its absence is the issuer's answer, not a client's mistake
            return Answer.json(404, "{}");
        }
        if (get && issuerSide && asked.equals(jwksPath)) {
            Map<String, Object> jwks = new LinkedHashMap<>();
            jwks.put("keys", List.of(signingKey.toPublicJWK().toJSONObject()));
            return json(200, jwksChange.get().apply(jwks));
        }
        if ((asked.equals(tokenPath) || asked.equals(parPath())) && "POST".equals(request.method())) {
            try {
                return asked.equals(parPath()) ? par(request, peer) : token(request, peer);
            } catch (Refusal refusal) {
                if (!USE_DPOP_NONCE.equals(refusal.error)) {
                    // asking for its nonce is how the issuer gives it, not a refusal of the client
                    refusals.add(refusal.getMessage());
                }
                int status = INVALID_CLIENT.equals(refusal.error) ? 401 : 400;
                Answer answer = json(status, refusal(status, refusal.error, refusal.getMessage()));
                for (Map.Entry<String, String> header : refusal.headers.entrySet()) {
                    answer = answer.header(header.getKey(), header.getValue());
                }
                return answer;
            }
        }
        if (get && request.tls() && asked.startsWith("/resource")) {
            return resource(request, peer);
        }
        refusals.add("no endpoint at " + request.line());
        return Answer.json(404, "{}");
    }

    // the grants: each takes the request and gives the client the token is given to
    private Answer token(Received request, X509Certificate peer) throws Refusal {
        // the DPoP proof first, as its nonce is asked for before anything else is read
        String jkt = tokenProof(request);
        String grantType = request.form("grant_type");
        Granted granted = switch (grantType == null ? "" : grantType) {
            case CLIENT_CREDENTIALS -> new Granted(clientCredentials(request, peer), null, null, null);
            case JWT_BEARER -> new Granted(jwtBearer(request), null, null, null);
            case REFRESH_TOKEN -> refresh(request, peer);
            case AUTHORIZATION_CODE -> code(request, peer, jkt);
            default -> throw new Refusal("unsupported_grant_type", "the grant_type " + grantType
                    + " is not one the issuer takes");
        };
        Optional<Answer> refused = check(granted.client().id(), request.form());
        if (refused.isPresent()) {
            return refused.get();
        }
        String token = tokenPrefix + "-" + tokenCount.incrementAndGet();
        String scope = granted.asked() != null ? granted.asked().scope() : request.form("scope");
        String x5t = tlsBound && peer != null ? thumbprint(peer) : null;
        issuedTokens.put(token, new Issued(token, granted.client().id(), scope, jkt, x5t, granted.family()));
        tokens.add(token);
        Map<String, Object> answer = new LinkedHashMap<>(token(granted.client().id(), token));
        String type = forcedType;
        if (type != null || jkt != null) {
            answer.put("token_type", type != null ? type : "DPoP");
        }
        if (scope != null) {
            answer.put("scope", scope);
        }
        if (granted.refreshToken() != null) {
            answer.put(REFRESH_TOKEN, granted.refreshToken());
        }
        if (granted.asked() != null && scope != null && Arrays.asList(scope.split(" ")).contains("openid")) {
            answer.put("id_token", idToken(granted.asked(), token));
        }
        return json(200, answer);
    }

    // RFC 9126: a pushed authorization request, the client authenticated as for client credentials, with its DPoP
    // proof, whose key the code is bound to; never a request_uri in it. Gives the request_uri, good for 60 seconds
    private Answer par(Received request, X509Certificate peer) throws Refusal {
        String jkt = tokenProof(request);
        Client client = clientCredentials(request, peer);
        if (request.form("request_uri") != null) {
            throw new Refusal(INVALID_REQUEST, "a pushed request has no request_uri");
        }
        if (!"code".equals(request.form("response_type"))) {
            throw new Refusal("unsupported_response_type", "response_type is not code");
        }
        if (!client.id().equals(request.form("client_id"))) {
            throw new Refusal(INVALID_REQUEST, "client_id is not the client's that authenticated");
        }
        for (String name : List.of("redirect_uri", "state", "nonce", "code_challenge")) {
            String value = request.form(name);
            if (value == null || value.isEmpty()) {
                throw new Refusal(INVALID_REQUEST, name + " is missing");
            }
        }
        if (!"S256".equals(request.form("code_challenge_method"))) {
            throw new Refusal(INVALID_REQUEST, "code_challenge_method is not S256");
        }
        String uri = "urn:ietf:params:oauth:request_uri:" + UUID.randomUUID();
        pushed.put(uri, new Pushed(client.id(), request.form("redirect_uri"), request.form("state"),
                request.form("nonce"), request.form("code_challenge"), request.form("scope"),
                request.form("acr_values"), jkt));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("request_uri", uri);
        answer.put("expires_in", 60);
        return json(201, answer);
    }

    // RFC 6749 4.1.3 with PKCE: the code once, of the client, with the pushed request's redirect URI, the verifier of
    // its challenge, and the DPoP key of the pushed request
    private Granted code(Received request, X509Certificate peer, String jkt) throws Refusal {
        Client client = clientCredentials(request, peer);
        String code = request.form("code");
        Coded coded = code == null ? null : codes.remove(code);
        if (coded == null) {
            throw new Refusal(INVALID_GRANT, "the code is not one the issuer gave, or was used");
        }
        Pushed asked = coded.pushed();
        if (!asked.clientId().equals(client.id())) {
            throw new Refusal(INVALID_GRANT, "the code is another client's");
        }
        if (!asked.redirectUri().equals(request.form("redirect_uri"))) {
            throw new Refusal(INVALID_GRANT, "redirect_uri is not the pushed request's");
        }
        String verifier = request.form("code_verifier");
        if (verifier == null || !sha256(verifier).equals(asked.challenge())) {
            throw new Refusal(INVALID_GRANT, "the code_verifier is not the code_challenge's");
        }
        if (asked.jkt() != null && !asked.jkt().equals(jkt)) {
            throw new Refusal(INVALID_GRANT, "the code is bound to another DPoP key");
        }
        String refresh = null;
        if (refreshWithCode) {
            refresh = "refresh-" + madeCount.incrementAndGet();
            refreshTokens.put(refresh, new RefreshGrant(client.id(), coded.family(), false));
        }
        return new Granted(client, refresh, coded.family(), asked);
    }

    // the ID token of a code: the person, for the client, with the nonce and the level of the pushed request and the
    // hash of the access token, signed as a test asks
    private String idToken(Pushed asked, String accessToken) throws Refusal {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer());
        claims.put("sub", "person-1");
        claims.put("aud", asked.clientId());
        claims.put("exp", now + 300);
        claims.put("iat", now);
        claims.put("nonce", asked.nonce());
        if (asked.acr() != null) {
            claims.put("acr", asked.acr());
        }
        claims.put("at_hash", atHash(accessToken));
        try {
            JWTClaimsSet set = JWTClaimsSet.parse(idTokenChange.get().apply(claims));
            return switch (idTokenAlgorithm) {
                case "none" -> new PlainJWT(set).serialize();
                case "HS256" -> {
                    SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                            .keyID(signingKey.getKeyID()).build(), set);
                    signed.sign(new MACSigner(new byte[32]));
                    yield signed.serialize();
                }
                default -> {
                    SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256)
                            .keyID(signingKey.getKeyID()).build(), set);
                    signed.sign(new ECDSASigner(signingKey));
                    yield signed.serialize();
                }
            };
        } catch (ParseException | JOSEException e) {
            throw new Refusal("server_error", "the ID token cannot be made: " + e.getClass().getSimpleName());
        }
    }

    // RFC 9449 5: the proof of a token request, required when the issuer requires it, with its nonce; gives the
    // thumbprint of the proof's key, or null without a proof
    private String tokenProof(Received request) throws Refusal {
        String proof = request.header("DPoP");
        if (proof == null) {
            if (dpopRequired) {
                throw new Refusal(INVALID_DPOP_PROOF, "a DPoP proof is required");
            }
            return null;
        }
        String at = request.tls() && !issuerOverTls ? mtlsOrigin() : origin;
        return proof(proof, request.method(), at + request.path(), null, nonceRequired ? nonce : null);
    }

    // the checks of a DPoP proof: its typ, its algorithm, its key, public, and the signature, htm, htu, iat, the nonce
    // when one is required (a new one given when it is not the current), a jti never seen before, and ath when a token
    // goes with it; gives the thumbprint of its key
    private String proof(String proof, String method, String url, String token, AtomicReference<String> current)
            throws Refusal {
        SignedJWT signed;
        try {
            signed = SignedJWT.parse(proof);
        } catch (ParseException _) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof is not a signed JWT");
        }
        JWSHeader header = signed.getHeader();
        if (header.getType() == null || !"dpop+jwt".equals(header.getType().getType())) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof's typ must be dpop+jwt");
        }
        if (JWSAlgorithm.Family.HMAC_SHA.contains(header.getAlgorithm())
                || !ALGORITHMS.contains(header.getAlgorithm().getName())) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof's alg is not taken");
        }
        JWK jwk = header.getJWK();
        if (!(jwk instanceof AsymmetricJWK asymmetric) || jwk.isPrivate()) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof has no public jwk");
        }
        JWTClaimsSet claims;
        try {
            if (!signature(signed, asymmetric.toPublicKey())) {
                throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof's signature does not verify");
            }
            claims = signed.getJWTClaimsSet();
        } catch (ParseException | JOSEException _) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof cannot be read");
        }
        if (!method.equals(claims.getClaim("htm"))) {
            throw new Refusal(INVALID_DPOP_PROOF, "htm is not " + method);
        }
        if (!url.equals(claims.getClaim("htu"))) {
            throw new Refusal(INVALID_DPOP_PROOF, "htu is not " + url);
        }
        Date issuedAt = claims.getIssueTime();
        if (issuedAt == null || Math.abs(issuedAt.toInstant().getEpochSecond() - Instant.now().getEpochSecond())
                > PROOF_WINDOW_SECONDS) {
            throw new Refusal(INVALID_DPOP_PROOF, "iat is not now");
        }
        if (token != null && !sha256(token).equals(claims.getClaim("ath"))) {
            throw new Refusal(INVALID_DPOP_PROOF, "ath is not the hash of the access token");
        }
        if (current != null) {
            String expected = current.get();
            if (expected == null || !expected.equals(claims.getClaim("nonce"))) {
                String made = "nonce-" + nonceCount.incrementAndGet();
                current.set(made);
                throw new Refusal(USE_DPOP_NONCE, "the DPoP proof must carry the server's nonce",
                        Map.of("DPoP-Nonce", made));
            }
        }
        String jti = claims.getJWTID();
        if (jti == null || jti.isBlank() || !proofIds.add(jti)) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof's jti is missing or seen before");
        }
        try {
            return jwk.computeThumbprint().toString();
        } catch (JOSEException _) {
            throw new Refusal(INVALID_DPOP_PROOF, "the DPoP proof's jwk has no thumbprint");
        }
    }

    // RFC 6749 6 with rotation and reuse detection: the client authenticates as for client credentials; a refresh
    // token is good once, and one used again revokes its grant
    private Granted refresh(Received request, X509Certificate peer) throws Refusal {
        Client client = clientCredentials(request, peer);
        String token = request.form(REFRESH_TOKEN);
        if (token == null || token.isEmpty()) {
            throw new Refusal(INVALID_REQUEST, "refresh_token is missing");
        }
        RefreshGrant grant = refreshTokens.get(token);
        if (grant == null || !grant.clientId().equals(client.id())) {
            throw new Refusal(INVALID_GRANT, "the refresh token is not one of the client's");
        }
        if (revokedFamilies.contains(grant.family())) {
            throw new Refusal(INVALID_GRANT, "the grant of the refresh token is revoked");
        }
        if (grant.used()) {
            revokedFamilies.add(grant.family());
            throw new Refusal(INVALID_GRANT, "the refresh token was used before: the grant is revoked");
        }
        if (!rotate) {
            return new Granted(client, null, grant.family(), null);
        }
        // marked used in one step: of two refreshes with one token at once, the one that comes second is a reuse
        if (!refreshTokens.replace(token, grant, new RefreshGrant(grant.clientId(), grant.family(), true))) {
            revokedFamilies.add(grant.family());
            throw new Refusal(INVALID_GRANT, "the refresh token was used before: the grant is revoked");
        }
        String next = nextRefresh.getAndSet(null);
        String rotated = next != null ? next : "refresh-" + madeCount.incrementAndGet();
        refreshTokens.put(rotated, new RefreshGrant(grant.clientId(), grant.family(), false));
        return new Granted(client, rotated, grant.family(), null);
    }

    // a resource on the TLS endpoint: a bearer token bound to the certificate of the connection (RFC 8705 3)
    private Answer resource(Received request, X509Certificate peer) {
        Issued issued = tokenOf(request.header("Authorization")).orElse(null);
        if (issued == null || peer == null || issued.x5t() == null || !issued.x5t().equals(thumbprint(peer))) {
            refusals.add("the token is not bound to the certificate of the connection");
            return Answer.json(401, "{}");
        }
        return Answer.json(200, "{\"items\": []}");
    }

    // RFC 6749 4.4: the client authenticates by exactly one method
    private Client clientCredentials(Received request, X509Certificate peer) throws Refusal {
        String authorization = request.header("Authorization");
        boolean basic = authorization != null && authorization.startsWith(BASIC);
        boolean posted = request.form("client_secret") != null;
        if (posted && !secretInForm) {
            throw new Refusal(INVALID_REQUEST, "client_secret_post is not taken");
        }
        boolean assertion = request.form("client_assertion") != null || request.form("client_assertion_type") != null;
        if ((basic ? 1 : 0) + (posted ? 1 : 0) + (assertion ? 1 : 0) > 1) {
            throw new Refusal(INVALID_REQUEST, "more than one client authentication");
        }
        if (basic) {
            return clientSecretBasic(authorization);
        }
        if (posted) {
            return secret(String.valueOf(request.form("client_id")), request.form("client_secret"));
        }
        if (assertion) {
            return privateKeyJwt(request);
        }
        return tlsClientAuth(request, peer);
    }

    // RFC 6749 2.3.1: Basic, the id and the secret each form-encoded
    private Client clientSecretBasic(String authorization) throws Refusal {
        String decoded;
        try {
            decoded = new String(java.util.Base64.getDecoder().decode(authorization.substring(BASIC.length()).trim()),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException _) {
            throw new Refusal(INVALID_CLIENT, "the Basic credentials are not base64");
        }
        int colon = decoded.indexOf(':');
        if (colon < 0) {
            throw new Refusal(INVALID_CLIENT, "the Basic credentials have no colon");
        }
        return secret(URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8),
                URLDecoder.decode(decoded.substring(colon + 1), StandardCharsets.UTF_8));
    }

    private Client secret(String id, String secret) throws Refusal {
        Client client = known(id);
        if (client.secret() == null || !MessageDigest.isEqual(client.secret().getBytes(StandardCharsets.UTF_8),
                secret.getBytes(StandardCharsets.UTF_8))) {
            throw new Refusal(INVALID_CLIENT, "the client secret of " + id + " is wrong");
        }
        return client;
    }

    // RFC 7523 2.2: a client assertion, whose iss and sub are the client
    private Client privateKeyJwt(Received request) throws Refusal {
        if (!ASSERTION_TYPE.equals(request.form("client_assertion_type"))) {
            throw new Refusal(INVALID_REQUEST, "client_assertion_type must be " + ASSERTION_TYPE);
        }
        String assertion = request.form("client_assertion");
        if (assertion == null || assertion.isEmpty()) {
            throw new Refusal(INVALID_REQUEST, "client_assertion is missing");
        }
        Verified verified = verify(assertion, INVALID_CLIENT);
        if (!verified.client().id().equals(verified.claims().getSubject())) {
            throw new Refusal(INVALID_CLIENT, "sub must be the client id");
        }
        String clientId = request.form("client_id");
        if (clientId == null && clientIdRequired) {
            throw new Refusal(INVALID_REQUEST, "client_id is missing");
        }
        if (clientId != null && !clientId.equals(verified.client().id())) {
            throw new Refusal(INVALID_CLIENT, "client_id is not the assertion's client");
        }
        return verified.client();
    }

    // RFC 8705 2.1: the client id, and the certificate of the TLS connection equal to the client's
    private Client tlsClientAuth(Received request, X509Certificate peer) throws Refusal {
        String clientId = request.form("client_id");
        if (clientId == null) {
            throw new Refusal(INVALID_CLIENT, "no client authentication");
        }
        if (!request.tls()) {
            throw new Refusal(INVALID_CLIENT, "tls_client_auth is taken only at the mTLS endpoint");
        }
        Client client = known(clientId);
        if (peer == null || client.certificate() == null || !peer.equals(client.certificate())) {
            throw new Refusal(INVALID_CLIENT, "the TLS client certificate is not the one of " + clientId);
        }
        return client;
    }

    // RFC 7523 2.1: the assertion is the grant, and its iss the client
    private Client jwtBearer(Received request) throws Refusal {
        String assertion = request.form("assertion");
        if (assertion == null || assertion.isEmpty()) {
            throw new Refusal(INVALID_REQUEST, "assertion is missing");
        }
        return verify(assertion, INVALID_GRANT).client();
    }

    // the checks of a client assertion and of a JWT grant: the algorithm, the type, the key, the signature, then the
    // claims; kept with the assertions as they were sent
    private Verified verify(String assertion, String error) throws Refusal {
        JWT jwt;
        try {
            jwt = JWTParser.parse(assertion);
        } catch (ParseException _) {
            throw new Refusal(error, "the assertion is not a JWT");
        }
        if (!(jwt instanceof SignedJWT signed)) {
            throw new Refusal(error, "the assertion is not signed: alg none is refused");
        }
        JWSHeader header = signed.getHeader();
        String alg = header.getAlgorithm().getName();
        if (JWSAlgorithm.Family.HMAC_SHA.contains(header.getAlgorithm()) || !algorithms.contains(alg)) {
            throw new Refusal(error, "alg " + alg + " is not taken");
        }
        String type = requiredType;
        if (type != null && (header.getType() == null || !type.equals(header.getType().getType()))) {
            throw new Refusal(error, "typ must be " + type);
        }
        JWTClaimsSet claims;
        try {
            claims = signed.getJWTClaimsSet();
        } catch (ParseException _) {
            throw new Refusal(error, "the claims are not a JSON object");
        }
        String issuer = claims.getIssuer();
        if (issuer == null) {
            throw new Refusal(error, "iss is missing");
        }
        Client client = clients.get(issuer);
        if (client == null) {
            throw new Refusal(error, "the client " + issuer + " is not known");
        }
        if (!signature(signed, key(header, client, error))) {
            throw new Refusal(error, "the signature does not verify");
        }
        claims(claims, error);
        Map<String, Object> taken = new LinkedHashMap<>();
        String[] parts = assertion.split("\\.", -1);
        taken.put("header", decoded(parts[0]));
        taken.put("claims", decoded(parts[1]));
        assertions.add(Collections.unmodifiableMap(taken));
        return new Verified(client, claims);
    }

    // a part of a JWT as it was sent
    private static Map<String, Object> decoded(String part) {
        try {
            return JSON.readValue(java.util.Base64.getUrlDecoder().decode(part), FIELDS);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the key of the client the header names: its kid, or its certificate by x5t#S256 or as the first of x5c, which
    // must both name it when both are there; a key given without an id when the client has none the header names
    private PublicKey key(JWSHeader header, Client client, String error) throws Refusal {
        PublicKey any = client.keys().get(ANY_KEY);
        if (header.getKeyID() != null) {
            PublicKey key = client.keys().get(header.getKeyID());
            if (key == null && any == null) {
                throw new Refusal(error, "the kid " + header.getKeyID() + " is not a key of " + client.id());
            }
            return key != null ? key : any;
        }
        Base64URL named = header.getX509CertSHA256Thumbprint();
        List<Base64> chain = header.getX509CertChain();
        boolean byCertificate = named != null || chain != null && !chain.isEmpty();
        if (!byCertificate && any != null) {
            return any;
        }
        if (named == null && thumbprintRequired) {
            throw new Refusal(error, "x5t#S256 is missing");
        }
        if (named != null && (client.certificate() == null
                || !named.toString().equals(thumbprint(client.certificate())))) {
            throw new Refusal(error, "the x5t#S256 is not the thumbprint of the certificate of " + client.id());
        }
        if ((chain == null || chain.isEmpty()) && named != null) {
            return client.certificate().getPublicKey();
        }
        if (chain == null || chain.isEmpty()) {
            throw new Refusal(error, "neither kid nor x5c nor x5t#S256");
        }
        X509Certificate first;
        try {
            first = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(chain.getFirst().decode()));
        } catch (GeneralSecurityException _) {
            throw new Refusal(error, "the x5c certificate is not one");
        }
        if (!first.equals(client.certificate())) {
            throw new Refusal(error, "the x5c certificate is not the one of " + client.id());
        }
        return first.getPublicKey();
    }

    // EdDSA with the JDK, which needs no Tink; the others with the library
    private static boolean signature(SignedJWT signed, PublicKey key) {
        try {
            if (JWSAlgorithm.EdDSA.equals(signed.getHeader().getAlgorithm())) {
                Signature signature = Signature.getInstance("Ed25519");
                signature.initVerify(key);
                signature.update(signed.getSigningInput());
                return signature.verify(signed.getSignature().decode());
            }
            JWSVerifier verifier = new DefaultJWSVerifierFactory().createJWSVerifier(signed.getHeader(), key);
            return signed.verify(verifier);
        } catch (GeneralSecurityException | JOSEException _) {
            return false;
        }
    }

    private void claims(JWTClaimsSet claims, String error) throws Refusal {
        Object aud = claims.getClaim("aud");
        if (aud instanceof List<?> list && list.size() == 1) {
            aud = list.getFirst();
        }
        String taken = audience == Audience.TOKEN_ENDPOINT ? tokenEndpoint() : issuer();
        if (!taken.equals(aud)) {
            throw new Refusal(error, "aud must be " + taken);
        }
        Date issuedAt = claims.getIssueTime();
        Date expires = claims.getExpirationTime();
        if (issuedAt == null || expires == null) {
            throw new Refusal(error, "iat and exp are required");
        }
        long now = Instant.now().getEpochSecond();
        long iat = issuedAt.toInstant().getEpochSecond();
        long exp = expires.toInstant().getEpochSecond();
        if (exp - iat > maxLifetime.toSeconds()) {
            throw new Refusal(error, "exp is more than " + maxLifetime.toSeconds() + " seconds after iat");
        }
        if (exp <= now - SKEW_SECONDS) {
            throw new Refusal(error, "the assertion is expired");
        }
        if (iat > now + SKEW_SECONDS) {
            throw new Refusal(error, "the assertion is issued in the future");
        }
        String jti = claims.getJWTID();
        if (jti == null || jti.isBlank()) {
            throw new Refusal(error, "jti is missing");
        }
        if (!usedIds.add(jti)) {
            throw new Refusal(error, "jti has been used before");
        }
    }

    private Client known(String id) throws Refusal {
        Client client = clients.get(id);
        if (client == null) {
            throw new Refusal(INVALID_CLIENT, "the client " + id + " is not known");
        }
        return client;
    }

    // the context of the TLS endpoint: a key and a certificate of its own, and the registered clients' certificates
    // as the only ones it trusts
    private SSLContext tlsContext() {
        try {
            KeyStore trusted = KeyStore.getInstance("PKCS12");
            trusted.load(null, null);
            for (Client client : clients.values()) {
                if (client.certificate() != null) {
                    trusted.setCertificateEntry(client.id(), client.certificate());
                }
            }
            if (trusted.size() == 0) {
                throw new IllegalStateException("The TLS endpoint trusts the certificates of the registered clients:"
                        + " register a client with a certificate first");
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance("PKIX");
            trust.init(trusted);
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            tlsCertificate = selfSigned(pair);
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(null, null);
            // the key store lives in memory for this endpoint alone: its password is made here and never kept
            char[] password = UUID.randomUUID().toString().toCharArray();
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            try {
                keyStore.setKeyEntry("tls", pair.getPrivate(), password, new Certificate[]{tlsCertificate});
                keys.init(keyStore, password);
            } finally {
                Arrays.fill(password, '\0');
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
            return context;
        } catch (GeneralSecurityException | IOException | OperatorCreationException e) {
            throw new IllegalStateException("The TLS endpoint of the issuer cannot start", e);
        }
    }

    private static X509Certificate selfSigned(KeyPair pair) throws OperatorCreationException, IOException,
            GeneralSecurityException {
        X500Name subject = new X500Name("CN=localhost");
        Instant now = Instant.now();
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject,
                BigInteger.valueOf(now.toEpochMilli()), Date.from(now.minus(Duration.ofDays(1))),
                Date.from(now.plus(Duration.ofDays(1))), subject, pair.getPublic());
        builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[]{
                new GeneralName(GeneralName.dNSName, "localhost"),
                new GeneralName(GeneralName.iPAddress, "127.0.0.1")}));
        return new JcaX509CertificateConverter().getCertificate(builder.build(
                new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
    }

    // the SHA-256 thumbprint of a certificate, as x5t#S256
    private static String thumbprint(X509Certificate certificate) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()))
                    .toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // the SHA-256 of a text, base64url: RFC 7636's S256 challenge of a verifier, and the ath of an access token
    private static String sha256(String text) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.US_ASCII))).toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // the left half of the SHA-256 of the access token, base64url (OpenID Connect Core 3.1.3.6)
    private static String atHash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return Base64URL.encode(Arrays.copyOf(digest, digest.length / 2)).toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static Map<String, String> form(String body) {
        Map<String, String> form = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                form.putIfAbsent(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
        }
        return form;
    }

    // a refresh token: its client, the grant it is of, and whether it was used
    private record RefreshGrant(String clientId, String family, boolean used) {
    }

    // a pushed authorization request
    private record Pushed(String clientId, String redirectUri, String state, String nonce, String challenge,
                          String scope, String acr, String jkt) {
    }

    // a code: its pushed request, and the grant of refresh tokens it starts
    private record Coded(Pushed pushed, String family) {
    }

    // what a grant gives: the client, and the refresh token it rotated to and the grant, and the pushed request of a
    // code
    private record Granted(Client client, String refreshToken, String family, Pushed asked) {
    }

    private record Verified(Client client, JWTClaimsSet claims) {
    }

    // a request of the TLS endpoint, as a simulated source reads it
    private record TlsExchange(LoopbackServer.Exchange exchange) implements SourceExchange {

        @Override
        public String method() {
            return exchange.method();
        }

        @Override
        public String target() {
            return exchange.target();
        }

        @Override
        public Map<String, List<String>> headers() {
            return exchange.headers();
        }

        @Override
        public byte[] body() {
            return exchange.body();
        }

        @Override
        public boolean closedByTheClient() {
            return false;
        }

        @Override
        public void answer(int status, Map<String, List<String>> headers, byte[] body) throws IOException {
            exchange.answer(status, headers, body);
        }

        @Override
        public OutputStream stream(int status, Map<String, List<String>> headers) throws IOException {
            return exchange.stream(status, headers);
        }

        @Override
        public void abort() {
            exchange.abort();
        }
    }

    // a refusal: its error code, its description and the headers of its answer
    private static final class Refusal extends Exception {

        private static final long serialVersionUID = 1L;

        private final String error;
        private final transient Map<String, String> headers;

        Refusal(String error, String description) {
            this(error, description, Map.of());
        }

        Refusal(String error, String description, Map<String, String> headers) {
            super(description, null, false, false);
            this.error = error;
            this.headers = headers;
        }

        @Override
        public String toString() {
            return error + ": " + getMessage();
        }
    }
}
