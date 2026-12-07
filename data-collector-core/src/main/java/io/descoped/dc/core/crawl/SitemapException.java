package io.descoped.dc.core.crawl;

import java.io.Serial;

/**
 * A document that is not a sitemap that can be read, or that is larger than a sitemap may be. The message names the
 * limit, or the parser's failure by its class, line and column; it holds nothing of the document, and the parser's
 * exception, which may, is not its cause.
 */
public final class SitemapException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    SitemapException(String message) {
        super(message);
    }
}
