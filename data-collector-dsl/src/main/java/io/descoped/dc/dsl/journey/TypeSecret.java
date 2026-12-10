package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>type query from secret 'name'</code>: a step of a journey that types a secret into a field.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param target the selector of the field
 * @param secret the secret, by its name
 */
public record TypeSecret(Span span, Trivia trivia, Query target, SecretValue secret) implements JourneyLine {
}
