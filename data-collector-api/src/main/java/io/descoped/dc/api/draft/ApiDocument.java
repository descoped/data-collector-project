package io.descoped.dc.api.draft;

import java.util.Arrays;
import java.util.Objects;

/**
 * An API document as a person chose it: the bytes of a file and, when the person names it, the root of the service it
 * describes, which an OData {@code $metadata} does not say. It is untrusted input: a reader takes from it only names,
 * enum values and numbers. A document is at most {@value #MOST_BYTES} bytes, so no reader is given a larger one.
 *
 * @param fileName    the name of the file, which a message may show
 * @param bytes       the bytes of the document
 * @param serviceRoot the root of the service, an absolute URL, or {@code null} when the person names none
 */
public record ApiDocument(String fileName, byte[] bytes, String serviceRoot) {

    /** The most bytes a document holds: 64 MiB. */
    public static final int MOST_BYTES = 64 * 1024 * 1024;

    /**
     * Creates the document; the bytes are copied.
     *
     * @param fileName    the name of the file
     * @param bytes       the bytes of the document
     * @param serviceRoot the root of the service, or {@code null}
     * @throws NullPointerException     if the name or the bytes are {@code null}
     * @throws IllegalArgumentException if the document is larger than {@value #MOST_BYTES} bytes, or the name or the
     *                                  root is blank, longer than 1,000 characters or holds a character that does
     *                                  not show
     */
    public ApiDocument {
        DraftTexts.path(fileName, "fileName");
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MOST_BYTES) {
            throw new IllegalArgumentException("a document is at most " + MOST_BYTES + " bytes");
        }
        bytes = bytes.clone();
        DraftTexts.optionalPath(serviceRoot, "serviceRoot");
    }

    /**
     * The bytes of the document, a copy.
     *
     * @return the bytes
     */
    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ApiDocument that && fileName.equals(that.fileName)
                && Arrays.equals(bytes, that.bytes) && Objects.equals(serviceRoot, that.serviceRoot);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fileName, Arrays.hashCode(bytes), serviceRoot);
    }

    // never the bytes, which are the document's
    @Override
    public String toString() {
        return "ApiDocument[fileName=" + fileName + ", bytes=" + bytes.length + ", serviceRoot=" + serviceRoot + "]";
    }
}
