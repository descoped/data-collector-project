package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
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
    void noMessageShowsTheTextOfAStringARawLiteralOrAPlaceholder() {
        String text = """
                specification S "s" {
                  uses api 1, jq 1, sign 1
                  topic "t"
                  parameter token = "Bearer s3cr3t-1" "s3cr3t-2"
                  parameter key = "${s3cr3t.three}" "${s3cr3t-four + 1}"
                  source "u" {
                    header "s3cr3t-5 ${s3cr3t}" = "x"
                    header "${s3cr3t-six}" = "x"
                  }
                  parameter escaped = "s3cr3t\\q-7"
                  parameter open = "Bearer s3cr3t-8
                  parameter openCall = sign.hmac('s3cr3t-9'
                  feed f "u" {
                    header Authorization = "Bearer s3cr3t-10" 's3cr3t-11'
                    start n = "${s3cr3t}" "${s3cr3t}"
                    items jq 's3cr3t-12' 's3cr3t-13' key body {}
                    store 's3cr3t-15'
                    call g(a = jq '.a' with { s3cr3t } 's3cr3t-16')
                    accept 200 when jq '.a' is 's3cr3t-x'
                    next n = jq 's3cr3t-14
                    stop when jq '.a' "${s3cr3t}" jq 's3cr3t-17'
                  }
                }
                """;
        List<SyntaxDiagnostic> diagnostics = SpecificationParser.parse("secrets.dc", text).diagnostics();
        assertEquals(17, diagnostics.size(), () -> Texts.diagnostics(new ParseResult(null, diagnostics)));
        for (SyntaxDiagnostic diagnostic : diagnostics) {
            assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
            assertFalse(diagnostic.toString().contains(SECRET), diagnostic.toString());
        }
    }

    @Test
    void aTokenIsNamedByItsKind() {
        List<SyntaxDiagnostic> diagnostics = SpecificationParser.parse("secrets.dc",
                """
                specification S "s" {
                  uses api 1
                  topic "t"
                  "s3cr3t" 's3cr3t' ${s3cr3t}
                  get f "u" {}
                }""").diagnostics();
        assertEquals("expected a header (parameter, source, auth), a function (get, post, put,"
                + " delete, feed, crawl, journey) or '}', found a string", diagnostics.getFirst().message());
    }
}
