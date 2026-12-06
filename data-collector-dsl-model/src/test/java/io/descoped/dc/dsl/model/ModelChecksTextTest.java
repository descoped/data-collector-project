package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The checks on the model of a text: the 15 documents give no diagnostic, and the address of every finding of the
 * checks on a faulty text, with its call path where it has one, is a place in that text that the source map finds,
 * at the word of the faulty step.
 */
class ModelChecksTextTest {

    private static final String FILE = "faulty.dc";
    private static final String STEPS = "steps";
    private static final String LIST = "list";
    private static final String ITEMS = "items";
    private static final String TEXT = """
            specification S "s" {
              uses api 1, jq 1
              topic "t"
              source "https://example.org" {
                header Accept = "a"
                header accept = "b"
              }

              get list "https://example.org/list" {
                header Accept = "a"
                header accept = "b"
                store first
                items jq '.items[]' key json-items {
                  items jq '.inner[]' key jq '.id' {
                    store nested
                  }
                  call document()
                }
                items jq '.more[]' key jq '.id' {
                  store more
                }
                each jq '.parts[]' {
                  call missing()
                }
                call detail()
                call loop()
              }

              get document "https://example.org/document" {
                items jq '.documents[]' key jq '.id' {
                  call document()
                }
              }

              get detail "https://example.org/detail" {
                store detail
              }

              feed loop "https://example.org/loop?from=${from}" {
                start from = 1
                call list()
                next more = jq '.next'
              }

              post grant "https://example.org/token" {
                body form sign nobody as GRANT "assertion=${GRANT}"
              }
            }
            """;

    // the word each finding's place starts with: the faulty step's, or the function's
    private static final Map<String, String> WORDS = Map.ofEntries(
            entry(ModelCheckCodes.STORE_OUTSIDE_ITEMS, "store"),
            entry(ModelCheckCodes.MISPLACED_STREAM_ITEMS, ITEMS),
            entry(ModelCheckCodes.NEXT_NAME, "next"),
            entry(ModelCheckCodes.NESTED_ITEMS, ITEMS),
            entry(ModelCheckCodes.MORE_THAN_ONE_ITEMS, ITEMS),
            entry(ModelCheckCodes.UNKNOWN_FUNCTION, "call missing()"),
            entry(ModelCheckCodes.CYCLE, "call"),
            entry(ModelCheckCodes.UNKNOWN_IDENTITY, "body form sign nobody"),
            entry(ModelCheckCodes.UNREACHABLE_FUNCTION, "post grant"),
            entry(ModelCheckCodes.HEADER_CASE, "get list"));

    @TestFactory
    Stream<DynamicTest> everyDocumentGivesNoDiagnosticOfTheChecks() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () ->
                assertEquals(List.of(), ModelChecks.check(Texts.valid(Texts.read(document)).specification()))));
    }

    @Test
    void theFindingsOfAFaultyText() {
        ReadResult read = Texts.valid(TEXT);
        List<String> findings = ModelChecks.check(read.specification()).stream()
                .map(diagnostic -> diagnostic.code() + " " + (diagnostic.address() == null ? "-"
                        : diagnostic.address()) + (diagnostic.field() == null ? "" : " " + diagnostic.field()))
                .toList();
        assertEquals(List.of(
                "check.header-case - headers",
                "check.unreachable-function grant",
                "check.unknown-identity grant:body sign",
                "check.header-case list headers",
                "check.store-outside-items list#0",
                "check.misplaced-stream-items list#1 key",
                "check.nested-items list#1.0",
                "check.nested-items list#1.1/document#0",
                "check.cycle list#1.1/document#0.0 target",
                "check.more-than-one-items list#2",
                "check.unknown-function list#3.0 target",
                "check.store-outside-items list#4/detail#0",
                "check.cycle list#5/loop#0 target",
                "check.next-name loop:next name"), findings);
    }

    @Test
    void everyFindingWithAnAddressIsAPlaceInTheText() {
        ReadResult read = Texts.valid(TEXT);
        List<Diagnostic> diagnostics = ModelChecks.check(read.specification());
        List<Diagnostic> addressed = diagnostics.stream().filter(diagnostic -> diagnostic.address() != null).toList();
        assertEquals(13, addressed.size());
        for (Diagnostic diagnostic : addressed) {
            Optional<SourcePlace> place = read.sourceMap().find(diagnostic.address());
            assertTrue(place.isPresent(), diagnostic::toString);
            String text = TEXT.substring(place.get().start(), place.get().end());
            assertTrue(text.startsWith(WORDS.get(diagnostic.code())), () -> diagnostic + ": " + text);
        }
    }

    // the call path of a finding leads to the step it names: the last function on it and the place there
    @Test
    void aFindingWithACallPathIsFoundInTheFunctionItEndsIn() {
        ReadResult read = Texts.valid(TEXT);
        StepAddress detailStore = StepAddress.of(LIST).step(STEPS, 4).function("detail").step(STEPS, 0);
        StepAddress cycle = StepAddress.of(LIST).step(STEPS, 5).function("loop").step(STEPS, 0);
        Map<StepAddress, String> places = ModelChecks.check(read.specification()).stream()
                .filter(diagnostic -> diagnostic.address() != null)
                .collect(Collectors.toMap(Diagnostic::address, diagnostic -> text(read, diagnostic.address()),
                        (first, second) -> first));
        assertEquals("store detail", places.get(detailStore));
        assertEquals("call list()", places.get(cycle));
        assertEquals(read.sourceMap().step("detail", 0), read.sourceMap().find(detailStore));
    }

    private static String text(ReadResult read, StepAddress address) {
        SourcePlace place = read.sourceMap().find(address).orElseThrow();
        return TEXT.substring(place.start(), place.end());
    }
}
