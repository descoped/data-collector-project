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

/*
 * A POST: a run that posts a form to get a token and pages with it, written as text (EngineCase) against the scripted
 * source. The body publishers a builder makes are BodyPublisherHandlerTest's.
 */
@ExtendWith(TestServerExtension.class)
public class PostTest {

    @Inject
    TestServer testServer;

    // a password grant posted as a form, its values read from the configuration; the token it answers is an argument
    // of the feed, which every page requires and sends as its bearer token. The feed is empty, so one page
    @Test
    @Timeout(120)
    void authorizeResource() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/api/authorize".equals(request.path())
                    ? Answer.json("{\"access_token\": \"t0k3n\"}")
                    : Answer.xml("<feed></feed>"));
            engineCase.settings().configure("spec.ns_username", "user").configure("spec.ns_password", "pass");
            Ending ending = engineCase.run("""
                    specification AUTHORIZE "Authorize" {
                      uses api 1, jq 1, xpath 1, regex 1
                      topic "topic"
                      parameter nextPosition = "1"
                      parameter username     = setting 'ns_username'
                      parameter password     = setting 'ns_password'

                      post authorize "https://source.test/api/authorize" {
                        body form "grant_type=password&user=${username}&password=${password}"
                        accept 200..299
                        call loop(accessToken = jq '.access_token')
                      }

                      feed loop(accessToken) "https://source.test/api/events?position=${fromPosition}&pageSize=0" {
                        header Accept = "application/xml"
                        header Authorization = "Bearer ${accessToken}"
                        start fromPosition = "${nextPosition}"
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                        next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of("POST /api/authorize", "GET /api/events?position=1&pageSize=0"),
                    requests.stream().map(Received::line).toList());
            assertEquals("grant_type=password&user=user&password=pass", requests.getFirst().bodyText());
            assertEquals("application/x-www-form-urlencoded", requests.getFirst().header("Content-Type"));
            assertEquals("Bearer t0k3n", requests.get(1).header("Authorization"));
            assertEquals("application/xml", requests.get(1).header("Accept"));
        }
    }
}

