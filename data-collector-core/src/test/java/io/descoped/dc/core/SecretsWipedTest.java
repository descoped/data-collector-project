package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.testkit.heap.HeapCanary;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.Writer;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The arrays of dc's own that hold a secret are wiped once they are used: the bytes of a request body that reads a
 * secret '...' or that an oauth login or a login by requests sends, and the bytes of a login's answer, which hold its
 * token. The test holds the very requests and responses of the run (its HTTP client is wrapped), and reads their arrays
 * again after the run: the publisher of a body gives dc's array itself, so it shows what the array holds now. What the
 * JDK and the libraries copy is not dc's to wipe, and is not tested here (docs/developer/architecture.md, Secrets in
 * memory).
 *
 * The refresh token in the worker's secrets provider (the vault's copy) is on no part of the heap of the JVM that ran
 * its login: read into guarded memory, written back from it to prove the provider can write, and sent in the token
 * request from an array that is wiped and that java.net.http does not copy (a heap canary, in a JVM of its own, whose
 * issuer is this JVM's, over plain HTTP).
 */
@ExtendWith(TestServerExtension.class)
class SecretsWipedTest {

    static final String CLIENT_ID = "client-1";
    static final String CLIENT_SECRET = "s3cr3t-client-pw";
    static final String FIRST_REFRESH = "refresh-first-0";

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    final OAuthIssuer oauth = new OAuthIssuer();

    @Test
    @Timeout(120)
    void thatTheTokenRequestAndItsAnswerAreWiped() throws InterruptedException {
        oauth.client(OAuthIssuer.Client.withSecret(CLIENT_ID, CLIENT_SECRET)).refreshToken(CLIENT_ID, FIRST_REFRESH);
        Recording recording = new Recording();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(_ -> Answer.json("{}"));
            engineCase.serve(oauth);
            engineCase.settings().httpClient(recording::wrap)
                    .bind("client-pw", oauth.issuer()).bind("refresh", oauth.issuer())
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET, "refresh", FIRST_REFRESH));

            Ending ending = engineCase.run("""
                    specification WIPED "a token request" {
                      uses api 1, auth 1
                      topic "wiped"
                      source "https://source.test"

                      auth provider oauth {
                        issuer "https://issuer.test"
                        client id "client-1"
                        client secret "client-pw"
                        grant refresh token "refresh"
                      }

                      get page "https://source.test/page" {
                        auth provider
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), oauth.refusals());
            // the issuer got the form as it is
            assertEquals(FIRST_REFRESH, oauth.requests().stream()
                    .filter(request -> request.line().equals("POST /token")).findFirst().orElseThrow()
                    .form("refresh_token"));
            Exchange token = recording.exchange("/token");
            assertWiped(published(token.request()));
            assertWiped(token.response().body());
            // an answer that holds no secret is as it came, so the zeros above are dc's
            byte[] metadata = recording.exchange("/.well-known/oauth-authorization-server").response().body();
            assertEquals('{', metadata[0]);
        }
    }

    @Test
    @Timeout(120)
    void thatABodyThatReadsASecretAndALoginsRequestAndAnswerAreWiped() throws InterruptedException {
        Recording recording = new Recording();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(request.path().equals("/login")
                    ? "{\"access_token\": \"token-1\"}" : "{}"));
            engineCase.settings().httpClient(recording::wrap).bindOrigins("password", "https://source.test")
                    .bindOrigins("key", "https://source.test")
                    .secrets(directory, Map.of("password", "pa55word", "key", "the-key-value"));

            Ending ending = engineCase.run("""
                    specification WIPED "bodies that read secrets" {
                      uses api 1, auth 1, jq 1
                      topic "wiped"
                      source "https://source.test"
                      parameter password = secret 'password'

                      auth api {
                        post "https://source.test/login" {
                          body form "password=${password}"
                          next token = jq '.access_token'
                        }
                        header Authorization = "Bearer ${token}"
                      }

                      post page "https://source.test/page" {
                        auth api
                        body form "key=${password}&other=1"
                        call detail()
                      }

                      get detail "https://source.test/detail" {
                        auth api
                        header X-Key = secret 'key'
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            // the source got both bodies, the login's token and the secret header as they are
            assertEquals(List.of("password=pa55word", "key=pa55word&other=1", ""), engineCase.source().requests()
                    .stream().map(ScriptedSource.Received::bodyText).toList());
            assertEquals("Bearer token-1", engineCase.source().requests().getLast().header("Authorization"));
            assertEquals("the-key-value", engineCase.source().requests().getLast().header("X-Key"));
            Exchange login = recording.exchange("/login");
            assertWiped(published(login.request()));
            assertWiped(login.response().body());
            Exchange page = recording.exchange("/page");
            assertWiped(published(page.request()));
            // a function's answer is the run's data, which dc does not wipe
            assertEquals("{}", new String(page.response().body(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    @Test
    @Timeout(240)
    void thatTheRefreshTokenOfTheVaultIsOnNoPartOfTheHeap() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("canary"));
        HeapCanary canary = HeapCanary.create(folder, "refresh.canary");
        oauth.client(OAuthIssuer.Client.withSecret(CLIENT_ID, CLIENT_SECRET)).refreshToken(CLIENT_ID, canary.value());
        Simulator.scripted().reset();
        Simulator.scripted().script(_ -> Answer.json("{}"));
        Path secrets = Files.writeString(folder.resolve("dc.secrets"), "client-pw=" + CLIENT_SECRET + "\nrefresh="
                + canary.value() + "\n", StandardCharsets.UTF_8);
        try (SourceHost issuerHost = SourceHost.start().serve("oauth", oauth)) {
            runVault(folder, canary, secrets, issuerHost.url("oauth"));
        }

        // the issuer got the vault's refresh token, and the vault holds the one it rotated
        assertEquals(List.of(), oauth.refusals());
        assertEquals(canary.value(), oauth.requests().stream()
                .filter(request -> request.line().equals("POST /token")).findFirst().orElseThrow()
                .form("refresh_token"));
        String held = Files.readString(secrets, StandardCharsets.UTF_8);
        assertFalse(held.contains(canary.value()), "the rotated refresh token is written");
        assertTrue(held.contains("refresh=refresh-"), "the rotated refresh token is written");
        assertEquals(1, Simulator.scripted().requests().size());
    }

    // the run of the vault's text in a child JVM, whose issuer is served at the URL given
    private void runVault(Path folder, HeapCanary canary, Path secrets, String issuerUrl) throws Exception {
        Properties configuration = new Properties();
        configuration.setProperty("data.collector.http.hostMapping", Simulator.hostMapping(testServer,
                "https://source.test", ScriptedSource.NAME) + ";" + oauth.origin() + "=" + issuerUrl);
        configuration.setProperty("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.setProperty("data.collector.secrets.provider", "safe-configuration");
        configuration.setProperty("data.collector.secrets.property-resource-path", secrets.toString());
        configuration.setProperty("data.collector.credentials.client-pw.issuers", oauth.issuer());
        configuration.setProperty("data.collector.credentials.refresh.issuers", oauth.issuer());
        Path file = folder.resolve("worker.properties");
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            configuration.store(out, null);
        }
        Path text = Files.writeString(folder.resolve("vault.dc"), """
                specification VAULT "the refresh token of the vault" {
                  uses api 1, auth 1
                  topic "vault"
                  source "https://source.test"

                  auth provider oauth {
                    issuer "https://issuer.test"
                    client id "client-1"
                    client secret "client-pw"
                    grant refresh token "refresh"
                  }

                  get page "https://source.test/page" {
                    auth provider
                  }
                }
                """, StandardCharsets.UTF_8);

        canary.run(VaultTokenSubject.class, file.toString(), text.toString()).assertClean();
    }

    static void assertWiped(byte[] bytes) {
        assertTrue(bytes.length > 0, "nothing was there to wipe");
        assertEquals(-1, indexOfNonZero(bytes), "not wiped");
    }

    private static int indexOfNonZero(byte[] bytes) {
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] != 0) {
                return i;
            }
        }
        return -1;
    }

    // what the publisher of a request's body gives now
    static byte[] published(Request request) {
        HttpRequest.BodyPublisher publisher = ((HttpRequest) request.getDelegate()).bodyPublisher().orElseThrow();
        CompletableFuture<byte[]> done = new CompletableFuture<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                byte[] part = new byte[buffer.remaining()];
                buffer.get(part);
                out.writeBytes(part);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(out.toByteArray());
            }
        });
        try {
            return done.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    record Exchange(Request request, Response response) {
    }

    // every request the run sent through its client, with its response
    static final class Recording {
        private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();

        Exchange exchange(String path) {
            return exchanges.stream().filter(exchange -> exchange.request().url().endsWith(path)).findFirst()
                    .orElseThrow(() -> new AssertionError("no request to " + path));
        }

        private Response remember(Request request, Response response) {
            exchanges.add(new Exchange(request, response));
            return response;
        }

        Client wrap(Client client) {
            return new Client() {
                @Override
                public Version version() {
                    return client.version();
                }

                @Override
                public Response send(Request request) {
                    return remember(request, client.send(request));
                }

                @Override
                public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
                    return remember(request, client.send(request, bodyHandler));
                }

                @Override
                public CompletableFuture<Response> sendAsync(Request request) {
                    return client.sendAsync(request).thenApply(response -> remember(request, response));
                }

                @Override
                public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
                    return client.sendAsync(request, bodyHandler).thenApply(response -> remember(request, response));
                }

                @Override
                public Object getDelegate() {
                    return client.getDelegate();
                }

                @Override
                public void close() {
                    client.close();
                }
            };
        }
    }
}
