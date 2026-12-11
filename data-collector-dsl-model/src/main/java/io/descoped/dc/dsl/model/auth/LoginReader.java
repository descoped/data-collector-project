package io.descoped.dc.dsl.model.auth;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.auth.Auth;
import io.descoped.dc.dsl.auth.AuthFrom;
import io.descoped.dc.dsl.auth.AuthRequest;
import io.descoped.dc.dsl.auth.Expires;
import io.descoped.dc.dsl.auth.LoginOrigin;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.api.ApiReader;
import io.descoped.dc.dsl.model.api.QueryReader;
import io.descoped.dc.dsl.model.api.RequestLineReader;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One login by requests (<code>auth</code> without <code>oauth</code>): its requests, each read as the lines of a
 * request are ({@link RequestLineReader}), an <code>auth</code> line among them, the login it uses, with its
 * <code>next</code> lines, whose names are the login's own and unique in it, and at most one
 * <code>expires</code>; then its <code>header</code> lines, collected by name as a request's are; then its
 * <code>for</code> lines, the origins of its headers beside the source's. A login is at
 * {@code StepAddress.login(id)} in the source map, from its first word; its requests at
 * {@code .part("requests").index(i)}, its origins at {@code .part("origins").index(i)}. A login from a journey
 * (<code>auth name from journey</code>) has its journey at {@code .part("journey")} and its origins as a login by
 * requests has them.
 */
public final class LoginReader {

    private final Reading reading;

    public LoginReader(Reading reading) {
        this.reading = reading;
    }

    public RequestLogin read(Auth auth) {
        String id = auth.name().text();
        StepAddress at = StepAddress.login(id);
        reading.put(at, auth.span());
        Map<String, Span> nextNames = new HashMap<>();
        List<LoginRequest> requests = new ArrayList<>(auth.requests().size());
        for (int i = 0; i < auth.requests().size(); i++) {
            requests.add(request(auth.requests().get(i), at.part("requests").index(i), nextNames));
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
        return new RequestLogin(id, requests, headers, origins);
    }

    public JourneyLogin read(AuthFrom from) {
        String id = from.name().text();
        StepAddress at = StepAddress.login(id);
        reading.put(at, from.span());
        reading.put(at.part("journey"), from.journey().span());
        List<Value> origins = new ArrayList<>(from.origins().size());
        for (LoginOrigin origin : from.origins()) {
            reading.put(at.part("origins").index(origins.size()), origin.span());
            origins.add(ValueReader.value(reading, origin.origin()));
        }
        return new JourneyLogin(id, from.journey().text(), origins);
    }

    private LoginRequest request(AuthRequest request, StepAddress at, Map<String, Span> nextNames) {
        reading.put(at, request.span());
        reading.put(at.part("url"), request.url().span());
        Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at);
        lines.read(request.lines());
        List<Next> next = new ArrayList<>();
        Map<String, Span> seen = new HashMap<>();
        Query expires = null;
        for (AuthStep step : request.steps()) {
            switch (step) {
                case io.descoped.dc.dsl.api.Next line -> {
                    StepAddress field = at.part("next").index(next.size());
                    reading.put(field, line.span());
                    reading.put(field.part("name"), line.name().span());
                    reading.unique(nextNames, line.name(), ModelCodes.DUPLICATE_NEXT, "the next value");
                    next.add(new Next(line.name().text(), QueryReader.query(reading, line.query(),
                            field.part("query")), ApiReader.add(reading, line, field)));
                }
                case Expires line when reading.once(seen, "expires", line.span()) ->
                        expires = QueryReader.query(reading, line.seconds(), at.part("expires"));
                // the guard of the case above reports a second expires
                case Expires _ -> { }
            }
        }
        return new LoginRequest(ApiReader.method(request.method()), url, lines.login(), lines.headers(),
                lines.signer(), lines.body(), lines.retry(), lines.accept(), next, expires);
    }
}
