package io.descoped.dc.api.model;

import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;

import java.util.List;

/**
 * A function of a specification: it has an id, by which a {@code Call} and the specification's start name it, and the
 * parameters a call gives it. It sees its parameters and the specification's, and nothing of its caller.
 */
public sealed interface Function permits Request, Feed, Crawl, Journey, Connector {

    /**
     * The function's id.
     *
     * @return the id
     */
    String id();

    /**
     * The names of the function's parameters, in the order written: a call gives each of them.
     *
     * @return the names, empty when it takes none
     */
    List<String> parameters();

    /**
     * The function's kind, the name metrics and health show for it.
     *
     * @return the kind
     */
    String kind();
}
