package io.descoped.dc.testkit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What one page of a request function or a feed would do, tried against an answer with nothing sent and nothing
 * stored ({@link SpecificationCase#dryRun}): the request it would send, the entries it would write, its next page and
 * whether the stream would end. The kit's own record of dc's dry run, so a test names no class of dc's engine.
 *
 * @param method      the method of the request
 * @param url         the URL of the request, a secret's value masked
 * @param headers     the headers of the request by name, a secret's value masked
 * @param items       the entries the page would write, in order
 * @param next        the paging value of the next page, as its text, or {@code null} when there is none
 * @param endOfStream whether the page would end the stream
 * @param keptPage    the mark the page's record would have in the page topic ({@code <topic>-pages}), as JSON, without
 *                    what only a run knows (where the stream was, the positions the page released, the state of every
 *                    key); {@code null} when no page would be kept, as for a request that is no feed
 * @param failure     why the page would fail, or {@code null}
 */
public record TriedPage(String method, String url, Map<String, List<String>> headers, List<Item> items, String next,
                        boolean endOfStream, String keptPage, String failure) {

    /**
     * Copies the headers and the items.
     *
     * @param method      the method
     * @param url         the URL
     * @param headers     the headers
     * @param items       the entries
     * @param next        the next page, or {@code null}
     * @param endOfStream whether the stream would end
     * @param keptPage    the mark of the page kept, or {@code null}
     * @param failure     the failure, or {@code null}
     */
    public TriedPage {
        headers = headers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        items = List.copyOf(Objects.requireNonNull(items, "items"));
    }

    /**
     * The positions of the entries, in order.
     *
     * @return the positions
     */
    public List<String> positions() {
        return items.stream().map(Item::position).toList();
    }

    /**
     * An entry the page would write.
     *
     * @param position its position
     * @param stored   what it would store, each content's text by its key; a content that is not text has none
     */
    public record Item(String position, Map<String, String> stored) {

        /**
         * Copies what it would store.
         *
         * @param position its position
         * @param stored   its contents by key
         */
        public Item {
            stored = Collections.unmodifiableMap(new LinkedHashMap<>(stored));
        }
    }
}
