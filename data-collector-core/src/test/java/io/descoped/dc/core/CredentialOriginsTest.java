package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Credentials go only to the origins they are for: the source's headers, and the worker's in their place, to the
 * origin of the source's URL; a login's headers to that origin and to those the login lists with for. A request to
 * another origin carries its own headers and the User-Agent alone; one that names a login the origin is not for fails
 * before it is sent; a login's own requests carry their own lines alone. Each test is the text of a specification
 * against the scripted source, which answers for https://source.test and for the other origins a test routes to it,
 * and tells the origins apart by their paths: /elsewhere/ is https://other.test, /files/ is https://files.test.
 */
@ExtendWith(TestServerExtension.class)
class CredentialOriginsTest {

    static final String TOPIC = "origins";
    static final String SECRET = "s3cr3t-token";
    static final String OTHER = "https://other.test";
    static final String FILES = "https://files.test";
    static final String SESSION = "X-Session";

    // a feed whose next link leaves the source: the first page is the source's, the second another origin's. The
    // blanks are the lines of the source and of the feed
    static final String NEXT_LINK = """
            specification ORIGINS "credentials and their origins" {
              uses api 1, auth 1, jq 1
              topic "origins"
              parameter token = setting 'token'
              source "https://source.test" {
                %s
              }

              auth api {
                post "/token" {
                  next token = jq '.access_token'
                }
                header X-Session = "Bearer ${token}"
              }

              feed page "${link}" {
                %s
                start link = "/items"
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next link = jq '.next'
                stop when jq '.last' = true
              }
            }
            """;

    // a page of items that calls a detail on the files origin with the login, which lists the origin given in the blank
    static final String SECOND_ORIGIN = """
            specification ORIGINS "a login for a second origin" {
              uses api 1, auth 1, jq 1
              topic "origins"
              parameter files = "%s"
              source "https://source.test" {
                header x-source = "the source"
              }

              auth api {
                post "/token" {
                  next token = jq '.access_token'
                }
                header X-Session = "Bearer ${token}"
                for "${files}"
              }

              get page "/items" {
                auth api
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                }
              }

              get detail(id) "https://files.test/files/${id}" {
                auth api
                store detail
              }
            }
            """;

    @Inject
    TestServer testServer;

    static Answer answer(Received request) {
        return switch (request.path()) {
            case "/token" -> Answer.json("{\"access_token\": \"tok-1\"}");
            case "/items" -> Answer.json("""
                    {"items": [{"id": "1"}], "next": "https://other.test/elsewhere/items", "last": false}""");
            case "/elsewhere/items" -> Answer.json("{\"items\": [{\"id\": \"2\"}], \"last\": true}");
            default -> Answer.json("{\"id\": \"detail\"}");
        };
    }

    EngineCase engineCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().route(testServer, OTHER, "scripted").route(testServer, FILES, "scripted");
        engineCase.settings().configure("spec.token", SECRET);
        engineCase.source().script(CredentialOriginsTest::answer);
        return engineCase;
    }

    static Received first(EngineCase engineCase, String path) {
        return engineCase.source().requests().stream().filter(request -> request.path().equals(path)).findFirst()
                .orElseThrow(() -> new AssertionError("no request to " + path + ": " + engineCase.source().lines()));
    }

    // the next link to another origin is sent with neither the source's token nor its other header, and with the
    // User-Agent; the page of the source has both
    @Test
    @Timeout(120)
    void thatANextLinkToAnotherOriginGetsNoSourceHeader() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(NEXT_LINK.formatted("""
                    header Authorization = "Bearer ${token}"
                        header x-source = "the source\"""", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received source = first(engineCase, "/items");
            assertEquals("Bearer " + SECRET, source.header("Authorization"));
            assertEquals("the source", source.header("x-source"));
            Received other = first(engineCase, "/elsewhere/items");
            assertNull(other.header("Authorization"), other::toString);
            assertNull(other.header("x-source"), other::toString);
            assertNotNull(other.header("User-Agent"), other::toString);
            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC));
        }
    }

    // the worker's headers stand in for the source's, and go where those go: to the source's origin only
    @Test
    @Timeout(120)
    void thatTheWorkersHeadersGoToTheSourcesOriginOnly() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            engineCase.settings().header("x-worker", "the worker");
            Ending ending = engineCase.run(NEXT_LINK.formatted("", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("the worker", first(engineCase, "/items").header("x-worker"));
            assertNull(first(engineCase, "/elsewhere/items").header("x-worker"));
        }
    }

    // a feed with a login whose next link goes to an origin the login is not for fails before that request: the first
    // page is sent with the login's header, the second never, and the failure names the login and not the URL
    @Test
    @Timeout(120)
    void thatARequestWithALoginToAnotherOriginFailsBeforeItIsSent() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(NEXT_LINK.formatted("", "auth api"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.endsWith(
                    "The login api is not for the host of this request")), ending.causes()::toString);
            assertFalse(ending.causes().toString().contains("other.test"), ending.causes()::toString);
            assertEquals("Bearer tok-1", first(engineCase, "/items").header(SESSION));
            assertTrue(engineCase.source().requests().stream()
                    .noneMatch(request -> request.path().startsWith("/elsewhere/")),
                            () -> engineCase.source().lines().toString());
        }
    }

    // a login that lists a second origin sends its headers there as well; the source's own header goes to the source
    // alone, and the login's request carries its own lines alone
    @Test
    @Timeout(120)
    void thatALoginListingASecondOriginSendsItsHeadersThere() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SECOND_ORIGIN.formatted(FILES));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received page = first(engineCase, "/items");
            assertEquals("Bearer tok-1", page.header(SESSION));
            assertEquals("the source", page.header("x-source"));
            Received detail = first(engineCase, "/files/1");
            assertEquals("Bearer tok-1", detail.header(SESSION));
            assertNull(detail.header("x-source"), detail::toString);
            Received token = first(engineCase, "/token");
            assertNull(token.header("x-source"), "a login's request carries its own lines alone");
            assertNull(token.header(SESSION));
        }
    }

    // an origin a login lists that is not an origin fails the first request that needs it, with a message that names
    // the login and not the value
    @Test
    @Timeout(120)
    void thatAnOriginALoginListsMustBeAnOrigin() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SECOND_ORIGIN.formatted(FILES + "/secret-path"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains(
                    "The origin 1 the login api lists is not an origin")), ending.causes()::toString);
            assertFalse(ending.causes().toString().contains("secret-path"), ending.causes()::toString);
            assertTrue(engineCase.source().requests().stream()
                    .noneMatch(request -> request.path().startsWith("/files/")),
                            () -> engineCase.source().lines().toString());
        }
    }
}
