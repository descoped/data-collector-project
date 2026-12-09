package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Rule 1 of the canonical URL, as tables: each text and the form it gives (or none), each reference of RFC 3986 5.4
 * against its base, and every form gives itself.
 */
class CanonicalUrlTest {

    // RFC 3986 5.4: the base of the examples
    private static final String BASE = "http://a/b/c/d;p?q";

    // a text and its canonical form; null: no URL of a crawl
    private static final String[][] FORMS = {
            // 6.2.2.1 case: the scheme and the host lower case, hex digits upper case
            {"HTTP://www.Example.COM/a%c2%b1b", "http://www.example.com/a%C2%B1b"},
            // 6.2.2.2 percent-encoding: an encoded unreserved character decoded
            {"http://example.com/%7Esmith/home.html", "http://example.com/~smith/home.html"},
            {"http://example.com/%41%2D%2e%5F%7e", "http://example.com/A-._~"},
            {"http://example.com/a%2Fb%3f", "http://example.com/a%2Fb%3F"},
            // 6.2.2.3 dot segments
            {"http://example.com/a/b/../c/./d.html", "http://example.com/a/c/d.html"},
            {"http://example.com/a/%2e%2E/b", "http://example.com/b"},
            {"http://example.com/../../a", "http://example.com/a"},
            {"http://example.com/a/..", "http://example.com/"},
            // 6.2.3 scheme-based: an empty path and the default port
            {"http://example.com", "http://example.com/"},
            {"http://example.com:/", "http://example.com/"},
            {"http://example.com:80/~smith/", "http://example.com/~smith/"},
            {"https://example.com:443/a", "https://example.com/a"},
            {"https://example.com:80/a", "https://example.com:80/a"},
            {"http://example.com:443/a", "http://example.com:443/a"},
            {"http://example.com:08080/a", "http://example.com:8080/a"},
            {"http://example.com:65536/a", null},
            {"http://example.com:8x/a", null},
            // the host: an IDN as its A-label, a trailing dot dropped, an IP address as it is
            {"https://blåbær.no/søk", "https://xn--blbr-roah.no/s%C3%B8k"},
            {"https://BLÅBÆR.no/", "https://xn--blbr-roah.no/"},
            {"https://xn--blbr-roah.no/", "https://xn--blbr-roah.no/"},
            {"https://example.no./a", "https://example.no/a"},
            {"https://ex%41mple.no/", "https://example.no/"},
            {"http://192.168.0.1:8080/", "http://192.168.0.1:8080/"},
            {"http://[2001:DB8::1]/", "http://[2001:db8::1]/"},
            {"http://[2001:db8::1]:80/a", "http://[2001:db8::1]/a"},
            {"http://[2001:db8::1/", null},
            // a host whose last label is a number is an IPv4 address, in its canonical dotted quad only
            {"http://127.0.0.1/", "http://127.0.0.1/"},
            {"http://1.2.3.4./a", "http://1.2.3.4/a"},
            {"http://0x7f.0.0.1/", null},
            {"http://127.0.0.0x1/", null},
            {"http://2130706433/", null},
            {"http://127.1/", null},
            {"http://127.000.0.1/", null},
            {"http://256.0.0.1/", null},
            {"http://1.2.3.4.5/", null},
            {"http://example.123/", null},
            {"http://example.0x1f/", null},
            {"http://example.0x/", null},
            {"http://123.example/", "http://123.example/"},
            {"http://example.0xg/", "http://example.0xg/"},
            {"http://\uff11\uff12\uff17.0.0.1/", "http://127.0.0.1/"},
            // the deviation characters of UTS 46, which IDNA2003 maps to another domain
            {"https://stra\u00dfe.de/", null},
            {"https://Stra\u1e9ee.de/", null},
            {"https://strasse.de/", "https://strasse.de/"},
            {"https://\u03c3\u03bf\u03c6\u03bf\u03c2.gr/", null},
            {"https://a\u200db.no/", null},
            {"https://a\u200cb.no/", null},
            {"https://stra%C3%9Fe.de/", null},
            // IPv6 in the form of RFC 5952
            {"http://[2001:0DB8:0000:0000:0000:0000:0000:0001]/", "http://[2001:db8::1]/"},
            {"http://[2001:db8:0:0:1:0:0:1]/", "http://[2001:db8::1:0:0:1]/"},
            {"http://[2001:db8:0:0:0:1:0:0]/", "http://[2001:db8::1:0:0]/"},
            {"http://[2001:db8:0:1:1:1:1:1]/", "http://[2001:db8:0:1:1:1:1:1]/"},
            {"http://[1:2:3:4:5:6:7::]/", "http://[1:2:3:4:5:6:7:0]/"},
            {"http://[::]/", "http://[::]/"},
            {"http://[0:0:0:0:0:0:0:1]:8080/", "http://[::1]:8080/"},
            {"http://[1::]/", "http://[1::]/"},
            {"http://[::ffff:192.0.2.1]/", "http://[::ffff:192.0.2.1]/"},
            {"http://[::FFFF:c000:0201]/", "http://[::ffff:192.0.2.1]/"},
            {"http://[::192.0.2.1]/", "http://[::c000:201]/"},
            {"http://[fe80::1%25eth0]/", null},
            {"http://[1:2:3:4:5:6:7:8:9]/", null},
            {"http://[1:2:3:4:5:6:7]/", null},
            {"http://[1::2::3]/", null},
            {"http://[12345::]/", null},
            {"http://[1.2.3.4::]/", null},
            {"http://[::1.2.3]/", null},
            {"http://[]/", null},
            {"http://ex ample.no/", null},
            {"http://a..b/", null},
            {"http://./", null},
            // what a URI cannot hold, encoded as UTF-8; a % that starts no escape
            {"http://example.com/a b\"c<d>e\\f^g`h{i|j}k", "http://example.com/a%20b%22c%3Cd%3Ee%5Cf%5Eg%60h%7Bi%7Cj%7Dk"},
            {"http://example.com/[a]?b[0]=1", "http://example.com/%5Ba%5D?b%5B0%5D=1"},
            {"http://example.com/100%/a%zz%4", "http://example.com/100%25/a%25zz%254"},
            {"http://example.com/æ?q=中", "http://example.com/%C3%A6?q=%E4%B8%AD"},
            {"http://example.com/😀", "http://example.com/%F0%9F%98%80"},
            {"http://example.com/\ud83d", "http://example.com/%EF%BF%BD"},
            // the query kept as it is: not sorted, nothing removed, an empty one kept
            {"http://example.com/?b=2&a=1&a=1&utm_source=x", "http://example.com/?b=2&a=1&a=1&utm_source=x"},
            {"http://example.com/?", "http://example.com/?"},
            {"http://example.com/a?x=/../y", "http://example.com/a?x=/../y"},
            // the fragment dropped
            {"http://example.com/a#b", "http://example.com/a"},
            {"http://example.com/a?b#c?d", "http://example.com/a?b"},
            // controls and spaces at the ends, tabs and line breaks in it
            {" \u0000 http://example.com/a\tb\nc\r\n \u001f", "http://example.com/abc"},
            // only http and https, a host and no user info
            {"ftp://example.com/a", null},
            {"mailto:a@example.com", null},
            {"javascript:alert(1)", null},
            {"http:example.com/a", null},
            {"http:///a", null},
            {"http://user:pass@example.com/", null},
            {"http://@example.com/", null},
            {"//example.com/a", null},
            {"/a", null},
            {"", null},
            {"1http://example.com/", null},
    };

    // RFC 3986 5.4.1 and 5.4.2, the fragments left out, as rule 1 drops them
    private static final String[][] REFERENCES = {
            {"g:h", null},
            {"g", "http://a/b/c/g"},
            {"./g", "http://a/b/c/g"},
            {"g/", "http://a/b/c/g/"},
            {"/g", "http://a/g"},
            {"//g", "http://g/"},
            {"?y", "http://a/b/c/d;p?y"},
            {"g?y", "http://a/b/c/g?y"},
            {"#s", "http://a/b/c/d;p?q"},
            {"g#s", "http://a/b/c/g"},
            {"g?y#s", "http://a/b/c/g?y"},
            {";x", "http://a/b/c/;x"},
            {"g;x", "http://a/b/c/g;x"},
            {"g;x?y#s", "http://a/b/c/g;x?y"},
            {"", "http://a/b/c/d;p?q"},
            {".", "http://a/b/c/"},
            {"./", "http://a/b/c/"},
            {"..", "http://a/b/"},
            {"../", "http://a/b/"},
            {"../g", "http://a/b/g"},
            {"../..", "http://a/"},
            {"../../", "http://a/"},
            {"../../g", "http://a/g"},
            {"../../../g", "http://a/g"},
            {"../../../../g", "http://a/g"},
            {"/./g", "http://a/g"},
            {"/../g", "http://a/g"},
            {"g.", "http://a/b/c/g."},
            {".g", "http://a/b/c/.g"},
            {"g..", "http://a/b/c/g.."},
            {"..g", "http://a/b/c/..g"},
            {"./../g", "http://a/b/g"},
            {"./g/.", "http://a/b/c/g/"},
            {"g/./h", "http://a/b/c/g/h"},
            {"g/../h", "http://a/b/c/h"},
            {"g;x=1/./y", "http://a/b/c/g;x=1/y"},
            {"g;x=1/../y", "http://a/b/c/y"},
            {"g?y/./x", "http://a/b/c/g?y/./x"},
            {"g?y/../x", "http://a/b/c/g?y/../x"},
            {"g#s/./x", "http://a/b/c/g"},
            {"g#s/../x", "http://a/b/c/g"},
            // strict: a scheme is the reference's own
            {"http:g", null},
            {"HTTPS://Other.example/x/../y", "https://other.example/y"},
    };

    @TestFactory
    Stream<DynamicTest> everyTextGivesItsForm() {
        return Stream.of(FORMS).map(row -> DynamicTest.dynamicTest("'" + row[0] + "'", () ->
                assertEquals(row[1], CanonicalUrl.of(row[0]))));
    }

    @TestFactory
    Stream<DynamicTest> everyReferenceOfRfc3986ResolvesAgainstItsBase() {
        return Stream.of(REFERENCES).map(row -> DynamicTest.dynamicTest("'" + row[0] + "'", () ->
                assertEquals(row[1], CanonicalUrl.resolve(BASE, row[0]))));
    }

    @TestFactory
    Stream<DynamicTest> everyFormGivesItself() {
        List<String> forms = new ArrayList<>();
        Stream.of(FORMS).map(row -> row[1]).forEach(forms::add);
        Stream.of(REFERENCES).map(row -> row[1]).forEach(forms::add);
        return forms.stream().filter(Objects::nonNull).distinct().map(form -> DynamicTest.dynamicTest(form, () ->
                assertEquals(form, CanonicalUrl.of(form))));
    }

    @Test
    void aFormIsShorterThan2048Characters() {
        String start = "https://example.org/";
        String most = start + "a".repeat(CanonicalUrl.LENGTH_LIMIT - 1 - start.length());
        assertEquals(2047, most.length());
        assertEquals(most, CanonicalUrl.of(most));
        assertNull(CanonicalUrl.of(most + "a"));
        assertNull(CanonicalUrl.of(most + "aa"), "2 049 characters");
        // a form is counted as it is, after its encoding
        assertNull(CanonicalUrl.of(start + " ".repeat(700) + "a"));
    }

    @Test
    void aHostWithAVeryLongLabelIsNone() {
        // java.net.IDN gives up on a label this long with no IllegalArgumentException
        String host = "é".repeat(1001);
        assertNull(CanonicalUrl.of("https://" + host + "/"));
        assertNull(CanonicalUrl.resolve("https://example.org/", "//" + host + "/a"));
    }

    @Test
    void aHostNameWrittenWithMoreThan8192CharactersIsNone() {
        // IDNA maps a soft hyphen to nothing, so what is written may be far longer than the name
        String most = "a" + "\u00AD".repeat(8192 - "a.org".length()) + ".org";
        assertEquals(8192, most.length());
        assertEquals("https://a.org:8443/b", CanonicalUrl.of("https://" + most + ":8443/b"), "the port is not counted");
        assertNull(CanonicalUrl.of("https://\u00AD" + most + "/"));
    }

    @Test
    void aHostOfManyCombiningMarksIsRefusedAtOnce() {
        // the JDK puts these marks in order in time with the square of their number: over a minute for this many
        String host = "a" + "\u0301\u0316".repeat(400_000);
        assertNull(assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> CanonicalUrl.resolve("https://example.org/", "//" + host + "/")));
    }

    @Test
    void aPathOfManySegmentsIsReadAtOnce() {
        // a page may hold a link this long; copying what is left of it at each segment takes a quarter of a minute
        String path = "/." + "/a".repeat(1 << 20);
        assertNull(assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> CanonicalUrl.resolve("https://example.org/", path)), "longer than a URL of a crawl may be");
        String back = "../".repeat(1 << 20);
        assertEquals("https://example.org/", assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> CanonicalUrl.resolve("https://example.org/", back)));
    }

    @Test
    void theDotSegmentsAreRemovedAsRfc3986Says() {
        // made-up paths, against the algorithm of RFC 3986 5.2.4 said as it is written, on a text it shortens
        String[] pieces = {"/", "/", ".", ".", "..", "a", "bc"};
        Random random = new Random(1);
        for (int i = 0; i < 100_000; i++) {
            StringBuilder path = new StringBuilder();
            for (int k = random.nextInt(12); k > 0; k--) {
                path.append(pieces[random.nextInt(pieces.length)]);
            }
            assertEquals(asWritten(path.toString()), CanonicalUrl.removeDotSegments(path.toString()), path::toString);
        }
    }

    private static String asWritten(String path) {
        String input = path;
        StringBuilder output = new StringBuilder();
        while (!input.isEmpty()) {
            if (input.startsWith("../") || input.startsWith("./")) {
                input = input.substring(input.indexOf('/') + 1);
            } else if (input.startsWith("/./") || input.equals("/.")) {
                input = "/" + input.substring(Math.min(3, input.length()));
            } else if (input.startsWith("/../") || input.equals("/..")) {
                input = "/" + input.substring(Math.min(4, input.length()));
                output.setLength(Math.max(0, output.lastIndexOf("/")));
            } else if (input.equals(".") || input.equals("..")) {
                input = "";
            } else {
                int next = input.indexOf('/', 1);
                int end = next < 0 ? input.length() : next;
                output.append(input, 0, end);
                input = input.substring(end);
            }
        }
        return output.toString();
    }

    @Test
    void aReferenceWithoutABaseIsNone() {
        assertNull(CanonicalUrl.resolve(null, "/a"));
        assertNull(CanonicalUrl.resolve("/b", "/a"));
        assertEquals("https://example.org/a", CanonicalUrl.resolve(null, "https://example.org/a"));
        assertEquals("https://example.org/a", CanonicalUrl.resolve("https://example.org/b/c", "../a"));
    }

    @Test
    void theOriginIsTheSchemeTheHostAndThePort() {
        assertEquals("https://example.org", CanonicalUrl.origin("https://example.org/a/b?c"));
        assertEquals("http://example.org:8080", CanonicalUrl.origin("http://example.org:8080/"));
        assertEquals("http://[2001:db8::1]", CanonicalUrl.origin("http://[2001:db8::1]/"));
        assertThrows(IllegalArgumentException.class, () -> CanonicalUrl.origin("example.org"));
    }

    @Test
    void theScopeTakesAUrlUnderAPrefixAndNoneOfItsExcepts() {
        Scope scope = new Scope(List.of(
                new Scope.Line("https://www.example.no/", List.of("https://www.example.no/logg-inn",
                        "https://www.example.no/sok")),
                new Scope.Line("https://filer.example.no/docs", List.of())));
        assertEquals(List.of("https://www.example.no", "https://filer.example.no"), scope.origins());
        for (String in : List.of("https://www.example.no/", "https://www.example.no/a", "https://www.example.no/so",
                "https://filer.example.no/docs/a.pdf", "https://filer.example.no/docs-old")) {
            assertEquals(true, scope.contains(in), in);
        }
        for (String out : List.of("https://www.example.no/sok", "https://www.example.no/sok?q=a",
                "https://www.example.no/logg-inn/x", "https://filer.example.no/", "https://filer.example.no/doc",
                "http://www.example.no/", "https://www.example.no.evil/")) {
            assertEquals(false, scope.contains(out), out);
        }
        // a prefix reaches the scope when a URL under it is in scope
        assertEquals(true, scope.overlaps("https://www.example.no/data/"));
        assertEquals(true, scope.overlaps("https://filer.example.no/"));
        assertEquals(false, scope.overlaps("https://www.example.no/sok/data/"));
        assertEquals(false, scope.overlaps("https://other.example.no/"));
        assertThrows(IllegalArgumentException.class, () -> new Scope(List.of()));
    }
}
