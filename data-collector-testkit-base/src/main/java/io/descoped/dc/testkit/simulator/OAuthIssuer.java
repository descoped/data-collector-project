package io.descoped.dc.testkit.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An OAuth 2.0 issuer for a test, which a scripted source answers for: the issuer's metadata, by RFC 8414 or by OpenID
 * Connect discovery, and the client credentials grant at its token endpoint (RFC 6749 4.4), for a client that proves
 * itself with a client secret (HTTP Basic, RFC 6749 2.3.1, or in the form) or with a key ({@code private_key_jwt}, RFC
 * 7523 2.2: a client assertion signed with the client's key, whose {@code iss} and {@code sub} are the client id, whose
 * audience is the issuer, or the token endpoint when the issuer is told so, and which lives at most two minutes and is
 * used once). It gives a Bearer token for an hour, and refuses with RFC 6749's errors.
 * It is a simulated source of its origin, which a case serves on a host of its own:
 * <pre>{@code
 * OAuthIssuer issuer = new OAuthIssuer("https://login.example.test", "/tenant")
 *         .client("dc-collector", "the secret").clientKey("dc-signer", key.publicKey());
 * engineCase.serve(issuer).bindIssuers("client-secret", issuer.issuer());
 * }</pre>
 * A test may also answer its requests from a scripted source of its own, beside another source's:
 * {@code issuer.serves(request) ? issuer.answer(request) : api.answer(request)}. A second issuer on another host, for
 * a second login, is then told apart by its paths, so the two have different paths ({@code /a} and {@code /b}); its
 * tokens are told apart by their prefix ({@link #tokenPrefix(String)}).
 * A simulator of a particular issuer builds on it: its paths, the fields of its metadata ({@link #metadata()}), the
 * form of its errors ({@link #refusal(int, String, String)}), what more it checks of a request
 * ({@link #check(String, Map)}) and its token's answer ({@link #token(String, String)}).
 */
public class OAuthIssuer implements SimulatedSource {

    /** How a client asserts itself with a key: RFC 7523's type. */
    public static final String JWT_BEARER = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";

    /** How the issuer's metadata is found. */
    public enum Discovery {
        /** RFC 8414: {@code /.well-known/oauth-authorization-server} between the host and the issuer's path. */
        RFC_8414,
        /** OpenID Connect: {@code /.well-known/openid-configuration} after the issuer; RFC 8414's path is a 404. */
        OPENID
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {
    };
    private static final String CLIENT_CREDENTIALS = "client_credentials";
    private static final long LONGEST_ASSERTION_SECONDS = 120;
    private static final long SKEW_SECONDS = 5;
    private static final int LIFETIME_SECONDS = 3600;

    private final String origin;
    private final String path;
    private final String tokenPath;
    private final Discovery discovery;
    private final Map<String, String> secrets = new LinkedHashMap<>();
    private final Map<String, PublicKey> keys = new LinkedHashMap<>();
    private final List<String> refusals = new ArrayList<>();
    private final List<Map<String, Object>> assertions = new ArrayList<>();
    private final Set<String> usedIds = new HashSet<>();
    private final AtomicInteger issued = new AtomicInteger();
    private final List<String> tokens = new ArrayList<>();
    private boolean tokenEndpointAudience;
    private String tokenPrefix = "access-token";
    // what serves the issuer's requests as a simulated source: its answers, and their headers
    private final ScriptedSource served = new ScriptedSource();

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
     * An issuer at a path of an origin, with its token endpoint's path and how its metadata is found.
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
        served.script(this::answer);
        served.answerHeaders(this::headers);
    }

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
     * Answers a request for the issuer's origin: its metadata and its token endpoint, {@code 404} for another path.
     *
     * @param exchange the request and where its answer goes
     * @throws IOException when the answer cannot be written
     */
    @Override
    public void serve(SourceExchange exchange) throws IOException {
        served.serve(exchange);
    }

    /**
     * Registers a client that proves itself with a client secret.
     *
     * @param clientId the client id
     * @param secret   its client secret
     * @return this issuer
     */
    public synchronized OAuthIssuer client(String clientId, String secret) {
        secrets.put(Objects.requireNonNull(clientId, "clientId"), Objects.requireNonNull(secret, "secret"));
        return this;
    }

    /**
     * Registers a client that proves itself with a key: its assertions are checked with the public key.
     *
     * @param clientId the client id
     * @param key      the public key of its private key, such as a {@link TestKey}'s
     * @return this issuer
     */
    public synchronized OAuthIssuer clientKey(String clientId, PublicKey key) {
        keys.put(Objects.requireNonNull(clientId, "clientId"), Objects.requireNonNull(key, "key"));
        return this;
    }

    /**
     * Takes the token endpoint as the audience of a client assertion instead of the issuer, as RFC 7523 first had it
     * (a text's {@code audience token endpoint}).
     *
     * @return this issuer
     */
    public synchronized OAuthIssuer tokenEndpointAudience() {
        this.tokenEndpointAudience = true;
        return this;
    }

    /**
     * Gives its tokens as {@code <prefix>-<n>} in place of {@code access-token-<n>}, so a test with two issuers, on two
     * hosts, tells their tokens apart where they are sent.
     *
     * @param prefix the prefix, such as {@code graph-token}
     * @return this issuer
     */
    public synchronized OAuthIssuer tokenPrefix(String prefix) {
        this.tokenPrefix = Objects.requireNonNull(prefix, "prefix");
        return this;
    }

    /**
     * The tokens the issuer has given, in order: a test asserts where each went, and where none did.
     *
     * @return the tokens
     */
    public synchronized List<String> tokens() {
        return List.copyOf(tokens);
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
     * How many tokens the issuer has given.
     *
     * @return the number
     */
    public int issued() {
        return issued.get();
    }

    /**
     * Why the issuer refused a token request, each as its error code, in order.
     *
     * @return the refusals
     */
    public synchronized List<String> refusals() {
        return List.copyOf(refusals);
    }

    /**
     * The header and the claims of each client assertion the issuer took, in order, so a test can read what the client
     * signed: each a map of {@code header} and {@code claims}.
     *
     * @return the assertions
     */
    public synchronized List<Map<String, Object>> assertions() {
        return List.copyOf(assertions);
    }

    /**
     * Whether a request is one of the issuer's: its metadata, at either place, or its token endpoint.
     *
     * @param request the request
     * @return whether the issuer answers it
     */
    public boolean serves(Received request) {
        String asked = request.path();
        return asked.equals(rfc8414Path()) || asked.equals(openIdPath()) || asked.equals(tokenPath);
    }

    /**
     * The issuer's answer.
     *
     * @param request a request it {@link #serves(Received)}
     * @return the answer
     */
    public synchronized Answer answer(Received request) {
        String asked = request.path();
        boolean get = "GET".equals(request.method());
        String metadataPath = discovery == Discovery.RFC_8414 ? rfc8414Path() : openIdPath();
        if (get && asked.equals(metadataPath)) {
            return json(200, metadata());
        }
        if ("POST".equals(request.method()) && asked.equals(tokenPath)) {
            return token(request);
        }
        return json(404, Map.of("error", "not_found"));
    }

    /**
     * The headers of the issuer's answers: its own clock's {@code Date}, and no caching of a token.
     *
     * @param request the request
     * @return the headers
     */
    public Map<String, String> headers(Received request) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC)));
        headers.put("Cache-Control", "no-store");
        headers.put("Pragma", "no-cache");
        return headers;
    }

    /**
     * The issuer's metadata, the fields a login reads, in order. A simulator of a particular issuer adds its own.
     *
     * @return the metadata
     */
    protected Map<String, Object> metadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("issuer", issuer());
        metadata.put("token_endpoint", tokenEndpoint());
        metadata.put("token_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post",
                "private_key_jwt"));
        metadata.put("token_endpoint_auth_signing_alg_values_supported", List.of("ES256", "PS256", "RS256",
                "EdDSA"));
        metadata.put("grant_types_supported", List.of(CLIENT_CREDENTIALS));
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
     * The answer that gives a token.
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
     * Refuses a token request: counts the refusal and answers with {@link #refusal(int, String, String)}.
     *
     * @param status      the status
     * @param error       the error code
     * @param description the description
     * @return the answer
     */
    protected final Answer refuse(int status, String error, String description) {
        synchronized (this) {
            refusals.add(error);
        }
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

    private String rfc8414Path() {
        return "/.well-known/oauth-authorization-server" + path;
    }

    private String openIdPath() {
        return path + "/.well-known/openid-configuration";
    }

    private Answer token(Received request) {
        Map<String, String> form = form(request.bodyText());
        String[] basic = basic(request.header("Authorization"));
        String clientId;
        if (form.containsKey("client_assertion") || form.containsKey("client_assertion_type")) {
            Object proven = assertion(form);
            if (proven instanceof Answer refused) {
                return refused;
            }
            clientId = (String) proven;
        } else {
            clientId = basic != null ? basic[0] : form.get("client_id");
            String secret = basic != null ? basic[1] : form.get("client_secret");
            if (clientId == null || !secrets.containsKey(clientId)) {
                return refuse(401, "invalid_client", "The client is not known");
            }
            if (!secrets.get(clientId).equals(secret)) {
                return refuse(401, "invalid_client", "The client secret is wrong");
            }
        }
        if (!CLIENT_CREDENTIALS.equals(form.get("grant_type"))) {
            return refuse(400, "unsupported_grant_type", "The grant is not taken");
        }
        Optional<Answer> refused = check(clientId, form);
        if (refused.isPresent()) {
            return refused.get();
        }
        String token = tokenPrefix + "-" + issued.incrementAndGet();
        tokens.add(token);
        return json(200, token(clientId, token));
    }

    // a client assertion's client, or a refusal
    private Object assertion(Map<String, String> form) {
        if (!JWT_BEARER.equals(form.get("client_assertion_type"))) {
            return refuse(400, "invalid_request", "The client assertion type is not RFC 7523's");
        }
        String[] parts = String.valueOf(form.get("client_assertion")).split("\\.", -1);
        if (parts.length != 3) {
            return refuse(401, "invalid_client", "The client assertion is not a signed JWT");
        }
        JsonNode header;
        JsonNode claims;
        try {
            header = JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
            claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        } catch (IOException | IllegalArgumentException _) {
            return refuse(401, "invalid_client", "The client assertion is not a signed JWT");
        }
        String clientId = claims.path("iss").asText(null);
        PublicKey key = clientId == null ? null : keys.get(clientId);
        if (key == null || !clientId.equals(claims.path("sub").asText(null))) {
            return refuse(401, "invalid_client", "The client is not known");
        }
        if (form.containsKey("client_id") && !clientId.equals(form.get("client_id"))) {
            return refuse(401, "invalid_client", "The client id beside the assertion is another");
        }
        byte[] signed = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        byte[] signature;
        try {
            signature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException _) {
            return refuse(401, "invalid_client", "The signature is not Base64url");
        }
        if (!TestKey.verifies(key, header.path("alg").asText(null), signed, signature)) {
            return refuse(401, "invalid_client", "The signature does not hold");
        }
        String audience = tokenEndpointAudience ? tokenEndpoint() : issuer();
        JsonNode aud = claims.path("aud");
        boolean heard = aud.isTextual() ? aud.asText().equals(audience)
                : aud.isArray() && aud.size() == 1 && aud.get(0).asText().equals(audience);
        if (!heard) {
            return refuse(401, "invalid_client", "The audience is not " + audience);
        }
        long now = Instant.now().getEpochSecond();
        long expires = claims.path("exp").asLong(0);
        long issuedAt = claims.path("iat").asLong(now);
        if (expires <= now - SKEW_SECONDS || issuedAt > now + SKEW_SECONDS
                || expires - issuedAt > LONGEST_ASSERTION_SECONDS) {
            return refuse(401, "invalid_client", "The assertion is out of its time");
        }
        String id = claims.path("jti").asText(null);
        if (id == null || !usedIds.add(id)) {
            return refuse(401, "invalid_client", "The assertion's jti is missing or used");
        }
        Map<String, Object> taken = new LinkedHashMap<>();
        taken.put("header", JSON.convertValue(header, FIELDS));
        taken.put("claims", JSON.convertValue(claims, FIELDS));
        assertions.add(taken);
        return clientId;
    }

    // RFC 6749 2.3.1: Basic, the client id and the secret each form-encoded; null when the header is not Basic
    private static String[] basic(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException _) {
            return null;
        }
        int colon = decoded.indexOf(':');
        if (colon < 0) {
            return null;
        }
        return new String[]{URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8),
                URLDecoder.decode(decoded.substring(colon + 1), StandardCharsets.UTF_8)};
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
}
