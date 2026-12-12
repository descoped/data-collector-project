package io.descoped.dc.api.draft;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The records of an outline hold no free text of a document: a word is at most 80 characters, a sentence at most 300,
 * and none holds a character that does not show; a refusal never shows the text. A document is at most 64 MiB, and
 * its bytes are its own.
 */
class DraftRecordsTest {

    @Test
    void aWordIsShortAndShowsEveryCharacter() {
        String longest = "a".repeat(ApiOutline.MOST_WORD);
        assertEquals(longest, new ApiOutline.ServerVariable(longest, "x", List.of()).name());
        for (String word : List.of("a".repeat(ApiOutline.MOST_WORD + 1), "", " ", "line\nbreak", "bell\u0007",
                "sep arator", "right‮left")) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new ApiOutline.ServerVariable(word, "x", List.of()));
            assertFalse(!word.isBlank() && refused.getMessage().contains(word), refused.getMessage());
        }
    }

    @Test
    void aReadersSentenceIsAtMost300Characters() {
        String sentence = "s".repeat(300);
        assertEquals(List.of(sentence), new ApiOutline("t", "OData 4.0", null, List.of(), List.of(), List.of(),
                List.of(sentence)).notes());
        assertThrows(IllegalArgumentException.class, () -> new ApiOutline("t", "OData 4.0", null, List.of(),
                List.of(), List.of(), List.of(sentence + "s")));
    }

    @Test
    void aFieldIsAPathOfNamesAndAVersionGoesWithHowItIsFound() {
        assertThrows(IllegalArgumentException.class, () -> new Paging.NextLink(List.of(), Found.DECLARED));
        assertThrows(IllegalArgumentException.class, () -> new ItemShape("item", List.of("value"), List.of(),
                Found.BY_NAME, List.of("eTag"), null, null));
        assertThrows(IllegalArgumentException.class, () -> new Resource("r", "no-slash", List.of(),
                new ItemShape("item", List.of(), List.of(), Found.BY_NAME, null, null, null), new Paging.NoPaging(),
                null, new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of()));
    }

    @Test
    void twoLoginsOfOneNameAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ApiOutline("t", "OData 4.0", null, List.of(),
                List.of(), List.of(new LoginOption.MutualTls("a"), new LoginOption.HttpAuth("a", "basic")),
                List.of()));
    }

    @Test
    void aDocumentIsAtMost64MiBAndItsBytesAreItsOwn() {
        byte[] bytes = {1, 2, 3};
        ApiDocument document = new ApiDocument("a.xml", bytes, null);
        bytes[0] = 9;
        assertArrayEquals(new byte[]{1, 2, 3}, document.bytes());
        document.bytes()[1] = 9;
        assertArrayEquals(new byte[]{1, 2, 3}, document.bytes());
        assertEquals(new ApiDocument("a.xml", new byte[]{1, 2, 3}, null), document);
        assertTrue(document.toString().contains("bytes=3"));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiDocument("big.xml", new byte[ApiDocument.MOST_BYTES + 1], null));
    }
}
