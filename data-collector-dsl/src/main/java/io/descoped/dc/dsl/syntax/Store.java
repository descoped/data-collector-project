package io.descoped.dc.dsl.syntax;

/**
 * <code>store key</code> or <code>store "key"</code>, optionally with <code>with { name = value ... }</code>: save the
 * current document under a content key.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the content key as a name, or {@code null} when it is a value
 * @param value  the content key as a value, or {@code null} when it is a name
 * @param state  the values kept beside the document, or {@code null} without <code>with</code>
 */
public record Store(Span span, Trivia trivia, Name name, Value value, State state) implements Step {
}
