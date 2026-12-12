package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Parser.Failure;
import io.descoped.dc.dsl.core.Parser.Sink;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.SyntaxNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The grammar of every connector: it reads a connector's words by their tables, so a plug-in brings words as data and
 * never code that parses. The function of a connector is its name, an id and its block; every other line is a word
 * of the connector followed by the parts its table gives ({@link Word#follows()}), each decided by the next token:
 * <ul>
 *     <li>a keyword is the word, and a sign the sign ({@code =}, {@code (} or {@code )});</li>
 *     <li>a slot is read by its kind: a name, a data name (a name or a string of plain text), a string, a whole
 *     number, a duration, a value, or the name of a login of {@code auth};</li>
 *     <li>an option is read when the next token is its first keyword or sign, and a choice takes the alternative
 *     whose first keyword is the next word, else the one that starts with a slot (or a repeat of one);</li>
 *     <li>a repeat is read again after each {@code ,};</li>
 *     <li>the block a word opens is read as every block of words is, by its table.</li>
 * </ul>
 * The language holds the tables to these rules ({@code Language}). What is written is kept as pieces in order, so the
 * printing gives it back as written.
 */
final class ConnectorGrammar implements Grammar {

    // what a slot of the kind value takes, after its role
    private static final String A_VALUE = " (a string, a whole number, true, false, setting '...', secret '...' or a"
            + " call)";
    private static final Map<String, Kind> SIGNS = Map.of("=", Kind.EQUALS, "(", Kind.OPEN_PAREN,
            ")", Kind.CLOSE_PAREN);

    private final Parser p;

    /**
     * The grammar of the connectors for a parser.
     *
     * @param parser the parser it reads through
     */
    ConnectorGrammar(Parser parser) {
        this.p = parser;
    }

    /** The statement a word of a connector starts: its function, or a line of one of its blocks. */
    @Override
    public Statement statement(Word word) {
        return word.in().equals(CoreFeature.SPECIFICATION) ? function(word) : line(word);
    }

    // the function of a connector: its word, its name and its block
    private ConnectorFunction function(Word word) {
        return p.statement((sink, first) -> {
            Name name = null;
            Token open;
            try {
                name = p.name("the name of the function after '" + word.word() + "'");
                open = p.openBlock(Parser.TO_OPEN + word.word());
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<ConnectorLine> lines = new ArrayList<>();
            p.wordLines(open, first, word.word(), Parser.named(word.word(), name),
                    line -> lines.add((ConnectorLine) line));
            Leading close = p.closeBlock(sink);
            return new ConnectorFunction(p.span(first), sink.trivia(), Parser.nameOf(first), name, lines, close);
        });
    }

    // a word and its parts, and the block it opens
    private WordLine line(Word word) {
        return p.statement((sink, first) -> {
            Reading reading = new Reading(sink, first);
            reading.parts(word.follows());
            return new WordLine(p.span(first), sink.trivia(), Parser.nameOf(first), reading.pieces, reading.block);
        });
    }

    /** The reading of one line: the pieces read so far, and the block it opened. */
    private final class Reading {
        private final Sink sink;
        private final Token first;
        private final List<Piece> pieces = new ArrayList<>();
        private ConnectorBlock block;

        Reading(Sink sink, Token first) {
            this.sink = sink;
            this.first = first;
        }

        void parts(List<Part> parts) {
            for (Part part : parts) {
                part(part);
            }
        }

        private void part(Part part) {
            switch (part) {
                case Part.Keyword(var word) -> {
                    Token token = p.peek();
                    p.expectWord(word, after());
                    pieces.add(new Piece.Keyword(token.span(), word));
                }
                case Part.Sign(var sign) -> {
                    Token token = p.expect(SIGNS.get(sign), "'" + sign + "' " + after());
                    pieces.add(new Piece.Sign(token.span(), sign));
                }
                case Part.Slot slot -> pieces.add(new Piece.Filled(slot.name(), slot(slot)));
                case Part.Option(var parts) when next(parts.getFirst()) -> parts(parts);
                case Part.Option _ -> {
                    // an option that does not start here is left out
                }
                case Part.Choice(var choices) -> parts(choice(choices));
                case Part.Repeat(var parts, var separator) -> {
                    parts(parts);
                    while (p.is(Kind.COMMA)) {
                        pieces.add(new Piece.Sign(p.advance().span(), separator));
                        parts(parts);
                    }
                }
                case Part.Opens(var name) -> opens(name);
            }
        }

        // what follows the token before, for a message: a string or a query is named by its kind
        private String after() {
            return "after " + Parser.describe(p.previous());
        }

        private SyntaxNode slot(Part.Slot slot) {
            String expected = slot.role() + " " + after();
            return switch (slot.kind()) {
                case "name" -> p.name(expected + " (a name)");
                case "data-name" -> p.stringOrName(expected + " (a name, or a string of plain text)");
                case "string" -> p.string(expected + " (a string)");
                case "number" -> p.number(expected + " (a whole number)");
                case "duration" -> p.expect(Kind.DURATION, expected + " (a duration, such as 15s)").value();
                case "value" -> p.value(expected + A_VALUE);
                case "login" -> p.name(expected + " (the name of a login)");
                default -> throw new IllegalStateException("a connector's slot of a kind the language refuses: "
                        + slot.kind());
            };
        }

        // whether the next token starts the parts: their first keyword or sign
        private boolean next(Part part) {
            return switch (part) {
                case Part.Keyword(var word) -> p.isWord(word);
                case Part.Sign(var sign) -> p.is(SIGNS.get(sign));
                default -> false;
            };
        }

        // the alternative whose first keyword is the next word, else the one that starts with a slot
        private List<Part> choice(List<List<Part>> choices) {
            List<Part> slot = null;
            List<String> words = new ArrayList<>();
            for (List<Part> choice : choices) {
                switch (choice.getFirst()) {
                    case Part.Keyword(var word) -> {
                        if (p.isWord(word)) {
                            return choice;
                        }
                        words.add("'" + word + "'");
                    }
                    case Part.Slot other -> {
                        slot = choice;
                        words.add(other.role());
                    }
                    case Part.Repeat(var inner, _) when inner.getFirst() instanceof Part.Slot other -> {
                        slot = choice;
                        words.add(other.role());
                    }
                    default -> throw new IllegalStateException("an alternative of a connector's choice that starts"
                            + " with neither a keyword nor a slot");
                }
            }
            if (slot != null) {
                return slot;
            }
            throw p.fail(String.join(" or ", words) + " " + after());
        }

        private void opens(String name) {
            Block opened = p.language().block(name);
            Token open = p.openBlock(Parser.TO_OPEN + opened.noun());
            List<ConnectorLine> lines = new ArrayList<>();
            p.wordLines(open, first, name, opened.noun(), line -> lines.add((ConnectorLine) line));
            block = new ConnectorBlock(lines, p.closeBlock(sink));
        }
    }
}
