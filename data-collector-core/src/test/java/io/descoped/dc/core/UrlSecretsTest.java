package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A secret a request's URL reads (secret 'name', in its query or its path) is sent, but never reaches the stream nor
 * what a caller of a run sees: the manifest keeps the URL with what the secret wrote masked, as a dry run shows it, and
 * of a redirect that carries it on only the origin; a failure names the URL masked the same way. A URL that reads no
 * secret is kept as it is.
 */
@ExtendWith(TestServerExtension.class)
class UrlSecretsTest {

    static final String SECRET = "s3cr3t-api-key";
    static final String SOURCE = "https://source.test";
    static final String TOPIC = "url-secrets";

    static final String SPECIFICATION = """
            specification URLSECRETS "a secret in a URL" {
              uses api 1, jq 1
              topic "url-secrets"
              source "https://source.test"
              parameter p = secret 'k'

              get list "%s" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    EngineCase engineCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", SOURCE);
        return engineCase;
    }

    // the secret goes to the source, and the manifest of each stored item has the URL with the secret masked
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/list?api_key=${p}", "/v1/${p}/list"})
    @Timeout(60)
    void thatTheManifestMasksASecretTheUrlReads(String url) throws Exception {
        try (EngineCase engineCase = engineCase()) {
            engineCase.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted(url));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertTrue(engineCase.source().lines().getFirst().contains(SECRET), "it is sent");
            String manifest = engineCase.messages(TOPIC).getFirst().text("manifest.json");
            assertFalse(manifest.contains(SECRET), manifest);
            assertTrue(manifest.contains(SOURCE + url.replace("${p}", "****")), manifest);
        }
    }

    // a redirect that carries the secret on to its Location: the final URL is kept as its origin alone
    @Test
    @Timeout(60)
    void thatTheFinalUrlOfARedirectFromAUrlWithASecretIsItsOriginOnly() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            engineCase.source().script(request -> "/list".equals(request.path()) ? Answer.text(302, "")
                    : Answer.json("{\"items\": [{\"id\": \"1\"}]}"));
            engineCase.source().answerHeaders(request -> "/list".equals(request.path())
                    ? Map.of("Location", "/landing?api_key=" + SECRET) : Map.of());

            Ending ending = engineCase.run(SPECIFICATION.formatted("/list?api_key=${p}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/list", "/landing"),
                    engineCase.source().requests().stream().map(Received::path).toList());
            String manifest = engineCase.messages(TOPIC).getFirst().text("manifest.json");
            assertFalse(manifest.contains(SECRET), manifest);
            assertTrue(manifest.contains(SOURCE + "/****"), manifest);
        }
    }

    // a refused answer fails the run: neither its causes nor their stack trace hold the secret, in the query or the path
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/list?api_key=${p}", "/v1/${p}/list"})
    @Timeout(60)
    void thatAFailureNamesTheUrlWithTheSecretMasked(String url) throws Exception {
        try (EngineCase engineCase = engineCase()) {
            engineCase.source().script(_ -> Answer.json(404, "{}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted(url));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertFalse(ending.causes().toString().contains(SECRET), ending.causes()::toString);
            assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains(SECRET));
        }
    }

    // the task setting debug logs each response with its URL as a failure shows it: a setting written into the path
    // is masked there, though the stream keeps it, as it reads no secret
    @Test
    @Timeout(60)
    void thatTheDebugLogMasksASettingInTheUrl() throws Exception {
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = engineCase()) {
            engineCase.settings().configure("spec.tenant", "a-tenant-of-the-operator").debug();
            engineCase.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));

            Ending ending = engineCase.run(SPECIFICATION.replace("parameter p = secret 'k'",
                    "parameter p = setting 'tenant'").formatted("/v1/${p}/list"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<String> state = log.lines().stream().filter(line -> line.contains("State:")).toList();
            assertTrue(state.stream().anyMatch(line -> line.contains(SOURCE + "/v1/****/list")), state::toString);
            assertTrue(log.lines().stream().noneMatch(line -> line.contains("a-tenant-of-the-operator")),
                    log.lines()::toString);
        }
    }

    // a URL that reads no secret is kept in the manifest as it was sent, its query's values too
    @Test
    @Timeout(60)
    void thatAUrlThatReadsNoSecretIsKeptAsItIs() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            engineCase.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));

            Ending ending = engineCase.run(SPECIFICATION.formatted("/list?page=2"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            String manifest = engineCase.messages(TOPIC).getFirst().text("manifest.json");
            assertTrue(manifest.contains(SOURCE + "/list?page=2"), manifest);
        }
    }
}
