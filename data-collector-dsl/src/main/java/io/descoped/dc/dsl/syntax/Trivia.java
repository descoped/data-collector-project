package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * What an author wrote around a statement besides its tokens: the comments and blank lines before it, the comments
 * between its tokens, and the comment at the end of its last line.
 *
 * @param leading the comments on lines of their own and the blank lines before the statement
 * @param inner   the comments between the statement's own tokens, in order
 * @param lineEnd the comment after the statement's last token on the same line, or {@code null}
 */
public record Trivia(Leading leading, List<InnerComment> inner, Comment lineEnd) {

    /**
     * Creates the record; the lists are copied.
     *
     * @param leading the comments on lines of their own and the blank lines before the statement
     * @param inner   the comments between the statement's own tokens, in order
     * @param lineEnd the comment after the statement's last token on the same line, or {@code null}
     */
    public Trivia {
        inner = List.copyOf(inner);
    }
}
