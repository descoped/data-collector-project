package io.descoped.dc.api.node;

/**
 * A query on a document or a value: {@link JqPath}, {@link XPath}, {@link RegEx}, {@link Eval}, {@link Body},
 * {@link JsonToken} or {@link XmlToken}.
 */
public sealed interface Query extends Base permits JqPath, XPath, RegEx, Eval, Body, JsonToken, XmlToken {
}
