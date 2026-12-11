package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;

import java.util.Objects;

/**
 * One piece of what follows a word of a connector, as it was written: a keyword, a sign, or a slot filled.
 */
public sealed interface Piece {

    /**
     * A keyword of the word's parts, as written.
     *
     * @param span where it is in the text
     * @param word the keyword
     */
    record Keyword(Span span, String word) implements Piece {

        /**
         * Creates the piece.
         *
         * @param span where it is in the text
         * @param word the keyword
         */
        public Keyword {
            Objects.requireNonNull(word, "word");
        }
    }

    /**
     * A sign of the word's parts, or the comma between two repeated parts.
     *
     * @param span where it is in the text
     * @param sign the sign: {@code =}, {@code (}, {@code )} or {@code ,}
     */
    record Sign(Span span, String sign) implements Piece {

        /**
         * Creates the piece.
         *
         * @param span where it is in the text
         * @param sign the sign
         */
        public Sign {
            Objects.requireNonNull(sign, "sign");
        }
    }

    /**
     * A slot of the word's parts, filled: its name and what was written there, read by the slot's kind.
     *
     * @param slot  the name of the slot
     * @param value what was written: a {@code Name} for a name, a data name or a login, a {@code StringLiteral}
     *              for a string, an {@code IntegerLiteral} for a number, a {@code DurationLiteral} for a duration, or
     *              a {@code Value} for a value
     */
    record Filled(String slot, SyntaxNode value) implements Piece {

        /**
         * Creates the piece.
         *
         * @param slot  the name of the slot
         * @param value what was written
         */
        public Filled {
            Objects.requireNonNull(slot, "slot");
            Objects.requireNonNull(value, "value");
        }
    }
}
