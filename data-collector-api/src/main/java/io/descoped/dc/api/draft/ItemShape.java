package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * The items of a resource's answer: where they are, what one is called, and what identifies one and its version. Each
 * field is a path of property names from the answer or from the item, never a query.
 *
 * @param name         what one item is called, such as the name of its type ({@code user}), which the draft stores
 *                     it as
 * @param split        the path to the array of the items in the answer, such as {@code ["value"]}; empty when the
 *                     answer is the array
 * @param key          the fields of an item that identify it, more than one for a composite key; empty when the
 *                     reader found none
 * @param keyFound     how the reader knows the key
 * @param version      the field of an item that changes with each change of it, such as {@code ["eTag"]}, or
 *                     {@code null} when the reader found none
 * @param versionFound how the reader knows the version, or {@code null} when there is none
 * @param removed      the field that marks an item of a delta as removed, such as {@code ["@removed"]}, or
 *                     {@code null}
 */
public record ItemShape(String name, List<String> split, List<List<String>> key, Found keyFound,
                        List<String> version, Found versionFound, List<String> removed) {

    /**
     * Creates the shape; the lists are copied.
     *
     * @param name         what an item is called
     * @param split        the path to the items
     * @param key          the fields of the key
     * @param keyFound     how the key is known
     * @param version      the field of the version, or {@code null}
     * @param versionFound how the version is known, or {@code null}
     * @param removed      the field of a removed item, or {@code null}
     * @throws NullPointerException     if the name, the split, the key or its finding is {@code null}
     * @throws IllegalArgumentException if a name is not a word of the outline, a field is empty, or a version and
     *                                  its finding are not given together
     */
    public ItemShape {
        DraftTexts.word(name, "name");
        split = DraftTexts.words(split, "split");
        key = DraftTexts.list(key, "key").stream().map(field -> DraftTexts.field(field, "key")).toList();
        Objects.requireNonNull(keyFound, "keyFound");
        version = DraftTexts.optionalField(version, "version");
        if ((version == null) != (versionFound == null)) {
            throw new IllegalArgumentException("a version and how it is found go together");
        }
        removed = DraftTexts.optionalField(removed, "removed");
    }
}
