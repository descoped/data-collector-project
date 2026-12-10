package io.descoped.dc.test.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.factories.DefaultJWSVerifierFactory;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.AsymmetricJWK;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.test.server.TestUriResolver;
import io.undertow.Undertow;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.SSLSessionInfo;
import io.undertow.util.HeaderValues;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.xnio.Options;
import org.xnio.SslClientAuthMode;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * An OAuth 2.0 authorization server a test scripts: one issuer, {@link #ISSUER}, on the test server's host mapping
 * ({@link #hostMapping}), for the logins of {@code auth 1}. It copies the standards a client of a machine API meets:
 * <ul>
 *     <li>its metadata, by RFC 8414 at {@code /.well-known/oauth-authorization-server} and by OpenID Connect Discovery
 *     at {@code /.well-known/openid-configuration}, and its JWKS at {@code /jwks}, each changeable by the test
 *     ({@link #metadata}, {@link #jwks});</li>
 *     <li>a token endpoint, {@code POST /token}, for the client credentials grant (RFC 6749 4.4) and the JWT bearer
 *     grant (RFC 7523 2.1);</li>
 *     <li>client authentication it checks: {@code client_secret_basic} (RFC 6749 2.3.1), {@code private_key_jwt}
 *     (RFC 7523 2.2: the algorithm in an allow-list, never {@code none} or an HMAC, the key by {@code kid} or the
 *     {@code x5c} certificate, {@code iss} and {@code sub} the client, {@code aud} the issuer exactly, the lifetime,
 *     a {@code jti} never seen before, and the {@code typ} a test asks for), and {@code tls_client_auth} (RFC 8705)
 *     on a TLS endpoint of its own ({@link #startTls}), which trusts the certificates of its registered clients
 *     only, and which the metadata names as its
 *     {@code mtls_endpoint_aliases} at {@link #MTLS};</li>
 *     <li>the refresh token grant (RFC 6749 6), the client authenticating as for client credentials, never none, with
 *     rotation and reuse detection (RFC 9700 4.14): a refresh token is good once, the answer gives a new one, and a
 *     refresh token used again revokes the grant, its refresh tokens and its access tokens ({@link #refreshToken},
 *     {@link #revoked});</li>
 *     <li>DPoP (RFC 9449) at the token endpoint: a proof it checks ({@code typ}, the algorithm, the public key and the
 *     signature, {@code htm}, {@code htu}, {@code iat}, a {@code jti} never seen before), required when a test asks
 *     ({@link #requireDpop}), with its nonce on demand ({@link #requireNonce}: {@code 400 use_dpop_nonce} and a new
 *     {@code DPoP-Nonce}); a token bound to the proof's key is of type {@code DPoP}, unless a test says otherwise
 *     ({@link #tokenType}); a resource checks a proof with {@link #proofRefusal} ({@code ath} and the key the token
 *     is bound to too);</li>
 *     <li>certificate-bound tokens (RFC 8705, {@link #bindTls}): a token issued at the TLS endpoint is bound to the
 *     client's certificate ({@code x5t#S256}), and a resource on the TLS endpoint ({@link #RESOURCE}, {@code GET
 *     /resource...}) answers only a request that carries it over TLS with that certificate;</li>
 *     <li>errors a test scripts ({@link #script}), headers of every answer ({@link #answerHeaders}), and a record of
 *     every request it got ({@link #requests}).</li>
 * </ul>
 * And the authorization code grant (RFC 6749 4.1) with a pushed authorization request (RFC 9126, {@code POST /par},
 * the client authenticating as for client credentials, a DPoP proof binding the code to its key) and PKCE
 * ({@code S256}, RFC 7636): {@link #authorize} is the person's approval at the authorization endpoint, which takes the
 * {@code request_uri} once and gives the redirect with a code, the state and {@code iss} (RFC 9207); the code is good
 * once, for the client, the redirect URI and the verifier of the pushed request; the answer has an ID token signed
 * with the provider's key when the scope has {@code openid} ({@link #idToken}, {@link #idTokenAlgorithm} spoil it), and
 * a refresh token unless a test says not ({@link #refreshWithCode}); {@link #redirect} spoils the redirect.
 * A clock skew of 10 seconds is allowed, as Maskinporten's.
 * <p>
 * A test may give the issuer another place ({@link #layout}: an issuer with a path, its token endpoint and JWKS
 * elsewhere on its host, RFC 8414's metadata or none), the audience it takes in what a client signs
 * ({@link #audience}: the issuer, or the token endpoint as RFC 7523 3 has it), and require the {@code x5t#S256} of a
 * certificate in an assertion's header ({@link #requireThumbprint}) and the {@code client_id} beside a client assertion
 * ({@link #requireClientId}), as an issuer of another shape does.
 */
public final class OAuthProvider implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "oauth";

    /**
     * The issuer identifier.
     */
    public static final String ISSUER = "https://issuer.test";

    /**
     * The origin of the endpoints of mutual TLS, the {@code mtls_endpoint_aliases} of the metadata.
     */
    public static final String MTLS = "https://mtls.issuer.test";

    /**
     * The origin of a resource on the TLS endpoint, for certificate-bound tokens.
     */
    public static final String RESOURCE = "https://api.issuer.test";

    /**
     * The grant type of the refresh token grant.
     */
    public static final String REFRESH_TOKEN = "refresh_token";

    /**
     * The algorithms FAPI 2.0 allows.
     */
    public static final Set<String> FAPI_ALGORITHMS = Set.of("PS256", "ES256", "EdDSA");

    /**
     * The grant type of the client credentials grant.
     */
    public static final String CLIENT_CREDENTIALS = "client_credentials";

    /**
     * The grant type of the JWT bearer grant.
     */
    public static final String JWT_BEARER = "urn:ietf:params:oauth:grant-type:jwt-bearer";

    /**
     * The client assertion type of {@code private_key_jwt}.
     */
    public static final String ASSERTION_TYPE = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";

    /**
     * The algorithms the provider takes by default.
     */
    public static final Set<String> ALGORITHMS = Set.of("RS256", "RS384", "RS512", "PS256", "ES256", "EdDSA");

    /**
     * How long an assertion holds at most by default, from {@code iat} to {@code exp}.
     */
    public static final Duration MAX_LIFETIME = Duration.ofSeconds(120);

    /**
     * Where the issuer is: its issuer identifier, its token endpoint and its JWKS, each an absolute URL on the issuer's
     * host, and whether it serves RFC 8414's metadata (at {@code /.well-known/oauth-authorization-server} and the
     * issuer's path) besides OpenID Connect's (at the issuer and {@code /.well-known/openid-configuration}). The pushed
     * authorization request and authorization endpoints stay at {@code /par} and {@link #AUTHORIZE} of the host.
     *
     * @param issuer  the issuer identifier
     * @param token   the token endpoint
     * @param jwks    the JWKS
     * @param rfc8414 whether RFC 8414's metadata is served
     */
    public record Layout(String issuer, String token, String jwks, boolean rfc8414) {

        /**
         * Creates the layout.
         *
         * @param issuer  the issuer identifier
         * @param token   the token endpoint
         * @param jwks    the JWKS
         * @param rfc8414 whether RFC 8414's metadata is served
         * @throws NullPointerException     if a URL is {@code null}
         * @throws IllegalArgumentException if the token endpoint or the JWKS is on another origin than the issuer
         */
        public Layout {
            Objects.requireNonNull(issuer, "issuer");
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(jwks, "jwks");
            if (!token.startsWith(origin(issuer) + "/") || !jwks.startsWith(origin(issuer) + "/")) {
                throw new IllegalArgumentException("The token endpoint and the JWKS are on the issuer's origin");
            }
        }

        /**
         * The origin of the issuer, its scheme and host.
         *
         * @return the origin
         */
        public String origin() {
            return origin(issuer);
        }

        private static String origin(String url) {
            int slash = url.indexOf('/', url.indexOf("//") + 2);
            return slash < 0 ? url : url.substring(0, slash);
        }

        // the path of a URL of this layout, below the origin; the empty path for the origin itself
        private String path(String url) {
            return url.substring(origin().length());
        }
    }

    /**
     * The layout of {@link #ISSUER}: its metadata by both standards, the token endpoint at {@code /token} and the JWKS
     * at {@code /jwks}.
     */
    public static final Layout LAYOUT = new Layout(ISSUER, ISSUER + "/token", ISSUER + "/jwks", true);

    /**
     * The audience the provider takes in an assertion, a client's or a grant.
     */
    public enum Audience {

        /**
         * The issuer identifier, as RFC 7523bis has it; the default.
         */
        ISSUER,

        /**
         * The token endpoint, as RFC 7523 section 3 has it.
         */
        TOKEN_ENDPOINT
    }

    private static final long SKEW_SECONDS = 10;
    private static final long TOKEN_LIFETIME_SECONDS = 3600;
    /**
     * The grant type of the authorization code grant.
     */
    public static final String AUTHORIZATION_CODE = "authorization_code";

    /**
     * The path of the authorization endpoint, which the person's browser opens.
     */
    public static final String AUTHORIZE = "/authorize";

    private static final String TOKEN = "/token";
    private static final String PAR = "/par";
    private static final String INVALID_CLIENT = "invalid_client";
    private static final String INVALID_REQUEST = "invalid_request";
    private static final String INVALID_GRANT = "invalid_grant";
    private static final String BASIC = "Basic ";
    private static final String BEARER = "Bearer ";
    private static final String DPOP = "DPoP ";
    private static final String USE_DPOP_NONCE = "use_dpop_nonce";
    private static final String INVALID_DPOP_PROOF = "invalid_dpop_proof";
    private static final long PROOF_WINDOW_SECONDS = 60;
    // the order the metadata lists the algorithms in
    private static final List<String> ALGORITHM_ORDER = List.of("RS256", "RS384", "RS512", "PS256", "ES256", "EdDSA");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final Map<String, Issued> tokens = new ConcurrentHashMap<>();
    private final Set<String> usedIds = ConcurrentHashMap.newKeySet();
    private final List<Received> requests = new CopyOnWriteArrayList<>();
    private final List<String> refusals = new CopyOnWriteArrayList<>();
    private final AtomicLong issuedCount = new AtomicLong();
    private final ECKey signingKey;
    private final AtomicReference<Function<Received, Answer>> script = new AtomicReference<>(_ -> null);
    private final AtomicReference<UnaryOperator<Map<String, Object>>> metadataChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<UnaryOperator<Map<String, Object>>> jwksChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<Set<String>> algorithms = new AtomicReference<>(ALGORITHMS);
    // the refresh tokens by value, the families of grants revoked, the jti of DPoP proofs seen
    private final Map<String, RefreshGrant> refreshTokens = new ConcurrentHashMap<>();
    private final Set<String> revokedFamilies = ConcurrentHashMap.newKeySet();
    private final Set<String> proofIds = ConcurrentHashMap.newKeySet();
    private final AtomicLong familyCount = new AtomicLong();
    private final AtomicBoolean rotate = new AtomicBoolean(true);
    private final AtomicReference<String> nextRefresh = new AtomicReference<>();
    private final AtomicBoolean dpopRequired = new AtomicBoolean();
    private final AtomicBoolean nonceRequired = new AtomicBoolean();
    private final AtomicReference<String> nonce = new AtomicReference<>();
    private final AtomicLong nonceCount = new AtomicLong();
    private final AtomicReference<String> forcedType = new AtomicReference<>();
    private final AtomicBoolean tlsBound = new AtomicBoolean();
    private final AtomicBoolean issuerOverTls = new AtomicBoolean();
    private final AtomicReference<Map<String, String>> extraHeaders = new AtomicReference<>(Map.of());
    // the pushed requests by request_uri, the codes, and how a test spoils the redirect and the ID token
    private final Map<String, Pushed> pushed = new ConcurrentHashMap<>();
    private final Map<String, Coded> codes = new ConcurrentHashMap<>();
    private final AtomicReference<UnaryOperator<String>> redirectChange = new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<UnaryOperator<Map<String, Object>>> idTokenChange =
            new AtomicReference<>(UnaryOperator.identity());
    private final AtomicReference<String> idTokenAlgorithm = new AtomicReference<>("ES256");
    private final AtomicBoolean refreshWithCode = new AtomicBoolean(true);
    private volatile String requiredType;
    private volatile Duration maxLifetime = MAX_LIFETIME;
    private volatile Layout layout = LAYOUT;
    private volatile Audience audience = Audience.ISSUER;
    private volatile boolean thumbprintRequired;
    private volatile boolean clientIdRequired;
    // the TLS endpoint, started when a test asks for it
    private Undertow tlsServer;
    private X509Certificate tlsCertificate;
    private volatile String tlsBase;

    OAuthProvider() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(Curve.P_256.toECParameterSpec());
            KeyPair pair = generator.generateKeyPair();
            signingKey = new ECKey.Builder(Curve.P_256, (ECPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                    .keyID("provider-1").build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A client the provider knows: its id and what it proves itself with.
     *
     * @param id          the client id
     * @param secret      its shared secret, for {@code client_secret_basic}, or {@code null}
     * @param keys        its public keys by key id, for assertions with a {@code kid}
     * @param certificate its certificate, for assertions with an {@code x5c} and for {@code tls_client_auth}, or
     *                    {@code null}
     */
    public record Client(String id, String secret, Map<String, PublicKey> keys, X509Certificate certificate) {

        /**
         * Creates the client; the keys are copied.
         *
         * @param id          the client id
         * @param secret      the shared secret, or {@code null}
         * @param keys        the public keys by key id
         * @param certificate the certificate, or {@code null}
         * @throws NullPointerException if the id or the keys are {@code null}
         */
        public Client {
            Objects.requireNonNull(id, "id");
            keys = Map.copyOf(keys);
        }

        /**
         * A client with a shared secret.
         *
         * @param id     the client id
         * @param secret the secret
         * @return the client
         */
        public static Client withSecret(String id, String secret) {
            return new Client(id, secret, Map.of(), null);
        }

        /**
         * A client with a registered key.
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
            return new Client(id, null, Map.of(), certificate);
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
     * A request the provider got.
     *
     * @param method      the method
     * @param path        the path below the issuer, such as {@code /token}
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
     * An answer a script gives.
     *
     * @param status  the status
     * @param headers the headers
     * @param body    the body
     */
    public record Answer(int status, Map<String, String> headers, String body) {

        /**
         * Creates the answer; the headers are copied.
         *
         * @param status  the status
         * @param headers the headers
         * @param body    the body
         */
        public Answer {
            headers = Map.copyOf(headers);
            Objects.requireNonNull(body, "body");
        }

        /**
         * A JSON answer.
         *
         * @param status the status
         * @param json   the body
         * @return the answer
         */
        public static Answer json(int status, String json) {
            return new Answer(status, Map.of("Content-Type", "application/json"), json);
        }

        /**
         * A redirect, {@code 302} with a {@code Location}.
         *
         * @param location where to
         * @return the answer
         */
        public static Answer redirect(String location) {
            return new Answer(302, Map.of("Location", location), "");
        }
    }

    /**
     * A token the provider issued.
     *
     * @param token    the access token
     * @param clientId the client it was issued to
     * @param scope    the scope asked for, or {@code null}
     * @param jkt      the thumbprint of the DPoP key it is bound to, or {@code null}
     * @param x5t      the thumbprint of the certificate it is bound to ({@code x5t#S256}), or {@code null}
     * @param family   the grant of refresh tokens it was issued by, or {@code null}
     */
    public record Issued(String token, String clientId, String scope, String jkt, String x5t, String family) {
    }

    // a refresh token: its client, the grant it is of, and whether it was used
    private record RefreshGrant(String clientId, String family, boolean used) {
    }

    // what a grant gives: the client, and the refresh token it rotated to and the grant, for the refresh token grant
    // a pushed authorization request, and its code
    private record Pushed(String clientId, String redirectUri, String state, String nonce, String challenge,
                         String scope, String acr, String jkt) {
    }

    private record Coded(Pushed pushed, String family) {
    }

    private record Granted(Client client, String refreshToken, String family, Pushed asked) {
    }

    /**
     * Serves the issuer itself on the TLS endpoint, as FAPI 2.0 requires: its metadata, its JWKS and its token endpoint
     * at {@link #ISSUER} over TLS, besides the mTLS alias and the resource; start the endpoint first. A client must
     * offer the certificate of a registered client in the handshake.
     *
     * @return the host mapping of the issuer, its mTLS alias and its resource to the TLS endpoint
     * @throws IllegalStateException when the TLS endpoint has not started
     */
    public synchronized String issuerOverTls() {
        if (tlsBase == null) {
            throw new IllegalStateException("The TLS endpoint has not started");
        }
        issuerOverTls.set(true);
        return ISSUER + "=" + tlsBase + ";" + MTLS + "=" + tlsBase + ";" + RESOURCE + "=" + tlsBase;
    }

    /**
     * The pairs of the host mapping setting that send the issuer here, and its mTLS aliases to the TLS endpoint when it
     * runs.
     *
     * @param testServer the test server
     * @return the pairs, joined with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer) {
        String issuer = ISSUER + "=" + Simulator.baseURL(testServer, NAME);
        String tls = Simulator.oauth().tlsBase;
        return tls == null ? issuer : issuer + ";" + MTLS + "=" + tls + ";" + RESOURCE + "=" + tls;
    }

    /**
     * Registers a client, in place of one of the same id.
     *
     * @param client the client
     */
    public void client(Client client) {
        clients.put(client.id(), client);
    }

    /**
     * Changes the metadata served: the change is given the metadata as the provider and the changes before it make
     * it, and gives what is served, until {@link #reset()}.
     *
     * @param change the change
     */
    public void metadata(UnaryOperator<Map<String, Object>> change) {
        add(metadataChange, change);
    }

    /**
     * Changes the JWKS served, as {@link #metadata} changes the metadata.
     *
     * @param change the change
     */
    public void jwks(UnaryOperator<Map<String, Object>> change) {
        add(jwksChange, change);
    }

    // one more change after the ones there are
    private static void add(AtomicReference<UnaryOperator<Map<String, Object>>> changes,
                            UnaryOperator<Map<String, Object>> change) {
        Objects.requireNonNull(change, "change");
        changes.updateAndGet(before -> served -> change.apply(before.apply(served)));
    }

    /**
     * The algorithms of the assertions the provider takes; {@code none} and an HMAC never.
     *
     * @param taken the algorithms, such as {@code PS256}
     */
    public void algorithms(Set<String> taken) {
        algorithms.set(Set.copyOf(taken));
    }

    /**
     * Requires the {@code typ} of every assertion to be this one, as {@code client-authentication+jwt}.
     *
     * @param type the type, or {@code null} for any
     */
    public void requireType(String type) {
        requiredType = type;
    }

    /**
     * Puts the issuer at another place, until {@link #reset()}; the test server's host mapping must send its origin
     * here ({@link Simulator#hostMapping(TestUriResolver, String, String)} with {@link #NAME}).
     *
     * @param layout the layout
     */
    public void layout(Layout layout) {
        this.layout = Objects.requireNonNull(layout, "layout");
    }

    /**
     * The issuer identifier, of the layout.
     *
     * @return the issuer
     */
    public String issuer() {
        return layout.issuer();
    }

    /**
     * The token endpoint, of the layout.
     *
     * @return the token endpoint
     */
    public String tokenEndpoint() {
        return layout.token();
    }

    /**
     * The audience the provider takes in every assertion, a client's and a JWT bearer grant, until {@link #reset()}:
     * it refuses any other.
     *
     * @param taken the audience
     */
    public void audience(Audience taken) {
        audience = Objects.requireNonNull(taken, "taken");
    }

    /**
     * Requires an assertion whose key is a client's certificate to name it by its SHA-256 thumbprint,
     * {@code x5t#S256}, in its header, beside or without {@code x5c}. A thumbprint that is not the client's
     * certificate's is refused whether or not it is required.
     *
     * @param required whether it is required
     */
    public void requireThumbprint(boolean required) {
        thumbprintRequired = required;
    }

    /**
     * Requires the {@code client_id} in the form beside a client assertion (RFC 7521 4.2 makes it optional). One that
     * is not the assertion's client is refused whether or not it is required.
     *
     * @param required whether it is required
     */
    public void requireClientId(boolean required) {
        clientIdRequired = required;
    }

    /**
     * The longest an assertion may hold, from {@code iat} to {@code exp}.
     *
     * @param lifetime the lifetime
     */
    public void maxLifetime(Duration lifetime) {
        maxLifetime = Objects.requireNonNull(lifetime, "lifetime");
    }

    /**
     * Answers requests before the provider does: the script gives an answer, or {@code null} to let the provider
     * answer.
     *
     * @param answer the script
     */
    public void script(Function<Received, Answer> answer) {
        script.set(Objects.requireNonNull(answer, "answer"));
    }

    /**
     * The requests got since the last {@link #reset}, in order.
     *
     * @return the requests
     */
    public List<Received> requests() {
        return List.copyOf(requests);
    }

    /**
     * The {@code error_description} of each refusal since the last {@link #reset}, in order.
     *
     * @return the descriptions
     */
    public List<String> refusals() {
        return List.copyOf(refusals);
    }

    /**
     * The token in an {@code Authorization: Bearer} header, when the provider issued it.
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
        Issued issued = tokens.get(token);
        return issued == null || issued.family() != null && revokedFamilies.contains(issued.family())
                ? Optional.empty() : Optional.of(issued);
    }

    /**
     * Whether an {@code Authorization} header holds a token the provider issued.
     *
     * @param authorization the header's value, or {@code null}
     * @return {@code true} when it does
     */
    public boolean issued(String authorization) {
        return tokenOf(authorization).isPresent();
    }

    /**
     * Gives a client a refresh token, of a grant of its own, as a person's approval earlier would have.
     *
     * @param clientId the client
     * @param token    the refresh token
     */
    public void refreshToken(String clientId, String token) {
        refreshTokens.put(token, new RefreshGrant(clientId, "grant-" + familyCount.incrementAndGet(), false));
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
     */
    public void rotate(boolean rotates) {
        rotate.set(rotates);
    }

    /**
     * The value of the refresh token the next rotation gives, once, in place of one the provider makes.
     *
     * @param value the value
     */
    public void nextRefreshToken(String value) {
        nextRefresh.set(value);
    }

    /**
     * Requires a DPoP proof with every token request.
     *
     * @param required whether it does
     */
    public void requireDpop(boolean required) {
        dpopRequired.set(required);
    }

    /**
     * Requires the provider's nonce in every DPoP proof to the token endpoint: a proof without the current one is
     * answered {@code 400 use_dpop_nonce} with a new nonce in {@code DPoP-Nonce}.
     *
     * @param required whether it does
     */
    public void requireNonce(boolean required) {
        nonceRequired.set(required);
    }

    /**
     * The {@code token_type} of every token answer, in place of the provider's ({@code DPoP} for a token bound to a
     * proof's key, else {@code Bearer}).
     *
     * @param type the type, or {@code null} for the provider's
     */
    public void tokenType(String type) {
        forcedType.set(type);
    }

    /**
     * Binds the tokens issued at the TLS endpoint to the client's certificate, and says so in the metadata
     * ({@code tls_client_certificate_bound_access_tokens}).
     *
     * @param bound whether it does
     */
    public void bindTls(boolean bound) {
        tlsBound.set(bound);
    }

    /**
     * Headers of every answer the provider gives, a {@code Date} among them.
     *
     * @param headers the headers
     */
    public void answerHeaders(Map<String, String> headers) {
        extraHeaders.set(Map.copyOf(headers));
    }

    /**
     * The person's approval at the authorization endpoint: the URL the browser opened, with the client id and the
     * {@code request_uri} of a pushed request, which is taken once; the redirect it gives, with a new code, the state
     * and {@code iss}, as a test spoils it ({@link #redirect}).
     *
     * @param authorization the URL of the authorization endpoint the browser opened
     * @return the redirect, or empty when the request_uri is not one the provider holds for the client
     */
    public Optional<String> authorize(java.net.URI authorization) {
        Map<String, String> query = form(authorization.getRawQuery() == null ? "" : authorization.getRawQuery());
        String uri = query.get("request_uri");
        Pushed asked = uri == null ? null : pushed.remove(uri);
        if (asked == null || !asked.clientId().equals(query.get("client_id"))) {
            refusals.add("the request_uri is not one the provider holds for the client");
            return Optional.empty();
        }
        String code = "code-" + issuedCount.incrementAndGet();
        codes.put(code, new Coded(asked, "family-" + familyCount.incrementAndGet()));
        String redirect = asked.redirectUri() + (asked.redirectUri().contains("?") ? "&" : "?") + "code="
                + encode(code) + "&state=" + encode(asked.state()) + "&iss=" + encode(issuer());
        return Optional.of(redirectChange.get().apply(redirect));
    }

    /**
     * Spoils the redirect of the authorization endpoint, as a test asks: another state, another {@code iss}, none.
     *
     * @param change what the redirect becomes
     */
    public void redirect(UnaryOperator<String> change) {
        redirectChange.set(change);
    }

    /**
     * Changes the claims of the ID tokens the provider signs, as a test asks.
     *
     * @param change what the claims become
     */
    public void idToken(UnaryOperator<Map<String, Object>> change) {
        idTokenChange.set(change);
    }

    /**
     * The algorithm of the ID tokens: {@code ES256} with the provider's key, as by default, or {@code HS256} with a
     * secret, or {@code none}, unsigned, as a broken issuer would.
     *
     * @param algorithm the algorithm
     */
    public void idTokenAlgorithm(String algorithm) {
        idTokenAlgorithm.set(algorithm);
    }

    /**
     * Whether the answer to a code has a refresh token, as by default.
     *
     * @param gives whether it has one
     */
    public void refreshWithCode(boolean gives) {
        refreshWithCode.set(gives);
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
            return Optional.of("the token is not one the provider issued");
        }
        try {
            String jkt = proof(proof, method, url, issued.token(), null);
            return jkt.equals(issued.jkt()) ? Optional.empty()
                    : Optional.of("the token is not bound to the proof's key");
        } catch (Refusal refusal) {
            return Optional.of(refusal.getMessage());
        }
    }

    /**
     * Forgets the clients, the tokens, the used {@code jti}s, the record and the scripts, and serves the metadata and
     * the JWKS at the place of {@link #ISSUER}, and takes the algorithms, the types, the lifetime, the audience, and an
     * assertion without a thumbprint or a client id, as at the start. The TLS endpoint keeps running.
     */
    public void reset() {
        clients.clear();
        tokens.clear();
        usedIds.clear();
        requests.clear();
        refusals.clear();
        script.set(_ -> null);
        metadataChange.set(UnaryOperator.identity());
        jwksChange.set(UnaryOperator.identity());
        algorithms.set(ALGORITHMS);
        requiredType = null;
        maxLifetime = MAX_LIFETIME;
        layout = LAYOUT;
        audience = Audience.ISSUER;
        thumbprintRequired = false;
        clientIdRequired = false;
        refreshTokens.clear();
        revokedFamilies.clear();
        proofIds.clear();
        rotate.set(true);
        nextRefresh.set(null);
        dpopRequired.set(false);
        nonceRequired.set(false);
        nonce.set(null);
        nonceCount.set(0);
        forcedType.set(null);
        tlsBound.set(false);
        issuerOverTls.set(false);
        extraHeaders.set(Map.of());
        pushed.clear();
        codes.clear();
        redirectChange.set(UnaryOperator.identity());
        idTokenChange.set(UnaryOperator.identity());
        idTokenAlgorithm.set("ES256");
        refreshWithCode.set(true);
    }

    /**
     * Starts the TLS endpoint, unless it runs: an HTTPS listener on localhost that requires the client's certificate,
     * with a self-signed certificate for {@code localhost} and {@code 127.0.0.1} ({@link #tlsCertificate}). The
     * handshake trusts the certificates of the clients registered when it starts, and nothing else: each is a trust
     * anchor of the PKIX trust manager, so a certificate the provider was not given is refused in the handshake. The
     * provider then checks that the certificate is the client's. Register the clients first.
     *
     * @return its base URL, {@code https://localhost:<port>}
     * @throws IllegalStateException when no registered client has a certificate
     */
    public synchronized String startTls() {
        if (tlsServer != null) {
            return tlsBase;
        }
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
            Undertow server = Undertow.builder()
                    .addHttpsListener(0, "localhost", context)
                    .setSocketOption(Options.SSL_CLIENT_AUTH_MODE, SslClientAuthMode.REQUIRED)
                    .setHandler(this::handleTls)
                    .build();
            server.start();
            int port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
            tlsServer = server;
            tlsBase = "https://localhost:" + port;
            return tlsBase;
        } catch (GeneralSecurityException | IOException | OperatorCreationException e) {
            throw new IllegalStateException("The TLS endpoint of the OAuth provider could not start", e);
        }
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
            tlsServer.stop();
            tlsServer = null;
            tlsBase = null;
            tlsCertificate = null;
        }
    }

    private static X509Certificate selfSigned(KeyPair pair) throws OperatorCreationException, IOException,
            GeneralSecurityException {
        X500Name subject = new X500Name("CN=localhost");
        Instant now = Instant.now();
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject, BigInteger.valueOf(now.toEpochMilli()),
                Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(1))), subject,
                pair.getPublic());
        builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[]{
                new GeneralName(GeneralName.dNSName, "localhost"),
                new GeneralName(GeneralName.iPAddress, "127.0.0.1")}));
        return new JcaX509CertificateConverter().getCertificate(builder.build(
                new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
    }

    private void handleTls(HttpServerExchange exchange) throws IOException {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this::handleTls);
            return;
        }
        exchange.startBlocking();
        SimulatorController.date(exchange);
        handle(exchange, exchange.getRequestPath(), true);
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        handle(exchange, path, false);
    }

    private void handle(HttpServerExchange exchange, String path, boolean tls) throws IOException {
        String body = new String(exchange.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        X509Certificate peer = tls ? peer(exchange) : null;
        Received request = new Received(exchange.getRequestMethod().toString(), path, headers(exchange), body,
                form(body), tls, peer == null ? null : peer.getSubjectX500Principal().getName());
        requests.add(request);
        Answer scripted = script.get().apply(request);
        extraHeaders.get().forEach((name, value) -> exchange.getResponseHeaders().put(HttpString.tryFromString(name),
                value));
        if (scripted != null) {
            send(exchange, scripted);
            return;
        }
        send(exchange, answer(request, peer));
    }

    private Answer answer(Received request, X509Certificate peer) {
        boolean get = "GET".equals(request.method());
        String path = request.path();
        boolean issuer = !request.tls() || issuerOverTls.get();
        Layout at = layout;
        String issuerPath = at.path(at.issuer());
        if (get && issuer && ((at.rfc8414() && path.equals("/.well-known/oauth-authorization-server" + issuerPath))
                || path.equals(issuerPath + "/.well-known/openid-configuration"))) {
            return json(200, metadataChange.get().apply(metadataServed()));
        }
        if (get && issuer && path.equals("/.well-known/oauth-authorization-server" + issuerPath)) {
            // a layout without RFC 8414's metadata: its absence is the issuer's answer, not a client's mistake
            return Answer.json(404, "{}");
        }
        if (get && issuer && path.equals(at.path(at.jwks()))) {
            return json(200, jwksChange.get().apply(new LinkedHashMap<>(Map.of("keys", List.of(signingKey.toPublicJWK()
                    .toJSONObject())))));
        }
        boolean token = path.equals(at.path(at.token())) || request.tls() && path.equals(TOKEN);
        if ((token || path.equals(PAR)) && "POST".equals(request.method())) {
            try {
                return path.equals(PAR) ? par(request, peer) : token(request, peer);
            } catch (Refusal refusal) {
                if (!USE_DPOP_NONCE.equals(refusal.error)) {
                    // asking for its nonce is how the provider gives it, not a refusal of the client
                    refusals.add(refusal.getMessage());
                }
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("error", refusal.error);
                error.put("error_description", refusal.getMessage());
                Answer answer = json(INVALID_CLIENT.equals(refusal.error) ? 401 : 400, error);
                Map<String, String> headers = new LinkedHashMap<>(answer.headers());
                headers.putAll(refusal.headers);
                return new Answer(answer.status(), headers, answer.body());
            }
        }
        if (get && request.tls() && path.startsWith("/resource")) {
            return resource(request, peer);
        }
        refusals.add("no endpoint at " + request.line());
        return Answer.json(404, "{}");
    }

    private Map<String, Object> metadataServed() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        Layout at = layout;
        metadata.put("issuer", at.issuer());
        metadata.put("token_endpoint", at.token());
        metadata.put("jwks_uri", at.jwks());
        metadata.put("authorization_endpoint", at.origin() + AUTHORIZE);
        metadata.put("pushed_authorization_request_endpoint", at.origin() + PAR);
        metadata.put("response_types_supported", List.of("code"));
        metadata.put("code_challenge_methods_supported", List.of("S256"));
        metadata.put("authorization_response_iss_parameter_supported", true);
        metadata.put("id_token_signing_alg_values_supported", List.of("ES256"));
        metadata.put("grant_types_supported",
                List.of(CLIENT_CREDENTIALS, JWT_BEARER, REFRESH_TOKEN, AUTHORIZATION_CODE));
        metadata.put("token_endpoint_auth_methods_supported",
                List.of("client_secret_basic", "private_key_jwt", "tls_client_auth"));
        Set<String> taken = algorithms.get();
        metadata.put("token_endpoint_auth_signing_alg_values_supported", ALGORITHM_ORDER.stream()
                .filter(taken::contains).toList());
        metadata.put("dpop_signing_alg_values_supported", List.of("ES256", "PS256"));
        metadata.put("tls_client_certificate_bound_access_tokens", tlsBound.get());
        if (tlsBase != null) {
            metadata.put("mtls_endpoint_aliases", Map.of("token_endpoint", MTLS + TOKEN,
                    "pushed_authorization_request_endpoint", MTLS + PAR));
        }
        return metadata;
    }

    // the grants: each takes the request and gives the client the token is issued to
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
                    + " is not one the provider takes");
        };
        String token = "oauth-token-" + issuedCount.incrementAndGet();
        String scope = granted.asked() != null ? granted.asked().scope() : request.form("scope");
        String x5t = tlsBound.get() && peer != null ? thumbprint(peer) : null;
        tokens.put(token, new Issued(token, granted.client().id(), scope, jkt, x5t, granted.family()));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("access_token", token);
        String type = forcedType.get();
        answer.put("token_type", type != null ? type : jkt != null ? "DPoP" : "Bearer");
        answer.put("expires_in", TOKEN_LIFETIME_SECONDS);
        if (scope != null) {
            answer.put("scope", scope);
        }
        if (granted.refreshToken() != null) {
            answer.put("refresh_token", granted.refreshToken());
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
            throw new Refusal(INVALID_GRANT, "the code is not one the provider gave, or was used");
        }
        Pushed asked = coded.pushed();
        if (!asked.clientId().equals(client.id())) {
            throw new Refusal(INVALID_GRANT, "the code is another client's");
        }
        if (!asked.redirectUri().equals(request.form("redirect_uri"))) {
            throw new Refusal(INVALID_GRANT, "redirect_uri is not the pushed request's");
        }
        String verifier = request.form("code_verifier");
        if (verifier == null || !s256(verifier).equals(asked.challenge())) {
            throw new Refusal(INVALID_GRANT, "the code_verifier is not the code_challenge's");
        }
        if (asked.jkt() != null && !asked.jkt().equals(jkt)) {
            throw new Refusal(INVALID_GRANT, "the code is bound to another DPoP key");
        }
        String refresh = null;
        if (refreshWithCode.get()) {
            refresh = "refresh-" + issuedCount.incrementAndGet();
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
            return switch (idTokenAlgorithm.get()) {
                case "none" -> new com.nimbusds.jwt.PlainJWT(set).serialize();
                case "HS256" -> {
                    SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                            .keyID(signingKey.getKeyID()).build(), set);
                    signed.sign(new com.nimbusds.jose.crypto.MACSigner(new byte[32]));
                    yield signed.serialize();
                }
                default -> {
                    SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256)
                            .keyID(signingKey.getKeyID()).build(), set);
                    signed.sign(new com.nimbusds.jose.crypto.ECDSASigner(signingKey));
                    yield signed.serialize();
                }
            };
        } catch (ParseException | JOSEException e) {
            throw new Refusal("server_error", "the ID token cannot be made: " + e.getClass().getSimpleName());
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

    // RFC 7636 4.2: the S256 challenge of a verifier
    private static String s256(String verifier) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII))).toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String text) {
        return java.net.URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    // RFC 9449 5: the proof of a token request, required when the provider requires it, with its nonce; gives the
    // thumbprint of the proof's key, or null without a proof
    private String tokenProof(Received request) throws Refusal {
        String proof = request.header("DPoP");
        if (proof == null) {
            if (dpopRequired.get()) {
                throw new Refusal(INVALID_DPOP_PROOF, "a DPoP proof is required");
            }
            return null;
        }
        return proof(proof, request.method(), (request.tls() && !issuerOverTls.get() ? MTLS : layout.origin()) + request.path(), null,
                nonceRequired.get() ? nonce : null);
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
        if (token != null && !ath(token).equals(claims.getClaim("ath"))) {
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
        if (!rotate.get()) {
            return new Granted(client, null, grant.family(), null);
        }
        refreshTokens.put(token, new RefreshGrant(grant.clientId(), grant.family(), true));
        String next = nextRefresh.getAndSet(null);
        String rotated = next != null ? next : "refresh-" + issuedCount.incrementAndGet();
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

    // the SHA-256 thumbprint of a certificate, as x5t#S256
    private static String thumbprint(X509Certificate certificate) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()))
                    .toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // the hash of an access token a proof binds it with
    private static String ath(String token) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII))).toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // RFC 6749 4.4: the client authenticates by exactly one method
    private Client clientCredentials(Received request, X509Certificate peer) throws Refusal {
        if (request.form("client_secret") != null) {
            throw new Refusal(INVALID_REQUEST, "client_secret_post is not taken");
        }
        String authorization = request.header("Authorization");
        boolean basic = authorization != null && authorization.startsWith(BASIC);
        boolean assertion = request.form("client_assertion") != null || request.form("client_assertion_type") != null;
        if (basic && assertion) {
            throw new Refusal(INVALID_REQUEST, "more than one client authentication");
        }
        if (basic) {
            return clientSecretBasic(authorization);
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
        String id = URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8);
        String secret = URLDecoder.decode(decoded.substring(colon + 1), StandardCharsets.UTF_8);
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

    private record Verified(Client client, JWTClaimsSet claims) {
    }

    // the checks of a client assertion and of a JWT grant: the algorithm, the type, the key, the signature, then the
    // claims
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
        if (JWSAlgorithm.Family.HMAC_SHA.contains(header.getAlgorithm()) || !algorithms.get().contains(alg)) {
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
        return new Verified(client, claims);
    }

    // the key of the client the header names: its kid, or its certificate by x5t#S256 or as the first of x5c, which
    // must both name it when both are there
    private PublicKey key(JWSHeader header, Client client, String error) throws Refusal {
        if (header.getKeyID() != null) {
            PublicKey key = client.keys().get(header.getKeyID());
            if (key == null) {
                throw new Refusal(error, "the kid " + header.getKeyID() + " is not a key of " + client.id());
            }
            return key;
        }
        Base64URL named = header.getX509CertSHA256Thumbprint();
        if (named == null && thumbprintRequired) {
            throw new Refusal(error, "x5t#S256 is missing");
        }
        if (named != null && (client.certificate() == null
                || !named.toString().equals(thumbprint(client.certificate())))) {
            throw new Refusal(error, "the x5t#S256 is not the thumbprint of the certificate of " + client.id());
        }
        List<Base64> chain = header.getX509CertChain();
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
        String taken = audience == Audience.TOKEN_ENDPOINT ? layout.token() : layout.issuer();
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

    private static X509Certificate peer(HttpServerExchange exchange) {
        SSLSessionInfo session = exchange.getConnection().getSslSessionInfo();
        if (session == null) {
            return null;
        }
        try {
            Certificate[] chain = session.getPeerCertificates();
            return chain == null || chain.length == 0 ? null : (X509Certificate) chain[0];
        } catch (Exception _) {
            // no certificate was given
            return null;
        }
    }

    private static Map<String, List<String>> headers(HttpServerExchange exchange) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (HeaderValues values : exchange.getRequestHeaders()) {
            headers.put(values.getHeaderName().toString(), List.copyOf(values));
        }
        return Collections.unmodifiableMap(headers);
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
        return Collections.unmodifiableMap(form);
    }

    private static Answer json(int status, Object body) {
        try {
            return Answer.json(status, MAPPER.writeValueAsString(body));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(HttpServerExchange exchange, Answer answer) {
        exchange.setStatusCode(answer.status());
        answer.headers().forEach((name, value) -> exchange.getResponseHeaders().put(HttpString.tryFromString(name),
                value));
        if (!answer.headers().keySet().stream().map(name -> name.toLowerCase(Locale.ROOT)).toList()
                .contains("content-type") && !answer.body().isEmpty()) {
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
        }
        exchange.getResponseSender().send(answer.body());
    }

    // a refusal: its error code and its description
    static final class Refusal extends Exception {

        private static final long serialVersionUID = 1L;

        final String error;
        final transient Map<String, String> headers;

        Refusal(String error, String description) {
            this(error, description, Map.of());
        }

        Refusal(String error, String description, Map<String, String> headers) {
            super(description, null, false, false);
            this.error = error;
            this.headers = headers;
        }

        // kept in the list of refusals as it is
        @Override
        public String toString() {
            return error + ": " + getMessage();
        }
    }
}
