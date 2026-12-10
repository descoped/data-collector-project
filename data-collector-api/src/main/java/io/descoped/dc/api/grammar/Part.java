package io.descoped.dc.api.grammar;

import java.util.List;
import java.util.Objects;

/**
 * One part of what follows a connector's word: a keyword, a sign, a slot the author fills, an option, a choice, a
 * repeat, or the block the word opens. dc decides each part by the next token alone, so the language holds a
 * connector's parts to rules: an option starts with a keyword or a sign; the alternatives of a choice start with
 * different keywords, or one with a slot (or a repeat that starts with one); a repeat starts with a keyword or a slot,
 * holds only keywords, signs and slots, at least one slot, and is separated by {@code ,}; the block a word opens is
 * its last part; and the keywords and signs an option or an alternative starts with are different within a word, so
 * the tree tells which were written ({@link Line#marks()}).
 */
public sealed interface Part {

    /**
     * A keyword, written as it is.
     *
     * @param word the keyword: an ASCII letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}
     */
    record Keyword(String word) implements Part {

        /**
         * Creates the part.
         *
         * @param word the keyword
         * @throws NullPointerException if it is {@code null}
         */
        public Keyword {
            Objects.requireNonNull(word, "word");
        }
    }

    /**
     * A sign: {@code =}, {@code (} or {@code )}.
     *
     * @param sign the sign
     */
    record Sign(String sign) implements Part {

        /**
         * Creates the part.
         *
         * @param sign the sign
         * @throws NullPointerException if it is {@code null}
         */
        public Sign {
            Objects.requireNonNull(sign, "sign");
        }
    }

    /**
     * Something the author writes, which the connector reads by the slot's name ({@link Line#fields()}).
     *
     * @param name   the name of the slot, unique among the slots of its word
     * @param kind   what is written there
     * @param role   what it is in the line, for people: {@code the shelf}
     * @param hidden whether the slot may hold a setting or a call, whose value dc keeps secret wherever it goes; a
     *               slot that is not hidden takes neither ({@code connector.hidden-value}), and no slot takes a
     *               secret ({@code connector.secret})
     */
    record Slot(String name, SlotKind kind, String role, boolean hidden) implements Part {

        /**
         * Creates the part.
         *
         * @param name   the name
         * @param kind   the kind
         * @param role   the role
         * @param hidden whether it may hold a setting or a call
         * @throws NullPointerException if the name, the kind or the role is {@code null}
         */
        public Slot {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(role, "role");
        }
    }

    /**
     * Parts that are written all or not at all; the first is a keyword or a sign.
     *
     * @param parts the parts
     */
    record Option(List<Part> parts) implements Part {

        /**
         * Creates the part, with an unmodifiable copy of the parts.
         *
         * @param parts the parts
         * @throws NullPointerException if the list or a part is {@code null}
         */
        public Option {
            parts = List.copyOf(parts);
        }
    }

    /**
     * One of its alternatives, each a list of parts.
     *
     * @param choices the alternatives
     */
    record Choice(List<List<Part>> choices) implements Part {

        /**
         * Creates the part, with unmodifiable copies of the alternatives.
         *
         * @param choices the alternatives
         * @throws NullPointerException if the list, an alternative or a part is {@code null}
         */
        public Choice {
            choices = choices.stream().map(List::copyOf).toList();
        }
    }

    /**
     * Parts written once or more, separated by {@code ,}.
     *
     * @param parts the parts of one time
     */
    record Repeat(List<Part> parts) implements Part {

        /**
         * Creates the part, with an unmodifiable copy of the parts.
         *
         * @param parts the parts
         * @throws NullPointerException if the list or a part is {@code null}
         */
        public Repeat {
            parts = List.copyOf(parts);
        }
    }

    /**
     * The block the word opens, between <code>{</code> and <code>}</code>: one of the connector's own blocks.
     *
     * @param block the name of the block
     */
    record Opens(String block) implements Part {

        /**
         * Creates the part.
         *
         * @param block the name of the block
         * @throws NullPointerException if it is {@code null}
         */
        public Opens {
            Objects.requireNonNull(block, "block");
        }
    }

    /**
     * A keyword.
     *
     * @param word the keyword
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
     * A slot that takes no setting or call.
     *
     * @param name the name
     * @param kind the kind
     * @param role the role
     * @return the part
     */
    static Part slot(String name, SlotKind kind, String role) {
        return new Slot(name, kind, role, false);
    }

    /**
     * A slot that may hold a setting or a call, which dc keeps secret.
     *
     * @param name the name
     * @param kind the kind
     * @param role the role
     * @return the part
     */
    static Part hidden(String name, SlotKind kind, String role) {
        return new Slot(name, kind, role, true);
    }

    /**
     * An option.
     *
     * @param parts its parts
     * @return the part
     */
    static Part option(Part... parts) {
        return new Option(List.of(parts));
    }

    /**
     * A choice.
     *
     * @param choices its alternatives
     * @return the part
     */
    static Part choice(List<List<Part>> choices) {
        return new Choice(choices);
    }

    /**
     * A repeat.
     *
     * @param parts the parts of one time
     * @return the part
     */
    static Part repeat(Part... parts) {
        return new Repeat(List.of(parts));
    }

    /**
     * The block the word opens.
     *
     * @param block the block
     * @return the part
     */
    static Part opens(String block) {
        return new Opens(block);
    }
}
