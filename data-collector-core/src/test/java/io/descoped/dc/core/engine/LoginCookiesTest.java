package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;

import java.net.HttpCookie;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The cookies of a login by requests, given the Set-Cookie headers and URLs as the engine gives them: a cookie goes
 * where both its own rules and the login's origins allow. The login's origins here are https://api.test,
 * http://plain.test and https://www.shop.test; https://other.test is none of them.
 */
class LoginCookiesTest {

    static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    static final Set<String> ORIGINS = Set.of("https://api.test", "http://plain.test", "https://www.shop.test");

    static LoginCookies cookies() {
        return new LoginCookies(url -> ORIGINS.stream().anyMatch(origin -> url.startsWith(origin + "/")));
    }

    // a cookie is taken only from an answer from one of the login's origins
    @Test
    void aCookieIsTakenOnlyFromTheLoginsOrigins() {
        LoginCookies cookies = cookies();
        cookies.take("https://other.test/login", List.of("session=elsewhere"), NOW);
        assertTrue(cookies.isEmpty());
        cookies.take("https://api.test/login", List.of("session=abc"), NOW);
        assertEquals("session=abc", cookies.header("https://api.test/page", NOW));
        assertNull(cookies.header("https://other.test/page", NOW), "never to another origin");
    }

    // a cookie without Domain goes back to its host alone; a cookie whose Domain the host is not in is dropped; a
    // Domain the host is in also reaches the login's other origins in that domain, and no other
    @Test
    void aCookieGoesToItsDomainWithinTheLoginsOrigins() {
        LoginCookies cookies = cookies();
        cookies.take("https://www.shop.test/login", List.of("host=1"), NOW);
        cookies.take("https://www.shop.test/login", List.of("wide=2; Domain=shop.test"), NOW);
        cookies.take("https://www.shop.test/login", List.of("foreign=3; Domain=api.test"), NOW);
        assertEquals("host=1; wide=2", sorted(cookies.header("https://www.shop.test/x", NOW)));
        assertNull(cookies.header("https://api.test/x", NOW), "the foreign domain was dropped");
    }

    // a cookie goes only where its path matches; the longest path first
    @Test
    void aCookieGoesOnlyToItsPath() {
        LoginCookies cookies = cookies();
        cookies.take("https://api.test/login", List.of("root=1; Path=/"), NOW);
        cookies.take("https://api.test/login", List.of("deep=2; Path=/api"), NOW);
        assertEquals("deep=2; root=1", cookies.header("https://api.test/api/items?x=1", NOW));
        assertEquals("deep=2; root=1", cookies.header("https://api.test/api", NOW));
        assertEquals("root=1", cookies.header("https://api.test/apix", NOW));
        assertEquals("root=1", cookies.header("https://api.test/other", NOW));
        // without Path, the directory of the request's path
        cookies.take("https://api.test/auth/login", List.of("dir=3"), NOW);
        assertTrue(cookies.header("https://api.test/auth/next", NOW).contains("dir=3"));
        assertFalse(cookies.header("https://api.test/other", NOW).contains("dir=3"));
    }

    // a Secure cookie never goes over http, also not to an origin of the login
    @Test
    void aSecureCookieNeverGoesOverHttp() {
        LoginCookies cookies = cookies();
        cookies.take("http://plain.test/login", List.of("secure=1; Secure", "open=2"), NOW);
        assertEquals("open=2", cookies.header("http://plain.test/page", NOW));
    }

    // Max-Age ends a cookie, Max-Age=0 removes it, a cookie of the same name, domain and path replaces the one
    // before; the earliest end is the end of the login's session
    @Test
    void aCookieEndsAndTheEarliestEndEndsTheSession() {
        LoginCookies cookies = cookies();
        cookies.take("https://api.test/login", List.of("short=1; Max-Age=30", "long=2; Max-Age=600", "run=3"), NOW);
        assertEquals(NOW.plusSeconds(30), cookies.earliestEnd());
        assertEquals("long=2; run=3", sorted(cookies.header("https://api.test/page", NOW.plusSeconds(31))));
        cookies.take("https://api.test/login", List.of("long=4; Max-Age=60"), NOW);
        assertEquals("long=4; run=3; short=1", sorted(cookies.header("https://api.test/page", NOW)));
        cookies.take("https://api.test/login", List.of("short=1; Max-Age=0"), NOW);
        assertEquals(NOW.plus(Duration.ofSeconds(60)), cookies.earliestEnd());
        LoginCookies copy = cookies.copy();
        cookies.take("https://api.test/login", List.of("run=5"), NOW);
        assertEquals("long=4; run=3", sorted(copy.header("https://api.test/page", NOW)), "a copy keeps its own");
    }

    // what is not a cookie is dropped, and the text of the cookies shows how many, never a name or a value
    @Test
    void whatIsNotACookieIsDroppedAndNothingIsShown() {
        LoginCookies cookies = cookies();
        cookies.take("https://api.test/login", List.of("=novalue", "secret-name=secret-value"), NOW);
        assertEquals("LoginCookies[1]", cookies.toString());
    }

    // the cookies a journey's browser holds, as a session gives them: a domain with a leading dot is the domain's, one
    // without its host's alone; one of no origin of the login is dropped, and they go where the same rules allow
    @Test
    void theCookiesABrowserHoldsGoWhereTheirRulesAndTheLoginsOriginsAllow() {
        LoginCookies cookies = cookies();
        HttpCookie host = new HttpCookie("host", "1");
        host.setDomain("www.shop.test");
        host.setPath("/");
        host.setSecure(true);
        HttpCookie wide = new HttpCookie("wide", "2");
        wide.setDomain(".shop.test");
        wide.setPath("/");
        HttpCookie ending = new HttpCookie("ending", "3");
        ending.setDomain("api.test");
        ending.setMaxAge(60);
        HttpCookie foreign = new HttpCookie("foreign", "4");
        foreign.setDomain("other.test");
        cookies.held(List.of(host, wide, ending, foreign), List.of(URI.create("https://www.shop.test"),
                URI.create("https://api.test")), NOW);
        assertEquals("host=1; wide=2", sorted(cookies.header("https://www.shop.test/x", NOW)));
        assertNull(cookies.header("https://shop.test/x", NOW), "the domain's cookie, at no origin of the login");
        assertEquals("ending=3", cookies.header("https://api.test/x", NOW), "no path is the root");
        assertNull(cookies.header("https://other.test/x", NOW));
        assertEquals(NOW.plus(Duration.ofSeconds(60)), cookies.earliestEnd());
        assertEquals("LoginCookies[3]", cookies.toString());
    }

    static String sorted(String header) {
        return String.join("; ", List.of(header.split("; ")).stream().sorted().toList());
    }
}
