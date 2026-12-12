package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.Body;
import io.descoped.dc.dsl.api.BodyEncoding;
import io.descoped.dc.dsl.api.Code;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.StringLiteral;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The lines of one request, the mirror of {@link RequestLineReader}: the values of a header are one line each, in
 * order; a multipart body is its <code>part</code> lines; one {@link Accept} is one <code>accept</code> line, and a
 * range of one code is the code alone; a retry waits for a duration in the largest unit that gives it exactly. The
 * lines are in the order auth, signed by, fetch with, headers, body or parts, retry, accept.
 */
public final class RequestLineWriter {

    private static final long MILLIS_PER_SECOND = 1000;
    private static final long NANOS_PER_MILLI = 1_000_000;
    private static final long SECONDS_PER_MINUTE = 60;
    private static final long SECONDS_PER_HOUR = 3600;
    private static final String BODY = "body";
    private static final String VALUE = "value";
    private static final String EVERY = "every";
    private static final String SECONDS = "s";

    private final Printing printing;
    private final StepAddress at;
    private final String owner;
    private final List<RequestLine> lines = new ArrayList<>();

    // at: the address of the request; owner: the request, for a message ("the function 'page'")
    public RequestLineWriter(Printing printing, StepAddress at, String owner) {
        this.printing = printing;
        this.at = at;
        this.owner = owner;
    }

    /**
     * The lines of a request.
     *
     * @param login  the id of the login the request uses, or {@code null}
     * @param signer the request's own signer, or {@code null}
     * @param fetch  the request's fetcher, or {@code null} for http
     */
    public List<RequestLine> lines(String login, Signer signer, Fetch fetch, Map<String, List<Value>> headers,
                            RequestBody body, Retry retry, List<Accept> accept) {
        if (login != null) {
            printing.uses(AuthFeature.NAME, () -> at, "login");
            lines.add(new RequestAuth(Printing.NO_SPAN, printing.trivia(at.part("login")),
                    printing.name(login, at, "login", "the login")));
        }
        if (signer != null) {
            lines.add(ValueWriter.signer(printing, signer, at, "signer", owner));
        }
        if (fetch != null) {
            lines.add(ValueWriter.fetch(printing, fetch, at, owner));
        }
        headers(printing, headers, at, "headers", lines);
        if (body != null) {
            body(body);
        }
        if (retry != null) {
            retry(retry);
        }
        for (int i = 0; i < accept.size(); i++) {
            accept(accept.get(i), at.part("accept").index(i));
        }
        return lines;
    }

    /**
     * The header lines of a map of headers, one for each value, in order.
     *
     * @param address the address of the record whose field the headers are, {@code null} for the specification
     */
    public static void headers(Printing printing, Map<String, List<Value>> headers, StepAddress address, String field,
                        List<? super HeaderLine> lines) {
        headers.forEach((name, values) -> {
            Name written = printing.stringOrName(name, address, field, "the header");
            for (int i = 0; i < values.size(); i++) {
                Value value = values.get(i);
                // a header of a request or a login has a place for notes; one of the source has not
                lines.add(new HeaderLine(Printing.NO_SPAN, address == null ? Printing.NO_TRIVIA
                        : printing.trivia(address.part(field).key(name).index(i)), written, ValueWriter.value(printing,
                        value, address, field, Printing.named("header", name) + " has a value that")));
            }
        });
    }

    private void body(RequestBody body) {
        StepAddress field = at.part(BODY);
        switch (body) {
            case Text(var value) -> lines.add(body(BodyEncoding.TEXT, value, field));
            case Form(var value) -> lines.add(body(BodyEncoding.FORM, value, field));
            case Multipart(var parts) -> {
                if (parts.isEmpty()) {
                    printing.report(PrintCodes.EMPTY_MULTIPART, at, BODY, "the multipart body of "
                            + owner + " has no part; the text writes a multipart body"
                            + " as its part lines");
                }
                for (int i = 0; i < parts.size(); i++) {
                    lines.add(part(parts.get(i), field.part("parts").index(i)));
                }
            }
        }
    }

    private Body body(BodyEncoding encoding, Value value, StepAddress field) {
        return new Body(Printing.NO_SPAN, Printing.NO_TRIVIA, encoding,
                ValueWriter.value(printing, value, field, VALUE, "the body of " + owner));
    }

    private io.descoped.dc.dsl.api.Part part(Part part, StepAddress field) {
        String what = Printing.named("part", part.name());
        io.descoped.dc.dsl.syntax.Value file = part.file() == null ? null
                : ValueWriter.value(printing, part.file(), field, "file", "the file name of " + what);
        StringLiteral charset = part.charset() == null ? null
                : ValueWriter.plain(printing, part.charset(), field, "charset", "the charset of " + what);
        return new io.descoped.dc.dsl.api.Part(Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.stringOrName(part.name(), field, "name", "the part"), file,
                ValueWriter.value(printing, part.value(), field, VALUE, "the value of " + what), charset);
    }

    private void retry(Retry retry) {
        lines.add(new io.descoped.dc.dsl.api.Retry(Printing.NO_SPAN, Printing.NO_TRIVIA,
                Printing.integer(retry.status()), duration(printing, retry.every(), at.part("retry"), EVERY,
                "the wait of the retry of " + owner)));
    }

    // the largest unit that gives the duration in a whole number; a model's duration is longer than zero
    /**
     * A duration of the model in the largest unit that gives it in a whole number; one that no unit gives, or that is
     * longer than the language writes, is reported and written as one second.
     *
     * @param printing the printing
     * @param every    the duration, longer than zero
     * @param field    its place in the model
     * @param name     the name of its field
     * @param what     what it is, for a message: "the wait of the retry of the function 'a'"
     * @return the duration as written
     */
    public static DurationLiteral duration(Printing printing, Duration every, StepAddress field, String name, String what) {
        long seconds = every.getSeconds();
        long nanos = every.getNano();
        if (nanos == 0) {
            if (seconds % SECONDS_PER_HOUR == 0) {
                return duration(seconds / SECONDS_PER_HOUR, "h");
            }
            return seconds % SECONDS_PER_MINUTE == 0 ? duration(seconds / SECONDS_PER_MINUTE, "m")
                    : duration(seconds, SECONDS);
        }
        if (nanos % NANOS_PER_MILLI != 0) {
            printing.report(PrintCodes.INEXACT_DURATION, field, name, what
                    + " is " + every + ", which no unit of the language"
                    + " (ms, s, m, h) gives in a whole number");
            return duration(1, SECONDS);
        }
        long millis = nanos / NANOS_PER_MILLI;
        if (seconds > (Long.MAX_VALUE - millis) / MILLIS_PER_SECOND) {
            printing.report(PrintCodes.OUT_OF_RANGE, field, name, what
                    + " is " + every + ", more milliseconds, its only exact"
                    + " unit, than the language writes");
            return duration(1, SECONDS);
        }
        return duration(seconds * MILLIS_PER_SECOND + millis, "ms");
    }

    private static DurationLiteral duration(long amount, String unit) {
        return new DurationLiteral(Printing.NO_SPAN, amount + unit, amount, unit);
    }

    private void accept(Accept accept, StepAddress field) {
        List<Code> codes = new ArrayList<>(accept.codes().size());
        for (StatusRange range : accept.codes()) {
            codes.add(new Code(Printing.NO_SPAN, Printing.integer(range.from()),
                    range.from() == range.to() ? null : Printing.integer(range.to())));
        }
        AcceptWhen when = accept.when();
        io.descoped.dc.dsl.api.Query query = null;
        List<StringLiteral> values = new ArrayList<>();
        if (when != null) {
            StepAddress whenField = field.part("when");
            query = QueryWriter.query(printing, when.query(), whenField.part("query"));
            for (String value : when.values()) {
                values.add(ValueWriter.plain(printing, value, whenField, "values", "a value of an accept line"));
            }
        }
        lines.add(new io.descoped.dc.dsl.api.Accept(Printing.NO_SPAN, Printing.NO_TRIVIA, codes, query, values));
    }
}
