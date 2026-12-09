package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RobotsTxtTest {

    // RFC 9309, 5.1
    private static final String SIMPLE_EXAMPLE = """
            User-Agent: *
            Disallow: *.gif$
            Disallow: /example/
            Allow: /publications/

            User-Agent: foobot
            Disallow:/
            Allow:/example/page.html
            Allow:/example/allowed.gif

            User-Agent: barbot
            User-Agent: bazbot
            Disallow: /example/page.html

            User-Agent: quxbot

            EOF
            """;

    private static RobotsTxt read(String file, String productToken) {
        try {
            return RobotsTxt.parse(new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8)), productToken);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static RobotsTxt read(String file) {
        return read(file, RobotsTxt.PRODUCT_TOKEN);
    }

    @ParameterizedTest
    @CsvSource({
            "otherbot, /image.gif, false",
            "otherbot, /image.gif?size=1, true",
            "otherbot, /example/page.html, false",
            "otherbot, /publications/a.gif, true",
            "otherbot, /elsewhere, true",
            "foobot, /, false",
            "foobot, /publications/a.html, false",
            "foobot, /example/page.html, true",
            "foobot, /example/allowed.gif, true",
            "FooBot, /example/page.html, true",
            "FooBot, /other, false",
            "barbot, /example/page.html, false",
            "barbot, /image.gif, true",
            "bazbot, /example/page.html, false",
            "bazbot, /example/, true",
            "quxbot, /example/page.html, true",
            "quxbot, /image.gif, true",
    })
    void thatTheSimpleExampleOfTheStandardHolds(String crawler, String path, boolean allowed) {
        assertEquals(allowed, read(SIMPLE_EXAMPLE, crawler).allows(path));
    }

    @Test
    void thatTheLongestMatchDecides() {
        // RFC 9309, 5.2
        RobotsTxt robots = read("""
                User-Agent: foobot
                Allow: /example/page/
                Disallow: /example/page/disallowed.gif
                """, "foobot");

        assertTrue(robots.allows("/example/page/a.gif"));
        assertFalse(robots.allows("/example/page/disallowed.gif"));
    }

    @Test
    void thatAllowWinsOverADisallowAsLong() {
        assertTrue(read("User-agent: *\nDisallow: /a/b\nAllow: /a/b\n").allows("/a/b"));
        assertTrue(read("User-agent: *\nAllow: /a/b\nDisallow: /a/b\n").allows("/a/b"));
    }

    @Test
    void thatTheGroupsOfTheCrawlerAreCombinedAndTakeThePlaceOfEveryones() {
        // RFC 9309, 2.2.1
        RobotsTxt robots = read("""
                user-agent: *
                disallow: /everyone

                user-agent: data-collector
                disallow: /foo
                disallow: /bar

                user-agent: otherbot
                disallow: /other

                user-agent: Data-Collector/4.0
                disallow: /baz
                """);

        assertFalse(robots.allows("/foo"));
        assertFalse(robots.allows("/bar"));
        assertFalse(robots.allows("/baz"));
        assertTrue(robots.allows("/other"));
        assertTrue(robots.allows("/everyone"));
    }

    @Test
    void thatTheStarGroupAppliesWhenNoGroupNamesTheCrawler() {
        // RFC 9309, 2.2.1, figures 2 and 3
        RobotsTxt merged = read("""
                user-agent: ExampleBot
                disallow: /foo
                disallow: /bar

                user-agent: ExampleBot
                disallow: /baz
                """, "ExampleBot");
        RobotsTxt everyones = read("""
                user-agent: *
                disallow: /foo
                disallow: /bar

                user-agent: BazBot
                disallow: /baz
                """, "ExampleBot");

        for (String path : List.of("/foo", "/bar", "/baz")) {
            assertFalse(merged.allows(path), path);
        }
        assertFalse(everyones.allows("/foo"));
        assertFalse(everyones.allows("/bar"));
        assertTrue(everyones.allows("/baz"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"data", "data-collector-news", "datacollector", "mydata-collector", ""})
    void thatAnotherNameIsNotTheCrawlers(String name) {
        RobotsTxt robots = read("User-agent: " + name + "\nDisallow: /theirs\n\nUser-agent: *\nDisallow: /all\n");

        assertTrue(robots.allows("/theirs"));
        assertFalse(robots.allows("/all"));
    }

    @Test
    void thatNoRuleAppliesWithoutAGroupForTheCrawler() {
        assertTrue(read("User-agent: otherbot\nDisallow: /\n").allows("/a"));
        assertTrue(read("Disallow: /\n").allows("/a"));
        assertTrue(read("").allows("/a"));
    }

    @Test
    void thatEmptyLinesAndOtherRecordsEndNoGroup() {
        RobotsTxt robots = read("""
                User-agent: data-collector

                Sitemap: https://example.com/sitemap.xml
                Host: example.com

                User-agent: otherbot
                Disallow: /both
                """);

        assertFalse(robots.allows("/both"));
    }

    @Test
    void thatAnEmptyRuleAllowsAllAndEndsItsGroup() {
        RobotsTxt robots = read("""
                User-agent: data-collector
                Disallow:
                User-agent: *
                Disallow: /
                """);

        assertTrue(robots.allows("/a"));
    }

    @ParameterizedTest
    @CsvSource({
            // RFC 9309, 2.2.2: the path of the URL, and the path a rule names
            "/foo/bar?baz=quz, /foo/bar?baz=quz",
            "/foo/bar?baz=https://foo.bar, /foo/bar?baz=https%3A%2F%2Ffoo.bar",
            "/foo/bar?baz=https%3A%2F%2Ffoo.bar, /foo/bar?baz=https://foo.bar",
            "/foo/bar/ツ, /foo/bar/%E3%83%84",
            "/foo/bar/%E3%83%84, /foo/bar/ツ",
            "/foo/bar/%e3%83%84, /foo/bar/%E3%83%84",
            "/foo/bar/%62%61%7A, /foo/bar/baz",
            "/foo/bar/baz, /foo/bar/%62%61%7A",
            "/a%3cb, /a%3Cb",
            // 2.2.3: a * and a $ of a path, named by their encoded forms
            "/path/file-with-a-*.html, /path/file-with-a-%2A.html",
            "/path/foo-$, /path/foo-%24",
            "/path/a$b, /path/a$b",
            "/100%, /100%",
    })
    void thatPathsAndPatternsAreComparedInOneForm(String path, String pattern) {
        assertFalse(read("User-agent: *\nDisallow: " + pattern + "\n").allows(path));
    }

    @Test
    void thatAReservedCharacterAndItsEncodedFormDifferInAPath() {
        assertTrue(read("User-agent: *\nDisallow: /a/b\n").allows("/a%2Fb"));
        assertTrue(read("User-agent: *\nDisallow: /a%2Fb\n").allows("/a/b"));
    }

    @ParameterizedTest
    @CsvSource({
            "/this/*/exactly, /this/is/exactly/more, false",
            "/this/*/exactly, /this/exactly, true",
            "/this/path/exactly$, /this/path/exactly, false",
            "/this/path/exactly$, /this/path/exactly/more, true",
            "/a*b*c$, /a-b-c-b-c, false",
            "/a*b*c$, /a-b-c-b, true",
            "/ab*b$, /ab, true",
            "/a**, /abc, false",
            "/*.php$, /x/y.php, false",
            "/*.php$, /x/y.php?z, true",
            "/fish, /Fish, true",
            "fish, /fish, true",
    })
    void thatWildcardsAndTheEndAreRead(String pattern, String path, boolean allowed) {
        assertEquals(allowed, read("User-agent: *\nDisallow: " + pattern + "\n").allows(path));
    }

    @Test
    void thatManyWildcardsDoNotBacktrack() {
        RobotsTxt robots = read("User-agent: *\nDisallow: /" + "*a".repeat(1000) + "*b$\n");

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertTrue(robots.allows("/" + "a".repeat(100_000))));
    }

    @Test
    void thatAPathWithoutASlashAndAFragmentAreRead() {
        RobotsTxt robots = read("User-agent: *\nDisallow: /?q\nDisallow: /a$\n");

        assertFalse(robots.allows("?q"));
        assertFalse(robots.allows("/a#top"));
        assertTrue(robots.allows(""));
    }

    @Test
    void thatRobotsTxtItselfIsAllowed() {
        assertTrue(read("User-agent: *\nDisallow: /\n").allows("/robots.txt"));
        assertTrue(RobotsTxt.unreachable().allows("/robots.txt"));
    }

    @Test
    void thatSitemapsAreReadWhereverTheyAre() {
        RobotsTxt robots = read("""
                Sitemap: https://example.com/first.xml
                User-agent: otherbot
                Disallow: /
                sitemap:https://example.com/second.xml.gz # a comment
                User-agent: data-collector
                Disallow: /a
                SITEMAP: https://blåbær.example/æ.xml
                Sitemap: https://example.com/first.xml
                Sitemap: /relative.xml
                Sitemap: ftp://example.com/sitemap.xml
                Sitemap: not a url
                """);

        assertEquals(List.of(URI.create("https://example.com/first.xml"),
                URI.create("https://example.com/second.xml.gz"),
                URI.create("https://blåbær.example/æ.xml")), robots.sitemaps());
    }

    @Test
    void thatTheCrawlDelayOfTheCrawlersGroupIsRead() {
        assertEquals(Optional.of(Duration.ofSeconds(5)),
                read("User-agent: *\nCrawl-delay: 5\nDisallow: /a\n").crawlDelay());
        assertEquals(Optional.of(Duration.ofMillis(1500)),
                read("""
                        User-agent: *
                        Crawl-delay: 9

                        User-agent: data-collector
                        Crawl-delay: 1.5
                        Disallow:
                        User-agent: data-collector
                        Crawl-delay: 1
                        """).crawlDelay());
        assertEquals(Optional.empty(),
                read("User-agent: *\nCrawl-delay: 9\n\nUser-agent: data-collector\nDisallow: /a\n").crawlDelay());
        assertEquals(Optional.empty(), read("Crawl-delay: 9\nUser-agent: *\nDisallow: /a\n").crawlDelay());
    }

    @Test
    void thatADelayCountsForTheCrawlersNamedAboveItOnly() {
        String file = """
                User-agent: slowbot
                Crawl-delay: 60
                User-agent: *
                Disallow: /a
                """;

        // one group by the standard, as no rule stands between its names
        assertFalse(read(file, "slowbot").allows("/a"));
        assertEquals(Optional.of(Duration.ofSeconds(60)), read(file, "slowbot").crawlDelay());
        assertEquals(Optional.empty(), read(file).crawlDelay());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "soon", "-1", "1e3", "5 seconds", "NaN"})
    void thatADelayThatIsNoNumberIsSkipped(String value) {
        assertEquals(Optional.empty(), read("User-agent: *\nCrawl-delay: " + value + "\n").crawlDelay());
    }

    @Test
    void thatAHugeDelayIsBounded() {
        assertEquals(Optional.of(Duration.ofSeconds(1_000_000_000)),
                read("User-agent: *\nCrawl-delay: " + "9".repeat(400) + "\n").crawlDelay());
    }

    @Test
    void thatUnreadableLinesAreSkippedAndEveryLineEndIsRead() {
        RobotsTxt robots = read("﻿User-agent: *\r<html>\r\n  Disallow : /a # not /b\n\0\0\0\n: x\n\tDisallow:\t/c");

        assertFalse(robots.allows("/a"));
        assertTrue(robots.allows("/b"));
        assertFalse(robots.allows("/c"));
    }

    @Test
    void thatOnlyTheFirstBytesAreReadAndNoLineTheLimitCuts() {
        String start = "User-agent: *\nDisallow: /first\n";
        String cut = "Disallow: /the-line-the-limit-cuts\n";
        // the limit falls after the "/the" of the last line
        String filler = "#".repeat(RobotsTxt.MAX_BYTES - start.length() - 1 - "Disallow: /the".length()) + "\n";
        RobotsTxt robots = read(start + filler + cut + "Disallow: /beyond\n");

        assertFalse(robots.allows("/first"));
        assertTrue(robots.allows("/the"));
        assertTrue(robots.allows("/the-line-the-limit-cuts"));
        assertTrue(robots.allows("/beyond"));
    }

    @Test
    void thatALineThatEndsAtTheLimitIsRead() {
        String start = "User-agent: *\n";
        String last = "Disallow: /last";
        String filler = "#".repeat(RobotsTxt.MAX_BYTES - start.length() - 1 - last.length()) + "\n";

        assertFalse(read(start + filler + last + "\n/more").allows("/last"));
        assertFalse(read(start + filler + last).allows("/last"));
    }

    @ParameterizedTest
    @CsvSource({
            "200, false, false",
            "299, false, false",
            "301, false, true",
            "304, false, true",
            "401, true, false",
            "403, true, false",
            "404, true, false",
            "410, true, false",
            "428, true, false",
            "429, false, true",
            "500, false, true",
            "503, false, true",
            "0, false, true",
    })
    void thatTheStatusSaysWhatTheAnswerMeans(int status, boolean allowed, boolean unreachable) throws IOException {
        InputStream body = new ByteArrayInputStream("User-agent: *\nDisallow: /\n".getBytes(StandardCharsets.UTF_8));

        RobotsTxt robots = RobotsTxt.answered(status, body);

        assertEquals(allowed, robots.allows("/a"));
        assertEquals(unreachable, robots.isUnreachable());
    }
}
