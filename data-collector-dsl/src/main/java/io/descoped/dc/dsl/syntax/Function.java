package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Feed;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.crawl.Crawl;
import io.descoped.dc.dsl.journey.Journey;


/**
 * A function of a specification: a request, a feed, a crawl, a journey or the function of a connector.
 */
public sealed interface Function extends Statement permits Request, Feed, Crawl, Journey, ConnectorFunction {
}
