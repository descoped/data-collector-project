package io.descoped.dc.api.model.crawl;

import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A sitemap a crawl names by its URL.
 *
 * @param url the URL; one that starts with {@code /} is the source's URL followed by it
 */
public record SitemapUrl(Value url) implements SitemapSource {

    /**
     * Creates the source.
     *
     * @param url the URL
     * @throws NullPointerException if the URL is {@code null}
     */
    public SitemapUrl {
        Objects.requireNonNull(url, "url");
    }

    /**
     * The kind alone: the URL may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SitemapUrl[]";
    }
}
