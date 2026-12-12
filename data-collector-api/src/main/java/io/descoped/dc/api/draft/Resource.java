package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * A resource a collection lists: a path of the service whose answer holds items, paged, perhaps with its changes.
 *
 * @param name       the name of the resource, which the draft names its function by: {@code users}
 * @param path       its path from the service's root, with a parameter as {@code {name}}:
 *                   {@code /drives/{drive}/root/delta}
 * @param parameters the parameters of the path, in its order
 * @param items      the shape of its items
 * @param paging     how its pages follow one another
 * @param pageSize   the size of a page it may be asked for, or {@code null} when the document gives none
 * @param changes    how it gives what changed since a pass, if it does
 * @param unset      the options of its query that the draft does not set
 * @param expandable the related resources an option could expand into each item, by name
 * @param logins     the names of the logins of the outline that apply to it
 * @param notes      the reader's own sentences about the resource, each a line of a comment of the draft
 */
public record Resource(String name, String path, List<String> parameters, ItemShape items, Paging paging,
                       ApiOutline.PageSize pageSize, Changes changes, List<ApiOutline.QueryOption> unset,
                       List<String> expandable, List<String> logins, List<String> notes) {

    /**
     * Creates the resource; the lists are copied.
     *
     * @param name       the name
     * @param path       the path
     * @param parameters the parameters of the path
     * @param items      the shape of its items
     * @param paging     its paging
     * @param pageSize   the size of a page, or {@code null}
     * @param changes    its changes
     * @param unset      the options not set
     * @param expandable the related resources
     * @param logins     the logins that apply
     * @param notes      the reader's sentences
     * @throws NullPointerException     if a field but the page size is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if a text is not as {@link ApiOutline} requires, or the path does not start
     *                                  with {@code /}
     */
    public Resource {
        DraftTexts.word(name, "name");
        DraftTexts.path(path, "path");
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("a path starts with /");
        }
        parameters = DraftTexts.words(parameters, "parameters");
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(paging, "paging");
        Objects.requireNonNull(changes, "changes");
        unset = DraftTexts.list(unset, "unset");
        expandable = DraftTexts.words(expandable, "expandable");
        logins = DraftTexts.words(logins, "logins");
        notes = DraftTexts.sentences(notes, "notes");
    }
}
