package io.descoped.dc.api.node;

/**
 * An XPath query on an XML document.
 *
 * @param expression the XPath expression
 */
public record XPath(String expression) implements Query {
}
