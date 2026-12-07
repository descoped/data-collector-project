package io.descoped.dc.api.fetch;

import java.io.IOException;

/**
 * The failure of a fetch whose document is larger than the most bytes dc takes ({@link FetcherContext#maxBodyBytes()}):
 * dc fails the request as it fails one of its own {@code http} with a body over the most, {@code response.too-large},
 * and does not try it again. The message says what was too large, never a part of the document.
 */
public class BodyTooLargeException extends IOException {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message what was too large, without a part of the document, a URL or a value
     */
    public BodyTooLargeException(String message) {
        super(message);
    }
}
