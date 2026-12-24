package io.descoped.dc.dsl.model.connector;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.connector.ConnectorBlock;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.connector.Piece;
import io.descoped.dc.dsl.connector.WordLine;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.api.RequestLineWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.SyntaxNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The function of a connector, the mirror of {@link ConnectorReader}: each line written by its word's parts, its
 * keywords and signs as they are, its slots from its fields, an option or an alternative when its keyword or sign is a
 * mark of the line (the alternative of a slot otherwise), and the lines of the block it opens. A connector the
 * language does not have, a line that is not a word of its block, a field, a mark or a block of lines the word's parts
 * do not have, a slot without its field, and lines that break the rules of their block (a required word left out, a
 * word that stands once written twice, the order of the sections, a word with one it excludes, none of the group the
 * block has one of) are reported ({@link PrintCodes#NOT_IN_GRAMMAR}).
 */
public final class ConnectorWriter {

    private static final String LINES = "lines";

    private final Printing printing;
    private final Language language;

    private ConnectorWriter(Printing printing) {
        this.printing = printing;
        this.language = printing.language();
    }

    /**
     * The function of a connector as the text writes it.
     *
     * @param printing  the printing
     * @param connector the connector
     * @return the function
     */
    public static ConnectorFunction connector(Printing printing, Connector connector) {
        StepAddress at = StepAddress.of(connector.id());
        Name name = printing.name(connector.id(), at, "id", "the function");
        Name featureName = printing.name(connector.feature(), at, "feature", "the connector");
        Feature feature = printing.language().feature(connector.feature());
        if (feature == null || feature.kind() != Feature.Kind.CONNECTOR) {
            printing.report(PrintCodes.NOT_IN_GRAMMAR, at, "feature", "the language has no connector "
                    + Printing.shown(connector.feature()) + ", whose keywords the function uses");
            return new ConnectorFunction(Printing.NO_SPAN, Printing.NO_TRIVIA, featureName, name, List.of(),
                    Leading.NONE);
        }
        printing.uses(feature.name(), () -> at, "feature");
        ConnectorWriter writer = new ConnectorWriter(printing);
        List<ConnectorLine> lines = writer.block(feature.name(), connector.lines(), at, connector.login());
        return new ConnectorFunction(Printing.NO_SPAN, printing.trivia(at), featureName, name, lines,
                Leading.NONE);
    }

    // the lines of a block, and the login of the function's block, checked against the block's rules
    private List<ConnectorLine> block(String block, List<Line> lines, StepAddress at, String login) {
        List<ConnectorLine> written = new ArrayList<>();
        Map<String, Word> seen = new HashMap<>();
        Word auth = login == null ? null : login(block, at);
        int last = 0;
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            StepAddress lineAt = at.step(LINES, i);
            Word word = language.word(block, line.word());
            if (word == null || language.owner(word).kind() != Feature.Kind.CONNECTOR) {
                notInGrammar(lineAt, "word", "the line " + Printing.shown(line.word()) + " is not a keyword of "
                        + noun(block));
                continue;
            }
            if (auth != null && word.order() > auth.order() && !seen.containsKey(auth.word())) {
                written.add(authLine(login, at));
                seen.put(auth.word(), auth);
            }
            if (word.order() < last) {
                notInGrammar(lineAt, "word", "the line " + word.word() + " appears after a line of a later section of "
                        + noun(block));
            }
            last = Math.max(last, word.order());
            if (seen.containsKey(word.word()) && !word.repeats()) {
                notInGrammar(lineAt, "word", "the line " + word.word() + " appears twice in " + noun(block)
                        + ", which has it once");
            }
            excluded(block, word, seen.values(), lineAt);
            seen.put(word.word(), word);
            written.add(line(line, word, lineAt));
        }
        if (auth != null && !seen.containsKey(auth.word())) {
            written.add(authLine(login, at));
            seen.put(auth.word(), auth);
        }
        required(block, at, seen);
        return written;
    }

    // a line that stands beside one that excludes it, or that it excludes
    private void excluded(String block, Word word, Collection<Word> seen, StepAddress lineAt) {
        for (Word other : seen) {
            if (word.excludes().contains(other.word()) || other.excludes().contains(word.word())) {
                notInGrammar(lineAt, "word", "the line " + word.word() + " appears with " + other.word()
                        + " in " + noun(block) + ", which excludes it");
            }
        }
    }

    // the lines a block must have, and the group it must have one line of
    private void required(String block, StepAddress at, Map<String, Word> seen) {
        Block table = language.block(block);
        for (Word word : language.words(block)) {
            if (word.required() && !seen.containsKey(word.word())) {
                notInGrammar(at, LINES, noun(block) + " has no line " + word.word() + ", which it must have");
            }
        }
        if (table.atLeastOne() != null
                && seen.values().stream().noneMatch(word -> table.atLeastOne().equals(word.group()))) {
            notInGrammar(at, LINES, noun(block) + " has no line of the group " + table.atLeastOne()
                    + ", which it must have one of");
        }
    }

    // the auth line a connector's function block takes, or null when it takes none
    private Word login(String block, StepAddress at) {
        Word auth = language.word(block, AuthFeature.AUTH);
        if (auth == null || !language.owner(auth).name().equals(AuthFeature.NAME)) {
            notInGrammar(at, "login", noun(block) + " takes no login, and the connector has one");
            return null;
        }
        return auth;
    }

    private RequestAuth authLine(String login, StepAddress at) {
        printing.uses(AuthFeature.NAME, () -> at, "login");
        return new RequestAuth(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(login, at, "login", "the login"));
    }

    private WordLine line(Line line, Word word, StepAddress at) {
        Pieces pieces = new Pieces(line, at);
        pieces.parts(word.follows());
        pieces.finish(word);
        ConnectorBlock block = null;
        if (pieces.opens != null) {
            block = new ConnectorBlock(block(pieces.opens, line.lines(), at, null), Leading.NONE);
        } else if (!line.lines().isEmpty()) {
            notInGrammar(at, LINES, "the line " + word.word() + " has lines of a block, and opens none");
        }
        return new WordLine(Printing.NO_SPAN, Printing.NO_TRIVIA, new Name(Printing.NO_SPAN, word.word()),
                pieces.out, block);
    }

    private String noun(String block) {
        Block table = language.block(block);
        return table == null ? "the block " + block : table.noun();
    }

    private void notInGrammar(StepAddress at, String field, String message) {
        printing.report(PrintCodes.NOT_IN_GRAMMAR, at, field, message);
    }

    /** The pieces of one line, written in the order of its word's parts from its fields and marks. */
    private final class Pieces {
        private final Line line;
        private final StepAddress at;
        private final Map<String, Integer> used = new HashMap<>();
        private final Set<String> marks = new HashSet<>();
        private final Set<String> slots = new LinkedHashSet<>();
        private final List<Piece> out = new ArrayList<>();
        private String opens;

        Pieces(Line line, StepAddress at) {
            this.line = line;
            this.at = at;
        }

        void parts(List<Part> parts) {
            for (Part part : parts) {
                switch (part) {
                    case Part.Keyword(var word) -> out.add(new Piece.Keyword(Printing.NO_SPAN, word));
                    case Part.Sign(var sign) -> out.add(new Piece.Sign(Printing.NO_SPAN, sign));
                    case Part.Slot slot -> slot(slot);
                    case Part.Option(var inner) -> {
                        String mark = mark(inner.getFirst());
                        if (line.has(mark)) {
                            marks.add(mark);
                            parts(inner);
                        }
                    }
                    case Part.Choice(var choices) -> {
                        List<Part> chosen = choice(choices);
                        if (chosen != null) {
                            parts(chosen);
                        }
                    }
                    case Part.Repeat(var inner, var separator) -> repeat(inner, separator);
                    case Part.Opens(var block) -> opens = block;
                }
            }
        }

        // the alternative whose keyword is a mark of the line, else the one of a slot
        private List<Part> choice(List<List<Part>> choices) {
            List<Part> bySlot = null;
            List<String> keywords = new ArrayList<>();
            for (List<Part> choice : choices) {
                if (choice.getFirst() instanceof Part.Keyword(var keyword)) {
                    keywords.add(keyword);
                    if (line.has(keyword)) {
                        marks.add(keyword);
                        return choice;
                    }
                } else {
                    bySlot = choice;
                }
            }
            if (bySlot == null) {
                notInGrammar(at, "marks", "the line " + line.word() + " has none of " + String.join(", ", keywords)
                        + ", one of which it must have");
            }
            return bySlot;
        }

        // a repeat, once for each field of its first slot that is left
        private void repeat(List<Part> inner, String separator) {
            String first = inner.stream().filter(Part.Slot.class::isInstance).map(Part.Slot.class::cast)
                    .findFirst().map(Part.Slot::name).orElseThrow();
            int times = line.fields(first).size() - used.getOrDefault(first, 0);
            if (times < 1) {
                notInGrammar(at, first, "the line " + line.word() + " has no " + first + ", which it must have at"
                        + " least");
                times = 1;
            }
            for (int i = 0; i < times; i++) {
                if (i > 0) {
                    out.add(new Piece.Sign(Printing.NO_SPAN, separator));
                }
                parts(inner);
            }
        }

        private void slot(Part.Slot slot) {
            String name = slot.name();
            slots.add(name);
            List<Field> fields = line.fields(name);
            int index = used.merge(name, 1, Integer::sum) - 1;
            String what = "the " + slot.role() + " of the line " + line.word();
            if (index >= fields.size()) {
                notInGrammar(at, name, what + " is missing, and the line requires it");
                out.add(new Piece.Filled(name, Printing.STAND_IN_NAME));
                return;
            }
            out.add(new Piece.Filled(name, value(slot, fields.get(index), what)));
        }

        private SyntaxNode value(Part.Slot slot, Field field, String what) {
            String name = slot.name();
            SyntaxNode written = switch (slot.kind()) {
                case "name" -> field instanceof Field.Name(var text) ? printing.name(text, at, name, what) : null;
                case "data-name" -> field instanceof Field.Name(var text) ? printing.stringOrName(text, at, name, what)
                        : null;
                case "string" -> field instanceof Field.Text(Template template)
                        ? ValueWriter.template(printing, template, at, name, what) : null;
                case "value" -> field instanceof Field.Text(var value)
                        ? ValueWriter.value(printing, value, at, name, what) : null;
                case "number" -> field instanceof Field.Number(var number) ? Printing.integer(number) : null;
                case "duration" -> field instanceof Field.Time(var duration)
                        ? RequestLineWriter.duration(printing, duration, at, name, what) : null;
                case AuthFeature.LOGIN_SLOT -> field instanceof Field.Login(var login) ? login(login, name, what)
                        : null;
                default -> null;
            };
            if (written == null) {
                notInGrammar(at, name, what + " contains a " + field.getClass().getSimpleName().toLowerCase()
                        + ", and the slot takes a " + slot.kind());
                return Printing.STAND_IN_NAME;
            }
            return written;
        }

        // the name of a login, which the text writes with auth on its uses line
        private SyntaxNode login(String login, String slot, String what) {
            printing.uses(AuthFeature.NAME, () -> at.part(slot), slot);
            return printing.name(login, at, slot, what);
        }

        // what the word's parts did not write: a field, a slot or a mark of the line that is not in them
        void finish(Word word) {
            line.fields().forEach((slot, fields) -> {
                if (!slots.contains(slot)) {
                    notInGrammar(at, slot, "the line " + word.word() + " has a field " + Printing.shown(slot)
                            + ", which is no slot of it");
                } else if (used.getOrDefault(slot, 0) < fields.size()) {
                    notInGrammar(at, slot, "the line " + word.word() + " has more fields " + slot + " than it"
                            + " declares");
                }
            });
            for (String mark : line.marks()) {
                if (!marks.contains(mark)) {
                    notInGrammar(at, "marks", "the line " + word.word() + " has the mark " + Printing.shown(mark)
                            + ", which starts no option or alternative it declares");
                }
            }
        }
    }

    private static String mark(Part first) {
        return switch (first) {
            case Part.Keyword(var keyword) -> keyword;
            case Part.Sign(var sign) -> sign;
            default -> throw new IllegalStateException("an option that starts with " + first);
        };
    }
}
