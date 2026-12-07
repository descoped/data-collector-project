package io.descoped.dc.core.document;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.function.Consumer;

/**
 * The document parser of {@code JqPath} queries: serializes and deserializes JSON documents. It does not deserialize
 * by tokens.
 */
public class JqPathParser implements DocumentParserFeature {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Creates a parser.
     */
    public JqPathParser() {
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
            throw new RuntimeException(e);
        }
    }

    @Override
    public void tokenDeserializer(InputStream source, Consumer<Object> entryCallback) {
        throw new UnsupportedOperationException();
    }
}
