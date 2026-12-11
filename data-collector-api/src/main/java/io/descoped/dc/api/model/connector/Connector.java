package io.descoped.dc.api.model.connector;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The function of a connector: {@code name id { ... }}, whose lines are the connector's own words, given to it as a
 * tree of values ({@link Line}). The connector reads its source itself, through dc; its login is dc's
 * ({@code auth name}, taken from {@code auth}), and so are the logins its words name in slots of the kind
 * {@code login}, each for what its word says ({@link #logins()}). A connector takes no parameters.
 *
 * @param id      the function's id
 * @param feature the name of the connector, its feature on the {@code uses} line
 * @param login   the id of the {@code Login} whose session its requests send unless an ask names another of
 *                {@link #logins()}, or {@code null} for none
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
     * Every login the block names: the login of its {@code auth} line, then each login a slot of the kind
     * {@code login} names ({@link Field.Login}), in the order written, nested lines too, each once. A walk's ask may
     * be sent with any of them, and with no other: with the {@code auth} line's to the source's origin or one it lists
     * with {@code for}, and with another only to one that other lists, never to the source's origin. New since the
     * first version of the plug-in API.
     *
     * @return the names of the logins; empty when the block names none
     */
    public List<String> logins() {
        Set<String> logins = new LinkedHashSet<>();
        if (login != null) {
            logins.add(login);
        }
        // depth first, in the order written: a line, then the lines of its block, then the line after it
        Deque<Line> pending = new ArrayDeque<>(lines);
        while (!pending.isEmpty()) {
            Line line = pending.pop();
            line.fields().values().forEach(fields -> fields.forEach(field -> {
                if (field instanceof Field.Login(var named)) {
                    logins.add(named);
                }
            }));
            line.lines().reversed().forEach(pending::push);
        }
        return List.copyOf(logins);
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
