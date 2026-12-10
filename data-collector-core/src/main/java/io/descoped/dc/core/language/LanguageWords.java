package io.descoped.dc.core.language;

import io.descoped.dc.dsl.BuiltIn;

/**
 * The words a provider of a query language or of functions may not take as its name: no feature takes a word of the
 * core or of another feature, so a provider's name is never a word of the core or of {@code api}, a word kept for
 * later, or the name of a feature dc builds in.
 */
public final class LanguageWords {

    private LanguageWords() {
    }

    /**
     * Whether a name is taken by the language.
     *
     * @param name the name a provider gives
     * @return {@code true} when the core or a feature dc builds in has it
     */
    public static boolean taken(String name) {
        return BuiltIn.LANGUAGE.allWords().contains(name) || BuiltIn.LANGUAGE.reserved().contains(name)
                || BuiltIn.LANGUAGE.features().stream().anyMatch(feature -> feature.name().equals(name));
    }
}
