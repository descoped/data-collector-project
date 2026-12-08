package io.descoped.dc.core.credential;

import io.descoped.dc.api.fetch.SecretInput;
import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretMemory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The secret a journey's {@code type} types, as its session reads it: read once from the worker's secrets provider into
 * guarded memory, which the provider fills without a copy on the heap where it can ({@code mounted} reads a file
 * straight into it), and given to the session inside {@link Secret#withSegment}, with a workspace of guarded memory of
 * its own beside it, which is wiped and freed when the session's action returns. No {@code String}, {@code char[]} or
 * {@code byte[]} of the value is made here. It may go to the origins the operator binds it to
 * ({@code data.collector.credentials.<name>.origins}). It is closed when its step ends, which wipes it.
 */
public final class TypedSecret implements SecretInput, AutoCloseable {

    private final Secret secret;
    private final Map<String, String> memoryConfiguration;
    private final Predicate<URI> origins;

    TypedSecret(Secret secret, Map<String, String> memoryConfiguration, Predicate<URI> origins) {
        this.secret = secret;
        this.memoryConfiguration = memoryConfiguration;
        this.origins = origins;
    }

    @Override
    public long length() {
        return secret.length();
    }

    @Override
    public <R> R withSegment(long workspace, Use<R> action) throws IOException {
        Objects.requireNonNull(action, "action");
        if (workspace < 0 || workspace > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("A workspace of guarded memory holds 0 to " + Integer.MAX_VALUE
                    + " bytes");
        }
        Object[] given = new Object[1];
        // the action's own failure, carried through the callbacks and given back as it was thrown
        UncheckedIOException[] carried = new UncheckedIOException[1];
        try (SecretMemory memory = SecretMemory.create(memoryConfiguration);
             Secret space = memory.allocate(workspace, segment -> given[0] = secret.withSegment(bytes -> {
                 try {
                     return action.apply(bytes, segment);
                 } catch (IOException e) {
                     carried[0] = new UncheckedIOException(e);
                     throw carried[0];
                 }
             }))) {
            // the workspace is wiped and freed as it closes
            Objects.requireNonNull(space);
        } catch (UncheckedIOException e) {
            if (e == carried[0]) {
                throw e.getCause();
            }
            throw e;
        }
        @SuppressWarnings("unchecked")
        R result = (R) given[0];
        return result;
    }

    @Override
    public boolean mayGoTo(URI origin) {
        return origin != null && origins.test(origin);
    }

    /**
     * Wipes the secret.
     */
    @Override
    public void close() {
        secret.close();
    }

    /**
     * The kind, never the value or the name.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "TypedSecret[]";
    }
}
