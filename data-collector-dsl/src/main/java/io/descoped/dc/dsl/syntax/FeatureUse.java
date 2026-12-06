package io.descoped.dc.dsl.syntax;

/**
 * <code>api 1</code> on a <code>uses</code> line: a feature and the version the text is written for.
 *
 * @param span    where it is in the text
 * @param feature the name of the feature
 * @param version its version
 */
public record FeatureUse(Span span, Name feature, VersionLiteral version) implements SyntaxNode {
}
