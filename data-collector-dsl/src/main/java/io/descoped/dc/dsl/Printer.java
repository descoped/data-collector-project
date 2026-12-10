package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Accept;
import io.descoped.dc.dsl.syntax.Argument;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.Binding;
import io.descoped.dc.dsl.syntax.Body;
import io.descoped.dc.dsl.syntax.BodyTerm;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.Call;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.Bind;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.ClientId;
import io.descoped.dc.dsl.syntax.ClientProof;
import io.descoped.dc.dsl.syntax.Code;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.AuthFrom;
import io.descoped.dc.dsl.syntax.Click;
import io.descoped.dc.dsl.syntax.Crawl;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.GoTo;
import io.descoped.dc.dsl.syntax.Journey;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.SelectOption;
import io.descoped.dc.dsl.syntax.TypeSecret;
import io.descoped.dc.dsl.syntax.WaitFor;
import io.descoped.dc.dsl.syntax.WaitKind;
import io.descoped.dc.dsl.syntax.FollowLinks;
import io.descoped.dc.dsl.syntax.Each;
import io.descoped.dc.dsl.syntax.Keep;
import io.descoped.dc.dsl.syntax.Pages;
import io.descoped.dc.dsl.syntax.Revisit;
import io.descoped.dc.dsl.syntax.RobotsAllow;
import io.descoped.dc.dsl.syntax.RobotsSitemaps;
import io.descoped.dc.dsl.syntax.SitemapUrl;
import io.descoped.dc.dsl.syntax.Sitemaps;
import io.descoped.dc.dsl.syntax.Within;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.Feed;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.FeedLine;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Grant;
import io.descoped.dc.dsl.syntax.Level;
import io.descoped.dc.dsl.syntax.Redirect;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.ItemVariable;
import io.descoped.dc.dsl.syntax.Items;
import io.descoped.dc.dsl.syntax.JsonItemsTerm;
import io.descoped.dc.dsl.syntax.LanguageTerm;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.LiteralTerm;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.NameTerm;
import io.descoped.dc.dsl.syntax.Next;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Part;
import io.descoped.dc.dsl.syntax.Process;
import io.descoped.dc.dsl.syntax.Query;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.RequestAuth;
import io.descoped.dc.dsl.syntax.FetchOption;
import io.descoped.dc.dsl.syntax.FetchWith;
import io.descoped.dc.dsl.syntax.SignedBy;
import io.descoped.dc.dsl.syntax.SignerArgument;
import io.descoped.dc.dsl.syntax.LoginOrigin;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Retry;
import io.descoped.dc.dsl.syntax.OAuth;
import io.descoped.dc.dsl.syntax.OAuthLine;
import io.descoped.dc.dsl.syntax.Profile;
import io.descoped.dc.dsl.syntax.Resource;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Source;
import io.descoped.dc.dsl.syntax.AtMost;
import io.descoped.dc.dsl.syntax.BlockedBody;
import io.descoped.dc.dsl.syntax.BlockedStatus;
import io.descoped.dc.dsl.syntax.BusyStatus;
import io.descoped.dc.dsl.syntax.LimitLine;
import io.descoped.dc.dsl.syntax.Limits;
import io.descoped.dc.dsl.syntax.StartWith;
import io.descoped.dc.dsl.syntax.SourceLine;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.Start;
import io.descoped.dc.dsl.syntax.StateEntry;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Step;
import io.descoped.dc.dsl.syntax.Stop;
import io.descoped.dc.dsl.syntax.Store;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Term;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Uses;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.dsl.syntax.XmlItemsTerm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Prints a syntax tree in the layout of {@link SpecificationFormatter}. Each statement is first built as its line
 * ({@link Line}), which counts its tokens as the parser does, so that the comment anchored to the <code>{</code> of a
 * block is known; then the comments and blank lines before it are printed, the line, and the content of its block.
 */
final class Printer {

    private static final String INDENT = "  ";
    // bundle, issuer, audience, scope and ttl are padded to the width of the longest of them
    private static final String OPEN = "{";
    private static final String EQUALS = "=";
    private static final String COMMA = ",";

    private final StringBuilder out = new StringBuilder();
    private int level;
    private int nesting;

    private Printer() {
    }

    static String print(SpecificationFile file) {
        Printer printer = new Printer();
        printer.file(file);
        return printer.out.toString();
    }

    /** One statement's tokens as one line, or more for the layouts that break one; it counts the tokens. */
    private static final class Line {
        private final StringBuilder text = new StringBuilder();
        private int tokens;
        private boolean lineStart = true;

        /** A token, one space after the one before it on its line. */
        Line word(String token) {
            if (!lineStart) {
                text.append(' ');
            }
            return tight(token);
        }

        /** A token right after the one before it. */
        Line tight(String token) {
            text.append(token);
            lineStart = false;
            tokens++;
            return this;
        }

        /** A token followed by spaces up to the width. */
        Line padded(String token, int width) {
            word(token);
            text.repeat(' ', Math.max(0, width - token.length()));
            return this;
        }

        Line name(Name name) {
            return word(name.written());
        }

        Line breakLine(int level) {
            text.append('\n').append(INDENT.repeat(level));
            lineStart = true;
            return this;
        }

        Line value(Value value) {
            return switch (value) {
                case StringLiteral string -> word(string.written());
                case IntegerLiteral number -> word(number.written());
                case BooleanLiteral bool -> word(bool.written());
                case SettingValue setting -> word("setting").word(setting.name().written());
                case SecretValue secret -> word("secret").word(secret.name().written());
                case CallValue call -> call(call);
            };
        }

        /** A call, <code>provider.function(a, b)</code>: no space around the dot and in the parentheses. */
        private Line call(CallValue call) {
            name(call.provider()).tight(".").tight(call.function().written()).tight("(");
            List<CallArgument> arguments = call.arguments();
            for (int i = 0; i < arguments.size(); i++) {
                String argument = switch (arguments.get(i)) {
                    case Name name -> name.written();
                    case RawLiteral raw -> raw.written();
                    case IntegerLiteral number -> number.written();
                    case BooleanLiteral bool -> bool.written();
                    case SettingValue _ -> null;
                };
                if (i > 0) {
                    tight(COMMA);
                }
                boolean tight = i == 0;
                if (argument == null) {
                    SettingValue setting = (SettingValue) arguments.get(i);
                    if (tight) {
                        tight("setting");
                    } else {
                        word("setting");
                    }
                    word(setting.name().written());
                } else if (tight) {
                    tight(argument);
                } else {
                    word(argument);
                }
            }
            return tight(")");
        }

        /**
         * A signer, <code>signed by provider.signer(a = 'x', b)</code>: no space around the dot and in the parentheses,
         * one around each <code>=</code>.
         */
        Line signer(SignedBy signed) {
            word("signed").word("by").name(signed.provider()).tight(".").tight(signed.signer().written()).tight("(");
            List<SignerArgument> arguments = signed.arguments();
            for (int i = 0; i < arguments.size(); i++) {
                named(i, arguments.get(i).name(), arguments.get(i).value());
            }
            return tight(")");
        }

        /**
         * A fetcher, <code>fetch with files(root = 'site')</code>: no space before and in the parentheses, one around
         * each <code>=</code>.
         */
        Line fetcher(FetchWith fetch) {
            word("fetch").word("with").name(fetch.fetcher()).tight("(");
            List<FetchOption> options = fetch.options();
            for (int i = 0; i < options.size(); i++) {
                named(i, options.get(i).name(), options.get(i).value());
            }
            return tight(")");
        }

        // the i-th of a signer's arguments or a fetcher's options: its name, and = its value when it has one
        private void named(int i, Name name, CallArgument value) {
            if (i > 0) {
                tight(COMMA).name(name);
            } else {
                tight(name.written());
            }
            if (value != null) {
                word(EQUALS);
                switch (value) {
                    case Name written -> name(written);
                    case RawLiteral raw -> word(raw.written());
                    case IntegerLiteral number -> word(number.written());
                    case BooleanLiteral bool -> word(bool.written());
                    case SettingValue setting -> word("setting").word(setting.name().written());
                }
            }
        }

        Line names(String keyword, List<Name> names) {
            for (int i = 0; i < names.size(); i++) {
                if (i == 0) {
                    word(keyword);
                } else {
                    tight(COMMA);
                }
                name(names.get(i));
            }
            return this;
        }

        Line query(Query query) {
            for (int i = 0; i < query.terms().size(); i++) {
                if (i > 0) {
                    word("|");
                }
                term(query.terms().get(i));
            }
            return this;
        }

        private void term(Term term) {
            switch (term) {
                case LanguageTerm language -> {
                    name(language.language()).word(language.text().written());
                    bindings(language.bindings());
                }
                case BodyTerm _ -> word("body");
                case JsonItemsTerm _ -> word("json-items");
                case XmlItemsTerm _ -> word("xml-items");
                case NameTerm name -> name(name.name());
                case LiteralTerm literal -> value(literal.value());
            }
        }

        private void bindings(List<Binding> bindings) {
            if (bindings.isEmpty()) {
                return;
            }
            word("with").word(OPEN);
            for (int i = 0; i < bindings.size(); i++) {
                if (i > 0) {
                    tight(COMMA);
                }
                Binding binding = bindings.get(i);
                name(binding.name());
                if (binding.variable() != null) {
                    word(EQUALS).name(binding.variable());
                }
            }
            word("}");
        }
    }

    // ---- the file, blank lines and comments

    private void file(SpecificationFile file) {
        Specification specification = required(file.specification(), "the specification");
        before(specification.trivia().leading(), false, false, true);
        specification(specification);
        before(file.end(), true, false, false);
    }

    /**
     * The comments on lines of their own before a statement or a closing brace, and the blank lines among them: one
     * where the author wrote one or more, but never at the start of the file or of a block, nor before a closing
     * brace.
     *
     * @param lineBefore      whether a line of the same block, or of the file, stands before
     * @param blankForced     whether a blank line comes first in any case
     * @param beforeStatement whether a statement follows, rather than a closing brace or the end of the file
     */
    private void before(Leading leading, boolean lineBefore, boolean blankForced, boolean beforeStatement) {
        boolean blank = blankForced;
        boolean afterLine = lineBefore;
        for (Comment comment : leading.comments()) {
            if (blank || (afterLine && comment.blankLinesBefore() > 0)) {
                out.append('\n');
            }
            commentLine(comment);
            blank = false;
            afterLine = true;
        }
        if (beforeStatement && (blank || (afterLine && leading.blankLines() > 0))) {
            out.append('\n');
        }
    }

    private void commentLine(Comment comment) {
        indent();
        out.append(text(comment)).append('\n');
    }

    private static String text(Comment comment) {
        return comment.text().stripTrailing();
    }

    private void indent() {
        out.append(INDENT.repeat(level));
    }

    // ---- statements

    /** A statement on its line: every comment between its tokens goes on a line of its own before it. */
    private void line(Trivia trivia, Line line) {
        for (InnerComment inner : trivia.inner()) {
            commentLine(inner.comment());
        }
        indent();
        out.append(line.text);
        lineEnd(trivia);
    }

    /**
     * The line that opens a block, ending with its <code>{</code>: a comment after the <code>{</code> stays at the
     * end of the line, and every other comment between its tokens goes on a line of its own before it.
     */
    private void open(Trivia trivia, Line line) {
        List<InnerComment> inner = trivia.inner();
        boolean afterBrace = !inner.isEmpty() && inner.getLast().afterToken() == line.tokens - 1;
        int moved = afterBrace ? inner.size() - 1 : inner.size();
        for (int i = 0; i < moved; i++) {
            commentLine(inner.get(i).comment());
        }
        indent();
        out.append(line.text);
        if (afterBrace) {
            out.append(' ').append(text(inner.getLast().comment()));
        }
        out.append('\n');
    }

    /** The content of a block, the comments before its <code>}</code>, and the <code>}</code>. */
    private void block(Trivia trivia, List<? extends Statement> statements, Leading close) {
        level++;
        int[] widths = varWidths(statements);
        for (int i = 0; i < statements.size(); i++) {
            Statement statement = statements.get(i);
            before(statement.trivia().leading(), i > 0, i > 0 && statement instanceof Function, true);
            statement(statement, widths[i]);
        }
        before(close, !statements.isEmpty(), false, false);
        level--;
        indent();
        out.append('}');
        lineEnd(trivia);
    }

    private void lineEnd(Trivia trivia) {
        if (trivia.lineEnd() != null) {
            out.append(' ').append(text(trivia.lineEnd()));
        }
        out.append('\n');
    }

    /**
     * The width of the name of each <code>parameter</code> line, the longest name in its run: the
     * <code>parameter</code> lines that follow one another with no blank line and no comment line between them. 0 for
     * the other statements.
     */
    private static int[] varWidths(List<? extends Statement> statements) {
        int[] widths = new int[statements.size()];
        int start = 0;
        while (start < statements.size()) {
            int end = start + 1;
            if (statements.get(start) instanceof Parameter first) {
                int width = first.name().text().length();
                while (end < statements.size() && statements.get(end) instanceof Parameter next
                        && !startsRun(next)) {
                    width = Math.max(width, next.name().text().length());
                    end++;
                }
                Arrays.fill(widths, start, end, width);
            }
            start = end;
        }
        return widths;
    }

    private static boolean startsRun(Parameter parameter) {
        Trivia trivia = parameter.trivia();
        return trivia.leading().blankLines() > 0 || !trivia.leading().comments().isEmpty() || !trivia.inner().isEmpty();
    }

    private void statement(Statement statement, int width) {
        switch (statement) {
            case Header header -> header(header, width);
            case OAuthLine line -> oauthLine(line);
            case AuthRequest request -> authRequest(request);
            case Expires expires -> line(expires.trivia(), new Line().word("expires").word("after")
                    .query(expires.seconds()).word("seconds"));
            case Function function -> function(function);
            case RequestLine line -> requestLine(line);
            case SourceLine line -> sourceLine(line);
            case LimitLine line -> limitLine(line);
            case FeedLine line -> feedLine(line);
            case CrawlLine line -> crawlLine(line);
            case JourneyLine line -> journeyLine(line);
            case Step step -> step(step);
            case ItemVariable variable -> line(variable.trivia(),
                    new Line().word("var").name(variable.name()).word(EQUALS).query(variable.query()));
            case StateEntry entry -> line(entry.trivia(), new Line().name(entry.name()).word(EQUALS)
                    .value(entry.value()));
            case Specification specification -> specification(specification);
            case Uses uses -> uses(uses);
        }
    }

    private void specification(Specification specification) {
        StringLiteral name = required(specification.name(), "the name of the specification");
        open(specification.trivia(), new Line().word("specification").name(specification.id())
                .word(name.written()).word(OPEN));
        List<Statement> statements = new ArrayList<>();
        statements.add(required(specification.uses(), "the uses line"));
        statements.addAll(specification.headers());
        statements.addAll(specification.functions());
        block(specification.trivia(), statements, specification.close());
    }

    private void uses(Uses uses) {
        Line line = new Line().word("uses");
        List<FeatureUse> features = required(uses.features().isEmpty() ? null : uses.features(), "a feature");
        for (int i = 0; i < features.size(); i++) {
            String version = features.get(i).version().written();
            int dot = version.indexOf('.');
            line.name(features.get(i).feature());
            if (dot < 0) {
                line.word(version);
            } else {
                line.word(version.substring(0, dot)).tight(".").tight(version.substring(dot + 1));
            }
            if (i < features.size() - 1) {
                line.tight(COMMA);
            }
        }
        line(uses.trivia(), line);
    }

    private void header(Header header, int width) {
        switch (header) {
            case Topic topic -> line(topic.trivia(), new Line().word("topic").word(topic.topic().written()));
            case Parameter parameter -> line(parameter.trivia(), new Line().word("parameter")
                    .padded(parameter.name().text(), width).word(EQUALS).value(parameter.value()));
            case Source source -> source(source);
            case OAuth oauth -> {
                open(oauth.trivia(), new Line().word("auth").name(oauth.name()).word("oauth").word(OPEN));
                block(oauth.trivia(), oauth.lines(), oauth.close());
            }
            case AuthFrom from -> {
                Line line = new Line().word("auth").name(from.name()).word("from")
                        .name(required(from.journey(), "the journey of a login"));
                if (from.close() == null) {
                    line(from.trivia(), line);
                } else {
                    open(from.trivia(), line.word(OPEN));
                    block(from.trivia(), from.origins(), from.close());
                }
            }
            case Auth auth -> {
                open(auth.trivia(), new Line().word("auth").name(auth.name()).word(OPEN));
                List<Statement> statements = new ArrayList<>(auth.requests());
                statements.addAll(auth.headers());
                statements.addAll(auth.origins());
                block(auth.trivia(), statements, auth.close());
            }
        }
    }

    // the source: its URL, and its block when it has one
    private void source(Source source) {
        Line line = new Line().word("source").value(required(source.url(), "the URL of the source"));
        if (source.close() == null) {
            line(source.trivia(), line);
            return;
        }
        open(source.trivia(), line.word(OPEN));
        block(source.trivia(), source.lines(), source.close());
    }

    private void sourceLine(SourceLine line) {
        switch (line) {
            case HeaderLine header -> headerLine(header);
            case SignedBy signed -> line(signed.trivia(), new Line().signer(signed));
            case Certificate certificate -> line(certificate.trivia(), new Line().word("certificate")
                    .word(certificate.bundle().written()));
            case Limits limits -> {
                Line open = new Line().word("limits");
                if (limits.forOrigin()) {
                    open.word("for").value(required(limits.origin(), "the origin of the limits"));
                }
                open(limits.trivia(), open.word(OPEN));
                block(limits.trivia(), limits.lines(), limits.close());
            }
        }
    }

    private void limitLine(LimitLine line) {
        switch (line) {
            case AtMost limit -> line(limit.trivia(), new Line().word("at").word("most")
                    .word(limit.count().written()).word(limit.kind().words()));
            case StartWith start -> line(start.trivia(), new Line().word("start").word("with")
                    .word(start.count().written()).word("at").word("once"));
            case BusyStatus busy -> line(busy.trivia(), new Line().word("busy").word("when").word("status")
                    .word(busy.status().written()));
            case BlockedStatus blocked -> line(blocked.trivia(), new Line().word("blocked").word("when")
                    .word("status").word(blocked.status().written()));
            case BlockedBody blocked -> line(blocked.trivia(), new Line().word("blocked").word("when").word("body")
                    .word("under").word(blocked.kilobytes().written()).word("KB"));
        }
    }

    private void authRequest(AuthRequest request) {
        Value url = required(request.url(), "the URL of a request");
        open(request.trivia(), new Line().word(request.method().name().toLowerCase(Locale.ROOT)).value(url)
                .word(OPEN));
        List<Statement> statements = new ArrayList<>(request.lines());
        statements.addAll(request.steps());
        block(request.trivia(), statements, request.close());
    }

    private void headerLine(HeaderLine line) {
        line(line.trivia(), new Line().word("header").name(line.name()).word(EQUALS).value(line.value()));
    }

    private void oauthLine(OAuthLine line) {
        switch (line) {
            case Issuer issuer -> line(issuer.trivia(), new Line().word("issuer")
                    .value(required(issuer.value(), "the issuer")));
            case ClientId client -> line(client.trivia(), new Line().word("client").word("id")
                    .value(required(client.value(), "the client id")));
            case ClientProof client -> line(client.trivia(), new Line().word("client").word(client.kind().word())
                    .word(client.name().written()));
            case Grant grant -> {
                Line written = new Line().word("grant").word(grant.kind().words());
                if (grant.refreshToken() != null) {
                    written.word(grant.refreshToken().written());
                }
                if (grant.journey() != null) {
                    written.word("through").name(grant.journey());
                }
                line(grant.trivia(), written);
            }
            case Redirect redirect -> line(redirect.trivia(), new Line().word("redirect")
                    .value(required(redirect.value(), "the redirect URI")));
            case Level assurance -> line(assurance.trivia(), new Line().word("level")
                    .value(required(assurance.value(), "the level")));
            case Audience audience -> line(audience.trivia(), new Line().word("audience").word("token")
                    .word("endpoint"));
            case Bind bind -> line(bind.trivia(), new Line().word("bind").word(bind.kind()));
            case Profile profile -> line(profile.trivia(), new Line().word("profile").word(profile.name())
                    .word(Long.toString(profile.version())));
            case Scope scope -> line(scope.trivia(), new Line().word("scope")
                    .value(required(scope.value(), "the scope")));
            case Resource resource -> line(resource.trivia(), new Line().word("resource")
                    .value(required(resource.value(), "the resource")));
            case Claim claim -> line(claim.trivia(), new Line().word("claim").name(claim.name()).word(EQUALS)
                    .value(claim.value()));
            case LoginOrigin origin -> line(origin.trivia(), new Line().word("for")
                    .value(required(origin.origin(), "the origin")));
        }
    }

    private void function(Function function) {
        switch (function) {
            case Request request -> {
                Value url = required(request.url(), "the URL of a request");
                open(request.trivia(), parameters(new Line().word(request.method().name().toLowerCase(Locale.ROOT))
                        .name(request.name()), request.parameters()).value(url).word(OPEN));
                List<Statement> statements = new ArrayList<>(request.lines());
                statements.addAll(request.steps());
                block(request.trivia(), statements, request.close());
            }
            case Feed feed -> {
                Value url = required(feed.url(), "the URL of a feed");
                open(feed.trivia(), parameters(new Line().word("feed").name(feed.name()), feed.parameters()).value(url)
                        .word(OPEN));
                // the request lines, the start, the steps, then the next and the stop
                List<Statement> statements = new ArrayList<>(feed.lines());
                feed.paging().stream().filter(Start.class::isInstance).forEach(statements::add);
                statements.addAll(feed.steps());
                feed.paging().stream().filter(line -> !(line instanceof Start)).forEach(statements::add);
                block(feed.trivia(), statements, feed.close());
            }
            case Crawl crawl -> {
                Value url = required(crawl.url(), "the URL of a crawl");
                open(crawl.trivia(), new Line().word("crawl").name(crawl.name()).value(url).word(OPEN));
                block(crawl.trivia(), crawl.lines(), crawl.close());
            }
            case Journey journey -> {
                // a journey a login of the authorization code grant goes through has no URL
                Line written = new Line().word("journey").name(journey.name());
                if (journey.url() != null) {
                    written.value(journey.url());
                }
                open(journey.trivia(), written.word(OPEN));
                // the fetcher and the steps in the browser, then the steps on the page
                List<Statement> statements = new ArrayList<>(journey.lines());
                statements.addAll(journey.steps());
                block(journey.trivia(), statements, journey.close());
            }
        }
    }

    private void journeyLine(JourneyLine line) {
        switch (line) {
            case FetchWith fetch -> line(fetch.trivia(), new Line().fetcher(fetch));
            case GoTo go -> line(go.trivia(), new Line().word("go").word("to").value(go.url()));
            case TypeSecret type -> line(type.trivia(), new Line().word("type").query(type.target()).word("from")
                    .value(type.secret()));
            case Click click -> line(click.trivia(), new Line().word("click").query(click.target()));
            case SelectOption select -> line(select.trivia(), new Line().word("select").query(select.target())
                    .word("option").value(select.option()));
            case WaitFor wait -> {
                Line text = new Line().word("wait").word("for");
                if (wait.kind() == WaitKind.ELEMENT) {
                    text.query(wait.element());
                } else if (wait.kind() == WaitKind.REDIRECT) {
                    text.word(wait.kind().word());
                } else {
                    text.word(wait.kind().word()).value(wait.value());
                }
                line(wait.trivia(), text.word("up").word("to").word(wait.upTo().written()));
            }
        }
    }

    private void crawlLine(CrawlLine line) {
        switch (line) {
            case RequestAuth auth -> line(auth.trivia(), new Line().word("auth").name(auth.name()));
            case FetchWith fetch -> line(fetch.trivia(), new Line().fetcher(fetch));
            case Within within -> {
                Line text = new Line().word("within").value(within.prefix());
                values(text, "except", within.except());
                line(within.trivia(), text);
            }
            case Sitemaps sitemaps -> {
                Line text = new Line().word("sitemaps").word("from");
                for (int i = 0; i < sitemaps.sources().size(); i++) {
                    if (i > 0) {
                        text.tight(COMMA);
                    }
                    switch (sitemaps.sources().get(i)) {
                        case RobotsSitemaps _ -> text.word("robots");
                        case SitemapUrl sitemap -> text.value(sitemap.url());
                    }
                }
                line(sitemaps.trivia(), text);
            }
            case FollowLinks follow -> {
                Line text = new Line().word("follow").word("links");
                if (follow.region() != null) {
                    text.word("in").query(follow.region());
                }
                line(follow.trivia(), text.word("to").word("depth").word(follow.depth().written()));
            }
            case Keep keep -> line(keep.trivia(), new Line().names("keep", keep.kinds()));
            case Pages pages -> line(pages.trivia(), new Line().word("pages").word("at").word("most")
                    .word(pages.most().written()));
            case Revisit revisit -> line(revisit.trivia(), new Line().word("revisit").word("after")
                    .word(revisit.days().written()).word("days"));
            case RobotsAllow allow -> line(allow.trivia(), new Line().word("robots").word("allow")
                    .value(allow.prefix()));
        }
    }

    // a keyword and the values after it, separated by commas; nothing when there are none
    private static void values(Line line, String keyword, List<Value> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i == 0) {
                line.word(keyword);
            } else {
                line.tight(COMMA);
            }
            line.value(values.get(i));
        }
    }

    // the parameters of a function: (a, b) right after its name, nothing when it takes none
    private static Line parameters(Line line, List<Name> parameters) {
        if (parameters.isEmpty()) {
            return line;
        }
        line.tight("(");
        for (int i = 0; i < parameters.size(); i++) {
            if (i > 0) {
                line.tight(COMMA).name(parameters.get(i));
            } else {
                line.tight(parameters.get(i).written());
            }
        }
        return line.tight(")");
    }

    private void requestLine(RequestLine line) {
        switch (line) {
            case HeaderLine header -> headerLine(header);
            case RequestAuth auth -> line(auth.trivia(), new Line().word("auth").name(auth.name()));
            case SignedBy signed -> line(signed.trivia(), new Line().signer(signed));
            case FetchWith fetch -> line(fetch.trivia(), new Line().fetcher(fetch));
            case Body body -> line(body.trivia(), new Line().word("body")
                    .word(body.encoding().name().toLowerCase(Locale.ROOT)).value(body.value()));
            case Part part -> {
                Line text = new Line().word("part").name(part.name());
                if (part.file() != null) {
                    text.word("file").value(part.file());
                }
                text.word(EQUALS).value(part.value());
                if (part.charset() != null) {
                    text.word("charset").word(part.charset().written());
                }
                line(part.trivia(), text);
            }
            case Retry retry -> line(retry.trivia(), new Line().word("retry").word("while")
                    .word(retry.status().written()).word("every").word(retry.every().written()));
            case Accept accept -> accept(accept);
        }
    }

    private void accept(Accept accept) {
        Line text = new Line().word("accept");
        for (int i = 0; i < accept.codes().size(); i++) {
            Code code = accept.codes().get(i);
            if (i > 0) {
                text.tight(COMMA);
            }
            text.word(code.from().written());
            if (code.to() != null) {
                text.tight("..").tight(code.to().written());
            }
        }
        if (accept.when() != null) {
            text.word("when").query(accept.when()).word("is");
            for (int i = 0; i < accept.values().size(); i++) {
                if (i > 0) {
                    text.tight(COMMA);
                }
                text.word(accept.values().get(i).written());
            }
        }
        line(accept.trivia(), text);
    }

    private void feedLine(FeedLine line) {
        switch (line) {
            case Start start -> {
                Line text = new Line().word("start").name(start.name()).word(EQUALS);
                if (start.value() != null) {
                    text.value(start.value());
                } else {
                    text.word("get").value(required(start.url(), "the URL of a start"))
                            .query(required(start.query(), "the query of a start"));
                }
                line(start.trivia(), text);
            }
            case Next next -> line(next.trivia(), next(next));
            case Stop stop -> line(stop.trivia(), new Line().word("stop").word("when").query(stop.left())
                    .word(stop.comparison().sign()).query(stop.right()));
        }
    }

    // next name = query, and + n or - n
    private static Line next(Next next) {
        Line line = new Line().word("next").name(next.name()).word(EQUALS).query(next.query());
        if (next.offset() != null) {
            line.word(next.offset().minus() ? "-" : "+").word(next.offset().amount().written());
        }
        return line;
    }

    private void step(Step step) {
        switch (step) {
            case Call call -> call(call);
            case Items items -> {
                Query key = required(items.key(), "the key of an items block");
                deeper();
                open(items.trivia(), new Line().word("items").query(items.split()).word("key").query(key)
                        .word(OPEN));
                List<Statement> statements = new ArrayList<>(items.variables());
                statements.addAll(items.steps());
                block(items.trivia(), statements, items.close());
                nesting--;
            }
            case Each each -> {
                deeper();
                open(each.trivia(), new Line().word("each").query(each.query()).word(OPEN));
                block(each.trivia(), each.steps(), each.close());
                nesting--;
            }
            case Store store -> store(store);
            case Process process -> line(process.trivia(), new Line().word("process")
                    .word(process.processor().written()).names("yields", process.yields()));
        }
    }

    private void deeper() {
        if (++nesting > SpecificationParser.MAX_NESTING) {
            throw new IllegalArgumentException("the tree nests items and each blocks deeper than "
                    + SpecificationParser.MAX_NESTING);
        }
    }

    /**
     * A call: with two or more arguments that are queries, each argument on a line of its own, and the
     * <code>)</code> on its own too.
     */
    private void call(Call call) {
        Line text = new Line().word("call").name(call.function()).tight("(");
        List<Argument> arguments = call.arguments();
        boolean broken = arguments.stream().filter(argument -> argument.query() != null).count() > 1;
        for (int i = 0; i < arguments.size(); i++) {
            Argument argument = arguments.get(i);
            if (broken) {
                text.breakLine(level + 1).name(argument.name());
            } else if (i == 0) {
                text.tight(argument.name().text());
            } else {
                text.name(argument.name());
            }
            if (argument.query() != null) {
                text.word(EQUALS).query(argument.query());
            }
            if (i < arguments.size() - 1) {
                text.tight(COMMA);
            }
        }
        if (broken) {
            text.breakLine(level);
        }
        line(call.trivia(), text.tight(")"));
    }

    private void store(Store store) {
        Line text = new Line().word("store");
        if (store.name() != null) {
            text.name(store.name());
        } else {
            text.value(required(store.value(), "the content key of a store"));
        }
        if (store.state() == null) {
            line(store.trivia(), text);
            return;
        }
        open(store.trivia(), text.word("with").word(OPEN));
        block(store.trivia(), store.state().entries(), store.state().close());
    }

    private static <T> T required(T part, String what) {
        if (part == null) {
            throw new IllegalArgumentException("the tree lacks " + what + ": only a tree without mistakes is printed");
        }
        return part;
    }
}
