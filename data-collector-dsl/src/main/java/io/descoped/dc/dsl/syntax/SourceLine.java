package io.descoped.dc.dsl.syntax;

/**
 * A line of the block of a <code>source</code>: a header of every request, the signer of every request, the client
 * certificate, or a limit of what the source allows.
 */
public sealed interface SourceLine extends Statement permits HeaderLine, SignedBy, Certificate, SourceLimit {
}
