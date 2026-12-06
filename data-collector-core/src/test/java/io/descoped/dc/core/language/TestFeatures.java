package io.descoped.dc.core.language;

import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;

/**
 * The features of given providers, for the tests of other packages: dc itself has only the installed ones.
 */
public final class TestFeatures {

    private TestFeatures() {
    }

    /**
     * The features of the providers.
     *
     * @param languages the query languages
     * @param functions the providers of functions
     * @return the features
     */
    public static LanguageFeatures of(QueryLanguages languages, FunctionProviders functions) {
        return LanguageFeatures.of(languages, functions);
    }
}
