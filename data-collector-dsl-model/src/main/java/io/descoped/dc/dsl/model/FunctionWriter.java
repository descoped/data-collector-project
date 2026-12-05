package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Cursor;
import io.descoped.dc.dsl.syntax.KeepPages;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Method;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.PaginateLine;
import io.descoped.dc.dsl.syntax.ReadAhead;
import io.descoped.dc.dsl.syntax.UntilExpression;
import io.descoped.dc.dsl.syntax.UntilNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Functions, the mirror of {@link FunctionReader}: the start function first, since the text starts at its first
 * function, then the others in their order; a request with its lines ({@link RequestLineWriter}) and its steps, and
 * a paginate with its lines, in the order cursor, until, read-ahead, keep-pages, and its call. A paginate that reads
 * no positions ahead has no <code>read-ahead</code> line, and one that keeps no pages no <code>keep-pages</code>.
 */
final class FunctionWriter {

    private static final String UNTIL = "until";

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
            printing.report(PrintCodes.UNKNOWN_START, null, "start", "the start '"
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
            case Paginate paginate -> paginate(paginate);
        };
    }

    private io.descoped.dc.dsl.syntax.Request request(Request request) {
        StepAddress at = StepAddress.of(request.id());
        Name name = printing.name(request.id(), at, "id", "the function");
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url",
                "the URL of " + Printing.named("function", request.id()));
        return new io.descoped.dc.dsl.syntax.Request(Printing.NO_SPAN, Printing.NO_TRIVIA, method(request.method()),
                name, url, new RequestLineWriter(printing, at, Printing.named("function", request.id()))
                        .lines(request.login(), request.headers(), request.body(), request.retry(), request.accept()),
                new StepWriter(printing, request.id()).steps(request.steps(), at, 0), Leading.NONE);
    }

    private io.descoped.dc.dsl.syntax.Paginate paginate(Paginate paginate) {
        StepAddress at = StepAddress.of(paginate.id());
        Name name = printing.name(paginate.id(), at, "id", "the function");
        List<PaginateLine> lines = new ArrayList<>(4);
        StepAddress cursor = at.part("cursor");
        lines.add(new Cursor(Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.name(paginate.cursor().alias(), cursor, "alias", "the cursor"),
                printing.name(paginate.cursor().variable(), cursor, "variable", "the variable of the cursor")));
        lines.add(switch (paginate.until()) {
            case IsNull isNull -> new UntilNull(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(isNull.variable(),
                    at.part(UNTIL), "variable", "the variable of 'until'"));
            case IsTrue isTrue -> new UntilExpression(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    ValueWriter.expression(printing, isTrue.expression(), at.part(UNTIL), "expression",
                            "the condition of " + Printing.named("paginate", paginate.id())));
        });
        if (paginate.readAhead() > 0) {
            lines.add(new ReadAhead(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(paginate.readAhead())));
        }
        if (paginate.keepPages()) {
            lines.add(new KeepPages(Printing.NO_SPAN, Printing.NO_TRIVIA));
        }
        return new io.descoped.dc.dsl.syntax.Paginate(Printing.NO_SPAN, Printing.NO_TRIVIA, name, lines,
                new StepWriter(printing, paginate.id()).call(paginate.page(), at.step(SourceMap.PAGE, 0)),
                Leading.NONE);
    }

    static Method method(io.descoped.dc.api.model.Method method) {
        return switch (method) {
            case GET -> Method.GET;
            case POST -> Method.POST;
            case PUT -> Method.PUT;
            case DELETE -> Method.DELETE;
        };
    }
}
