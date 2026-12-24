package io.descoped.dc.core.value;

import io.descoped.dc.api.model.Value;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The value of a name that reads a secret, kept as it is written and not filled in: {@code secret 'name'}
 * ({@code parameter password = secret 'name'}), or a text or a call that reads one through a name
 * ({@code parameter auth = "Basic ${password}"}, {@code parameter hash = hash.sha(password)}), with the names it sees.
 * The run's variables hold this, never the secret or what is made of it: {@link Values#fill} fills it in where a text
 * of a request is filled in, and tells which secrets it read, and {@link ValueText} refuses to write it anywhere else,
 * so a secret never reaches the stream, a page mark, a query or a log.
 *
 * @param value   the value, as written
 * @param names   the names the value sees, as they were when it was given
 * @param secrets the names of the secrets it reads, in the worker's secrets provider; never empty
 */
public record SecretText(Value value, Map<String, ?> names, Set<String> secrets) {

    /**
     * Creates the value.
     *
     * @param value   the value
     * @param names   the names it sees
     * @param secrets the secrets it reads
     * @throws NullPointerException     if an argument is {@code null}
     * @throws IllegalArgumentException if it reads no secret
     */
    public SecretText {
        Objects.requireNonNull(value, "value");
        names = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(names, "names")));
        secrets = Set.copyOf(Objects.requireNonNull(secrets, "secrets"));
        if (secrets.isEmpty()) {
            throw new IllegalArgumentException("a secret string must read a secret");
        }
    }

    /**
     * The names of the secrets it reads, never a value.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "SecretText[secrets=" + secrets + "]";
    }
}
