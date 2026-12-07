package io.descoped.dc.api.query;

import java.util.List;

/**
 * A query of a {@link QueryLanguage}, compiled: immutable and safe for threads. It reads a document of its language, as
 * the language {@linkplain QueryLanguage#parse(byte[]) read it} or as one of its items, or, for a language that
 * {@linkplain QueryLanguage#readsInput() reads its input}, the text of its input.
 */
public interface CompiledQuery {

    /**
     * Splits a document into its items, in the document's order: the items of {@code items} and the elements of
     * {@code each}. Each item is one the language {@linkplain QueryLanguage#isItem(Object) reads as it is} and
     * {@linkplain QueryLanguage#serialize(Object) writes}. A language whose queries split nothing keeps the default,
     * and says so with {@link #splits()}.
     *
     * @param document the document
     * @param bindings the query's bindings, with their values
     * @return the items; empty when there are none
     * @throws UnsupportedOperationException if the query splits nothing
     * @throws QueryException                if the query fails on the document; neither its message nor a
     *                                       cause shows the document
     */
    default List<?> split(Object document, List<QueryBinding> bindings) {
        throw new UnsupportedOperationException("A query of this language splits nothing");
    }

    /**
     * Whether the query splits a document, so it can be the split of {@code items} or {@code each}; the check refuses
     * one that does not before the specification runs. A query that gives one value only (a regular expression, a
     * CSS query that gives an attribute) answers {@code false}, and its {@link #split} is never called.
     *
     * @return {@code true} unless the query splits nothing
     */
    default boolean splits() {
        return true;
    }

    /**
     * The one value the query gives of a document, with its type: a {@code String}, a whole number as a
     * {@code Long}, any other number as a {@code java.math.BigDecimal} (or a {@code Double} when it is not finite), a
     * {@code Boolean}, or {@code null}.
     *
     * @param document the document, or for a language that reads its input the text of the input
     * @param bindings the query's bindings, with their values
     * @return the value, or {@code null}
     * @throws QueryException if the query fails on the document; neither its message nor a cause shows the
     *                        document
     */
    Object value(Object document, List<QueryBinding> bindings);
}
