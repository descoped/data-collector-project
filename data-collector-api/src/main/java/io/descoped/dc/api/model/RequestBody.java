package io.descoped.dc.api.model;

/**
 * The body a {@link Request} sends: a text, a form, or the parts of a multipart body.
 */
public sealed interface RequestBody permits Text, Form, Multipart {
}
