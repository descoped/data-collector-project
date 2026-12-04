package io.descoped.dc.dsl.syntax;

/**
 * A comment between two tokens of a statement, anchored to the token it follows.
 *
 * @param afterToken the index, from 0, of the token of the statement that the comment follows; the tokens of the
 * statements nested in it are not counted
 * @param comment    the comment
 */
public record InnerComment(int afterToken, Comment comment) {
}
