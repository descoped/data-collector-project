package io.descoped.dc.api.grammar;

/**
 * What an author writes in a slot of a connector's word: one of the kinds of slot of the core, each read by dc.
 */
public enum SlotKind {

    /** A name of the language: {@code fiction}. In the tree, a {@link Field.Name}. */
    NAME("name"),
    /** A name, or a string of plain text without a placeholder: {@code fiction} or {@code "Science fiction"}. In the tree, a {@link Field.Name}. */
    DATA_NAME("data-name"),
    /** A string, which may hold placeholders: {@code "/books/${id}"}. In the tree, a {@link Field.Text} of a template. */
    STRING("string"),
    /** A whole number, 0 or more. In the tree, a {@link Field.Number}. */
    NUMBER("number"),
    /** A duration, such as {@code 15s}. In the tree, a {@link Field.Time}. */
    DURATION("duration"),
    /** A value: a string, a number, {@code true}, {@code false}, a setting or a call. In the tree, a {@link Field.Text}. */
    VALUE("value");

    private final String written;

    SlotKind(String written) {
        this.written = written;
    }

    /**
     * The kind as the language's tables and documents write it: {@code data-name}.
     *
     * @return the kind
     */
    public String written() {
        return written;
    }
}
