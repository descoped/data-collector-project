package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Rate;
import io.descoped.dc.api.model.Signer;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.LimitKind;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.SignedBy;
import io.descoped.dc.dsl.syntax.SourceLimit;
import io.descoped.dc.dsl.syntax.SourceLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Topic;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The headers of the specification: <code>topic</code> and <code>source</code> once each, the parameters, the
 * identities and the logins, each by a name of its own. In the block of the source, the <code>header</code> lines of
 * the same name collect into that name's list, in order, <code>certificate</code> is there once, and so is each kind
 * of limit: <code>at most n at once</code>, and <code>at most n per second</code> or <code>per minute</code>, and
 * <code>signed by</code>, once.
 */
final class HeaderReader {

    private static final String SPECIFICATION = "the specification";

    private final Reading reading;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, Span> parameterNames = new HashMap<>();
    private final Map<String, Span> identityIds = new HashMap<>();
    private final Map<String, Span> loginIds = new HashMap<>();
    private final Map<String, Value> parameters = new LinkedHashMap<>();
    private final List<JwtIdentity> identities = new ArrayList<>();
    private final List<Login> logins = new ArrayList<>();
    private Template topic;
    private Source source;

    HeaderReader(Reading reading) {
        this.reading = reading;
    }

    void read(List<Header> lines) {
        for (Header line : lines) {
            switch (line) {
                case Topic topicLine -> topic(topicLine);
                case Parameter parameter -> parameter(parameter);
                case io.descoped.dc.dsl.syntax.Source sourceLine -> source(sourceLine);
                case Identity identity -> identity(identity);
                case Auth auth -> login(auth);
            }
        }
    }

    Template topic() {
        return topic;
    }

    Map<String, Value> parameters() {
        return parameters;
    }

    Source source() {
        return source;
    }

    List<JwtIdentity> identities() {
        return identities;
    }

    List<Login> logins() {
        return logins;
    }

    // the topic is a template, which may read the parameters, and not blank
    private void topic(Topic line) {
        if (first("topic", line.span(), SourceMap.Key.TOPIC)) {
            Template read = ValueReader.template(reading, line.topic());
            if (read.text().isBlank()) {
                reading.report(ModelCodes.BLANK_TEXT, line.topic().span(), "the topic is empty or blank");
                // a stand-in, which the model holds while the text has an error
                read = new Template("-");
            }
            topic = read;
        }
    }

    private void parameter(Parameter line) {
        Value value = ValueReader.value(reading, line.value());
        if (reading.unique(parameterNames, line.name(), ModelCodes.DUPLICATE_PARAMETER, "the parameter")) {
            reading.put(new SourceMap.Key(SourceMap.Key.PARAMETER, line.name().text(), null, 0), line.span());
            parameters.put(line.name().text(), value);
        }
    }

    // the source: its URL, the header lines of its block by name, and its certificate once
    private void source(io.descoped.dc.dsl.syntax.Source line) {
        if (!first("source", line.span(), SourceMap.Key.SOURCE)) {
            return;
        }
        reading.put(SourceMap.Key.of(SourceMap.Key.SOURCE_URL), line.url().span());
        Value url = ValueReader.value(reading, line.url());
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        Map<String, Span> lines = new HashMap<>();
        Map<String, Span> limits = new HashMap<>();
        String certificate = null;
        Integer atOnce = null;
        Rate rate = null;
        Signer signer = null;
        for (SourceLine sourceLine : line.lines()) {
            switch (sourceLine) {
                case HeaderLine header -> {
                    String name = reading.stringOrName(header.name(), "the name of the header");
                    List<Value> values = headers.computeIfAbsent(name, _ -> new ArrayList<>());
                    reading.put(new SourceMap.Key(SourceMap.Key.HEADER, name, null, values.size()), header.span());
                    values.add(ValueReader.value(reading, header.value()));
                }
                case SignedBy signed -> {
                    if (reading.once(lines, "signed", signed.span(), "the source")) {
                        signer = SignerReader.read(reading, signed, SourceMap.Key.of(SourceMap.Key.SIGNER),
                                name -> new SourceMap.Key(SourceMap.Key.SIGNER, name, null, 0));
                    }
                }
                case Certificate bundle -> {
                    if (reading.once(lines, "certificate", bundle.span(), "the source")) {
                        reading.put(SourceMap.Key.of(SourceMap.Key.CERTIFICATE), bundle.span());
                        certificate = ValueReader.name(reading, bundle.bundle(), "the certificate");
                    }
                }
                case SourceLimit limit -> {
                    boolean atOnceLimit = limit.kind() == LimitKind.AT_ONCE;
                    String key = atOnceLimit ? SourceMap.Key.AT_ONCE : SourceMap.Key.RATE;
                    if (!limits.containsKey(key)) {
                        limits.put(key, limit.span());
                        reading.put(SourceMap.Key.of(key), limit.span());
                        int count = count(limit);
                        if (atOnceLimit) {
                            atOnce = count;
                        } else {
                            rate = new Rate(count, limit.kind() == LimitKind.PER_SECOND ? ChronoUnit.SECONDS
                                    : ChronoUnit.MINUTES);
                        }
                    } else {
                        Span before = limits.get(key);
                        reading.report(ModelCodes.DUPLICATE_LIMIT, limit.span(), "a second limit of the source that"
                                + (atOnceLimit ? " counts the requests at once" : " counts the requests in a time")
                                + "; the first is at " + before.line() + ":" + before.column());
                    }
                }
            }
        }
        source = new Source(url, headers, certificate, atOnce, rate, signer);
    }

    // the most requests of a limit, from 1; a stand-in of 1 when it is out of range, which is reported
    private int count(SourceLimit limit) {
        long count = limit.count().value();
        if (count < 1 || count > Integer.MAX_VALUE) {
            reading.report(ModelCodes.OUT_OF_RANGE, limit.count().span(), "the most requests of a limit of the"
                    + " source, " + Reading.shown(limit.count().written()) + ", is not from 1 to "
                    + Integer.MAX_VALUE);
            return 1;
        }
        return (int) count;
    }

    private void identity(Identity line) {
        JwtIdentity identity = new IdentityReader(reading, line).read();
        if (reading.unique(identityIds, line.name(), ModelCodes.DUPLICATE_IDENTITY, "the identity")) {
            identities.add(identity);
        }
    }

    private void login(Auth auth) {
        Login login = new LoginReader(reading).read(auth);
        if (reading.unique(loginIds, auth.name(), ModelCodes.DUPLICATE_AUTH, "the login")) {
            logins.add(login);
        }
    }

    // whether the line is the first of its kind in the specification; its place is under its kind
    private boolean first(String word, Span span, String kind) {
        if (!reading.once(seen, word, span, SPECIFICATION)) {
            return false;
        }
        reading.put(SourceMap.Key.of(kind), span);
        return true;
    }
}
