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
     * {@linkplain QueryLanguage#serialize(Object) writes}. A language whose queries split nothing keeps the default.
     *
     * @param document the document
     * @param bindings the query's bindings, with their values
     * @return the items; empty when there are none
     * @throws UnsupportedOperationException if a query of the language splits nothing
     */
    default List<?> split(Object document, List<QueryBinding> bindings) {
        throw new UnsupportedOperationException("A query of this language splits nothing");
    }

    /**
     * The one value the query gives of a document, with its type: a {@code String}, a whole number as a
     * {@code Long}, any other number as a {@code java.math.BigDecimal} (or a {@code Double} when it is not finite), a
     * {@code Boolean}, or {@code null}.
     *
     * @param document the document, or for a language that reads its input the text of the input
     * @param bindings the query's bindings, with their values
     * @return the value, or {@code null}
     */
    Object value(Object document, List<QueryBinding> bindings);
}
