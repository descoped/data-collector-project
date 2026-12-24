package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.RequestSigner;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every signer provider does, as tests: a provider's test class extends it, gives the provider and the
 * arguments of each of its signers, and passes. dc relies on it in this way:
 * <ul>
 *     <li><b>Names, arguments and headers known before a run.</b> dc reads the provider once, and checks a
 *     specification's {@code signed by} against it before any run: the provider's name, its signers' names and their
 *     arguments' are names of the text, each argument named once, and each signer names at least one header it adds,
 *     each a token of HTTP once; all the same each time they are asked.</li>
 *     <li><b>The signed request differs from the input only where the signer says.</b> A signature is the headers the
 *     signer names, each with a value, which dc adds after the request's own; the request and the arguments it is
 *     given are as they were.</li>
 *     <li><b>A key is used to sign and never shown.</b> An argument of the type {@code key} is a {@link SigningKey},
 *     which signs and never gives its private key: a signer that takes one signs with it, and neither the key's text
 *     nor its private key (PKCS#8 in Base64, and its scalar {@code d} as 32 bytes in hex and Base64url) is in a
 *     header, a line the provider logs or a failure's message.</li>
 *     <li><b>A secret never in a message.</b> The arguments are secret, and so are the headers a signer adds: neither is
 *     ever in a line the provider logs (all its levels are read, {@link CapturedLog}) or in a failure's message or its
 *     causes'.</li>
 *     <li><b>Safe on many threads.</b> The providers are loaded once and their signers serve every run and every item
 *     at once: a signer called on many threads signs each request.</li>
 * </ul>
 * A signer that fails for every request says so with {@link Signing#failing}: its signatures are then held to fail,
 * with no secret in the failure.
 */
public abstract class SignerProviderContract {

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]+");
    private static final int THREADS = 8;
    private static final int SIGNATURES = 50;
    // a header's value shorter than this is not read for in the log: it is too short to tell from other text
    private static final int SECRET_LENGTH = 8;

    /**
     * Creates the contract's tests.
     */
    protected SignerProviderContract() {
        // the subclass gives the provider and the arguments of its signers
    }

    /**
     * The arguments of a signature, by their names, and whether the signer fails on them.
     *
     * @param arguments the values, each of its argument's type; a map that may hold {@code null}
     * @param fails     whether the signature fails
     */
    public record Signing(Map<String, Object> arguments, boolean fails) {

        /**
         * Creates the signature's arguments; they are copied.
         *
         * @param arguments the values
         * @param fails     whether it fails
         */
        public Signing {
            arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        }

        /**
         * A signature that gives its headers.
         *
         * @param arguments the values of the arguments, by their names
         * @return the signature
         */
        public static Signing of(Map<String, Object> arguments) {
            return new Signing(arguments, false);
        }

        /**
         * A signature that fails.
         *
         * @param arguments the values of the arguments, by their names
         * @return the signature
         */
        public static Signing failing(Map<String, Object> arguments) {
            return new Signing(arguments, true);
        }
    }

    /**
     * The provider.
     *
     * @return a new instance of the provider, as the service loader makes it
     */
    protected abstract SignerProvider provider();

    /**
     * The arguments of a signature by a signer, whose text arguments hold a secret where the signer takes text, and
     * whose arguments of the type {@code key} are the key given.
     *
     * @param signer the name of the signer
     * @param secret the secret
     * @param key    the key for each argument of the type {@code key}
     * @return the arguments
     */
    protected abstract Signing signing(String signer, String secret, SigningKey key);

    /**
     * The loggers the signers log under, which the contract reads, at every level, for a secret: those of the
     * libraries they sign with, besides the provider's own.
     *
     * @return the names of the loggers; the package of the provider by default
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName());
    }

    // a request as dc gives it to a signer: a POST with a query, a header of its own and a body
    private static SignedRequest request(String secret) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("Content-Type", List.of("application/json"));
        headers.put("User-Agent", List.of("data-collector-contract"));
        return new SignedRequest("POST", URI.create("https://contract.example/items?page=2"), headers,
                ("{\"note\": \"" + secret + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The provider's name is a name of the text; its version, meaning and signers are given, the same each time they
     * are asked; each signer's arguments are names, once each, and it names at least one header, each a token of HTTP
     * once.
     */
    @Test
    public void thatTheProviderSaysWhatItSigns() {
        SignerProvider provider = provider();
        assertTrue(provider.name() != null && NAME.matcher(provider.name()).matches(),
                () -> "the name is valid in a specification: " + provider.name());
        assertNotNull(provider.version(), "a version");
        assertFalse(blank(provider.meaning()), "a meaning");
        Map<String, ProvidedSigner> signers = provider.signers();
        assertFalse(signers == null || signers.isEmpty(), "a provider returns signers");
        assertEquals(shapes(signers), shapes(provider.signers()), "the signers are the same each time they are "
                + "requested");
        signers.forEach((name, signer) -> {
            assertTrue(name != null && NAME.matcher(name).matches(), () -> "a signer's name is a name: " + name);
            assertFalse(blank(signer.meaning()), () -> "the signer " + name + " states what it does");
            Set<String> arguments = new HashSet<>();
            for (ProvidedFunction.Argument argument : signer.arguments()) {
                assertTrue(NAME.matcher(argument.name()).matches(), () -> "an argument's name is a name: "
                        + argument.name());
                assertTrue(arguments.add(argument.name()), () -> "an argument of " + name + " is named once");
            }
            assertFalse(signer.headers().isEmpty(), () -> "the signer " + name + " names a header it adds");
            Set<String> headers = new HashSet<>();
            for (String header : signer.headers()) {
                assertTrue(TOKEN.matcher(header).matches(), () -> "a header's name is an HTTP token: " + header);
                assertTrue(headers.add(header.toLowerCase(Locale.ROOT)), () -> "a header is named once: " + header);
            }
        });
    }

    /**
     * A signature is headers the signer names, each with a value; the request and the arguments are as they were.
     */
    @Test
    @Timeout(60)
    public void thatASignatureAddsOnlyTheHeadersItNames() {
        String secret = Leaks.secret();
        ContractKey key = new ContractKey(Leaks.secret());
        provider().signers().forEach((name, signer) -> {
            Signing signing = signing(name, secret, key);
            assertArguments(name, signer, signing, key);
            SignedRequest request = request(secret);
            if (signing.fails()) {
                RequestSigner code = signer.code();
                Map<String, Object> arguments = signing.arguments();
                assertThrows(RuntimeException.class, () -> code.sign(request, arguments),
                        () -> "the signature by " + name + " fails");
                return;
            }
            Map<String, String> headers = sign(name, signer, request, signing);
            assertFalse(headers == null || headers.isEmpty(), () -> name + " adds a header");
            Set<String> named = new HashSet<>();
            signer.headers().forEach(header -> named.add(header.toLowerCase(Locale.ROOT)));
            headers.forEach((header, value) -> {
                assertTrue(header != null && named.contains(header.toLowerCase(Locale.ROOT)),
                        () -> name + " adds only the headers it names: " + header);
                assertNotNull(value, () -> name + " adds the header " + header + " a value");
            });
            SignedRequest given = request(secret);
            assertEquals(given.method(), request.method(), "the method is unchanged");
            assertEquals(given.url(), request.url(), "the URL is unchanged");
            assertEquals(given.headers(), request.headers(), "the request's headers are unchanged");
            assertArrayEquals(given.body(), request.body(), "the body is unchanged");
            assertEquals(signing(name, secret, key).arguments(), signing.arguments(), "the arguments are unchanged");
        });
    }

    // the arguments the test gives are the signer's, each of its type, and a key argument is the key
    private static void assertArguments(String name, ProvidedSigner signer, Signing signing, SigningKey key) {
        Set<String> declared = new HashSet<>();
        for (ProvidedFunction.Argument argument : signer.arguments()) {
            declared.add(argument.name());
            Object value = signing.arguments().get(argument.name());
            boolean ofType = switch (argument.type()) {
                case TEXT -> value == null || value instanceof String;
                case WHOLE_NUMBER -> value instanceof Long;
                case BOOLEAN -> value instanceof Boolean;
                case ANY -> true;
                case KEY -> value == key;
            };
            assertTrue(signing.arguments().containsKey(argument.name()) && ofType, () -> "the test gives the argument "
                    + argument.name() + " of " + name + " a value of its type, " + argument.type().written());
        }
        assertEquals(declared, signing.arguments().keySet(), () -> "the test gives " + name + " its arguments only");
    }

    private static Map<String, String> sign(String name, ProvidedSigner signer, SignedRequest request,
                                            Signing signing) {
        try {
            return signer.code().sign(request, signing.arguments());
        } catch (RuntimeException e) {
            return fail("the signature by " + name + " failed with " + e.getClass().getName(), e);
        }
    }

    /**
     * A signer that takes a key signs with it, and shows neither the key's text nor its private key in a header, a
     * line it logs or a failure's message.
     */
    @Test
    @Timeout(60)
    public void thatAKeyIsUsedToSignAndNeverShown() {
        String secret = Leaks.secret();
        SignerProvider provider = provider();
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            provider.signers().forEach((name, signer) -> {
                boolean takesKey = signer.arguments().stream().anyMatch(argument -> argument.type() == ArgumentType.KEY);
                ContractKey key = new ContractKey(Leaks.secret());
                Signing signing = signing(name, secret, key);
                try {
                    Map<String, String> headers = signer.code().sign(request(secret), signing.arguments());
                    assertFalse(signing.fails(), () -> "the signature by " + name + " fails");
                    for (String value : headers.values()) {
                        for (String shown : key.secrets()) {
                            assertFalse(value != null && value.contains(shown), () -> name + " shows the key in a"
                                    + " header");
                        }
                    }
                    if (takesKey) {
                        assertTrue(key.signatures() > 0, () -> name + " signs with the key it is given");
                    } else {
                        assertEquals(0, key.signatures(), () -> name + " takes no key and signs with none");
                    }
                } catch (RuntimeException e) {
                    assertTrue(signing.fails(), () -> "the signature by " + name + " failed with "
                            + e.getClass().getName());
                    Leaks.assertNotShown(e, key.secrets(), "a signature that fails");
                }
                Leaks.assertNotLogged(log, key.secrets());
            });
        }
    }

    /**
     * The arguments, a secret, and the headers a signer adds are never in a line the provider logs, nor in the
     * message of a failure or its causes'.
     */
    @Test
    @Timeout(60)
    public void thatASecretIsNeverInAMessage() {
        String secret = Leaks.secret();
        SignerProvider provider = provider();
        List<String> secrets = new ArrayList<>();
        secrets.add(secret);
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            List<RuntimeException> failures = new ArrayList<>();
            provider.signers().forEach((name, signer) -> {
                Signing signing = signing(name, secret, new ContractKey(Leaks.secret()));
                try {
                    signer.code().sign(request(secret), signing.arguments()).values().stream()
                            .filter(value -> value != null && value.length() >= SECRET_LENGTH)
                            .forEach(secrets::add);
                } catch (RuntimeException e) {
                    failures.add(e);
                }
            });
            failures.forEach(failure -> Leaks.assertNotShown(failure, secrets, "a signature that fails"));
            Leaks.assertNotLogged(log, secrets);
        }
    }

    /**
     * Each signer called on many threads at once signs each request with the headers it names.
     *
     * @throws Exception when a thread cannot be waited for
     */
    @Test
    @Timeout(120)
    public void thatASignerIsSafeOnManyThreads() throws Exception {
        Map<String, ProvidedSigner> signers = provider().signers();
        Concurrently.run(THREADS, _ -> {
            String secret = Leaks.secret();
            ContractKey key = new ContractKey(Leaks.secret());
            for (int i = 0; i < SIGNATURES; i++) {
                for (Map.Entry<String, ProvidedSigner> signer : signers.entrySet()) {
                    String name = signer.getKey();
                    Signing signing = signing(name, secret, key);
                    if (signing.fails()) {
                        RequestSigner code = signer.getValue().code();
                        SignedRequest request = request(secret);
                        Map<String, Object> arguments = signing.arguments();
                        assertThrows(RuntimeException.class, () -> code.sign(request, arguments));
                        continue;
                    }
                    Map<String, String> headers = sign(name, signer.getValue(), request(secret), signing);
                    Set<String> named = new HashSet<>();
                    signer.getValue().headers().forEach(header -> named.add(header.toLowerCase(Locale.ROOT)));
                    assertFalse(headers.isEmpty(), () -> name + " adds a header");
                    headers.forEach((header, value) -> assertTrue(named.contains(header.toLowerCase(Locale.ROOT))
                            && value != null, () -> name + " adds the headers it names, each with a value"));
                }
            }
        });
    }

    // what dc reads of each signer before a run: what it does, takes and adds, by its name
    private static Map<String, List<Object>> shapes(Map<String, ProvidedSigner> signers) {
        Map<String, List<Object>> shapes = new LinkedHashMap<>();
        signers.forEach((name, signer) -> shapes.put(name, signer == null ? null
                : List.of(signer.meaning(), signer.arguments(), signer.headers())));
        return shapes;
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
