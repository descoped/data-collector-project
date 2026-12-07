package io.descoped.dc.core.executor;

import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The text of a model a worker logs when it is built with {@code printConfiguration()}: the canonical text of the
 * model, with the value of every secret header, variable, claim, state entry and query parameter masked.
 */
class MaskedModelTest {

    private static final String SECRET = "s3cr3t-value";

    private static io.descoped.dc.api.model.Specification model() {
        ReadResult read = SpecificationReader.read("masked.dc", """
                specification masked "secrets in the text" {
                  uses api 1, jq 1
                  topic "masked"
                  source "http://localhost" {
                    header Authorization = "Bearer %1$s"
                    header Accept = "application/json"
                  }
                  parameter apiKey = "%1$s"
                  parameter pageSize = "10"

                  get list "http://localhost/list?token=%1$s&size=10" {
                    header X-Api-Key = "%1$s"
                    items jq '.items[]' key jq '.id' {
                      store entry with {
                        password = "%1$s"
                        kind = "event"
                      }
                    }
                  }
                }
                """.formatted(SECRET));
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    @Test
    void theTextOfTheModelMasksEverySecretValue() {
        String dump = MaskedModel.dump(model(), Masking.defaults());

        assertFalse(dump.contains(SECRET), dump);
        assertTrue(dump.contains(Masking.MASK), dump);
        assertTrue(dump.contains("application/json"), "a value that is not secret is shown: " + dump);
        assertTrue(dump.contains("size=10"), "a query parameter that is not secret is shown: " + dump);
        assertTrue(dump.contains("event"), "a state entry that is not secret is shown: " + dump);
    }

    // every header a login gives is masked, whatever its name; a header of its request by its name
    @Test
    void theHeadersOfALoginAreMaskedWhateverTheirName() {
        ReadResult read = SpecificationReader.read("login.dc", """
                specification login "a login" {
                  uses api 1, auth 1, jq 1
                  topic "login"

                  auth api {
                    post "http://localhost/token?token=%1$s" {
                      header X-Api-Key = "%1$s"
                      next token = jq '.access_token'
                    }
                    header X-Session = "%1$s ${token}"
                  }

                  get list "http://localhost/list" {
                    auth api
                  }
                }
                """.formatted(SECRET));
        assertEquals(List.of(), read.diagnostics());

        String dump = MaskedModel.dump(read.specification(), Masking.defaults());

        assertFalse(dump.contains(SECRET), dump);
        assertTrue(dump.contains("X-Session"), dump);
        assertTrue(dump.contains("login \"api\""), dump);
    }

    @Test
    void withoutASecretTheTextIsTheCanonicalText() {
        io.descoped.dc.api.model.Specification model = SpecificationReader.read("plain.dc", """
                specification plain "nothing secret" {
                  uses api 1
                  topic "plain"

                  get list "http://localhost/list?size=10" {
                  }
                }
                """).specification();

        assertEquals(SpecificationDump.dump(model), MaskedModel.dump(model, Masking.defaults()));
    }
}
