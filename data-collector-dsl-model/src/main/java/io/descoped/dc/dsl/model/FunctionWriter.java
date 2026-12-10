package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.FeedLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Method;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Next;
import io.descoped.dc.dsl.syntax.Stop;

import java.util.ArrayList;
import java.util.List;

/**
 * Functions, the mirror of {@link FunctionReader}: the start function first, since the text starts at its first
 * function, then the others in their order, each with its parameters; a request with its lines
 * ({@link RequestLineWriter}) and its steps, and a feed with its request lines, its start, its steps, its next and,
 * when it has one, its stop.
 */
final class FunctionWriter {

    private static final String START = "start";
    private static final String QUERY = "query";
    private static final String PARAMETERS = "parameters";
    private static final String THE_PARAMETER = "the parameter";

    private final Printing printing;

    FunctionWriter(Printing printing) {
        this.printing = printing;
    }

    List<io.descoped.dc.dsl.syntax.Function> functions(Specification specification) {
        List<io.descoped.dc.dsl.syntax.Function> written = new ArrayList<>(specification.functions().size());
        if (specification.functions().isEmpty()) {
            printing.report(PrintCodes.NO_FUNCTION, null, "functions", "the specification has no function; the"
                    + " text has at least one");
            return written;
        }
        Function start = specification.functions().get(specification.start());
        if (start == null) {
            printing.report(PrintCodes.UNKNOWN_START, null, START, "the start '"
                    + Printing.shown(specification.start()) + "' is not a function of the specification; the text"
                    + " starts at its first function");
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
            case Request request -> request(request);
            case Feed feed -> feed(feed);
            case Crawl crawl -> CrawlWriter.crawl(printing, crawl);
            case Journey journey -> JourneyWriter.journey(printing, journey);
        };
    }

    private io.descoped.dc.dsl.syntax.Request request(Request request) {
        StepAddress at = StepAddress.of(request.id());
        Name name = printing.name(request.id(), at, "id", "the function");
        List<Name> parameters = printing.names(request.parameters(), at, PARAMETERS, THE_PARAMETER);
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url",
                "the URL of " + Printing.named("function", request.id()));
        return new io.descoped.dc.dsl.syntax.Request(Printing.NO_SPAN, Printing.NO_TRIVIA, method(request.method()),
                name, parameters, url, new RequestLineWriter(printing, at, Printing.named("function", request.id()))
                        .lines(request.login(), request.signer(), request.fetch(), request.headers(), request.body(),
                                request.retry(),
                                request.accept()),
                new StepWriter(printing).steps(request.steps(), at, 0), Leading.NONE);
    }

    private io.descoped.dc.dsl.syntax.Feed feed(Feed feed) {
        StepAddress at = StepAddress.of(feed.id());
        String named = Printing.named("feed", feed.id());
        Name name = printing.name(feed.id(), at, "id", "the function");
        List<Name> parameters = printing.names(feed.parameters(), at, PARAMETERS, THE_PARAMETER);
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, feed.url(), at, "url", "the URL of " + named);
        List<FeedLine> paging = new ArrayList<>(3);
        paging.add(start(feed.start(), at.part(START), named));
        StepAddress next = at.part("next");
        paging.add(new Next(Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.name(feed.next().name(), next, "name", "the next value"),
                QueryWriter.query(printing, feed.next().query(), next.part(QUERY)),
                ValueWriter.offset(printing, feed.next().add(), next)));
        if (feed.stop() != null) {
            StepAddress stop = at.part("stop");
            paging.add(new Stop(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    QueryWriter.query(printing, feed.stop().left(), stop.part("left")),
                    comparison(feed.stop().comparison()),
                    QueryWriter.query(printing, feed.stop().right(), stop.part("right"))));
        }
        return new io.descoped.dc.dsl.syntax.Feed(Printing.NO_SPAN, Printing.NO_TRIVIA, name, parameters, url,
                new RequestLineWriter(printing, at, named)
                        .lines(feed.login(), feed.signer(), feed.fetch(), feed.headers(), null, feed.retry(),
                                feed.accept()),
                paging, new StepWriter(printing).steps(feed.steps(), at, 0), Leading.NONE);
    }

    private io.descoped.dc.dsl.syntax.Start start(Start start, StepAddress at, String named) {
        Name name = printing.name(start.name(), at, "name", "the paging value");
        if (start.value() != null) {
            return new io.descoped.dc.dsl.syntax.Start(Printing.NO_SPAN, Printing.NO_TRIVIA, name,
                    ValueWriter.value(printing, start.value(), at, "value", "the start of " + named), null, null);
        }
        return new io.descoped.dc.dsl.syntax.Start(Printing.NO_SPAN, Printing.NO_TRIVIA, name, null,
                ValueWriter.value(printing, start.url(), at, "url", "the URL of the start of " + named),
                QueryWriter.query(printing, start.query(), at.part(QUERY)));
    }

    static Method method(io.descoped.dc.api.model.api.Method method) {
        return switch (method) {
            case GET -> Method.GET;
            case POST -> Method.POST;
            case PUT -> Method.PUT;
            case DELETE -> Method.DELETE;
        };
    }

    static io.descoped.dc.dsl.syntax.Comparison comparison(Comparison comparison) {
        return switch (comparison) {
            case EQUAL -> io.descoped.dc.dsl.syntax.Comparison.EQUAL;
            case NOT_EQUAL -> io.descoped.dc.dsl.syntax.Comparison.NOT_EQUAL;
            case LESS -> io.descoped.dc.dsl.syntax.Comparison.LESS;
            case LESS_OR_EQUAL -> io.descoped.dc.dsl.syntax.Comparison.LESS_OR_EQUAL;
            case GREATER -> io.descoped.dc.dsl.syntax.Comparison.GREATER;
            case GREATER_OR_EQUAL -> io.descoped.dc.dsl.syntax.Comparison.GREATER_OR_EQUAL;
        };
    }
}
