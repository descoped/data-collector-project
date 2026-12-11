package io.descoped.dc.connector.sharepoint.simulator;

import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.security.PublicKey;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The login of one tenant of Microsoft Entra ID, as a SharePoint collector's app meets it, written from Microsoft's
 * public documentation of the identity platform's v2.0 endpoints (OpenID Connect discovery and the client credentials
 * flow) and nothing else, on the test kit's {@link OAuthIssuer}:
 * <ul>
 * <li>{@code GET /{tenant}/v2.0/.well-known/openid-configuration}, the tenant's metadata, whose issuer is
 * {@code https://login.microsoftonline.com/{tenant}/v2.0}; Entra serves no metadata of RFC 8414, so
 * {@code GET /.well-known/oauth-authorization-server/{tenant}/v2.0} is {@code 404};</li>
 * <li>{@code POST /{tenant}/oauth2/v2.0/token}, the client credentials grant of an app with a client secret, given as
 * HTTP Basic (RFC 6749 2.3.1) or in the form, or with a key's assertion ({@code private_key_jwt}), for the scope
 * {@code https://graph.microsoft.com/.default} or, for a SharePoint host the test names ({@link #sharePoint}), that
 * host's {@code https://{host}.sharepoint.com/.default}: a Bearer token for an hour, or the error and the
 * {@code AADSTS} code Entra gives.</li>
 * </ul>
 * Entra gives a token for a scope whatever the app proved itself with; what the resource takes of it is the
 * resource's: Microsoft's documentation says SharePoint's REST API takes an app-only token only when the app proved
 * itself with a certificate ("all other options are blocked by SharePoint Online and will result in an Access Denied
 * message"), which the simulator keeps as {@link #sharePointToken(String)}: a token for a SharePoint scope that an
 * assertion proved. A test's key is a key and not a certificate, so what it can tell apart is a client assertion
 * from a client secret, not the certificate's thumbprint ({@code x5t#S256}).
 * Its paths start with the tenant's id or {@code /.well-known}, which a tenant's Graph and files never do, so a test
 * answers both from one scripted source: {@link #serves(Received)} says which requests are the issuer's.
 */
public final class EntraIssuer extends OAuthIssuer {

    /**
     * The origin of Entra's login.
     */
    public static final String HOST = "https://login.microsoftonline.com";

    /**
     * The scope of an app's own access to Microsoft Graph.
     */
    public static final String GRAPH_SCOPE = "https://graph.microsoft.com/.default";

    private static final int LIFETIME_SECONDS = 3599;

    private final String tenant;
    private final Set<String> sharePointScopes = new LinkedHashSet<>();
    // what each token was given for: its scope, and whether an assertion proved the app
    private final Map<String, Boolean> proofs = new HashMap<>();
    private final Map<String, String> scopes = new HashMap<>();
    private String scope;
    private boolean proven;

    /**
     * An issuer of one tenant, with no app registered.
     *
     * @param tenant the tenant's id, a GUID
     */
    public EntraIssuer(String tenant) {
        super(HOST, "/" + Objects.requireNonNull(tenant, "tenant") + "/v2.0", "/" + tenant + "/oauth2/v2.0/token",
                Discovery.OPENID);
        this.tenant = tenant;
    }

    /**
     * Registers an app and its client secret.
     *
     * @param clientId the app's client id
     * @param secret   its client secret
     * @return this issuer
     */
    @Override
    public EntraIssuer client(String clientId, String secret) {
        super.client(clientId, secret);
        return this;
    }

    /**
     * Registers an app that proves itself with a key, which stands for the certificate Entra registers.
     *
     * @param clientId the app's client id
     * @param key      the public key of its private key
     * @return this issuer
     */
    @Override
    public EntraIssuer clientKey(String clientId, PublicKey key) {
        super.clientKey(clientId, key);
        return this;
    }

    /**
     * Takes the token endpoint as the audience of an assertion, which Microsoft's documentation of certificate
     * credentials gives.
     *
     * @return this issuer
     */
    @Override
    public EntraIssuer tokenEndpointAudience() {
        super.tokenEndpointAudience();
        return this;
    }

    /**
     * Gives tokens for a SharePoint host's resource.
     *
     * @param origin the host's origin, such as {@code https://contoso.sharepoint.com}
     * @return this issuer
     */
    public synchronized EntraIssuer sharePoint(String origin) {
        sharePointScopes.add(origin + "/.default");
        return this;
    }

    /**
     * Whether a token is one Microsoft Graph takes: given for Graph's scope.
     *
     * @param token the token
     * @return whether Graph takes it
     */
    public synchronized boolean graphToken(String token) {
        return GRAPH_SCOPE.equals(scopes.get(token));
    }

    /**
     * Whether a token is one SharePoint's REST API takes: given for a SharePoint host's scope to an app that proved
     * itself with an assertion of its key, which stands for the certificate.
     *
     * @param token the token
     * @return whether SharePoint takes it
     */
    public synchronized boolean sharePointToken(String token) {
        return sharePointScopes.contains(scopes.get(token)) && Boolean.TRUE.equals(proofs.get(token));
    }

    /**
     * Whether a request is one of the issuer's: its path starts with the tenant's id or {@code /.well-known}.
     *
     * @param request the request
     * @return whether the issuer answers it
     */
    @Override
    public boolean serves(Received request) {
        String path = request.path();
        return path.startsWith("/" + tenant + "/") || path.startsWith("/.well-known/");
    }

    // an app's access to Graph or to a SharePoint host, and no other scope
    @Override
    protected Optional<Answer> check(String clientId, Map<String, String> form) {
        String asked = form.get("scope");
        if (!GRAPH_SCOPE.equals(asked) && !sharePointScopes.contains(asked)) {
            return Optional.of(refuse(400, "invalid_scope",
                    "AADSTS1002012: The provided value for scope is not valid."));
        }
        scope = asked;
        proven = form.containsKey("client_assertion");
        return Optional.empty();
    }

    @Override
    protected Map<String, Object> token(String clientId, String accessToken) {
        scopes.put(accessToken, scope);
        proofs.put(accessToken, proven);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("token_type", "Bearer");
        answer.put("expires_in", LIFETIME_SECONDS);
        answer.put("ext_expires_in", LIFETIME_SECONDS);
        answer.put("access_token", accessToken);
        return answer;
    }

    // Entra's errors: the description starts with its AADSTS code, which error_codes gives as a number
    @Override
    protected Map<String, Object> refusal(int status, String error, String description) {
        String described = description.startsWith("AADSTS") ? description : switch (error) {
            case "invalid_client" -> description.contains("not known")
                    ? "AADSTS700016: Application was not found in the directory."
                    : "AADSTS7000215: Invalid client secret provided.";
            case "unsupported_grant_type" -> "AADSTS70003: The app requested an unsupported grant type.";
            default -> "AADSTS90014: The request body must contain the parameter it lacks.";
        };
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("error", error);
        answer.put("error_description", described);
        answer.put("error_codes", List.of(Integer.parseInt(described.replaceAll("^AADSTS(\\d+):.*", "$1"))));
        return answer;
    }

    // the tenant's v2.0 metadata, the fields of Microsoft's published document that a login reads, in its order
    @Override
    protected Map<String, Object> metadata() {
        String tenantPath = HOST + "/" + tenant;
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("token_endpoint", tokenEndpoint());
        metadata.put("token_endpoint_auth_methods_supported", List.of("client_secret_post", "private_key_jwt",
                "client_secret_basic"));
        metadata.put("jwks_uri", tenantPath + "/discovery/v2.0/keys");
        metadata.put("response_modes_supported", List.of("query", "fragment", "form_post"));
        metadata.put("subject_types_supported", List.of("pairwise"));
        metadata.put("id_token_signing_alg_values_supported", List.of("RS256"));
        metadata.put("response_types_supported", List.of("code", "id_token", "code id_token", "id_token token"));
        metadata.put("scopes_supported", List.of("openid", "profile", "email", "offline_access"));
        metadata.put("issuer", issuer());
        metadata.put("request_uri_parameter_supported", false);
        metadata.put("userinfo_endpoint", "https://graph.microsoft.com/oidc/userinfo");
        metadata.put("authorization_endpoint", tenantPath + "/oauth2/v2.0/authorize");
        metadata.put("device_authorization_endpoint", tenantPath + "/oauth2/v2.0/devicecode");
        metadata.put("end_session_endpoint", tenantPath + "/oauth2/v2.0/logout");
        metadata.put("tenant_region_scope", "EU");
        metadata.put("cloud_instance_name", "microsoftonline.com");
        metadata.put("msgraph_host", "graph.microsoft.com");
        return metadata;
    }
}
