package io.descoped.dc.simulator.entra;

import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;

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
 * The login of one tenant of Microsoft Entra ID, written from Microsoft's public documentation of the identity
 * platform's v2.0 endpoints (OpenID Connect discovery, the client credentials flow and certificate credentials, and the
 * v2.0 metadata it publishes) and nothing else, on the test kit's {@link OAuthIssuer}:
 * <ul>
 * <li>{@code GET /{tenant}/v2.0/.well-known/openid-configuration}, the tenant's metadata, whose issuer is
 * {@code https://login.microsoftonline.com/{tenant}/v2.0}, its fields as Microsoft serves them: no
 * {@code token_endpoint_auth_signing_alg_values_supported}, no {@code grant_types_supported}, the methods
 * {@code client_secret_post}, {@code private_key_jwt}, {@code client_secret_basic} and
 * {@code self_signed_tls_client_auth}, and an mTLS alias of the token endpoint; Entra serves no metadata of RFC 8414,
 * so {@code GET /.well-known/oauth-authorization-server/{tenant}/v2.0} is {@code 404}; the keys at
 * {@code /{tenant}/discovery/v2.0/keys};</li>
 * <li>{@code POST /{tenant}/oauth2/v2.0/token}, the client credentials grant of an app with a client secret, given as
 * HTTP Basic (RFC 6749 2.3.1) or in the form, or with an assertion ({@code private_key_jwt}) as the certificate
 * credentials page documents it: of {@code typ} {@code JWT}, signed with {@code PS256} or {@code RS256}, whose
 * {@code aud} is the token endpoint, with the {@code client_id} beside it in the form, and for an app registered with
 * its certificate ({@link #client(Client)}) the certificate's {@code x5t#S256}; for the scope
 * {@code https://graph.microsoft.com/.default} or, for a SharePoint host the test names ({@link #sharePoint}), that
 * host's {@code https://{host}.sharepoint.com/.default}: a Bearer token for an hour, or the error and the
 * {@code AADSTS} code Entra gives.</li>
 * </ul>
 * Entra gives a token for a scope whatever the app proved itself with; what the resource takes of it is the
 * resource's: Microsoft's documentation says SharePoint's REST API takes an app-only token only when the app proved
 * itself with a certificate ("all other options are blocked by SharePoint Online and will result in an Access Denied
 * message"), which the simulator keeps as {@link #sharePointToken(String)}: a token for a SharePoint scope that an
 * assertion proved. An app registered with a key alone ({@link #clientKey}) stands for one registered with its
 * certificate, so what a test of it can tell apart is a client assertion from a client secret, not the certificate's
 * thumbprint.
 * <p>
 * It is a simulated source of Entra's origin ({@link #HOST}), which a case serves ({@code SpecificationCase.serve}).
 * One instance for each test.
 */
public final class EntraIssuer extends OAuthIssuer {

    /**
     * The origin of Entra's login.
     */
    public static final String HOST = "https://login.microsoftonline.com";

    /**
     * A tenant id, a GUID as Microsoft's documentation writes one.
     */
    public static final String TENANT = "aaaabbbb-0000-cccc-1111-dddd2222eeee";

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
     * An issuer of the tenant {@link #TENANT}, with no app registered.
     */
    public EntraIssuer() {
        this(TENANT);
    }

    /**
     * An issuer of one tenant, with no app registered.
     *
     * @param tenant the tenant's id, a GUID
     */
    public EntraIssuer(String tenant) {
        super(HOST, "/" + Objects.requireNonNull(tenant, "tenant") + "/v2.0", "/" + tenant + "/oauth2/v2.0/token",
                Discovery.OPENID);
        this.tenant = tenant;
        jwksPath("/" + tenant + "/discovery/v2.0/keys");
        secretInForm(true);
        audience(Audience.TOKEN_ENDPOINT);
        requireThumbprint(true);
        requireClientId(true);
        requireType("JWT");
        algorithms(Set.of("PS256", "RS256"));
    }

    /**
     * The issuer identifier of a tenant.
     *
     * @param tenant the tenant id
     * @return the issuer
     */
    public static String issuer(String tenant) {
        return HOST + "/" + tenant + "/v2.0";
    }

    /**
     * The token endpoint of a tenant, the audience of a client assertion.
     *
     * @param tenant the tenant id
     * @return the token endpoint
     */
    public static String tokenEndpoint(String tenant) {
        return HOST + "/" + tenant + "/oauth2/v2.0/token";
    }

    /**
     * Registers an app.
     *
     * @param client the app: its id, and its secret, keys or certificate
     * @return this issuer
     */
    @Override
    public EntraIssuer client(Client client) {
        super.client(client);
        return this;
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
     * An app's access to Graph or to a SharePoint host, and no other scope.
     *
     * @param clientId the app's client id
     * @param form     the token request's form
     * @return a refusal of another scope, or nothing
     */
    @Override
    protected synchronized Optional<Answer> check(String clientId, Map<String, String> form) {
        String asked = form.get("scope");
        if (!GRAPH_SCOPE.equals(asked) && !sharePointScopes.contains(asked)) {
            return Optional.of(refuse(400, "invalid_scope",
                    "AADSTS1002012: The provided value for scope is not valid."));
        }
        scope = asked;
        proven = form.containsKey("client_assertion");
        return Optional.empty();
    }

    /**
     * The answer of a token, as Entra gives it.
     *
     * @param clientId    the app's client id
     * @param accessToken the token
     * @return the answer's fields
     */
    @Override
    protected synchronized Map<String, Object> token(String clientId, String accessToken) {
        scopes.put(accessToken, scope);
        proofs.put(accessToken, proven);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("token_type", "Bearer");
        answer.put("expires_in", LIFETIME_SECONDS);
        answer.put("ext_expires_in", LIFETIME_SECONDS);
        answer.put("access_token", accessToken);
        return answer;
    }

    /**
     * Entra's errors: the description starts with its {@code AADSTS} code, which {@code error_codes} gives as a
     * number.
     *
     * @param status      the status
     * @param error       the error code of OAuth
     * @param description what the refusal says
     * @return the answer's fields
     */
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

    /**
     * The tenant's v2.0 metadata, its fields in the order Microsoft serves them.
     *
     * @return the metadata
     */
    @Override
    protected Map<String, Object> metadata() {
        String tenantPath = HOST + "/" + tenant;
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("token_endpoint", tokenEndpoint(tenant));
        metadata.put("token_endpoint_auth_methods_supported", List.of("client_secret_post", "private_key_jwt",
                "client_secret_basic", "self_signed_tls_client_auth"));
        metadata.put("jwks_uri", tenantPath + "/discovery/v2.0/keys");
        metadata.put("response_modes_supported", List.of("query", "fragment", "form_post"));
        metadata.put("subject_types_supported", List.of("pairwise"));
        metadata.put("id_token_signing_alg_values_supported", List.of("RS256"));
        metadata.put("response_types_supported", List.of("code", "id_token", "code id_token", "id_token token"));
        metadata.put("scopes_supported", List.of("openid", "profile", "email", "offline_access"));
        metadata.put("issuer", issuer(tenant));
        metadata.put("request_uri_parameter_supported", false);
        metadata.put("userinfo_endpoint", "https://graph.microsoft.com/oidc/userinfo");
        metadata.put("authorization_endpoint", tenantPath + "/oauth2/v2.0/authorize");
        metadata.put("device_authorization_endpoint", tenantPath + "/oauth2/v2.0/devicecode");
        metadata.put("http_logout_supported", true);
        metadata.put("frontchannel_logout_supported", true);
        metadata.put("end_session_endpoint", tenantPath + "/oauth2/v2.0/logout");
        metadata.put("claims_supported", List.of("sub", "iss", "cloud_instance_name", "cloud_instance_host_name",
                "cloud_graph_host_name", "msgraph_host", "aud", "exp", "iat", "auth_time", "acr", "nonce",
                "preferred_username", "name", "tid", "ver", "at_hash", "c_hash", "email"));
        metadata.put("kerberos_endpoint", tenantPath + "/kerberos");
        Map<String, Object> aliases = new LinkedHashMap<>();
        aliases.put("token_endpoint", "https://mtlsauth.microsoft.com/" + tenant + "/oauth2/v2.0/token");
        metadata.put("mtls_endpoint_aliases", aliases);
        metadata.put("tls_client_certificate_bound_access_tokens", true);
        metadata.put("tenant_region_scope", "EU");
        metadata.put("cloud_instance_name", "microsoftonline.com");
        metadata.put("cloud_graph_host_name", "graph.windows.net");
        metadata.put("msgraph_host", "graph.microsoft.com");
        metadata.put("rbac_url", "https://pas.windows.net");
        return metadata;
    }
}
