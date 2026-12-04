package io.descoped.dc.api.model;

/**
 * The cursor of a {@link Paginate}: before each page, the alias is set to the value of the variable. The first page
 * takes the value the variable has when the paginate starts; each later one the value a {@link Next} of the page
 * before gave it.
 *
 * @param alias    the name the page function reads the cursor by
 * @param variable the name of the variable whose value the cursor takes
 */
public record Cursor(String alias, String variable) {

    /**
     * Creates the cursor.
     *
     * @param alias    the name the page function reads the cursor by
     * @param variable the name of the variable
     * @throws NullPointerException     if a name is {@code null}
     * @throws IllegalArgumentException if a name is blank
     */
    public Cursor {
        ModelCollections.name(alias, "alias");
        ModelCollections.name(variable, "variable");
    }
}
