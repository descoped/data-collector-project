package io.descoped.dc.test.closed;

import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.Simulator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The shape of Microsoft Entra ID's v2.0 endpoint for one tenant, given to the scripted issuer of
 * data-collector-testutils, as Microsoft's public documentation has it (the client credentials flow and certificate
 * credentials of the Microsoft identity platform, and the v2.0 metadata it publishes):
 * <ul>
 *     <li>the issuer {@code https://login.microsoftonline.com/{tenant}/v2.0}, the tenant a GUID, whose metadata is
 *     OpenID Connect's alone, at the issuer and {@code /.well-known/openid-configuration}; RFC 8414's path answers
 *     {@code 404};</li>
 *     <li>the token endpoint {@code /{tenant}/oauth2/v2.0/token} and the keys {@code /{tenant}/discovery/v2.0/keys} on
 *     the same host, and the metadata's fields as Microsoft serves them: no
 *     {@code token_endpoint_auth_signing_alg_values_supported}, no {@code grant_types_supported}, the methods
 *     {@code client_secret_post}, {@code private_key_jwt}, {@code client_secret_basic} and
 *     {@code self_signed_tls_client_auth}, and an mTLS alias of the token endpoint;</li>
 *     <li>a client assertion ({@code private_key_jwt}) signed with the certificate a client registered, named by its
 *     {@code x5t#S256}, of {@code typ} {@code JWT}, signed with {@code PS256} or {@code RS256}, whose {@code aud} is
 *     the token endpoint, with the {@code client_id} beside it in the form; a client secret by HTTP Basic.</li>
 * </ul>
 * A specification reaches it with the host mapping of {@link #hostMapping}.
 */
public final class EntraShape {

    /**
     * The host of the issuer, which {@link #hostMapping} sends to the scripted issuer.
     */
    public static final String HOST = "https://login.microsoftonline.com";

    /**
     * A tenant id, a GUID as Microsoft's documentation writes one.
     */
    public static final String TENANT = "aaaabbbb-0000-cccc-1111-dddd2222eeee";

    private EntraShape() {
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
     * The pairs of the host mapping setting that send the issuer's host to the scripted issuer.
     *
     * @param testServer the test server
     * @return the pairs
     */
    public static String hostMapping(TestUriResolver testServer) {
        return Simulator.hostMapping(testServer, HOST, OAuthProvider.NAME);
    }

    /**
     * Makes an issuer of Entra's shape for the tenant {@link #TENANT}, until it is reset.
     *
     * @param provider the issuer, such as {@code Simulator.oauth()}
     */
    public static void apply(OAuthProvider provider) {
        apply(provider, TENANT);
    }

    /**
     * Makes an issuer of Entra's shape for a tenant, until it is reset. A change a test makes to the metadata
     * afterwards is made to the metadata of this shape.
     *
     * @param provider the issuer, such as {@code Simulator.oauth()}
     * @param tenant   the tenant id
     */
    public static void apply(OAuthProvider provider, String tenant) {
        String tenantPath = HOST + "/" + tenant;
        provider.layout(new OAuthProvider.Layout(issuer(tenant), tokenEndpoint(tenant),
                tenantPath + "/discovery/v2.0/keys", false));
        provider.audience(OAuthProvider.Audience.TOKEN_ENDPOINT);
        provider.requireThumbprint(true);
        provider.requireClientId(true);
        provider.requireType("JWT");
        provider.algorithms(Set.of("PS256", "RS256"));
        provider.metadata(_ -> metadata(tenant));
    }

    // the tenant's v2.0 metadata, its fields in the order Microsoft serves them
    private static Map<String, Object> metadata(String tenant) {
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
        metadata.put("mtls_endpoint_aliases", Map.of("token_endpoint", "https://mtlsauth.microsoft.com/" + tenant
                + "/oauth2/v2.0/token"));
        metadata.put("tls_client_certificate_bound_access_tokens", true);
        metadata.put("cloud_instance_name", "microsoftonline.com");
        metadata.put("cloud_graph_host_name", "graph.windows.net");
        metadata.put("msgraph_host", "graph.microsoft.com");
        metadata.put("rbac_url", "https://pas.windows.net");
        return metadata;
    }
}
