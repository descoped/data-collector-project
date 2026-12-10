package io.descoped.dc.api.connector;

import io.descoped.dc.api.fetch.FetchInfo;

import java.util.Optional;

/**
 * A document a walk downloads ({@link WalkContext#download}): its answer, with the body in a temporary file of dc's,
 * at most {@code data.collector.http.max-stream-bytes}, as the file of an item stream is. A body larger than one
 * message of the store holds ({@link WalkContext#maxBodyBytes()}) is stored in parts: {@link #part(int)} gives each,
 * at most that many bytes, as an answer a place of the stream takes ({@link StreamSlot#document}). The walk puts the
 * parts at places of their own, right after the entry, so the stream holds the whole document in order.
 * <p>
 * Close it when done, in a {@code try}-with-resources: the file is deleted. dc implements it.
 */
public interface Download extends AutoCloseable {

    /**
     * The status of the answer.
     *
     * @return the status
     */
    int status();

    /**
     * The first value of a header of the answer, by its name in any case.
     *
     * @param name the name
     * @return the value, or empty
     */
    Optional<String> header(String name);

    /**
     * The content type of the answer.
     *
     * @return the content type, or {@code null}
     */
    String contentType();

    /**
     * What dc records of the fetch.
     *
     * @return the fetch
     */
    FetchInfo info();

    /**
     * The bytes of the body.
     *
     * @return the size
     */
    long size();

    /**
     * The parts the body is stored in: one when it fits one message of the store, and one for an empty body.
     *
     * @return the number of parts, 1 or more
     */
    int parts();

    /**
     * A part of the body, read from the file, as an answer with the download's status, headers and fetch.
     *
     * @param index the part, from 0
     * @return the part
     * @throws IndexOutOfBoundsException if there is no such part
     * @throws java.io.UncheckedIOException when the file cannot be read
     */
    Answer part(int index);

    /**
     * Deletes the file. A second call does nothing.
     */
    @Override
    void close();
}
