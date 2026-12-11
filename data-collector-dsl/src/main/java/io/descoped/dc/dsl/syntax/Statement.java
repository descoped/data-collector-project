package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.BudgetLine;
import io.descoped.dc.dsl.api.FeedLine;
import io.descoped.dc.dsl.api.ItemVariable;
import io.descoped.dc.dsl.api.LimitLine;
import io.descoped.dc.dsl.api.SourceLine;
import io.descoped.dc.dsl.api.StateEntry;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.auth.AuthRequest;
import io.descoped.dc.dsl.auth.OAuthLine;


/**
 * A node that an author writes on a line of its own: it keeps the comments and blank lines around it.
 */
public sealed interface Statement extends SyntaxNode permits Specification, Uses, ItemVariable, StateEntry, Header,
        SourceLine, LimitLine, BudgetLine, OAuthLine, AuthRequest, AuthStep, Function, RequestLine, FeedLine,
        CrawlLine, JourneyLine, JourneyStep, ConnectorLine, Step {

    /**
     * The comments and blank lines around the statement.
     *
     * @return the trivia
     */
    Trivia trivia();
}
