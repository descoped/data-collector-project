package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Statement;


/**
 * A line of the block of a <code>source</code>: a header of every request, the signer of every request, the client
 * certificate, or a block of limits of a host.
 */
public sealed interface SourceLine extends Statement permits HeaderLine, SignedBy, Certificate, Limits {
}
