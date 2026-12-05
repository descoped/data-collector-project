package io.descoped.dc.dsl.syntax;

/**
 * A line of the block of a <code>source</code>: a header of every request, or the client certificate.
 */
public sealed interface SourceLine extends Statement permits HeaderLine, Certificate {
}
