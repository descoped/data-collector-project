package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline.QueryOption;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.apidoc.openapi.OpenApiDocument.Property;
import io.descoped.dc.apidoc.openapi.Operation.Parameter;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;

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
    private static final String ARRAY = "array";
    private static final String NUMBER = "number";

    private final OpenApiDocument document;

    Listings(OpenApiDocument document) {
        this.document = document;
    }

    /**
     * The paths of the document whose {@code get} answers a list, in its order, each one a draft takes as
     * {@link #resource} does; a path that cannot be read, or whose answer cannot be followed within the document, is
     * left out.
     *
     * @return the paths
     * @throws ApiDocumentException if the document's references lead the reader to look at more than it may
     */
    List<String> paths() throws ApiDocumentException {
        List<String> paths = new ArrayList<>();
        if (!(document.root().get("paths") instanceof Obj(Map<String, Node> all))) {
            return paths;
        }
        for (String path : all.keySet()) {
            if (readable(path) && listing(path)) {
                paths.add(path);
            }
        }
        return paths;
    }

    private boolean listing(String path) throws ApiDocumentException {
        try {
            Operation operation = Operation.of(document, path);
            return operation != null && shape(operation, Pagings.of(document, operation).split()).isPresent();
        } catch (ApiDocumentException e) {
            if (document.spent()) {
                // a document that makes the reader look at too much is refused, not listed in part
                throw e;
            }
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
                operation.at(), "the response of GET " + shown + " contains no list a draft could use"));
        String name = name(path);
        String item = Words.singular(name);
        List<String> notes = new ArrayList<>(shape.notes());
        notes.addAll(paged.notes());
        Map<String, Property> fields = shape.item() == null ? Map.of()
                : document.properties(shape.item(), shape.at());
        List<List<String>> key = key(fields);
        Version version = version(fields);
        notes.addAll(silences(operation, name, item));
        ItemShape items = new ItemShape(item, shape.split(), key, Found.BY_NAME, version.field(), version.found(),
                null);
        return new Resource(name, path, parameters(path), items, paged.paging(), paged.size(), new Changes.NoChanges(),
                unset(operation, paged.used()), List.of(), Logins.names(document, operation), notes);
    }

    // what the answer's list is: its path, its item's schema and the item's place, and the reader's notes on it
    private record Shape(List<String> split, Obj item, String at, List<String> notes) {
    }

    // the answer's list: the answer itself when it is an array, else the array an extension declares, or the first
    // array of the object
    private Optional<Shape> shape(Operation operation, List<String> declared) throws ApiDocumentException {
        Obj answer = operation.answer().schema();
        String at = operation.answer().at();
        if (OpenApiDocument.is(answer, ARRAY)) {
            return Optional.of(item(answer, List.of(), at, List.of()));
        }
        if (!OpenApiDocument.is(answer, "object")) {
            return Optional.empty();
        }
        if (declared != null) {
            Property array = at(answer, declared, at);
            Obj schema = array == null ? null : document.object(array.schema(), array.at());
            return OpenApiDocument.is(schema, ARRAY) ? Optional.of(item(schema, declared, array.at(), List.of()))
                    : Optional.empty();
        }
        return firstArray(answer, at);
    }

    // the first array of an object's properties, with a note when it has more
    private Optional<Shape> firstArray(Obj answer, String at) throws ApiDocumentException {
        List<String> arrays = new ArrayList<>();
        Obj first = null;
        String firstAt = null;
        for (Map.Entry<String, Property> property : document.properties(answer, at).entrySet()) {
            Obj schema = document.object(property.getValue().schema(), property.getValue().at());
            if (Words.word(property.getKey()) && OpenApiDocument.is(schema, ARRAY)) {
                arrays.add(property.getKey());
                if (first == null) {
                    first = schema;
                    firstAt = property.getValue().at();
                }
            }
        }
        if (first == null) {
            return Optional.empty();
        }
        List<String> notes = arrays.size() == 1 ? List.of() : List.of("The response contains several lists: "
                + Words.listed(arrays.subList(1, arrays.size())) + ". The draft takes the first, " + arrays.getFirst()
                + ".");
        return Optional.of(item(first, List.of(arrays.getFirst()), firstAt, notes));
    }

    // the property at a path of names of an object's properties, or null when there is none
    private Property at(Obj schema, List<String> path, String at) throws ApiDocumentException {
        Obj current = schema;
        String place = at;
        Property property = null;
        for (String name : path) {
            property = current == null ? null : document.properties(current, place).get(name);
            if (property == null) {
                return null;
            }
            place = property.at();
            current = document.object(property.schema(), place);
        }
        return property;
    }

    // the items of an array at its place
    private Shape item(Obj array, List<String> split, String at, List<String> notes) throws ApiDocumentException {
        Node items = array.get(ITEMS);
        List<String> all = new ArrayList<>(notes);
        OpenApiDocument.schemaName(items).filter(Words::word)
                .ifPresent(schema -> all.add("Its items are of the schema " + schema + "."));
        String itemsAt = OpenApiDocument.child(at, ITEMS);
        return new Shape(split, document.object(items, itemsAt), itemsAt, all);
    }

    // a field whose name suggests an id
    private static List<List<String>> key(Map<String, Property> fields) {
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
    private Version version(Map<String, Property> fields) throws ApiDocumentException {
        Property field = fields.get(VERSION);
        Obj version = field == null ? null : document.object(field.schema(), field.at());
        if (OpenApiDocument.is(version, "integer") || OpenApiDocument.is(version, NUMBER)
                || OpenApiDocument.is(version, "string")) {
            return new Version(List.of(VERSION), Found.BY_NAME);
        }
        if (OpenApiDocument.is(version, "object")) {
            Property number = document.properties(version, field.at()).get(NUMBER);
            if (number != null && OpenApiDocument.is(document.object(number.schema(), number.at()), "integer")) {
                return new Version(List.of(VERSION, NUMBER), Found.BY_NAME);
            }
        }
        for (String name : ETAGS) {
            Property etag = fields.get(name);
            if (etag != null && OpenApiDocument.is(document.object(etag.schema(), etag.at()), "string")) {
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
        notes.add("Order: the document does not specify the order of the listing" + sort.map(parameter -> " without "
                + parameter).orElse("") + ", nor whether its paging stays consistent while " + name + " change.");
        List<String> filters = query.stream().filter(parameter -> Words.word(parameter.name())
                        && !SORTS.contains(Words.normal(parameter.name())) && !values(parameter).isEmpty()
                        && SHAPES.stream().noneMatch(Words.normal(parameter.name())::contains))
                .map(Parameter::name).toList();
        notes.add(filters.isEmpty() ? "Completeness: the document does not specify whether a listing returns every "
                + item
                + "." : "Completeness: the document does not specify which " + name + " a listing returns without "
                + Words.listed(filters) + ".");
        notes.add("Deletions: the document does not specify how a deleted " + item + " appears, if at all.");
        if (operation.answer().tooMany()) {
            notes.add("Limits: the document declares a 429 response, and no limit or cost: write the source's.");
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
        if (schema != null && OpenApiDocument.is(schema, ARRAY) && schema.get(ITEMS) instanceof Obj items) {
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
