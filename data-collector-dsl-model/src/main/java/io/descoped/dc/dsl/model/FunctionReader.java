package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Condition;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Cursor;
import io.descoped.dc.dsl.syntax.KeepPages;
import io.descoped.dc.dsl.syntax.PaginateLine;
import io.descoped.dc.dsl.syntax.ReadAhead;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.UntilExpression;
import io.descoped.dc.dsl.syntax.UntilNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Functions: a request, with its lines ({@link RequestLineReader}) and its steps, and a paginate, with its lines and
 * its call. A function is at {@code StepAddress.of(id)} in the source map, from its first word.
 */
final class FunctionReader {

    // what a paginate without a cursor takes, so that the reading goes on
    private static final String STAND_IN = "-";
    private static final String CURSOR = "cursor";
    private static final String UNTIL = "until";

    private final Reading reading;
    private final StepReader steps;

    FunctionReader(Reading reading) {
        this.reading = reading;
        this.steps = new StepReader(reading);
    }

    io.descoped.dc.api.model.Function function(io.descoped.dc.dsl.syntax.Function function) {
        reading.startFunction();
        return switch (function) {
            case Request request -> request(request);
            case io.descoped.dc.dsl.syntax.Paginate paginate -> paginate(paginate);
        };
    }

    private io.descoped.dc.api.model.Request request(Request request) {
        String id = request.name().text();
        StepAddress at = start(id, request.span(), request.name().span(), SourceMap.STEPS);
        reading.put(at.part("url"), request.url().span());
        io.descoped.dc.api.model.Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at, Reading.block("request", request.name()));
        lines.read(request.lines());
        return new io.descoped.dc.api.model.Request(id, method(request.method()), url, lines.login(), lines.headers(),
                lines.body(), lines.retry(), lines.accept(), steps.steps(request.steps(), at));
    }

    private io.descoped.dc.api.model.Paginate paginate(io.descoped.dc.dsl.syntax.Paginate paginate) {
        String id = paginate.name().text();
        StepAddress at = start(id, paginate.span(), paginate.name().span(), SourceMap.PAGE);
        PaginateLines lines = new PaginateLines(Reading.block("paginate", paginate.name()));
        for (PaginateLine line : paginate.lines()) {
            line(lines, line, at);
        }
        if (lines.cursor == null) {
            missing(paginate, CURSOR);
            lines.cursor = new io.descoped.dc.api.model.Cursor(STAND_IN, STAND_IN);
        }
        if (lines.until == null) {
            missing(paginate, UNTIL);
            lines.until = new IsNull(STAND_IN);
        }
        StepAddress page = at.step(SourceMap.PAGE, 0);
        reading.put(page, paginate.call().span());
        return new io.descoped.dc.api.model.Paginate(id, lines.cursor, lines.until, lines.readAhead,
                lines.keepPages, steps.call(paginate.call(), page));
    }

    private void line(PaginateLines lines, PaginateLine line, StepAddress at) {
        switch (line) {
            case Cursor cursor -> {
                if (first(lines, CURSOR, cursor.span(), at.part(CURSOR))) {
                    lines.cursor = new io.descoped.dc.api.model.Cursor(cursor.name().text(), cursor.variable().text());
                }
            }
            case UntilNull until -> {
                if (first(lines, UNTIL, until.span(), at.part(UNTIL))) {
                    lines.until = new IsNull(until.variable().text());
                }
            }
            case UntilExpression until -> {
                if (first(lines, UNTIL, until.span(), at.part(UNTIL))) {
                    lines.until = new IsTrue(new io.descoped.dc.api.model.Expression(until.condition().source()));
                }
            }
            case ReadAhead readAhead -> {
                if (first(lines, "read-ahead", readAhead.span(), at.part("readAhead"))) {
                    lines.readAhead = readAhead(readAhead);
                }
            }
            case KeepPages keepPages -> {
                if (first(lines, "keep-pages", keepPages.span(), at.part("keepPages"))) {
                    lines.keepPages = true;
                }
            }
        }
    }

    private boolean first(PaginateLines lines, String word, Span span, StepAddress field) {
        if (!reading.once(lines.seen, word, span, lines.block)) {
            return false;
        }
        reading.put(field, span);
        return true;
    }

    private int readAhead(ReadAhead readAhead) {
        long positions = readAhead.positions().value();
        if (positions > Integer.MAX_VALUE) {
            reading.report(ModelCodes.OUT_OF_RANGE, readAhead.positions().span(), "read-ahead "
                    + Reading.shown(readAhead.positions().written()) + " is larger than " + Integer.MAX_VALUE);
            return 0;
        }
        if (positions < 0) {
            reading.report(ModelCodes.OUT_OF_RANGE, readAhead.positions().span(), "read-ahead "
                    + Reading.shown(readAhead.positions().written()) + " is below 0");
            return 0;
        }
        return (int) positions;
    }

    private void missing(io.descoped.dc.dsl.syntax.Paginate paginate, String word) {
        reading.report(ModelCodes.MISSING_LINE, paginate.name().span(), Reading.block("paginate", paginate.name())
                + " has no '" + word + "' line");
    }

    // the function's places: the whole of it, and its name
    private StepAddress start(String id, Span span, Span name, String stepField) {
        StepAddress at = StepAddress.of(id);
        reading.put(at, span);
        reading.put(new SourceMap.Key(SourceMap.Key.FUNCTION_NAME, id, null, 0), name);
        reading.stepField(id, stepField);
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

    // the lines of one paginate as they are read
    private static final class PaginateLines {
        private final String block;
        private final Map<String, Span> seen = new HashMap<>();
        private io.descoped.dc.api.model.Cursor cursor;
        private Condition until;
        private int readAhead;
        private boolean keepPages;

        private PaginateLines(String block) {
            this.block = block;
        }
    }
}
