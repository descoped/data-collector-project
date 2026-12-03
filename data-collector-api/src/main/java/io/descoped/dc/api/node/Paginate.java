package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * A node that pages through an API: it executes its targets page by page until its condition holds.
 *
 * @param id               the paginate's id, by which the specification refers to it as a function
 * @param variables        the variables given to the targets, the values by name, in the order given: a value whose
 *                         {@code ${...}} names a variable of the page's input is evaluated as one expression, and
 *                         any other value is set as written where the target's input lacks the variable
 * @param targets          the nodes executed for each page
 * @param threshold        the prefetch threshold: the next page is fetched when fewer positions than this are pending
 * @param condition        the condition that ends the pagination
 * @param addPageContent   whether the content of each page is added to the content stream
 * @param positionVariable the name of the variable that gives the position of the page content, or {@code null} if
 *                         page content is not added
 */
public record Paginate(String id, Map<String, String> variables, List<Execute> targets, int threshold,
                       Condition condition, boolean addPageContent, String positionVariable) implements NodeWithId {

    /**
     * Creates the paginate, with unmodifiable copies of its variables and targets, in the order given.
     *
     * @param id               the paginate's id
     * @param variables        the variables given to the targets
     * @param targets          the nodes executed for each page
     * @param threshold        the prefetch threshold
     * @param condition        the condition that ends the pagination
     * @param addPageContent   whether the content of each page is added
     * @param positionVariable the name of the variable that gives the position of the page content
     */
    public Paginate {
        variables = NodeCollections.map(variables);
        targets = NodeCollections.list(targets);
    }

    /**
     * The id, the names of the variables and the ids of the targets, without a variable's value: a start value is
     * text a person wrote.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Paginate[id=" + id + ", variables=" + variables.keySet() + ", targets="
                + targets.stream().map(target -> target == null ? null : target.executeId()).toList() + "]";
    }
}
