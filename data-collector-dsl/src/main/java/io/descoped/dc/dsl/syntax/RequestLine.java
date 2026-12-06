package io.descoped.dc.dsl.syntax;

/**
 * A line of a request, before its steps.
 */
public sealed interface RequestLine extends Statement permits HeaderLine, RequestAuth, SignedBy, Body, Part, Retry,
        Accept {
}
