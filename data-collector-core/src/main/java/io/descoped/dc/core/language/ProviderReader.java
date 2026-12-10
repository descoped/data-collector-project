package io.descoped.dc.core.language;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.dsl.BuiltIn;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Reads the providers of one kind (fetchers, signers, functions) as features of the language, once each, and refuses
 * what every kind refuses: a provider that fails to give its name, version, meaning or what it gives, a name the text
 * cannot write as a name, a name the language takes ({@code BuiltIn.LANGUAGE.taken}) or the kind keeps for dc's own, no version
 * or no meaning, and a name two providers give. A reader is made for one set of providers and remembers the names it
 * has read; what a kind checks of what its providers give is the kind's own.
 */
public final class ProviderReader {

    private final String kind;
    private final String own;
    private final Set<String> names = new HashSet<>();

    /**
     * A reader of providers of a kind that keeps no name of its own.
     *
     * @param kind the kind, as a message names it ({@code signer}, {@code function})
     */
    public ProviderReader(String kind) {
        this(kind, null);
    }

    /**
     * A reader of providers of a kind that keeps a name for dc's own provider, which no other may take.
     *
     * @param kind the kind, as a message names it ({@code fetcher})
     * @param own  the name of dc's own provider of the kind, or {@code null} for none
     */
    public ProviderReader(String kind, String own) {
        this.kind = Objects.requireNonNull(kind);
        this.own = own;
    }

    /**
     * Reads a provider, in this order: its name, version, meaning and what it gives, and checks what every kind checks.
     *
     * @param provider the provider, which a message names by its class
     * @param name     gives its name
     * @param version  gives its version
     * @param meaning  gives what it is for
     * @param gives    gives what it gives (its options, signers or functions), as it gave it
     * @param <T>      the type of what it gives
     * @return the provider as it was read
     * @throws IllegalStateException if the provider fails to give one of them, or is refused (see the class)
     */
    public <T> Read<T> read(Object provider, Supplier<String> name, Supplier<FeatureVersion> version,
                            Supplier<String> meaning, Supplier<T> gives) {
        Read<T> read;
        try {
            read = new Read<>(name.get(), version.get(), meaning.get(), gives.get());
        } catch (RuntimeException e) {
            // the provider's message is not shown: the class of the failure says what went wrong
            throw new IllegalStateException("A " + kind + " provider cannot be read: " + provider.getClass().getName()
                    + " failed with " + e.getClass().getName(), e);
        }
        String given = read.name();
        if (!Template.isName(given)) {
            throw new IllegalStateException("A " + kind + " provider's name is not a name: "
                    + provider.getClass().getName() + " gives " + (given == null ? "none" : "'" + given + "'"));
        }
        if (given.equals(own) || BuiltIn.LANGUAGE.taken(given)) {
            throw new IllegalStateException("A " + kind + " provider's name is "
                    + (own == null ? "" : own + ", dc's own " + kind + ", ") + "a word of the language or the name of"
                    + " one of its features, which no feature may take: '" + given + "' ("
                    + provider.getClass().getName() + ")");
        }
        if (read.version() == null || read.meaning() == null) {
            throw new IllegalStateException("The " + kind + " provider '" + given + "' gives no version or no"
                    + " meaning");
        }
        if (!names.add(given)) {
            throw new IllegalStateException("Two " + kind + " providers give the name '" + given + "'");
        }
        return read;
    }

    /**
     * A provider as it was read.
     *
     * @param name    its name
     * @param version its version
     * @param meaning what it is for
     * @param gives   what it gives, as it gave it (possibly {@code null})
     * @param <T>     the type of what it gives
     */
    public record Read<T>(String name, FeatureVersion version, String meaning, T gives) {
    }
}
