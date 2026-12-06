package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.Feed;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.Items;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tree keeps every comment and the blank lines between statements: walking it in order ({@link TokenWalk}) gives
 * back every token and every comment of the file, in order, for each of the 16 documents and for a file with a
 * comment in every kind of place ({@code src/test/resources/comments/every-place.dc}, whose tree is also a golden
 * file).
 */
class CommentsTest {

    private static final Path EVERY_PLACE = Texts.RESOURCES.resolve("comments/every-place.dc");

    @TestFactory
    Stream<DynamicTest> walkingTheTreeGivesBackEveryTokenAndCommentInOrder() {
        List<Path> files = Stream.concat(DocumentsTest.documents().stream(), Stream.of(EVERY_PLACE)).toList();
        return files.stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            String text = Texts.read(file);
            SpecificationFile tree = Texts.valid(text).tree();
            assertEquals(TokenWalk.lex(text), TokenWalk.walk(tree));
        }));
    }

    @Test
    void theFileWithEveryPlaceHoldsComments() {
        List<String> tokens = TokenWalk.lex(Texts.read(EVERY_PLACE));
        assertEquals(76, tokens.stream().filter(token -> token.startsWith("//")).count());
    }

    @Test
    void theTreeOfTheFileWithEveryPlaceIsItsGoldenFile() {
        SpecificationFile tree = Texts.valid(Texts.read(EVERY_PLACE)).tree();
        Texts.assertGolden(SyntaxDump.dump(tree), Texts.RESOURCES.resolve("syntax/every-place.txt"));
    }

    @Test
    void commentsBeforeTheSpecificationAndAtTheEndOfTheFileAreKept() {
        SpecificationFile tree = Texts.valid(Texts.read(EVERY_PLACE)).tree();
        List<Comment> before = tree.specification().trivia().leading().comments();
        assertEquals(List.of("// A specification with a comment in every kind of place.",
                "// Two lines at the top of the file.", "// After a blank line, before the specification."),
                before.stream().map(Comment::text).toList());
        assertEquals(1, before.get(2).blankLinesBefore());
        assertEquals("// after the closing brace of the specification",
                tree.specification().trivia().lineEnd().text());
        assertEquals(1, tree.end().comments().size());
        assertEquals(1, tree.end().comments().getFirst().blankLinesBefore());
    }

    @Test
    void blankLinesBeforeAStatementAndBeforeAComment() {
        Specification specification = Texts.valid(Texts.read(EVERY_PLACE)).tree().specification();
        Parameter plain = (Parameter) specification.headers().stream()
                .filter(header -> header instanceof Parameter parameter && parameter.name().text().equals("plain"))
                .findFirst().orElseThrow();
        assertEquals(1, plain.trivia().leading().blankLines());
        assertEquals(2, plain.trivia().leading().comments().getFirst().blankLinesBefore());
        Header topic = specification.headers().getFirst();
        assertEquals(0, topic.trivia().leading().blankLines());
        assertEquals("// before the topic", topic.trivia().leading().comments().getFirst().text());
    }

    @Test
    void commentsBeforeAClosingBraceBelongToTheBlock() {
        Specification specification = Texts.valid(Texts.read(EVERY_PLACE)).tree().specification();
        List<Header> headers = specification.headers();
        Identity identity = assertInstanceOf(Identity.class, headers.get(headers.size() - 2));
        assertEquals("// before the closing brace of an identity", identity.close().comments().getFirst().text());
        Auth login = assertInstanceOf(Auth.class, headers.getLast());
        assertEquals("// before the closing brace of a login", login.close().comments().getFirst().text());
        AuthRequest request = login.requests().getFirst();
        assertEquals("// before the closing brace of a request of a login",
                request.close().comments().getFirst().text());
        assertEquals("// after the closing brace of a request of a login", request.trivia().lineEnd().text());
        assertEquals(1, specification.close().blankLines());
        Feed page = assertInstanceOf(Feed.class, specification.functions().get(1));
        Items items = assertInstanceOf(Items.class, page.steps().getFirst());
        assertEquals("// before the closing brace of items", items.close().comments().getFirst().text());
        assertEquals("// before the closing brace of a feed", page.close().comments().getFirst().text());
        assertEquals("// after the closing brace of items", items.trivia().lineEnd().text());
    }

    @Test
    void aCommentBetweenTheTokensOfAStatementIsAnchoredToTheTokenItFollows() {
        Specification specification = Texts.valid(Texts.read(EVERY_PLACE)).tree().specification();
        Feed page = assertInstanceOf(Feed.class, specification.functions().get(1));
        Items items = assertInstanceOf(Items.class, page.steps().getFirst());
        // items jq '.items[]' // ... key jq '.id' with { id , other = name } { // ...
        var inner = items.trivia().inner();
        assertEquals(2, inner.size());
        assertEquals(2, inner.getFirst().afterToken());
        assertEquals(14, inner.getLast().afterToken());
        assertTrue(inner.getLast().comment().text().contains("after the opening brace of items"));
        Request token = assertInstanceOf(Request.class, specification.functions().getFirst());
        assertNull(token.trivia().lineEnd());
    }
}
