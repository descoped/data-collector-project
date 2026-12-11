package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.Accept;
import io.descoped.dc.dsl.api.Body;
import io.descoped.dc.dsl.api.BodyEncoding;
import io.descoped.dc.dsl.api.Code;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Part;
import io.descoped.dc.dsl.api.Retry;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The lines of one request: <code>auth</code> once, the login the request uses; <code>signed by</code> once, its own
 * signer; <code>fetch with</code> once, its fetcher; the header lines of the same name
 * collect into that name's list, in order; all
 * <code>part</code> lines make one multipart body; one <code>accept</code> line is one accept, and a single code is a
 * range of one.
 */
public final class RequestLineReader {

    private static final int MIN_STATUS = 100;
    private static final int MAX_STATUS = 599;
    private static final int NO_STATUS = -1;
    // what a field takes after a diagnostic, so that the reading goes on
    private static final int STAND_IN_STATUS = 200;
    private static final Duration STAND_IN_DURATION = Duration.ofSeconds(1);
    private static final long SECONDS_PER_MINUTE = 60;
    private static final long SECONDS_PER_HOUR = 3600;
    private static final String BODY = "body";
    private static final String VALUE = "value";
    private static final String SIGNER = "signer";

    private final Reading reading;
    private final StepAddress at;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, List<Value>> headers = new LinkedHashMap<>();
    private final List<io.descoped.dc.api.model.api.Part> parts = new ArrayList<>();
    private final List<io.descoped.dc.api.model.api.Accept> accept = new ArrayList<>();
    private RequestBody body;
    private Span bodySpan;
    private Span firstPart;
    private Span lastPart;
    private io.descoped.dc.api.model.api.Retry retry;
    private String login;
    private Signer signer;
    private Fetch fetch;

    // at: the address of the request
    public RequestLineReader(Reading reading, StepAddress at) {
        this.reading = reading;
        this.at = at;
    }

    public void read(List<RequestLine> lines) {
        for (RequestLine line : lines) {
            switch (line) {
                case HeaderLine header -> header(header);
                case RequestAuth auth -> auth(auth);
                case SignedBy signed when reading.once(seen, "signed", signed.span()) ->
                        signer = SignerReader.read(reading, signed, at.part(SIGNER),
                                name -> at.part(SIGNER).part("arguments").key(name));
                case FetchWith written when reading.once(seen, "fetch", written.span()) ->
                        fetch = FetchReader.read(reading, written, at.part("fetch"));
                // the guards of the cases above report a second one of their line
                case SignedBy _, FetchWith _ -> { }
                case Body written -> body(written);
                case Part part -> part(part);
                case Retry written -> retry(written);
                case Accept written -> accept(written);
            }
        }
        // the parser refuses a body with parts
        if (bodySpan == null && firstPart != null) {
            reading.put(at.part(BODY), firstPart, lastPart);
        }
    }

    public String login() {
        return login;
    }

    public Signer signer() {
        return signer;
    }

    public Fetch fetch() {
        return fetch;
    }

    public Map<String, List<Value>> headers() {
        return headers;
    }

    public RequestBody body() {
        if (body != null || parts.isEmpty()) {
            return body;
        }
        return new Multipart(parts);
    }

    public io.descoped.dc.api.model.api.Retry retry() {
        return retry;
    }

    public List<io.descoped.dc.api.model.api.Accept> accept() {
        return accept;
    }

    private void auth(RequestAuth auth) {
        if (reading.once(seen, "auth", auth.span())) {
            reading.put(at.part("login"), auth.name().span());
            login = auth.name().text();
        }
    }

    private void header(HeaderLine header) {
        String name = reading.stringOrName(header.name(), "the name of the header");
        List<Value> values = headers.computeIfAbsent(name, _ -> new ArrayList<>());
        reading.put(at.part("headers").key(name).index(values.size()), header.value().span());
        values.add(ValueReader.value(reading, header.value()));
    }

    private void body(Body body) {
        if (!reading.once(seen, BODY, body.span())) {
            return;
        }
        bodySpan = body.span();
        StepAddress field = at.part(BODY);
        reading.put(field, body.span());
        reading.put(field.part(VALUE), body.value().span());
        Value value = ValueReader.value(reading, body.value());
        this.body = body.encoding() == BodyEncoding.FORM ? new Form(value) : new Text(value);
    }

    private void part(Part part) {
        if (firstPart == null) {
            firstPart = part.span();
        }
        lastPart = part.span();
        StepAddress field = at.part(BODY).part("parts").index(parts.size());
        reading.put(field, part.span());
        reading.put(field.part(VALUE), part.value().span());
        Value file = null;
        if (part.file() != null) {
            reading.put(field.part("file"), part.file().span());
            file = ValueReader.value(reading, part.file());
        }
        String charset = null;
        if (part.charset() != null) {
            reading.put(field.part("charset"), part.charset().span());
            charset = ValueReader.name(reading, part.charset(), "the charset of the part '"
                    + Reading.shown(part.name().text()) + "'");
        }
        parts.add(new io.descoped.dc.api.model.api.Part(reading.stringOrName(part.name(), "the name of the part"), file,
                ValueReader.value(reading, part.value()), charset));
    }

    private void retry(Retry retry) {
        if (!reading.once(seen, "retry", retry.span())) {
            return;
        }
        reading.put(at.part("retry"), retry.span());
        int status = status(retry.status());
        this.retry = new io.descoped.dc.api.model.api.Retry(status == NO_STATUS ? STAND_IN_STATUS : status,
                duration(reading, retry.every(), "a retry"));
    }

    private void accept(Accept accept) {
        StepAddress field = at.part("accept").index(this.accept.size());
        reading.put(field, accept.span());
        List<StatusRange> codes = new ArrayList<>(accept.codes().size());
        for (int i = 0; i < accept.codes().size(); i++) {
            Code code = accept.codes().get(i);
            reading.put(field.part("codes").index(i), code.span());
            codes.add(range(code));
        }
        AcceptWhen when = null;
        if (accept.when() != null) {
            when = when(accept, field.part("when"));
        }
        this.accept.add(new io.descoped.dc.api.model.api.Accept(codes, when));
    }

    private AcceptWhen when(Accept accept, StepAddress field) {
        reading.put(field, accept.when().span(), accept.values().getLast().span());
        io.descoped.dc.api.model.Query query = QueryReader.query(reading, accept.when(), field.part("query"));
        List<String> values = new ArrayList<>(accept.values().size());
        for (int i = 0; i < accept.values().size(); i++) {
            StringLiteral value = accept.values().get(i);
            reading.put(field.part("values").index(i), value.span());
            values.add(ValueReader.plain(reading, value, "a value of an accept line"));
        }
        return new AcceptWhen(query, values);
    }

    private StatusRange range(Code code) {
        int from = status(code.from());
        int to = code.to() == null ? from : status(code.to());
        if (from == NO_STATUS || to == NO_STATUS) {
            return new StatusRange(STAND_IN_STATUS, STAND_IN_STATUS);
        }
        if (from > to) {
            reading.report(ModelCodes.REVERSED_RANGE, code.span(), "the range of status codes "
                    + Reading.shown(code.from().written()) + ".." + Reading.shown(code.to().written())
                    + " starts above its end");
            return new StatusRange(to, from);
        }
        return new StatusRange(from, to);
    }

    // a status code, or NO_STATUS when it is out of its range
    private int status(IntegerLiteral code) {
        if (code.value() < MIN_STATUS || code.value() > MAX_STATUS) {
            reading.report(ModelCodes.OUT_OF_RANGE, code.span(), "the status code " + Reading.shown(code.written())
                    + " is not from " + MIN_STATUS + " to " + MAX_STATUS);
            return NO_STATUS;
        }
        return (int) code.value();
    }

    /**
     * A duration of the text, longer than zero: one too long, negative or zero is reported and read as one second, so
     * that the reading goes on.
     *
     * @param reading the reading
     * @param every   the duration as written
     * @param what    what waits, for a message: "a retry"
     * @return the duration
     */
    public static Duration duration(Reading reading, DurationLiteral every, String what) {
        long amount = every.amount();
        long secondsPer = switch (every.unit()) {
            case "m" -> SECONDS_PER_MINUTE;
            case "h" -> SECONDS_PER_HOUR;
            default -> 1;
        };
        if (amount > Long.MAX_VALUE / secondsPer) {
            reading.report(ModelCodes.OUT_OF_RANGE, every.span(), "the duration " + Reading.shown(every.written())
                    + " is too long");
            return STAND_IN_DURATION;
        }
        if (amount < 0) {
            reading.report(ModelCodes.OUT_OF_RANGE, every.span(), "the duration " + Reading.shown(every.written())
                    + " is negative; " + what + " waits longer than zero");
            return STAND_IN_DURATION;
        }
        if (amount == 0) {
            reading.report(ModelCodes.OUT_OF_RANGE, every.span(), "the duration " + Reading.shown(every.written())
                    + " is zero; " + what + " waits longer than zero");
            return STAND_IN_DURATION;
        }
        return "ms".equals(every.unit()) ? Duration.ofMillis(amount) : Duration.ofSeconds(amount * secondsPer);
    }
}
