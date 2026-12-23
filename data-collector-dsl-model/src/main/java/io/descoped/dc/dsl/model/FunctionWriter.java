package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.dsl.model.api.RequestWriter;
import io.descoped.dc.dsl.model.connector.ConnectorWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.crawl.CrawlWriter;
import io.descoped.dc.dsl.model.journey.JourneyWriter;

import java.util.ArrayList;
import java.util.List;

/**
 * Functions, the mirror of {@link FunctionReader}: the start function first, since the text starts at its first
 * function, then the others in their order, each written by the writer of its kind: a request or a feed
 * ({@link RequestWriter}), a crawl, a journey or a connector.
 */
final class FunctionWriter {

    private static final String START = "start";

    private final Printing printing;
    private final RequestWriter requests;

    FunctionWriter(Printing printing) {
        this.printing = printing;
        this.requests = new RequestWriter(printing);
    }

    List<io.descoped.dc.dsl.syntax.Function> functions(Specification specification) {
        List<io.descoped.dc.dsl.syntax.Function> written = new ArrayList<>(specification.functions().size());
        if (specification.functions().isEmpty()) {
            printing.report(PrintCodes.NO_FUNCTION, null, "functions", "the specification has no function; the"
                    + " specification text has at least one");
            return written;
        }
        Function start = specification.functions().get(specification.start());
        if (start == null) {
            printing.report(PrintCodes.UNKNOWN_START, null, START, "the start '"
                    + Printing.shown(specification.start()) + "' is not a function of the specification; a"
                    + " specification starts at its first function");
        } else {
            written.add(function(start));
        }
        for (Function function : specification.functions().values()) {
            if (function != start) {
                written.add(function(function));
            }
        }
        return written;
    }

    private io.descoped.dc.dsl.syntax.Function function(Function function) {
        return switch (function) {
            case Request request -> requests.request(request);
            case Feed feed -> requests.feed(feed);
            case Crawl crawl -> CrawlWriter.crawl(printing, crawl);
            case Journey journey -> JourneyWriter.journey(printing, journey);
            case Connector connector -> ConnectorWriter.connector(printing, connector);
        };
    }
}
