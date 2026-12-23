package io.descoped.dc.apidoc.openapi;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;
import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import org.yaml.snakeyaml.LoaderOptions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A JSON or YAML document as a tree of objects, arrays and scalars, read with Jackson's streaming parser, hardened by
 * itself: objects and arrays nest at most {@value #MOST_DEPTH} deep, a key appears once in an object, a YAML anchor
 * or alias is refused (an alias is how a small YAML document grows into a large tree, the billion laughs), a YAML
 * stream holds one document, and the document is at most {@link ApiDocument#MOST_BYTES} bytes, which SnakeYAML is told
 * too (its own bound is 3 MB). Objects keep the document's order. A failure names the line and the column and says
 * what is wrong in the reader's own words, never the parser's, which may quote the document.
 */
final class Tree {

    /** The deepest an object or an array nests. */
    static final int MOST_DEPTH = 64;

    private static final StreamReadConstraints CONSTRAINTS = StreamReadConstraints.builder()
            // the tree's own bound comes first, at a place of its own
            .maxNestingDepth(MOST_DEPTH + 2)
            .maxDocumentLength(ApiDocument.MOST_BYTES)
            .build();
    private static final JsonFactory JSON = JsonFactory.builder().streamReadConstraints(CONSTRAINTS).build();
    private static final JsonFactory YAML = YAMLFactory.builder().loaderOptions(loaderOptions())
            .streamReadConstraints(CONSTRAINTS).build();
    private static final int BOM = 0xEF;

    private Tree() {
    }

    /** A value of the document. */
    sealed interface Node permits Obj, Arr, Scalar {
    }

    /**
     * An object: its fields in the document's order.
     *
     * @param fields the fields
     */
    record Obj(Map<String, Node> fields) implements Node {

        Node get(String name) {
            return fields.get(name);
        }
    }

    /**
     * An array.
     *
     * @param items its items
     */
    record Arr(List<Node> items) implements Node {
    }

    /**
     * A scalar: its text as the document wrote it, and its kind.
     *
     * @param text the text
     * @param kind the kind
     */
    record Scalar(String text, Kind kind) implements Node {
    }

    /** The kind of a scalar. */
    enum Kind {
        STRING, NUMBER, BOOLEAN, NULL, OTHER
    }

    /**
     * Reads a document: JSON when its first character is <code>{</code> or <code>[</code>, YAML otherwise, and YAML
     * too when a document that begins as JSON does is not well-formed JSON, as a YAML document in flow style is not.
     * A document of well-formed JSON is never read as YAML, so what the reader refuses in JSON, such as a key twice,
     * stays refused.
     *
     * @param bytes the document
     * @return its root
     * @throws ApiDocumentException if it is not well-formed, nests too deep, has a key twice, an anchor or an alias,
     *                              or more than one document
     */
    static Node read(byte[] bytes) throws ApiDocumentException {
        boolean json = json(bytes);
        Parse parse = parse(bytes, json);
        if (!parse.wellFormed() && json) {
            // not JSON: perhaps YAML in flow style, which begins with { as JSON does
            Parse flow = parse(bytes, false);
            if (flow.wellFormed()) {
                return flow.root();
            }
            throw Refusals.refused(Refusals.MALFORMED, parse.at(), "the document is not well-formed JSON, nor YAML,"
                    + " or is larger than the reader accepts");
        }
        if (!parse.wellFormed()) {
            throw Refusals.refused(Refusals.MALFORMED, parse.at(), "the document is not well-formed YAML, or is"
                    + " larger than the reader accepts");
        }
        return parse.root();
    }

    // a reading by a parser: the root, or the place where the parser found the text not well-formed
    private record Parse(Node root, boolean wellFormed, String at) {
    }

    private static Parse parse(byte[] bytes, boolean json) throws ApiDocumentException {
        String format = json ? "JSON" : "YAML";
        try (JsonParser parser = (json ? JSON : YAML).createParser(bytes)) {
            return parse(parser, json, format);
        } catch (JsonProcessingException e) {
            return new Parse(null, false, place(e.getLocation()));
        } catch (IOException | RuntimeException e) {
            // the parser's own failures: its class alone, never its message
            throw Refusals.refused(Refusals.MALFORMED, null, "the document cannot be read as " + format + " ("
                    + e.getClass().getName() + ")");
        }
    }

    private static Parse parse(JsonParser parser, boolean json, String format)
            throws IOException, ApiDocumentException {
        try {
            Node root = new Reading(parser, !json).value(parser.nextToken(), 0);
            if (parser.nextToken() != null) {
                throw Refusals.refused(Refusals.MORE_DOCUMENTS, place(parser.currentLocation()), "the file contains"
                        + " more than one " + format + " document; an OpenAPI document is one");
            }
            return new Parse(root, true, null);
        } catch (StreamConstraintsException _) {
            // a bound of the parser's, such as the digits of a number, which names no place: the parser's place
            throw Refusals.refused(Refusals.MALFORMED, place(parser.currentLocation()), "the document, or a number"
                    + " or a string in it, is longer than the reader accepts");
        }
    }

    // SnakeYAML's bound of a document, which is 3 MB unless it is told the reader's
    private static LoaderOptions loaderOptions() {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(ApiDocument.MOST_BYTES);
        return options;
    }

    // JSON when the first character after a byte order mark and white space opens an object or an array
    private static boolean json(byte[] bytes) {
        int i = bytes.length >= 3 && (bytes[0] & 0xFF) == BOM ? 3 : 0;
        while (i < bytes.length && Character.isWhitespace(bytes[i])) {
            i++;
        }
        return i < bytes.length && (bytes[i] == '{' || bytes[i] == '[');
    }

    private static String place(JsonLocation location) {
        if (location == null || location.getLineNr() < 1) {
            return null;
        }
        return "line " + location.getLineNr() + ", column " + location.getColumnNr();
    }

    // one reading of a document by its parser
    private record Reading(JsonParser parser, boolean yaml) {

        Node value(JsonToken token, int depth) throws IOException, ApiDocumentException {
            if (token == null) {
                throw Refusals.refused(Refusals.MALFORMED, place(parser.currentLocation()), "the document ends"
                        + " where a value is due");
            }
            plain();
            return switch (token) {
                case START_OBJECT -> object(depth + 1);
                case START_ARRAY -> array(depth + 1);
                case VALUE_STRING -> new Scalar(parser.getText(), Kind.STRING);
                case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> new Scalar(parser.getText(), Kind.NUMBER);
                case VALUE_TRUE, VALUE_FALSE -> new Scalar(parser.getText(), Kind.BOOLEAN);
                case VALUE_NULL -> new Scalar("", Kind.NULL);
                default -> new Scalar("", Kind.OTHER);
            };
        }

        private Obj object(int depth) throws IOException, ApiDocumentException {
            deep(depth);
            Map<String, Node> fields = new LinkedHashMap<>();
            JsonToken token = parser.nextToken();
            while (token == JsonToken.FIELD_NAME) {
                plain();
                String name = parser.currentName();
                if (fields.containsKey(name)) {
                    throw Refusals.refused(Refusals.DUPLICATE_KEY, place(parser.currentTokenLocation()), "a key"
                            + " appears twice in one object, so which value applies depends on the parser");
                }
                fields.put(name, value(parser.nextToken(), depth));
                token = parser.nextToken();
            }
            if (token != JsonToken.END_OBJECT) {
                throw Refusals.refused(Refusals.MALFORMED, place(parser.currentLocation()), "an object does not end");
            }
            return new Obj(Collections.unmodifiableMap(fields));
        }

        private Arr array(int depth) throws IOException, ApiDocumentException {
            deep(depth);
            List<Node> items = new ArrayList<>();
            JsonToken token = parser.nextToken();
            while (token != JsonToken.END_ARRAY) {
                items.add(value(token, depth));
                token = parser.nextToken();
            }
            return new Arr(Collections.unmodifiableList(items));
        }

        private void deep(int depth) throws ApiDocumentException {
            if (depth > MOST_DEPTH) {
                throw Refusals.refused(Refusals.TOO_DEEP, place(parser.currentTokenLocation()), "objects and"
                        + " arrays nest deeper than " + MOST_DEPTH);
            }
        }

        // a YAML anchor or alias is refused: an alias repeats what its anchor holds, as often as it is written
        private void plain() throws IOException, ApiDocumentException {
            if (!yaml) {
                return;
            }
            if (((YAMLParser) parser).isCurrentAlias() || parser.getObjectId() != null) {
                throw Refusals.refused(Refusals.ALIAS, place(parser.currentTokenLocation()), "a YAML anchor or"
                        + " alias is refused: an alias repeats its anchor's value, so a small document can be read"
                        + " as a very large one");
            }
        }
    }
}
