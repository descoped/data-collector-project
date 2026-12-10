package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;

/**
 * <code>header "name" [item "item" key "key"]</code>: a number in a header of an answer, its whole value, or the
 * parameter of an item of a structured list (RFC 9651).
 *
 * @param span where it is in the text
 * @param name the name of the header
 * @param item the item, or {@code null} for the whole value
 * @param key  the parameter of the item, or {@code null} for the whole value
 */
public record HeaderRead(Span span, StringLiteral name, StringLiteral item, StringLiteral key) {
}
