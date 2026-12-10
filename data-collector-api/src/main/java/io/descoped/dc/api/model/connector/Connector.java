package io.descoped.dc.api.model.connector;

import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * The function of a connector: {@code name id { ... }}, whose lines are the connector's own words, given to it as a
 * tree of values ({@link Line}). The connector reads its source itself, through dc; its login is dc's
 * ({@code auth name}, taken from {@code auth}). A connector takes no parameters.
 *
 * @param id      the function's id
 * @param feature the name of the connector, its feature on the {@code uses} line
 * @param login   the id of the {@code Login} whose session its requests send, or {@code null} for none
 * @param lines   the lines of its block but the login, in the order written
 */
public record Connector(String id, String feature, String login, List<Line> lines) implements Function {

    /**
     * Creates the connector, with an unmodifiable copy of its lines.
     *
     * @param id      the function's id
     * @param feature the connector
     * @param login   the id of the login, or {@code null}
     * @param lines   the lines
     * @throws NullPointerException     if a part but the login is {@code null}, or a line is
     * @throws IllegalArgumentException if the id, the feature or the login is blank
     */
    public Connector {
        ModelCollections.name(id, "id");
        ModelCollections.name(feature, "feature");
        ModelCollections.optionalName(login, "login");
        lines = ModelCollections.list(lines, "lines");
    }

    /**
     * None: a connector takes no parameters.
     *
     * @return an empty list
     */
    @Override
    public List<String> parameters() {
        return List.of();
    }

    /**
     * {@code Connector}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Connector";
    }

    /**
     * The id, the connector, the login and the lines, without a value: a value may read a parameter or a setting.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + ", feature=" + feature + (login == null ? "" : ", login=" + login) + ", lines="
                + lines + "]";
    }
}
