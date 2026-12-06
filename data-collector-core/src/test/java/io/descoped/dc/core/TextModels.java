package io.descoped.dc.core;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * The model of a specification for a test of what the model holds: read from its text, and, for a value the text
 * cannot say (an expression without its closing brace, a name that is empty), with a placeholder of the text put in
 * its place.
 */
public final class TextModels {

    private TextModels() {
    }

    /**
     * The model of a text; a text with a diagnostic fails the test with it.
     *
     * @param text the text of a specification
     * @return the model
     */
    public static Specification read(String text) {
        ReadResult read = SpecificationReader.read("test.dc", text);
        if (read.hasErrors()) {
            fail("the text has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }

    /**
     * The model of a text with every text in it that equals a placeholder replaced: the text of a value, a query or a
     * name, and a key of a map, in its place.
     *
     * @param text        the text of a specification
     * @param placeholder the placeholder
     * @param replacement what the model holds in its place
     * @return the model
     */
    public static Specification read(String text, String placeholder, String replacement) {
        return (Specification) replace(read(text), placeholder, replacement);
    }

    private static Object replace(Object value, String placeholder, String replacement) {
        return switch (value) {
            case null -> null;
            case String text -> text.equals(placeholder) ? replacement : text;
            case List<?> list -> {
                List<Object> copy = new ArrayList<>();
                list.forEach(element -> copy.add(replace(element, placeholder, replacement)));
                yield copy;
            }
            case Map<?, ?> map -> {
                Map<Object, Object> copy = new LinkedHashMap<>();
                map.forEach((key, element) -> copy.put(replace(key, placeholder, replacement),
                        replace(element, placeholder, replacement)));
                yield copy;
            }
            case Record part -> replaced(part, placeholder, replacement);
            default -> value;
        };
    }

    // through the canonical constructor on purpose: a record that refuses the replacement fails the test, and some
    // cases are about the model refusing a value
    private static Record replaced(Record original, String placeholder, String replacement) {
        RecordComponent[] components = original.getClass().getRecordComponents();
        Object[] values = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        try {
            for (int index = 0; index < components.length; index++) {
                values[index] = replace(components[index].getAccessor().invoke(original), placeholder, replacement);
                types[index] = components[index].getType();
            }
            Constructor<?> constructor = original.getClass().getDeclaredConstructor(types);
            return (Record) constructor.newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
