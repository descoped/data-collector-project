package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.FeedLine;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Started;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.Span;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A request, with its lines ({@link RequestLineReader}) and its steps, and a feed, with its request lines, its start,
 * its steps, its next, its stop and its carry lines. A function is at {@code StepAddress.of(id)} in the source map,
 * from its first word; the start, the next and the stop of a feed are its {@code .part("start")}, {@code .part("next")}
 * and {@code .part("stop")}, and its carry lines {@code .part("carry").index(i)}, each the line, with their fields
 * under them.
 */
public final class RequestReader {

    private static final String START = "start";
    private static final String NEXT = "next";
    private static final String STOP = "stop";
    private static final String CARRY = "carry";
    private static final String RESTART = "restart";
    private static final String QUERY = "query";

    private final Reading reading;
    private final StepReader steps;

    /**
     * A reader of requests and feeds for one reading.
     *
     * @param reading the reading
     */
    public RequestReader(Reading reading) {
        this.reading = reading;
        this.steps = new StepReader(reading);
    }

    /**
     * Reads a request.
     *
     * @param request    the written request
     * @param at         the place of the function in the source map
     * @param parameters the names of its parameters
     * @return the request of the model
     */
    public io.descoped.dc.api.model.api.Request request(Request request, StepAddress at, List<String> parameters) {
        String id = request.name().text();
        reading.put(at.part("url"), request.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at);
        lines.read(request.lines());
        return new io.descoped.dc.api.model.api.Request(id, parameters, ApiReader.method(request.method()), url, lines.login(),
                lines.signer(), lines.fetch(), lines.headers(), lines.body(), lines.retry(), lines.accept(),
                        steps.steps(request.steps(), at));
    }

    /**
     * Reads a feed.
     *
     * @param feed       the written feed
     * @param at         the place of the function in the source map
     * @param parameters the names of its parameters
     * @return the feed of the model
     */
    public io.descoped.dc.api.model.api.Feed feed(io.descoped.dc.dsl.api.Feed feed, StepAddress at,
            List<String> parameters) {
        String id = feed.name().text();
        reading.put(at.part("url"), feed.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, feed.url());
        RequestLineReader lines = new RequestLineReader(reading, at);
        lines.read(feed.lines());
        Map<String, Span> seen = new HashMap<>();
        Start start = null;
        Next next = null;
        Stop stop = null;
        List<Carry> carry = new ArrayList<>();
        Restart restart = null;
        for (FeedLine line : feed.paging()) {
            switch (line) {
                case io.descoped.dc.dsl.api.Start written -> {
                    if (reading.once(seen, START, written.span())) {
                        start = start(written, at.part(START));
                    }
                }
                case io.descoped.dc.dsl.api.Next written -> {
                    if (reading.once(seen, NEXT, written.span())) {
                        next = next(written, at.part(NEXT));
                    }
                }
                case io.descoped.dc.dsl.api.Stop written -> {
                    if (reading.once(seen, STOP, written.span())) {
                        stop = stop(written, at.part(STOP));
                    }
                }
                case io.descoped.dc.dsl.api.Carry written -> carry.add(carry(written, at.part(CARRY)
                        .index(carry.size())));
                case io.descoped.dc.dsl.api.Restart written -> {
                    if (reading.once(seen, RESTART, written.span())) {
                        restart = restart(written, at.part(RESTART));
                    }
                }
            }
        }
        // the parser refuses a feed without its start or its next
        return new io.descoped.dc.api.model.api.Feed(id, parameters, url, lines.login(), lines.signer(), lines.fetch(),
                lines.headers(), lines.retry(), lines.accept(), start, steps.steps(feed.steps(), at), next, stop,
                carry, restart);
    }

    private Start start(io.descoped.dc.dsl.api.Start start, StepAddress at) {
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

    private Next next(io.descoped.dc.dsl.api.Next next, StepAddress at) {
        reading.put(at, next.span());
        reading.put(at.part("name"), next.name().span());
        return new Next(next.name().text(), QueryReader.query(reading, next.query(), at.part(QUERY)),
                ApiReader.add(reading, next, at));
    }

    /**
     * Reads a restart line, of a feed or a journey.
     *
     * @param restart the written line
     * @param at      its place
     * @return the restart of the model
     */
    public Restart restart(io.descoped.dc.dsl.api.Restart restart, StepAddress at) {
        reading.put(at, restart.span());
        reading.put(at.part("statuses"), restart.span());
        return new Restart(restart.statuses().stream().map(status -> Math.clamp(status.value(), 0, 999)).toList());
    }

    private Carry carry(io.descoped.dc.dsl.api.Carry carry, StepAddress at) {
        reading.put(at, carry.span());
        reading.put(at.part("name"), carry.name().span());
        if (carry.started() == null) {
            return new Carry(carry.name().text(), new CarryQuery(QueryReader.query(reading, carry.query(),
                    at.part(QUERY))));
        }
        Started started = carry.started();
        Duration minus = null;
        if (started.minus() != null) {
            reading.put(at.part("minus"), started.minus().span());
            minus = RequestLineReader.duration(reading, started.minus(), "the overlap of a carried time");
        }
        String pattern = null;
        if (started.pattern() != null) {
            reading.put(at.part("pattern"), started.pattern().span());
            pattern = ValueReader.plain(reading, started.pattern(), "the pattern of a carried time");
        }
        String zone = null;
        if (started.zone() != null) {
            reading.put(at.part("zone"), started.zone().span());
            zone = ValueReader.plain(reading, started.zone(), "the zone of a carried time");
        }
        return new Carry(carry.name().text(), new CarryStarted(minus, pattern, zone));
    }

    private Stop stop(io.descoped.dc.dsl.api.Stop stop, StepAddress at) {
        reading.put(at, stop.span());
        io.descoped.dc.api.model.Query left = QueryReader.query(reading, stop.left(), at.part("left"));
        io.descoped.dc.api.model.Query right = QueryReader.query(reading, stop.right(), at.part("right"));
        return new Stop(left, ApiReader.comparison(stop.comparison()), right);
    }
}
