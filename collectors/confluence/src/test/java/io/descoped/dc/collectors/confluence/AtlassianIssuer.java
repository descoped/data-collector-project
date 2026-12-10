package io.descoped.dc.collectors.confluence;

import io.descoped.dc.test.simulator.Documents;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Atlassian's issuer, {@code https://auth.atlassian.com}, as far as a service account's OAuth 2.0 client credentials
 * (2LO) meets it, after Atlassian's published metadata (RFC 8414, {@code /.well-known/oauth-authorization-server},
 * served here as that file gives it) and the design's reading of the documentation of a service account's credential:
 * {@code POST /oauth/token} takes {@code grant_type=client_credentials}, with the client by HTTP Basic
 * ({@code client_secret_basic}) or in the form ({@code client_secret_post}), the two the metadata lists for a client
 * with a secret, and answers {@code {"access_token", "expires_in": 3600, "token_type": "Bearer", "scope"}}. A wrong
 * secret gets 401 and another grant 400, each with an {@code {"error"}} body of RFC 6749. The only client is
 * {@value #CLIENT_ID} with the secret {@value #CLIENT_SECRET}, both made up. A test can make the next token requests
 * fail ({@link #answerNext}).
 */
public final class AtlassianIssuer implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "atlassian-auth";

    /**
     * The issuer, as its metadata writes it, without a trailing slash.
     */
    public static final String ISSUER = "https://auth.atlassian.com";

    /**
     * The client of the service account's credential (made up).
     */
    public static final String CLIENT_ID = "sim-confluence-client";

    /**
     * Its secret (made up).
     */
    public static final String CLIENT_SECRET = "sim-confluence-secret";

    static final String METADATA_PATH = "/.well-known/oauth-authorization-server";
    static final String TOKEN_PATH = "/oauth/token";
    static final String SCOPE = "read:space:confluence read:page:confluence read:attachment:confluence "
            + "read:comment:confluence readonly:content.attachment:confluence";

    // Atlassian's published file, field by field
    static final String METADATA = """
            {"authorization_endpoint":"https://auth.atlassian.com/authorize","client_id_metadata_document_supported":true,\
            "code_challenge_methods_supported":["S256"],"grant_types_supported":["authorization_code","client_credentials",\
            "refresh_token","urn:ietf:params:oauth:grant-type:token-revoke","urn:ietf:params:oauth:grant-type:jwt-bearer",\
            "urn:ietf:params:oauth:grant-type:token-exchange"],"issuer":"https://auth.atlassian.com",\
            "jwks_uri":"https://auth.atlassian.com/.well-known/jwks.json",\
            "pushed_authorization_request_endpoint":"https://auth.atlassian.com/oauth/par","response_types_supported":["code","token"],\
            "revocation_endpoint":"https://auth.atlassian.com/oauth/revoke","token_endpoint":"https://auth.atlassian.com/oauth/token",\
            "token_endpoint_auth_methods_supported":["none","client_secret_post","client_secret_basic","private_key_jwt"]}""";

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final Set<String> tokens = ConcurrentHashMap.newKeySet();
    private final Queue<Integer> nextStatuses = new ConcurrentLinkedQueue<>();
    private final AtomicInteger issued = new AtomicInteger();

    AtlassianIssuer() {
    }

    /**
     * The requests since the last {@link #reset}, each as its method and path, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * How many tokens the endpoint has given since the last {@link #reset}.
     *
     * @return the count
     */
    public int issued() {
        return issued.get();
    }

    /**
     * Whether a token is one this issuer gave.
     *
     * @param token the access token
     * @return {@code true} when it is
     */
    boolean issuedToken(String token) {
        return tokens.contains(token);
    }

    /**
     * Answers the next token requests with a status of failure, before it reads them.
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
     * Forgets the requests and the tokens it gave.
     */
    public void reset() {
        requests.clear();
        tokens.clear();
        nextStatuses.clear();
        issued.set(0);
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toString();
        requests.add(method + " " + path);
        if (METADATA_PATH.equals(path) && "GET".equals(method)) {
            Documents.send(exchange, 200, Documents.JSON, METADATA);
        } else if (TOKEN_PATH.equals(path) && "POST".equals(method)) {
            token(exchange);
        } else {
            Documents.send(exchange, 404, Documents.TEXT, "");
        }
    }

    private void token(HttpServerExchange exchange) throws IOException {
        Integer scripted = nextStatuses.poll();
        if (scripted != null) {
            Documents.send(exchange, scripted, Documents.JSON, "{\"error\":\"temporarily_unavailable\"}");
            return;
        }
        exchange.startBlocking();
        Map<String, List<String>> form = Documents.query(new String(exchange.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        String id = Documents.first(form, "client_id");
        String secret = Documents.first(form, "client_secret");
        String authorization = exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Basic ")) {
            String[] pair = new String(Base64.getDecoder().decode(authorization.substring("Basic ".length())), StandardCharsets.UTF_8).split(":", 2);
            if (pair.length == 2) {
                id = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
                secret = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            }
        }
        if (!"client_credentials".equals(Documents.first(form, "grant_type"))) {
            error(exchange, 400, "unsupported_grant_type");
        } else if (!CLIENT_ID.equals(id) || !CLIENT_SECRET.equals(secret)) {
            exchange.getResponseHeaders().put(Headers.WWW_AUTHENTICATE, "Basic realm=\"" + ISSUER + "\"");
            error(exchange, 401, "invalid_client");
        } else {
            String token = "sim-atlassian-token-" + issued.incrementAndGet();
            tokens.add(token);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("access_token", token);
            answer.put("expires_in", 3600);
            answer.put("token_type", "Bearer");
            answer.put("scope", SCOPE);
            Documents.send(exchange, 200, Documents.JSON, Documents.toJson(answer));
        }
    }

    private static void error(HttpServerExchange exchange, int status, String error) {
        Documents.send(exchange, status, Documents.JSON, Documents.toJson(Map.of("error", error)));
    }
}
