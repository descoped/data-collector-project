package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.LimitsFor;
import io.descoped.dc.api.model.Signer;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.OAuth;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.SignedBy;
import io.descoped.dc.dsl.syntax.SourceLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Topic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The headers of the specification: <code>topic</code> and <code>source</code> once each, the parameters, and the
 * logins, by requests or from a journey ({@link LoginReader}) or <code>oauth</code> ({@link OAuthReader}), each by a
 * name of its own
 * among the logins. In the block of the source, the <code>header</code> lines of
 * the same name collect into that name's list, in order, <code>certificate</code> is there once, and so is
 * <code>signed by</code>, and the <code>limits</code> block of the source's own host ({@link LimitsReader}); each
 * <code>limits for</code> block is read in order, whether its origin is one and its host another is for the checks of
 * the model.
 */
final class HeaderReader {

    private final Reading reading;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, Span> parameterNames = new HashMap<>();
    private final Map<String, Span> loginIds = new HashMap<>();
    private final Map<String, Value> parameters = new LinkedHashMap<>();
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
                case Auth auth -> login(auth.name(), new LoginReader(reading).read(auth));
                case OAuth oauth -> login(oauth.name(), new OAuthReader(reading, oauth).read());
                case io.descoped.dc.dsl.syntax.AuthFrom from -> login(from.name(), new LoginReader(reading).read(from));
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
        SourceLines lines = new SourceLines();
        line.lines().forEach(lines::read);
        source = new Source(url, lines.headers, lines.certificate, lines.limits, lines.limitsFor, lines.signer);
    }

    // what the lines of the source's block say, as they are read
    private final class SourceLines {

        private final Map<String, List<Value>> headers = new LinkedHashMap<>();
        private final Map<String, Span> lines = new HashMap<>();
        private final List<LimitsFor> limitsFor = new ArrayList<>();
        private String certificate;
        private Limits limits;
        private Span own;
        private Signer signer;

        void read(SourceLine sourceLine) {
            switch (sourceLine) {
                case HeaderLine header -> {
                    String name = reading.stringOrName(header.name(), "the name of the header");
                    List<Value> values = headers.computeIfAbsent(name, _ -> new ArrayList<>());
                    reading.put(new SourceMap.Key(SourceMap.Key.HEADER, name, null, values.size()), header.span());
                    values.add(ValueReader.value(reading, header.value()));
                }
                case SignedBy signed -> {
                    if (reading.once(lines, "signed", signed.span())) {
                        signer = SignerReader.read(reading, signed, SourceMap.Key.of(SourceMap.Key.SIGNER),
                                name -> new SourceMap.Key(SourceMap.Key.SIGNER, name, null, 0));
                    }
                }
                case Certificate bundle -> {
                    if (reading.once(lines, "certificate", bundle.span())) {
                        reading.put(SourceMap.Key.of(SourceMap.Key.CERTIFICATE), bundle.span());
                        certificate = ValueReader.name(reading, bundle.bundle(), "the certificate");
                    }
                }
                case io.descoped.dc.dsl.syntax.Limits block -> limits(block);
            }
        }

        // the source's own limits block once, and a limits for block of each origin
        private void limits(io.descoped.dc.dsl.syntax.Limits block) {
            if (!block.forOrigin()) {
                if (own == null) {
                    own = block.span();
                    reading.put(SourceMap.Key.of(SourceMap.Key.LIMITS), block.span());
                    limits = LimitsReader.read(reading, block.lines());
                } else {
                    reading.report(ModelCodes.DUPLICATE_LIMITS, block.span(), "a second limits block of the"
                            + " source without for; the first is at " + own.line() + ":" + own.column());
                }
            } else if (block.origin() != null) {
                reading.put(new SourceMap.Key(SourceMap.Key.LIMITS, null, null, limitsFor.size() + 1),
                        block.span());
                limitsFor.add(new LimitsFor(ValueReader.value(reading, block.origin()),
                        LimitsReader.read(reading, block.lines())));
            }
        }
    }

    private void login(Name name, Login login) {
        if (reading.unique(loginIds, name, ModelCodes.DUPLICATE_AUTH, "the login")) {
            logins.add(login);
        }
    }

    // whether the line is the first of its kind in the specification; its place is under its kind
    private boolean first(String word, Span span, String kind) {
        if (!reading.once(seen, word, span)) {
            return false;
        }
        reading.put(SourceMap.Key.of(kind), span);
        return true;
    }
}
