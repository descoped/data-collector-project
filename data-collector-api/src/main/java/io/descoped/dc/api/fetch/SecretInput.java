package io.descoped.dc.api.fetch;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.net.URI;

/**
 * A secret a {@link Session} types into a field, by its name: dc reads it into guarded memory, outside the Java heap,
 * and hands its bytes to the session inside a callback, never as a {@code String} or a {@code char[]}, with a workspace
 * of guarded memory beside them, in which the session builds what it sends (a message of the browser's protocol) and
 * from which it writes it, so that no copy of the secret is made on the heap. It tells the origins it may go to, which
 * the operator binds it to ({@code data.collector.credentials.<name>.origins}): a session types it only into a frame of
 * such an origin, in a top document of such an origin.
 */
public interface SecretInput {

    /**
     * What uses the bytes of a secret, with a workspace beside them.
     *
     * @param <R> what it gives back
     */
    @FunctionalInterface
    interface Use<R> {

        /**
         * Uses the bytes of the secret, on the thread that calls, for the length of the call: it keeps no copy of them
         * and no reference to either segment.
         *
         * @param secret    the bytes of the secret, in UTF-8, read-only
         * @param workspace guarded memory of the size asked for, writable and zeroed
         * @return what it gives back
         * @throws IOException when what it does fails
         */
        R apply(MemorySegment secret, MemorySegment workspace) throws IOException;
    }

    /**
     * The length of the secret in bytes of UTF-8: the session sizes its workspace by it.
     *
     * @return the length
     * @throws IllegalStateException if the secret can no longer be read
     */
    long length();

    /**
     * Gives the bytes of the secret, in UTF-8, and a workspace to an action, as segments of guarded memory, outside the
     * Java heap, that hold them for the length of the call, on the thread that calls: the action uses them there, and
     * keeps no copy and no reference to either; both are wiped and freed after it returns, however it returns. A
     * {@link java.nio.ByteBuffer} of the workspace ({@link MemorySegment#asByteBuffer()}) is direct, and a channel
     * writes it in place, without a copy on the heap.
     *
     * @param workspace the size of the workspace in bytes, at least zero
     * @param action    what uses the bytes
     * @param <R>       what it gives back
     * @return what the action gives back
     * @throws IOException              when the action fails so
     * @throws NullPointerException     if the action is {@code null}
     * @throws IllegalArgumentException if the size of the workspace is negative or more than guarded memory holds
     * @throws IllegalStateException    if the secret can no longer be read
     */
    <R> R withSegment(long workspace, Use<R> action) throws IOException;

    /**
     * Whether the secret may go to an origin: a scheme, a host and a port the operator binds it to. A session asks it
     * of the origin of the frame that holds the field and of the top document before it types, and types nothing when
     * either is not one.
     *
     * @param origin the origin, as a URL; its path, query and fragment are not read
     * @return {@code true} when it may go there
     */
    boolean mayGoTo(URI origin);
}
