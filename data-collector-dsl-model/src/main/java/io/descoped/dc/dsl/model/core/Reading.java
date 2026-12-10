package io.descoped.dc.dsl.model.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.SourcePlace;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The state of one reading of a text: the diagnostics found so far, the places of the source map, and the names of
 * the <code>next</code> steps of the function being read. The readers of the productions share it.
 * <p>
 * A reader that finds what the model cannot hold reports it and goes on with a value the model takes, so that it
 * finds the later mistakes too; a model built after a diagnostic is never given out.
 */
public final class Reading {

    // the name the model holds in place of a blank one; a model read with a diagnostic is never given out
    private static final String STAND_IN = "-";

    private final String file;
    private final Language language;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final Map<Object, SourcePlace> places = new LinkedHashMap<>();
    private final Set<String> functions = new LinkedHashSet<>();

    /**
     * A reading of a text in a language.
     *
     * @param file     the name of the file
     * @param language the language the text is read in, whose tables a connector's lines are read by
     */
    public Reading(String file, Language language) {
        this.file = file;
        this.language = language;
    }

    /**
     * The language the text is read in.
     *
     * @return the language
     */
    public Language language() {
        return language;
    }

    /** A syntax diagnostic as dc's diagnostic, with the same code, message and place. */
    public static Diagnostic diagnostic(SyntaxDiagnostic syntax) {
        Span span = syntax.span();
        return new Diagnostic(Diagnostic.Severity.ERROR, syntax.code(), null, null,
                new Diagnostic.Range(span.start(), span.end()), syntax.message(),
                new Diagnostic.Origin(syntax.file(), span.line(), span.column()));
    }

    public void report(String code, Span span, String message) {
        diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, code, null, null,
                new Diagnostic.Range(span.start(), span.end()), message,
                new Diagnostic.Origin(file, span.line(), span.column())));
    }

    /** The diagnostics, in the order of the text. */
    public List<Diagnostic> diagnostics() {
        List<Diagnostic> sorted = new ArrayList<>(diagnostics);
        sorted.sort(Comparator.comparingInt(diagnostic -> diagnostic.range().start()));
        return sorted;
    }

    /** The place of a node; the first place given for a key stays. */
    public void put(Object key, Span span) {
        places.putIfAbsent(key, new SourcePlace(file, span.line(), span.column(), span.start(), span.end()));
    }

    /** The place from the start of one node to the end of another. */
    public void put(Object key, Span from, Span to) {
        places.putIfAbsent(key, new SourcePlace(file, from.line(), from.column(), from.start(), to.end()));
    }

    /** A function of the text, whose steps the source map finds by their index path. */
    public void function(String functionId) {
        functions.add(functionId);
    }

    /**
     * The name of the file being read.
     *
     * @return the name
     */
    public String file() {
        return file;
    }

    /**
     * The places found so far, by their keys: a {@code StepAddress} or a key of the source map.
     *
     * @return the places
     */
    public Map<Object, SourcePlace> places() {
        return places;
    }

    /**
     * The ids of the functions found so far.
     *
     * @return the ids
     */
    public Set<String> functions() {
        return functions;
    }

    /**
     * Whether a name is the first of its kind in its scope; reports it with the code otherwise.
     *
     * @param seen the names of the scope so far, with their places
     * @param what what the name names, for the message ("the variable")
     */
    public boolean unique(Map<String, Span> seen, Name name, String code, String what) {
        Span first = seen.putIfAbsent(name.text(), name.span());
        if (first == null) {
            return true;
        }
        report(code, name.span(), what + " '" + shown(name.text()) + "' is written twice; the first is at "
                + at(first));
        return false;
    }

    /**
     * Whether a line is the first of its kind in its block; reports it as repeated otherwise.
     *
     * @param seen the words of the lines of the block so far, with their places
     * @param word the line's first word
     * @param span the line's place
     * @return whether it is the first
     */
    public boolean once(Map<String, Span> seen, String word, Span span) {
        // the parser refuses a second line of a word that stands once, so this keeps the first
        return seen.putIfAbsent(word, span) == null;
    }

    /**
     * The name of a header, a claim, a part or an entry of a store's state, which the text may write as a string: its
     * text, or a stand-in when it is blank, which the model does not hold as a name; reports it.
     *
     * @param what what the name names, for the message ("the name of the header")
     */
    public String stringOrName(Name name, String what) {
        if (!name.text().isBlank()) {
            return name.text();
        }
        report(ModelCodes.BLANK_TEXT, name.span(), what + " is blank");
        return STAND_IN;
    }

    /**
     * A name, a word or a number as a message shows it: at most 40 characters, with a character that does not show,
     * such as a control character, written as its code ({@code U+0009}).
     */
    public static String shown(String text) {
        return Printing.shown(text);
    }

    /** A block named by its kind and its name: "the request 'page'". */
    public static String block(String kind, Name name) {
        return "the " + kind + " '" + shown(name.text()) + "'";
    }

    public static String at(Span span) {
        return span.line() + ":" + span.column();
    }
}
