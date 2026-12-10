package io.descoped.dc.api.model.crawl;

import io.descoped.dc.api.model.Query;

/**
 * The links of its HTML pages a {@link Crawl} follows: the hyperlinks of the HTML standard, {@code a} and {@code area}
 * elements with an {@code href}, read by dc in a page's order, to a depth. A link of a page at depth d has depth d + 1,
 * and is followed only when that is at most the depth.
 *
 * @param depth  the most depth of a page the crawl follows a link to, at least 1
 * @param region the query whose matches are the regions of a page where its links are read, a query of {@code css}, or
 *               {@code null} for the whole page
 */
public record FollowLinks(int depth, Query region) {

    /**
     * Checks the depth.
     *
     * @param depth  the most depth
     * @param region the query of the regions, or {@code null}
     * @throws IllegalArgumentException if the depth is below 1
     */
    public FollowLinks {
        if (depth < 1) {
            throw new IllegalArgumentException("depth is below 1");
        }
    }

    /**
     * The depth and whether it has a region, without the region's query.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FollowLinks[depth=" + depth + (region == null ? "" : ", region") + "]";
    }
}
