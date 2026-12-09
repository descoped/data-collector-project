package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The links of an HTML page as the HTML standard has them, its base, its robots directives and those of an
 * {@code X-Robots-Tag}, and the filters of a page's links that need no frontier.
 */
class HtmlLinksTest {

    private static final String ORIGIN = "https://www.site.test";

    private static byte[] utf8(String html) {
        return html.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> hrefs(HtmlLinks.Page page) {
        return page.links().stream().map(link -> link.href() + (link.nofollow() ? " nofollow" : "")).toList();
    }

    @Test
    void theTimeOfAnUnavailableAfterDateIsNoAgent() {
        assertEquals(new HtmlLinks.Directives(true, false), HtmlLinks.Directives.ofHeaders(List.of(
                "unavailable_after: Friday, 25-Jun-27 15:00:00 GMT, noindex")));
    }

    @Test
    void aMetaCharsetIsReadAsThePrescanReadsIt() {
        String link = "<a href=\"/blå\">b</a>";
        String utf16 = "<html><head><meta charset=\"utf-16\"></head><body>" + link + "</body></html>";
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(utf16.getBytes(StandardCharsets.UTF_8), null, true)));
        String other = "<html><head><meta name=\"d\" content=\"charset=windows-1252\"></head><body>" + link
                + "</body></html>";
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(other.getBytes(StandardCharsets.UTF_8), null, true)));
    }

    @Test
    void theHyperlinksAreTheAAndAreaElementsWithAnHrefInThePagesOrder() {
        HtmlLinks.Page page = HtmlLinks.read(utf8("""
                <html><head><title>t</title><link href="/style.css" rel="stylesheet"></head><body>
                <a href="/one">one</a> <a name="anchor">no href</a>
                <map><area href="/two" alt="two"><area alt="none"></map>
                <p><a href="three" rel="Author NoFollow">three</a><a href="">empty</a>
                <img src="/picture.png"><script>var a = '<a href="/never">';</script>
                <a href=" /four ">four</a></p></body></html>"""), "text/html", true);
        assertEquals(List.of("/one", "/two", "three nofollow", "", " /four "), hrefs(page),
                "a link, an image or a script is no hyperlink; an href is as the page writes it");
        assertNull(page.base());
        assertEquals(HtmlLinks.Directives.NONE, page.directives());
        assertEquals(List.of(), HtmlLinks.read(utf8("<a href=\"/one\">one</a>"), null, false).links(),
                "the links are read only when asked for");
    }

    @Test
    void theFirstBaseWithAnHrefIsThePagesBase() {
        HtmlLinks.Page page = HtmlLinks.read(utf8("""
                <html><head><base target="_blank"><base href="/docs/"><base href="/other/"></head>
                <body><a href="guide">guide</a></body></html>"""), "text/html", true);
        assertEquals("/docs/", page.base());
        assertEquals(ORIGIN + "/docs/", LinkFilter.base(ORIGIN + "/a/b", page.base()));
        assertEquals(ORIGIN + "/a/b", LinkFilter.base(ORIGIN + "/a/b", null));
        assertEquals(ORIGIN + "/a/b", LinkFilter.base(ORIGIN + "/a/b", "mailto:x@site.test"),
                "a base that is no URL of a crawl leaves the page's URL the base");
    }

    @Test
    void theCharsetIsTheBomsThenTheContentTypesThenTheMetaElementsThenUtf8() {
        String html = "<html><head><meta charset=\"windows-1252\"></head><body><a href=\"/blå\">b</a></body>"
                + "</html>";
        Charset windows = Charset.forName("windows-1252");
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(html.getBytes(windows), "text/html", true)));
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(html.replace("windows-1252", "x")
                .getBytes(StandardCharsets.UTF_8), null, true)), "a charset the JDK has not is passed by");
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(html.getBytes(windows),
                "text/html; charset=windows-1252", true)));
        byte[] bom = utf8("﻿" + html);
        assertEquals(List.of("/blå"), hrefs(HtmlLinks.read(bom, "text/html; charset=iso-8859-2", true)),
                "a byte order mark wins");
    }

    @Test
    void aContentTypeWithALongRunOfWhiteSpaceIsReadAtOnce() {
        // a header may be this long; a pattern that can split the run in two takes the better part of a minute
        String contentType = "text/html; charset=" + " ".repeat(100_000) + "!";
        HtmlLinks.Page page = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> HtmlLinks.read(utf8("<a href=\"/blå\">b</a>"), contentType, true));
        assertEquals(List.of("/blå"), hrefs(page), "it names no charset, so the page is UTF-8");
    }

    @Test
    void aCharsetIsNamedWithAQuoteOrNoneAndWithWhiteSpaceAroundIt() {
        // the charset parameter said as the plain pattern, with which made-up values are read the same
        Pattern written = Pattern.compile("charset\\s*+=\\s*+[\"']?+\\s*+([A-Za-z0-9._:-]+)",
                Pattern.CASE_INSENSITIVE);
        String[] pieces = {"charset", "CharSet", "=", "=", " ", " ", "\t", "\"", "'", ";", "x", "text/html", "utf-8",
                "iso-8859-1", "windows-1251", "bogus"};
        byte[] html = utf8("<a href=\"/å\">a</a>");
        Random random = new Random(1);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder text = new StringBuilder(random.nextBoolean() ? "charset" : "");
            for (int k = random.nextInt(10); k > 0; k--) {
                text.append(pieces[random.nextInt(pieces.length)]);
            }
            String contentType = text.toString();
            Matcher matcher = written.matcher(contentType);
            Charset charset = matcher.find() && Charset.isSupported(matcher.group(1))
                    ? Charset.forName(matcher.group(1)) : StandardCharsets.UTF_8;
            String href = new String(utf8("/å"), charset);
            assertEquals(List.of(href), hrefs(HtmlLinks.read(html, contentType, true)), contentType);
        }
    }

    @Test
    void theRobotsMetaElementsOfThePageAndOfDcSayNoindexAndNofollow() {
        HtmlLinks.Directives both = HtmlLinks.read(utf8("""
                <html><head><meta name="Robots" content="NOINDEX"><meta name="data-collector" content="nofollow">
                <meta name="googlebot" content="none"></head></html>"""), "text/html", true).directives();
        assertEquals(new HtmlLinks.Directives(true, true), both);
        assertEquals(new HtmlLinks.Directives(true, true), HtmlLinks.Directives.of("none"));
        assertEquals(new HtmlLinks.Directives(false, true), HtmlLinks.Directives.of("index, nofollow , max-snippet:2"));
        assertFalse(HtmlLinks.Directives.of("all, noarchive").any());
    }

    @Test
    void anXRobotsTagIsForEveryAgentOrForTheAgentItNames() {
        assertEquals(new HtmlLinks.Directives(true, false), HtmlLinks.Directives.ofHeaders(List.of("noindex")));
        assertEquals(new HtmlLinks.Directives(false, true), HtmlLinks.Directives.ofHeaders(List.of(
                "Data-Collector: nofollow")));
        assertEquals(HtmlLinks.Directives.NONE, HtmlLinks.Directives.ofHeaders(List.of("googlebot: noindex, nofollow",
                "unavailable_after: 25 Jun 2010 15:00:00 PST")));
        assertEquals(new HtmlLinks.Directives(true, true), HtmlLinks.Directives.ofHeaders(List.of(
                "otherbot: noindex, data-collector: none")));
        assertEquals(HtmlLinks.Directives.NONE, HtmlLinks.Directives.ofHeaders(List.of()));
    }

    @Test
    void theFiltersTellNoUrlTheScopeNofollowAndRobotsBeforeTheFrontier() throws IOException {
        Scope scope = new Scope(List.of(new Scope.Line(ORIGIN + "/", List.of(ORIGIN + "/search"))));
        RobotsRules robots = new RobotsRules(List.of(ORIGIN + "/own/"));
        robots.add(ORIGIN, RobotsTxt.answered(200, new ByteArrayInputStream(utf8(
                "User-agent: *\nDisallow: /private/\nDisallow: /own/\n"))));
        LinkFilter filter = new LinkFilter(scope, robots);
        List<HtmlLinks.Link> links = List.of(new HtmlLinks.Link("a", false), new HtmlLinks.Link("mailto:x@y", false),
                new HtmlLinks.Link("https://elsewhere.test/", false), new HtmlLinks.Link("/search?q=1", false),
                new HtmlLinks.Link("/b", true), new HtmlLinks.Link("/private/c", false),
                new HtmlLinks.Link("/own/d", false), new HtmlLinks.Link("http://169.254.169.254/latest/", false));
        List<String> filtered = filter.filter(ORIGIN + "/dir/", links, false, false).stream()
                .map(candidate -> candidate.url() + " " + candidate.fate() + (candidate.overridden() ? " overridden"
                        : "")).toList();
        assertEquals(List.of(ORIGIN + "/dir/a null", "null NOT_A_URL", "https://elsewhere.test/ OUT_OF_SCOPE",
                ORIGIN + "/search?q=1 EXCEPTED", ORIGIN + "/b NOFOLLOW", ORIGIN + "/private/c DISALLOWED",
                ORIGIN + "/own/d null overridden", "http://169.254.169.254/latest/ OUT_OF_SCOPE"), filtered);
        assertTrue(filter.filter(ORIGIN + "/", links, true, false).stream()
                .filter(candidate -> candidate.fate() == null).toList().isEmpty(), "a page's nofollow takes all");
        assertNull(filter.filter(ORIGIN + "/", List.of(new HtmlLinks.Link("/b", true)), false, true).getFirst()
                .fate(), "an override lifts a link's rel=nofollow too");
        assertTrue(robots.overrides(ORIGIN + "/own/x"));
        assertFalse(robots.overrides(ORIGIN + "/ownx"));
    }
}
