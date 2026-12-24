package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The logins of a document's {@code securitySchemes} that the resources a person chose require: OAuth 2.0's client
 * credentials (with the token URL, since the document names no issuer), a person's grant (authorization code,
 * implicit, password), OpenID Connect (its issuer from its discovery URL, the grant a machine may use unsaid), a key
 * in a header, the query or a cookie, HTTP's {@code Authorization} and a client certificate (3.1's
 * {@code mutualTLS}). An operation's {@code security} is over the document's; a document that requires none takes
 * every scheme it defines.
 */
final class Logins {

    private static final String WELL_KNOWN = "/.well-known/openid-configuration";
    private static final String SECURITY = "security";
    private static final String SCHEME = "Security scheme ";

    private Logins() {
    }

    /**
     * The logins of the outline, and the reader's sentences on them.
     *
     * @param logins the logins
     * @param notes  the sentences
     */
    record Outlined(List<LoginOption> logins, List<String> notes) {
    }

    /**
     * The names of the schemes an operation requires, in the document's order; every scheme the document defines
     * when neither the operation nor the document requires any.
     *
     * @param document  the document
     * @param operation the operation
     * @return the names
     */
    static List<String> names(OpenApiDocument document, Operation operation) {
        return List.copyOf(requirements(document, operation).keySet());
    }

    /**
     * The logins the operations require, each with the scopes they name.
     *
     * @param document   the document
     * @param operations the operations of the resources a person chose
     * @return the logins
     * @throws ApiDocumentException if a reference cannot be followed
     */
    static Outlined of(OpenApiDocument document, List<Operation> operations) throws ApiDocumentException {
        Map<String, Set<String>> required = new LinkedHashMap<>();
        for (Operation operation : operations) {
            requirements(document, operation).forEach((name, scopes) ->
                    required.computeIfAbsent(name, _ -> new LinkedHashSet<>()).addAll(scopes));
        }
        List<String> notes = new ArrayList<>();
        if (operations.stream().allMatch(operation -> operation.get().get(SECURITY) == null)
                && document.root().get(SECURITY) == null && !required.isEmpty()) {
            notes.add("The document requires no security scheme of an operation: the draft uses every scheme it"
                    + " defines.");
        }
        Obj schemes = schemes(document);
        List<LoginOption> logins = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : required.entrySet()) {
            String at = OpenApiDocument.child("#/components/securitySchemes", entry.getKey());
            Obj scheme = document.object(schemes.get(entry.getKey()), at);
            LoginOption login = scheme == null ? null
                    : option(entry.getKey(), scheme, List.copyOf(entry.getValue()), notes);
            if (login != null) {
                logins.add(login);
            }
        }
        if (!logins.isEmpty()) {
            notes.add("The document does not specify the token lifetime, nor whether a redirect leads to a host"
                    + " that requires the credential.");
        }
        return new Outlined(logins, notes);
    }

    // the schemes an operation requires, each with its scopes: its own security, else the document's, else every
    // scheme the document defines; a name that is not a word, or of no scheme, is left out
    private static Map<String, List<String>> requirements(OpenApiDocument document, Operation operation) {
        Obj schemes = schemes(document);
        Node security = operation.get().get(SECURITY) != null ? operation.get().get(SECURITY)
                : document.root().get(SECURITY);
        Map<String, List<String>> required = new LinkedHashMap<>();
        if (security == null) {
            schemes.fields().keySet().stream().filter(Words::word).forEach(name -> required.put(name, List.of()));
            return required;
        }
        if (!(security instanceof Arr(List<Node> alternatives))) {
            return required;
        }
        for (Node alternative : alternatives) {
            if (alternative instanceof Obj(Map<String, Node> requirement)) {
                requirement.forEach((name, scopes) -> {
                    if (Words.word(name) && schemes.get(name) != null) {
                        required.merge(name, scopes(scopes), Logins::joined);
                    }
                });
            }
        }
        return required;
    }

    private static List<String> joined(List<String> one, List<String> other) {
        Set<String> both = new LinkedHashSet<>(one);
        both.addAll(other);
        return List.copyOf(both);
    }

    private static List<String> scopes(Node scopes) {
        if (!(scopes instanceof Arr(List<Node> items))) {
            return List.of();
        }
        return items.stream().map(OpenApiDocument::string).filter(Words::path).toList();
    }

    private static Obj schemes(OpenApiDocument document) {
        return document.root().get("components") instanceof Obj components
                && components.get("securitySchemes") instanceof Obj schemes ? schemes : new Obj(Map.of());
    }

    // the login of a scheme, or null with a sentence when the draft cannot hold it
    private static LoginOption option(String name, Obj scheme, List<String> scopes, List<String> notes) {
        String type = OpenApiDocument.string(scheme.get("type"));
        return switch (type == null ? "" : type) {
            case "oauth2" -> oauth(name, scheme, scopes, notes);
            case "openIdConnect" -> openIdConnect(name, scheme, scopes, notes);
            case "apiKey" -> apiKey(name, scheme, notes);
            case "http" -> {
                String kind = OpenApiDocument.string(scheme.get("scheme"));
                yield Words.word(kind) ? new LoginOption.HttpAuth(name, kind.toLowerCase(Locale.ROOT))
                        : unknown(name, notes);
            }
            case "mutualTLS" -> new LoginOption.MutualTls(name);
            default -> unknown(name, notes);
        };
    }

    private static LoginOption unknown(String name, List<String> notes) {
        notes.add(SCHEME + name + " is not one the reader can write: write its login.");
        return null;
    }

    // client credentials when a flow has them, else the grant of a person
    private static LoginOption oauth(String name, Obj scheme, List<String> scopes, List<String> notes) {
        if (!(scheme.get("flows") instanceof Obj flows)) {
            return unknown(name, notes);
        }
        if (flows.get("clientCredentials") instanceof Obj credentials) {
            String tokenUrl = OpenApiDocument.string(credentials.get("tokenUrl"));
            return new LoginOption.ClientCredentials(name, null, Words.path(tokenUrl) ? tokenUrl : null, scopes);
        }
        for (String[] flow : new String[][]{{"authorizationCode", "authorization code"}, {"implicit", "implicit"},
                {"password", "password"}}) {
            if (flows.get(flow[0]) != null) {
                return new LoginOption.PersonLogin(name, flow[1]);
            }
        }
        return unknown(name, notes);
    }

    // the issuer is the discovery URL without its well-known path; the grant a machine may use is unsaid
    private static LoginOption openIdConnect(String name, Obj scheme, List<String> scopes, List<String> notes) {
        String url = OpenApiDocument.string(scheme.get("openIdConnectUrl"));
        String issuer = null;
        if (Words.path(url) && url.startsWith("https://") && url.endsWith(WELL_KNOWN)
                && url.length() > "https://".length() + WELL_KNOWN.length()) {
            issuer = url.substring(0, url.length() - WELL_KNOWN.length());
        } else {
            notes.add(SCHEME + name + ": its OpenID Connect URL is not an https issuer's discovery URL,"
                    + " so the draft has no issuer.");
        }
        notes.add(SCHEME + name + " is OpenID Connect: the document does not specify which grant a machine"
                + " may use. The draft writes client credentials, which the issuer must allow for its client.");
        return new LoginOption.ClientCredentials(name, issuer, null, scopes);
    }

    private static LoginOption apiKey(String name, Obj scheme, List<String> notes) {
        String in = OpenApiDocument.string(scheme.get("in"));
        String keyName = OpenApiDocument.string(scheme.get("name"));
        if (!Words.word(in) || !Words.word(keyName)) {
            return unknown(name, notes);
        }
        return new LoginOption.ApiKey(name, in, keyName);
    }
}
