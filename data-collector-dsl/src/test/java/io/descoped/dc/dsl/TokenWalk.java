package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Accept;
import io.descoped.dc.dsl.syntax.Argument;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Binding;
import io.descoped.dc.dsl.syntax.Body;
import io.descoped.dc.dsl.syntax.BodyTerm;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.Bundle;
import io.descoped.dc.dsl.syntax.Call;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.Code;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.Console;
import io.descoped.dc.dsl.syntax.Cursor;
import io.descoped.dc.dsl.syntax.Each;
import io.descoped.dc.dsl.syntax.ExpressionTerm;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.ItemVariable;
import io.descoped.dc.dsl.syntax.Items;
import io.descoped.dc.dsl.syntax.JsonItemsTerm;
import io.descoped.dc.dsl.syntax.JwtLine;
import io.descoped.dc.dsl.syntax.KeepPages;
import io.descoped.dc.dsl.syntax.LanguageTerm;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Limit;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Next;
import io.descoped.dc.dsl.syntax.Paginate;
import io.descoped.dc.dsl.syntax.PaginateLine;
import io.descoped.dc.dsl.syntax.Part;
import io.descoped.dc.dsl.syntax.Process;
import io.descoped.dc.dsl.syntax.Query;
import io.descoped.dc.dsl.syntax.ReadAhead;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.RequestAuth;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Retry;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.StateEntry;
import io.descoped.dc.dsl.syntax.Step;
import io.descoped.dc.dsl.syntax.Store;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Term;
import io.descoped.dc.dsl.syntax.TimeToLive;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.UntilExpression;
import io.descoped.dc.dsl.syntax.UntilNull;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.dsl.syntax.Var;
import io.descoped.dc.dsl.syntax.XmlItemsTerm;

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
        specification.headers().forEach(this::header);
        specification.functions().forEach(this::function);
        close(own, specification.close());
    }

    private void close(Own own, Leading close) {
        leading(close);
        own.token("}").end();
    }

    private void header(Header header) {
        switch (header) {
            case Topic topic -> new Own(topic.trivia()).token("topic").token(topic.topic().written()).end();
            case Limit limit -> new Own(limit.trivia()).token("limit").token(limit.entries().written())
                    .token("entries").end();
            case Certificate certificate -> new Own(certificate.trivia()).token("certificate")
                    .token(certificate.bundle().written()).end();
            case HeaderLine line -> headerLine(line);
            case Var variable -> {
                Own own = new Own(variable.trivia()).token("var").name(variable.name());
                if (variable.value() != null) {
                    value(own.token("="), variable.value());
                }
                own.end();
            }
            case Identity identity -> {
                Own own = new Own(identity.trivia()).token("identity").name(identity.name()).token("jwt").token("{");
                identity.lines().forEach(this::jwtLine);
                close(own, identity.close());
            }
            case Auth auth -> {
                Own own = new Own(auth.trivia()).token("auth").name(auth.name()).token("{");
                auth.requests().forEach(this::authRequest);
                auth.headers().forEach(this::headerLine);
                close(own, auth.close());
            }
        }
    }

    private void authRequest(AuthRequest request) {
        Own own = new Own(request.trivia()).token(request.method().name().toLowerCase(Locale.ROOT));
        value(own, request.url());
        own.token("{");
        request.lines().forEach(this::requestLine);
        for (AuthStep step : request.steps()) {
            switch (step) {
                case Next next -> step(next);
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

    private void jwtLine(JwtLine line) {
        switch (line) {
            case Bundle bundle -> new Own(bundle.trivia()).token("bundle").token(bundle.bundle().written()).end();
            case Issuer issuer -> valueLine(issuer.trivia(), "issuer", issuer.value());
            case Audience audience -> valueLine(audience.trivia(), "audience", audience.value());
            case Scope scope -> valueLine(scope.trivia(), "scope", scope.value());
            case TimeToLive ttl -> valueLine(ttl.trivia(), "ttl", ttl.value());
            case Claim claim -> {
                Own own = new Own(claim.trivia()).token("claim").name(claim.name()).token("=");
                value(own, claim.value());
                own.end();
            }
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
                value(own, request.url());
                own.token("{");
                request.lines().forEach(this::requestLine);
                request.steps().forEach(this::step);
                close(own, request.close());
            }
            case Paginate paginate -> {
                Own own = new Own(paginate.trivia()).token("paginate").name(paginate.name()).token("{");
                paginate.lines().forEach(this::paginateLine);
                step(paginate.call());
                close(own, paginate.close());
            }
        }
    }

    private void requestLine(RequestLine line) {
        switch (line) {
            case HeaderLine header -> headerLine(header);
            case RequestAuth auth -> new Own(auth.trivia()).token("auth").name(auth.name()).end();
            case Body body -> {
                Own own = new Own(body.trivia()).token("body").token(body.encoding().name().toLowerCase(Locale.ROOT));
                if (body.sign() != null) {
                    own.token("sign").name(body.sign().identity()).token("as").name(body.sign().variable());
                }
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

    private void paginateLine(PaginateLine line) {
        switch (line) {
            case Cursor cursor -> new Own(cursor.trivia()).token("cursor").name(cursor.name()).token("=")
                    .name(cursor.variable()).end();
            case UntilNull until -> new Own(until.trivia()).token("until").name(until.variable()).token("is")
                    .token("null").end();
            case UntilExpression until -> new Own(until.trivia()).token("until").token(until.condition().written())
                    .end();
            case ReadAhead readAhead -> new Own(readAhead.trivia()).token("read-ahead")
                    .token(readAhead.positions().written()).end();
            case KeepPages keepPages -> new Own(keepPages.trivia()).token("keep-pages").end();
        }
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
            case Next next -> {
                Own own = new Own(next.trivia()).token("next").name(next.name()).token("=");
                query(own, next.query());
                own.end();
            }
            case Console console -> new Own(console.trivia()).token("console").end();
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
            query(own.name(argument.name()).token("="), argument.query());
        }
        own.token(")");
        names(own, "require", call.require());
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
        own.token(switch (value) {
            case StringLiteral string -> string.written();
            case io.descoped.dc.dsl.syntax.Expression expression -> expression.written();
            case IntegerLiteral number -> number.written();
            case BooleanLiteral bool -> bool.written();
        });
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
            case ExpressionTerm expression -> own.token(expression.expression().written());
        }
        if (term.as() != null) {
            own.token("as").name(term.as());
        }
    }
}
