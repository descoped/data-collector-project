package io.descoped.dc.api.model;

/**
 * The method of a {@link Request}.
 */
public enum Method {

    /**
     * {@code GET}: sends no body.
     */
    GET,

    /**
     * {@code POST}: may send a body.
     */
    POST,

    /**
     * {@code PUT}: may send a body.
     */
    PUT,

    /**
     * {@code DELETE}: sends no body.
     */
    DELETE
}
