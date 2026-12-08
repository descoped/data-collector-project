package io.descoped.dc.core.crawl;

import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.parser.StreamParser;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The hyperlinks of an HTML page as the HTML standard has them, which a crawl follows: each {@code a} and {@code area}
 * element with an {@code href}, in the page's order, with whether its {@code rel} holds {@code nofollow}; the page's
 * first {@code <base href>}; and the directives of its robots meta elements ({@code <meta name="robots">} and
 * {@code <meta name="data-collector">}). The page is read with jsoup's stream parser, an element at a time, each
 * dropped once it is read, so a large page is never held as a tree.
 * <p>
 * The bytes are read in the charset of a byte order mark, else of the {@code Content-Type}, else of a
 * {@code <meta charset>} in the first 1 024 bytes, else UTF-8. An {@code href} is given as the page writes it: the
 * crawl resolves it against the base and takes its canonical form. Nothing of a page is logged.
 */
public final class HtmlLinks {

    // the bytes a charset is looked for in, as the HTML standard's prescan does
    private static final int PRESCAN = 1024;
    // white space follows white space only past a quote, so a long run of it, in a site's Content-Type, is read once
    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*(?:[\"']\\s*)?([A-Za-z0-9._:-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern META = Pattern.compile("<meta[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final String HREF = "href";

    private HtmlLinks() {
    }

    /**
     * A hyperlink of a page.
     *
     * @param href     its {@code href}, as the page writes it
     * @param nofollow whether its {@code rel} holds {@code nofollow}
     */
    public record Link(String href, boolean nofollow) {
    }

    /**
     * What a page says to a crawl.
     *
     * @param base       the {@code href} of its first {@code base} element that has one, as the page writes it, or
     *                   {@code null}
     * @param directives what its robots meta elements say
     * @param links      its hyperlinks, in its order; empty when they were not read
     */
    public record Page(String base, Directives directives, List<Link> links) {

        /**
         * Copies the links.
         *
         * @param base       the base, or {@code null}
         * @param directives the directives
         * @param links      the links
         */
        public Page {
            links = List.copyOf(links);
        }
    }

    /**
     * Reads a page.
     *
     * @param html        the page's bytes
     * @param contentType its {@code Content-Type}, or {@code null}
     * @param links       whether its links are read; else only its base and its directives
     * @return what it says
     */
    public static Page read(byte[] html, String contentType, boolean links) {
        String base = null;
        Directives directives = Directives.NONE;
        List<Link> found = new ArrayList<>();
        try (StreamParser parser = new StreamParser(Parser.htmlParser()).parse(reader(html, contentType), "")) {
            Iterator<Element> elements = parser.iterator();
            while (elements.hasNext()) {
                Element element = elements.next();
                switch (element.normalName()) {
                    case "a", "area" -> {
                        if (links && element.hasAttr(HREF)) {
                            found.add(link(element));
                        }
                    }
                    case "base" -> {
                        if (base == null && element.hasAttr(HREF)) {
                            base = element.attr(HREF);
                        }
                    }
                    case "meta" -> {
                        String name = element.attr("name").strip().toLowerCase(Locale.ROOT);
                        if (name.equals("robots") || name.equals(Directives.AGENT)) {
                            directives = directives.and(Directives.of(element.attr("content")));
                        }
                    }
                    default -> {
                        // no other element says anything to a crawl
                    }
                }
                element.remove();
            }
        }
        return new Page(base, directives, found);
    }

    /**
     * The hyperlinks of a part of a page, as a region's query gives it: HTML in UTF-8.
     *
     * @param html the part
     * @return its hyperlinks, in its order
     */
    public static List<Link> links(byte[] html) {
        return read(html, "text/html; charset=utf-8", true).links();
    }

    private static Link link(Element element) {
        boolean nofollow = false;
        for (String token : element.attr("rel").toLowerCase(Locale.ROOT).split("[\\s]+")) {
            nofollow |= token.equals("nofollow");
        }
        return new Link(element.attr(HREF), nofollow);
    }

    // the page as text, in its charset
    private static Reader reader(byte[] html, String contentType) {
        int skip = 0;
        Charset charset = null;
        if (html.length >= 3 && (html[0] & 0xFF) == 0xEF && (html[1] & 0xFF) == 0xBB && (html[2] & 0xFF) == 0xBF) {
            charset = StandardCharsets.UTF_8;
            skip = 3;
        } else if (html.length >= 2 && (html[0] & 0xFF) == 0xFE && (html[1] & 0xFF) == 0xFF) {
            charset = StandardCharsets.UTF_16BE;
            skip = 2;
        } else if (html.length >= 2 && (html[0] & 0xFF) == 0xFF && (html[1] & 0xFF) == 0xFE) {
            charset = StandardCharsets.UTF_16LE;
            skip = 2;
        }
        if (charset == null && contentType != null) {
            charset = charset(contentType);
        }
        if (charset == null) {
            String head = new String(html, 0, Math.min(PRESCAN, html.length), StandardCharsets.ISO_8859_1);
            Matcher meta = META.matcher(head);
            while (charset == null && meta.find()) {
                charset = declared(meta.group());
            }
        }
        return new InputStreamReader(new ByteArrayInputStream(html, skip, html.length - skip),
                charset == null ? StandardCharsets.UTF_8 : charset);
    }

    // the charset a meta element declares, as HTML's prescan reads it: a content attribute counts only as the
    // content-type's, and a UTF-16 the bytes could not have spelled it in is UTF-8
    private static Charset declared(String meta) {
        String element = meta.toLowerCase(Locale.ROOT);
        if (element.contains("content=") && !element.contains("http-equiv")) {
            return null;
        }
        Charset charset = charset(meta);
        return charset != null && charset.name().startsWith("UTF-16") ? StandardCharsets.UTF_8 : charset;
    }

    // the charset a text names, when the JDK has it
    private static Charset charset(String text) {
        Matcher matcher = CHARSET.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Charset.forName(matcher.group(1));
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * What a page's robots directives say to a crawl: {@code noindex} (its document is not stored) and
     * {@code nofollow} (none of its links is followed); {@code none} is both. Other directives say nothing to a crawl.
     *
     * @param noindex  whether the page is not to be stored
     * @param nofollow whether its links are not to be followed
     */
    public record Directives(boolean noindex, boolean nofollow) {

        /**
         * No directive.
         */
        public static final Directives NONE = new Directives(false, false);

        /**
         * The name dc is told apart by, in a meta element's name and as the agent an {@code X-Robots-Tag} names.
         */
        public static final String AGENT = "data-collector";

        // the directives of X-Robots-Tag that have a value after a ':', which is not an agent
        private static final List<String> VALUED = List.of("unavailable_after", "max-snippet", "max-image-preview",
                "max-video-preview");

        /**
         * The directives of a robots meta element's content: a list of directives, separated by commas.
         *
         * @param content the content
         * @return the directives
         */
        public static Directives of(String content) {
            Directives directives = NONE;
            for (String token : content.split(",")) {
                directives = directives.and(token);
            }
            return directives;
        }

        /**
         * The directives of a response's {@code X-Robots-Tag} headers for dc: each a list of directives, separated by
         * commas, for every agent, or for the agent named before them ({@code googlebot: noindex}); those for
         * {@value #AGENT} are dc's.
         *
         * @param values the values of the headers
         * @return the directives
         */
        public static Directives ofHeaders(List<String> values) {
            Directives directives = NONE;
            for (String value : values) {
                String agent = null;
                for (String written : value.split(",")) {
                    String token = written;
                    int colon = written.indexOf(':');
                    if (colon > 0) {
                        String name = written.substring(0, colon).strip().toLowerCase(Locale.ROOT);
                        // an agent's name is one word: the time of an unavailable_after date, after its comma, is not
                        if (!VALUED.contains(name) && name.chars().noneMatch(Character::isWhitespace)) {
                            agent = name;
                            token = written.substring(colon + 1);
                        }
                    }
                    if (agent == null || agent.equals(AGENT)) {
                        directives = directives.and(token);
                    }
                }
            }
            return directives;
        }

        /**
         * Whether a directive holds.
         *
         * @return {@code true} when {@code noindex} or {@code nofollow} does
         */
        public boolean any() {
            return noindex || nofollow;
        }

        /**
         * These directives and others.
         *
         * @param other the others
         * @return what both say
         */
        public Directives and(Directives other) {
            return new Directives(noindex || other.noindex, nofollow || other.nofollow);
        }

        private Directives and(String token) {
            return switch (token.strip().toLowerCase(Locale.ROOT)) {
                case "noindex" -> new Directives(true, nofollow);
                case "nofollow" -> new Directives(noindex, true);
                case "none" -> new Directives(true, true);
                default -> this;
            };
        }
    }
}
