package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.Diagnostic;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A message never shows the text of a string, a raw literal or an expression: a specification can hold a secret in
 * one, and diagnostics are sent back to callers and may be logged. The text below holds secrets only in such tokens,
 * each in a part the model cannot hold, and no message holds any part of a secret.
 */
class SecretsTest {

    private static final String SECRET = "s3cr3t";

    @Test
    void noMessageShowsTheTextOfAStringARawLiteralOrACall() {
        String text = """
                specification S "s3cr3t-0 ${f.g('s3cr3t-one')}" {
                  uses api 1, auth 1, jq 1, regex 1, f 1
                  topic "s3cr3t-2 ${f.g('s3cr3t-three')}"
                  source "https://example.org/s3cr3t-1" {
                    header Authorization = "Bearer \\${s3cr3t-5}"
                    certificate "${f.g('s3cr3t-four')}"
                  }
                  parameter token = "s3cr3t-6"
                  parameter token = f.g('s3cr3t-seven')

                  auth grant oauth {
                    issuer f.g('s3cr3t-nine')
                    client id "s3cr3t-10"
                    client certificate "${f.g('s3cr3t-eight')}"
                    grant jwt bearer
                    scope "s3cr3t-10"
                    claim c = "s3cr3t-11"
                    claim c = f.g('s3cr3t-twelve')
                  }

                  post e "https://example.org/s3cr3t-13" {
                    body text "s3cr3t-14"
                  }

                  post f "https://example.org/s3cr3t-13" {
                    part p = "s3cr3t-15" charset "${f.g('s3cr3t-sixteen')}"
                    accept 200 when jq 's3cr3t-17' is "${f.g('s3cr3t-eighteen')}"
                    items jq 's3cr3t-19' | json-items key jq 's3cr3t-20' | regex 's3cr3t-21' {
                      store "s3cr3t-22" with {
                        a = "s3cr3t-23"
                        a = f.g('s3cr3t-twentyfour')
                      }
                      call f(a = jq 's3cr3t-25', a = body)
                    }
                    process "${f.g('s3cr3t-twentyseven')}"
                  }
                }
                """;
        List<Diagnostic> diagnostics = SpecificationReader.read("secrets.dc", text).diagnostics();
        Set<String> codes = new TreeSet<>();
        for (Diagnostic diagnostic : diagnostics) {
            codes.add(diagnostic.code());
            assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
            assertFalse(diagnostic.toString().contains(SECRET), diagnostic.toString());
        }
        assertEquals(new TreeSet<>(List.of(ModelCodes.NOT_PLAIN_TEXT, ModelCodes.ESCAPED_PLACEHOLDER,
                ModelCodes.DUPLICATE_PARAMETER, AuthCodes.DUPLICATE_CLAIM, ModelCodes.MISPLACED_TERM,
                ModelCodes.DUPLICATE_STATE, ModelCodes.DUPLICATE_ARGUMENT)), codes,
                () -> Texts.diagnostics(diagnostics));
    }

    @Test
    void aStringIsNamedByWhatItIs() {
        List<Diagnostic> diagnostics = SpecificationReader.read("secrets.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  source "https://example.org" {
                    certificate "${s3cr3t}"
                  }

                  get f "https://example.org" {
                    store a
                  }
                }
                """).diagnostics();
        assertEquals("the certificate is a plain string and cannot contain a ${...}", diagnostics.getFirst().message());
    }

    @Test
    void aLongNameIsShownToFortyCharacters() {
        String name = "n".repeat(50);
        List<Diagnostic> diagnostics = SpecificationReader.read("names.dc", "specification S \"s\" {\n  uses api 1\n  topic \"t\"\n"
                + "  parameter " + name + " = \"a\"\n  parameter " + name + " = \"b\"\n  get f \"u\" {\n    store a\n"
                + "  }\n}\n").diagnostics();
        assertEquals("the parameter '" + "n".repeat(40) + "...' is written twice; the first is at 4:13",
                diagnostics.getFirst().message());
    }
}
