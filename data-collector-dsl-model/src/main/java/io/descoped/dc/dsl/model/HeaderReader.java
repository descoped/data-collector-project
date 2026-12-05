package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.Limit;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Var;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The headers of the specification: <code>topic</code>, <code>limit</code> and <code>certificate</code> once each,
 * the <code>header</code> lines of the same name collected into that name's list, in order, the variables, the
 * identities and the logins, each by a name of its own.
 */
final class HeaderReader {

    private static final String SPECIFICATION = "the specification";

    private final Reading reading;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, Span> variableNames = new HashMap<>();
    private final Map<String, Span> identityIds = new HashMap<>();
    private final Map<String, Span> loginIds = new HashMap<>();
    private final Map<String, List<Value>> headers = new LinkedHashMap<>();
    private final Map<String, Value> variables = new LinkedHashMap<>();
    private final List<JwtIdentity> identities = new ArrayList<>();
    private final List<Login> logins = new ArrayList<>();
    private String topic;
    private Long entryLimit;
    private String certificate;

    HeaderReader(Reading reading) {
        this.reading = reading;
    }

    void read(List<Header> lines) {
        for (Header line : lines) {
            switch (line) {
                case Topic topicLine -> topic(topicLine);
                case Limit limit -> limit(limit);
                case Certificate certificateLine -> certificate(certificateLine);
                case HeaderLine header -> header(header);
                case Var variable -> variable(variable);
                case Identity identity -> identity(identity);
                case Auth auth -> login(auth);
            }
        }
    }

    String topic() {
        return topic;
    }

    Long entryLimit() {
        return entryLimit;
    }

    String certificate() {
        return certificate;
    }

    Map<String, List<Value>> headers() {
        return headers;
    }

    Map<String, Value> variables() {
        return variables;
    }

    List<JwtIdentity> identities() {
        return identities;
    }

    List<Login> logins() {
        return logins;
    }

    private void topic(Topic line) {
        if (first("topic", line.span(), SourceMap.Key.TOPIC)) {
            topic = ValueReader.name(reading, line.topic(), "the topic");
        }
    }

    private void limit(Limit line) {
        if (!first("limit", line.span(), SourceMap.Key.LIMIT)) {
            return;
        }
        long entries = line.entries().value();
        if (entries < 1) {
            reading.report(ModelCodes.OUT_OF_RANGE, line.entries().span(), "the limit "
                    + Reading.shown(line.entries().written()) + " is less than 1");
            return;
        }
        entryLimit = entries;
    }

    private void certificate(Certificate line) {
        if (first("certificate", line.span(), SourceMap.Key.CERTIFICATE)) {
            certificate = ValueReader.name(reading, line.bundle(), "the certificate");
        }
    }

    private void header(HeaderLine line) {
        String name = reading.stringOrName(line.name(), "the name of the header");
        List<Value> values = headers.computeIfAbsent(name, _ -> new ArrayList<>());
        reading.put(new SourceMap.Key(SourceMap.Key.HEADER, name, null, values.size()), line.span());
        values.add(ValueReader.value(reading, line.value()));
    }

    // a variable declared without a value has null
    private void variable(Var line) {
        Value value = line.value() == null ? null : ValueReader.value(reading, line.value());
        if (reading.unique(variableNames, line.name(), ModelCodes.DUPLICATE_VARIABLE, "the variable")) {
            reading.put(new SourceMap.Key(SourceMap.Key.VARIABLE, line.name().text(), null, 0), line.span());
            variables.put(line.name().text(), value);
        }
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
