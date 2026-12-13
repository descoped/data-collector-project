package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.ApiOutline.ServerVariable;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The reader {@code openapi}: an OpenAPI 3.0 or 3.1 document, JSON or YAML, read into the outline dc drafts a
 * specification from. A resource is a path whose {@code get} answers a list (an array, or an object that holds one);
 * its paging, its key and its version are what a vendor extension declares, or what names suggest, since OpenAPI has
 * no word for them; its logins are the {@code securitySchemes} it requires. The service is the person's, or the
 * document's first server with its variables. What OpenAPI cannot say of a collection (the order, which items a
 * listing gives, deletions, limits, which grant a machine may use) is a note.
 * <p>
 * It reads the bytes it is given and nothing else: a reference within the document is followed, one to another
 * document is refused ({@code openapi.remote-reference}) and never fetched. The document is read hardened: at most
 * 64 deep, no key twice in an object, no YAML anchor or alias, one YAML document, references that never make it look
 * at more schemas than the document's size allows ({@code openapi.too-complex}), and a refusal names a line and a
 * column or a pointer, never the document's text.
 */
public final class OpenApiReader implements ApiDocumentReader {

    // the most of a document's head that reads() looks at
    private static final int HEAD = 4096;
    private static final Pattern JSON_VERSION = Pattern.compile("\"openapi\"\\s*:\\s*\"3\\.");
    private static final Pattern YAML_VERSION = Pattern.compile("(?m)^[\"']?openapi[\"']?[ \\t]*:[ \\t]*[\"']?3\\.");
    // the version in YAML of flow style, which begins with { as JSON does: a name that need not be quoted
    private static final Pattern FLOW_VERSION = Pattern.compile("[{,]\\s*[\"']?openapi[\"']?\\s*:\\s*[\"']?3\\.");
    private static final Pattern VARIABLE = Pattern.compile("\\{([^{}]*)}");
    private static final Pattern ABSOLUTE = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://.*|\\{.*");
    private static final String GIVE_SERVICE = "give the service's root when you draft (--service)";

    /** Creates the reader; it holds nothing. */
    public OpenApiReader() {
        // a reader keeps no state between calls
    }

    @Override
    public String name() {
        return "openapi";
    }

    @Override
    public String title() {
        return "OpenAPI 3.0 and 3.1, JSON or YAML";
    }

    @Override
    public boolean reads(byte[] head) {
        String text = new String(head, 0, Math.min(head.length, HEAD), StandardCharsets.UTF_8).replace("\uFEFF", "");
        if (text.stripLeading().startsWith("{")) {
            return JSON_VERSION.matcher(text).find() || FLOW_VERSION.matcher(text).find();
        }
        return YAML_VERSION.matcher(text).find();
    }

    @Override
    public List<String> resources(ApiDocument document) throws ApiDocumentException {
        return new Listings(OpenApiDocument.read(document.bytes())).paths();
    }

    @Override
    public ApiOutline read(ApiDocument document, List<String> resources) throws ApiDocumentException {
        if (resources.isEmpty()) {
            throw Refusals.refused(Refusals.RESOURCE, null, "no resource is named: name one of the document's");
        }
        OpenApiDocument openApi = OpenApiDocument.read(document.bytes());
        try {
            Listings listings = new Listings(openApi);
            List<Resource> read = new ArrayList<>(resources.size());
            List<Operation> operations = new ArrayList<>(resources.size());
            for (String resource : resources) {
                read.add(listings.resource(resource));
                operations.add(Operation.of(openApi, resource));
            }
            Logins.Outlined logins = Logins.of(openApi, operations);
            Set<String> outlined = logins.logins().stream().map(LoginOption::name).collect(Collectors.toSet());
            Service service = service(openApi, document.serviceRoot());
            List<String> notes = new ArrayList<>(service.notes());
            notes.addAll(logins.notes());
            return new ApiOutline(title(openApi), "OpenAPI " + openApi.version(), service.root(), service.variables(),
                    read.stream().map(resource -> outlined(resource, outlined)).toList(), logins.logins(), notes);
        } catch (IllegalArgumentException e) {
            // a record of the outline refused a name of the document: the message names the field, never the text
            throw new ApiDocumentException("a name of the document cannot be in a draft: " + e.getMessage());
        }
    }

    // a resource with the logins of the outline only: a scheme the reader cannot write is a note, not a login
    private static Resource outlined(Resource resource, Set<String> logins) {
        return new Resource(resource.name(), resource.path(), resource.parameters(), resource.items(),
                resource.paging(), resource.pageSize(), resource.changes(), resource.unset(), resource.expandable(),
                resource.logins().stream().filter(logins::contains).toList(), resource.notes());
    }

    // the API's title, when it is one a draft may show
    private static String title(OpenApiDocument document) {
        String title = document.root().get("info") instanceof Obj info ? OpenApiDocument.string(info.get("title"))
                : null;
        return Words.title(title) ? title : "an API";
    }

    // where the service is: the person's root, or the document's first server with its variables, or none
    private record Service(String root, List<ServerVariable> variables, List<String> notes) {

        static Service none(String why) {
            return new Service(null, List.of(), List.of(why));
        }
    }

    private static Service service(OpenApiDocument document, String given) {
        if (given != null) {
            return new Service(given, List.of(), List.of());
        }
        Node servers = document.root().get("servers");
        Obj first = servers instanceof Arr(List<Node> items) && !items.isEmpty() && items.getFirst() instanceof Obj
                server ? server : null;
        String url = first == null ? null : OpenApiDocument.string(first.get("url"));
        if (url == null) {
            return Service.none("The document names no server: " + GIVE_SERVICE + ".");
        }
        if (!Words.path(url)) {
            return Service.none("The document's first server cannot be in a draft: " + GIVE_SERVICE + ".");
        }
        if (!ABSOLUTE.matcher(url).matches()) {
            return Service.none("The document's first server is a path from where the document is served: "
                    + GIVE_SERVICE + ", with that path.");
        }
        List<ServerVariable> variables = new ArrayList<>();
        Obj declared = first.get("variables") instanceof Obj object ? object : new Obj(Map.of());
        Matcher variable = VARIABLE.matcher(url);
        while (variable.find()) {
            ServerVariable read = variable(variable.group(1), declared.get(variable.group(1)));
            if (read == null) {
                return Service.none("A variable of the document's first server cannot be in a draft: " + GIVE_SERVICE
                        + ".");
            }
            if (variables.stream().noneMatch(each -> each.name().equals(read.name()))) {
                variables.add(read);
            }
        }
        return new Service(url, variables, List.of());
    }

    // a variable with its default, which a server variable must have, and its enum
    private static ServerVariable variable(String name, Node declared) {
        if (!Words.word(name) || !(declared instanceof Obj variable)) {
            return null;
        }
        String fallback = OpenApiDocument.scalar(variable.get("default"));
        if (!Words.word(fallback)) {
            return null;
        }
        List<String> values = new ArrayList<>();
        if (variable.get("enum") instanceof Arr(List<Node> items)) {
            items.stream().map(OpenApiDocument::scalar).filter(Words::word).forEach(values::add);
        }
        return new ServerVariable(name, fallback, values);
    }
}
