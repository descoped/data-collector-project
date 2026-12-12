package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.model.PrintNotes.Place;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The notes of the printer: a note at every place of every example prints as a comment before its statement, and the
 * text reads back to the same model; no notes print the text the printer prints; a note with a line end, or at a place
 * the model does not have, is a diagnostic and there is no text.
 */
class PrintNotesTest {

    // the changes of a drive by its delta link, which the pass carries
    static final String DELTA = """
            specification DELTA "the changes of a drive" {
              uses api 1, jq 1
              topic "changes"
              parameter drive = "drive-1"

              source "https://files.example.test/v1" {
                header accept = "application/json"
              }

              feed changes "${link}" {
                start link = "https://files.example.test/v1/drives/${drive}/delta"
                items jq '.value[]' key jq '.id' {
                  store item
                }
                next link = jq '.next'
                carry link = jq '.delta'
                restart when status 410
              }
            }
            """;

    static List<Path> examples() {
        return Texts.documents();
    }

    @ParameterizedTest
    @MethodSource("examples")
    void aNoteAtEveryPlaceReadsBackToTheModel(Path file) {
        Specification model = Texts.valid(Texts.read(file)).specification();
        Map<Place, List<String>> lines = new LinkedHashMap<>();
        List<Place> places = places(model);
        for (int i = 0; i < places.size(); i++) {
            lines.put(places.get(i), List.of("note " + i + " at " + places.get(i), "", "its second line"));
        }
        PrintResult printed = SpecificationPrinter.print(model, BuiltIn.LANGUAGE, new PrintNotes(lines));
        assertEquals(List.of(), printed.diagnostics(), () -> file + ": " + Printed.diagnostics(printed.diagnostics()));
        String text = printed.text();
        for (int i = 0; i < places.size(); i++) {
            String note = "// note " + i + " at " + places.get(i);
            assertTrue(text.contains(note + "\n"), () -> file + ": no " + note + " in\n" + text);
        }
        assertEquals(text, SpecificationFormatter.format(Printed.FILE, text).text(),
                () -> file + ": the text with notes is not a fixed point of the formatter");
        Printed.assertReadsBack(model, text, file.toString());
    }

    @ParameterizedTest
    @MethodSource("examples")
    void noNotesPrintTheTextThePrinterPrints(Path file) {
        Specification model = Texts.valid(Texts.read(file)).specification();
        assertEquals(SpecificationPrinter.print(model), SpecificationPrinter.print(model, BuiltIn.LANGUAGE,
                PrintNotes.NONE));
    }

    @Test
    void aNoteIsPrintedBeforeItsStatementAtItsIndent() {
        Specification model = Texts.valid("""
                specification A "a" {
                  uses api 1, jq 1
                  topic "a"

                  feed list "${link}" {
                    start link = "https://a.example/list"
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next link = jq '.next'
                  }
                }
                """).specification();
        PrintNotes notes = PrintNotes.NONE
                .with(Place.specification(), List.of("A draft."))
                .with(Place.at(StepAddress.of("list").step("steps", 0)), List.of("The key is id."))
                .with(Place.at(StepAddress.of("list").part("next")), List.of("Paged by next."));
        assertEquals("""
                // A draft.
                specification A "a" {
                  uses api 1, jq 1
                  topic "a"

                  feed list "${link}" {
                    start link = "https://a.example/list"
                    // The key is id.
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    // Paged by next.
                    next link = jq '.next'
                  }
                }
                """, SpecificationPrinter.print(model, BuiltIn.LANGUAGE, notes).text());
    }

    @Test
    void aLineEndOrACharacterThatDoesNotShowIsNoNote() {
        Specification model = Texts.valid(DELTA).specification();
        for (String line : List.of("one\ntwo", "one\rtwo", "one\u2028two", "one\u2029two", "a\u0007bell",
                "right\u202eleft")) {
            PrintResult printed = SpecificationPrinter.print(model, BuiltIn.LANGUAGE,
                    PrintNotes.NONE.with(Place.topic(), List.of(line)));
            assertEquals(List.of(PrintCodes.NOTE_LINE), printed.diagnostics().stream().map(Diagnostic::code)
                    .toList(), line);
        }
    }

    @Test
    void aPlaceTheModelDoesNotHaveIsNoNote() {
        Specification model = Texts.valid(DELTA).specification();
        for (Place place : List.of(Place.parameter("nothing"), Place.login("nothing"),
                Place.at(StepAddress.of("nothing")), Place.at(StepAddress.of("changes").part("stop")),
                Place.at(StepAddress.of("changes").step("steps", 3)))) {
            PrintResult printed = SpecificationPrinter.print(model, BuiltIn.LANGUAGE,
                    PrintNotes.NONE.with(place, List.of("a note")));
            assertEquals(List.of(PrintCodes.NOTE_PLACE), printed.diagnostics().stream().map(Diagnostic::code)
                    .toList(), place.toString());
        }
    }

    // every place of a model a note can be at
    static List<Place> places(Specification model) {
        List<Place> places = new ArrayList<>();
        places.add(Place.specification());
        places.add(Place.topic());
        model.parameters().keySet().forEach(name -> places.add(Place.parameter(name)));
        if (model.source() != null) {
            places.add(Place.source());
        }
        for (Login login : model.logins()) {
            places.add(Place.login(login.id()));
        }
        for (Function function : model.functions().values()) {
            StepAddress at = StepAddress.of(function.id());
            places.add(Place.at(at));
            switch (function) {
                case Request request -> {
                    lines(at, request.login(), request.headers(), places);
                    steps(at, request.steps(), places);
                }
                case Feed feed -> {
                    lines(at, feed.login(), feed.headers(), places);
                    places.add(Place.at(at.part("start")));
                    places.add(Place.at(at.part("next")));
                    if (feed.stop() != null) {
                        places.add(Place.at(at.part("stop")));
                    }
                    for (int i = 0; i < feed.carry().size(); i++) {
                        places.add(Place.at(at.part("carry").index(i)));
                    }
                    if (feed.restart() != null) {
                        places.add(Place.at(at.part("restart")));
                    }
                    steps(at, feed.steps(), places);
                }
                default -> {
                    // a crawl, a journey or a connector: the function alone
                }
            }
        }
        return places;
    }

    private static void lines(StepAddress at, String login, Map<String, List<Value>> headers, List<Place> places) {
        if (login != null) {
            places.add(Place.at(at.part("login")));
        }
        headers.forEach((name, values) -> {
            for (int i = 0; i < values.size(); i++) {
                places.add(Place.at(at.part("headers").key(name).index(i)));
            }
        });
    }

    private static void steps(StepAddress parent, List<Step> steps, List<Place> places) {
        for (int i = 0; i < steps.size(); i++) {
            StepAddress at = parent.step("steps", i);
            places.add(Place.at(at));
            switch (steps.get(i)) {
                case Items items -> steps(at, items.steps(), places);
                case Each each -> steps(at, each.steps(), places);
                default -> {
                    // a step with no steps of its own
                }
            }
        }
    }
}
