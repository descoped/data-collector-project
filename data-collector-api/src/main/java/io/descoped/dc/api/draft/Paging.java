package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * How the pages of a resource follow one another.
 */
public sealed interface Paging permits Paging.NextLink, Paging.Cursor, Paging.Offset, Paging.PageNumber,
        Paging.LinkHeader, Paging.NoPaging {

    /**
     * Each page gives the URL of the next in a field of its answer, and none on the last.
     *
     * @param field the field of the answer that holds the next page's URL: {@code ["@odata.nextLink"]}
     * @param found how the reader knows it
     */
    record NextLink(List<String> field, Found found) implements Paging {

        /**
         * Creates the paging; the list is copied.
         *
         * @param field the field
         * @param found how it is known
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if the field is empty or not of words of the outline
         */
        public NextLink {
            field = DraftTexts.field(field, "field");
            Objects.requireNonNull(found, "found");
        }
    }

    /**
     * Each page gives a cursor in a field of its answer, which a query parameter asks the next page with.
     *
     * @param parameter the query parameter: {@code cursor}
     * @param field     the field of the answer that holds the cursor
     * @param found     how the reader knows it
     */
    record Cursor(String parameter, List<String> field, Found found) implements Paging {

        /**
         * Creates the paging; the list is copied.
         *
         * @param parameter the parameter
         * @param field     the field
         * @param found     how it is known
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline, or the field is empty
         */
        public Cursor {
            DraftTexts.word(parameter, "parameter");
            field = DraftTexts.field(field, "field");
            Objects.requireNonNull(found, "found");
        }
    }

    /**
     * A query parameter asks for the items from an offset; the resource's page size is the step.
     *
     * @param parameter the query parameter: {@code offset}
     * @param found     how the reader knows it
     */
    record Offset(String parameter, Found found) implements Paging {

        /**
         * Creates the paging.
         *
         * @param parameter the parameter
         * @param found     how it is known
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if the parameter is not a word of the outline
         */
        public Offset {
            DraftTexts.word(parameter, "parameter");
            Objects.requireNonNull(found, "found");
        }
    }

    /**
     * A query parameter asks for a page by its number.
     *
     * @param parameter the query parameter: {@code page}
     * @param first     the number of the first page
     * @param found     how the reader knows it
     */
    record PageNumber(String parameter, long first, Found found) implements Paging {

        /**
         * Creates the paging.
         *
         * @param parameter the parameter
         * @param first     the first page
         * @param found     how it is known
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if the parameter is not a word of the outline, or the first is below 0
         */
        public PageNumber {
            DraftTexts.word(parameter, "parameter");
            if (first < 0) {
                throw new IllegalArgumentException("first is below 0");
            }
            Objects.requireNonNull(found, "found");
        }
    }

    /**
     * Each page gives the next page's URL in its {@code Link} header (RFC 8288), which the document declares.
     */
    record LinkHeader() implements Paging {
    }

    /**
     * The reader found no paging: one answer holds every item, or the document does not say.
     */
    record NoPaging() implements Paging {
    }
}
