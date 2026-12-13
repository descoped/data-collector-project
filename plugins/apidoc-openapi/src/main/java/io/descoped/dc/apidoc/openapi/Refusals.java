package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;

/**
 * The refusals of the reader, each with a code of its own, the place in the document (a line and a column, or a JSON
 * pointer of names), and why in the reader's own words. A refusal never quotes the document: a name of a pointer that
 * is not a plain name is shown as {@code *}, and a parser's message is never read.
 */
final class Refusals {

    /** The document is not well-formed JSON or YAML, or a number or a text in it is longer than the reader reads. */
    static final String MALFORMED = "openapi.malformed";
    /** Objects and arrays nest deeper than the reader reads. */
    static final String TOO_DEEP = "openapi.too-deep";
    /** A key appears twice in one object. */
    static final String DUPLICATE_KEY = "openapi.duplicate-key";
    /** A YAML anchor or alias, which can make a small document large (the billion laughs). */
    static final String ALIAS = "openapi.alias";
    /** A YAML stream of more than one document, or text after the JSON document. */
    static final String MORE_DOCUMENTS = "openapi.more-documents";
    /** Not OpenAPI 3.0 or 3.1: another version, Swagger 2.0, or no OpenAPI document at all. */
    static final String VERSION = "openapi.version";
    /** A reference to another document, which the reader never fetches. */
    static final String REMOTE_REFERENCE = "openapi.remote-reference";
    /** A reference within the document that points at nothing, is no JSON pointer, or goes round. */
    static final String REFERENCE = "openapi.reference";
    /** References that lead the reader to look at more schemas than one read may, for the document's size. */
    static final String TOO_COMPLEX = "openapi.too-complex";
    /** A resource the document does not have, or whose answer holds no list. */
    static final String RESOURCE = "openapi.resource";

    private Refusals() {
    }

    /**
     * A refusal.
     *
     * @param code its code
     * @param at   the place, or {@code null}
     * @param why  why, in the reader's words
     * @return the refusal
     */
    static ApiDocumentException refused(String code, String at, String why) {
        return new ApiDocumentException(code + (at == null ? "" : " at " + at) + ": " + why);
    }
}
