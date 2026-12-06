package io.descoped.dc.dsl.language;

import java.util.Objects;

/**
 * A kind of slot ({@link Part.Slot}): what an author may write there, defined once by the feature that owns it.
 *
 * @param kind    the name of the kind, such as {@code string}
 * @param meaning what may be written there, in one sentence
 */
public record SlotKind(String kind, String meaning) {

    /**
     * Creates the kind.
     *
     * @param kind    the name
     * @param meaning the meaning
     */
    public SlotKind {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(meaning, "meaning");
    }
}
