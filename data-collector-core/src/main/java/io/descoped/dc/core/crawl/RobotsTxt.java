package io.descoped.dc.core.crawl;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What the {@code robots.txt} of a site says to one crawler (RFC 9309): which paths it may fetch, the sitemaps it
 * lists, and the delay it asks for.
 * <p>
 * The crawler obeys the groups that name its product token, in any case, combined into one; when none does, the groups
 * of {@code *}; when there is none of those either, nothing. A {@code user-agent} line names a token by the letters,
 * {@code -} and {@code _} it starts with, so {@code data-collector/4.0} names {@code data-collector} and
 * {@code data} does not. A line that is neither a {@code user-agent}, an {@code allow} nor a {@code disallow} ends no
 * group.
 * <p>
 * Of the rules that match a path, the one with the longest pattern decides, and {@code allow} when two are as long. A
 * pattern is matched from the start of the path and query, with {@code *} for any characters and a last {@code $} for
 * the end. Before the comparison, path and pattern are written the same way: an octet outside ASCII, a space or a
 * control is percent-encoded, a percent-encoded unreserved character (RFC 3986) is decoded, and the hex digits are
 * upper case; a {@code *} or {@code $} of the path is encoded, so a pattern names one as {@code %2A} or {@code %24};
 * and in a query, {@code %2F} and {@code %3A} are {@code /} and {@code :}, as the table of RFC 9309 2.2.2 has a URL in
 * a query match both ways.
 * <p>
 * {@code Sitemap} lines are read wherever they are. {@code Crawl-delay}, which the RFC does not have, is read as
 * seconds; it counts for the crawlers a group names above it, and the longest of them counts.
 * <p>
 * At most {@value #MAX_BYTES} bytes are read, and a line the limit cuts is not read. A line that cannot be read is
 * skipped, and nothing of a file is in a message or a log.
 */
public final class RobotsTxt {

    /**
     * The product token of dc, which a site's {@code robots.txt} names it by.
     */
    public static final String PRODUCT_TOKEN = "data-collector";

    /**
     * The most bytes of a file that are read: 500 KiB, the least limit RFC 9309 allows.
     */
    public static final int MAX_BYTES = 500 * 1024;

    private static final String ROBOTS_PATH = "/robots.txt";
    private static final int TOO_MANY_REQUESTS = 429;
    private static final Pattern SECONDS = Pattern.compile("\\d++(?:\\.\\d*+)?+|\\.\\d++");
    private static final double MOST_SECONDS = 1e9;
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private static final RobotsTxt ALL_ALLOWED = new RobotsTxt(List.of(), List.of(), null, false);
    private static final RobotsTxt UNREACHABLE = new RobotsTxt(List.of(), List.of(), null, true);

    private final List<Rule> rules;
    private final List<URI> sitemaps;
    private final Duration crawlDelay;
    private final boolean unreachable;

    private RobotsTxt(List<Rule> rules, List<URI> sitemaps, Duration crawlDelay, boolean unreachable) {
        this.rules = rules;
        this.sitemaps = sitemaps;
        this.crawlDelay = crawlDelay;
        this.unreachable = unreachable;
    }

    /**
     * What the answer to a request for {@code /robots.txt} says to dc (RFC 9309 2.3.1). The status is that of the
     * answer at the end of the file's redirects, which the caller follows, five at least (RFC 9309 2.3.1.2). A
     * successful answer is read. A status from 400 to 499 but 429 says the site has no file, so every path is allowed.
     * Any other status says the file cannot be reached, so no path is allowed for now: a 3xx, a redirect that was not
     * followed to an end, which never opens the site; and 429 among them, by which a site asks to be left alone for a
     * while, and which the RFC lets a crawler read as it will.
     *
     * @param status the status of the answer at the end of its redirects
     * @param body   the body of the answer, which is read when the status is from 200 to 299 only; it is not closed
     * @return what the answer says
     * @throws IOException when the body cannot be read
     */
    public static RobotsTxt answered(int status, InputStream body) throws IOException {
        if (status >= 200 && status < 300) {
            return parse(body, PRODUCT_TOKEN);
        }
        return status >= 400 && status < 500 && status != TOO_MANY_REQUESTS ? ALL_ALLOWED : UNREACHABLE;
    }

    /**
     * What a site says when it has no file, as a 404 says it: every path is allowed. A crawl's dry run, which reads no
     * file, takes it for every origin.
     *
     * @return a file that allows every path
     */
    public static RobotsTxt allowingAll() {
        return ALL_ALLOWED;
    }

    /**
     * What a site says when its file cannot be reached, as when no answer comes: no path is allowed for now.
     *
     * @return a file that allows nothing and {@link #isUnreachable() is unreachable}
     */
    public static RobotsTxt unreachable() {
        return UNREACHABLE;
    }

    /**
     * Reads a file.
     *
     * @param body         the bytes of the file, which are not closed
     * @param productToken the product token of the crawler whose rules are read
     * @return what the file says to that crawler
     * @throws IOException when the file cannot be read
     */
    public static RobotsTxt parse(InputStream body, String productToken) throws IOException {
        Parser parser = new Parser(productToken);
        // a char per octet, so a pattern keeps the octets the file has
        wholeLines(body).lines().forEach(parser::line);
        return parser.result();
    }

    /**
     * Whether the file allows a path. {@code /robots.txt} is always allowed.
     *
     * @param path the path of a URL with its query, as the URL writes them: {@code /search?q=a%20b}
     * @return whether the path may be fetched
     */
    public boolean allows(String path) {
        int fragment = path.indexOf('#');
        String target = fragment < 0 ? path : path.substring(0, fragment);
        if (!target.startsWith("/")) {
            target = "/" + target;
        }
        if (ROBOTS_PATH.equals(target)) {
            return true;
        }
        if (unreachable) {
            return false;
        }
        String normalized = normalize(new String(target.getBytes(StandardCharsets.UTF_8),
                StandardCharsets.ISO_8859_1), false);
        boolean allowed = true;
        int longest = -1;
        for (Rule rule : rules) {
            if (rule.length() >= longest && rule.matches(normalized)) {
                allowed = rule.length() > longest ? rule.allow() : allowed || rule.allow();
                longest = rule.length();
            }
        }
        return allowed;
    }

    /**
     * Whether the file could not be reached, so that nothing is allowed now and a later request may say otherwise.
     *
     * @return whether the file is unreachable
     */
    public boolean isUnreachable() {
        return unreachable;
    }

    /**
     * The sitemaps the file lists, whoever its groups are for.
     *
     * @return the absolute {@code http} and {@code https} URLs of the {@code Sitemap} lines, each once, in the file's
     * order
     */
    public List<URI> sitemaps() {
        return sitemaps;
    }

    /**
     * The delay the file asks the crawler to leave between its requests.
     *
     * @return the delay of its {@code Crawl-delay}, if it has one
     */
    public Optional<Duration> crawlDelay() {
        return Optional.ofNullable(crawlDelay);
    }

    private static String wholeLines(InputStream body) throws IOException {
        String text = new String(body.readNBytes(MAX_BYTES + 1), StandardCharsets.ISO_8859_1);
        if (text.length() > MAX_BYTES) {
            // the line the limit cuts would say something else than it does: a shorter path
            int end = Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r'));
            text = text.substring(0, end + 1);
        }
        // the byte order mark of UTF-8, as its three octets
        return text.startsWith("ï»¿") ? text.substring(3) : text;
    }

    // path and pattern written the same way, from a char per octet; in a pattern a * stays the wildcard it is
    private static String normalize(String octets, boolean pattern) {
        StringBuilder normalized = new StringBuilder(octets.length());
        boolean query = false;
        int i = 0;
        while (i < octets.length()) {
            char c = octets.charAt(i);
            if (c == '%' && i + 2 < octets.length() && HexFormat.isHexDigit(octets.charAt(i + 1))
                    && HexFormat.isHexDigit(octets.charAt(i + 2))) {
                char octet = (char) HexFormat.fromHexDigits(octets, i + 1, i + 3);
                i += 2;
                if (isUnreserved(octet) || query && (octet == '/' || octet == ':')) {
                    normalized.append(octet);
                } else {
                    escape(normalized, octet);
                }
            } else if (c <= ' ' || c >= 0x7f || c == '%' || c == '$' || c == '*' && !pattern) {
                escape(normalized, c);
            } else {
                query |= c == '?';
                normalized.append(c);
            }
            i++;
        }
        return normalized.toString();
    }

    private static void escape(StringBuilder to, char octet) {
        to.append('%').append(HEX.toHexDigits((byte) octet));
    }

    private static boolean isUnreserved(char c) {
        return isLetter(c) || c >= '0' && c <= '9' || c == '-' || c == '.' || c == '_' || c == '~';
    }

    private static boolean isLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    /**
     * An {@code allow} or {@code disallow} line.
     *
     * @param allow    whether it allows
     * @param parts    the pattern's text between its wildcards
     * @param anchored whether the pattern ends at the end of the path
     * @param length   the length of the pattern, which says how specific it is
     */
    private record Rule(boolean allow, List<String> parts, boolean anchored, int length) {

        // null for an empty pattern, which says nothing, and for one that starts as no path does
        static Rule of(boolean allow, String value) {
            if (!value.startsWith("/") && !value.startsWith("*")) {
                return null;
            }
            boolean anchored = value.endsWith("$");
            String pattern = normalize(anchored ? value.substring(0, value.length() - 1) : value, true);
            return new Rule(allow, List.of(pattern.split("\\*", -1)), anchored,
                    pattern.length() + (anchored ? 1 : 0));
        }

        // each part is taken where it is first found, which leaves the most room for those after it: no backtracking
        boolean matches(String path) {
            String first = parts.getFirst();
            if (!path.startsWith(first)) {
                return false;
            }
            int at = first.length();
            if (parts.size() == 1) {
                return !anchored || at == path.length();
            }
            for (String part : parts.subList(1, parts.size() - 1)) {
                int found = path.indexOf(part, at);
                if (found < 0) {
                    return false;
                }
                at = found + part.length();
            }
            String last = parts.getLast();
            return anchored ? path.length() - last.length() >= at && path.endsWith(last) : path.indexOf(last, at) >= 0;
        }
    }

    // reads the lines in order: a group is the user-agent lines that follow each other and the rules after them
    private static final class Parser {
        private final String productToken;
        private final Said token = new Said();
        private final Said everyone = new Said();
        private final Set<URI> sitemaps = new LinkedHashSet<>();
        private boolean tokenIsNamed;
        private boolean forToken;
        private boolean forEveryone;
        private boolean rulesSeen;

        Parser(String productToken) {
            this.productToken = productToken;
        }

        void line(String line) {
            int comment = line.indexOf('#');
            String content = comment < 0 ? line : line.substring(0, comment);
            int colon = content.indexOf(':');
            if (colon < 0) {
                return;
            }
            String key = content.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = content.substring(colon + 1).trim();
            switch (key) {
                case "user-agent" -> userAgent(value);
                case "allow" -> rule(true, value);
                case "disallow" -> rule(false, value);
                case "crawl-delay" -> crawlDelay(value);
                case "sitemap" -> sitemap(value);
                default -> {
                    // a line of another kind says nothing here, and ends no group
                }
            }
        }

        private void userAgent(String value) {
            if (rulesSeen) {
                rulesSeen = false;
                forToken = false;
                forEveryone = false;
            }
            if (value.equals("*") || value.startsWith("* ") || value.startsWith("*\t")) {
                forEveryone = true;
                return;
            }
            int end = 0;
            while (end < value.length()
                    && (isLetter(value.charAt(end)) || value.charAt(end) == '-' || value.charAt(end) == '_')) {
                end++;
            }
            if (value.substring(0, end).equalsIgnoreCase(productToken)) {
                forToken = true;
                tokenIsNamed = true;
            }
        }

        private void rule(boolean allow, String value) {
            rulesSeen = true;
            if (!forToken && !forEveryone) {
                return;
            }
            Rule rule = Rule.of(allow, value);
            if (rule == null) {
                return;
            }
            if (forToken) {
                token.rules.add(rule);
            }
            if (forEveryone) {
                everyone.rules.add(rule);
            }
        }

        private void crawlDelay(String value) {
            if (!SECONDS.matcher(value).matches()) {
                return;
            }
            Duration delay = Duration.ofNanos(Math.round(Math.min(Double.parseDouble(value), MOST_SECONDS) * 1e9));
            if (forToken) {
                token.delay(delay);
            }
            if (forEveryone) {
                everyone.delay(delay);
            }
        }

        private void sitemap(String value) {
            URI url = WebUrls.absolute(new String(value.getBytes(StandardCharsets.ISO_8859_1),
                    StandardCharsets.UTF_8));
            if (url != null) {
                sitemaps.add(url);
            }
        }

        RobotsTxt result() {
            Said said = tokenIsNamed ? token : everyone;
            return new RobotsTxt(List.copyOf(said.rules), List.copyOf(sitemaps), said.crawlDelay, false);
        }
    }

    // what the groups of one name say
    private static final class Said {
        private final List<Rule> rules = new ArrayList<>();
        private Duration crawlDelay;

        void delay(Duration delay) {
            if (crawlDelay == null || delay.compareTo(crawlDelay) > 0) {
                crawlDelay = delay;
            }
        }
    }
}
