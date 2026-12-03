package io.descoped.dc.api.node;

import java.util.List;

/**
 * The body of a POST or PUT request: plain text, URL encoded data or multipart parts.
 *
 * @param encoding       the body's encoding, or {@code null} if no body is set
 * @param plainText      the producer of a plain text body, or {@code null} if none is set
 * @param urlEncodedData the producer of a URL encoded body, or {@code null} if none is set
 * @param parts          the parts of a multipart body
 */
public record BodyPublisher(FormEncoding encoding, BodyPublisherProducer plainText,
                            BodyPublisherProducer urlEncodedData, List<BodyPart> parts) implements OperationPublisher {

    /**
     * The key of the execution state that holds the body publisher the node produced.
     */
    public static final String BODY_PUBLISHER_RESULT = "BODY_PUBLISHER_RESULT";

    /**
     * Creates the body, with an unmodifiable copy of the parts, in the order given.
     *
     * @param encoding       the body's encoding
     * @param plainText      the producer of a plain text body
     * @param urlEncodedData the producer of a URL encoded body
     * @param parts          the parts of a multipart body
     */
    public BodyPublisher {
        parts = NodeCollections.list(parts);
    }
}
