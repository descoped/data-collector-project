package io.descoped.dc.api.draft;

/**
 * How a reader knows what it found: the document says it, or a name suggests it. A draft says which in a comment, so
 * that a person checks what a name only suggests.
 */
public enum Found {

    /** The document declares it, or the protocol of its format fixes it. */
    DECLARED,

    /** A name suggests it: a convention of a service or of many APIs, which the document does not declare. */
    BY_NAME
}
