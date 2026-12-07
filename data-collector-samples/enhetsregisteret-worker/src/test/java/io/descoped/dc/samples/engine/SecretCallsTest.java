package io.descoped.dc.samples.engine;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.samples.functions.TestFunctions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A secret given to a function a deployment gives ({@link TestFunctions}' {@code sign.hmac}) is still the secret: what
 * the call makes of it goes only into a request to an origin the secret is bound to
 * ({@code data.collector.credentials.<name>.origins}), whether the call is in the request or in a parameter the request
 * reads, and never into the stream. The test is here and not with the engine in data-collector-core because the
 * provider is registered on the class path, as {@link FunctionsTest} says.
 */
class SecretCallsTest {

    static final String ORIGIN = "https://api.example.test";
    static final String SECRET = "s3cr3t-value";

    // the secret k as p, a parameter made of it by a call, and one request, its line the blank
    static final String SPECIFICATION = """
            specification SECRET-CALLS "a secret given to a call" {
              uses api 1, jq 1, sign 1
              topic "secret-calls"
              parameter p      = secret 'k'
              parameter signed = sign.hmac(p)

              get page "https://api.example.test/%s/items?page=0" {
                %s
              }
            }
            """;

    @TempDir
    Path secrets;

    // a worker of the text, with the secret k in its secrets provider, bound to the origin given
    Worker worker(PinSource source, String text, String boundTo) {
        Path file = secrets.resolve("dc.secrets");
        try {
            Files.writeString(file, "k=" + SECRET + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.secrets.provider", "safe-configuration");
        configuration.put("data.collector.secrets.property-resource-path", file.toString());
        configuration.put("data.collector.credentials.k.origins", boundTo);
        configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
        return Worker.newBuilder()
                .specification(ExampleSpecifications.read("secret-calls.dc", text))
                .configuration(configuration)
                .build();
    }

    static String messages(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(cause.getMessage()).append('\n');
        }
        return text.toString();
    }

    // bound to the source's origin, what the call makes of the secret goes into the request
    @Test
    @Timeout(60)
    void thatACallOfASecretGoesToAnOriginTheSecretIsBoundTo() {
        try (PinSource source = new PinSource()) {
            worker(source, SPECIFICATION.formatted("${sign.hmac(p)}", ""), ORIGIN).run();
            assertEquals(List.of("GET /signed:" + SECRET + "/items?page=0"), source.requests());
        }
    }

    // bound to another origin, a request that reads the secret through a call, in the request or in a parameter made
    // of it, fails before it is sent, with the secret's name and the request's origin, never the value
    @Test
    @Timeout(60)
    void thatACallOfASecretToAnOriginItIsNotBoundToFailsBeforeItIsSent() {
        for (String[] request : List.of(new String[]{"${sign.hmac(p)}", ""},
                new String[]{"x", "header X-Key = \"${sign.hmac(p)}\""},
                new String[]{"${signed}", ""},
                new String[]{"x", "header X-Key = \"${signed}\""})) {
            try (PinSource source = new PinSource()) {
                Worker worker = worker(source, SPECIFICATION.formatted(request[0], request[1]),
                        "https://elsewhere.test");
                RuntimeException failure = assertThrows(RuntimeException.class, worker::run);
                String messages = messages(failure);
                assertTrue(messages.contains("The secret k may not go to " + ORIGIN), messages);
                assertFalse(messages.contains(SECRET), messages);
                assertEquals(List.of(), source.requests(), String.join(" ", request));
            }
        }
    }

    // a content key made by a call of the secret is refused: a secret never reaches the stream
    @Test
    @Timeout(60)
    void thatAStoreKeyMadeOfASecretIsRefused() {
        String text = """
                specification SECRET-CALLS "a secret given to a call" {
                  uses api 1, jq 1, sign 1
                  topic "secret-calls"
                  parameter p = secret 'k'

                  get page "https://api.example.test/items?page=0" {
                    items jq '.items[]' key jq '.id' {
                      store "${sign.hmac(p)}"
                    }
                  }
                }
                """;
        try (PinSource source = new PinSource()) {
            RuntimeException failure = assertThrows(RuntimeException.class, worker(source, text, ORIGIN)::run);
            String messages = messages(failure);
            assertTrue(messages.contains("The contentKey reads a secret"), messages);
            assertFalse(messages.contains(SECRET), messages);
        }
    }
}
