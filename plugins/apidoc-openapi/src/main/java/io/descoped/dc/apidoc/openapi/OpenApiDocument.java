package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Kind;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;
import io.descoped.dc.apidoc.openapi.Tree.Scalar;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * An OpenAPI 3.0 or 3.1 document as a tree, with its references followed: a reference within the document
 * (<code>#/...</code>, a JSON pointer) is followed, at most {@value #MOST_HOPS} in a row; a reference to anything else
 * (another file, a URL, an anchor of JSON Schema) is refused when the reader needs what it names, and never fetched.
 * Places are JSON pointers of the document's names, a name that is not a plain one shown as {@code *}.
 * <p>
 * References can make a small document a large one, as YAML's aliases can: a schema whose {@code allOf} or properties
 * refer to it, or to one another, many times over. So the schemas the reader looks at for one read are counted, and a
 * read that looks at more than {@value #VISITS_PER_VALUE} times the values of the document, and at least
 * {@value #LEAST_VISITS}, is refused ({@code openapi.too-complex}). The work of a read grows with the document, never
 * faster.
 */
final class OpenApiDocument {

    /** The most references followed in a row before the reader calls it a ring. */
    static final int MOST_HOPS = 32;
    /** The most levels of {@code allOf} a schema's properties are gathered from. */
    static final int MOST_ALL_OF = 8;
    /** The fewest schemas a read may look at before it is refused, however small the document. */
    static final int LEAST_VISITS = 100_000;
    /** How many times its values a read may look at a document's schemas, past {@link #LEAST_VISITS}. */
    static final int VISITS_PER_VALUE = 10;

    private static final Pattern VERSION = Pattern.compile("3\\.[01]\\.\\d{1,4}");
    // a name a pointer shows as it is
    private static final Pattern PLAIN = Pattern.compile("[\\w.$@{}:+/~-]{1,80}");
    private static final String REF = "$ref";
    private static final String ALL_OF = "allOf";
    private static final String PROPERTIES = "properties";

    private final Obj root;
    private final String version;
    // the most schemas this read looks at, and how many it has looked at
    private final long mostVisits;
    private long visits;

    private OpenApiDocument(Obj root, String version) {
        this.root = root;
        this.version = version;
        this.mostVisits = Math.max(LEAST_VISITS, VISITS_PER_VALUE * values(root));
    }

    /**
     * A property of a schema: its schema, whose references are not followed yet, and its place.
     *
     * @param schema the schema
     * @param at     its place
     */
    record Property(Node schema, String at) {
    }

    /**
     * Reads a document.
     *
     * @param bytes the bytes
     * @return the document
     * @throws ApiDocumentException if it is not a well-formed OpenAPI 3.0 or 3.1 document
     */
    static OpenApiDocument read(byte[] bytes) throws ApiDocumentException {
        if (!(Tree.read(bytes) instanceof Obj root)) {
            throw Refusals.refused(Refusals.VERSION, "#", "the document is not an object, as an OpenAPI document is");
        }
        if (root.get("swagger") != null) {
            throw Refusals.refused(Refusals.VERSION, "#/swagger", "Swagger 2.0 is not read: the reader reads"
                    + " OpenAPI 3.0 and 3.1");
        }
        String version = string(root.get("openapi"));
        if (version == null || !VERSION.matcher(version).matches()) {
            throw Refusals.refused(Refusals.VERSION, "#/openapi", "the reader reads OpenAPI 3.0 and 3.1, and the"
                    + " document declares another version or none");
        }
        return new OpenApiDocument(root, version);
    }

    Obj root() {
        return root;
    }

    String version() {
        return version;
    }

    /**
     * A value with its references followed.
     *
     * @param node the value, or {@code null}
     * @param at   its place
     * @return the value it is, or {@code null}
     * @throws ApiDocumentException if a reference goes to another document, points at nothing, or goes round, or
     *                              the read has looked at more schemas than it may
     */
    Node resolve(Node node, String at) throws ApiDocumentException {
        visit(at);
        Node current = node;
        String place = at;
        for (int hop = 0; current instanceof Obj object && string(object.get(REF)) != null; hop++) {
            if (hop == MOST_HOPS) {
                throw Refusals.refused(Refusals.REFERENCE, place, "references lead to references more than "
                        + MOST_HOPS + " times, or are circular");
            }
            String reference = string(object.get(REF));
            place = child(place, REF);
            if (!reference.startsWith("#")) {
                throw Refusals.refused(Refusals.REMOTE_REFERENCE, place, "a reference to another document is"
                        + " refused: the reader reads only the document it is given and fetches nothing");
            }
            current = target(reference.substring(1), place);
        }
        return current;
    }

    /**
     * An object with its references followed, or {@code null} when it is none.
     *
     * @param node the value, or {@code null}
     * @param at   its place
     * @return the object, or {@code null}
     * @throws ApiDocumentException if a reference cannot be followed
     */
    Obj object(Node node, String at) throws ApiDocumentException {
        return resolve(node, at) instanceof Obj object ? object : null;
    }

    /**
     * The name of the schema a value refers to under {@code #/components/schemas}, when it is a reference to one.
     *
     * @param node the value
     * @return the schema's name
     */
    static Optional<String> schemaName(Node node) {
        String prefix = "#/components/schemas/";
        if (node instanceof Obj object && string(object.get(REF)) instanceof String reference
                && reference.startsWith(prefix) && reference.indexOf('/', prefix.length()) < 0) {
            return Optional.of(reference.substring(prefix.length()));
        }
        return Optional.empty();
    }

    /**
     * The properties of a schema, by name, those of its {@code allOf} after its own, in the document's order; a
     * schema its {@code allOf} reaches more than once is gathered once.
     *
     * @param schema the schema, its references followed
     * @param at     its place
     * @return the properties, each with its place
     * @throws ApiDocumentException if a reference cannot be followed
     */
    Map<String, Property> properties(Obj schema, String at) throws ApiDocumentException {
        Map<String, Property> properties = new LinkedHashMap<>();
        gather(schema, at, 0, Collections.newSetFromMap(new IdentityHashMap<>()), properties);
        return properties;
    }

    private void gather(Obj schema, String at, int depth, Set<Obj> gathered, Map<String, Property> properties)
            throws ApiDocumentException {
        if (schema == null || depth > MOST_ALL_OF || !gathered.add(schema)) {
            return;
        }
        if (schema.get(PROPERTIES) instanceof Obj(Map<String, Node> own)) {
            String ownAt = child(at, PROPERTIES);
            own.forEach((name, property) -> properties.putIfAbsent(name, new Property(property, child(ownAt, name))));
        }
        if (schema.get(ALL_OF) instanceof Arr(List<Node> parts)) {
            String allOf = child(at, ALL_OF);
            for (int i = 0; i < parts.size(); i++) {
                String part = child(allOf, String.valueOf(i));
                gather(object(parts.get(i), part), part, depth + 1, gathered, properties);
            }
        }
    }

    /**
     * Whether the read has looked at more schemas than it may, so that it is refused wherever it goes on.
     *
     * @return whether it has
     */
    boolean spent() {
        return visits > mostVisits;
    }

    // one more schema looked at, refused past the read's most
    private void visit(String at) throws ApiDocumentException {
        if (++visits > mostVisits) {
            throw Refusals.refused(Refusals.TOO_COMPLEX, at, "the document's references lead the reader to visit"
                    + " more than " + mostVisits + " schemas, the most a document of its size allows: schemas that"
                    + " repeatedly refer to one another make a small document a very large one");
        }
    }

    // the values of a tree: its objects, arrays and scalars
    private static long values(Node root) {
        long values = 0;
        Deque<Node> left = new ArrayDeque<>();
        left.push(root);
        while (!left.isEmpty()) {
            Node node = left.pop();
            values++;
            switch (node) {
                case Obj(Map<String, Node> fields) -> fields.values().forEach(left::push);
                case Arr(List<Node> items) -> items.forEach(left::push);
                case Scalar _ -> {
                    // a scalar holds no more values
                }
            }
        }
        return values;
    }

    /**
     * Whether a schema is of a type: its {@code type} names it, alone or in a list (3.1); a schema without a type is
     * an array when it has {@code items} and an object when it has {@code properties} or {@code allOf}.
     *
     * @param schema the schema, or {@code null}
     * @param type   the type
     * @return whether it is
     */
    static boolean is(Obj schema, String type) {
        if (schema == null) {
            return false;
        }
        Node types = schema.get("type");
        if (types instanceof Scalar(String name, Kind kind) && kind == Kind.STRING) {
            return name.equals(type);
        }
        if (types instanceof Arr(List<Node> names)) {
            return names.stream().anyMatch(name -> type.equals(string(name)));
        }
        return switch (type) {
            case "array" -> schema.get("items") != null;
            case "object" -> schema.get(PROPERTIES) != null || schema.get(ALL_OF) != null;
            default -> false;
        };
    }

    /**
     * The text of a string, or {@code null} when the value is none.
     *
     * @param node the value, or {@code null}
     * @return the text, or {@code null}
     */
    static String string(Node node) {
        return node instanceof Scalar(String text, Kind kind) && kind == Kind.STRING ? text : null;
    }

    /**
     * The text of a string, a number or a boolean, or {@code null} when the value is none of them.
     *
     * @param node the value, or {@code null}
     * @return the text, or {@code null}
     */
    static String scalar(Node node) {
        return node instanceof Scalar(String text, Kind kind)
                && (kind == Kind.STRING || kind == Kind.NUMBER || kind == Kind.BOOLEAN) ? text : null;
    }

    /**
     * A whole number, or empty when the value is none.
     *
     * @param node the value, or {@code null}
     * @return the number
     */
    static Optional<Long> number(Node node) {
        if (node instanceof Scalar(String text, Kind kind) && kind == Kind.NUMBER) {
            try {
                return Optional.of(Long.parseLong(text));
            } catch (NumberFormatException _) {
                // a fraction or a number too large is no count of items
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * The place of a name under a place.
     *
     * @param at   the place
     * @param name the name
     * @return the place, the name escaped as a JSON pointer escapes it, or {@code *} when it is not a plain name
     */
    static String child(String at, String name) {
        return at + "/" + (PLAIN.matcher(name).matches() ? name.replace("~", "~0").replace("/", "~1") : "*");
    }

    // what a pointer within the document names
    private Node target(String fragment, String at) throws ApiDocumentException {
        if (fragment.isEmpty()) {
            return root;
        }
        if (!fragment.startsWith("/")) {
            throw Refusals.refused(Refusals.REFERENCE, at, "a reference within the document is not a JSON pointer");
        }
        Node node = root;
        for (String part : fragment.substring(1).split("/", -1)) {
            String name = name(part, at);
            node = switch (node) {
                case Obj object -> object.get(name);
                case Arr(List<Node> items) -> index(items, name);
                case Scalar _ -> null;
            };
            if (node == null) {
                throw Refusals.refused(Refusals.REFERENCE, at, "a reference within the document resolves to nothing");
            }
        }
        return node;
    }

    // a part of a pointer in a URI's fragment: percent-encoded, then ~1 for / and ~0 for ~
    private static String name(String part, String at) throws ApiDocumentException {
        try {
            return URLDecoder.decode(part.replace("+", "%2B"), StandardCharsets.UTF_8).replace("~1", "/")
                    .replace("~0", "~");
        } catch (IllegalArgumentException _) {
            throw Refusals.refused(Refusals.REFERENCE, at, "a reference within the document is not a JSON pointer");
        }
    }

    private static Node index(List<Node> items, String name) {
        try {
            int index = Integer.parseInt(name);
            return index >= 0 && index < items.size() ? items.get(index) : null;
        } catch (NumberFormatException _) {
            return null;
        }
    }
}
