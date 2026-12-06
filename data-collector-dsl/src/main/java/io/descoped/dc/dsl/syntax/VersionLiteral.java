package io.descoped.dc.dsl.syntax;

/**
 * The version of a feature on a <code>uses</code> line: a major, and a <code>.</code> and a minor written right after
 * it (<code>1</code>, <code>1.2</code>); without a minor, the minor is 0.
 *
 * @param span    where it is in the text
 * @param written the version as written
 * @param major   the major number
 * @param minor   the minor number
 */
public record VersionLiteral(Span span, String written, int major, int minor) implements SyntaxNode {
}
