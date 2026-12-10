package io.descoped.dc.api.connector;

import io.descoped.dc.api.fetch.FetchInfo;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The answer to an ask ({@link WalkContext#send}), at the end of its redirects: its status, its headers, its body and
 * what dc records of the fetch. dc implements it, and a place of the stream takes only an answer dc gave
 * ({@link StreamSlot#document}). It holds no credential: the cookies the source sets are left out.
 */
public interface Answer {

    /**
     * The status.
     *
     * @return the status
     */
    int status();

    /**
     * The headers of the answer, the values by name, without {@code Set-Cookie}.
     *
     * @return the headers
     */
    Map<String, List<String>> headers();

    /**
     * The first value of a header, by its name in any case.
     *
     * @param name the name
     * @return the value, or empty when the answer has none
     */
    Optional<String> header(String name);

    /**
     * The body, decoded, as dc holds it: the walk reads it and does not change it, since a place of the stream that
     * stores the answer stores these bytes.
     *
     * @return the body; empty for an answer without one
     */
    byte[] body();

    /**
     * The {@code Content-Type} of the answer.
     *
     * @return the content type, or {@code null} when the answer has none
     */
    String contentType();

    /**
     * What dc records of the fetch, as the manifest of a stored document keeps it: the URL asked for, the URL of the
     * answer (by its origin alone when it is at another origin), the status, the masked headers and the time.
     *
     * @return the fetch
     */
    FetchInfo info();
}
