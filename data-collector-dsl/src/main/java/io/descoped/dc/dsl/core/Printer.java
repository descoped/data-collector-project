package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Line;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Uses;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Prints a syntax tree in the layout of {@code SpecificationFormatter}. Each statement is first built as its line
 * ({@link Line}), which counts its tokens as the parser does, so that the comment anchored to the <code>{</code> of a
 * block is known; then the comments and blank lines before it are printed, the line, and the content of its block.
 * <p>
 * The printer prints the core's statements: the specification, its {@code uses} line, the topic and the parameters.
 * Every other statement is printed by the {@link FeaturePrinting} of the feature that owns it, which asks the printer
 * for the layout of lines and blocks.
 */
public final class Printer {

    /** The most items and each blocks that can be nested in one another. */
    private static final int MAX_NESTING = Parser.MAX_NESTING;

    private final List<FeaturePrinting> features;
    private final StringBuilder out = new StringBuilder();
    private int level;
    private int nesting;

    private Printer(List<FeaturePrinting> features) {
        this.features = features;
    }

    /**
     * Prints a syntax tree.
     *
     * @param file     the tree
     * @param features the printing of each feature the tree may have statements of
     * @return the text
     * @throws IllegalArgumentException if the tree lacks a part the grammar requires, or nests items and each blocks
     *                                  deeper than the parser allows
     */
    public static String print(SpecificationFile file, List<FeaturePrinting> features) {
        Printer printer = new Printer(List.copyOf(features));
        printer.file(file);
        return printer.out.toString();
    }

    // ---- the file, blank lines and comments

    private void file(SpecificationFile file) {
        Specification specification = required(file.specification(), "the specification");
        before(specification.trivia().leading(), false, false, true);
        specification(specification);
        before(file.end(), true, false, false);
    }

    /**
     * The comments on lines of their own before a statement or a closing brace, and the blank lines among them: one
     * where the author wrote one or more, but never at the start of the file or of a block, nor before a closing
     * brace.
     *
     * @param lineBefore      whether a line of the same block, or of the file, stands before
     * @param blankForced     whether a blank line comes first in any case
     * @param beforeStatement whether a statement follows, rather than a closing brace or the end of the file
     */
    private void before(Leading leading, boolean lineBefore, boolean blankForced, boolean beforeStatement) {
        boolean blank = blankForced;
        boolean afterLine = lineBefore;
        for (Comment comment : leading.comments()) {
            if (blank || (afterLine && comment.blankLinesBefore() > 0)) {
                out.append('\n');
            }
            commentLine(comment);
            blank = false;
            afterLine = true;
        }
        if (beforeStatement && (blank || (afterLine && leading.blankLines() > 0))) {
            out.append('\n');
        }
    }

    private void commentLine(Comment comment) {
        indent();
        out.append(text(comment)).append('\n');
    }

    private static String text(Comment comment) {
        return comment.text().stripTrailing();
    }

    private void indent() {
        out.append(Line.INDENT.repeat(level));
    }

    /**
     * The level of the statement being printed: 0 for the specification, one more in each block.
     *
     * @return the level
     */
    public int level() {
        return level;
    }

    // ---- statements

    /**
     * A statement on its line: every comment between its tokens goes on a line of its own before it.
     *
     * @param trivia the statement's comments
     * @param line   the line
     */
    public void line(Trivia trivia, Line line) {
        for (InnerComment inner : trivia.inner()) {
            commentLine(inner.comment());
        }
        indent();
        out.append(line.text());
        lineEnd(trivia);
    }

    /**
     * The line that opens a block, ending with its <code>{</code>: a comment after the <code>{</code> stays at the
     * end of the line, and every other comment between its tokens goes on a line of its own before it.
     *
     * @param trivia the statement's comments
     * @param line   the line
     */
    public void open(Trivia trivia, Line line) {
        List<InnerComment> inner = trivia.inner();
        boolean afterBrace = !inner.isEmpty() && inner.getLast().afterToken() == line.tokens() - 1;
        int moved = afterBrace ? inner.size() - 1 : inner.size();
        for (int i = 0; i < moved; i++) {
            commentLine(inner.get(i).comment());
        }
        indent();
        out.append(line.text());
        if (afterBrace) {
            out.append(' ').append(text(inner.getLast().comment()));
        }
        out.append('\n');
    }

    /**
     * The content of a block, the comments before its <code>}</code>, and the <code>}</code>.
     *
     * @param trivia     the comments of the statement that opened the block
     * @param statements the statements of the block
     * @param close      the comments before the <code>}</code>
     */
    public void block(Trivia trivia, List<? extends Statement> statements, Leading close) {
        level++;
        int[] widths = varWidths(statements);
        for (int i = 0; i < statements.size(); i++) {
            Statement statement = statements.get(i);
            before(statement.trivia().leading(), i > 0, i > 0 && statement instanceof Function, true);
            statement(statement, widths[i]);
        }
        before(close, !statements.isEmpty(), false, false);
        level--;
        indent();
        out.append('}');
        lineEnd(trivia);
    }

    private void lineEnd(Trivia trivia) {
        if (trivia.lineEnd() != null) {
            out.append(' ').append(text(trivia.lineEnd()));
        }
        out.append('\n');
    }

    /**
     * The width of the name of each <code>parameter</code> line, the longest name in its run: the
     * <code>parameter</code> lines that follow one another with no blank line and no comment line between them. 0 for
     * the other statements.
     */
    private static int[] varWidths(List<? extends Statement> statements) {
        int[] widths = new int[statements.size()];
        int start = 0;
        while (start < statements.size()) {
            int end = start + 1;
            if (statements.get(start) instanceof Parameter first) {
                int width = first.name().text().length();
                while (end < statements.size() && statements.get(end) instanceof Parameter next
                        && !startsRun(next)) {
                    width = Math.max(width, next.name().text().length());
                    end++;
                }
                Arrays.fill(widths, start, end, width);
            }
            start = end;
        }
        return widths;
    }

    private static boolean startsRun(Parameter parameter) {
        Trivia trivia = parameter.trivia();
        return trivia.leading().blankLines() > 0 || !trivia.leading().comments().isEmpty() || !trivia.inner().isEmpty();
    }

    /**
     * Prints a statement: the core's own, or by the printing of the feature that owns it.
     *
     * @param statement the statement
     * @param width     the width of the name of a parameter, which a run of them pads to
     */
    public void statement(Statement statement, int width) {
        switch (statement) {
            case Specification specification -> specification(specification);
            case Uses uses -> uses(uses);
            case Topic topic -> line(topic.trivia(), new Line().word("topic").word(topic.topic().written()));
            case Parameter parameter -> line(parameter.trivia(), new Line().word("parameter")
                    .padded(parameter.name().text(), width).word(Line.EQUALS).value(parameter.value()));
            default -> {
                for (FeaturePrinting feature : features) {
                    if (feature.print(statement, this)) {
                        return;
                    }
                }
                throw new IllegalStateException("no feature prints " + statement);
            }
        }
    }

    private void specification(Specification specification) {
        StringLiteral name = required(specification.name(), "the name of the specification");
        open(specification.trivia(), new Line().word("specification").name(specification.id())
                .word(name.written()).word(Line.OPEN));
        List<Statement> statements = new ArrayList<>();
        statements.add(required(specification.uses(), "the uses line"));
        statements.addAll(specification.headers());
        statements.addAll(specification.functions());
        block(specification.trivia(), statements, specification.close());
    }

    private void uses(Uses uses) {
        Line line = new Line().word("uses");
        List<FeatureUse> features = required(uses.features().isEmpty() ? null : uses.features(), "a feature");
        for (int i = 0; i < features.size(); i++) {
            String version = features.get(i).version().written();
            int dot = version.indexOf('.');
            line.name(features.get(i).feature());
            if (dot < 0) {
                line.word(version);
            } else {
                line.word(version.substring(0, dot)).tight(".").tight(version.substring(dot + 1));
            }
            if (i < features.size() - 1) {
                line.tight(Line.COMMA);
            }
        }
        line(uses.trivia(), line);
    }

    /**
     * Enters an items or each block: one level of nesting deeper.
     *
     * @throws IllegalArgumentException if that nests the blocks deeper than the parser allows
     */
    public void deeper() {
        if (++nesting > MAX_NESTING) {
            throw new IllegalArgumentException("the tree nests items and each blocks deeper than " + MAX_NESTING);
        }
    }

    /**
     * Leaves an items or each block.
     */
    public void shallower() {
        nesting--;
    }

    /**
     * A part of a statement that a tree without mistakes has.
     *
     * @param part the part
     * @param what what it is, for the message
     * @param <T>  its type
     * @return the part
     * @throws IllegalArgumentException if it is missing
     */
    public static <T> T required(T part, String what) {
        if (part == null) {
            throw new IllegalArgumentException("the tree lacks " + what + ": only a tree without mistakes is printed");
        }
        return part;
    }
}
