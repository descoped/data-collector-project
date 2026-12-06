package io.descoped.dc.dsl.syntax;

/**
 * A term of a query.
 */
public sealed interface Term extends SyntaxNode permits LanguageTerm, BodyTerm, JsonItemsTerm, XmlItemsTerm,
        ExpressionTerm, NameTerm {

    /**
     * The name after <code>as</code>, which the next terms read.
     *
     * @return the name, or {@code null}
     */
    Name as();
}
