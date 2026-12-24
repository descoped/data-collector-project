package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline.PageSize;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.apidoc.openapi.Operation.Parameter;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Kind;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;
import io.descoped.dc.apidoc.openapi.Tree.Scalar;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * How the pages of a {@code get} follow one another. OpenAPI has no word for paging, so the reader takes what a vendor
 * extension declares ({@code x-ms-pageable}, {@code x-speakeasy-pagination}), {@link Found#DECLARED}, and otherwise
 * what the names of the parameters and of the answer's fields suggest, {@link Found#BY_NAME}: a cursor field and a
 * parameter that sends it back, a next link, an offset, a page number. A {@code Link} header is declared, but dc does
 * not read one.
 */
final class Pagings {

    // the names, as Words.normal makes them, that suggest a meaning
    private static final Set<String> SIZES = Set.of("limit", "size", "pagesize", "perpage", "count", "top",
            "maxresults", "maxitems", "pagelimit");
    private static final String CURSOR = "cursor";
    private static final String OFFSET = "offset";
    private static final Set<String> CURSOR_PARAMETERS = Set.of(CURSOR, "after", "pagetoken", "nextpagetoken",
            "continuationtoken", "continuation", "nexttoken", "pagecursor", "starttoken");
    private static final Set<String> CURSOR_FIELDS = Set.of("nextcursor", CURSOR, "nextpagetoken", "pagetoken",
            "nexttoken", "continuationtoken", "continuation", "endcursor", "after");
    private static final Set<String> NEXT_LINKS = Set.of("next", "nextlink", "nexturl", "nextpageurl", "nexthref",
            "odatanextlink");
    private static final Set<String> OFFSETS = Set.of(OFFSET, "skip", "start", "startindex");
    private static final Set<String> PAGES = Set.of("page", "pagenumber", "pageno", "pageindex");
    // the deepest object of the answer a field is looked for in
    private static final int MOST_FIELD_DEPTH = 3;
    // a name of a JSONPath of names, as x-speakeasy-pagination writes one: no dot, bracket or white space
    private static final Pattern JSON_PATH_NAME = Pattern.compile("[^.\\[\\]\\s]+");
    private static final String SPEAKEASY = "x-speakeasy-pagination";
    private static final String LINK_HEADER = "api has no keyword for paging by a Link header (RFC 8288) yet";

    private Pagings() {
    }

    /**
     * What the reader found of a resource's paging.
     *
     * @param paging the paging
     * @param size   the size of a page it may be asked for, or {@code null}
     * @param used   the parameters of the query the paging sets or carries
     * @param split  the path to the items an extension declares, or {@code null}
     * @param notes  the reader's sentences on it
     */
    record Paged(Paging paging, PageSize size, Set<String> used, List<String> split, List<String> notes) {
    }

    // a field of the answer: its path from the answer, its schema and its place, and the schemas of the objects on
    // its path, the answer's first
    private record Field(List<String> path, Obj schema, String at, List<Obj> within) {

        // whether a schema is that of an object on the field's path, or the field's own
        boolean onPath(Obj other) {
            return other == schema || within.stream().anyMatch(each -> each == other);
        }
    }

    /**
     * The paging of an operation.
     *
     * @param document  the document
     * @param operation the operation
     * @return the paging
     * @throws ApiDocumentException if a reference cannot be followed
     */
    static Paged of(OpenApiDocument document, Operation operation) throws ApiDocumentException {
        Optional<Paged> declared = msPageable(document, operation);
        if (declared.isEmpty()) {
            declared = speakeasy(document, operation);
        }
        Paged paged = declared.isPresent() ? declared.get() : byName(document, operation);
        if (operation.answer().linkHeader() && !(paged.paging() instanceof Paging.LinkHeader)) {
            paged.notes().add("The response also declares a Link header. " + LINK_HEADER + ": the draft pages by the"
                    + " response body.");
        }
        return paged;
    }

    // ---- by the names of the parameters and the fields

    private static Paged byName(OpenApiDocument document, Operation operation) throws ApiDocumentException {
        List<Parameter> query = operation.query();
        Parameter size = first(query, SIZES, true);
        Set<String> used = new LinkedHashSet<>();
        List<String> notes = new ArrayList<>();
        if (size != null) {
            used.add(size.name());
        }
        PageSize pageSize = pageSize(size, Found.DECLARED);
        List<Field> fields = fields(document, operation.answer().schema(), operation.answer().at());
        Parameter cursor = first(query, CURSOR_PARAMETERS, false);
        Field cursorField = cursor == null ? null : field(fields, CURSOR_FIELDS);
        if (cursorField != null) {
            used.add(cursor.name());
            return new Paged(new Paging.Cursor(cursor.name(), cursorField.path(), Found.BY_NAME), pageSize, used,
                    null, notes);
        }
        Optional<List<String>> link = nextLink(fields);
        if (link.isPresent()) {
            query.stream().filter(parameter -> CURSOR_PARAMETERS.contains(Words.normal(parameter.name())))
                    .forEach(parameter -> used.add(parameter.name()));
            return new Paged(new Paging.NextLink(link.get(), Found.BY_NAME), pageSize, used, null, notes);
        }
        return counted(query, pageSize, used, notes, operation.answer().linkHeader());
    }

    // an offset or a page number in the query, else a Link header, else none
    private static Paged counted(List<Parameter> query, PageSize pageSize, Set<String> used, List<String> notes,
                                 boolean linkHeader) {
        Parameter offset = first(query, OFFSETS, true);
        if (offset != null) {
            used.add(offset.name());
            notes.add(offsetNote());
            return new Paged(new Paging.Offset(offset.name(), Found.BY_NAME), pageSize, used, null, notes);
        }
        Parameter page = first(query, PAGES, true);
        if (page != null) {
            used.add(page.name());
            return new Paged(pageNumber(page, Found.BY_NAME, notes), pageSize, used, null, notes);
        }
        if (linkHeader) {
            // the draft says that api's language does not read a Link header
            return new Paged(new Paging.LinkHeader(), pageSize, used, null, notes);
        }
        return new Paged(new Paging.NoPaging(), pageSize, used, null, notes);
    }

    private static String offsetNote() {
        return "The offset advances by the requested page size: if the service returns fewer than requested on a page"
                + " that is not the last, the next offset skips some. Verify that it returns as many as requested.";
    }

    private static Paging.PageNumber pageNumber(Parameter page, Found found, List<String> notes) {
        Optional<Long> first = page.schema() == null ? Optional.empty()
                : OpenApiDocument.number(page.schema().get("minimum"))
                .or(() -> OpenApiDocument.number(page.schema().get("default")));
        if (first.isEmpty() || first.get() < 0) {
            notes.add("The document does not specify the number of the first page: 1 is a guess.");
            return new Paging.PageNumber(page.name(), 1, found);
        }
        return new Paging.PageNumber(page.name(), first.get(), found);
    }

    // the first parameter whose name suggests the meaning, of a number when one is asked
    private static Parameter first(List<Parameter> query, Set<String> names, boolean number) {
        for (Parameter parameter : query) {
            if (Words.word(parameter.name()) && names.contains(Words.normal(parameter.name()))
                    && (number ? numeric(parameter.schema()) : text(parameter.schema()))) {
                return parameter;
            }
        }
        return null;
    }

    // the size of a page: the parameter's maximum, else its default
    private static PageSize pageSize(Parameter size, Found found) {
        if (size == null || size.schema() == null) {
            return null;
        }
        Optional<Long> most = OpenApiDocument.number(size.schema().get("maximum"))
                .or(() -> OpenApiDocument.number(size.schema().get("default")));
        return most.filter(value -> value >= 1).map(value -> new PageSize(size.name(), value, found)).orElse(null);
    }

    // the first field whose last name suggests the meaning, of text
    private static Field field(List<Field> fields, Set<String> names) {
        for (Field field : fields) {
            if (names.contains(Words.normal(field.path().getLast())) && text(field.schema())) {
                return field;
            }
        }
        return null;
    }

    // a field of text that names the next page, or an object of HAL with its href
    private static Optional<List<String>> nextLink(List<Field> fields) {
        for (Field field : fields) {
            if (!NEXT_LINKS.contains(Words.normal(field.path().getLast()))) {
                continue;
            }
            if (text(field.schema())) {
                return Optional.of(field.path());
            }
            if (field.schema().get("properties") instanceof Obj properties
                    && properties.get("href") instanceof Obj href && OpenApiDocument.is(href, "string")) {
                List<String> path = new ArrayList<>(field.path());
                path.add("href");
                return Optional.of(List.copyOf(path));
            }
        }
        return Optional.empty();
    }

    // the fields of the answer that are not arrays, by breadth, in the objects at most three deep; an object whose
    // schema is already one on its path is not looked into again
    private static List<Field> fields(OpenApiDocument document, Obj answer, String at) throws ApiDocumentException {
        List<Field> fields = new ArrayList<>();
        if (!OpenApiDocument.is(answer, "object")) {
            return fields;
        }
        Deque<Field> objects = new ArrayDeque<>();
        objects.add(new Field(List.of(), answer, at, List.of()));
        while (!objects.isEmpty()) {
            Field object = objects.poll();
            List<Obj> within = new ArrayList<>(object.within());
            within.add(object.schema());
            for (Map.Entry<String, OpenApiDocument.Property> property
                    : document.properties(object.schema(), object.at()).entrySet()) {
                String fieldAt = property.getValue().at();
                Obj schema = document.object(property.getValue().schema(), fieldAt);
                if (!Words.word(property.getKey()) || OpenApiDocument.is(schema, "array")) {
                    continue;
                }
                List<String> path = new ArrayList<>(object.path());
                path.add(property.getKey());
                Field field = new Field(List.copyOf(path), schema == null ? new Obj(Map.of()) : schema, fieldAt,
                        List.copyOf(within));
                fields.add(field);
                if (OpenApiDocument.is(schema, "object") && path.size() < MOST_FIELD_DEPTH && !object.onPath(schema)) {
                    objects.add(field);
                }
            }
        }
        return fields;
    }

    private static boolean numeric(Obj schema) {
        return schema == null || OpenApiDocument.is(schema, "integer") || OpenApiDocument.is(schema, "number");
    }

    private static boolean text(Obj schema) {
        return schema == null || OpenApiDocument.is(schema, "string")
                || schema.get("type") == null && schema.get("properties") == null && schema.get("items") == null;
    }

    // ---- what a vendor extension declares

    // Microsoft's AutoRest: x-ms-pageable with nextLinkName (null for one page) and itemName (value by default)
    private static Optional<Paged> msPageable(OpenApiDocument document, Operation operation)
            throws ApiDocumentException {
        Obj pageable = document.object(operation.get().get("x-ms-pageable"),
                OpenApiDocument.child(operation.at(), "x-ms-pageable"));
        if (pageable == null) {
            return Optional.empty();
        }
        Node next = pageable.get("nextLinkName");
        String item = Optional.ofNullable(OpenApiDocument.string(pageable.get("itemName"))).orElse("value");
        List<String> split = Words.word(item) ? List.of(item) : null;
        List<String> notes = new ArrayList<>();
        if (next instanceof Scalar(_, Kind kind) && kind == Kind.NULL) {
            notes.add("The document's x-ms-pageable declares that the response is one page.");
            return Optional.of(new Paged(new Paging.NoPaging(), null, new LinkedHashSet<>(), split, notes));
        }
        String name = OpenApiDocument.string(next);
        if (!Words.word(name)) {
            return Optional.empty();
        }
        notes.add("Paged as the document's x-ms-pageable declares.");
        return Optional.of(new Paged(new Paging.NextLink(List.of(name), Found.DECLARED), null,
                new LinkedHashSet<>(), split, notes));
    }

    // Speakeasy's x-speakeasy-pagination: offsetLimit, cursor or url, its inputs and its outputs as JSONPaths
    private static Optional<Paged> speakeasy(OpenApiDocument document, Operation operation)
            throws ApiDocumentException {
        Obj pagination = document.object(operation.get().get(SPEAKEASY),
                OpenApiDocument.child(operation.at(), SPEAKEASY));
        if (pagination == null) {
            return Optional.empty();
        }
        Map<String, Parameter> inputs = inputs(document, pagination, operation);
        Obj outputs = pagination.get("outputs") instanceof Obj object ? object : new Obj(Map.of());
        Parameter limit = inputs.get("limit");
        Set<String> used = new LinkedHashSet<>();
        inputs.values().forEach(parameter -> used.add(parameter.name()));
        List<String> split = jsonPath(outputs.get("results")).orElse(null);
        List<String> notes = new ArrayList<>();
        Optional<Paging> paging = speakeasyPaging(OpenApiDocument.string(pagination.get("type")), inputs, outputs,
                notes);
        if (paging.isEmpty()) {
            List<String> unread = new ArrayList<>();
            unread.add("The document's " + SPEAKEASY + " is not one the reader supports: its paging is derived from the"
                    + " names of the parameters.");
            Paged named = byName(document, operation);
            unread.addAll(named.notes());
            return Optional.of(new Paged(named.paging(), named.size(), named.used(), named.split(), unread));
        }
        notes.addFirst("Paged as the document's " + SPEAKEASY + " declares.");
        return Optional.of(new Paged(paging.get(), pageSize(limit, Found.DECLARED), used, split, notes));
    }

    private static Optional<Paging> speakeasyPaging(String type, Map<String, Parameter> inputs, Obj outputs,
                                                    List<String> notes) {
        return switch (type == null ? "" : type) {
            case "url" -> jsonPath(outputs.get("nextUrl")).filter(path -> !path.isEmpty())
                    .map(path -> new Paging.NextLink(path, Found.DECLARED));
            case CURSOR -> inputs.containsKey(CURSOR) ? jsonPath(outputs.get("nextCursor"))
                    .filter(path -> !path.isEmpty())
                    .map(path -> new Paging.Cursor(inputs.get(CURSOR).name(), path, Found.DECLARED))
                    : Optional.empty();
            case "offsetLimit" -> offsetLimit(inputs, notes);
            default -> Optional.empty();
        };
    }

    private static Optional<Paging> offsetLimit(Map<String, Parameter> inputs, List<String> notes) {
        if (inputs.containsKey(OFFSET)) {
            notes.add(offsetNote());
            return Optional.of(new Paging.Offset(inputs.get(OFFSET).name(), Found.DECLARED));
        }
        if (inputs.containsKey("page")) {
            return Optional.of(pageNumber(inputs.get("page"), Found.DECLARED, notes));
        }
        return Optional.empty();
    }

    // the inputs of the query, by their type: offset, page, limit, cursor
    private static Map<String, Parameter> inputs(OpenApiDocument document, Obj pagination, Operation operation)
            throws ApiDocumentException {
        Map<String, Parameter> inputs = new LinkedHashMap<>();
        if (!(pagination.get("inputs") instanceof Arr(List<Node> items))) {
            return inputs;
        }
        for (Node item : items) {
            Obj input = document.object(item, operation.at());
            String name = input == null ? null : OpenApiDocument.string(input.get("name"));
            String type = input == null ? null : OpenApiDocument.string(input.get("type"));
            String in = input == null ? null : OpenApiDocument.string(input.get("in"));
            if (Words.word(name) && type != null && "parameters".equals(in)) {
                operation.query().stream().filter(parameter -> parameter.name().equals(name)).findFirst()
                        .ifPresent(parameter -> inputs.putIfAbsent(type, parameter));
            }
        }
        return inputs;
    }

    // a JSONPath of names from the root, such as $.links.next; empty for $ alone
    private static Optional<List<String>> jsonPath(Node node) {
        String path = OpenApiDocument.string(node);
        if (path == null || !path.startsWith("$")) {
            return Optional.empty();
        }
        if (path.length() == 1) {
            return Optional.of(List.of());
        }
        if (path.charAt(1) != '.') {
            return Optional.empty();
        }
        List<String> names = List.of(path.substring(2).split("\\.", -1));
        return names.stream().allMatch(name -> JSON_PATH_NAME.matcher(name).matches() && Words.word(name))
                ? Optional.of(names) : Optional.empty();
    }
}
