package io.descoped.dc.dsl.model.api;

import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.FeedLine;
import io.descoped.dc.dsl.api.Next;
import io.descoped.dc.dsl.api.Started;
import io.descoped.dc.dsl.api.Stop;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;

import java.util.ArrayList;
import java.util.List;

/**
 * A request and a feed, the mirror of {@link RequestReader}: a request with its lines ({@link RequestLineWriter}) and
 * its steps, and a feed with its request lines, its start, its steps, its next and, when it has one, its stop.
 */
public final class RequestWriter {

    private static final String START = "start";
    private static final String QUERY = "query";
    private static final String PARAMETERS = "parameters";
    private static final String THE_PARAMETER = "the parameter";

    private final Printing printing;

    /**
     * A writer of requests and feeds for one printing.
     *
     * @param printing the printing
     */
    public RequestWriter(Printing printing) {
        this.printing = printing;
    }

    /**
     * Writes a request.
     *
     * @param request the request of the model
     * @return the written request
     */
    public io.descoped.dc.dsl.api.Request request(Request request) {
        StepAddress at = StepAddress.of(request.id());
        Name name = printing.name(request.id(), at, "id", "the function");
        List<Name> parameters = printing.names(request.parameters(), at, PARAMETERS, THE_PARAMETER);
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url",
                "the URL of " + Printing.named("function", request.id()));
        return new io.descoped.dc.dsl.api.Request(Printing.NO_SPAN, printing.trivia(at),
                ApiWriter.method(request.method()),
                name, parameters, url, new RequestLineWriter(printing, at, Printing.named("function", request.id()))
                        .lines(request.login(), request.signer(), request.fetch(), request.headers(), request.body(),
                                request.retry(),
                                request.accept()),
                new StepWriter(printing).steps(request.steps(), at, 0), Leading.NONE);
    }

    /**
     * Writes a feed.
     *
     * @param feed the feed of the model
     * @return the written feed
     */
    public io.descoped.dc.dsl.api.Feed feed(Feed feed) {
        StepAddress at = StepAddress.of(feed.id());
        String named = Printing.named("feed", feed.id());
        Name name = printing.name(feed.id(), at, "id", "the function");
        List<Name> parameters = printing.names(feed.parameters(), at, PARAMETERS, THE_PARAMETER);
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, feed.url(), at, "url", "the URL of " + named);
        List<FeedLine> paging = new ArrayList<>(3);
        paging.add(start(feed.start(), at.part(START), named));
        StepAddress next = at.part("next");
        paging.add(new Next(Printing.NO_SPAN, printing.trivia(next),
                printing.name(feed.next().name(), next, "name", "the next value"),
                QueryWriter.query(printing, feed.next().query(), next.part(QUERY)),
                ValueWriter.offset(printing, feed.next().add(), next)));
        if (feed.stop() != null) {
            StepAddress stop = at.part("stop");
            paging.add(new Stop(Printing.NO_SPAN, printing.trivia(stop),
                    QueryWriter.query(printing, feed.stop().left(), stop.part("left")),
                    ApiWriter.comparison(feed.stop().comparison()),
                    QueryWriter.query(printing, feed.stop().right(), stop.part("right"))));
        }
        for (int i = 0; i < feed.carry().size(); i++) {
            Carry carry = feed.carry().get(i);
            StepAddress line = at.part("carry").index(i);
            Name carried = printing.name(carry.name(), line, "name", "the carried value");
            paging.add(switch (carry.value()) {
                case CarryQuery(var query) -> new io.descoped.dc.dsl.api.Carry(Printing.NO_SPAN,
                        printing.trivia(line), carried, QueryWriter.query(printing, query, line.part(QUERY)), null);
                case CarryStarted(var minus, var pattern, var zone) -> new io.descoped.dc.dsl.api.Carry(
                        Printing.NO_SPAN, printing.trivia(line), carried, null, new Started(Printing.NO_SPAN,
                        minus == null ? null : RequestLineWriter.duration(printing, minus, line, "minus",
                                "the overlap of the carried time " + carry.name()),
                        pattern == null ? null : ValueWriter.plain(printing, pattern, line, "pattern",
                                "the pattern of the carried time " + carry.name()),
                        zone == null ? null : ValueWriter.plain(printing, zone, line, "zone",
                                "the zone of the carried time " + carry.name())));
            });
        }
        if (feed.restart() != null) {
            paging.add(restart(feed.restart(), printing.trivia(at.part("restart"))));
        }
        return new io.descoped.dc.dsl.api.Feed(Printing.NO_SPAN, printing.trivia(at), name, parameters, url,
                new RequestLineWriter(printing, at, named)
                        .lines(feed.login(), feed.signer(), feed.fetch(), feed.headers(), null, feed.retry(),
                                feed.accept()),
                paging, new StepWriter(printing).steps(feed.steps(), at, 0), Leading.NONE);
    }

    /**
     * Writes a restart line, of a feed or a journey.
     *
     * @param restart the restart of the model
     * @param trivia  the notes before it
     * @return the written line
     */
    public static io.descoped.dc.dsl.api.Restart restart(Restart restart, Trivia trivia) {
        return new io.descoped.dc.dsl.api.Restart(Printing.NO_SPAN, trivia,
                restart.statuses().stream().map(Printing::integer).toList());
    }

    private io.descoped.dc.dsl.api.Start start(Start start, StepAddress at, String named) {
        Name name = printing.name(start.name(), at, "name", "the paging value");
        if (start.value() != null) {
            return new io.descoped.dc.dsl.api.Start(Printing.NO_SPAN, printing.trivia(at), name,
                    ValueWriter.value(printing, start.value(), at, "value", "the start of " + named), null, null);
        }
        return new io.descoped.dc.dsl.api.Start(Printing.NO_SPAN, printing.trivia(at), name, null,
                ValueWriter.value(printing, start.url(), at, "url", "the URL of the start of " + named),
                QueryWriter.query(printing, start.query(), at.part(QUERY)));
    }
}
