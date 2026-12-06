package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Map;

/**
 * Writes JSON for {@link FeatureDocument}, with nothing but the JDK: an object is a {@link Map} (its keys in its
 * order), an array a {@link List}, and a value a {@link String}, an {@link Integer}, a {@link Boolean} or
 * {@code null}. The layout is fixed, so the same value always gives the same text: an object or an array that holds
 * no object and no array is on one line (<code>{"code": "...", "meaning": "..."}</code>, {@code []}); any other has
 * one member or element on a line, two spaces deeper than the line that opens it; and the text ends with a line
 * feed.
 */
final class Json {

    private static final String INDENT = "  ";

    private Json() {
    }

    /**
     * The value as JSON.
     *
     * @param value the value
     * @return the text, ending with a line feed
     * @throws IllegalArgumentException if the value holds something else than the types above
     */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, 0, out);
        return out.append('\n').toString();
    }

    private static void write(Object value, int depth, StringBuilder out) {
        switch (value) {
            case null -> out.append("null");
            case String text -> string(text, out);
            case Integer number -> out.append(number);
            case Boolean bool -> out.append(bool);
            case Map<?, ?> object -> object(object, depth, out);
            case List<?> array -> array(array, depth, out);
            default -> throw new IllegalArgumentException("not a JSON value: " + value.getClass().getName());
        }
    }

    // an object or an array that holds no object and no array, also an empty one, is on one line
    private static boolean flat(Iterable<?> values) {
        for (Object value : values) {
            if (value instanceof Map<?, ?> || value instanceof List<?>) {
                return false;
            }
        }
        return true;
    }

    private static void object(Map<?, ?> object, int depth, StringBuilder out) {
        if (flat(object.values())) {
            out.append('{');
            String separator = "";
            for (Map.Entry<?, ?> member : object.entrySet()) {
                out.append(separator);
                string((String) member.getKey(), out);
                out.append(": ");
                write(member.getValue(), depth, out);
                separator = ", ";
            }
            out.append('}');
            return;
        }
        out.append("{\n");
        int left = object.size();
        for (Map.Entry<?, ?> member : object.entrySet()) {
            out.append(INDENT.repeat(depth + 1));
            string((String) member.getKey(), out);
            out.append(": ");
            write(member.getValue(), depth + 1, out);
            out.append(--left > 0 ? ",\n" : "\n");
        }
        out.append(INDENT.repeat(depth)).append('}');
    }

    private static void array(List<?> array, int depth, StringBuilder out) {
        if (flat(array)) {
            out.append('[');
            String separator = "";
            for (Object element : array) {
                out.append(separator);
                write(element, depth, out);
                separator = ", ";
            }
            out.append(']');
            return;
        }
        out.append("[\n");
        int left = array.size();
        for (Object element : array) {
            out.append(INDENT.repeat(depth + 1));
            write(element, depth + 1, out);
            out.append(--left > 0 ? ",\n" : "\n");
        }
        out.append(INDENT.repeat(depth)).append(']');
    }

    private static void string(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
