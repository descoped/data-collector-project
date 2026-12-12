package io.descoped.dc.server.base.security;

import io.descoped.config.DynamicConfiguration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The bearer token of a test's server, as the server reads it: a secret file in a directory of its own, read with the
 * secrets provider {@code mounted}.
 */
public final class BearerTokens {

    private BearerTokens() {
    }

    /**
     * Writes the token as the secret {@code bearer-token} in a new directory and adds the settings that read it.
     *
     * @param builder the configuration's builder
     * @param token   the token's bytes, as the file holds them
     * @return the builder
     */
    public static DynamicConfiguration.Builder mounted(DynamicConfiguration.Builder builder, byte[] token) {
        try {
            Path directory = Files.createTempDirectory("bearer-token");
            directory.toFile().deleteOnExit();
            Path file = Files.write(directory.resolve("bearer-token"), token);
            file.toFile().deleteOnExit();
            return builder
                    .value("data.collector.server.authentication.secrets.provider", "mounted")
                    .value("data.collector.server.authentication.secrets.mounted.directory", directory.toString())
                    .value(BearerTokenAuthenticator.SECRET_KEY, "bearer-token");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@link #mounted(DynamicConfiguration.Builder, byte[])} with the token as UTF-8.
     *
     * @param builder the configuration's builder
     * @param token   the token
     * @return the builder
     */
    public static DynamicConfiguration.Builder mounted(DynamicConfiguration.Builder builder, String token) {
        return mounted(builder, token.getBytes(StandardCharsets.UTF_8));
    }
}
