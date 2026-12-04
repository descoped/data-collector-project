package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * The comments on lines of their own and the blank lines before a token: each comment with the blank lines before it,
 * then the blank lines after the last comment.
 *
 * @param comments   the comments, in order
 * @param blankLines the blank lines after the last comment, or after the previous token when there is no comment
 */
public record Leading(List<Comment> comments, int blankLines) {

    /**
     * No comments and no blank lines.
     */
    public static final Leading NONE = new Leading(List.of(), 0);

    /**
     * Creates the record; the lists are copied.
     *
     * @param comments   the comments, in order
     * @param blankLines the blank lines after the last comment, or after the previous token when there is no comment
     */
    public Leading {
        comments = List.copyOf(comments);
    }
}
