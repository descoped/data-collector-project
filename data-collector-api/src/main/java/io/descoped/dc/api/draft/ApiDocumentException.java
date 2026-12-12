package io.descoped.dc.api.draft;

/**
 * A document a reader cannot read: not of its format, malformed, refused (a DOCTYPE, an external entity), or without
 * the resource a person named. Its message names the place, a line and a column or a pointer into the document, and
 * says what is wrong in the reader's own words: it never quotes the document, and carries no exception of a parser,
 * whose message may.
 */
public class ApiDocumentException extends Exception {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message the place and what is wrong, in the reader's own words, with no text of the document
     */
    public ApiDocumentException(String message) {
        super(message);
    }
}
