package io.descoped.dc.api.fetch;

import java.lang.foreign.MemorySegment;
import java.net.URI;
import java.util.function.Function;

/**
 * A secret a {@link Session} types into a field, by its name: dc reads it into guarded memory, outside the Java heap,
 * and hands its bytes to the session inside a callback, never as a {@code String} or a {@code char[]}. It tells the
 * origins it may go to, which the operator binds it to ({@code data.collector.credentials.<name>.origins}): a session
 * types it only into a frame of such an origin, in a top document of such an origin.
 */
public interface SecretInput {

    /**
     * The length of the secret in bytes of UTF-8.
     *
     * @return the length
     */
    long length();

    /**
     * Gives the bytes of the secret, in UTF-8, to an action, as a read-only segment of guarded memory that holds them
     * for the length of the call, on the thread that calls: the action uses them there, and keeps no copy and no
     * reference to the segment, which is closed and wiped after it returns.
     *
     * @param action what uses the bytes
     * @param <R>    what it gives back
     * @return what the action gives back
     * @throws NullPointerException  if the action is {@code null}
     * @throws IllegalStateException if the secret can no longer be read
     */
    <R> R withSegment(Function<? super MemorySegment, ? extends R> action);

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
