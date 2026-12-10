package io.descoped.dc.dsl;

import io.descoped.dc.dsl.core.Lexer;
import io.descoped.dc.dsl.core.Reporter;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.syntax.Comment;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The layout of the formatted text does not depend on the layout of the input. Each of the documents, and the file
 * with a comment in every place, has its layout damaged, seeded, and must format to the document (to its golden
 * formatted text for the file with every place): every token on one line, every token on a line of its own, or a
 * random mix of spaces, tabs, line ends and indentation; with <code>\n</code> or <code>\r\n</code> line ends.
 * <p>
 * The damage keeps what the formatter keeps: each comment stays on a line of its own or at the end of its token's
 * line, and where the document has a blank line the damaged text has one or more (up to five), where it has none
 * the damaged text has none.
 */
class LayoutTest {

    private static final long SEED = 20261204L;
    private static final int VARIANTS = 3;

    /** How the space between two tokens is damaged. */
    enum Mode {
        ONE_LINE, TOKEN_PER_LINE, RANDOM
    }

    @TestFactory
    Stream<DynamicTest> aDamagedLayoutFormatsToTheDocument() {
        List<Path> files = new ArrayList<>(DocumentsTest.documents());
        files.add(Texts.RESOURCES.resolve("comments/every-place.dc"));
        Random random = new Random(SEED);
        List<DynamicTest> tests = new ArrayList<>();
        for (Path file : files) {
            String name = Texts.name(file);
            String text = Texts.read(file);
            String expected = name.equals("every-place")
                    ? Texts.read(Texts.RESOURCES.resolve("formatting/output/every-place.dc")) : text;
            for (Mode mode : Mode.values()) {
                for (String lineEnd : List.of("\n", "\r\n")) {
                    for (int variant = 0; variant < VARIANTS; variant++) {
                        String damaged = damage(text, new Random(random.nextLong()), mode, lineEnd);
                        tests.add(DynamicTest.dynamicTest(name + " " + mode + " " + lineEnd.length() + " " + variant,
                                () -> assertEquals(expected, FormatterTest.format(damaged))));
                    }
                }
            }
        }
        return tests.stream();
    }

    @Test
    void theDamageChangesTheLayout() {
        String text = Texts.read(Texts.PAGE_TEST);
        for (Mode mode : Mode.values()) {
            String damaged = damage(text, new Random(SEED), mode, "\r\n");
            assertNotEquals(text, damaged);
            assertEquals(FormatCheck.tokens(text), FormatCheck.tokens(damaged));
        }
    }

    /** The text with the same tokens and comments in another layout. */
    static String damage(String text, Random random, Mode mode, String lineEnd) {
        Damage damage = new Damage(random, mode, lineEnd);
        Lexer lexer = new Lexer(text, new Reporter("damage.dc"));
        for (Token token = lexer.next(); ; token = lexer.next()) {
            for (Comment comment : token.leading().comments()) {
                damage.ownLine(comment);
            }
            if (token.is(Token.Kind.END)) {
                return damage.end();
            }
            damage.token(token, token.leading().blankLines() > 0);
        }
    }

    private static final class Damage {
        private final StringBuilder out = new StringBuilder();
        private final Random random;
        private final Mode mode;
        private final String lineEnd;
        private boolean lineStart = true;

        Damage(Random random, Mode mode, String lineEnd) {
            this.random = random;
            this.mode = mode;
            this.lineEnd = lineEnd;
        }

        void ownLine(Comment comment) {
            if (!lineStart) {
                newLine();
            }
            if (comment.blankLinesBefore() > 0) {
                blankLines();
            }
            indentation();
            out.append(comment.text());
            newLine();
        }

        void token(Token token, boolean blankBefore) {
            if (blankBefore) {
                if (!lineStart) {
                    newLine();
                }
                blankLines();
            } else if (!lineStart) {
                gap();
            }
            if (lineStart) {
                indentation();
            }
            out.append(token.text());
            lineStart = false;
            if (token.trailing() != null) {
                out.append(random.nextBoolean() ? " " : "\t").append(token.trailing().text());
                newLine();
            }
        }

        String end() {
            if (!lineStart) {
                newLine();
            }
            out.append(lineEnd.repeat(random.nextInt(3)));
            return out.toString();
        }

        private void gap() {
            switch (mode) {
                case ONE_LINE -> out.append(' ');
                case TOKEN_PER_LINE -> newLine();
                case RANDOM -> {
                    if (random.nextInt(3) == 0) {
                        newLine();
                    } else {
                        out.append(random.nextBoolean() ? " " : "\t").append(" ".repeat(random.nextInt(3)));
                    }
                }
            }
        }

        // between one and five blank lines, some with white space on them
        private void blankLines() {
            int lines = 1 + random.nextInt(5);
            for (int i = 0; i < lines; i++) {
                out.append(random.nextBoolean() ? "" : " \t");
                newLine();
            }
        }

        private void indentation() {
            if (mode != Mode.ONE_LINE) {
                for (int i = random.nextInt(6); i > 0; i--) {
                    out.append(random.nextBoolean() ? ' ' : '\t');
                }
            }
        }

        private void newLine() {
            if (mode == Mode.RANDOM && random.nextBoolean()) {
                out.append(' ');
            }
            out.append(lineEnd);
            lineStart = true;
        }
    }
}
