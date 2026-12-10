package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.ApiPrinting;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Line;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Statement;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.dsl.core.Line.OPEN;

/**
 * The printing of the statements of {@code journey}: the journey and the steps in the browser. Its fetcher is
 * printed by {@code api}.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class JourneyPrinting implements FeaturePrinting {

    /** Prints the statements of {@code journey}. */
    public JourneyPrinting() {
    }

    @Override
    public boolean print(Statement statement, Printer printer) {
        switch (statement) {
            case Journey journey -> {
                // a journey a login of the authorization code grant goes through has no URL
                Line written = new Line().word("journey").name(journey.name());
                if (journey.url() != null) {
                    written.value(journey.url());
                }
                printer.open(journey.trivia(), written.word(OPEN));
                // the fetcher and the steps in the browser, then the steps on the page
                List<Statement> statements = new ArrayList<>(journey.lines());
                statements.addAll(journey.steps());
                printer.block(journey.trivia(), statements, journey.close());
            }
            case JourneyLine line -> {
                if (!journeyLine(line, printer)) {
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // the lines of a journey that are its own; false for the others
    private static boolean journeyLine(JourneyLine line, Printer printer) {
        switch (line) {
            case GoTo go -> printer.line(go.trivia(), new Line().word("go").word("to").value(go.url()));
            case TypeSecret type -> printer.line(type.trivia(), ApiPrinting.query(new Line().word("type"),
                    type.target()).word("from").value(type.secret()));
            case Click click -> printer.line(click.trivia(), ApiPrinting.query(new Line().word("click"),
                    click.target()));
            case SelectOption select -> printer.line(select.trivia(), ApiPrinting.query(new Line().word("select"),
                    select.target()).word("option").value(select.option()));
            case WaitFor wait -> {
                Line text = new Line().word("wait").word("for");
                if (wait.kind() == WaitKind.ELEMENT) {
                    ApiPrinting.query(text, wait.element());
                } else if (wait.kind() == WaitKind.REDIRECT) {
                    text.word(wait.kind().word());
                } else {
                    text.word(wait.kind().word()).value(wait.value());
                }
                printer.line(wait.trivia(), text.word("up").word("to").word(wait.upTo().written()));
            }
            default -> {
                return false;
            }
        }
        return true;
    }
}
