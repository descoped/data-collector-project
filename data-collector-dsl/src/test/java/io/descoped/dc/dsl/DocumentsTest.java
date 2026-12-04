package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Paginate;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.Specification;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The 15 documents of the language's design (14 examples and {@code page-test}), copied as written into
 * {@code src/test/resources/documents}, but for three calls with one argument, which the formatter's layout puts on
 * one line: each parses with no mistake, and its tree is the golden file
 * {@code src/test/resources/syntax/<name>.txt} ({@link SyntaxDump}).
 */
class DocumentsTest {

    private static final Path SYNTAX = Texts.RESOURCES.resolve("syntax");

    static List<Path> documents() {
        return Texts.files(Texts.DOCUMENTS, ".dc");
    }

    @Test
    void thereAreFifteenDocuments() {
        assertEquals(15, documents().size());
    }

    @TestFactory
    Stream<DynamicTest> everyDocumentParsesWithNoMistakeAsItsGoldenTree() {
        return documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            ParseResult result = Texts.valid(Texts.read(document));
            Texts.assertGolden(SyntaxDump.dump(result.tree()), SYNTAX.resolve(Texts.name(document) + ".txt"));
        }));
    }

    @Test
    void theFunctionsOfADocumentAreInTheirOrder() {
        Specification specification = Texts.valid(Texts.read(Texts.DOCUMENTS.resolve("page-test.dc"))).tree()
                .specification();
        assertEquals("TEST", specification.id().text());
        assertEquals("page-loop", assertInstanceOf(Paginate.class, specification.functions().get(0)).name().text());
        assertEquals("event-doc", assertInstanceOf(Request.class, specification.functions().get(2)).name().text());
    }
}
