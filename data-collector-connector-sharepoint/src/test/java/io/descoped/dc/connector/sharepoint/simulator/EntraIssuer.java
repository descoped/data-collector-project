package io.descoped.dc.connector.sharepoint.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The login of one tenant of Microsoft Entra ID, as a SharePoint collector's app meets it, written from Microsoft's
 * public documentation of the identity platform's v2.0 endpoints (OpenID Connect discovery and the client credentials
 * flow) and nothing else:
 * <ul>
 * <li>{@code GET /{tenant}/v2.0/.well-known/openid-configuration}, the tenant's metadata, whose issuer is
 * {@code https://login.microsoftonline.com/{tenant}/v2.0}; Entra serves no metadata of RFC 8414, so
 * {@code GET /.well-known/oauth-authorization-server/{tenant}/v2.0} is {@code 404};</li>
 * <li>{@code POST /{tenant}/oauth2/v2.0/token}, the client credentials grant of an app with a client secret, given as
 * HTTP Basic (RFC 6749 2.3.1) or in the form, for the scope {@code https://graph.microsoft.com/.default}: a Bearer
 * token for an hour, or the error and the {@code AADSTS} code Entra gives.</li>
 * </ul>
 * Its paths start with the tenant's id or {@code /.well-known}, which a tenant's Graph and files never do, so a test
 * answers both from one scripted source: {@link #serves(Received)} says which requests are the issuer's.
 */
public final class EntraIssuer {

    /**
     * The origin of Entra's login.
     */
    public static final String HOST = "https://login.microsoftonline.com";

    /**
     * The scope of an app's own access to Microsoft Graph.
     */
    public static final String GRAPH_SCOPE = "https://graph.microsoft.com/.default";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CLIENT_CREDENTIALS = "client_credentials";
    private static final int LIFETIME_SECONDS = 3599;

    private final String tenant;
    private final Map<String, String> clients = new LinkedHashMap<>();
    private final List<String> refusals = new ArrayList<>();
    private final AtomicInteger issued = new AtomicInteger();

    /**
     * An issuer of one tenant, with no app registered.
     *
     * @param tenant the tenant's id, a GUID
     */
    public EntraIssuer(String tenant) {
        this.tenant = Objects.requireNonNull(tenant, "tenant");
    }

    /**
     * Registers an app and its client secret.
     *
     * @param clientId the app's client id
     * @param secret   its client secret
     * @return this issuer
     */
    public synchronized EntraIssuer client(String clientId, String secret) {
        clients.put(Objects.requireNonNull(clientId, "clientId"), Objects.requireNonNull(secret, "secret"));
        return this;
    }

    /**
     * The tenant's issuer identifier.
     *
     * @return {@code https://login.microsoftonline.com/{tenant}/v2.0}
     */
    public String issuer() {
        return HOST + "/" + tenant + "/v2.0";
    }

    /**
     * The tenant's token endpoint.
     *
     * @return {@code https://login.microsoftonline.com/{tenant}/oauth2/v2.0/token}
     */
    public String tokenEndpoint() {
        return HOST + "/" + tenant + "/oauth2/v2.0/token";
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
     * Whether a request is one of the issuer's: its path starts with the tenant's id or {@code /.well-known}.
     *
     * @param request the request
     * @return whether the issuer answers it
     */
    public boolean serves(Received request) {
        String path = request.path();
        return path.startsWith("/" + tenant + "/") || path.startsWith("/.well-known/");
    }

    /**
     * The issuer's answer.
     *
     * @param request a request it {@link #serves(Received)}
     * @return the answer
     */
    public synchronized Answer answer(Received request) {
        String path = request.path();
        boolean get = "GET".equals(request.method());
        if (get && path.equals("/" + tenant + "/v2.0/.well-known/openid-configuration")) {
            return json(200, metadata());
        }
        if ("POST".equals(request.method()) && path.equals("/" + tenant + "/oauth2/v2.0/token")) {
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
        headers.put("Cache-Control", "no-store, no-cache");
        headers.put("Pragma", "no-cache");
        return headers;
    }

    private Answer token(Received request) {
        Map<String, String> form = form(request.bodyText());
        String[] credentials = basic(request.header("Authorization"));
        String clientId = credentials != null ? credentials[0] : form.get("client_id");
        String secret = credentials != null ? credentials[1] : form.get("client_secret");
        if (clientId == null || !clients.containsKey(clientId)) {
            return refuse(400, "unauthorized_client", "AADSTS700016: Application with identifier '" + clientId
                    + "' was not found in the directory.");
        }
        if (!clients.get(clientId).equals(secret)) {
            return refuse(401, "invalid_client", "AADSTS7000215: Invalid client secret provided.");
        }
        if (!CLIENT_CREDENTIALS.equals(form.get("grant_type"))) {
            return refuse(400, "unsupported_grant_type", "AADSTS70003: The app requested an unsupported grant type.");
        }
        if (!GRAPH_SCOPE.equals(form.get("scope"))) {
            return refuse(400, "invalid_scope", "AADSTS1002012: The provided value for scope is not valid.");
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("token_type", "Bearer");
        answer.put("expires_in", LIFETIME_SECONDS);
        answer.put("ext_expires_in", LIFETIME_SECONDS);
        answer.put("access_token", "entra-token-" + issued.incrementAndGet());
        return json(200, answer);
    }

    private Answer refuse(int status, String error, String description) {
        refusals.add(error);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("error", error);
        answer.put("error_description", description);
        answer.put("error_codes", List.of(Integer.parseInt(description.replaceAll("^AADSTS(\\d+):.*", "$1"))));
        return json(status, answer);
    }

    // RFC 6749 2.3.1: Basic, the client id and the secret each form-encoded; null when the header is not Basic
    private static String[] basic(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        String decoded = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                StandardCharsets.UTF_8);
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

    // the tenant's v2.0 metadata, the fields of Microsoft's published document that a login reads, in its order
    private Map<String, Object> metadata() {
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

    private static Answer json(int status, Map<String, ?> document) {
        try {
            return Answer.json(status, JSON.writeValueAsString(document));
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
