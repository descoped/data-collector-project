package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.Line;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import static io.descoped.dc.dsl.syntax.Line.OPEN;
import static io.descoped.dc.dsl.core.Printer.required;

/**
 * The printing of the statements of every connector: its function, and the lines of its words, each with its pieces
 * in the order they were written. A comma and a {@code )} stand right after the token before them, and the token after
 * a {@code (} right after it; every other piece stands one space after the one before. The {@code auth} line a
 * connector takes is printed by {@code auth}.
 */
final class ConnectorPrinting implements FeaturePrinting {

    /** Prints the statements of the connectors. */
    ConnectorPrinting() {
    }

    @Override
    public boolean print(Statement statement, Printer printer) {
        switch (statement) {
            case ConnectorFunction function -> {
                Name name = required(function.name(), "the name of a connector's function");
                printer.open(function.trivia(), new Line().name(function.feature()).name(name).word(OPEN));
                printer.block(function.trivia(), function.lines(), function.close());
            }
            case WordLine line -> {
                Line text = new Line().name(line.word());
                line.pieces().forEach(piece -> piece(text, piece));
                if (line.block() == null) {
                    printer.line(line.trivia(), text);
                } else {
                    printer.open(line.trivia(), text.word(OPEN));
                    printer.block(line.trivia(), line.block().lines(), line.block().close());
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // a piece on the line
    private static void piece(Line line, Piece piece) {
        switch (piece) {
            case Piece.Keyword(_, var word) -> line.word(word);
            case Piece.Sign(_, var sign) -> {
                // '(' and ')' hug what they hold and '(' the word before it, as a call is written; ',' its left
                if (sign.equals("=")) {
                    line.word(sign);
                } else {
                    line.tight(sign);
                }
                if (sign.equals("(")) {
                    line.join();
                }
            }
            case Piece.Filled(_, var value) -> {
                switch (value) {
                    case Name name -> line.name(name);
                    case DurationLiteral duration -> line.word(duration.written());
                    case Value written -> line.value(written);
                    default -> throw new IllegalArgumentException("a slot of a connector filled with "
                            + value.getClass().getSimpleName());
                }
            }
        }
    }
}
