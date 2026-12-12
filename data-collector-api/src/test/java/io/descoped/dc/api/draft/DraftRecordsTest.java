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
                "sep\u2028arator", "right\u202eleft")) {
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
        List<String> tooLong = List.of(sentence + "s");
        List<ApiOutline.ServerVariable> variables = List.of();
        List<Resource> resources = List.of();
        List<LoginOption> logins = List.of();
        assertThrows(IllegalArgumentException.class, () -> new ApiOutline("t", "OData 4.0", null, variables,
                resources, logins, tooLong));
    }

    @Test
    void aFieldIsAPathOfNamesAndAVersionGoesWithHowItIsFound() {
        List<String> noField = List.of();
        assertThrows(IllegalArgumentException.class, () -> new Paging.NextLink(noField, Found.DECLARED));
        List<String> value = List.of("value");
        List<List<String>> noKey = List.of();
        List<String> eTag = List.of("eTag");
        assertThrows(IllegalArgumentException.class, () -> new ItemShape("item", value, noKey, Found.BY_NAME, eTag,
                null, null));
        ItemShape items = new ItemShape("item", List.of(), List.of(), Found.BY_NAME, null, null, null);
        Paging paging = new Paging.NoPaging();
        Changes changes = new Changes.NoChanges();
        List<String> none = List.of();
        List<ApiOutline.QueryOption> unset = List.of();
        assertThrows(IllegalArgumentException.class, () -> new Resource("r", "no-slash", none, items, paging, null,
                changes, unset, none, none, none));
    }

    @Test
    void twoLoginsOfOneNameAreRefused() {
        List<LoginOption> twoNamedA = List.of(new LoginOption.MutualTls("a"), new LoginOption.HttpAuth("a", "basic"));
        List<ApiOutline.ServerVariable> variables = List.of();
        List<Resource> resources = List.of();
        List<String> notes = List.of();
        assertThrows(IllegalArgumentException.class, () -> new ApiOutline("t", "OData 4.0", null, variables,
                resources, twoNamedA, notes));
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
