package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A function that pages through an API: it calls its page function once for each page, with the cursor set, until
 * its condition holds.
 *
 * @param id        the function's id
 * @param cursor    the variable that gives each page its place
 * @param until     the condition that ends the paging, read after each page
 * @param readAhead the number of positions: when fewer than this are still to be published, the next page is fetched
 * @param keepPages whether the content of each page is kept in the topic's pages, under the page's cursor
 * @param page      the call of the function that fetches one page
 */
public record Paginate(String id, Cursor cursor, Condition until, int readAhead, boolean keepPages, Call page)
        implements Function {

    /**
     * Creates the paginate.
     *
     * @param id        the function's id
     * @param cursor    the cursor
     * @param until     the condition that ends the paging
     * @param readAhead the number of positions to read ahead
     * @param keepPages whether the content of each page is kept
     * @param page      the call of the page function
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the id is blank or read-ahead is negative
     */
    public Paginate {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(cursor, "cursor");
        Objects.requireNonNull(until, "until");
        if (readAhead < 0) {
            throw new IllegalArgumentException("readAhead is negative: " + readAhead);
        }
        Objects.requireNonNull(page, "page");
    }

    /**
     * {@code Paginate}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Paginate";
    }
}
