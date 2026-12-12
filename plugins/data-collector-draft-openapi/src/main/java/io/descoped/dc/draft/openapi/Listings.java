package io.descoped.dc.draft.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline.QueryOption;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.draft.openapi.Operation.Parameter;
import io.descoped.dc.draft.openapi.Tree.Arr;
import io.descoped.dc.draft.openapi.Tree.Node;
import io.descoped.dc.draft.openapi.Tree.Obj;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The resources of a document: each path whose {@code get} answers a list, the answer an array or an object that
 * holds one. A resource's items are that array, its key a field named {@code id} or alike and its version a field
 * named {@code version} (a number or text, or an object with a {@code number}) or {@code etag}, each chosen by its
 * name, since OpenAPI has no word for identity or version. What OpenAPI cannot say of a collection (the order, which
 * items a listing gives, how a deletion shows, a quota) is a note of the reader's.
 */
final class Listings {

    private static final List<String> KEYS = List.of("id", "Id", "ID", "uuid", "_id", "key");
    private static final List<String> ETAGS = List.of("etag", "eTag", "ETag");
    private static final String VERSION = "version";
    private static final Set<String> SORTS = Set.of("sort", "sortby", "orderby", "order", "sortorder", "direction");
    // the names of parameters that shape an answer rather than choose its items
    private static final List<String> SHAPES = List.of("format", "expand", "include", "fields", "select", "embed");
    private static final Pattern PATH_PARAMETER = Pattern.compile("\\{([^{}]+)}");
    private static final String ITEMS = "items";

    private final OpenApiDocument document;

    Listings(OpenApiDocument document) {
        this.document = document;
    }

    /**
     * The paths of the document whose {@code get} answers a list, in its order; a path that cannot be read, or
     * whose answer cannot be followed within the document, is left out.
     *
     * @return the paths
     */
    List<String> paths() {
        List<String> paths = new ArrayList<>();
        if (!(document.root().get("paths") instanceof Obj all)) {
            return paths;
        }
        for (String path : all.fields().keySet()) {
            if (readable(path) && listing(path)) {
                paths.add(path);
            }
        }
        return paths;
    }

    private boolean listing(String path) {
        try {
            Operation operation = Operation.of(document, path);
            return operation != null && shape(operation, null).isPresent();
        } catch (ApiDocumentException _) {
            // a path whose answer refers to another document, or points at nothing, cannot be drafted
            return false;
        }
    }

    /**
     * The resource of a path.
     *
     * @param path the path, as the document names it
     * @return the resource
     * @throws ApiDocumentException if the document has no {@code get} of the path, or it answers no list
     */
    Resource resource(String path) throws ApiDocumentException {
        String shown = readable(path) ? path : "the resource";
        Operation operation = readable(path) ? Operation.of(document, path) : null;
        if (operation == null) {
            throw Refusals.refused(Refusals.RESOURCE, null, shown + " is not a path of the document with a get");
        }
        Pagings.Paged paged = Pagings.of(document, operation);
        Shape shape = shape(operation, paged.split()).orElseThrow(() -> Refusals.refused(Refusals.RESOURCE,
                operation.at(), "the answer of GET " + shown + " holds no list a draft could take"));
        String name = name(path);
        String item = Words.singular(name);
        List<String> notes = new ArrayList<>(shape.notes());
        notes.addAll(paged.notes());
        Map<String, Node> fields = shape.item() == null ? Map.of() : document.properties(shape.item(), shape.at());
        List<List<String>> key = key(fields);
        Version version = version(fields, shape.at());
        notes.addAll(silences(operation, name, item));
        ItemShape items = new ItemShape(item, shape.split(), key, Found.BY_NAME, version.field(), version.found(),
                null);
        return new Resource(name, path, parameters(path), items, paged.paging(), paged.size(), new Changes.NoChanges(),
                unset(operation, paged.used()), List.of(), Logins.names(document, operation), notes);
    }

    // what the answer's list is: its path, its item's schema and the reader's notes on it
    private record Shape(List<String> split, Obj item, String at, List<String> notes) {
    }

    // the answer's list: the answer itself when it is an array, else the array an extension declares, or the first
    // array of the object
    private Optional<Shape> shape(Operation operation, List<String> declared) throws ApiDocumentException {
        Obj answer = operation.answer().schema();
        String at = operation.answer().at();
        if (OpenApiDocument.is(answer, "array")) {
            return Optional.of(item(answer, List.of(), at, List.of()));
        }
        if (!OpenApiDocument.is(answer, "object")) {
            return Optional.empty();
        }
        if (declared != null) {
            Obj array = at(answer, declared, at);
            return OpenApiDocument.is(array, "array") ? Optional.of(item(array, declared, at, List.of()))
                    : Optional.empty();
        }
        List<String> arrays = new ArrayList<>();
        Obj first = null;
        for (Map.Entry<String, Node> property : document.properties(answer, at).entrySet()) {
            Obj schema = document.object(property.getValue(), at);
            if (Words.word(property.getKey()) && OpenApiDocument.is(schema, "array")) {
                arrays.add(property.getKey());
                first = first == null ? schema : first;
            }
        }
        if (first == null) {
            return Optional.empty();
        }
        List<String> notes = arrays.size() == 1 ? List.of() : List.of("The answer holds more lists: "
                + Words.listed(arrays.subList(1, arrays.size())) + ". The draft takes the first, " + arrays.getFirst()
                + ".");
        return Optional.of(item(first, List.of(arrays.getFirst()), at, notes));
    }

    // the schema at a path of names of an object's properties
    private Obj at(Obj schema, List<String> path, String at) throws ApiDocumentException {
        Obj current = schema;
        for (String name : path) {
            current = current == null ? null : document.object(document.properties(current, at).get(name), at);
        }
        return current;
    }

    private Shape item(Obj array, List<String> split, String at, List<String> notes) throws ApiDocumentException {
        Node items = array.get(ITEMS);
        List<String> all = new ArrayList<>(notes);
        OpenApiDocument.schemaName(items).filter(Words::word)
                .ifPresent(schema -> all.add("Its items are of the schema " + schema + "."));
        return new Shape(split, document.object(items, OpenApiDocument.child(at, ITEMS)), at, all);
    }

    // a field whose name suggests an id
    private static List<List<String>> key(Map<String, Node> fields) {
        for (String name : KEYS) {
            if (fields.containsKey(name)) {
                return List.of(List.of(name));
            }
        }
        return List.of();
    }

    private record Version(List<String> field, Found found) {
        static final Version NONE = new Version(null, null);
    }

    // a version of a number or text, or an object with a number; else an etag
    private Version version(Map<String, Node> fields, String at) throws ApiDocumentException {
        Obj version = document.object(fields.get(VERSION), at);
        if (OpenApiDocument.is(version, "integer") || OpenApiDocument.is(version, "number")
                || OpenApiDocument.is(version, "string")) {
            return new Version(List.of(VERSION), Found.BY_NAME);
        }
        if (OpenApiDocument.is(version, "object")) {
            Obj number = document.object(document.properties(version, at).get("number"), at);
            if (OpenApiDocument.is(number, "integer")) {
                return new Version(List.of(VERSION, "number"), Found.BY_NAME);
            }
        }
        for (String name : ETAGS) {
            if (fields.containsKey(name) && OpenApiDocument.is(document.object(fields.get(name), at), "string")) {
                return new Version(List.of(name), Found.BY_NAME);
            }
        }
        return Version.NONE;
    }

    // what OpenAPI cannot say of a collection, in the reader's words
    private static List<String> silences(Operation operation, String name, String item) {
        List<String> notes = new ArrayList<>();
        List<Parameter> query = operation.query();
        Optional<String> sort = query.stream().map(Parameter::name)
                .filter(parameter -> Words.word(parameter) && SORTS.contains(Words.normal(parameter))).findFirst();
        notes.add("Order: the document does not say the order of the listing" + sort.map(parameter -> " without "
                + parameter).orElse("") + ", nor whether its paging holds while " + name + " change.");
        List<String> filters = query.stream().filter(parameter -> Words.word(parameter.name())
                        && !SORTS.contains(Words.normal(parameter.name())) && !values(parameter).isEmpty()
                        && SHAPES.stream().noneMatch(Words.normal(parameter.name())::contains))
                .map(Parameter::name).toList();
        notes.add(filters.isEmpty() ? "Completeness: the document does not say whether a listing gives every " + item
                + "." : "Completeness: the document does not say which " + name + " a listing gives without "
                + Words.listed(filters) + ".");
        notes.add("Deletions: the document does not say how a deleted " + item + " shows, if at all.");
        if (operation.answer().tooMany()) {
            notes.add("Limits: the document declares a 429 answer, and no limit or cost: write the source's.");
        }
        return notes;
    }

    // the options of the query the draft does not set: all but those of the paging
    private static List<QueryOption> unset(Operation operation, Set<String> used) {
        List<QueryOption> unset = new ArrayList<>();
        for (Parameter parameter : operation.query()) {
            if (Words.word(parameter.name()) && !used.contains(parameter.name())) {
                String fallback = parameter.schema() == null ? null
                        : OpenApiDocument.scalar(parameter.schema().get("default"));
                unset.add(new QueryOption(parameter.name(), parameter.required(), values(parameter),
                        Words.word(fallback) ? fallback : null));
            }
        }
        return unset;
    }

    // the values a parameter may take, those that are words: its enum, or its items' enum
    private static List<String> values(Parameter parameter) {
        Obj schema = parameter.schema();
        if (schema != null && OpenApiDocument.is(schema, "array") && schema.get(ITEMS) instanceof Obj items) {
            schema = items;
        }
        if (schema == null || !(schema.get("enum") instanceof Arr(List<Node> values))) {
            return List.of();
        }
        List<String> words = new ArrayList<>();
        for (Node value : values) {
            String text = OpenApiDocument.scalar(value);
            if (Words.word(text)) {
                words.add(text);
            }
        }
        return words;
    }

    // the name of a path: its last name that is not a parameter
    static String name(String path) {
        String name = ITEMS;
        for (String segment : path.split("/")) {
            if (!segment.isEmpty() && !PATH_PARAMETER.matcher(segment).matches()) {
                name = segment;
            }
        }
        return Words.word(name) ? name : ITEMS;
    }

    // the parameters of a path, in its order
    private static List<String> parameters(String path) {
        List<String> parameters = new ArrayList<>();
        Matcher parameter = PATH_PARAMETER.matcher(path);
        while (parameter.find()) {
            if (Words.word(parameter.group(1))) {
                parameters.add(parameter.group(1));
            }
        }
        return parameters;
    }

    // a path the reader takes: from the root, of at most 1,000 characters that show
    private static boolean readable(String path) {
        return path.startsWith("/") && Words.path(path);
    }
}
