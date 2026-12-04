package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.syntax.Comment;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The 15 documents of the language's design printed from their models: each document is read, its model printed,
 * and the text read again, which gives the same model. And the printed text is the document itself, once every
 * comment and every blank line of the document are taken away and the rest is formatted: the formatter puts back the
 * blank lines its layout always has, before the first function and between functions.
 * <p>
 * One document differs for a reason of its own: altinn3-test-spec writes <code>read-ahead 0</code>, which says what
 * a paginate without the line has, so the printer leaves it out; the test takes that line out of the document too,
 * and checks that the document has it.
 */
class PrintedDocumentsTest {

    // the lines of a document that say a model's default, which the printer leaves out
    private static final Map<String, String> DEFAULT_LINES = Map.of("altinn3-test-spec", "    read-ahead 0\n");

    @TestFactory
    Stream<DynamicTest> everyDocumentPrintsAndReadsBackAsItsModel() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            Specification model = Texts.valid(Texts.read(document)).specification();
            String text = Printed.text(model, Texts.name(document));
            Printed.assertReadsBack(model, text, Texts.name(document));
            assertEquals(model, Texts.valid(text).specification());
        }));
    }

    @TestFactory
    Stream<DynamicTest> thePrintedTextIsTheDocumentWithoutCommentsAndBlankLines() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            String name = Texts.name(document);
            String expected = withoutCommentsAndBlankLines(Texts.read(document));
            String defaults = DEFAULT_LINES.get(name);
            if (defaults != null) {
                assertTrue(expected.contains(defaults), "the document has no " + defaults.strip());
                expected = expected.replace(defaults, "");
            }
            Specification model = Texts.valid(Texts.read(document)).specification();
            assertEquals(expected, Printed.text(model, name));
        }));
    }

    /** The text with each comment and the white space before it on its line removed, then each blank line, formatted. */
    private static String withoutCommentsAndBlankLines(String text) {
        ParseResult parsed = SpecificationParser.parse(Printed.FILE, text);
        assertEquals(List.of(), parsed.diagnostics());
        List<Comment> comments = comments(parsed.tree());
        comments.sort(Comparator.comparingInt(comment -> comment.span().start()));
        StringBuilder kept = new StringBuilder(text);
        for (int i = comments.size() - 1; i >= 0; i--) {
            int start = comments.get(i).span().start();
            while (start > 0 && (kept.charAt(start - 1) == ' ' || kept.charAt(start - 1) == '\t')) {
                start--;
            }
            kept.delete(start, comments.get(i).span().end());
        }
        String withoutBlankLines = kept.toString().lines().filter(line -> !line.isBlank())
                .collect(Collectors.joining("\n", "", "\n"));
        return SpecificationFormatter.format(Printed.FILE, withoutBlankLines).text();
    }

    // every comment of a syntax tree, wherever the tree keeps it
    private static List<Comment> comments(Record tree) {
        List<Comment> comments = new ArrayList<>();
        Deque<Object> values = new ArrayDeque<>(List.of(tree));
        while (!values.isEmpty()) {
            switch (values.pop()) {
                case Comment comment -> comments.add(comment);
                case Record record -> {
                    for (RecordComponent component : record.getClass().getRecordComponents()) {
                        Object field = read(record, component);
                        if (field != null) {
                            values.push(field);
                        }
                    }
                }
                case Collection<?> collection -> collection.forEach(values::push);
                default -> {
                    // a leaf
                }
            }
        }
        return comments;
    }

    private static Object read(Record record, RecordComponent component) {
        try {
            return component.getAccessor().invoke(record);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }
}
