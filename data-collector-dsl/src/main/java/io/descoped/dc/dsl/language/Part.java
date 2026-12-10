package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * One part of what follows a word in its statement, in order: a word, a sign, a slot for something the author writes
 * (a name, a string, a value, a query, ...), a group that may be left out, a choice of groups, a group that repeats,
 * or the block the statement opens. Together the parts of a word are its grammar, as an editor reads it to say what
 * comes next.
 */
public sealed interface Part {

    /**
     * A word that is written as it is, such as {@code jwt} after the name of an identity, or {@code key} after the
     * query of {@code items}. It belongs to the statement it stands in.
     *
     * @param word the word
     */
    record Keyword(String word) implements Part {

        /**
         * Creates the part.
         *
         * @param word the word
         */
        public Keyword {
            Objects.requireNonNull(word, "word");
        }
    }

    /**
     * A sign that is written as it is: {@code =}, {@code (}, {@code )}, {@code ,}, {@code .}, {@code +} or
     * {@code -}.
     *
     * @param sign the sign
     */
    record Sign(String sign) implements Part {

        /**
         * Creates the part.
         *
         * @param sign the sign
         */
        public Sign {
            Objects.requireNonNull(sign, "sign");
        }
    }

    /**
     * Something the author writes: its kind, which a feature defines ({@link SlotKind}), its role in the statement,
     * for people, and the name a connector reads what was written there by.
     *
     * @param kind the kind, such as {@code name}, {@code string}, {@code value} or {@code query}
     * @param role what it is in the statement, such as {@code the topic}
     * @param name the name of the slot, unique among the slots of its word, in a word of a connector; {@code null}
     *             in the tables of the built-in features, whose grammars read the slots by their place
     */
    record Slot(String kind, String role, String name) implements Part {

        /**
         * Creates the part.
         *
         * @param kind the kind
         * @param role the role
         * @param name the name, or {@code null}
         */
        public Slot {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(role, "role");
        }
    }

    /**
     * Parts that may be left out, all of them or none.
     *
     * @param parts the parts
     */
    record Option(List<Part> parts) implements Part {

        /**
         * Creates the part; the list is copied.
         *
         * @param parts the parts
         */
        public Option {
            parts = List.copyOf(parts);
        }
    }

    /**
     * One of several groups of parts.
     *
     * @param choices the groups
     */
    record Choice(List<List<Part>> choices) implements Part {

        /**
         * Creates the part; the lists are copied.
         *
         * @param choices the groups
         */
        public Choice {
            choices = choices.stream().map(List::copyOf).toList();
        }
    }

    /**
     * Parts written once or more, with a separator between two.
     *
     * @param parts     the parts
     * @param separator the sign between two, such as {@code ,}
     */
    record Repeat(List<Part> parts, String separator) implements Part {

        /**
         * Creates the part; the list is copied.
         *
         * @param parts     the parts, one at least
         * @param separator the separator
         * @throws IllegalArgumentException if there is no part
         */
        public Repeat {
            parts = List.copyOf(parts);
            if (parts.isEmpty()) {
                throw new IllegalArgumentException("a repeat repeats one part at least");
            }
            Objects.requireNonNull(separator, "separator");
        }
    }

    /**
     * The block the statement opens, in braces: its lines are the words of that block.
     *
     * @param block the name of the block
     */
    record Opens(String block) implements Part {

        /**
         * Creates the part.
         *
         * @param block the name of the block
         */
        public Opens {
            Objects.requireNonNull(block, "block");
        }
    }

    /**
     * A word.
     *
     * @param word the word
     * @return the part
     */
    static Part keyword(String word) {
        return new Keyword(word);
    }

    /**
     * A sign.
     *
     * @param sign the sign
     * @return the part
     */
    static Part sign(String sign) {
        return new Sign(sign);
    }

    /**
     * A slot.
     *
     * @param kind the kind
     * @param role the role
     * @return the part
     */
    static Part slot(String kind, String role) {
        return new Slot(kind, role, null);
    }

    /**
     * A slot with a name, as a connector's words have.
     *
     * @param name the name the connector reads it by
     * @param kind the kind
     * @param role the role
     * @return the part
     */
    static Part named(String name, String kind, String role) {
        return new Slot(kind, role, Objects.requireNonNull(name, "name"));
    }

    /**
     * Parts that may be left out.
     *
     * @param parts the parts
     * @return the part
     */
    static Part option(Part... parts) {
        return new Option(List.of(parts));
    }

    /**
     * One of two groups.
     *
     * @param first  the first group
     * @param second the second group
     * @return the part
     */
    static Part choice(List<Part> first, List<Part> second) {
        return new Choice(List.of(first, second));
    }

    /**
     * One of two or more groups.
     *
     * @param groups the groups, in order
     * @return the part
     */
    static Part choice(List<List<Part>> groups) {
        return new Choice(groups);
    }

    /**
     * Parts once or more, a comma between two.
     *
     * @param parts the parts
     * @return the part
     */
    static Part repeat(Part... parts) {
        return new Repeat(List.of(parts), ",");
    }

    /**
     * The block a statement opens.
     *
     * @param block the name of the block
     * @return the part
     */
    static Part opens(String block) {
        return new Opens(block);
    }
}
