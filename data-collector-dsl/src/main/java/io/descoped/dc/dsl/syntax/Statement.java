package io.descoped.dc.dsl.syntax;

/**
 * A node that an author writes on a line of its own: it keeps the comments and blank lines around it.
 */
public sealed interface Statement extends SyntaxNode permits Specification, Uses, ItemVariable, StateEntry, Header,
        SourceLine, LimitLine, OAuthLine, AuthRequest, AuthStep, Function, RequestLine, FeedLine, CrawlLine, JourneyLine, Step {

    /**
     * The comments and blank lines around the statement.
     *
     * @return the trivia
     */
    Trivia trivia();
}
