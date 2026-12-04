package io.descoped.dc.core;

import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.FormEncoding;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.builder.BodyPublisherBuilder;
import io.descoped.dc.api.node.builder.BuildContext;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;
import io.descoped.dc.api.node.builder.JwtIdentityBuilder;
import io.descoped.dc.api.node.builder.SecurityBuilder;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.jwtToken;
import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * A POST: the body publishers a builder makes (tests of today's builders, which go with them), and a run that posts a
 * form to get a token and pages with it, written as text (EngineCase) against the scripted source.
 */
@ExtendWith(TestServerExtension.class)
public class PostTest {

    @Inject
    TestServer testServer;

    @Test
    void buildBodyPublisher() {
        BodyPublisherBuilder builder = bodyPublisher();
        builder.urlEncoded("foo=bar&foobar=baz");
        BodyPublisher bodyPublisher = builder.build(null);
        assertEquals(FormEncoding.APPLICATION_X_WWW_FORM_URLENCODED, bodyPublisher.encoding());
    }

    @Test
    void buildIdentityBodyPublisher() {
        BodyPublisherBuilder bodyPublisherBuilder = bodyPublisher();
        bodyPublisherBuilder.urlEncoded(jwtToken().identityId("test").bindTo("JWT_GRANT").token("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}"));

        Security securityNode = new SecurityBuilder().identity(new JwtIdentityBuilder("test", new JwtHeaderClaims(), new JwtClaims())).build();
        BuildContext buildContext = BuildContext.of(securityNode);

        BodyPublisher bodyPublisher = bodyPublisherBuilder.build(buildContext);

        assertEquals(FormEncoding.APPLICATION_X_WWW_FORM_URLENCODED, bodyPublisher.encoding());
    }

    // a password grant posted as a form, its values read from the configuration; the token it answers is an argument
    // of the paginate, which every page requires and sends as its bearer token. The feed is empty, so one page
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
                      topic "topic"
                      var fromPosition = "1"

                      post authorize "https://source.test/api/authorize" {
                        body form "grant_type=password&user=${ENV.ns_username}&password=${ENV.ns_password}"
                        accept 200..299
                        call loop(accessToken = jq '.access_token')
                      }

                      paginate loop {
                        cursor fromPosition = nextPosition
                        until nextPosition is null
                        read-ahead 150
                        keep-pages
                        call page() require accessToken
                      }

                      get page "https://source.test/api/events?position=${fromPosition}&pageSize=0" {
                        header Accept = "application/xml"
                        header Authorization = "Bearer ${accessToken}"
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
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

