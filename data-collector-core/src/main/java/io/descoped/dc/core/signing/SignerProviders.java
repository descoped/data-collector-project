package io.descoped.dc.core.signing;

import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.core.language.LanguageWords;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;

/**
 * The signers of requests deployments give specifications: the providers of {@link SignerProvider}, loaded once with
 * the {@link ServiceLoader}, each signer found by its provider's name and its own. A {@code signed by} is looked up
 * among them only, so a specification never names a class and nothing is called by reflection. Each provider is a
 * feature of the language, with its version. Two providers of one name, a name of a provider, a signer or an argument
 * that the text cannot write as a name, a provider's name that is a word of the language or the name of one of its
 * features ({@link LanguageWords}), and a signer that adds no header, a header twice, or one whose name HTTP does not
 * allow, are refused: {@link #installed()} throws, with an error that names it, every time it is asked, so no
 * specification is checked or run with the providers in that state.
 */
public final class SignerProviders {

    private static final String TOKEN_MARKS = "!#$%&'*+-.^_`|~";

    private final Map<String, Provider> byName;

    /** A provider as it was read once: its version, what it is for, and its signers. */
    private record Provider(FeatureVersion version, String meaning, Map<String, ProvidedSigner> signers) {
    }

    private SignerProviders(Map<String, Provider> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    // loaded once; a problem with the providers is kept and reported on every use
    private static final class Installed {
        private static final SignerProviders PROVIDERS;
        private static final IllegalStateException FAILURE;

        static {
            SignerProviders providers = null;
            IllegalStateException failure = null;
            try {
                List<SignerProvider> found = new ArrayList<>();
                ServiceLoader.load(SignerProvider.class, SignerProviders.class.getClassLoader()).forEach(found::add);
                providers = of(found);
            } catch (IllegalStateException e) {
                failure = e;
            } catch (ServiceConfigurationError e) {
                failure = new IllegalStateException("A signer provider cannot be loaded: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                failure = new IllegalStateException("A signer provider cannot be loaded: it failed with "
                        + e.getClass().getName(), e);
            }
            PROVIDERS = providers;
            FAILURE = failure;
        }

        private Installed() {
        }
    }

    /**
     * The signers of the providers found with the {@link ServiceLoader}.
     *
     * @return the signers
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static SignerProviders installed() {
        if (Installed.FAILURE != null) {
            throw new IllegalStateException(Installed.FAILURE.getMessage(), Installed.FAILURE);
        }
        return Installed.PROVIDERS;
    }

    /**
     * The signers of the given providers.
     *
     * @param providers the providers
     * @return the signers
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static SignerProviders of(List<SignerProvider> providers) {
        Map<String, Provider> byName = new TreeMap<>();
        for (SignerProvider provider : providers) {
            String name;
            FeatureVersion version;
            String meaning;
            Map<String, ProvidedSigner> signers;
            try {
                name = provider.name();
                version = provider.version();
                meaning = provider.meaning();
                signers = provider.signers();
            } catch (RuntimeException e) {
                // the provider's message is not shown: the class of the failure says what went wrong
                throw new IllegalStateException("A signer provider cannot be read: " + provider.getClass().getName()
                        + " failed with " + e.getClass().getName(), e);
            }
            if (!Template.isName(name)) {
                throw new IllegalStateException("A signer provider's name is not a name: "
                        + provider.getClass().getName() + " gives " + (name == null ? "none" : "'" + name + "'"));
            }
            if (LanguageWords.taken(name)) {
                throw new IllegalStateException("A signer provider's name is a word of the language or the name of"
                        + " one of its features, which no feature may take: '" + name + "' ("
                        + provider.getClass().getName() + ")");
            }
            if (version == null || meaning == null) {
                throw new IllegalStateException("The signer provider '" + name + "' gives no version or no meaning");
            }
            if (byName.containsKey(name)) {
                throw new IllegalStateException("Two signer providers give the name '" + name + "'");
            }
            Map<String, ProvidedSigner> copy = new LinkedHashMap<>();
            (signers == null ? Map.<String, ProvidedSigner>of() : signers).forEach((signer, code) -> {
                if (!Template.isName(signer) || code == null) {
                    throw new IllegalStateException("The signer provider '" + name + "' gives a signer whose name is"
                            + " not a name, or no signer: " + (signer == null ? "none" : "'" + signer + "'"));
                }
                check(name + "." + signer, code);
                copy.put(signer, code);
            });
            byName.put(name, new Provider(version, meaning, Collections.unmodifiableMap(copy)));
        }
        return new SignerProviders(byName);
    }

    // a signer's arguments are names, once each, and the headers it adds are at least one, each a token of HTTP once
    private static void check(String signer, ProvidedSigner code) {
        Set<String> arguments = new HashSet<>();
        for (ProvidedFunction.Argument argument : code.arguments()) {
            if (!Template.isName(argument.name()) || !arguments.add(argument.name())) {
                throw new IllegalStateException("The signer " + signer + " gives an argument whose name is not a"
                        + " name, or gives one twice: '" + argument.name() + "'");
            }
        }
        if (code.headers().isEmpty()) {
            throw new IllegalStateException("The signer " + signer + " names no header it adds");
        }
        Set<String> headers = new HashSet<>();
        for (String header : code.headers()) {
            if (!isToken(header) || !headers.add(header.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("The signer " + signer + " names a header HTTP does not allow, or"
                        + " one twice: '" + header + "'");
            }
        }
    }

    // a token of HTTP (RFC 9110): ASCII letters, digits and the marks
    private static boolean isToken(String name) {
        return !name.isEmpty() && name.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || TOKEN_MARKS.indexOf(c) >= 0);
    }

    /**
     * A signer, by the name of its provider and its own.
     *
     * @param provider the name of the provider
     * @param signer   the name of the signer
     * @return the signer, or {@code null} when no provider of that name has it
     */
    public ProvidedSigner find(String provider, String signer) {
        Provider found = byName.get(provider);
        return found == null ? null : found.signers().get(signer);
    }

    /**
     * Whether a provider of the name is installed.
     *
     * @param provider the name
     * @return {@code true} when one is
     */
    public boolean hasProvider(String provider) {
        return byName.containsKey(provider);
    }

    /**
     * The version of a provider, as a feature of the language.
     *
     * @param provider the name of the provider
     * @return the version, or {@code null} when there is no such provider
     */
    public FeatureVersion version(String provider) {
        Provider found = byName.get(provider);
        return found == null ? null : found.version();
    }

    /**
     * What a provider's signers are for.
     *
     * @param provider the name of the provider
     * @return the text, or {@code null} when there is no such provider
     */
    public String meaning(String provider) {
        Provider found = byName.get(provider);
        return found == null ? null : found.meaning();
    }

    /**
     * The names of the providers, sorted.
     *
     * @return the names
     */
    public List<String> providers() {
        return List.copyOf(byName.keySet());
    }

    /**
     * The version of each provider, by its name, sorted by name: every provider has one.
     *
     * @return the versions
     */
    public Map<String, FeatureVersion> versions() {
        Map<String, FeatureVersion> versions = new LinkedHashMap<>();
        byName.forEach((name, provider) -> versions.put(name, provider.version()));
        return Collections.unmodifiableMap(versions);
    }

    /**
     * The signers of a provider, by their names, in the order it gave them.
     *
     * @param provider the name of the provider
     * @return the signers; empty when there is no such provider
     */
    public Map<String, ProvidedSigner> signers(String provider) {
        Provider found = byName.get(provider);
        return found == null ? Map.of() : found.signers();
    }
}
