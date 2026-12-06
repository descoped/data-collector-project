package io.descoped.dc.api.signing;

import io.descoped.dc.api.model.FeatureVersion;

import java.util.Map;

/**
 * Signers of requests a deployment gives specifications under a name: a specification signs requests with one as
 * {@code signed by provider.signer(name = argument, ...)}, in the block of its source (every request to the origin of
 * the source's URL) or as a line of one request. This is how a specification reaches a security scheme of a service's
 * own that signs each request, such as an HMAC of the method, the path and the body, which no login and no function can
 * do, since neither sees the request. dc calls only the signers a provider gives, by their names; it loads no class by
 * a name of a specification and calls nothing by reflection.
 *
 * <p>A provider is a feature of the language of its own: a specification that names it names it, with the version it
 * is written for, on its {@code uses} line ({@code uses api 1, hmac 1}), and dc refuses one that names a version the
 * provider does not read ({@link #version()}). Each signer says what it does, the arguments it takes and the headers
 * it adds ({@link ProvidedSigner}).
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. The providers are loaded once, and
 * their signers are shared by every worker, so a signer must be thread-safe. A provider's name, the names of its
 * signers and of their arguments are names of the text language: an ASCII letter or {@code _}, then ASCII letters,
 * digits, {@code _} and {@code -}. Two providers of one name, a name that is not a name, a name of a word of the
 * language, of a query language or of a provider of functions, and a signer that adds no header or one whose name
 * HTTP does not allow, stop the worker from being built, with an error that names it.
 */
public interface SignerProvider {

    /**
     * The name a specification signs by, and names the feature by on its {@code uses} line.
     *
     * @return the name
     */
    String name();

    /**
     * The version of the provider as a feature: a later minor only adds signers, and a new major may change or remove
     * them.
     *
     * @return the version
     */
    FeatureVersion version();

    /**
     * What the signers are for, in one sentence.
     *
     * @return the text
     */
    String meaning();

    /**
     * The signers, by their names, each with what it does, takes and adds.
     *
     * @return the signers
     */
    Map<String, ProvidedSigner> signers();
}
