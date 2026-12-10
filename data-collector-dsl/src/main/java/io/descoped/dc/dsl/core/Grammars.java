package io.descoped.dc.dsl.core;

import java.util.Map;

/**
 * Makes the grammars of the features of a language for one parser: each grammar reads through the parser it is made
 * for, and a grammar may build on another's, so they are made together.
 */
@FunctionalInterface
public interface Grammars {

    /**
     * The grammars, by the name of their feature, in the order of the language's tables.
     *
     * @param parser the parser they read through
     * @return the grammars
     */
    Map<String, Grammar> of(Parser parser);
}
