package io.descoped.dc.dsl.syntax;

/**
 * <code>setting 'name'</code>: a value of the configuration, as a value or as an argument of a call.
 *
 * @param span where it is in the text
 * @param name the name of the setting, a raw literal
 */
public record SettingValue(Span span, RawLiteral name) implements Value, CallArgument {
}
