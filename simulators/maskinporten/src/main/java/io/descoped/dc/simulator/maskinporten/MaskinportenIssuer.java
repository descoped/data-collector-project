package io.descoped.dc.simulator.maskinporten;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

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
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Maskinporten, after Digdir's public documentation of the JWT grant, the token and the metadata (docs.digdir.no,
 * Maskinporten: "JWT grant", "Token" and "Well-known"), in its two environments, {@code https://maskinporten.no/} and
 * {@code https://test.maskinporten.no/}: a simulated source of both origins ({@link #origins()}), which a case of the
 * test kit serves ({@code SpecificationCase.serve}), each request telling the environment it is for by its origin.
 * The old {@code ver2.maskinporten.no} is no origin of it, so a case refuses a request to it; any other path, the old
 * {@code /token/v1/token} among them, gets 404, and the refusal is kept.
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
 * <p>
 * One instance for each test: what it saw is its own.
 */
public final class MaskinportenIssuer implements SimulatedSource {

    /**
     * The hosts of Maskinporten's environments, production and test.
     */
    public static final List<String> ENVIRONMENTS = List.of("maskinporten.no", "test.maskinporten.no");

    /**
     * The grant type of a JWT grant (RFC 7523), the one Maskinporten takes.
     */
    public static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer";

    static final String SCOPE = "scope";
    static final String INVALID_GRANT = "invalid_grant";
    static final String METADATA = "/.well-known/oauth-authorization-server";
    // the claims Digdir lists for a JWT grant; any other is refused
    static final Set<String> CLAIMS = Set.of("aud", "iss", "iat", "exp", "jti", SCOPE, "resource", "consumer_org",
            "pid", "authorization_details");
    static final Map<String, String> ALGORITHMS = Map.of("RS256", "SHA256withRSA", "RS384", "SHA384withRSA",
            "RS512", "SHA512withRSA");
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
    private final Queue<Integer> nextStatuses = new ConcurrentLinkedQueue<>();

    /**
     * Both environments, which have seen nothing yet.
     */
    public MaskinportenIssuer() {
        // what it sees is its own
    }

    /**
     * The origins of both environments.
     *
     * @return {@code https://maskinporten.no} and {@code https://test.maskinporten.no}
     */
    @Override
    public List<String> origins() {
        return ENVIRONMENTS.stream().map(host -> "https://" + host).toList();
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
     * The grants accepted, in order.
     *
     * @return the grants
     */
    public List<Grant> grants() {
        return List.copyOf(grants);
    }

    /**
     * The reasons given for the requests refused, in order.
     *
     * @return the error descriptions
     */
    public List<String> refusals() {
        return List.copyOf(refusals);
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
     * The {@code jti} of the assertion of every token request, in order, whatever it was answered; the text
     * {@code null} for one that is not a JWT.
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

    /**
     * Answers a request to one of the environments, which its origin tells.
     *
     * @param exchange the request and where its answer goes
     * @throws IOException when the answer cannot be written
     */
    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String origin = exchange.origin();
        String host = origin == null ? null : origin.substring(origin.indexOf("://") + 3);
        if (host == null || !ENVIRONMENTS.contains(host)) {
            notFound(exchange, "the origin " + origin + " is not Maskinporten's");
            return;
        }
        String issuer = issuer(host);
        String target = exchange.target();
        String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
        if (path.equals(METADATA) && "GET".equals(exchange.method())) {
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
        if (!path.equals("/token")) {
            notFound(exchange, "no endpoint at " + path + " of " + issuer);
            return;
        }
        if (!"POST".equals(exchange.method())) {
            exchange.answer(405, Map.of(), new byte[0]);
            return;
        }
        token(exchange, issuer, form(new String(exchange.body(), StandardCharsets.UTF_8)));
    }

    private void token(SourceExchange exchange, String issuer, Map<String, String> form) throws IOException {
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
    private void notFound(SourceExchange exchange, String reason) throws IOException {
        refusals.add(reason);
        exchange.answer(404, Map.of(), new byte[0]);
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
        if (!(header.get("x5c") instanceof List<?> chain) || chain.isEmpty()
                || !(chain.getFirst() instanceof String first)) {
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
            throw new Refusal(INVALID_GRANT, "the x5c certificate or the signature is invalid: "
                    + e.getClass().getSimpleName());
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

    static String token(String clientId, String scope) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((clientId + " " + scope).getBytes(StandardCharsets.UTF_8));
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

    static void json(SourceExchange exchange, int status, Object body) throws IOException {
        exchange.answer(status, Map.of("Content-Type", List.of("application/json")),
                MAPPER.writeValueAsBytes(body));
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
