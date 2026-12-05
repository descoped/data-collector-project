package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;

/**
 * A token of the text, with the comments and blank lines before it and the comment after it on its line.
 *
 * @param kind        the kind
 * @param start       the offset of its first character
 * @param end         the offset after its last character
 * @param line        its line, from 1
 * @param column      its column, from 1
 * @param text        the token as written
 * @param firstOnLine whether no token stands before it on its line
 * @param broken      whether the lexer reported a mistake in it, or in rubbish right before it
 * @param leading     the comments on lines of their own and the blank lines before it
 * @param trailing    the comment after it on its line, or {@code null}
 * @param value       the leaf of the tree it is, for a number, a duration, a string, a raw literal or an expression;
 *                    {@code null} for the others
 */
record Token(Kind kind, int start, int end, int line, int column, String text, boolean firstOnLine, boolean broken,
             Leading leading, Comment trailing, SyntaxNode value) {

    /** The kinds of token. */
    enum Kind {
        WORD, NUMBER, DURATION, STRING, RAW, EXPRESSION,
        OPEN_BRACE, CLOSE_BRACE, OPEN_PAREN, CLOSE_PAREN, EQUALS, COMMA, PIPE, RANGE, COMPARISON,
        END
    }

    Span span() {
        return new Span(start, end, line, column);
    }

    boolean is(Kind expected) {
        return kind == expected;
    }

    boolean isWord(String word) {
        return kind == Kind.WORD && text.equals(word);
    }
}
