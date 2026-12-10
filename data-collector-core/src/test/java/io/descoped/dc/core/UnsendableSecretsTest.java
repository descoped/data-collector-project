package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A secret or a setting that cannot be sent where the text puts it (a header value with a line break, as a mounted
 * secret file that ends in one gives, or a URL with a character a URI cannot hold) fails the request before it is sent,
 * and the failure, its causes and their stack trace name the header or the place in the URL, never the value: the
 * JDK's own refusals quote the value, so they are not the cause. (A secret in a URL that is no URI is refused before,
 * by its origin, SecretOriginsTest's.)
 */
@ExtendWith(TestServerExtension.class)
class UnsendableSecretsTest {

    static final String SECRET = "s3cr3t-token";
    static final String SETTING = "a setting-value";
    static final String SOURCE = "https://source.test";

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    // the secret k is a file of the provider mounted, as the platform mounts it; the setting q is the value given
    Ending run(String secret, String setting, String request) throws Exception {
        Files.writeString(directory.resolve("k"), secret);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.secrets.provider", "mounted")
                    .configure("data.collector.secrets.mounted.directory", directory.toString())
                    .configure("spec.q", setting).bindOrigins("k", SOURCE);
            engineCase.source().script(_ -> Answer.json("{}"));

            Ending ending = engineCase.run("""
                    specification UNSENDABLE "a secret that cannot be sent" {
                      uses api 1, jq 1
                      topic "unsendable"
                      source "https://source.test"
                      parameter p = secret 'k'
                      parameter q = setting 'q'

                      %s
                    }
                    """.formatted(request));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of(), engineCase.source().lines(), "nothing is sent");
            for (String value : List.of(SECRET, SETTING)) {
                assertFalse(ending.causes().toString().contains(value), ending.causes()::toString);
                assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains(value));
            }
            return ending;
        }
    }

    @Test
    @Timeout(60)
    void thatAHeaderValueWithALineBreakIsNamedByTheHeaderOnly() throws Exception {
        Ending ending = run(SECRET + "\n", SETTING, """
                get page "/page" {
                    header X-Api = "Bearer ${p}"
                  }""");

        assertTrue(ending.causes().toString().contains("The header X-Api cannot be sent"), ending.causes()::toString);
    }

    @Test
    @Timeout(60)
    void thatAUrlThatIsNoUriIsNamedByThePlaceOnly() throws Exception {
        Ending ending = run(SECRET, SETTING, """
                get page "/page?q=${q}" {
                  }""");

        assertTrue(ending.causes().toString().contains("is not a URI"), ending.causes()::toString);
    }
}
