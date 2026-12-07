package io.descoped.dc.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;

import java.io.UncheckedIOException;

/**
 * A value written as indented JSON, as the server's answers and reports are.
 */
public final class PrettyJson {

    private static final ObjectWriter WRITER = new ObjectMapper().writerWithDefaultPrettyPrinter();

    private PrettyJson() {
    }

    /**
     * Writes a value as indented JSON.
     *
     * @param value the value: a JSON node, or an object Jackson writes
     * @return the JSON
     * @throws UncheckedIOException if the value cannot be written
     */
    public static String of(Object value) {
        try {
            return WRITER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
