package io.descoped.dc.core.query;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.language.LanguageWords;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The query languages dc has, each found by its name: the providers of {@link QueryLanguage}, loaded once with the
 * {@link ServiceLoader}. A name is looked up among them only, so a specification never names a class. A name two
 * providers give, a name the text cannot write as a name, and a name the language takes ({@link LanguageWords}: a
 * word of the core or of {@code api}, such as the terms of a query {@code body}, {@code json-items} and
 * {@code xml-items}, a word kept for later, {@code core} or {@code api}) are refused: {@link #installed()} throws,
 * with an error that names it, every time it is asked, so no specification is checked or run with the providers in
 * that state.
 */
public final class QueryLanguages {

    // a name of the text of a specification: an ASCII letter or _, then ASCII letters, digits, _ and -
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");


    private final Map<String, QueryLanguage> byName;

    private QueryLanguages(Map<String, QueryLanguage> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    // loaded once; a problem with the providers is kept and reported on every use
    private static final class Installed {
        private static final QueryLanguages LANGUAGES;
        private static final IllegalStateException FAILURE;

        static {
            QueryLanguages languages = null;
            IllegalStateException failure = null;
            try {
                List<QueryLanguage> providers = new ArrayList<>();
                ServiceLoader.load(QueryLanguage.class, QueryLanguages.class.getClassLoader()).forEach(providers::add);
                languages = of(providers);
            } catch (IllegalStateException e) {
                failure = e;
            } catch (ServiceConfigurationError e) {
                failure = new IllegalStateException("A query language cannot be loaded: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                // anything else a provider throws is kept too, never an ExceptionInInitializerError
                failure = new IllegalStateException("A query language cannot be loaded: it failed with "
                        + e.getClass().getName(), e);
            }
            LANGUAGES = languages;
            FAILURE = failure;
        }

        private Installed() {
        }
    }

    /**
     * The languages of the providers found with the {@link ServiceLoader}.
     *
     * @return the languages
     * @throws IllegalStateException if two providers give one name, or a provider gives a name that is not one or
     *                               fails to give one
     */
    public static QueryLanguages installed() {
        if (Installed.FAILURE != null) {
            throw new IllegalStateException(Installed.FAILURE.getMessage(), Installed.FAILURE);
        }
        return Installed.LANGUAGES;
    }

    /**
     * The languages of the given providers.
     *
     * @param providers the providers
     * @return the languages
     * @throws IllegalStateException if two providers give one name, or a provider gives a name that is not one or
     *                               fails to give one
     */
    public static QueryLanguages of(List<QueryLanguage> providers) {
        Map<String, QueryLanguage> byName = new TreeMap<>();
        for (QueryLanguage provider : providers) {
            String name;
            try {
                name = provider.name();
            } catch (RuntimeException e) {
                // the provider's message is not shown: the class of the failure says what went wrong
                throw new IllegalStateException("A query language's name cannot be read: "
                        + provider.getClass().getName() + " failed with " + e.getClass().getName(), e);
            }
            if (name == null || !NAME.matcher(name).matches()) {
                throw new IllegalStateException("A query language's name is not a name of the text: " + name + " ("
                        + provider.getClass().getName() + ")");
            }
            // one rule for the words no feature may take; the terms of a query (body, json-items, xml-items) are
            // words of api
            if (LanguageWords.taken(name)) {
                throw new IllegalStateException("A query language's name is a word of the language or the name of"
                        + " one of its features, which no feature may take: " + name + " ("
                        + provider.getClass().getName() + ")");
            }
            if (provider.version() == null || provider.meaning() == null || provider.gives() == null) {
                throw new IllegalStateException("The query language " + name + " gives no version, meaning or"
                        + " result (" + provider.getClass().getName() + ")");
            }
            QueryLanguage other = byName.putIfAbsent(name, provider);
            if (other != null) {
                throw new IllegalStateException("Two query languages are named " + name + ": "
                        + other.getClass().getName() + " and " + provider.getClass().getName());
            }
        }
        return new QueryLanguages(byName);
    }

    /**
     * The language of a name.
     *
     * @param name the name
     * @return the language, or {@code null} when no provider has the name
     */
    public QueryLanguage find(String name) {
        return name == null ? null : byName.get(name);
    }

    /**
     * The names, sorted.
     *
     * @return the names
     */
    public Set<String> names() {
        return byName.keySet();
    }
}
