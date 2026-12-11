package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Accept;
import io.descoped.dc.dsl.api.Argument;
import io.descoped.dc.dsl.api.AtMost;
import io.descoped.dc.dsl.api.Binding;
import io.descoped.dc.dsl.api.BlockedBody;
import io.descoped.dc.dsl.api.BlockedStatus;
import io.descoped.dc.dsl.api.Body;
import io.descoped.dc.dsl.api.BodyTerm;
import io.descoped.dc.dsl.api.Budget;
import io.descoped.dc.dsl.api.BudgetLine;
import io.descoped.dc.dsl.api.BusyStatus;
import io.descoped.dc.dsl.api.Call;
import io.descoped.dc.dsl.api.Carry;
import io.descoped.dc.dsl.api.Certificate;
import io.descoped.dc.dsl.api.Code;
import io.descoped.dc.dsl.api.Cost;
import io.descoped.dc.dsl.api.CostAnswer;
import io.descoped.dc.dsl.api.Each;
import io.descoped.dc.dsl.api.Feed;
import io.descoped.dc.dsl.api.FeedLine;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.HeaderRead;
import io.descoped.dc.dsl.api.ItemVariable;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.JsonItemsTerm;
import io.descoped.dc.dsl.api.LanguageTerm;
import io.descoped.dc.dsl.api.LeftFrom;
import io.descoped.dc.dsl.api.LimitLine;
import io.descoped.dc.dsl.api.Limits;
import io.descoped.dc.dsl.api.LiteralTerm;
import io.descoped.dc.dsl.api.NameTerm;
import io.descoped.dc.dsl.api.Next;
import io.descoped.dc.dsl.api.Part;
import io.descoped.dc.dsl.api.Process;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.api.RenewsFrom;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Restart;
import io.descoped.dc.dsl.api.Retry;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.api.Source;
import io.descoped.dc.dsl.api.SourceLine;
import io.descoped.dc.dsl.api.Start;
import io.descoped.dc.dsl.api.StartWith;
import io.descoped.dc.dsl.api.StateEntry;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.api.Stop;
import io.descoped.dc.dsl.api.Store;
import io.descoped.dc.dsl.api.Term;
import io.descoped.dc.dsl.api.XmlItemsTerm;
import io.descoped.dc.dsl.auth.Audience;
import io.descoped.dc.dsl.auth.Auth;
import io.descoped.dc.dsl.auth.AuthFrom;
import io.descoped.dc.dsl.auth.AuthRequest;
import io.descoped.dc.dsl.journey.AnswerWait;
import io.descoped.dc.dsl.journey.JourneyRequest;
import io.descoped.dc.dsl.auth.Bind;
import io.descoped.dc.dsl.auth.Claim;
import io.descoped.dc.dsl.auth.ClientId;
import io.descoped.dc.dsl.auth.ClientProof;
import io.descoped.dc.dsl.auth.Expires;
import io.descoped.dc.dsl.auth.Grant;
import io.descoped.dc.dsl.auth.Issuer;
import io.descoped.dc.dsl.auth.Level;
import io.descoped.dc.dsl.auth.LoginOrigin;
import io.descoped.dc.dsl.auth.OAuth;
import io.descoped.dc.dsl.auth.OAuthLine;
import io.descoped.dc.dsl.auth.Profile;
import io.descoped.dc.dsl.auth.Redirect;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.auth.Resource;
import io.descoped.dc.dsl.auth.Scope;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.connector.Piece;
import io.descoped.dc.dsl.connector.WordLine;
import io.descoped.dc.dsl.core.Lexer;
import io.descoped.dc.dsl.core.Reporter;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.crawl.Crawl;
import io.descoped.dc.dsl.crawl.FollowLinks;
import io.descoped.dc.dsl.crawl.Keep;
import io.descoped.dc.dsl.crawl.Pages;
import io.descoped.dc.dsl.crawl.Revisit;
import io.descoped.dc.dsl.crawl.RobotsAllow;
import io.descoped.dc.dsl.crawl.RobotsSitemaps;
import io.descoped.dc.dsl.crawl.SitemapUrl;
import io.descoped.dc.dsl.crawl.Sitemaps;
import io.descoped.dc.dsl.crawl.Within;
import io.descoped.dc.dsl.journey.Click;
import io.descoped.dc.dsl.journey.GoTo;
import io.descoped.dc.dsl.journey.Journey;
import io.descoped.dc.dsl.journey.SelectOption;
import io.descoped.dc.dsl.journey.TypeSecret;
import io.descoped.dc.dsl.journey.WaitFor;
import io.descoped.dc.dsl.journey.WaitKind;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.JourneyStep;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Uses;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Walks a syntax tree in order and gives back every token and every comment of its text, as written, in order: the
 * keywords and signs from the kind of each node, the rest from its leaves, and each comment where the tree keeps it.
 * It proves that the tree loses nothing an author wrote but the layout; it is not a printer.
 */
final class TokenWalk {

    private final List<String> out = new ArrayList<>();

    private TokenWalk() {
    }

    static List<String> walk(SpecificationFile file) {
        TokenWalk walk = new TokenWalk();
        if (file.specification() != null) {
            walk.specification(file.specification());
        }
        walk.leading(file.end());
        return walk.out;
    }

    /** The tokens and comments of a text as the lexer reads them: the expected walk. */
    static List<String> lex(String text) {
        Lexer lexer = new Lexer(text, new Reporter("test.dc"));
        List<String> tokens = new ArrayList<>();
        for (Token token = lexer.next(); ; token = lexer.next()) {
            token.leading().comments().forEach(comment -> tokens.add(comment.text()));
            if (token.is(Token.Kind.END)) {
                return tokens;
            }
            tokens.add(token.text());
            if (token.trailing() != null) {
                tokens.add(token.trailing().text());
            }
        }
    }

    /** The own tokens of one statement, each followed by the inner comments anchored to it. */
    private final class Own {
        private final Trivia trivia;
        private int count;

        Own(Trivia trivia) {
            this.trivia = trivia;
            leading(trivia.leading());
        }

        Own token(String text) {
            out.add(text);
            for (InnerComment inner : trivia.inner()) {
                if (inner.afterToken() == count) {
                    out.add(inner.comment().text());
                }
            }
            count++;
            return this;
        }

        Own name(Name name) {
            return token(name.written());
        }

        void end() {
            if (trivia.lineEnd() != null) {
                out.add(trivia.lineEnd().text());
            }
        }
    }

    private void leading(Leading leading) {
        for (Comment comment : leading.comments()) {
            out.add(comment.text());
        }
    }

    private void specification(Specification specification) {
        Own own = new Own(specification.trivia()).token("specification").name(specification.id())
                .token(specification.name().written()).token("{");
        if (specification.uses() != null) {
            uses(specification.uses());
        }
        specification.headers().forEach(this::header);
        specification.functions().forEach(this::function);
        close(own, specification.close());
    }

    private void uses(Uses uses) {
        Own own = new Own(uses.trivia()).token("uses");
        for (int i = 0; i < uses.features().size(); i++) {
            if (i > 0) {
                own.token(",");
            }
            FeatureUse feature = uses.features().get(i);
            own.name(feature.feature());
            String version = feature.version().written();
            int dot = version.indexOf('.');
            if (dot < 0) {
                own.token(version);
            } else {
                own.token(version.substring(0, dot)).token(".").token(version.substring(dot + 1));
            }
        }
        own.end();
    }

    private void close(Own own, Leading close) {
        leading(close);
        own.token("}").end();
    }

    private void header(Header header) {
        switch (header) {
            case Topic topic -> new Own(topic.trivia()).token("topic").token(topic.topic().written()).end();
            case Parameter parameter -> {
                Own own = new Own(parameter.trivia()).token("parameter").name(parameter.name()).token("=");
                value(own, parameter.value());
                own.end();
            }
            case Source source -> {
                Own own = new Own(source.trivia()).token("source");
                value(own, source.url());
                if (source.close() == null) {
                    own.end();
                } else {
                    own.token("{");
                    source.lines().forEach(this::sourceLine);
                    close(own, source.close());
                }
            }
            case OAuth oauth -> {
                Own own = new Own(oauth.trivia()).token("auth").name(oauth.name()).token("oauth").token("{");
                oauth.lines().forEach(this::oauthLine);
                close(own, oauth.close());
            }
            case AuthFrom from -> {
                Own own = new Own(from.trivia()).token("auth").name(from.name()).token("from").name(from.journey());
                if (from.close() == null) {
                    own.end();
                } else {
                    own.token("{");
                    from.origins().forEach(this::oauthLine);
                    close(own, from.close());
                }
            }
            case Auth auth -> {
                Own own = new Own(auth.trivia()).token("auth").name(auth.name()).token("{");
                auth.requests().forEach(this::authRequest);
                auth.headers().forEach(this::headerLine);
                auth.origins().forEach(this::oauthLine);
                close(own, auth.close());
            }
        }
    }

    private void sourceLine(SourceLine line) {
        switch (line) {
            case HeaderLine header -> headerLine(header);
            case SignedBy signed -> signedBy(signed);
            case Certificate certificate -> new Own(certificate.trivia()).token("certificate")
                    .token(certificate.bundle().written()).end();
            case Limits limits -> {
                Own own = new Own(limits.trivia()).token("limits");
                if (limits.forOrigin()) {
                    own.token("for");
                    value(own, limits.origin());
                }
                own.token("{");
                limits.lines().forEach(this::limitLine);
                close(own, limits.close());
            }
        }
    }

    private void limitLine(LimitLine line) {
        switch (line) {
            case AtMost limit -> {
                Own own = new Own(limit.trivia()).token("at").token("most").token(limit.count().written());
                for (String word : limit.kind().words().split(" ")) {
                    own.token(word);
                }
                own.end();
            }
            case StartWith start -> new Own(start.trivia()).token("start").token("with")
                    .token(start.count().written()).token("at").token("once").end();
            case BusyStatus busy -> new Own(busy.trivia()).token("busy").token("when").token("status")
                    .token(busy.status().written()).end();
            case BlockedStatus blocked -> new Own(blocked.trivia()).token("blocked").token("when").token("status")
                    .token(blocked.status().written()).end();
            case BlockedBody blocked -> new Own(blocked.trivia()).token("blocked").token("when").token("body")
                    .token("under").token(blocked.kilobytes().written()).token("KB").end();
            case Budget budget -> {
                Own own = new Own(budget.trivia()).token("budget").token(budget.units().written()).token("per")
                        .token(budget.window().written());
                if (budget.fixed()) {
                    own.token("fixed");
                }
                if (budget.close() == null) {
                    own.end();
                } else {
                    own.token("{");
                    for (BudgetLine inner : budget.lines()) {
                        switch (inner) {
                            case LeftFrom left -> header(new Own(left.trivia()).token("left").token("from"),
                                    left.header()).end();
                            case RenewsFrom renews -> {
                                Own renewing = header(new Own(renews.trivia()).token("renews").token("from"),
                                        renews.header()).token("as");
                                for (String word : renews.form().words().split(" ")) {
                                    renewing.token(word);
                                }
                                renewing.end();
                            }
                        }
                    }
                    close(own, budget.close());
                }
            }
            case Cost cost -> {
                Own own = new Own(cost.trivia()).token("cost").token(cost.units().written());
                switch (cost.answer()) {
                    case null -> {
                        // the fixed cost alone
                    }
                    case CostAnswer.PerItem perItem -> query(own.token("plus").token(perItem.units().written())
                            .token("per").token("item"), perItem.query());
                    case CostAnswer.ToldByHeader header -> own.token("or").token("header")
                            .token(header.header().written());
                    case CostAnswer.ToldByQuery told -> query(own.token("or"), told.query());
                }
                if (cost.path() != null) {
                    own.token("for");
                    if (cost.method() != null) {
                        own.token(cost.method());
                    }
                    own.token(cost.path().written());
                }
                own.end();
            }
        }
    }

    private static Own header(Own own, HeaderRead read) {
        own.token("header").token(read.name().written());
        if (read.item() != null) {
            own.token("item").token(read.item().written()).token("key").token(read.key().written());
        }
        return own;
    }

    // a function's parameters: none, or names in parentheses, each after the first after a comma
    private static void parameters(Own own, List<Name> parameters) {
        if (parameters.isEmpty()) {
            return;
        }
        own.token("(");
        for (int i = 0; i < parameters.size(); i++) {
            if (i > 0) {
                own.token(",");
            }
            own.name(parameters.get(i));
        }
        own.token(")");
    }

    private void authRequest(AuthRequest request) {
        Own own = new Own(request.trivia()).token(request.method().name().toLowerCase(Locale.ROOT));
        value(own, request.url());
        own.token("{");
        request.lines().forEach(this::requestLine);
        for (AuthStep step : request.steps()) {
            switch (step) {
                case Next next -> next(next);
                case Expires expires -> {
                    Own line = new Own(expires.trivia()).token("expires").token("after");
                    query(line, expires.seconds());
                    line.token("seconds").end();
                }
            }
        }
        close(own, request.close());
    }

    private void headerLine(HeaderLine line) {
        Own own = new Own(line.trivia()).token("header").name(line.name()).token("=");
        value(own, line.value());
        own.end();
    }

    private void oauthLine(OAuthLine line) {
        switch (line) {
            case Issuer issuer -> valueLine(issuer.trivia(), "issuer", issuer.value());
            case ClientId client -> {
                Own own = new Own(client.trivia()).token("client").token("id");
                value(own, client.value());
                own.end();
            }
            case ClientProof client -> new Own(client.trivia()).token("client").token(client.kind().word())
                    .token(client.name().written()).end();
            case Grant grant -> {
                Own own = new Own(grant.trivia()).token("grant");
                for (String word : grant.kind().words().split(" ")) {
                    own.token(word);
                }
                if (grant.refreshToken() != null) {
                    own.token(grant.refreshToken().written());
                }
                if (grant.journey() != null) {
                    own.token("through").name(grant.journey());
                }
                own.end();
            }
            case Redirect redirect -> valueLine(redirect.trivia(), "redirect", redirect.value());
            case Level level -> valueLine(level.trivia(), "level", level.value());
            case Audience audience -> new Own(audience.trivia()).token("audience").token("token").token("endpoint")
                    .end();
            case Bind bind -> new Own(bind.trivia()).token("bind").token(bind.kind()).end();
            case Profile profile -> new Own(profile.trivia()).token("profile").token(profile.name())
                    .token(Long.toString(profile.version())).end();
            case Scope scope -> valueLine(scope.trivia(), "scope", scope.value());
            case Resource resource -> valueLine(resource.trivia(), "resource", resource.value());
            case Claim claim -> {
                Own own = new Own(claim.trivia()).token("claim").name(claim.name()).token("=");
                value(own, claim.value());
                own.end();
            }
            case LoginOrigin origin -> valueLine(origin.trivia(), "for", origin.origin());
        }
    }

    private void valueLine(Trivia trivia, String word, Value value) {
        Own own = new Own(trivia).token(word);
        value(own, value);
        own.end();
    }

    private void function(Function function) {
        switch (function) {
            case Request request -> {
                Own own = new Own(request.trivia()).token(request.method().name().toLowerCase(Locale.ROOT))
                        .name(request.name());
                parameters(own, request.parameters());
                value(own, request.url());
                own.token("{");
                request.lines().forEach(this::requestLine);
                request.steps().forEach(this::step);
                close(own, request.close());
            }
            case Feed feed -> {
                Own own = new Own(feed.trivia()).token("feed").name(feed.name());
                parameters(own, feed.parameters());
                value(own, feed.url());
                own.token("{");
                feed.lines().forEach(this::requestLine);
                feed.paging().stream().filter(Start.class::isInstance).forEach(this::feedLine);
                feed.steps().forEach(this::step);
                feed.paging().stream().filter(line -> !(line instanceof Start)).forEach(this::feedLine);
                close(own, feed.close());
            }
            case Crawl crawl -> {
                Own own = new Own(crawl.trivia()).token("crawl").name(crawl.name());
                value(own, crawl.url());
                own.token("{");
                crawl.lines().forEach(this::crawlLine);
                close(own, crawl.close());
            }
            case ConnectorFunction connector -> {
                Own own = new Own(connector.trivia()).name(connector.feature()).name(connector.name()).token("{");
                connector.lines().forEach(this::connectorLine);
                close(own, connector.close());
            }
            case Journey journey -> {
                Own own = new Own(journey.trivia()).token("journey").name(journey.name());
                if (journey.url() != null) {
                    value(own, journey.url());
                }
                own.token("{");
                journey.lines().forEach(this::journeyLine);
                journey.steps().forEach(this::step);
                close(own, journey.close());
            }
        }
    }

    private void connectorLine(ConnectorLine line) {
        switch (line) {
            case RequestAuth auth -> new Own(auth.trivia()).token("auth").name(auth.name()).end();
            case WordLine word -> {
                Own own = new Own(word.trivia()).name(word.word());
                for (Piece piece : word.pieces()) {
                    switch (piece) {
                        case Piece.Keyword keyword -> own.token(keyword.word());
                        case Piece.Sign sign -> own.token(sign.sign());
                        case Piece.Filled(_, Name name) -> own.name(name);
                        case Piece.Filled(_, DurationLiteral duration) -> own.token(duration.written());
                        case Piece.Filled(_, Value value) -> value(own, value);
                        case Piece.Filled filled -> throw new IllegalStateException("a slot filled with " + filled);
                    }
                }
                if (word.block() == null) {
                    own.end();
                } else {
                    own.token("{");
                    word.block().lines().forEach(this::connectorLine);
                    close(own, word.block().close());
                }
            }
        }
    }

    private void journeyLine(JourneyLine line) {
        switch (line) {
            case FetchWith fetch -> fetchWith(fetch);
            case Restart restart -> feedLine(restart);
            case GoTo go -> valueLine(go.trivia(), "go", go.url(), "to");
            case TypeSecret type -> {
                Own own = new Own(type.trivia()).token("type");
                query(own, type.target());
                value(own.token("from"), type.secret());
                own.end();
            }
            case Click click -> {
                Own own = new Own(click.trivia()).token("click");
                query(own, click.target());
                own.end();
            }
            case SelectOption select -> {
                Own own = new Own(select.trivia()).token("select");
                query(own, select.target());
                value(own.token("option"), select.option());
                own.end();
            }
            case WaitFor wait -> {
                Own own = new Own(wait.trivia()).token("wait").token("for");
                if (wait.kind() == WaitKind.ELEMENT) {
                    query(own, wait.element());
                } else if (wait.kind() == WaitKind.REDIRECT) {
                    own.token(wait.kind().word());
                } else {
                    value(own.token(wait.kind().word()), wait.value());
                }
                own.token("up").token("to").token(wait.upTo().written()).end();
            }
            case JourneyRequest request -> {
                Own own = new Own(request.trivia()).token(request.method().name().toLowerCase(Locale.ROOT));
                value(own, request.url());
                own.token("{");
                request.lines().forEach(this::requestLine);
                for (JourneyStep step : request.steps()) {
                    switch (step) {
                        case Next next -> next(next);
                        case AnswerWait wait -> {
                            Own waits = new Own(wait.trivia()).token("wait").token("for");
                            query(waits, wait.left());
                            query(waits.token(wait.comparison().sign()), wait.right());
                            waits.token("every").token(wait.every().written()).token("up").token("to")
                                    .token(wait.upTo().written()).end();
                        }
                    }
                }
                close(own, request.close());
            }
        }
    }

    private void crawlLine(CrawlLine line) {
        switch (line) {
            case RequestAuth auth -> new Own(auth.trivia()).token("auth").name(auth.name()).end();
            case FetchWith fetch -> fetchWith(fetch);
            case Within within -> {
                Own own = new Own(within.trivia()).token("within");
                value(own, within.prefix());
                for (int i = 0; i < within.except().size(); i++) {
                    own.token(i == 0 ? "except" : ",");
                    value(own, within.except().get(i));
                }
                own.end();
            }
            case Sitemaps sitemaps -> {
                Own own = new Own(sitemaps.trivia()).token("sitemaps").token("from");
                for (int i = 0; i < sitemaps.sources().size(); i++) {
                    if (i > 0) {
                        own.token(",");
                    }
                    switch (sitemaps.sources().get(i)) {
                        case RobotsSitemaps _ -> own.token("robots");
                        case SitemapUrl sitemap -> value(own, sitemap.url());
                    }
                }
                own.end();
            }
            case FollowLinks follow -> {
                Own own = new Own(follow.trivia()).token("follow").token("links");
                if (follow.region() != null) {
                    own.token("in");
                    query(own, follow.region());
                }
                own.token("to").token("depth").token(follow.depth().written()).end();
            }
            case Keep keep -> {
                Own own = new Own(keep.trivia()).token("keep");
                for (int i = 0; i < keep.kinds().size(); i++) {
                    if (i > 0) {
                        own.token(",");
                    }
                    own.name(keep.kinds().get(i));
                }
                own.end();
            }
            case Pages pages -> new Own(pages.trivia()).token("pages").token("at").token("most")
                    .token(pages.most().written()).end();
            case Revisit revisit -> new Own(revisit.trivia()).token("revisit").token("after")
                    .token(revisit.days().written()).token("days");
            case RobotsAllow allow -> valueLine(allow.trivia(), "robots", allow.prefix(), "allow");
        }
    }

    private void valueLine(Trivia trivia, String word, Value value, String keyword) {
        Own own = new Own(trivia).token(word).token(keyword);
        value(own, value);
        own.end();
    }

    private void requestLine(RequestLine line) {
        switch (line) {
            case HeaderLine header -> headerLine(header);
            case RequestAuth auth -> new Own(auth.trivia()).token("auth").name(auth.name()).end();
            case SignedBy signed -> signedBy(signed);
            case FetchWith fetch -> fetchWith(fetch);
            case Body body -> {
                Own own = new Own(body.trivia()).token("body").token(body.encoding().name().toLowerCase(Locale.ROOT));
                value(own, body.value());
                own.end();
            }
            case Part part -> {
                Own own = new Own(part.trivia()).token("part").name(part.name());
                if (part.file() != null) {
                    value(own.token("file"), part.file());
                }
                value(own.token("="), part.value());
                if (part.charset() != null) {
                    own.token("charset").token(part.charset().written());
                }
                own.end();
            }
            case Retry retry -> new Own(retry.trivia()).token("retry").token("while").token(retry.status().written())
                    .token("every").token(retry.every().written()).end();
            case Accept accept -> accept(accept);
        }
    }

    private void signedBy(SignedBy signed) {
        Own own = new Own(signed.trivia()).token("signed").token("by").name(signed.provider()).token(".")
                .name(signed.signer()).token("(");
        for (int i = 0; i < signed.arguments().size(); i++) {
            if (i > 0) {
                own.token(",");
            }
            own.name(signed.arguments().get(i).name());
            if (signed.arguments().get(i).value() != null) {
                own.token("=");
                argument(own, signed.arguments().get(i).value());
            }
        }
        own.token(")").end();
    }

    private void fetchWith(FetchWith fetch) {
        Own own = new Own(fetch.trivia()).token("fetch").token("with").name(fetch.fetcher()).token("(");
        for (int i = 0; i < fetch.options().size(); i++) {
            if (i > 0) {
                own.token(",");
            }
            own.name(fetch.options().get(i).name());
            if (fetch.options().get(i).value() != null) {
                own.token("=");
                argument(own, fetch.options().get(i).value());
            }
        }
        own.token(")").end();
    }

    private void accept(Accept accept) {
        Own own = new Own(accept.trivia()).token("accept");
        for (int i = 0; i < accept.codes().size(); i++) {
            Code code = accept.codes().get(i);
            if (i > 0) {
                own.token(",");
            }
            own.token(code.from().written());
            if (code.to() != null) {
                own.token("..").token(code.to().written());
            }
        }
        if (accept.when() != null) {
            query(own.token("when"), accept.when());
            own.token("is");
            List<StringLiteral> values = accept.values();
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    own.token(",");
                }
                own.token(values.get(i).written());
            }
        }
        own.end();
    }

    private void feedLine(FeedLine line) {
        switch (line) {
            case Start start -> {
                Own own = new Own(start.trivia()).token("start").name(start.name()).token("=");
                if (start.value() != null) {
                    value(own, start.value());
                } else {
                    value(own.token("get"), start.url());
                    query(own, start.query());
                }
                own.end();
            }
            case Next next -> next(next);
            case Stop stop -> {
                Own own = new Own(stop.trivia()).token("stop").token("when");
                query(own, stop.left());
                query(own.token(stop.comparison().sign()), stop.right());
                own.end();
            }
            case Restart restart -> {
                Own own = new Own(restart.trivia()).token("restart").token("when").token("status");
                for (int i = 0; i < restart.statuses().size(); i++) {
                    if (i > 0) {
                        own.token(",");
                    }
                    own.token(restart.statuses().get(i).written());
                }
                own.end();
            }
            case Carry carry -> {
                Own own = new Own(carry.trivia()).token("carry").name(carry.name()).token("=");
                if (carry.started() == null) {
                    query(own, carry.query());
                } else {
                    own.token("started");
                    if (carry.started().minus() != null) {
                        own.token("minus").token(carry.started().minus().written());
                    }
                    if (carry.started().pattern() != null) {
                        own.token("as").token(carry.started().pattern().written());
                    }
                    if (carry.started().zone() != null) {
                        own.token("in").token(carry.started().zone().written());
                    }
                    own.end();
                }
                own.end();
            }
        }
    }

    private void next(Next next) {
        Own own = new Own(next.trivia()).token("next").name(next.name()).token("=");
        query(own, next.query());
        if (next.offset() != null) {
            own.token(next.offset().minus() ? "-" : "+").token(next.offset().amount().written());
        }
        own.end();
    }

    private void step(Step step) {
        switch (step) {
            case Call call -> call(call);
            case Items items -> {
                Own own = new Own(items.trivia()).token("items");
                query(own, items.split());
                query(own.token("key"), items.key());
                own.token("{");
                items.variables().forEach(this::itemVariable);
                items.steps().forEach(this::step);
                close(own, items.close());
            }
            case Each each -> {
                Own own = new Own(each.trivia()).token("each");
                query(own, each.query());
                own.token("{");
                each.steps().forEach(this::step);
                close(own, each.close());
            }
            case Store store -> store(store);
            case Process process -> {
                Own own = new Own(process.trivia()).token("process").token(process.processor().written());
                names(own, "yields", process.yields());
                own.end();
            }
        }
    }

    private void call(Call call) {
        Own own = new Own(call.trivia()).token("call").name(call.function()).token("(");
        for (int i = 0; i < call.arguments().size(); i++) {
            Argument argument = call.arguments().get(i);
            if (i > 0) {
                own.token(",");
            }
            own.name(argument.name());
            if (argument.query() != null) {
                query(own.token("="), argument.query());
            }
        }
        own.token(")");
        own.end();
    }

    private void itemVariable(ItemVariable variable) {
        Own own = new Own(variable.trivia()).token("var").name(variable.name()).token("=");
        query(own, variable.query());
        own.end();
    }

    private void store(Store store) {
        Own own = new Own(store.trivia()).token("store");
        if (store.name() != null) {
            own.name(store.name());
        } else {
            value(own, store.value());
        }
        if (store.state() != null) {
            own.token("with").token("{");
            store.state().entries().forEach(this::stateEntry);
            close(own, store.state().close());
        } else {
            own.end();
        }
    }

    private void stateEntry(StateEntry entry) {
        Own own = new Own(entry.trivia()).name(entry.name()).token("=");
        value(own, entry.value());
        own.end();
    }

    private static void names(Own own, String word, List<Name> names) {
        for (int i = 0; i < names.size(); i++) {
            own.token(i == 0 ? word : ",");
            own.name(names.get(i));
        }
    }

    private static void value(Own own, Value value) {
        switch (value) {
            case StringLiteral string -> own.token(string.written());
            case IntegerLiteral number -> own.token(number.written());
            case BooleanLiteral bool -> own.token(bool.written());
            case SettingValue setting -> own.token("setting").token(setting.name().written());
            case SecretValue secret -> own.token("secret").token(secret.name().written());
            case CallValue call -> {
                own.name(call.provider()).token(".").name(call.function()).token("(");
                for (int i = 0; i < call.arguments().size(); i++) {
                    if (i > 0) {
                        own.token(",");
                    }
                    argument(own, call.arguments().get(i));
                }
                own.token(")");
            }
        }
    }

    private static void argument(Own own, CallArgument argument) {
        switch (argument) {
            case Name name -> own.name(name);
            case RawLiteral raw -> own.token(raw.written());
            case IntegerLiteral number -> own.token(number.written());
            case BooleanLiteral bool -> own.token(bool.written());
            case SettingValue setting -> own.token("setting").token(setting.name().written());
        }
    }

    private static void query(Own own, Query query) {
        for (int i = 0; i < query.terms().size(); i++) {
            if (i > 0) {
                own.token("|");
            }
            term(own, query.terms().get(i));
        }
    }

    private static void term(Own own, Term term) {
        switch (term) {
            case LanguageTerm language -> {
                own.name(language.language()).token(language.text().written());
                List<Binding> bindings = language.bindings();
                for (int i = 0; i < bindings.size(); i++) {
                    own.token(i == 0 ? "with" : ",");
                    if (i == 0) {
                        own.token("{");
                    }
                    own.name(bindings.get(i).name());
                    if (bindings.get(i).variable() != null) {
                        own.token("=").name(bindings.get(i).variable());
                    }
                }
                if (!bindings.isEmpty()) {
                    own.token("}");
                }
            }
            case BodyTerm _ -> own.token("body");
            case JsonItemsTerm _ -> own.token("json-items");
            case XmlItemsTerm _ -> own.token("xml-items");
            case NameTerm name -> own.name(name.name());
            case LiteralTerm literal -> value(own, literal.value());
        }
    }
}
