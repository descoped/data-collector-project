package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.LoginOrigin;
import io.descoped.dc.dsl.syntax.Name;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One login, the mirror of {@link LoginReader}: its requests in order, each with its lines
 * ({@link RequestLineWriter}), its <code>next</code> lines and its <code>expires</code> line, in that order; then
 * its headers, one line for each value; then its origins, one <code>for</code> line each. The names of the
 * <code>next</code> lines of one login are its own, as the reader takes them.
 */
final class LoginWriter {

    private static final String NAME = "name";

    private final Printing printing;

    LoginWriter(Printing printing) {
        this.printing = printing;
    }

    Auth login(Login login) {
        StepAddress at = StepAddress.login(login.id());
        String block = Printing.named("login", login.id());
        Set<String> nextNames = new HashSet<>();
        List<AuthRequest> requests = new ArrayList<>(login.requests().size());
        for (int i = 0; i < login.requests().size(); i++) {
            requests.add(request(login.requests().get(i), at.part("requests").index(i), i, block, nextNames));
        }
        List<HeaderLine> headers = new ArrayList<>();
        RequestLineWriter.headers(printing, login.headers(), at, "headers", headers);
        List<LoginOrigin> origins = new ArrayList<>(login.origins().size());
        for (int i = 0; i < login.origins().size(); i++) {
            origins.add(new LoginOrigin(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing,
                    login.origins().get(i), at.part("origins").index(i), null, "an origin of " + block)));
        }
        return new Auth(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(login.id(), at, "id", "the login"),
                requests, headers, origins, Leading.NONE);
    }

    // block: the login, for a message
    private AuthRequest request(LoginRequest request, StepAddress at, int index, String block,
                                Set<String> nextNames) {
        String what = "the request " + (index + 1) + " of " + block;
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url", "the URL of "
                + what);
        if (request.url() instanceof FunctionCall) {
            // in a login, a method word that a name follows starts a function, not a request
            printing.report(PrintCodes.NOT_WRITABLE, at, "url", "the URL of " + what + " is a call, which the text"
                    + " writes as a string there: \"${...}\"");
        }
        RequestLineWriter lines = new RequestLineWriter(printing, at, what);
        List<AuthStep> steps = new ArrayList<>(request.next().size() + 1);
        for (int i = 0; i < request.next().size(); i++) {
            Next next = request.next().get(i);
            StepAddress field = at.part("next").index(i);
            Name name = printing.name(next.name(), field, NAME, "the next value");
            if (!nextNames.add(next.name())) {
                printing.report(PrintCodes.DUPLICATE_NEXT, field, NAME, Printing.named("next value", next.name())
                        + " is given twice in " + block + "; the text reads the next values of a login by name");
            }
            steps.add(new io.descoped.dc.dsl.syntax.Next(Printing.NO_SPAN, Printing.NO_TRIVIA, name,
                    QueryWriter.query(printing, next.query(), field.part("query")),
                    ValueWriter.offset(printing, next.add(), field)));
        }
        if (request.expires() != null) {
            steps.add(new Expires(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    QueryWriter.query(printing, request.expires(), at.part("expires"))));
        }
        return new AuthRequest(Printing.NO_SPAN, Printing.NO_TRIVIA, FunctionWriter.method(request.method()), url,
                lines.lines(null, request.signer(), null, request.headers(), request.body(), request.retry(),
                        request.accept()), steps,
                Leading.NONE);
    }
}
