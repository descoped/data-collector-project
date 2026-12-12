package io.descoped.dc.collectors.confluence.simulator;

import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Atlassian's issuer, {@code https://auth.atlassian.com}, as far as a service account's OAuth 2.0 client credentials
 * (2LO) meets it, after Atlassian's published metadata (RFC 8414, {@code /.well-known/oauth-authorization-server},
 * served here as that file gives it) and the design's reading of the documentation of a service account's credential,
 * on the test kit's {@link OAuthIssuer}: {@code POST /oauth/token} takes {@code grant_type=client_credentials}, with the
 * client by HTTP Basic ({@code client_secret_basic}) or in the form ({@code client_secret_post}), the two the metadata
 * lists for a client with a secret, and answers {@code {"access_token", "expires_in": 3600, "token_type": "Bearer",
 * "scope"}}. A wrong secret gets 401 and another grant 400, each with an {@code {"error"}} body of RFC 6749. It serves
 * no OpenID discovery. The only client is {@value #CLIENT_ID} with the secret {@value #CLIENT_SECRET}, both made up. A
 * test can make the next token requests fail ({@link #answerNext}).
 * <p>
 * It is a simulated source of Atlassian's issuer ({@link #HOST}), which a case serves
 * ({@code SpecificationCase.serve}). One instance for each test.
 */
public final class AtlassianIssuer extends OAuthIssuer {

    /**
     * The issuer, as its metadata writes it, without a trailing slash: its origin.
     */
    public static final String HOST = "https://auth.atlassian.com";

    /**
     * The client of the service account's credential (made up).
     */
    public static final String CLIENT_ID = "sim-confluence-client";

    /**
     * Its secret (made up).
     */
    public static final String CLIENT_SECRET = "sim-confluence-secret";

    /**
     * The start of each access token the issuer gives, which a test looks for where no token may be.
     */
    public static final String TOKEN_PREFIX = "sim-atlassian-token";

    static final String TOKEN_PATH = "/oauth/token";
    static final String SCOPE = "read:space:confluence read:page:confluence read:attachment:confluence "
            + "read:comment:confluence readonly:content.attachment:confluence";
    static final String BEARER = "Bearer ";

    private final Queue<Integer> nextStatuses = new ConcurrentLinkedQueue<>();

    /**
     * The issuer, with its one client registered.
     */
    public AtlassianIssuer() {
        super(HOST, "", TOKEN_PATH, Discovery.RFC_8414);
        secretInForm(true);
        tokenPrefix(TOKEN_PREFIX);
        client(CLIENT_ID, CLIENT_SECRET);
        script(this::scripted);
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
     * Whether a request's {@code Authorization} header is a Bearer token this issuer gave.
     *
     * @param authorization the header, or {@code null}
     * @return {@code true} when it is
     */
    boolean gave(String authorization) {
        return authorization != null && authorization.startsWith(BEARER) && issued(authorization);
    }

    // a failure a test scripted, for the next token request
    private Answer scripted(Received request) {
        if (!TOKEN_PATH.equals(request.path()) || !"POST".equals(request.method())) {
            return null;
        }
        Integer status = nextStatuses.poll();
        return status == null ? null : json(status, Map.of("error", "temporarily_unavailable"));
    }

    /**
     * Atlassian's published metadata, field by field, in the order of its file.
     *
     * @return the metadata
     */
    @Override
    protected Map<String, Object> metadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("authorization_endpoint", HOST + "/authorize");
        metadata.put("client_id_metadata_document_supported", true);
        metadata.put("code_challenge_methods_supported", List.of("S256"));
        metadata.put("grant_types_supported", List.of("authorization_code", "client_credentials", "refresh_token",
                "urn:ietf:params:oauth:grant-type:token-revoke", "urn:ietf:params:oauth:grant-type:jwt-bearer",
                "urn:ietf:params:oauth:grant-type:token-exchange"));
        metadata.put("issuer", HOST);
        metadata.put("jwks_uri", HOST + "/.well-known/jwks.json");
        metadata.put("pushed_authorization_request_endpoint", HOST + "/oauth/par");
        metadata.put("response_types_supported", List.of("code", "token"));
        metadata.put("revocation_endpoint", HOST + "/oauth/revoke");
        metadata.put("token_endpoint", HOST + TOKEN_PATH);
        metadata.put("token_endpoint_auth_methods_supported", List.of("none", "client_secret_post",
                "client_secret_basic", "private_key_jwt"));
        return metadata;
    }

    /**
     * A token as Atlassian gives it: for an hour, with the scopes of the service account.
     *
     * @param clientId    the client
     * @param accessToken the token
     * @return the answer's fields
     */
    @Override
    protected Map<String, Object> token(String clientId, String accessToken) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("access_token", accessToken);
        answer.put("expires_in", 3600);
        answer.put("token_type", "Bearer");
        answer.put("scope", SCOPE);
        return answer;
    }

    /**
     * A refusal of RFC 6749: its {@code error} alone.
     *
     * @param status      the status
     * @param error       the error code
     * @param description what the refusal says, which Atlassian's answer does not carry
     * @return the answer's fields
     */
    @Override
    protected Map<String, Object> refusal(int status, String error, String description) {
        return Map.of("error", error);
    }
}
