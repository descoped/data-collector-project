package io.descoped.dc.server.task;

import java.util.Deque;
import java.util.Map;
import java.util.Set;

/**
 * How a task runs, apart from what its specification collects: the query parameters of {@code PUT /tasks}. Each is
 * optional; one that is not given takes the worker's default from the configuration
 * ({@code data.collector.task.limit}, {@code data.collector.task.read-ahead}, {@code data.collector.task.debug}).
 * <ul>
 *   <li>{@code limit}: the entry limit, a whole number from 1: the stream ends early, once the count of pages and
 *   entries reaches it;</li>
 *   <li>{@code read-ahead}: a whole number from 0: a feed asks for its next page while fewer positions than this are
 *   counted and not yet written, so that pages are fetched while items run;</li>
 *   <li>{@code debug}: {@code true} or {@code false}: whether the run logs each response it fetches.</li>
 * </ul>
 *
 * @param limit     the entry limit, or {@code null} for the default
 * @param readAhead the read-ahead, or {@code null} for the default
 * @param debug     whether to log each response, or {@code null} for the default
 */
public record TaskSettings(Integer limit, Integer readAhead, Boolean debug) {

    /**
     * No setting given: every one is the default.
     */
    public static final TaskSettings DEFAULTS = new TaskSettings(null, null, null);

    private static final String LIMIT = "limit";
    private static final String READ_AHEAD = "read-ahead";
    private static final String DEBUG = "debug";
    private static final Set<String> NAMES = Set.of(LIMIT, READ_AHEAD, DEBUG);

    /**
     * Checks the settings.
     *
     * @throws IllegalArgumentException if the limit is less than 1 or the read-ahead less than 0
     */
    public TaskSettings {
        if (limit != null && limit < 1) {
            throw new IllegalArgumentException("The limit is less than 1");
        }
        if (readAhead != null && readAhead < 0) {
            throw new IllegalArgumentException("The read-ahead is less than 0");
        }
    }

    /**
     * The settings the query parameters of a request give.
     *
     * @param parameters the query parameters, each with its values
     * @return the settings
     * @throws IllegalArgumentException when a parameter is not a setting, is given twice, or its value is not one it
     *                                  takes; the message names the parameter, and what it takes
     */
    public static TaskSettings of(Map<String, Deque<String>> parameters) {
        for (Map.Entry<String, Deque<String>> parameter : parameters.entrySet()) {
            if (!NAMES.contains(parameter.getKey())) {
                throw new IllegalArgumentException("A task has no setting '" + parameter.getKey()
                        + "': it takes limit, read-ahead and debug");
            }
            if (parameter.getValue().size() != 1) {
                throw new IllegalArgumentException("The setting " + parameter.getKey() + " is given more than once");
            }
        }
        return new TaskSettings(number(parameters, LIMIT, 1), number(parameters, READ_AHEAD, 0), debug(parameters));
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
