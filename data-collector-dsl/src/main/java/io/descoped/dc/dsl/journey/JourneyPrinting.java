package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.ApiLines;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Line;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.descoped.dc.dsl.core.Printer.required;
import static io.descoped.dc.dsl.syntax.Line.OPEN;

/**
 * The printing of the statements of {@code journey}: the journey, the steps in the browser, the requests of a journey
 * by requests and their waits. Its fetcher, the lines of its requests and their values are printed by {@code api}.
 */
final class JourneyPrinting implements FeaturePrinting {

    /** Prints the statements of {@code journey}. */
    JourneyPrinting() {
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
                return journeyLine(line, printer);
            }
            case AnswerWait wait -> printer.line(wait.trivia(), ApiLines.query(ApiLines.query(new Line()
                    .word("wait").word("for"), wait.left()).word(wait.comparison().sign()), wait.right())
                    .word(JourneyFeature.EVERY).word(wait.every().written()).word("up").word("to")
                    .word(wait.upTo().written()));
            default -> {
                return false;
            }
        }
        return true;
    }

    // the lines of a journey that are its own; false for the others
    private static boolean journeyLine(JourneyLine line, Printer printer) {
        switch (line) {
            case JourneyRequest request -> {
                Value url = required(request.url(), "the URL of a request");
                printer.open(request.trivia(), new Line().word(request.method().name().toLowerCase(Locale.ROOT))
                        .value(url).word(OPEN));
                List<Statement> statements = new ArrayList<>(request.lines());
                statements.addAll(request.steps());
                printer.block(request.trivia(), statements, request.close());
            }
            case GoTo go -> printer.line(go.trivia(), new Line().word("go").word("to").value(go.url()));
            case TypeSecret type -> printer.line(type.trivia(), ApiLines.query(new Line().word("type"),
                    type.target()).word("from").value(type.secret()));
            case Click click -> printer.line(click.trivia(), ApiLines.query(new Line().word("click"),
                    click.target()));
            case SelectOption select -> printer.line(select.trivia(), ApiLines.query(new Line().word("select"),
                    select.target()).word("option").value(select.option()));
            case WaitFor wait -> {
                Line text = new Line().word("wait").word("for");
                if (wait.kind() == WaitKind.ELEMENT) {
                    ApiLines.query(text, wait.element());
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
