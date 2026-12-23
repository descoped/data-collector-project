package io.descoped.dc.core.document;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.core.security.Masking;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.function.Consumer;

/**
 * The document parser of {@code JsonToken} queries: serializes and deserializes JSON documents, and reads a JSON
 * array as a stream of tokens, one object at a time.
 */
public class JsonTokenParser implements DocumentParserFeature {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Creates a parser.
     */
    public JsonTokenParser() {
        // the mapper is shared
    }

    /**
     * @param document ObjectNode (JsonNode or ArrayNode)
     * @return byte array
     */
    @Override
    public byte[] serialize(Object document) {
        try {
            return JSON.writeValueAsString(document).getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param source json byte array
     * @return JsonNode
     */
    @Override
    public Object deserialize(byte[] source) {
        try {
            return JSON.readTree(source);
        } catch (IOException e) {
            // Jackson's message shows a token of the document: its class and place, not the cause
            throw new QueryException("Error parsing " + Masking.body(source, "application/json") + ": "
                    + ParseFailure.of(e));
        }
    }

    @Override
    public void tokenDeserializer(InputStream source, Consumer<Object> entryCallback) {
        try {
            JsonFactory jsonfactory = new JsonFactory();
            try (BufferedInputStream bis = new BufferedInputStream(source)) {
                try (com.fasterxml.jackson.core.JsonParser parser = jsonfactory.createParser(bis)) {
                    // fail if json is not an array
                    if (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.START_ARRAY) {
                        throw new IllegalStateException("Array node NOT found!");
                    }

                    // read array tokens: each element an object, to the array's end
                    long index = 0;
                    com.fasterxml.jackson.core.JsonToken token;
                    while ((token = parser.nextToken()) == com.fasterxml.jackson.core.JsonToken.START_OBJECT) {
                        JsonNode jsonNode = JSON.readValue(parser, JsonNode.class);
                        entryCallback.accept(jsonNode);
                        index++;
                    }
                    if (token != com.fasterxml.jackson.core.JsonToken.END_ARRAY) {
                        throw new QueryException("json-items returns each object of a JSON array: the element at index "
                                + index + " is " + kind(token));
                    }
                }
            }
        } catch (IOException e) {
            // Jackson's message shows a token of the document: its class and place, not the cause
            throw new QueryException("Error reading the JSON tokens: " + ParseFailure.of(e));
        }
    }

    // the kind of JSON value a token starts, never its value
    private static String kind(com.fasterxml.jackson.core.JsonToken token) {
        if (token == null) {
            return "missing: the array is cut short";
        }
        return switch (token) {
            case VALUE_NULL -> "a null";
            case VALUE_TRUE, VALUE_FALSE -> "a boolean";
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> "a number";
            case VALUE_STRING -> "a string";
            case START_ARRAY -> "an array";
            default -> "no value";
        };
    }
}
