package io.descoped.dc.core.document;

import io.descoped.dc.api.error.RunFailedException;

/**
 * An answer dc does not read: its body is larger than the most dc reads ({@link #TOO_LARGE}), or it has a content
 * coding dc cannot decode ({@link #CODING}). The request fails, and is not tried again. The message has the code and
 * never a part of the answer.
 */
public final class ResponseRefusedException extends RunFailedException {

    /**
     * The code of a body larger than the most dc reads, counted as it is decoded.
     */
    public static final String TOO_LARGE = "response.too-large";
    /**
     * The code of an answer with a content coding dc did not ask for.
     */
    public static final String CODING = "response.coding";

    private static final long serialVersionUID = 1L;

    private final String code;
    private final String detail;

    private ResponseRefusedException(String code, String message, String detail) {
        super(message);
        this.code = code;
        this.detail = detail;
    }

    private static ResponseRefusedException of(String code, String detail) {
        return new ResponseRefusedException(code, code + ": The response " + detail, detail);
    }

    /**
     * Of a body larger than the most.
     *
     * @param maxBytes the most
     * @param bound    what sets the most
     * @return the refusal
     */
    public static ResponseRefusedException tooLarge(long maxBytes, String bound) {
        return of(TOO_LARGE, "is larger than the " + maxBytes + " bytes dc reads of it (" + bound + ")");
    }

    static ResponseRefusedException coding() {
        // the header is the source's word, and stays out of the message
        return of(CODING, "has a Content-Encoding dc did not request: dc decodes gzip or deflate, one of them");
    }

    /**
     * The code.
     *
     * @return the code
     */
    public String code() {
        return code;
    }

    /**
     * The same refusal, naming where the answer came from.
     *
     * @param origin the origin
     * @return the refusal
     */
    public ResponseRefusedException from(String origin) {
        return new ResponseRefusedException(code, code + ": The response from " + origin + " " + detail, detail);
    }
}
