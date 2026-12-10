package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;

/**
 * <code>started minus duration as "pattern" in "zone"</code>: the value of a carry line that is the time its pass
 * started, less an overlap, as text in a pattern and a zone; each part after <code>started</code> may be left out.
 *
 * @param span    where it is in the text
 * @param minus   the overlap, or {@code null}
 * @param pattern the pattern, or {@code null}
 * @param zone    the zone, or {@code null}
 */
public record Started(Span span, DurationLiteral minus, StringLiteral pattern, StringLiteral zone) {
}
