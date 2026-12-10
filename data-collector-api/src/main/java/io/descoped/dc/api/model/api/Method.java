package io.descoped.dc.api.model.api;

/**
 * The method of a {@link Request}.
 */
public enum Method {

    /**
     * {@code GET}. A request with this method is not meant to have a body; the record does not check it.
     */
    GET,

    /**
     * {@code POST}. It may have a body.
     */
    POST,

    /**
     * {@code PUT}. It may have a body.
     */
    PUT,

    /**
     * {@code DELETE}. A request with this method is not meant to have a body; the record does not check it.
     */
    DELETE
}
