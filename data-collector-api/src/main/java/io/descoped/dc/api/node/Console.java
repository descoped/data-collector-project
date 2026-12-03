package io.descoped.dc.api.node;

/**
 * A node that logs the current variables, response and body when it is executed. It has no properties: the engine's
 * handler does the logging.
 */
public record Console() implements Node {
}
