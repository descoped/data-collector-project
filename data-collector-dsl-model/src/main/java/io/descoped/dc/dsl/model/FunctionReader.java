package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Comparison;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.Start;
import io.descoped.dc.api.model.Stop;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.FeedLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Functions: a request, with its lines ({@link RequestLineReader}) and its steps, and a feed, with its request lines,
 * its start, its steps, its next and its stop. A function is at {@code StepAddress.of(id)} in the source map, from its
 * first word; the start, the next and the stop of a feed are its {@code .part("start")}, {@code .part("next")} and
 * {@code .part("stop")}, each the line, with their fields under them.
 */
final class FunctionReader {

    // what a feed without a start or a next takes, so that the reading goes on
    private static final String STAND_IN = "-";
    private static final String START = "start";
    private static final String NEXT = "next";
    private static final String STOP = "stop";
    private static final String QUERY = "query";

    private final Reading reading;
    private final StepReader steps;

    FunctionReader(Reading reading) {
        this.reading = reading;
        this.steps = new StepReader(reading);
    }

    io.descoped.dc.api.model.Function function(io.descoped.dc.dsl.syntax.Function function) {
        return switch (function) {
            case Request request -> request(request);
            case io.descoped.dc.dsl.syntax.Feed feed -> feed(feed);
        };
    }

    private io.descoped.dc.api.model.Request request(Request request) {
        String id = request.name().text();
        StepAddress at = start(id, request.span(), request.name().span());
        List<String> parameters = parameters(request.parameters(), at);
        reading.put(at.part("url"), request.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at, Reading.block("request", request.name()));
        lines.read(request.lines());
        return new io.descoped.dc.api.model.Request(id, parameters, method(request.method()), url, lines.login(),
                lines.headers(),
                lines.body(), lines.retry(), lines.accept(), steps.steps(request.steps(), at));
    }

    private io.descoped.dc.api.model.Feed feed(io.descoped.dc.dsl.syntax.Feed feed) {
        String id = feed.name().text();
        String block = Reading.block("feed", feed.name());
        StepAddress at = start(id, feed.span(), feed.name().span());
        List<String> parameters = parameters(feed.parameters(), at);
        reading.put(at.part("url"), feed.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, feed.url());
        RequestLineReader lines = new RequestLineReader(reading, at, block);
        lines.read(feed.lines());
        Map<String, Span> seen = new HashMap<>();
        Start start = null;
        Next next = null;
        Stop stop = null;
        for (FeedLine line : feed.paging()) {
            switch (line) {
                case io.descoped.dc.dsl.syntax.Start written -> {
                    if (reading.once(seen, START, written.span(), block)) {
                        start = start(written, at.part(START));
                    }
                }
                case io.descoped.dc.dsl.syntax.Next written -> {
                    if (reading.once(seen, NEXT, written.span(), block)) {
                        next = next(written, at.part(NEXT));
                    }
                }
                case io.descoped.dc.dsl.syntax.Stop written -> {
                    if (reading.once(seen, STOP, written.span(), block)) {
                        stop = stop(written, at.part(STOP));
                    }
                }
            }
        }
        if (start == null) {
            missing(feed, START);
            start = Start.of(STAND_IN, new Template(STAND_IN));
        }
        if (next == null) {
            missing(feed, NEXT);
            next = new Next(STAND_IN, new ResponseBody());
        }
        return new io.descoped.dc.api.model.Feed(id, parameters, url, lines.login(), lines.headers(), lines.retry(),
                lines.accept(), start, steps.steps(feed.steps(), at), next, stop);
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

    private Start start(io.descoped.dc.dsl.syntax.Start start, StepAddress at) {
        reading.put(at, start.span());
        reading.put(at.part("name"), start.name().span());
        String name = start.name().text();
        if (start.value() != null) {
            reading.put(at.part("value"), start.value().span());
            return Start.of(name, ValueReader.value(reading, start.value()));
        }
        reading.put(at.part("url"), start.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, start.url());
        return Start.get(name, url, QueryReader.query(reading, start.query(), at.part(QUERY)));
    }

    private Next next(io.descoped.dc.dsl.syntax.Next next, StepAddress at) {
        reading.put(at, next.span());
        reading.put(at.part("name"), next.name().span());
        return new Next(next.name().text(), QueryReader.query(reading, next.query(), at.part(QUERY)),
                add(reading, next, at));
    }

    /**
     * The whole number a next adds to its query's value: {@code + n} is {@code n}, {@code - n} is {@code -n}, none is
     * {@code 0}. Its place is the next's {@code add}.
     */
    static long add(Reading reading, io.descoped.dc.dsl.syntax.Next next, StepAddress at) {
        if (next.offset() == null) {
            return 0;
        }
        reading.put(at.part("add"), next.offset().span());
        long amount = next.offset().amount().value();
        return next.offset().minus() ? -amount : amount;
    }

    private Stop stop(io.descoped.dc.dsl.syntax.Stop stop, StepAddress at) {
        reading.put(at, stop.span());
        io.descoped.dc.api.model.Query left = QueryReader.query(reading, stop.left(), at.part("left"));
        io.descoped.dc.api.model.Query right = QueryReader.query(reading, stop.right(), at.part("right"));
        return new Stop(left, comparison(stop.comparison()), right);
    }

    private void missing(io.descoped.dc.dsl.syntax.Feed feed, String word) {
        reading.report(ModelCodes.MISSING_LINE, feed.name().span(), Reading.block("feed", feed.name())
                + " has no '" + word + "' line");
    }

    // the function's places: the whole of it, and its name
    private StepAddress start(String id, Span span, Span name) {
        StepAddress at = StepAddress.of(id);
        reading.put(at, span);
        reading.put(new SourceMap.Key(SourceMap.Key.FUNCTION_NAME, id, null, 0), name);
        reading.function(id);
        return at;
    }

    static io.descoped.dc.api.model.Method method(io.descoped.dc.dsl.syntax.Method method) {
        return switch (method) {
            case GET -> io.descoped.dc.api.model.Method.GET;
            case POST -> io.descoped.dc.api.model.Method.POST;
            case PUT -> io.descoped.dc.api.model.Method.PUT;
            case DELETE -> io.descoped.dc.api.model.Method.DELETE;
        };
    }

    static Comparison comparison(io.descoped.dc.dsl.syntax.Comparison comparison) {
        return switch (comparison) {
            case EQUAL -> Comparison.EQUAL;
            case NOT_EQUAL -> Comparison.NOT_EQUAL;
            case LESS -> Comparison.LESS;
            case LESS_OR_EQUAL -> Comparison.LESS_OR_EQUAL;
            case GREATER -> Comparison.GREATER;
            case GREATER_OR_EQUAL -> Comparison.GREATER_OR_EQUAL;
        };
    }
}
