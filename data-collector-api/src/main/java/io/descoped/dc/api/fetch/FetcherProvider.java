package io.descoped.dc.api.fetch;

import io.descoped.dc.api.model.FeatureVersion;

import java.util.List;
import java.util.Map;

/**
 * A fetcher a deployment gives specifications under a name: a request or a feed of a specification fetches through it
 * with the line {@code fetch with name(option = value, ...)}; without that line it fetches through {@code http}, dc's
 * own, which is part of {@code api 1} and never named. This is how dc reaches what {@code java.net.http} cannot, such
 * as a page a browser renders. dc calls only the providers it found, by their names; it loads no class by a name of a
 * specification and calls nothing by reflection.
 *
 * <p>A provider is a feature of the language of its own: a specification that fetches through it names it, with the
 * version it is written for, on its {@code uses} line ({@code uses api 1, files 1}), and dc refuses one that names a
 * version the provider does not read ({@link #version()}). Its options ({@link #options()}) are listed in its document
 * for tools, and checked before a run: a text gives every option that is required, and none the fetcher does not
 * take, each of its type, and then {@link #check} says what else is wrong.
 *
 * <p>A request that fetches through a provider's fetcher has no login ({@code auth}) and no signer
 * ({@code signed by}), and the source's signer does not sign it: dc refuses them before the run, or at the request when
 * only the run knows where it goes, since a fetcher may make requests of its own that dc cannot sign.
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. The providers are loaded once and
 * shared by every worker. A provider's name and the names of its options are names of the text language: an ASCII
 * letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}. Two providers of one name, a name that is not
 * a name, the name {@code http}, a name of a word of the language or of another feature, and an option named twice,
 * stop the worker from being built, with an error that names it.
 */
public interface FetcherProvider {

    /**
     * The name a request fetches with, and a specification names the feature by on its {@code uses} line.
     *
     * @return the name
     */
    String name();

    /**
     * The version of the provider as a feature: a later minor only adds options, and a new major may change or remove
     * them.
     *
     * @return the version
     */
    FeatureVersion version();

    /**
     * What the fetcher is for, in one sentence.
     *
     * @return the text
     */
    String meaning();

    /**
     * The options the fetcher takes, in order.
     *
     * @return the options
     */
    List<FetcherOption> options();

    /**
     * What is wrong with the options a text gives, before a run, beyond what {@link #options()} says: each problem in
     * a sentence that names the option and never its value. dc has checked already that every required option is
     * given, no other, and each of its type.
     *
     * @param options the options whose values the text writes (a text, a whole number or a boolean), by their names;
     *                an option the text gives as a name or a setting is not in the map, since only the run knows its
     *                value
     * @return the problems; empty when there are none
     */
    default List<String> check(Map<String, Object> options) {
        return List.of();
    }

    /**
     * Whether its fetchers open browser sessions ({@link Fetcher#session(SessionRequest)}), which a journey of the
     * feature {@code journey} runs in: a journey through a fetcher that does not is refused before the run
     * ({@code journey.no-sessions}). None by default.
     *
     * @return {@code true} when it offers sessions
     */
    default boolean sessions() {
        return false;
    }

    /**
     * Opens the fetcher of one run, before its first request through it. dc closes it when the run ends.
     *
     * @param context what the run gives the fetcher
     * @return the fetcher
     */
    Fetcher open(FetcherContext context);
}
