package io.descoped.dc.core.crawl;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * The URLs a {@code robots.txt} or a sitemap may list.
 */
final class WebUrls {

    /**
     * A URL of a sitemap is shorter than this, as sitemaps.org says.
     */
    static final int LENGTH_LIMIT = 2048;

    private WebUrls() {
    }

    /**
     * The URL a text writes.
     *
     * @param text the text, without surrounding space
     * @return the URL, which prints as the text, or {@code null} when the text is not an absolute {@code http} or
     * {@code https} URL with a host, shorter than {@value #LENGTH_LIMIT} characters
     */
    static URI absolute(String text) {
        // U+FFFD stands where the bytes were not UTF-8: the URL the site meant is not known
        if (text.length() >= LENGTH_LIMIT || text.indexOf('\uFFFD') >= 0) {
            return null;
        }
        try {
            URI url = new URI(text);
            String scheme = url.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
            // the authority, not URI.getHost(), which gives none for a host with a letter outside ASCII
            String authority = url.getRawAuthority();
            if (authority == null) {
                return null;
            }
            String host = authority.substring(authority.lastIndexOf('@') + 1);
            return host.isEmpty() || host.startsWith(":") ? null : url;
        } catch (URISyntaxException _) {
            return null;
        }
    }
}
