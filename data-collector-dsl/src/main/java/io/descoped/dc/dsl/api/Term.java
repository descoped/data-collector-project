package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * A term of a query.
 */
public sealed interface Term extends SyntaxNode permits LanguageTerm, BodyTerm, JsonItemsTerm, XmlItemsTerm,
        NameTerm, LiteralTerm {
}
