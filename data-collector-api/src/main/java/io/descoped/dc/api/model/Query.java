package io.descoped.dc.api.model;

import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.StreamItems;

/**
 * A query: it reads a value, or a list of values, from a document. A query with an input reads the result of its
 * input; one without reads the document at hand. The text of a query is never a template.
 */
public sealed interface Query permits LanguageQuery, ResponseBody, StreamItems, Reference, Literal {
}
