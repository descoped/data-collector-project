package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Collects the diagnostics of one parse: at most {@link #MAX_DIAGNOSTICS}, then one that says the
 * rest are not reported. After that it is full, and the parser stops. It also shows a word, a name, a number or a
 * sign in a message: at most {@link #MAX_SHOWN} characters of it, with control characters written as their code.
 */
public final class Reporter {

    /**
     * The most mistakes reported for one text, before the one that says the rest are not reported.
     */
    public static final int MAX_DIAGNOSTICS = 100;

    public static final int MAX_SHOWN = 40;

    private final String file;
    private final List<SyntaxDiagnostic> diagnostics = new ArrayList<>();
    private SyntaxDiagnostic tooMany;
    private int attempts;

    public Reporter(String file) {
        this.file = file;
    }

    public void error(String code, int start, int end, int line, int column, String message) {
        attempts++;
        if (tooMany != null) {
            return;
        }
        if (diagnostics.size() == MAX_DIAGNOSTICS) {
            tooMany = diagnostic(SyntaxCodes.TOO_MANY_MISTAKES, start, end, line, column, "more than "
                    + MAX_DIAGNOSTICS + " mistakes: the rest are not reported");
            return;
        }
        diagnostics.add(diagnostic(code, start, end, line, column, message));
    }

    private SyntaxDiagnostic diagnostic(String code, int start, int end, int line, int column, String message) {
        return new SyntaxDiagnostic(code, file, new Span(start, end, line, column), message);
    }

    /** Whether the limit is reached: nothing more is reported, and the parse ends. */
    public boolean full() {
        return tooMany != null;
    }

    /** How many diagnostics were reported, also those over the limit: a token is broken when it made one. */
    public int attempts() {
        return attempts;
    }

    /** The diagnostics in the order of the text, and the last one when there were too many. */
    public List<SyntaxDiagnostic> diagnostics() {
        List<SyntaxDiagnostic> sorted = new ArrayList<>(diagnostics);
        sorted.sort(Comparator.comparingInt(diagnostic -> diagnostic.span().start()));
        if (tooMany != null) {
            sorted.add(tooMany);
        }
        return sorted;
    }

    /** A word, a name, a number or a sign as a message shows it. */
    public static String shown(String text) {
        StringBuilder shown = new StringBuilder();
        int count = 0;
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            if (count == MAX_SHOWN) {
                return shown.append("...").toString();
            }
            shown.append(character(text.codePointAt(i)));
            count++;
        }
        return shown.toString();
    }

    /**
     * One character as a message shows it: itself, or its code (<code>U+0007</code>) when it is a control, a space
     * other than the plain one, a format character, a lone surrogate, or a character with no meaning.
     */
    public static String character(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.UNASSIGNED,
                 Character.PRIVATE_USE, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                 Character.SPACE_SEPARATOR -> String.format("U+%04X", codePoint);
            default -> Character.toString(codePoint);
        };
    }
}
