package io.descoped.dc.server.task;

import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * How a task runs: the query parameters of {@code PUT /tasks}. Four names are settings of the task, and every other
 * name gives a value for a parameter of the specification ({@code PUT /tasks?event=fastsatt}), as text, which the
 * check of the specification reads as the type of the parameter's default and refuses when the specification has no
 * parameter of that name. A specification cannot have a parameter named as a setting ({@code check.reserved-name}), so
 * a name is never both. Each query parameter is given once. A setting is optional; one that is not given takes the
 * worker's default from the configuration ({@code data.collector.task.limit}, {@code data.collector.task.read-ahead},
 * {@code data.collector.task.debug}).
 * <ul>
 *   <li>{@code limit}: the entry limit, a whole number from 1: the stream ends early, once the count of pages and
 *   entries reaches it;</li>
 *   <li>{@code read-ahead}: a whole number from 0: a feed asks for its next page while fewer positions than this are
 *   counted and not yet written, so that pages are fetched while items run;</li>
 *   <li>{@code debug}: {@code true} or {@code false}: whether the run logs each response it fetches;</li>
 *   <li>{@code previous}: of a crawl, the topic of an earlier, ended crawl of the same name to compare with: a recrawl.
 *   It has no default.</li>
 * </ul>
 *
 * @param limit      the entry limit, or {@code null} for the default
 * @param readAhead  the read-ahead, or {@code null} for the default
 * @param debug      whether to log each response, or {@code null} for the default
 * @param parameters the values given for the specification's parameters, as text, in the order given
 * @param previous   the earlier topic of a recrawl, or {@code null}
 */
public record TaskSettings(Integer limit, Integer readAhead, Boolean debug, Map<String, String> parameters,
                           String previous) {

    /**
     * No setting and no parameter given: every setting is the default, and every parameter.
     */
    public static final TaskSettings DEFAULTS = new TaskSettings(null, null, null, Map.of(), null);

    private static final String LIMIT = "limit";
    private static final String READ_AHEAD = "read-ahead";
    private static final String DEBUG = "debug";
    private static final String PREVIOUS = "previous";
    private static final Set<String> NAMES = Set.of(LIMIT, READ_AHEAD, DEBUG, PREVIOUS);

    /**
     * Checks the settings, and keeps a copy of the parameters.
     *
     * @throws IllegalArgumentException if the limit is less than 1 or the read-ahead less than 0
     * @throws NullPointerException     if the parameters are {@code null}
     */
    public TaskSettings {
        parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
        if (limit != null && limit < 1) {
            throw new IllegalArgumentException("The limit is less than 1");
        }
        if (readAhead != null && readAhead < 0) {
            throw new IllegalArgumentException("The read-ahead is less than 0");
        }
    }

    /**
     * The settings the query parameters of a request give, and the values of the specification's parameters: every
     * name that is not a setting.
     *
     * @param parameters the query parameters, each with its values
     * @return the settings
     * @throws IllegalArgumentException when a query parameter is given twice, or the value of a setting is not one it
     *                                  takes; the message names it, and what a setting takes, never a value
     */
    public static TaskSettings of(Map<String, Deque<String>> parameters) {
        Map<String, String> given = new LinkedHashMap<>();
        for (Map.Entry<String, Deque<String>> parameter : parameters.entrySet()) {
            if (parameter.getValue().size() != 1) {
                throw new IllegalArgumentException((NAMES.contains(parameter.getKey()) ? "The setting "
                        : "The parameter ") + parameter.getKey() + " is given more than once");
            }
            if (!NAMES.contains(parameter.getKey())) {
                given.put(parameter.getKey(), parameter.getValue().getFirst());
            }
        }
        Deque<String> previous = parameters.get(PREVIOUS);
        return new TaskSettings(number(parameters, LIMIT, 1), number(parameters, READ_AHEAD, 0), debug(parameters),
                given, previous == null ? null : previous.getFirst());
    }

    private static Integer number(Map<String, Deque<String>> parameters, String name, int least) {
        Deque<String> values = parameters.get(name);
        if (values == null) {
            return null;
        }
        String text = values.getFirst();
        int value;
        try {
            value = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("The setting " + name + " takes a whole number from " + least, e);
        }
        if (value < least) {
            throw new IllegalArgumentException("The setting " + name + " takes a whole number from " + least);
        }
        return value;
    }

    private static Boolean debug(Map<String, Deque<String>> parameters) {
        Deque<String> values = parameters.get(DEBUG);
        if (values == null) {
            return null;
        }
        return switch (values.getFirst()) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException("The setting debug takes true or false");
        };
    }
}
