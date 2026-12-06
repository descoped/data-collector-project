package io.descoped.dc.dsl.syntax;

/**
 * A name or a call in a string, <code>${name}</code> or <code>${provider.function(...)}</code>: the text of its value
 * in the string. Exactly one of the name and the call is given.
 *
 * @param span    where it is in the text
 * @param written the placeholder as written, from <code>${</code> to its <code>}</code>
 * @param name    the name, or {@code null} for a call
 * @param call    the call, or {@code null} for a name
 */
public record Placeholder(Span span, String written, Name name, CallValue call) implements StringPart {
}
