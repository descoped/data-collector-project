package io.descoped.dc.core;

import java.util.List;

/**
 * The shape of a made-up case: what its specification does and what its source holds. {@link CaseText} writes the
 * specification of a shape, and {@link CaseSource} answers its requests. A shape is plain data, made from a seed by
 * {@link CaseGenerator}, so a case can be made again, and made smaller, from its shape alone.
 * <p>
 * The source holds a feed of entries at the positions 1 to {@link #entries()}, in pages: page {@code p} holds
 * {@code pages().get(p)} entries, after those of the pages before it. Every entry stores something, so no position
 * is left without content (X3 in docs/new-engine.md).
 *
 * @param format   the format of the source's documents
 * @param split    how the items are split from a page
 * @param key      how the key of an item is read
 * @param paging   how the pages are walked, or {@code null} for one {@code get} of a list
 * @param mark     for one {@code get} of a list: whether its URL starts after the last position of the stream
 * @param pages    the number of entries on each page; one {@code get} of a list has one page
 * @param bare     the index of a page the source answers without its items field (JSON pages only), or -1
 * @param item     what an item does
 * @param requests the headers, variables and rules of the requests
 * @param limits   the entry limits that do not cut the stream
 * @param threads  {@code data.collector.worker.threads}, or 0 for the default
 */
record CaseShape(Format format, Split split, Key key, Paging paging, boolean mark, List<Integer> pages, int bare,
                 Item item, Requests requests, Limits limits, int threads) {

    CaseShape {
        pages = List.copyOf(pages);
    }

    /**
     * The format of the source's documents.
     */
    enum Format {
        JSON, XML
    }

    /**
     * How the items are split: a query (jq on JSON, XPath on XML), or an item stream ({@code json-items},
     * {@code xml-items}).
     */
    enum Split {
        QUERY, STREAM
    }

    /**
     * How the key of an item is read: the query of its id, a regular expression over the query of its code, or an
     * {@code eval} that adds one to the position before it.
     */
    enum Key {
        QUERY, REGEX, EVAL
    }

    /**
     * The method of the request of an item's document.
     */
    enum Method {
        GET, POST, PUT, DELETE
    }

    /**
     * The body of the request of an item's document.
     */
    enum Body {
        NONE, TEXT, FORM, MULTIPART
    }

    /**
     * Which function has a {@code retry while} line.
     */
    enum Retry {
        NONE, PAGE, DOCUMENT
    }

    /**
     * The {@code accept} lines of the document's function: none (only 200), codes ({@code accept 200, 404}), or a code
     * with {@code when} ({@code accept 200} and {@code accept 404 when ... is "gone"}).
     */
    enum Accept {
        NONE, CODES, WHEN
    }

    /**
     * How a paginate walks the pages.
     *
     * @param readAhead       the read-ahead, 1 to 5 (0 waits for ever on today's engine: X1)
     * @param keepPages       whether the pages are kept
     * @param byPosition      whether the cursor is a position (the page from it), not the number of a page
     * @param untilExpression whether the {@code until} is an expression, not {@code is null}
     */
    record Paging(int readAhead, boolean keepPages, boolean byPosition, boolean untilExpression) {
    }

    /**
     * What an item does.
     *
     * @param store         whether the item stores itself at once
     * @param state         whether that store has a state
     * @param variable      whether the item has a variable, which its store state, its call and the body read
     * @param each          whether the item has an {@code each} over its parts that stores
     * @param depth         how deep the item fetches: 0 nothing, 1 its document, 2 and the document's referral, 3
     *                      and the referral's referral
     * @param method        the method of the document's request
     * @param body          the body of the document's request
     * @param documentEach  whether the document's function has an {@code each} over its parts that stores
     */
    record Item(boolean store, boolean state, boolean variable, boolean each, int depth, Method method, Body body,
                boolean documentEach) {
    }

    /**
     * The headers, variables and rules of the requests.
     *
     * @param specificationHeader whether the specification has a header
     * @param functionHeader      whether each function has a header of its own
     * @param baseVariable        whether the URLs start with a variable of the specification
     * @param retry               which function has {@code retry while 503}
     * @param accept              the accept lines of the document's function
     */
    record Requests(boolean specificationHeader, boolean functionHeader, boolean baseVariable, Retry retry,
                    Accept accept) {
    }

    /**
     * The entry limits a case has as a shape, large enough not to cut the stream ({@link #enoughEntries()}): the
     * specification's and the worker's ({@code stopAtNumberOfIterations}).
     *
     * @param specification whether the specification has a limit
     * @param worker        whether the worker has a limit
     */
    record Limits(boolean specification, boolean worker) {
    }

    /**
     * An entry limit that does not cut the stream: the limit counts a page and an entry alike, and a request of a page
     * after the last one too.
     *
     * @return the limit
     */
    int enoughEntries() {
        return entries() + 2 * (pages.size() + 1) + 5;
    }

    /**
     * The specification's entry limit of the shape.
     *
     * @return the limit, or 0 for none
     */
    int specificationLimit() {
        return limits.specification() ? enoughEntries() : 0;
    }

    /**
     * The worker's entry limit of the shape.
     *
     * @return the limit, or 0 for none
     */
    int workerLimit() {
        return limits.worker() ? enoughEntries() : 0;
    }

    /**
     * The number of entries of the feed.
     *
     * @return the number
     */
    int entries() {
        return pages.stream().mapToInt(Integer::intValue).sum();
    }

    /**
     * The number of pages a run from the start asks for: a page without entries ends the stream on both engines
     * ("a page that has no entries is the last one", docs/specification-dsl.md), so a paginate asks for no page after
     * the first page without entries.
     *
     * @return the number of pages
     */
    int reachedPages() {
        if (paging == null) {
            return pages.size();
        }
        for (int page = 0; page < pages.size(); page++) {
            if (pages.get(page) == 0) {
                return page + 1;
            }
        }
        return pages.size();
    }

    /**
     * The number of entries a run from the start writes: those of the pages before the first page without entries.
     *
     * @return the number of entries
     */
    int reachedEntries() {
        return first(reachedPages()) - 1;
    }

    /**
     * The first position of a page.
     *
     * @param page the index of the page
     * @return the position of its first entry, or of the entry after the pages before it when it has none
     */
    int first(int page) {
        int first = 1;
        for (int p = 0; p < page && p < pages.size(); p++) {
            first += pages.get(p);
        }
        return first;
    }

    /**
     * The index of the page that holds a position.
     *
     * @param position the position
     * @return the index, or -1 when no page holds it
     */
    int pageOf(int position) {
        for (int p = 0; p < pages.size(); p++) {
            if (position >= first(p) && position < first(p) + pages.get(p)) {
                return p;
            }
        }
        return -1;
    }

    /**
     * Whether the case walks pages with a paginate.
     *
     * @return {@code true} for a paginate, {@code false} for one {@code get} of a list
     */
    boolean paginates() {
        return paging != null;
    }

    /**
     * Whether the pages are kept in {@code <topic>-pages}.
     *
     * @return whether they are
     */
    boolean keepsPages() {
        return paging != null && paging.keepPages();
    }
}
