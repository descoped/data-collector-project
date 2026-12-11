package org.example.dc.lines.tests;

import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * A specification that uses lines, run with dc against a source the test scripts: what a caller of dc sees, the
 * stream and the requests the source got. The language is on the test's class path and found by its services file,
 * as a server finds it in a plug-in's folder.
 */
class LinesSpecificationTest {

    static final String ORIGIN = "https://books.example.test";

    static final String TEXT = """
            specification BOOKS "Every book of the list" {
              uses api 1, lines 1
              topic "books"

              get list "https://books.example.test/list" {
                items lines 'book ' key lines 'book ' {
                  store book
                }
              }
            }
            """;

    @Test
    void eachLineIsAnItem() throws InterruptedException {
        try (SpecificationCase books = SpecificationCase.open().scripted(ORIGIN)) {
            books.source().script(_ -> Answer.text(200, "book 1 Dune\nmagazine 7 Byte\nbook 2 Emma\n"));

            books.run(TEXT).assertCompleted();

            assertEquals(List.of("1 Dune", "2 Emma"), books.positions("books"));
            assertEquals(List.of("book 1 Dune", "book 2 Emma"),
                    books.messages("books").stream().map(message -> message.text("book")).toList());
            assertEquals(List.of("GET /list"), books.source().lines());
        }
    }

    @Test
    void aRunStoppedAtTheSecondBookResumesToTheSameStream() throws InterruptedException {
        try (SpecificationCase books = SpecificationCase.open().scripted(ORIGIN)) {
            books.source().script(_ -> Answer.text(200, "book 1 Dune\nbook 2 Emma\nbook 3 Ulysses\n"));

            books.assertResumes(TEXT, "books", "2 Emma");
        }
    }
}
