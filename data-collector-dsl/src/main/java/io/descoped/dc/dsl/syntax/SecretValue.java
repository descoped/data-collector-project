package io.descoped.dc.dsl.syntax;

/**
 * <code>secret 'name'</code>: a secret of the worker's secrets provider, read by its name. It is a value, never an
 * argument of a call.
 *
 * @param span where it is in the text
 * @param name the name of the secret, a raw literal
 */
public record SecretValue(Span span, RawLiteral name) implements Value {
}
