package io.descoped.dc.dsl.model.core;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.PrintNotes;
import io.descoped.dc.dsl.model.TextPlaces;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Tokens;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Uses;
import io.descoped.dc.dsl.syntax.VersionLiteral;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The state of one printing of a model: the diagnostics found so far. The writers of the productions share it, and
 * the leaves of the syntax tree they build.
 * <p>
 * A writer that finds what the text cannot say reports it and goes on with a stand-in, so that it finds the later
 * diagnostics too; a tree built after a diagnostic is never printed. A diagnostic has the address of the model's
 * record that holds the field, as {@link TextPlaces} names it ({@code null} for a field of the specification), and the field, the
 * record's component; it has no range and no place, since there is no text.
 */
public final class Printing {

    /** The span of every node built: the formatter reads none. */
    public static final Span NO_SPAN = new Span(0, 0, 1, 1);
    /** A statement without comments or blank lines. */
    public static final Trivia NO_TRIVIA = new Trivia(Leading.NONE, List.of(), null);
    public static final Name STAND_IN_NAME = new Name(NO_SPAN, "-");
    public static final StringLiteral STAND_IN_STRING = new StringLiteral(NO_SPAN, "\"\"", List.of());
    public static final RawLiteral STAND_IN_RAW = new RawLiteral(NO_SPAN, "''", "");

    // the most characters of a name that a message shows
    private static final int MAX_SHOWN = 40;
    private static final String NAME_RULE = " is not a name of the language: a name is an ASCII letter or '_', then"
            + " ASCII letters, digits, '_' and '-'";

    private final Language language;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    // the features the text uses, each with the place of its first use
    private final Map<String, StepAddress> used = new LinkedHashMap<>();
    private final Map<String, String> usedField = new LinkedHashMap<>();
    // the notes to print as comments, and the places of them the writers reached
    private final PrintNotes notes;
    private final Set<PrintNotes.Place> noted = new HashSet<>();

    /**
     * A printing of a model as a language reads it, without notes.
     *
     * @param language the language
     */
    public Printing(Language language) {
        this(language, PrintNotes.NONE);
    }

    /**
     * A printing of a model as a language reads it, with notes printed as comments before the statements at their
     * places. A line that cannot be a comment is reported at once.
     *
     * @param language the language
     * @param notes    the notes
     */
    public Printing(Language language, PrintNotes notes) {
        this.language = language;
        this.notes = notes;
        notes.lines().forEach((place, lines) -> {
            for (String line : lines) {
                if (!commentable(line)) {
                    report(PrintCodes.NOTE_LINE, null, "notes", "a note at " + shown(place.toString())
                            + " has a line end or another character that does not show; a note is lines of a"
                            + " comment");
                    return;
                }
            }
        });
    }

    /**
     * The trivia of the statement at a place: the notes at the place as comments on lines of their own before it, or
     * none.
     *
     * @param place       the place of the statement
     * @param blankBefore whether a blank line comes before the notes, when there are any
     * @return the trivia
     */
    public Trivia trivia(PrintNotes.Place place, boolean blankBefore) {
        List<String> lines = notes.at(place);
        if (lines.isEmpty()) {
            return NO_TRIVIA;
        }
        noted.add(place);
        List<Comment> comments = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            comments.add(new Comment(NO_SPAN, line.isEmpty() ? "//" : "// " + line,
                    i == 0 && blankBefore ? 1 : 0));
        }
        return new Trivia(new Leading(comments, 0), List.of(), null);
    }

    /**
     * The trivia of a statement at a place of a function, with no blank line before its notes.
     *
     * @param address the address of the statement
     * @return the trivia
     */
    public Trivia trivia(StepAddress address) {
        return trivia(PrintNotes.Place.at(address), false);
    }

    /**
     * Reports each place of the notes that no writer reached: a place the model does not have. Called once the tree is
     * built.
     */
    public void notesPrinted() {
        notes.lines().forEach((place, lines) -> {
            if (!lines.isEmpty() && !noted.contains(place)) {
                report(PrintCodes.NOTE_PLACE, null, "notes", "a note is at " + shown(place.toString())
                        + ", which the model does not have; a note is printed before a statement of the model");
            }
        });
    }

    // a line of a comment: a character that does not show, a line end among them, would end the comment or hide text
    private static boolean commentable(String line) {
        for (int i = 0; i < line.length(); i += Character.charCount(line.codePointAt(i))) {
            int codePoint = line.codePointAt(i);
            if (!shows(codePoint) && codePoint != ' ') {
                return false;
            }
        }
        return true;
    }

    /**
     * The language the model is printed in.
     *
     * @return the language
     */
    public Language language() {
        return language;
    }

    /**
     * Whether the language reads a text alone in a query as a name: a name of the language that is not a word of a
     * query term, a word that starts a statement, {@code true} or {@code false}.
     *
     * @param text the text
     * @return {@code true} when a query reads it as a name
     */
    public boolean isNameTerm(String text) {
        return Tokens.isName(text) && language.isNameTerm(text);
    }

    /**
     * A feature the text uses at a place: a query language, or a provider of a call. The place is found only for the
     * first use, since finding the place of a term deep in a pipeline takes as long as the pipeline.
     */
    public void uses(String feature, Supplier<StepAddress> address, String field) {
        if (!used.containsKey(feature)) {
            used.put(feature, address.get());
            usedField.put(feature, field);
        }
    }

    /**
     * The uses line of a model: each feature, with its version; what the text uses and the model does not name, and
     * the core named, are reported.
     */
    public Uses usesLine(Map<String, FeatureVersion> uses) {
        uses(ApiFeature.NAME, () -> null, "functions");
        used.forEach((feature, address) -> {
            if (!uses.containsKey(feature)) {
                report(PrintCodes.NOT_IN_USES, address, usedField.get(feature), "the model uses the feature "
                        + shown(feature) + ", which its uses does not name: the text names every feature it uses");
            }
        });
        List<FeatureUse> features = new ArrayList<>();
        uses.forEach((feature, version) -> {
            if (feature.equals(CoreFeature.NAME)) {
                report(PrintCodes.NOT_IN_USES, null, "uses", "the uses of the model names the core, which the text"
                        + " never names: every text is the core");
            }
            Name name = name(feature, null, "uses", "the feature");
            features.add(new FeatureUse(NO_SPAN, name, new VersionLiteral(NO_SPAN, version.written(),
                    version.major(), version.minor())));
        });
        return new Uses(NO_SPAN, NO_TRIVIA, features);
    }

    public void report(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }

    /** The diagnostics, in the order of the model. */
    public List<Diagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }

    /**
     * A name or an id as a name of the text, or a stand-in when it is not one.
     *
     * @param what what it names, for the message ("the variable")
     */
    public Name name(String text, StepAddress address, String field, String what) {
        if (Tokens.isName(text)) {
            return new Name(NO_SPAN, text);
        }
        report(PrintCodes.NOT_A_NAME, address, field, what + " '" + shown(text) + "'" + NAME_RULE);
        return STAND_IN_NAME;
    }

    /**
     * A name that another system reads (of a header, a claim, a part, an entry of a store's state): a word when it is
     * a name of the language, and otherwise a string; a stand-in when it holds a control character, which a name
     * written as a string cannot hold.
     *
     * @param what what it names, for the message ("the header")
     */
    public Name stringOrName(String text, StepAddress address, String field, String what) {
        Optional<Name> name = Tokens.name(text);
        if (name.isPresent()) {
            return name.get();
        }
        report(PrintCodes.NOT_A_NAME, address, field, what + " '" + shown(text) + "' cannot be written: a name"
                + " written as a string cannot be empty or hold a control character");
        return STAND_IN_NAME;
    }

    /** The names of a list field, each as a name of the text. */
    public List<Name> names(List<String> names, StepAddress address, String field, String what) {
        List<Name> written = new ArrayList<>(names.size());
        for (String name : names) {
            written.add(name(name, address, field, what));
        }
        return written;
    }

    public static IntegerLiteral integer(long value) {
        return new IntegerLiteral(NO_SPAN, Long.toString(value), value);
    }

    /** A thing named by its kind and its name: "the function 'page'". */
    public static String named(String kind, String name) {
        return "the " + kind + " '" + shown(name) + "'";
    }

    /**
     * A name as a message shows it: at most 40 characters, with a character that does not show, such as a line
     * break, written as its code ({@code U+000A}).
     */
    public static String shown(String text) {
        StringBuilder shown = new StringBuilder();
        int count = 0;
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            if (count == MAX_SHOWN) {
                return shown.append("...").toString();
            }
            int codePoint = text.codePointAt(i);
            if (shows(codePoint)) {
                shown.appendCodePoint(codePoint);
            } else {
                shown.append(String.format("U+%04X", codePoint));
            }
            count++;
        }
        return shown.toString();
    }

    // a control, a format character, a lone surrogate, a character with no meaning, and a space or a line separator
    // other than the plain space do not show
    private static boolean shows(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.UNASSIGNED,
                 Character.PRIVATE_USE, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false;
            case Character.SPACE_SEPARATOR -> codePoint == ' ';
            default -> true;
        };
    }
}
