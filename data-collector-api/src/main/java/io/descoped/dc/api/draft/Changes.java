package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * How a resource gives what changed since a pass, if it does.
 */
public sealed interface Changes permits Changes.DeltaLink, Changes.NoChanges {

    /**
     * The last page of a listing gives a link that the next pass asks for what changed since: a delta link.
     *
     * @param field  the field of the last page's answer that holds the link: {@code ["@odata.deltaLink"]}
     * @param prefer the value of the {@code Prefer} header that asks for the tracking, such as
     *               {@code odata.track-changes}, or {@code null} when the path alone asks for it
     * @param path   the path that starts the tracking, from the service's root
     * @param found  how the reader knows it
     */
    record DeltaLink(List<String> field, String prefer, String path, Found found) implements Changes {

        /**
         * Creates the changes; the list is copied.
         *
         * @param field  the field
         * @param prefer the preference, or {@code null}
         * @param path   the path
         * @param found  how it is known
         * @throws NullPointerException     if a field but the preference is {@code null}
         * @throws IllegalArgumentException if a text is not as {@link ApiOutline} requires, the field is empty, or
         *                                  the path does not start with {@code /}
         */
        public DeltaLink {
            field = DraftTexts.field(field, "field");
            DraftTexts.optionalWord(prefer, "prefer");
            DraftTexts.path(path, "path");
            if (!path.startsWith("/")) {
                throw new IllegalArgumentException("a path starts with /");
            }
            Objects.requireNonNull(found, "found");
        }
    }

    /**
     * The reader found no way to ask what changed: each pass lists every item.
     */
    record NoChanges() implements Changes {
    }
}
