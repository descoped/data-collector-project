package io.descoped.dc.dsl;

import io.descoped.dc.api.plan.Diagnostic;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A message never shows the text of a string, a raw literal or an expression: a specification can hold a secret in
 * one, and diagnostics are sent back to callers and may be logged. Each text below holds secrets only in such tokens,
 * with mistakes in them and right after them, and no message holds any part of a secret.
 */
class SecretsTest {

    private static final String SECRET = "s3cr3t";

    @Test
    void noMessageShowsTheTextOfAStringARawLiteralOrAnExpression() {
        String text = """
                specification S "s" {
                  var token = "Bearer s3cr3t-1" "s3cr3t-2"
                  var key = ${s3cr3t.three} ${s3cr3t.four}
                  header "s3cr3t-5" = "x"
                  header ${s3cr3t.six} = "x"
                  var escaped = "s3cr3t\\q-7"
                  var open = "Bearer s3cr3t-8
                  var openExpression = ${s3cr3t.nine
                  get f "u" {
                    header Authorization = "Bearer s3cr3t-10" 's3cr3t-11'
                    items jq 's3cr3t-12' 's3cr3t-13' key body {}
                    next n = jq 's3cr3t-14
                    next m = ${s3cr3t} ${s3cr3t}
                    store 's3cr3t-15'
                    call g(a = jq '.a' with { s3cr3t } 's3cr3t-16')
                    accept 200 when jq '.a' is ${s3cr3t}
                  }
                }
                """;
        List<Diagnostic> diagnostics = SpecificationParser.parse("secrets.dc", text).diagnostics();
        assertEquals(15, diagnostics.size(), () -> Texts.diagnostics(new ParseResult(null, diagnostics)));
        for (Diagnostic diagnostic : diagnostics) {
            assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
            assertFalse(diagnostic.toString().contains(SECRET), diagnostic.toString());
        }
    }

    @Test
    void aTokenIsNamedByItsKind() {
        List<Diagnostic> diagnostics = SpecificationParser.parse("secrets.dc",
                "specification S \"s\" {\n  \"s3cr3t\" 's3cr3t' ${s3cr3t}\n  get f \"u\" {}\n}").diagnostics();
        assertEquals("expected a header (topic, limit, certificate, header, var, identity) or a function (get, post,"
                + " put, delete, paginate), found a string", diagnostics.getFirst().message());
    }
}
