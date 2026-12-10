package io.descoped.dc.testkit.contract;

import io.descoped.dc.testkit.log.CapturedLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * What the contracts read for a secret: the messages of a failure, of its causes and of what it suppressed, and the
 * lines a plug-in logs.
 */
final class Leaks {

    private Leaks() {
    }

    /**
     * A secret no plug-in can know: a text that is found again only where it leaked.
     *
     * @return the secret
     */
    static String secret() {
        return "contract-secret-" + UUID.randomUUID();
    }

    /**
     * The texts a failure shows: its own and those of its causes and of what it suppressed, each as its
     * {@code toString()} gives it, which is how a stack trace shows it.
     *
     * @param thrown the failure
     * @return the texts
     */
    static List<String> shown(Throwable thrown) {
        List<String> shown = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> next = new ArrayList<>();
        next.add(thrown);
        while (!next.isEmpty()) {
            Throwable at = next.removeFirst();
            if (at == null || !seen.add(at)) {
                continue;
            }
            shown.add(String.valueOf(at));
            next.add(at.getCause());
            next.addAll(List.of(at.getSuppressed()));
        }
        return shown;
    }

    /**
     * Asserts that a failure shows none of the texts.
     *
     * @param thrown  the failure
     * @param secrets the texts it must not show
     * @param what    what failed, for the message of the assertion
     */
    static void assertNotShown(Throwable thrown, List<String> secrets, String what) {
        for (String text : shown(thrown)) {
            for (String secret : secrets) {
                assertFalse(secret != null && !secret.isEmpty() && text.contains(secret),
                        () -> what + " shows a secret in its message: " + text.replace(secret, "<the secret>"));
            }
        }
    }

    /**
     * Asserts that no line of a capture holds any of the texts.
     *
     * @param log     the capture
     * @param secrets the texts no line may hold
     */
    static void assertNotLogged(CapturedLog log, List<String> secrets) {
        for (String line : log.lines()) {
            for (String secret : secrets) {
                assertFalse(secret != null && !secret.isEmpty() && line.contains(secret),
                        () -> "a line of the log holds a secret: " + line.replace(secret, "<the secret>"));
            }
        }
    }
}
