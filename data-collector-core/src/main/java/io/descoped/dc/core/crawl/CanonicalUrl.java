package io.descoped.dc.core.crawl;

import java.io.ByteArrayOutputStream;
import java.net.IDN;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The canonical form of a URL of a crawl, rule {@value #RULE}: the URL dc requests, compares and keeps. Two texts that
 * name the same document as these rules see it give the same form, and the form of a form is itself:
 * <ol>
 *   <li>the C0 controls and spaces at the ends are dropped, and every tab, CR and LF in it, as the WHATWG URL
 *       standard does;</li>
 *   <li>a reference is resolved against its base by RFC 3986 5.2;</li>
 *   <li>the scheme is lower case, {@code http} or {@code https}; a URL with user info is not one of a crawl;</li>
 *   <li>the host is lower case, an IDN its A-label ({@link IDN#toASCII(String)}), a trailing dot dropped; a host
 *       with a deviation character of UTS 46 (sharp s, final sigma, a zero width joiner or non-joiner), which IDNA2003
 *       maps to another domain, has no form, nor has one whose last label is a number and that is not an IPv4
 *       address as four decimal numbers from 0 to 255 without leading zeros; a host name written with more than
 *       8 192 characters, escapes counted as written, has no form; an IPv6 address is written as RFC 5952 says;</li>
 *   <li>the default port (80, 443) is dropped, and an empty path is {@code /};</li>
 *   <li>in the path and the query, percent-encoding is normalised (hex digits upper case, an encoded unreserved
 *       character decoded, RFC 3986 6.2.2) and what a URI cannot hold is percent-encoded as UTF-8: a space,
 *       {@code "<>\^`{|}}, {@code [} and {@code ]} (which {@link java.net.URI} refuses outside a host), a
 *       {@code %} that starts no escape, and every character outside ASCII;</li>
 *   <li>dot segments are removed from the path (RFC 3986 5.2.4), after the normalising, so that an encoded dot is
 *       one;</li>
 *   <li>the fragment is dropped, and the query kept as it is: never sorted, no parameter removed;</li>
 *   <li>the form is shorter than {@value #LENGTH_LIMIT} characters, as a URL of a sitemap is
 *       ({@code WebUrls}), or the text names no URL of a crawl.</li>
 * </ol>
 */
public final class CanonicalUrl {

    /**
     * The version of these rules, which every record of a crawl names.
     */
    public static final int RULE = 1;

    /**
     * A canonical URL is shorter than this, as a URL of a sitemap is.
     */
    public static final int LENGTH_LIMIT = WebUrls.LENGTH_LIMIT;

    // RFC 3986, appendix B
    private static final Pattern REFERENCE = Pattern.compile("^(([^:/?#]+):)?(//([^/?#]*))?([^?#]*)(\\?([^#]*))?(#(.*))?$",
            Pattern.DOTALL);
    private static final Pattern SCHEME = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*");
    private static final String HTTP = "http";
    private static final String HTTPS = "https";
    private static final String HEX = "0123456789ABCDEF";
    // the characters a path keeps as they are: unreserved, sub-delims, ':' and '@', and '/' between segments
    private static final String PATH_CHARACTERS = "-._~!$&'()*+,;=:@/";
    // a query keeps '?' too
    private static final String QUERY_CHARACTERS = PATH_CHARACTERS + "?";
    // the deviation characters of UTS 46: sharp s, final sigma, zero width joiner and non-joiner
    private static final String DEVIATIONS = "\u00DF\u03C2\u200D\u200C";
    private static final int IPV6_GROUPS = 8;
    // the most characters a host name is written with: a DNS name has at most 253, and this leaves room for what IDNA
    // maps away and for escapes
    private static final int WRITTEN_HOST_LIMIT = 8192;

    private CanonicalUrl() {
    }

    /**
     * The canonical form of an absolute URL.
     *
     * @param text the text of the URL
     * @return the form, or {@code null} when the text is no absolute {@code http} or {@code https} URL of a crawl
     * @throws NullPointerException if the text is {@code null}
     */
    public static String of(String text) {
        return resolve(null, text);
    }

    /**
     * The canonical form of a reference, resolved against a base.
     *
     * @param base      the base, an absolute URL, or {@code null} when the reference must be absolute
     * @param reference the reference
     * @return the form, or {@code null} when the reference, resolved, is no URL of a crawl, or the base is none
     * @throws NullPointerException if the reference is {@code null}
     */
    public static String resolve(String base, String reference) {
        Objects.requireNonNull(reference, "reference");
        Parts target = Parts.of(cleaned(reference));
        if (target == null) {
            return null;
        }
        if (target.scheme == null) {
            Parts from = base == null ? null : Parts.of(cleaned(base));
            if (from == null || from.scheme == null || from.authority == null) {
                return null;
            }
            target = from.resolve(target);
        } else if (target.authority == null) {
            return null;
        } else {
            target = new Parts(target.scheme, target.authority, removeDotSegments(target.path), target.query);
        }
        return canonical(target);
    }

    /**
     * The origin of a canonical URL: its scheme, host and port, without a path.
     *
     * @param canonical a canonical URL
     * @return the origin, as {@code https://example.org} or {@code http://example.org:8080}
     * @throws IllegalArgumentException if the URL is not canonical
     */
    public static String origin(String canonical) {
        int authority = canonical.indexOf("://");
        int path = authority < 0 ? -1 : canonical.indexOf('/', authority + 3);
        if (path < 0) {
            throw new IllegalArgumentException("Not a canonical URL");
        }
        return canonical.substring(0, path);
    }

    // rule 1: the C0 controls and spaces at the ends, and the tabs and line breaks in it
    private static String cleaned(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && text.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && text.charAt(end - 1) <= ' ') {
            end--;
        }
        StringBuilder cleaned = new StringBuilder(end - start);
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c != '\t' && c != '\n' && c != '\r') {
                cleaned.append(c);
            }
        }
        return cleaned.toString();
    }

    private static String canonical(Parts url) {
        String scheme = url.scheme.toLowerCase(Locale.ROOT);
        if (!scheme.equals(HTTP) && !scheme.equals(HTTPS)) {
            return null;
        }
        String authority = authority(scheme, url.authority);
        if (authority == null) {
            return null;
        }
        String path = url.path.isEmpty() ? "/" : url.path;
        path = removeDotSegments(encoded(path, PATH_CHARACTERS));
        StringBuilder canonical = new StringBuilder(scheme).append("://").append(authority).append(path);
        if (url.query != null) {
            canonical.append('?').append(encoded(url.query, QUERY_CHARACTERS));
        }
        return canonical.length() >= LENGTH_LIMIT ? null : canonical.toString();
    }

    // the host and the port; null for user info, an empty or a bad host, or a bad port
    private static String authority(String scheme, String authority) {
        if (authority.indexOf('@') >= 0) {
            return null;
        }
        return authority.startsWith("[") ? bracketed(scheme, authority) : named(scheme, authority);
    }

    // an authority whose host is an IPv6 address in brackets
    private static String bracketed(String scheme, String authority) {
        int close = authority.indexOf(']');
        if (close < 0) {
            return null;
        }
        String address = ipv6(authority.substring(1, close));
        if (address == null) {
            return null;
        }
        String rest = authority.substring(close + 1);
        if (!rest.isEmpty() && !rest.startsWith(":")) {
            return null;
        }
        return withPort(scheme, "[" + address + "]", rest.isEmpty() ? "" : rest.substring(1));
    }

    // an authority whose host is a name, or an IPv4 address
    private static String named(String scheme, String authority) {
        int colon = authority.lastIndexOf(':');
        String port = colon < 0 ? "" : authority.substring(colon + 1);
        String host = name(colon < 0 ? authority : authority.substring(0, colon));
        return host == null ? null : withPort(scheme, host, port);
    }

    // the host with its port, which is left out when it is the scheme's own; null for a bad port
    private static String withPort(String scheme, String host, String port) {
        if (port.isEmpty()) {
            return host;
        }
        if (port.length() > 5 || !port.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        int number = Integer.parseInt(port);
        if (number > 65_535) {
            return null;
        }
        boolean standard = scheme.equals(HTTP) ? number == 80 : number == 443;
        return standard ? host : host + ":" + number;
    }

    // a host's name: its escapes decoded, lower case, its A-label, without a trailing dot; null when it is no name
    private static String name(String written) {
        // before IDN.toASCII, whose time grows with the square of a label's combining marks: a site writes the host
        if (written.length() > WRITTEN_HOST_LIMIT) {
            return null;
        }
        String host = written.indexOf('%') < 0 ? written : decodedHost(written);
        if (host == null) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        // IDNA2003, which java.net.IDN is, maps these to other letters, and so to another registered domain
        if (host.chars().anyMatch(c -> DEVIATIONS.indexOf(c) >= 0)) {
            return null;
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty()) {
            return null;
        }
        try {
            host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
        } catch (RuntimeException _) {
            // an IllegalArgumentException for what is no name; the JDK's Punycode throws a plain RuntimeException for
            // a label of more than 1 000 characters, and a site writes what it likes
            return null;
        }
        return wellFormed(host) ? host : null;
    }

    // a name of ASCII labels, none of them empty, or a canonical IPv4 address
    private static boolean wellFormed(String host) {
        if (host.isEmpty() || host.startsWith(".") || host.endsWith(".") || host.contains("..")) {
            return false;
        }
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '.' || c == '_')) {
                return false;
            }
        }
        // a host whose last label is a number is an IPv4 address: only its canonical dotted quad is one, as the
        // address guard takes only that form
        String last = host.substring(host.lastIndexOf('.') + 1);
        return !number(last) || dottedQuad(host);
    }

    // a label that is a number as the WHATWG URL standard reads one: decimal digits, or 0x and hex digits
    private static boolean number(String label) {
        if (label.startsWith("0x")) {
            return label.substring(2).chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'a' && c <= 'f');
        }
        return !label.isEmpty() && label.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    // four decimal labels, each from 0 to 255, without a leading zero
    private static boolean dottedQuad(String host) {
        String[] labels = host.split("\\.", -1);
        if (labels.length != 4) {
            return false;
        }
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 3 || !label.chars().allMatch(c -> c >= '0' && c <= '9')
                    || label.length() > 1 && label.charAt(0) == '0' || Integer.parseInt(label) > 255) {
                return false;
            }
        }
        return true;
    }

    // an IPv6 address in the form of RFC 5952: hex digits in lower case without leading zeros, the longest run of two
    // or more zero groups (the first of equal ones) written ::, and an IPv4-mapped address with its IPv4 address
    // dotted; null when the text is no IPv6 address, a zone among them
    private static String ipv6(String text) {
        int[] groups = groups(text.toLowerCase(Locale.ROOT));
        if (groups == null) {
            return null;
        }
        boolean mapped = groups[0] == 0 && groups[1] == 0 && groups[2] == 0 && groups[3] == 0 && groups[4] == 0
                && groups[5] == 0xFFFF;
        if (mapped) {
            return "::ffff:" + (groups[6] >> 8) + "." + (groups[6] & 0xFF) + "." + (groups[7] >> 8) + "."
                    + (groups[7] & 0xFF);
        }
        return compressed(groups);
    }

    // the groups in hex, the longest run of two or more zero groups (the first of equal ones) written ::
    private static String compressed(int[] groups) {
        int bestStart = -1;
        int bestLength = 1;
        int i = 0;
        while (i < IPV6_GROUPS) {
            int j = i;
            while (j < IPV6_GROUPS && groups[j] == 0) {
                j++;
            }
            if (j - i > bestLength) {
                bestStart = i;
                bestLength = j - i;
            }
            i = j == i ? i + 1 : j;
        }
        StringBuilder address = new StringBuilder();
        i = 0;
        while (i < IPV6_GROUPS) {
            if (i == bestStart) {
                address.append("::");
                i += bestLength;
            } else {
                if (!address.isEmpty() && address.charAt(address.length() - 1) != ':') {
                    address.append(':');
                }
                address.append(Integer.toHexString(groups[i]));
                i++;
            }
        }
        return address.toString();
    }

    // the eight groups of an IPv6 address, its last two written as an IPv4 address or not; null when it is none
    private static int[] groups(String text) {
        int gap = text.indexOf("::");
        if (gap >= 0 && text.indexOf("::", gap + 1) >= 0) {
            return null;
        }
        List<Integer> head;
        List<Integer> tail;
        if (gap < 0) {
            head = hexGroups(text, true);
            tail = List.of();
        } else {
            head = gap == 0 ? List.of() : hexGroups(text.substring(0, gap), false);
            tail = gap + 2 == text.length() ? List.of() : hexGroups(text.substring(gap + 2), true);
        }
        if (head == null || tail == null) {
            return null;
        }
        int count = head.size() + tail.size();
        if (gap < 0 ? count != IPV6_GROUPS : count > IPV6_GROUPS - 1) {
            return null;
        }
        int[] groups = new int[IPV6_GROUPS];
        for (int i = 0; i < head.size(); i++) {
            groups[i] = head.get(i);
        }
        for (int i = 0; i < tail.size(); i++) {
            groups[IPV6_GROUPS - tail.size() + i] = tail.get(i);
        }
        return groups;
    }

    // groups of hex digits between colons, the last of them, when it ends the address, may be an IPv4 address that is
    // two groups; null when one is none
    private static List<Integer> hexGroups(String text, boolean ends) {
        List<Integer> groups = new ArrayList<>();
        String[] parts = text.split(":", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (ends && i == parts.length - 1 && part.indexOf('.') >= 0) {
                if (!dottedQuad(part)) {
                    return null;
                }
                String[] bytes = part.split("\\.");
                groups.add(Integer.parseInt(bytes[0]) << 8 | Integer.parseInt(bytes[1]));
                groups.add(Integer.parseInt(bytes[2]) << 8 | Integer.parseInt(bytes[3]));
            } else if (part.isEmpty() || part.length() > 4
                    || !part.chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) {
                return null;
            } else {
                groups.add(Integer.parseInt(part, 16));
            }
        }
        return groups;
    }

    private static String decodedHost(String written) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < written.length()) {
            char c = written.charAt(i);
            if (c == '%') {
                if (!escape(written, i)) {
                    return null;
                }
                bytes.write(Integer.parseInt(written.substring(i + 1, i + 3), 16));
                i += 3;
            } else {
                byte[] encoded = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i++;
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        } catch (CharacterCodingException _) {
            return null;
        }
    }

    // a path or a query: each escape normalised, an escaped unreserved character decoded, a '%' that starts no escape
    // and every character the part cannot hold encoded as UTF-8
    private static String encoded(String text, String kept) {
        StringBuilder encoded = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '%' && escape(text, i)) {
                int value = Integer.parseInt(text.substring(i + 1, i + 3), 16);
                if (unreserved(value)) {
                    encoded.append((char) value);
                } else {
                    encoded.append('%').append(HEX.charAt(value >> 4)).append(HEX.charAt(value & 0xF));
                }
                i += 3;
            } else if (c < 0x80 && c != '%' && (Character.isLetterOrDigit(c) || kept.indexOf(c) >= 0)) {
                encoded.append(c);
                i++;
            } else {
                i += percentEncoded(text, i, encoded);
            }
        }
        return encoded.toString();
    }

    // the character at a place of a text, encoded as UTF-8 in escapes; the number of chars it takes in the text
    private static int percentEncoded(String text, int at, StringBuilder encoded) {
        int codePoint = text.codePointAt(at);
        int length = Character.charCount(codePoint);
        // a lone surrogate is no character: it is written as U+FFFD, as UTF-8 does
        String character = Character.isSurrogate(text.charAt(at)) && length == 1 ? "\uFFFD"
                : text.substring(at, at + length);
        for (byte b : character.getBytes(StandardCharsets.UTF_8)) {
            int value = b & 0xFF;
            encoded.append('%').append(HEX.charAt(value >> 4)).append(HEX.charAt(value & 0xF));
        }
        return length;
    }

    private static boolean escape(String text, int at) {
        return at + 2 < text.length() && hex(text.charAt(at + 1)) && hex(text.charAt(at + 2));
    }

    private static boolean hex(char c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    private static boolean unreserved(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '.'
                || c == '_' || c == '~';
    }

    // RFC 3986 5.2.4, reading the path in place: a site writes it, and a copy of what is left of it at each step would
    // take time with the square of its length
    static String removeDotSegments(String path) {
        if (!path.contains(".")) {
            return path;
        }
        Deque<String> output = new ArrayDeque<>();
        int length = path.length();
        int at = 0;
        while (at < length) {
            int left = length - at;
            if (path.startsWith("../", at)) {
                at += 3;
            } else if (path.startsWith("./", at) || path.startsWith("/./", at)) {
                at += 2;
            } else if (left == 2 && path.startsWith("/.", at)) {
                output.addLast("/");
                at = length;
            } else if (path.startsWith("/../", at)) {
                output.pollLast();
                at += 3;
            } else if (left == 3 && path.startsWith("/..", at)) {
                output.pollLast();
                output.addLast("/");
                at = length;
            } else if (onlyDots(path, at, left)) {
                at = length;
            } else {
                at = segment(path, at, output);
            }
        }
        return String.join("", output);
    }

    // what is left of the path is . or ..
    private static boolean onlyDots(String path, int at, int left) {
        return left == 1 && path.charAt(at) == '.' || left == 2 && path.startsWith("..", at);
    }

    // moves the first segment of what is left of the path, with the / before it, to the output; where it ends
    private static int segment(String path, int at, Deque<String> output) {
        int next = path.indexOf('/', path.charAt(at) == '/' ? at + 1 : at);
        int end = next < 0 ? path.length() : next;
        output.addLast(path.substring(at, end));
        return end;
    }

    /**
     * The components of a reference, RFC 3986 5.2: the scheme, the authority, the path and the query, the fragment
     * left out.
     */
    private record Parts(String scheme, String authority, String path, String query) {

        static Parts of(String text) {
            Matcher matcher = REFERENCE.matcher(text);
            if (!matcher.matches()) {
                return null;
            }
            String scheme = matcher.group(2);
            if (scheme != null && !SCHEME.matcher(scheme).matches()) {
                return null;
            }
            return new Parts(scheme, matcher.group(4), matcher.group(5), matcher.group(7));
        }

        // RFC 3986 5.2.2, this the base and the reference without a scheme
        Parts resolve(Parts reference) {
            if (reference.authority != null) {
                return new Parts(scheme, reference.authority, removeDotSegments(reference.path), reference.query);
            }
            if (reference.path.isEmpty()) {
                return new Parts(scheme, authority, path, reference.query != null ? reference.query : query);
            }
            String merged = reference.path.startsWith("/") ? reference.path : merge(reference.path);
            return new Parts(scheme, authority, removeDotSegments(merged), reference.query);
        }

        // RFC 3986 5.2.3
        private String merge(String relative) {
            if (path.isEmpty()) {
                return "/" + relative;
            }
            return path.substring(0, path.lastIndexOf('/') + 1) + relative;
        }
    }
}
