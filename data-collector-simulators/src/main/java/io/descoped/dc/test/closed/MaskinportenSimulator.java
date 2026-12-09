package io.descoped.dc.test.closed;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.Simulator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestUriResolver;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Maskinporten, after Digdir's public documentation of the JWT grant, the token and the metadata (docs.digdir.no,
 * Maskinporten: "JWT grant", "Token" and "Well-known"), in its two environments, {@code https://maskinporten.no/} and
 * {@code https://test.maskinporten.no/}. Each is mapped to a path of its own ({@link #hostMapping}), so the simulator
 * knows which environment a request is for; any other host, the old {@code ver2.maskinporten.no} among them, and any
 * other path, the old {@code /token/v1/token} among them, gets 404, and the refusal is kept.
 * <p>
 * An environment serves its metadata (RFC 8414) at {@code GET /.well-known/oauth-authorization-server}: its
 * {@code issuer}, and its {@code token_endpoint}, the issuer and {@code token}. It takes {@code POST /token} with the
 * form {@code grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=<JWT>} and checks the grant as
 * documented: algorithm RS256, RS384 or RS512; a certificate chain in {@code x5c} whose first certificate is valid now
 * and verifies the signature; {@code aud} the environment's issuer, exactly; {@code iss}, {@code scope}, {@code iat},
 * {@code exp} and {@code jti} present, and a {@code jti} not used before; at most 120 seconds from {@code iat} to
 * {@code exp}, and not expired; and no claim Digdir does not list ("Any claim not listed causes a 400 Bad request with
 * Invalid assertion"). It does not know the client, so any valid certificate is accepted. An accepted grant gets
 * {@code {"access_token", "token_type": "Bearer", "expires_in": 120, "scope"}}, with a token made from the client id
 * and the scope, so the same grant gives the same token; a refused one gets 400 with
 * {@code {"error", "error_description"}}. Other simulated sources check their bearer token with {@link #scopeOf}.
 */
public final class MaskinportenSimulator implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "maskinporten";

    static final String SCOPE = "scope";
    static final String INVALID_GRANT = "invalid_grant";
    static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    /**
     * The hosts of Maskinporten's environments, production and test.
     */
    public static final List<String> ENVIRONMENTS = List.of("maskinporten.no", "test.maskinporten.no");
    static final String METADATA = "/.well-known/oauth-authorization-server";
    // the claims Digdir lists for a JWT grant; any other is refused
    static final Set<String> CLAIMS = Set.of("aud", "iss", "iat", "exp", "jti", SCOPE, "resource", "consumer_org", "pid",
            "authorization_details");
    static final Map<String, String> ALGORITHMS = Map.of("RS256", "SHA256withRSA", "RS384", "SHA384withRSA", "RS512", "SHA512withRSA");
    static final long MAX_LIFETIME_SECONDS = 120;
    static final long CLOCK_SKEW_SECONDS = 10;
    static final long TOKEN_LIFETIME_SECONDS = 120;

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    /**
     * A grant the endpoint accepted: the decoded JWT header and claims.
     *
     * @param header the JOSE header
     * @param claims the claims
     */
    public record Grant(Map<String, Object> header, Map<String, Object> claims) {
    }

    private final List<Grant> grants = new CopyOnWriteArrayList<>();
    private final List<String> refusals = new CopyOnWriteArrayList<>();
    private final Map<String, String> scopeByToken = new ConcurrentHashMap<>();
    private final Set<String> usedIds = ConcurrentHashMap.newKeySet();
    private final List<String> assertionIds = new CopyOnWriteArrayList<>();
    private final java.util.Queue<Integer> nextStatuses = new ConcurrentLinkedQueue<>();

    MaskinportenSimulator() {
    }

    /**
     * The pairs of the host mapping setting that send both environments of Maskinporten here, each to a path of its
     * own.
     *
     * @param testServer the test server
     * @return the pairs, joined with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer) {
        return String.join(";", ENVIRONMENTS.stream().map(host -> "https://" + host + "="
                + Simulator.baseURL(testServer, NAME) + "/" + host).toList());
    }

    /**
     * The issuer of an environment.
     *
     * @param host the host of the environment
     * @return the issuer, {@code https://<host>/}
     */
    public static String issuer(String host) {
        return "https://" + host + "/";
    }

    /**
     * The grants accepted since the last {@link #reset}, in order.
     *
     * @return the grants
     */
    public List<Grant> grants() {
        return List.copyOf(grants);
    }

    /**
     * The reasons given for the grants refused since the last {@link #reset}, in order.
     *
     * @return the error descriptions
     */
    public List<String> refusals() {
        return List.copyOf(refusals);
    }

    /**
     * Forgets the grants, refusals and tokens.
     */
    public void reset() {
        grants.clear();
        refusals.clear();
        scopeByToken.clear();
        usedIds.clear();
        assertionIds.clear();
        nextStatuses.clear();
    }

    /**
     * Answers the next token requests with a status of failure, as an endpoint that is down for a while does, before
     * it reads their grants: {@code {"error": "temporarily_unavailable"}}.
     *
     * @param status the status, such as 503
     * @param times  how many token requests get it
     */
    public void answerNext(int status, int times) {
        for (int i = 0; i < times; i++) {
            nextStatuses.add(status);
        }
    }

    /**
     * The {@code jti} of the assertion of every token request since the last {@link #reset}, in order, whatever it was
     * answered; the text {@code null} for one that is not a JWT.
     *
     * @return the ids
     */
    public List<String> assertionIds() {
        return List.copyOf(assertionIds);
    }

    /**
     * Takes a token as if this endpoint had issued it with the scope, for the tests of a source alone.
     *
     * @param token the token
     * @param scope its scope
     */
    public void issue(String token, String scope) {
        scopeByToken.put(token, scope);
    }

    /**
     * The scope of the access token in an {@code Authorization} header.
     *
     * @param authorization the header's value, or null
     * @return the scope the token was issued with, or empty when the header holds no token this endpoint issued
     */
    public Optional<String> scopeOf(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return Optional.empty();
        }
        return Optional.ofNullable(scopeByToken.get(authorization.substring("Bearer ".length()).trim()));
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        int slash = path.indexOf('/', 1);
        String host = slash < 0 ? path.substring(Math.min(1, path.length())) : path.substring(1, slash);
        String rest = slash < 0 ? "/" : path.substring(slash);
        if (!ENVIRONMENTS.contains(host)) {
            notFound(exchange, "the host " + host + " is not Maskinporten's");
            return;
        }
        String issuer = issuer(host);
        if (rest.equals(METADATA) && "GET".equals(exchange.getRequestMethod().toString())) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("issuer", issuer);
            metadata.put("token_endpoint", issuer + "token");
            metadata.put("jwks_uri", issuer + "jwk");
            metadata.put("grant_types_supported", List.of(GRANT_TYPE));
            metadata.put("token_endpoint_auth_methods_supported", List.of("private_key_jwt"));
            metadata.put("token_endpoint_auth_signing_alg_values_supported", List.of("RS256", "RS384", "RS512"));
            json(exchange, 200, metadata);
            return;
        }
        if (!rest.equals("/token")) {
            notFound(exchange, "no endpoint at " + rest + " of " + issuer);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod().toString())) {
            exchange.setStatusCode(405);
            exchange.getResponseSender().send("");
            return;
        }
        Map<String, String> form = form(new String(exchange.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        try {
            if (!GRANT_TYPE.equals(form.get("grant_type"))) {
                throw new Refusal("unsupported_grant_type", "grant_type must be " + GRANT_TYPE);
            }
            String assertion = form.get("assertion");
            if (assertion == null || assertion.isEmpty()) {
                throw new Refusal("invalid_request", "assertion is missing");
            }
            assertionIds.add(String.valueOf(assertionId(assertion)));
            Integer down = nextStatuses.poll();
            if (down != null) {
                json(exchange, down, Map.of("error", "temporarily_unavailable"));
                return;
            }
            Grant grant = verify(assertion, System.currentTimeMillis() / 1000, issuer);
            if (!usedIds.add((String) grant.claims().get("jti"))) {
                throw new Refusal(INVALID_GRANT, "jti has been used before");
            }
            grants.add(grant);
            String clientId = (String) grant.claims().get("iss");
            String scope = (String) grant.claims().get(SCOPE);
            String token = token(clientId, scope);
            scopeByToken.put(token, scope);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("access_token", token);
            body.put("token_type", "Bearer");
            body.put("expires_in", TOKEN_LIFETIME_SECONDS);
            body.put(SCOPE, scope);
            json(exchange, 200, body);
        } catch (Refusal refusal) {
            refusals.add(refusal.getMessage());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", refusal.error);
            body.put("error_description", refusal.getMessage());
            json(exchange, 400, body);
        }
    }

    // a 404, whose reason is kept with the refusals
    private void notFound(HttpServerExchange exchange, String reason) {
        refusals.add(reason);
        exchange.setStatusCode(404);
        exchange.getResponseSender().send("");
    }

    // the jti of an assertion, read without a check, or null
    private static Object assertionId(String assertion) {
        String[] parts = assertion.split("\\.", -1);
        try {
            return parts.length == 3 ? decode(parts[1]).get("jti") : null;
        } catch (Refusal _) {
            return null;
        }
    }

    static Grant verify(String assertion, long now, String issuer) throws Refusal {
        String[] parts = assertion.split("\\.", -1);
        if (parts.length != 3) {
            throw new Refusal(INVALID_GRANT, "the assertion is not a signed JWT");
        }
        Map<String, Object> header = decode(parts[0]);
        Map<String, Object> claims = decode(parts[1]);
        verifySignature(header, parts);
        verifyClaims(claims, now, issuer);
        return new Grant(header, claims);
    }

    static void verifySignature(Map<String, Object> header, String[] parts) throws Refusal {
        String algorithm = ALGORITHMS.get(String.valueOf(header.get("alg")));
        if (algorithm == null) {
            throw new Refusal(INVALID_GRANT, "alg must be RS256, RS384 or RS512");
        }
        if (!(header.get("x5c") instanceof List<?> chain) || chain.isEmpty() || !(chain.getFirst() instanceof String first)) {
            throw new Refusal(INVALID_GRANT, "x5c with the client's certificate is missing");
        }
        try {
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(first)));
            certificate.checkValidity();
            Signature signature = Signature.getInstance(algorithm);
            signature.initVerify(certificate.getPublicKey());
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                throw new Refusal(INVALID_GRANT, "the signature does not verify with the x5c certificate");
            }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new Refusal(INVALID_GRANT, "the x5c certificate or the signature is invalid: " + e.getClass().getSimpleName());
        }
    }

    static void verifyClaims(Map<String, Object> claims, long now, String issuer) throws Refusal {
        Object audience = claims.get("aud");
        if (audience instanceof List<?> list && list.size() == 1) {
            audience = list.getFirst();
        }
        if (!issuer.equals(String.valueOf(audience))) {
            throw new Refusal(INVALID_GRANT, "aud must be " + issuer);
        }
        for (String claim : claims.keySet()) {
            if (!CLAIMS.contains(claim)) {
                throw new Refusal(INVALID_GRANT, "Invalid assertion: the claim " + claim + " is not one Maskinporten"
                        + " takes");
            }
        }
        for (String claim : List.of("iss", SCOPE, "jti")) {
            if (!(claims.get(claim) instanceof String value) || value.isBlank()) {
                throw new Refusal(INVALID_GRANT, claim + " is missing");
            }
        }
        if (!(claims.get("iat") instanceof Number issuedAt) || !(claims.get("exp") instanceof Number expiresAt)) {
            throw new Refusal(INVALID_GRANT, "iat and exp are required");
        }
        if (expiresAt.longValue() - issuedAt.longValue() > MAX_LIFETIME_SECONDS) {
            throw new Refusal(INVALID_GRANT, "exp is more than " + MAX_LIFETIME_SECONDS + " seconds after iat");
        }
        if (expiresAt.longValue() <= now - CLOCK_SKEW_SECONDS || issuedAt.longValue() > now + CLOCK_SKEW_SECONDS) {
            throw new Refusal(INVALID_GRANT, "the grant is expired or issued in the future");
        }
    }

    static Map<String, Object> decode(String part) throws Refusal {
        try {
            return MAPPER.readValue(Base64.getUrlDecoder().decode(part), MAP);
        } catch (IOException | IllegalArgumentException _) {
            throw new Refusal(INVALID_GRANT, "the assertion is not a JWT");
        }
    }

    static String token(String issuer, String scope) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((issuer + " " + scope).getBytes(StandardCharsets.UTF_8));
            return "simulated-maskinporten-" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, String> form(String body) {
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

    static void json(HttpServerExchange exchange, int status, Object body) throws IOException {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(MAPPER.writeValueAsString(body));
    }

    static final class Refusal extends Exception {

        private static final long serialVersionUID = 1L;

        final String error;

        Refusal(String error, String description) {
            super(description, null, false, false);
            this.error = error;
        }
    }
}
