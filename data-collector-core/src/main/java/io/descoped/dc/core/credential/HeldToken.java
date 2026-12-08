package io.descoped.dc.core.credential;

import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretMemory;

/**
 * A token only the run holds, never in the secrets provider: the refresh token an issuer gave a login of the
 * authorization code grant, in guarded memory of its own until the run ends or the issuer rotates it. Closing it wipes
 * the token and frees the memory.
 */
public final class HeldToken implements AutoCloseable {

    private final SecretMemory memory;
    private final Secret secret;

    HeldToken(SecretMemory memory, Secret secret) {
        this.memory = memory;
        this.secret = secret;
    }

    /**
     * The token, which the caller reads inside its callbacks and never closes.
     *
     * @return the token
     */
    public Secret secret() {
        return secret;
    }

    /**
     * Wipes the token and frees its memory.
     */
    @Override
    public void close() {
        try {
            secret.close();
        } finally {
            memory.close();
        }
    }

    /**
     * The kind, never the value.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "HeldToken[]";
    }
}
