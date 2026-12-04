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
 * <p>
 * {@link #shape} writes what the formatter keeps of a tree, to compare the tree of a text with the tree of its
 * formatted text. It leaves out exactly these: every span; the blank line counts ({@code Leading.blankLines},
 * {@code Comment.blankLinesBefore}); where an inner comment is (a statement's comments before it and between its
 * tokens are one list, in order, with no anchor); and the white space at the end of a comment.
 */
final class SyntaxDump {

    private final boolean shape;
    private final StringBuilder out = new StringBuilder();

    private SyntaxDump(boolean shape) {
        this.shape = shape;
    }

    static String dump(Record tree) {
        SyntaxDump dump = new SyntaxDump(false);
        dump.node(0, null, tree);
        return dump.out.toString();
    }

    static String shape(Record tree) {
        SyntaxDump dump = new SyntaxDump(true);
        dump.node(0, null, tree);
        return dump.out.toString();
    }

    private void node(int indent, String label, Record node) {
        StringBuilder line = new StringBuilder("  ".repeat(indent));
        if (label != null) {
            line.append(label).append(' ');
        }
        line.append(node.getClass().getSimpleName());
        RecordComponent[] components = node.getClass().getRecordComponents();
        for (RecordComponent component : components) {
            Object value = value(node, component);
            if (value instanceof Span span) {
                if (!shape) {
                    line.append(' ').append(span.start()).append('-').append(span.end()).append(' ')
                            .append(span.line()).append(':').append(span.column());
                }
            } else if (shape && node instanceof Comment comment) {
                if (component.getName().equals("text")) {
                    line.append(" text=").append(plain(comment.text().stripTrailing()));
                }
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
                trivia(indent + 1, trivia);
            } else if (value instanceof Leading leading) {
                leading(indent + 1, component.getName(), leading);
            } else if (value == null) {
                out.append(indentation).append(component.getName()).append(" null\n");
            } else if (value instanceof List<?> list) {
                out.append(indentation).append(component.getName()).append(list.isEmpty() ? " []\n" : "\n");
                for (Object element : list) {
                    node(indent + 2, null, (Record) element);
                }
            } else {
                node(indent + 1, component.getName(), (Record) value);
            }
        }
    }

    // trivia, compact: the blank lines and comments before, the inner comments, the comment at the line end
    private void trivia(int indent, Trivia trivia) {
        leading(indent, "trivia", trivia.leading());
        for (InnerComment inner : trivia.inner()) {
            node(indent + 1, shape ? "before" : "inner afterToken=" + inner.afterToken(), inner.comment());
        }
        if (trivia.lineEnd() != null) {
            node(indent + 1, "lineEnd", trivia.lineEnd());
        }
    }

    private void leading(int indent, String label, Leading leading) {
        out.append("  ".repeat(indent)).append(label);
        if (!shape) {
            out.append(" blankLines=").append(leading.blankLines());
        }
        out.append('\n');
        for (Comment comment : leading.comments()) {
            node(indent + 1, "before", comment);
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

    private boolean isEmpty(Object value) {
        return (value instanceof Leading leading && isEmpty(leading))
                || (value instanceof Trivia trivia && isEmpty(trivia.leading()) && trivia.inner().isEmpty()
                && trivia.lineEnd() == null);
    }

    // in a shape, blank lines alone are not written
    private boolean isEmpty(Leading leading) {
        return Leading.NONE.equals(leading) || (shape && leading.comments().isEmpty());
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
