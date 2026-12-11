package io.descoped.dc.samples.connector;

import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.connector.ProbeConnector;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A connector with two logins, on the probe ({@link ProbeConnector}): the block's own, {@code auth graph}, and one
 * its words name, {@code also auth rest}, each from an issuer of its own on a host of its own, and each with an origin
 * of its own ({@code for}). A walk's ask goes with the login it names, only where that login may go: the block's to the
 * source's origin and its own, the other to its own alone, never to the source's; a {@code 401} renews that login
 * alone; a login the block does not name is refused; and no token is stored.
 * Each origin comes to the scripted source under a path of its own, so the test sees where each request went.
 */
@ExtendWith(TestServerExtension.class)
class ConnectorLoginsTest {

    private static final String TEXT = """
            specification PROBE "Probe two logins" {
              uses api 1, auth 1, probe 1
              topic "probe"
              source "https://source.test"

              auth graph oauth {
                issuer "https://login-graph.test/tenant-g"
                client id "dc-graph"
                client secret "graph-secret"
                grant client credentials
                for "https://graph.test"
              }

              auth rest oauth {
                issuer "https://login-rest.test/tenant-r"
                client id "dc-rest"
                client secret "rest-secret"
                grant client credentials
                for "https://rest.test"
              }

              auth spare oauth {
                issuer "https://login-rest.test/tenant-r"
                client id "dc-rest"
                client secret "rest-secret"
                grant client credentials
              }

              probe walk {
                auth graph
                also auth rest
                note "two logins"
              }
            }
            """;

    private static final String GRAPH_SECRET = "the graph secret";
    private static final String REST_SECRET = "the rest secret";

    @Inject
    TestServer testServer;

    @TempDir
    Path secrets;

    private final OAuthIssuer graph = new OAuthIssuer("https://login-graph.test", "/tenant-g")
            .client("dc-graph", GRAPH_SECRET).tokenPrefix("graph-token");
    private final OAuthIssuer rest = new OAuthIssuer("https://login-rest.test", "/tenant-r")
            .client("dc-rest", REST_SECRET).tokenPrefix("rest-token");

    // a case whose source serves both issuers, the source's origin, and each login's origin under a path of its own
    private ConnectorCase loginCase(Function<ScriptedSource.Received, ScriptedSource.Answer> resources) {
        ConnectorCase engineCase = ConnectorCase.of(testServer);
        engineCase.scripted(graph.origin()).scripted(rest.origin())
                .scripted("https://graph.test", "graph").scripted("https://rest.test", "rest")
                .secrets(secrets, Map.of("graph-secret", GRAPH_SECRET, "rest-secret", REST_SECRET))
                .bindIssuers("graph-secret", graph.issuer()).bindIssuers("rest-secret", rest.issuer());
        engineCase.source().script(request -> {
            for (OAuthIssuer issuer : List.of(graph, rest)) {
                if (issuer.serves(request)) {
                    return issuer.answer(request);
                }
            }
            return resources.apply(request);
        });
        engineCase.source().answerHeaders(request -> graph.serves(request) ? graph.headers(request)
                : rest.serves(request) ? rest.headers(request) : Map.of());
        return engineCase;
    }

    private static ScriptedSource.Answer ok(ScriptedSource.Received request) {
        return ScriptedSource.Answer.json("{\"path\": \"" + request.path() + "\"}");
    }

    // the Authorization of each request whose path starts with the prefix, in order
    private static List<String> authorizations(ConnectorCase engineCase, String prefix) {
        return engineCase.source().requests().stream().filter(request -> request.path().startsWith(prefix))
                .map(request -> request.header("Authorization")).toList();
    }

    // a walk that sends the asks, made when it runs, and stores each answer at a place of its own
    private static Walk asking(Supplier<List<Ask>> asks) {
        return context -> {
            List<Answer> answers = new ArrayList<>();
            for (Ask ask : asks.get()) {
                answers.add(context.send(ask));
            }
            for (int i = 0; i < answers.size(); i++) {
                StreamSlot slot = context.expect("answer-" + i);
                slot.document("answer", answers.get(i));
                slot.done();
            }
            context.commit(PartChanges.none());
        };
    }

    // the probe's login beside the block's, as the walk is given it
    private static String restLogin() {
        return ProbeConnector.logins().getFirst();
    }

    @Test
    void aWalkAsksWithEachLoginToItsOrigin() throws InterruptedException {
        try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
            ProbeConnector.walk(context -> {
                assertEquals(List.of("rest"), ProbeConnector.logins());
                asking(() -> List.of(Ask.get("https://graph.test/items"), Ask.get("/source-items"),
                        Ask.get("https://rest.test/permissions").withLogin(restLogin()))).run(context);
            });
            engineCase.run(TEXT).assertCompleted();

            assertEquals(List.of("Bearer graph-token-1"), authorizations(engineCase, "/graph/"));
            assertEquals(List.of("Bearer rest-token-1"), authorizations(engineCase, "/rest/"));
            // the source's origin takes the block's login's session
            assertEquals(List.of("Bearer graph-token-1"), authorizations(engineCase, "/source-items"));
            assertEquals(List.of("graph-token-1"), graph.tokens());
            assertEquals(List.of("rest-token-1"), rest.tokens());

            // the stored answers, their manifests among them, hold neither token
            List<Message> messages = engineCase.messages("probe");
            assertEquals(3, messages.size());
            for (Message message : messages) {
                for (byte[] content : message.contents().values()) {
                    String text = new String(content, StandardCharsets.UTF_8);
                    assertTrue(!text.contains("graph-token") && !text.contains("rest-token"), text);
                }
            }
        }
    }

    @Test
    void anAskWithOneLoginToTheOthersOriginIsRefusedBeforeItIsSent() throws InterruptedException {
        // the rest login to the graph login's origin, and the block's login to the rest login's
        for (Walk walk : List.<Walk>of(context -> context.send(Ask.get("https://graph.test/items")
                .withLogin(restLogin())), context -> context.send(Ask.get("https://rest.test/permissions")))) {
            try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
                ProbeConnector.walk(walk);
                Ending ending = engineCase.run(TEXT);
                assertEquals(RunStatus.FAILED, ending.status());
                assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("connector.origin")),
                        ending.causes().toString());
                assertEquals(List.of(), authorizations(engineCase, "/graph/"));
                assertEquals(List.of(), authorizations(engineCase, "/rest/"));
                assertEquals(List.of(), engineCase.positions("probe"));
            }
        }
        // the rest login's token never reaches the graph login's origin, nor the graph login's the rest login's
        try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
            ProbeConnector.walk(asking(() -> List.of(Ask.get("https://graph.test/a"), Ask.get("https://rest.test/b")
                    .withLogin(restLogin()), Ask.get("https://graph.test/c"))));
            engineCase.run(TEXT).assertCompleted();
            assertTrue(authorizations(engineCase, "/graph/").stream().noneMatch(header -> header.contains("rest")));
            assertTrue(authorizations(engineCase, "/rest/").stream().noneMatch(header -> header.contains("graph")));
        }
    }

    @Test
    void anAskWithTheOtherLoginToTheSourceIsRefusedBeforeItIsSent() throws InterruptedException {
        // the source's credential is the block's login: the other goes to its own origins alone, by path or by URL
        for (Ask ask : List.of(Ask.get("/source-permissions"), Ask.get("https://source.test/source-permissions"))) {
            try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
                ProbeConnector.walk(asking(() -> List.of(Ask.get("https://rest.test/permissions")
                        .withLogin(restLogin()), ask.withLogin(restLogin()))));
                Ending ending = engineCase.run(TEXT);
                assertEquals(RunStatus.FAILED, ending.status());
                assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("connector.origin")),
                        ending.causes().toString());
                // the issuers live across the cases, so the token is the last the rest issuer gave
                assertEquals(List.of("Bearer " + rest.tokens().getLast()), authorizations(engineCase, "/rest/"));
                assertEquals(List.of(), authorizations(engineCase, "/source"), "nothing is sent to the source");
                assertTrue(engineCase.source().requests().stream().noneMatch(request -> !request.path()
                        .startsWith("/rest/") && String.valueOf(request.header("Authorization")).contains("rest")),
                        "the rest login's token reaches no origin but its own");
            }
        }
    }

    @Test
    void theBlockNamesItsLoginsInTheOrderWritten() {
        String text = TEXT.replace("""
                    note "two logins"
                """, """
                    also auth spare
                    note "two logins"
                """).replace("    grant client credentials\n  }\n\n  probe walk {",
                "    grant client credentials\n    for \"https://spare.test\"\n  }\n\n  probe walk {");
        ReadResult read = SpecificationReader.read("probe.dc", text, SpecificationCheck.language());
        assertEquals(List.of(), read.diagnostics());
        Connector connector = (Connector) read.specification().functions().get("walk");
        assertEquals(List.of("graph", "rest", "spare"), connector.logins());
        assertEquals(List.of(), SpecificationCheck.of(read.specification()).diagnostics());
    }

    @Test
    void aLoginSlotNamingALoginWithoutOriginsIsRefused() {
        String text = TEXT.replace("also auth rest", "also auth spare");
        ReadResult read = SpecificationReader.read("probe.dc", text, SpecificationCheck.language());
        assertEquals(List.of(), read.diagnostics());
        List<String> codes = SpecificationCheck.of(read.specification()).diagnostics().stream()
                .filter(Diagnostic::isError).map(Diagnostic::code).toList();
        assertEquals(List.of("connector.login-origins"), codes);
    }

    @Test
    void a401RenewsTheLoginOfTheAskAlone() throws InterruptedException {
        try (ConnectorCase engineCase = loginCase(request -> request.path().equals("/rest/permissions")
                && "Bearer rest-token-1".equals(request.header("Authorization"))
                ? ScriptedSource.Answer.json(401, "{\"error\": \"expired\"}") : ok(request))) {
            ProbeConnector.walk(asking(() -> List.of(Ask.get("https://graph.test/items"),
                    Ask.get("https://rest.test/permissions").withLogin(restLogin()),
                    Ask.get("https://graph.test/more"))));
            engineCase.run(TEXT).assertCompleted();

            assertEquals(List.of("Bearer rest-token-1", "Bearer rest-token-2"), authorizations(engineCase, "/rest/"));
            assertEquals(List.of("Bearer graph-token-1", "Bearer graph-token-1"),
                    authorizations(engineCase, "/graph/"));
            assertEquals(1, graph.issued());
            assertEquals(2, rest.issued());
        }
    }

    @Test
    void aLoginTheBlockDoesNotNameIsRefused() throws InterruptedException {
        // spare is a login of the specification, and not of the block; nobody is no login at all
        for (String login : List.of("spare", "nobody")) {
            try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
                ProbeConnector.walk(context -> {
                    context.send(Ask.get("/items").withLogin(login));
                    // the first refusal stops the walk for good: every call after it is refused too
                    context.send(Ask.get("/items"));
                });
                Ending ending = engineCase.run(TEXT);
                assertEquals(RunStatus.FAILED, ending.status());
                assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("connector.login")),
                        ending.causes().toString());
                assertEquals(List.of(), engineCase.source().requests(), "nothing is sent, no login is run");
            }
        }
    }

    @Test
    void aDryRunRefusesTheConnectorAndShowsNeitherLogin() {
        try (ConnectorCase engineCase = loginCase(ConnectorLoginsTest::ok)) {
            RuntimeException refused = assertThrows(RuntimeException.class,
                    () -> engineCase.dryRun(TEXT, "walk", ScriptedSource.Answer.json("{}")));
            assertTrue(refused.getMessage().contains("connector"), refused.getMessage());
            assertTrue(!refused.getMessage().contains(GRAPH_SECRET) && !refused.getMessage().contains(REST_SECRET),
                    refused.getMessage());
            assertEquals(List.of(), engineCase.source().requests());
            assertEquals(0, graph.issued() + rest.issued());
        }
    }
}
