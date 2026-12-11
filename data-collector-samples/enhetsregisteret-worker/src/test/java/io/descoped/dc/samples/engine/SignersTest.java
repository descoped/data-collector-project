package io.descoped.dc.samples.engine;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.samples.signing.TestSigners;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A signer a deployment gives signs every request of a function to the origin of the source's URL, on every attempt,
 * after every other header. The provider, {@link TestSigners}, is registered in this module's test resources, on the
 * class path, as a deployment registers its own: core's tests are patched into its named module, where the service
 * loader does not read {@code META-INF/services}.
 * <p>
 * The source here is a server on localhost that keeps each request it got, with the signer's headers and the body, and
 * answers the first request of the page with a {@code 503}, so that the page is sent twice.
 */
class SignersTest {

    static final String ORIGIN = "https://api.example.test";
    static final String OTHER = "https://other.example.test";
    static final String SECRET = "hmac-s3cr3t";
    static final String KEY_ID = "sample-key";

    // the page lists two items; each is posted to the source with its id as the body, and read from another origin
    static final String SPECIFICATION = """
            specification SIGNED "signed requests" {
              uses api 1, jq 1, hmac 1
              topic "signed"
              source "https://api.example.test" {
                signed by hmac.sha256(keyId = 'sample-key', secret = setting 'hmac.secret')
              }

              get page "/items?page=0" {
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                  call elsewhere(id = jq '.id')
                }
              }

              post detail(id) "/items/${id}" {
                body text "id=${id}"
                store detail
              }

              get elsewhere(id) "https://other.example.test/elsewhere/${id}" {
                store elsewhere
              }
            }
            """;

    /**
     * A request the source got: its method, its path with its query, the signer's headers and its body.
     */
    record Got(String method, String target, String keyId, String nonce, String signature, byte[] body) {

        // the signature the signer makes of this request with the secret
        String expected() {
            return TestSigners.signature(SECRET, method, target, nonce, body);
        }
    }

    /**
     * The source: the page, answered 503 once, then two items; each item's detail; the other origin's documents.
     */
    static final class SignedSource implements AutoCloseable {
        private final HttpServer server;
        private final List<Got> got = new CopyOnWriteArrayList<>();
        // the values of Accept of each request, in the order they came
        private final List<List<String>> accepts = new CopyOnWriteArrayList<>();
        private final AtomicBoolean busy = new AtomicBoolean(true);
        // the Location of each path and query the source redirects
        private final Map<String, String> redirects;

        SignedSource() {
            this(Map.of());
        }

        SignedSource(Map<String, String> redirects) {
            this.redirects = redirects;
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.createContext("/", this::answer);
            server.start();
        }

        String url() {
            return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        }

        List<Got> got(String prefix) {
            return got.stream().filter(request -> request.target().startsWith(prefix)).toList();
        }

        private void answer(HttpExchange exchange) throws IOException {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String query = exchange.getRequestURI().getRawQuery();
            String target = exchange.getRequestURI().getRawPath() + (query == null ? "" : "?" + query);
            got.add(new Got(exchange.getRequestMethod(), target,
                    exchange.getRequestHeaders().getFirst(TestSigners.KEY_ID),
                    exchange.getRequestHeaders().getFirst(TestSigners.NONCE),
                    exchange.getRequestHeaders().getFirst(TestSigners.SIGNATURE), body));
            accepts.add(List.copyOf(exchange.getRequestHeaders().getOrDefault("Accept", List.of())));
            int status = 200;
            String type = "application/json";
            String answer = "{\"id\": \"document\"}";
            if (target.startsWith("/challenge")) {
                type = "text/html";
                answer = "<!doctype html><html><body>Checking your browser</body></html>";
            } else if (redirects.containsKey(target)) {
                status = 302;
                exchange.getResponseHeaders().add("Location", redirects.get(target));
                answer = "";
            } else if (target.startsWith("/landing")) {
                answer = "{\"items\": [{\"id\": \"1\"}]}";
            } else if (target.startsWith("/items?")) {
                if (busy.getAndSet(false)) {
                    status = 503;
                    exchange.getResponseHeaders().add("Retry-After", "0");
                    answer = "{}";
                } else {
                    answer = "{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}";
                }
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", type);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    static Worker worker(SignedSource source, String text) {
        return Worker.newBuilder()
                .specification(ExampleSpecifications.read("signed.dc", text))
                .configuration(Map.of("data.collector.http.hostMapping",
                        ORIGIN + "=" + source.url() + ";" + OTHER + "=" + source.url(),
                        "spec.hmac.secret", SECRET))
                .build();
    }

    // every request to the source is signed, each attempt anew: the page answered 503 is sent twice, each time with a
    // number of its own and the signature that goes with it; the posts sign their bodies; the other origin gets no
    // header of the signer
    @Test
    @Timeout(60)
    void thatTheSourceGetsTheRightSignatureOnEveryAttempt() {
        try (SignedSource source = new SignedSource()) {
            worker(source, SPECIFICATION).run();

            List<Got> pages = source.got("/items?");
            assertEquals(2, pages.size(), "the page is tried again after its 503");
            assertNotEquals(pages.get(0).nonce(), pages.get(1).nonce(), "each attempt is signed anew");
            assertNotEquals(pages.get(0).signature(), pages.get(1).signature());
            List<Got> details = source.got("/items/");
            assertEquals(2, details.size());
            for (Got request : source.got("/items")) {
                assertEquals(KEY_ID, request.keyId(), request::toString);
                assertEquals(request.expected(), request.signature(), request::toString);
            }
            assertEquals(List.of("id=1", "id=2"), details.stream()
                    .map(request -> new String(request.body(), StandardCharsets.UTF_8)).sorted().toList());
            List<Got> elsewhere = source.got("/elsewhere/");
            assertEquals(2, elsewhere.size());
            for (Got request : elsewhere) {
                assertNull(request.signature(), "another origin gets no signature");
                assertNull(request.keyId());
            }
        }
    }

    // a redirect dc follows to the source's origin is signed anew, for the hop's own path, with a number of its own; one
    // to another origin carries no header of the signer
    @Test
    @Timeout(60)
    void thatEachHopOfARedirectToTheSourceIsSignedAnewAndAnotherOriginGetsNoSignature() {
        try (SignedSource source = new SignedSource(Map.of("/moved", "/landing/here",
                "/away", OTHER + "/landing/there"))) {
            for (String path : List.of("/moved", "/away")) {
                worker(source, """
                        specification SIGNED "signed redirects" {
                          uses api 1, jq 1, hmac 1
                          topic "signed"
                          source "https://api.example.test" {
                            signed by hmac.sha256(keyId = 'sample-key', secret = setting 'hmac.secret')
                          }

                          get page "%s" {
                            items jq '.items[]' key jq '.id' {
                              store item
                            }
                          }
                        }
                        """.formatted(path)).run();
            }

            Got moved = source.got("/moved").getFirst();
            Got here = source.got("/landing/here").getFirst();
            assertEquals(moved.expected(), moved.signature(), moved::toString);
            assertEquals(here.expected(), here.signature(), "the hop is signed for its own path");
            assertEquals(KEY_ID, here.keyId());
            assertNotEquals(moved.nonce(), here.nonce(), "each hop is signed anew");
            assertNotNull(source.got("/away").getFirst().signature());
            Got there = source.got("/landing/there").getFirst();
            assertNull(there.signature(), "another origin gets no signature");
            assertNull(there.keyId());
            assertNull(there.nonce());
        }
    }

    // a request of a journey by requests signed by its own signer: the signature is of its method, path and body; the
    // request after it, which names no signer, gets no header of the signer
    @Test
    @Timeout(60)
    void thatARequestOfAJourneyIsSignedByItsSigner() {
        try (SignedSource source = new SignedSource()) {
            worker(source, """
                    specification SIGNED "a signed journey" {
                      uses api 1, journey 1, jq 1, hmac 1
                      topic "signed"
                      source "https://api.example.test"

                      journey job {
                        post "/items/job" {
                          signed by hmac.sha256(keyId = 'sample-key', secret = setting 'hmac.secret')
                          body text "id=job"
                          next id = jq '.id'
                        }
                        get "/landing/${id}" {
                        }
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """).run();

            Got create = source.got("/items/job").getFirst();
            assertEquals(KEY_ID, create.keyId());
            assertEquals(create.expected(), create.signature(), create::toString);
            assertEquals("id=job", new String(create.body(), StandardCharsets.UTF_8));
            Got landing = source.got("/landing/document").getFirst();
            assertNull(landing.signature(), "a request without a signer is not signed");
            assertNull(landing.keyId());
        }
    }

    // a signer that gives an Accept: the source gets that one value, with none of dc's beside it
    @Test
    @Timeout(60)
    void thatASignersAcceptTakesThePlaceOfDcs() {
        try (SignedSource source = new SignedSource()) {
            worker(source, typed(ORIGIN, "/landing/typed", "application/vnd.signed+json")).run();

            assertEquals(List.of(List.of("application/vnd.signed+json")), source.accepts);
        }
    }

    // an Accept a signer gives is read for a block page, also when its value is the one dc would have sent: dc ignores
    // only the Accept it added itself. The host is this test's own, as the block stays on it
    @Test
    @Timeout(60)
    void thatHtmlToARequestASignerAsksJsonForIsABlock() {
        String host = "https://challenged.example.test";
        try (SignedSource source = new SignedSource()) {
            Worker worker = Worker.newBuilder()
                    .specification(ExampleSpecifications.read("signed.dc",
                            typed(host, "/challenge", "application/json")))
                    .configuration(Map.of("data.collector.http.hostMapping", host + "=" + source.url()))
                    .build();

            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

            StringBuilder causes = new StringBuilder();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                causes.append(cause.getMessage()).append('\n');
            }
            assertTrue(causes.toString().contains("HTML to a request that accepts only JSON or XML"),
                    causes::toString);
        }
    }

    private static String typed(String origin, String path, String accept) {
        return """
                specification TYPED "a signed Accept" {
                  uses api 1, jq 1, typed 1
                  topic "typed"
                  source "%s" {
                    signed by typed.media(type = '%s')
                  }

                  get page "%s" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """.formatted(origin, accept, path);
    }

    // a dry run calls no signer: the headers the signer adds are shown masked, and the secret is nowhere
    @Test
    @Timeout(60)
    void thatADryRunShowsTheSignersHeadersMasked() {
        DryRun.Result result = DryRun.run(ExampleSpecifications.read("signed.dc", SPECIFICATION), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"items\": [{\"id\": \"9\"}]}".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                Map.of("spec.hmac.secret", SECRET));

        assertNull(result.failure(), result.failure());
        Map<String, List<String>> headers = result.request().headers();
        assertEquals(List.of("****"), headers.get(TestSigners.KEY_ID), headers::toString);
        assertEquals(List.of("****"), headers.get(TestSigners.NONCE), headers::toString);
        assertEquals(List.of("****"), headers.get(TestSigners.SIGNATURE), headers::toString);
        DryRun.SentRequest detail = result.items().getFirst().calls().getFirst().request();
        assertEquals(List.of("****"), detail.headers().get(TestSigners.SIGNATURE), detail::toString);
        DryRun.SentRequest elsewhere = result.items().getFirst().calls().get(1).request();
        assertFalse(elsewhere.headers().containsKey(TestSigners.SIGNATURE), elsewhere::toString);
        assertFalse(result.toString().contains(SECRET), result::toString);
    }

    // a signer no provider gives, or one given an argument it does not take, is an error of the check: nothing runs
    @Test
    @Timeout(60)
    void thatASignerNoProviderGivesIsAnErrorOfTheCheck() {
        try (SignedSource source = new SignedSource()) {
            String unknownSigner = SPECIFICATION.replace("hmac.sha256(", "hmac.sha512(");
            PlanException unknown = assertThrows(PlanException.class, () -> worker(source, unknownSigner));
            assertEquals(List.of("signer.unknown"), unknown.diagnostics().stream().map(Diagnostic::code).toList());
            String unknownArgument = SPECIFICATION.replace("keyId = 'sample-key'", "key = 'sample-key'");
            PlanException arguments = assertThrows(PlanException.class, () -> worker(source, unknownArgument));
            assertTrue(arguments.diagnostics().stream().allMatch(each -> each.code().equals("signer.arguments")),
                    arguments.diagnostics()::toString);
            assertEquals(List.of(), source.got(""));
        }
    }
}
