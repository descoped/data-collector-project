package io.descoped.dc.api.node;

import io.descoped.dc.api.security.Masking;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.nio.charset.Charset;

/**
 * A part of a multipart request body: a text part, or a form part with a file name.
 *
 * @param name     the part's name
 * @param filename the part's file name, or {@code null} for a text part
 * @param value    the part's value: a string or bytes
 * @param charset  the charset of the part's value
 */
public record BodyPart(String name, String filename, Object value, Charset charset) {

    /**
     * Creates a text part.
     *
     * @param name    the name
     * @param value   the value
     * @param charset the charset of the value
     */
    public BodyPart(String name, Object value, Charset charset) {
        this(name, null, value, charset);
    }

    /**
     * Whether this is a text part: it has no file name.
     *
     * @return {@code true} for a text part
     */
    @JsonIgnore
    public boolean isTextPart() {
        return filename == null;
    }

    /**
     * Whether this is a form part: it has a file name.
     *
     * @return {@code true} for a form part
     */
    @JsonIgnore
    public boolean isFormPart() {
        return filename != null;
    }

    /**
     * The name, the file name and the charset, without the value: a part may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "BodyPart[name=" + name + ", filename=" + filename + ", value=" + Masking.MASK + ", charset=" + charset + "]";
    }
}
