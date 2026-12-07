package io.descoped.dc.samples.engine;

import com.nimbusds.jose.jwk.RSAKey;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.samples.signing.TestKeySigners;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A signer a deployment gives may take a key: an argument of the type {@code key} names a private key in the worker's
 * secrets provider, and dc gives the signer a {@link SigningKey}, which signs bytes and never gives the key. The
 * provider, {@link TestKeySigners}, is registered in this module's test resources, as {@link SignersTest}'s is; the
 * source is a server on localhost that keeps each request it got and checks each signature against the public key.
 */
class KeySignersTest {

    static final String ORIGIN = "https://api.example.test";
    static final String KEY_NAME = "source-key";
    static final String KID = "sample-key-1";

    // the page lists two items; each is posted to the source with its id as the body
    static final String SPECIFICATION = """
            specification KEY-SIGNED "requests signed with a key" {
              uses api 1, jq 1, jws 1
              topic "key-signed"
              source "https://api.example.test" {
                signed by jws.sign(key = 'source-key')
              }

              get page "/items?page=0" {
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                }
              }

              post detail(id) "/items/${id}" {
                body text "id=${id}"
                store detail
              }
            }
            """;

    static KeyPair pair;
    static String jwk;
    static String privatePart;

    @TempDir
    Path secrets;

    @BeforeAll
    static void generate() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        pair = generator.generateKeyPair();
        RSAKey key = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate()).keyID(KID)
                .build();
        jwk = key.toJSONString();
        privatePart = key.getPrivateExponent().toString();
    }

    @BeforeEach
    void forget() {
        TestKeySigners.forget();
    }

    /**
     * A request the source got: its method, its path with its query, the signer's headers and its body.
     */
    record Got(String method, String target, String keyId, String alg, String signature, byte[] body) {

        // whether the signature verifies with the public key
        boolean verifies(KeyPair pair) {
            try {
                Signature verifier = Signature.getInstance("SHA256withRSA");
                verifier.initVerify(pair.getPublic());
                verifier.update(TestKeySigners.content(method, target, body));
                return verifier.verify(Base64.getUrlDecoder().decode(signature));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * The source: the page lists two items; each item's detail.
     */
    static final class KeySignedSource implements AutoCloseable {
        private final HttpServer server;
        private final List<Got> got = new CopyOnWriteArrayList<>();

        KeySignedSource() {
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

        List<Got> got() {
            return List.copyOf(got);
        }

        private void answer(HttpExchange exchange) throws IOException {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String query = exchange.getRequestURI().getRawQuery();
            String target = exchange.getRequestURI().getRawPath() + (query == null ? "" : "?" + query);
            got.add(new Got(exchange.getRequestMethod(), target,
                    exchange.getRequestHeaders().getFirst(TestKeySigners.KEY_ID),
                    exchange.getRequestHeaders().getFirst(TestKeySigners.ALG),
                    exchange.getRequestHeaders().getFirst(TestKeySigners.SIGNATURE), body));
            String answer = target.startsWith("/items?") ? "{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}"
                    : "{\"id\": \"document\"}";
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    // the worker's secrets provider, safe-configuration, with the key as a JWK on one line
    Map<String, String> secretsProvider() {
        Path file = secrets.resolve("dc.secrets");
        try {
            Files.writeString(file, KEY_NAME + "=" + jwk + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.secrets.provider", "safe-configuration");
        configuration.put("data.collector.secrets.property-resource-path", file.toString());
        // the key signs requests to the source's origin only
        configuration.put("data.collector.credentials." + KEY_NAME + ".origins", ORIGIN);
        return configuration;
    }

    static String messages(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(cause.getMessage()).append('\n');
        }
        return text.toString();
    }

    // the key a text names signs only for the origins the operator binds it to: unbound, or bound to issuers only (a
    // login's client key), it refuses the run; bound to another origin, the request fails before it is signed or sent.
    // So a text cannot have a stored key sign for an origin of its own choosing
    @Test
    @Timeout(60)
    void thatAKeySignsOnlyForTheOriginsItIsBoundTo() {
        Map<String, String> unbound = new LinkedHashMap<>();
        Map<String, String> issuersOnly = Map.of("data.collector.credentials." + KEY_NAME + ".issuers",
                "https://issuer.example.test");
        Map<String, String> elsewhere = Map.of("data.collector.credentials." + KEY_NAME + ".origins",
                "https://elsewhere.example.test");
        for (Map<String, String> binding : List.of(unbound, issuersOnly, elsewhere)) {
            TestKeySigners.forget();
            try (KeySignedSource source = new KeySignedSource()) {
                Map<String, String> configuration = secretsProvider();
                configuration.remove("data.collector.credentials." + KEY_NAME + ".origins");
                configuration.putAll(binding);
                configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
                Worker worker = Worker.newBuilder()
                        .specification(ExampleSpecifications.read("key-signed.dc", SPECIFICATION))
                        .configuration(configuration)
                        .build();

                RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

                String messages = messages(failure);
                if (binding == elsewhere) {
                    assertTrue(messages.contains("The key " + KEY_NAME + " may not sign a request to " + ORIGIN),
                            messages);
                } else {
                    assertTrue(messages.contains("The key '" + KEY_NAME + "' in the argument key of the signer"
                            + " jws.sign is bound to no origin"), messages);
                    assertEquals(binding == issuersOnly, messages.contains("bound to issuers"), messages);
                }
                assertFalse(messages.contains(privatePart), messages);
                assertEquals(List.of(), source.got(), "the source got nothing");
                assertEquals(List.of(), TestKeySigners.given(), "the signer is not called");
            }
        }
    }

    // every request to the source is signed with the key: its kid, RS256 (an RSA key's algorithm when nothing asks for
    // another) and a signature the public key verifies, over the method, the path and the body
    @Test
    @Timeout(60)
    void thatTheSourceGetsASignatureItsPublicKeyVerifies() {
        try (KeySignedSource source = new KeySignedSource()) {
            Map<String, String> configuration = secretsProvider();
            configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("key-signed.dc", SPECIFICATION))
                    .configuration(configuration)
                    .build()
                    .run();

            List<Got> got = source.got();
            assertEquals(3, got.size(), got::toString);
            for (Got request : got) {
                assertEquals(KID, request.keyId(), request::toString);
                assertEquals("RS256", request.alg(), request::toString);
                assertTrue(request.verifies(pair), request::toString);
            }
            assertEquals(List.of("id=1", "id=2"), got.stream().filter(request -> request.method().equals("POST"))
                    .map(request -> new String(request.body(), StandardCharsets.UTF_8)).sorted().toList());
        }
    }

    // the provider gets the handle, never the private key: no argument it was given is a key or holds the private
    // part, and the handle has no method that gives a private key or bytes but a signature
    @Test
    @Timeout(60)
    void thatTheProviderNeverGetsThePrivateKey() {
        try (KeySignedSource source = new KeySignedSource()) {
            Map<String, String> configuration = secretsProvider();
            configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("key-signed.dc", SPECIFICATION))
                    .configuration(configuration)
                    .build()
                    .run();
        }

        List<Object> given = TestKeySigners.given();
        assertEquals(3, given.size(), given::toString);
        for (Object argument : given) {
            SigningKey key = assertInstanceOf(SigningKey.class, argument);
            assertFalse(argument instanceof Key, argument.getClass()::getName);
            assertFalse(String.valueOf(argument).contains(privatePart), "its text holds no private part");
            assertFalse(String.valueOf(argument).contains(jwk));
            assertEquals(pair.getPublic(), key.publicKey());
            for (Method method : argument.getClass().getMethods()) {
                assertFalse(PrivateKey.class.isAssignableFrom(method.getReturnType()), method::toString);
                if (method.getReturnType() == byte[].class) {
                    assertEquals("sign", method.getName(), method::toString);
                }
            }
        }
    }

    // a dry run calls no signer and reads no secret: the headers the signer adds are masked, the signer is never given
    // the key, and neither the key nor its private part is in the answer
    @Test
    @Timeout(60)
    void thatADryRunMasksTheSignerAndReadsNoKey() {
        DryRun.Result result = DryRun.run(ExampleSpecifications.read("key-signed.dc", SPECIFICATION), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"items\": [{\"id\": \"9\"}]}".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                secretsProvider());

        assertNull(result.failure(), result.failure());
        Map<String, List<String>> headers = result.request().headers();
        assertEquals(List.of("****"), headers.get(TestKeySigners.KEY_ID), headers::toString);
        assertEquals(List.of("****"), headers.get(TestKeySigners.ALG), headers::toString);
        assertEquals(List.of("****"), headers.get(TestKeySigners.SIGNATURE), headers::toString);
        DryRun.SentRequest detail = result.items().getFirst().calls().getFirst().request();
        assertEquals(List.of("****"), detail.headers().get(TestKeySigners.SIGNATURE), detail::toString);
        assertEquals(List.of(), TestKeySigners.given(), "the signer is not called");
        assertFalse(result.toString().contains(privatePart), result::toString);
        assertFalse(result.toString().contains(KID), result::toString);
    }
}
