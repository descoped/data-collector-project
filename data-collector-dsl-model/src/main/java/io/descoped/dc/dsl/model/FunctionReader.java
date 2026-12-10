package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.model.api.RequestReader;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.crawl.CrawlReader;
import io.descoped.dc.dsl.model.journey.JourneyReader;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * Functions: the dispatch to the reader of each kind of function: a request or a feed ({@link RequestReader}), a
 * crawl or a journey. A function is at {@code StepAddress.of(id)} in the source map, from its
 * first word; the start, the next and the stop of a feed are its {@code .part("start")}, {@code .part("next")} and
 * {@code .part("stop")}, each the line, with their fields under them.
 */
final class FunctionReader {

    private final Reading reading;
    private final RequestReader requests;

    FunctionReader(Reading reading) {
        this.reading = reading;
        this.requests = new RequestReader(reading);
    }

    io.descoped.dc.api.model.Function function(io.descoped.dc.dsl.syntax.Function function) {
        return switch (function) {
            case Request request -> {
                StepAddress at = start(request.name(), request.span());
                yield requests.request(request, at, parameters(request.parameters(), at));
            }
            case io.descoped.dc.dsl.api.Feed feed -> {
                StepAddress at = start(feed.name(), feed.span());
                yield requests.feed(feed, at, parameters(feed.parameters(), at));
            }
            case io.descoped.dc.dsl.crawl.Crawl crawl ->
                    CrawlReader.crawl(reading, crawl, start(crawl.name(), crawl.span()));
            case io.descoped.dc.dsl.journey.Journey journey ->
                    JourneyReader.journey(reading, journey, start(journey.name(), journey.span()));
            // SpecificationReader refuses a language with a connector, so no text it reads has one
            case io.descoped.dc.dsl.connector.ConnectorFunction connector ->
                    throw new IllegalStateException("the model has no connector: " + connector.feature().text());
        };
    }

    // the parameters of a function, each at its index, none twice
    private List<String> parameters(List<Name> names, StepAddress at) {
        List<String> parameters = new ArrayList<>(names.size());
        Map<String, Span> seen = new HashMap<>();
        for (Name name : names) {
            if (reading.unique(seen, name, ModelCodes.DUPLICATE_PARAMETER, "the parameter")) {
                reading.put(at.part("parameters").index(parameters.size()), name.span());
                parameters.add(name.text());
            }
        }
        return parameters;
    }

    // the function's places: the whole of it, and its name
    private StepAddress start(Name name, Span span) {
        String id = name.text();
        StepAddress at = StepAddress.of(id);
        reading.put(at, span);
        reading.put(new SourceMap.Key(SourceMap.Key.FUNCTION_NAME, id, null, 0), name.span());
        reading.function(id);
        return at;
    }
}
