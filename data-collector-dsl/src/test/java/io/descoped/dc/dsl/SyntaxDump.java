package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.List;

/**
 * A syntax tree as plain text, for the golden files: one line per node, in the order of its record components, with
 * its span (<code>start-end line:column</code>) and its plain properties on the node's line, and one line per
 * property that is a node, a list or {@code null}. Trivia are written compactly, and left out when empty.
 */
final class SyntaxDump {

    private SyntaxDump() {
    }

    static String dump(Record tree) {
        StringBuilder out = new StringBuilder();
        node(out, 0, null, tree);
        return out.toString();
    }

    private static void node(StringBuilder out, int indent, String label, Record node) {
        StringBuilder line = new StringBuilder("  ".repeat(indent));
        if (label != null) {
            line.append(label).append(' ');
        }
        line.append(node.getClass().getSimpleName());
        RecordComponent[] components = node.getClass().getRecordComponents();
        for (RecordComponent component : components) {
            Object value = value(node, component);
            if (value instanceof Span span) {
                line.append(' ').append(span.start()).append('-').append(span.end()).append(' ')
                        .append(span.line()).append(':').append(span.column());
            } else if (isPlain(component.getType())) {
                line.append(' ').append(component.getName()).append('=').append(plain(value));
            }
        }
        out.append(line).append('\n');
        for (RecordComponent component : components) {
            Object value = value(node, component);
            if (value instanceof Span || isPlain(component.getType()) || isEmpty(value)) {
                continue;
            }
            String indentation = "  ".repeat(indent + 1);
            if (value instanceof Trivia trivia) {
                trivia(out, indent + 1, trivia);
            } else if (value instanceof Leading leading) {
                leading(out, indent + 1, component.getName(), leading);
            } else if (value == null) {
                out.append(indentation).append(component.getName()).append(" null\n");
            } else if (value instanceof List<?> list) {
                out.append(indentation).append(component.getName()).append(list.isEmpty() ? " []\n" : "\n");
                for (Object element : list) {
                    node(out, indent + 2, null, (Record) element);
                }
            } else {
                node(out, indent + 1, component.getName(), (Record) value);
            }
        }
    }

    // trivia, compact: the blank lines and comments before, the inner comments, the comment at the line end
    private static void trivia(StringBuilder out, int indent, Trivia trivia) {
        leading(out, indent, "trivia", trivia.leading());
        for (InnerComment inner : trivia.inner()) {
            node(out, indent + 1, "inner afterToken=" + inner.afterToken(), inner.comment());
        }
        if (trivia.lineEnd() != null) {
            node(out, indent + 1, "lineEnd", trivia.lineEnd());
        }
    }

    private static void leading(StringBuilder out, int indent, String label, Leading leading) {
        out.append("  ".repeat(indent)).append(label).append(" blankLines=").append(leading.blankLines()).append('\n');
        for (Comment comment : leading.comments()) {
            node(out, indent + 1, "before", comment);
        }
    }

    private static Object value(Record node, RecordComponent component) {
        try {
            return component.getAccessor().invoke(node);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isPlain(Class<?> type) {
        return type.isPrimitive() || type == String.class || type.isEnum();
    }

    private static boolean isEmpty(Object value) {
        return Leading.NONE.equals(value)
                || (value instanceof Trivia trivia && Leading.NONE.equals(trivia.leading()) && trivia.inner().isEmpty()
                && trivia.lineEnd() == null);
    }

    private static String plain(Object value) {
        if (value instanceof String text) {
            return quoted(text);
        }
        return String.valueOf(value);
    }

    static String quoted(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < ' ') {
                        out.append(String.format("U+%04X", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
