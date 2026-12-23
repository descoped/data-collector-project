package io.descoped.dc.dsl.model.connector;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.connector.Piece;
import io.descoped.dc.dsl.connector.WordLine;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.SyntaxNode;
import io.descoped.dc.dsl.syntax.Value;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The function of a connector, read by the connector's tables into a tree of {@link Line}s. Its places, under the
 * function's {@code StepAddress.of(id)}: the <code>auth</code> line's name {@code .part("login")}; each other line of
 * its block {@code .step("lines", i)}, the lines of the block a line opens {@code .step("lines", j)} under it, and
 * what a line wrote in a slot {@code .part(slot).index(k)}, the value as written; a slot of the kind {@code login}
 * holds the name of a login ({@link Field.Login}). A name written as a blank string is
 * reported ({@link ModelCodes#BLANK_TEXT}), and so is a duration longer than the model holds
 * ({@link ModelCodes#OUT_OF_RANGE}).
 */
public final class ConnectorReader {

    private static final String LINES = "lines";

    private final Reading reading;

    private ConnectorReader(Reading reading) {
        this.reading = reading;
    }

    /**
     * The connector, whose own place and name the function reader has put at its address.
     *
     * @param reading   the reading
     * @param connector the function as the text wrote it
     * @param at        the function's address
     * @return the connector
     */
    public static Connector connector(Reading reading, ConnectorFunction connector, StepAddress at) {
        ConnectorReader reader = new ConnectorReader(reading);
        String feature = connector.feature().text();
        String login = null;
        List<Line> lines = new ArrayList<>();
        for (ConnectorLine line : connector.lines()) {
            switch (line) {
                case RequestAuth auth -> {
                    // the parser reads the auth line once
                    reading.put(at.part("login"), auth.name().span());
                    login = auth.name().text();
                }
                case WordLine written -> lines.add(reader.line(feature, written, at.step(LINES, lines.size())));
            }
        }
        return new Connector(connector.name().text(), feature, login, lines);
    }

    // a line of a block, by its word's parts, and the lines of the block it opens
    private Line line(String block, WordLine line, StepAddress at) {
        reading.put(at, line.span());
        // the parser reads a line of a block only by a word of the block
        Word word = reading.language().word(block, line.word().text());
        Walk walk = new Walk(line.pieces(), at);
        String opens = walk.parts(word.follows());
        List<Line> lines = new ArrayList<>();
        if (opens != null && line.block() != null) {
            for (ConnectorLine inner : line.block().lines()) {
                // a connector's own block takes no word of another feature
                lines.add(line(opens, (WordLine) inner, at.step(LINES, lines.size())));
            }
        }
        return new Line(line.word().text(), walk.fields, walk.marks, lines);
    }

    /** The pieces of one line, read in the order of the word's parts, as the grammar read them. */
    private final class Walk {
        private final List<Piece> pieces;
        private final StepAddress at;
        private final Map<String, List<Field>> fields = new LinkedHashMap<>();
        private final Set<String> marks = new LinkedHashSet<>();
        private int next;

        Walk(List<Piece> pieces, StepAddress at) {
            this.pieces = pieces;
            this.at = at;
        }

        // the parts, and the block the line opens, or null
        String parts(List<Part> parts) {
            String opens = null;
            for (Part part : parts) {
                switch (part) {
                    case Part.Keyword _, Part.Sign _ -> next++;
                    case Part.Slot slot -> slot(slot);
                    case Part.Option(var inner) -> {
                        if (starts(inner.getFirst())) {
                            mark(inner.getFirst());
                            parts(inner);
                        }
                    }
                    case Part.Choice(var choices) -> parts(choice(choices));
                    case Part.Repeat(var inner, var separator) -> {
                        parts(inner);
                        while (next < pieces.size() && pieces.get(next) instanceof Piece.Sign(_, var sign)
                                && sign.equals(separator)) {
                            next++;
                            parts(inner);
                        }
                    }
                    case Part.Opens(var block) -> opens = block;
                }
            }
            return opens;
        }

        // the alternative the grammar took: the one whose first keyword was written, else the one of a slot
        private List<Part> choice(List<List<Part>> choices) {
            List<Part> bySlot = null;
            for (List<Part> choice : choices) {
                if (choice.getFirst() instanceof Part.Keyword && starts(choice.getFirst())) {
                    mark(choice.getFirst());
                    return choice;
                }
                if (!(choice.getFirst() instanceof Part.Keyword)) {
                    bySlot = choice;
                }
            }
            // the parser takes an alternative of a choice, or reports the line
            return bySlot;
        }

        // whether the next piece is the keyword or the sign a part starts with
        private boolean starts(Part first) {
            if (next >= pieces.size()) {
                return false;
            }
            return switch (first) {
                case Part.Keyword(var word) -> pieces.get(next) instanceof Piece.Keyword(_, var written)
                        && written.equals(word);
                case Part.Sign(var sign) -> pieces.get(next) instanceof Piece.Sign(_, var written)
                        && written.equals(sign);
                default -> false;
            };
        }

        private void mark(Part first) {
            marks.add(switch (first) {
                case Part.Keyword(var word) -> word;
                case Part.Sign(var sign) -> sign;
                default -> throw new IllegalStateException("a mark of " + first);
            });
        }

        private void slot(Part.Slot slot) {
            // the parser fills every slot it reads
            SyntaxNode value = ((Piece.Filled) pieces.get(next++)).value();
            List<Field> written = fields.computeIfAbsent(slot.name(), name -> new ArrayList<>());
            StepAddress place = at.part(slot.name()).index(written.size());
            reading.put(place, value.span());
            written.add(field(slot, value));
        }

        private Field field(Part.Slot slot, SyntaxNode value) {
            String what = "the " + slot.role();
            return switch (value) {
                case Name name when slot.kind().equals(AuthFeature.LOGIN_SLOT) -> new Field.Login(name.text());
                case Name name -> new Field.Name(reading.stringOrName(name, what));
                case DurationLiteral duration -> new Field.Time(duration(duration, what));
                case IntegerLiteral number when slot.kind().equals("number") -> new Field.Number(number.value());
                case StringLiteral string when slot.kind().equals("string") ->
                        new Field.Text(ValueReader.template(reading, string));
                case Value written -> new Field.Text(ValueReader.value(reading, written));
                default -> throw new IllegalStateException("a slot of a connector filled with "
                        + value.getClass().getSimpleName());
            };
        }

        private Duration duration(DurationLiteral duration, String what) {
            long amount = duration.amount();
            long per = switch (duration.unit()) {
                case "m" -> 60;
                case "h" -> 3600;
                default -> 1;
            };
            if (amount > Long.MAX_VALUE / per) {
                reading.report(ModelCodes.OUT_OF_RANGE, duration.span(), what + " is a duration longer than the"
                        + " model can hold");
                return Duration.ZERO;
            }
            return "ms".equals(duration.unit()) ? Duration.ofMillis(amount) : Duration.ofSeconds(amount * per);
        }
    }
}
