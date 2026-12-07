package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A secret a specification reads as a value (secret 'name') goes only to the origins the operator binds it to
 * (data.collector.credentials.<name>.origins): a secret bound to no origin refuses the run before anything is sent, a
 * name bound to issuers only is a login's credential and no value, and every request is checked before it is sent,
 * whether it reads the secret directly, through a name that holds it, or through a name made of it; in its URL, a
 * header or its body; and a login's own requests and the headers a login gives too. A specification with a secret does
 * not run with redirects followed by the client. Each failure names the secret and the origin, never the value.
 */
@ExtendWith(TestServerExtension.class)
class SecretOriginsTest {

    static final String SECRET = "s3cr3t-value";
    static final String SOURCE = "https://source.test";

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    // one request that reads the secret k, as the line says
    static final String SPECIFICATION = """
            specification SECRET "a secret value" {
              uses api 1, auth 1, jq 1
              topic "secret"
              source "https://source.test"
              parameter p = secret 'k'
              parameter auth = "Basic ${p}"
              %s
            }
            """;

    static Stream<Arguments> reads() {
        return Stream.of(
                Arguments.of("directly", """
                        get page "/page" {
                            header X-Key = secret 'k'
                          }"""),
                Arguments.of("through a name", """
                        get page "/page" {
                            header X-Key = "${p}"
                          }"""),
                Arguments.of("through a name made of it", """
                        get page "/page" {
                            header X-Key = "${auth}"
                          }"""),
                Arguments.of("in the URL", """
                        get page "/page?k=${p}" {
                          }"""),
                Arguments.of("in the body", """
                        post page "/page" {
                            body form "k=${p}"
                          }"""),
                Arguments.of("in a login's request", """
                        auth api {
                            post "/token" {
                              body form "password=${p}"
                              next token = jq '.t'
                            }
                            header X-Session = "Bearer ${token}"
                          }

                          get page "/page" {
                            auth api
                          }"""),
                Arguments.of("in a login's header", """
                        auth api {
                            post "/token" {
                              next token = jq '.t'
                            }
                            header X-Session = "${auth} ${token}"
                          }

                          get page "/page" {
                            auth api
                          }"""));
    }

    // a secret bound to another origin than the request's fails it before it is sent, with the secret's name and the
    // request's origin, never the value
    @ParameterizedTest(name = "{0}")
    @MethodSource("reads")
    @Timeout(60)
    void thatASecretToAnOriginItIsNotBoundToFailsBeforeItIsSent(String how, String request) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", "https://elsewhere.test");
            engineCase.source().script(_ -> Answer.json("{\"t\": \"token\"}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted(request));

            assertEquals(Status.FAILED, ending.status(), how);
            assertTrue(ending.causes().toString().contains("The secret k may not go to " + SOURCE),
                    ending.causes()::toString);
            assertFalse(ending.causes().toString().contains(SECRET), ending.causes()::toString);
            // a login whose header reads the secret sends its own request, which reads none, first
            assertEquals(how.equals("in a login's header") ? List.of("POST /token") : List.of(),
                    engineCase.source().lines(), how);
        }
    }

    // bound to the request's origin, the secret goes where the text puts it
    @ParameterizedTest(name = "{0}")
    @MethodSource("reads")
    @Timeout(60)
    void thatASecretGoesToAnOriginItIsBoundTo(String how, String request) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", "https://elsewhere.test",
                    SOURCE);
            engineCase.source().script(_ -> Answer.json("{\"t\": \"token\"}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted(request));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertFalse(engineCase.source().lines().isEmpty(), how);
        }
    }

    // a secret the operator bound to no origin refuses the run before anything is sent, naming its place and its name
    @Test
    @Timeout(60)
    void thatASecretBoundToNoOriginRefusesTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET));
            engineCase.source().script(_ -> Answer.json("{}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted("get page \"/page\" {\n  }"));

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("The secret 'k' in parameters[p] is bound to no origin"),
                    ending.causes()::toString);
            assertTrue(ending.causes().toString().contains("data.collector.credentials.k.origins"),
                    ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a name bound to issuers only is the credential of a login's client: a secret value never reads it
    @Test
    @Timeout(60)
    void thatACredentialBoundToIssuersOnlyIsNoSecretValue() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bind("k", "https://issuer.test");
            engineCase.source().script(_ -> Answer.json("{}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted("get page \"/page\" {\n  }"));

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("is bound to no origin"), ending.causes()::toString);
            assertTrue(ending.causes().toString().contains("bound to issuers"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // the client follows a redirect inside one attempt, where no origin is checked: a specification with a secret is
    // refused with redirects followed, as one with any other credential is
    @Test
    @Timeout(60)
    void thatARunWithASecretIsRefusedWhenRedirectsAreFollowed() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", SOURCE)
                    .configure("data.collector.http.followRedirects", "ALWAYS");

            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(
                    SPECIFICATION.formatted("get page \"/page\" {\n    header Authorization = \"Bearer ${p}\"\n  }")));

            assertEquals(List.of(Worker.REDIRECTS_WITH_CREDENTIALS), refused.diagnostics().stream()
                    .map(Diagnostic::code).toList());
            assertTrue(refused.diagnostics().getFirst().message().contains("secret"),
                    refused.diagnostics().getFirst().message());
            assertEquals(List.of(), engineCase.source().lines());
        }
    }
}
