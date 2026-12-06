package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.LoginOrigin;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One login (<code>auth</code>): its requests, each read as the lines of a request are ({@link RequestLineReader}),
 * with its <code>next</code> lines, whose names are the login's own and unique in it, and at most one
 * <code>expires</code>; then its <code>header</code> lines, collected by name as a request's are; then its
 * <code>for</code> lines, the origins of its headers beside the source's. A login is at
 * {@code StepAddress.login(id)} in the source map, from its first word; its requests at
 * {@code .part("requests").index(i)}, its origins at {@code .part("origins").index(i)}.
 */
final class LoginReader {

    // what a login without a header takes, so that the reading goes on


    private final Reading reading;

    LoginReader(Reading reading) {
        this.reading = reading;
    }

    Login read(Auth auth) {
        String id = auth.name().text();
        StepAddress at = StepAddress.login(id);
        reading.put(at, auth.span());
        String block = Reading.block("login", auth.name());
        Map<String, Span> nextNames = new HashMap<>();
        List<LoginRequest> requests = new ArrayList<>(auth.requests().size());
        for (int i = 0; i < auth.requests().size(); i++) {
            requests.add(request(auth.requests().get(i), at.part("requests").index(i),
                    "the request " + (i + 1) + " of " + block, nextNames));
        }
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        for (HeaderLine header : auth.headers()) {
            String name = reading.stringOrName(header.name(), "the name of the header");
            List<Value> values = headers.computeIfAbsent(name, _ -> new ArrayList<>());
            reading.put(at.part("headers").key(name).index(values.size()), header.value().span());
            values.add(ValueReader.value(reading, header.value()));
        }
        List<Value> origins = new ArrayList<>(auth.origins().size());
        for (LoginOrigin origin : auth.origins()) {
            reading.put(at.part("origins").index(origins.size()), origin.span());
            origins.add(ValueReader.value(reading, origin.origin()));
        }
        // the parser refuses a login without a header
        return new Login(id, requests, headers, origins);
    }

    private LoginRequest request(AuthRequest request, StepAddress at, String block, Map<String, Span> nextNames) {
        reading.put(at, request.span());
        reading.put(at.part("url"), request.url().span());
        Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at, block);
        lines.read(request.lines());
        List<Next> next = new ArrayList<>();
        Map<String, Span> seen = new HashMap<>();
        Query expires = null;
        for (AuthStep step : request.steps()) {
            switch (step) {
                case io.descoped.dc.dsl.syntax.Next line -> {
                    StepAddress field = at.part("next").index(next.size());
                    reading.put(field, line.span());
                    reading.put(field.part("name"), line.name().span());
                    reading.unique(nextNames, line.name(), ModelCodes.DUPLICATE_NEXT, "the next value");
                    next.add(new Next(line.name().text(), QueryReader.query(reading, line.query(),
                            field.part("query")), FunctionReader.add(reading, line, field)));
                }
                case Expires line -> {
                    if (reading.once(seen, "expires", line.span(), block)) {
                        expires = QueryReader.query(reading, line.seconds(), at.part("expires"));
                    }
                }
            }
        }
        return new LoginRequest(FunctionReader.method(request.method()), url, lines.headers(), lines.signer(),
                lines.body(),
                lines.retry(), lines.accept(), next, expires);
    }
}
