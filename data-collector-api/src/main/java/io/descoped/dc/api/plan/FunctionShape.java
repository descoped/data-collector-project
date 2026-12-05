package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.model.Text;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The checks of {@link ModelChecks} that one function decides alone, whichever call path reaches it, and so are made
 * on every function, reached or not: a call of a function the specification does not have, a body signed by an
 * identity it does not have, a login the specification does not have, more than one items step in the function, an
 * items step inside items or each, a next value of a feed that has another name than its paging value, json-items or
 * xml-items elsewhere than as the split of items directly in the request or the feed, and headers whose names differ
 * only in case. Its addresses start at the function: they do
 * not depend on the call path. The same checks are made on every login, its addresses starting at the login.
 */
final class FunctionShape {

    static final String STEPS = "steps";
    static final String TARGET = "target";
    static final String HEADERS = "headers";
    private static final String TOKEN_MARKS = "!#$%&'*+-.^_`|~";
    private static final int MAX_SHOWN = 40;

    private final Set<String> functionIds;
    private final Set<String> identityIds;
    private final Set<String> loginIds;
    private final CheckFindings findings;

    FunctionShape(Set<String> functionIds, Set<String> identityIds, Set<String> loginIds, CheckFindings findings) {
        this.functionIds = functionIds;
        this.identityIds = identityIds;
        this.loginIds = loginIds;
        this.findings = findings;
    }

    /**
     * Checks one login: the headers it gives, and each of its requests as a request is checked.
     *
     * @param login the login
     */
    void check(Login login) {
        StepAddress at = StepAddress.login(login.id());
        String of = " of the login " + login.id();
        headers(login.headers(), at, "the login " + login.id());
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            headers(request.headers(), requestAt, "the request " + (i + 1) + of);
            sign(request.body(), requestAt);
            accepts(request.accept(), requestAt);
            for (int j = 0; j < request.next().size(); j++) {
                query(request.next().get(j).query(), false, requestAt.part("next").index(j), "query");
            }
            if (request.expires() != null) {
                query(request.expires(), false, requestAt, "expires");
            }
        }
    }

    /**
     * Checks one function.
     *
     * @param function the function
     */
    void check(Function function) {
        StepAddress at = StepAddress.of(function.id());
        switch (function) {
            case Request request -> request(request, at);
            case Feed feed -> feed(feed, at);
        }
    }

    /**
     * Reports the names of a map of headers that are not tokens of HTTP, and the names that differ only in upper and
     * lower case, once for each name after the first of its kind.
     *
     * @param headers the headers by name
     * @param at      the address of the function, or {@code null} for the specification's headers
     * @param whose   whose headers they are, for the message
     */
    void headers(Map<String, ?> headers, StepAddress at, String whose) {
        Map<String, String> firstByLowerCase = new LinkedHashMap<>();
        for (String name : headers.keySet()) {
            if (!isToken(name)) {
                findings.error(ModelCheckCodes.HEADER_NAME, at, HEADERS, "The header " + shown(name) + " of " + whose
                        + " has a name that HTTP does not allow: a header name is letters, digits and the characters"
                        + " " + TOKEN_MARKS + ", with no space");
            }
            String first = firstByLowerCase.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            if (first != null) {
                findings.warning(ModelCheckCodes.HEADER_CASE, at, HEADERS, "The headers " + first + " and " + name
                        + " of " + whose + " differ only in upper and lower case: HTTP reads them as one header");
            }
        }
    }

    // a token of HTTP (RFC 9110): ASCII letters, digits and the marks
    private static boolean isToken(String name) {
        return !name.isEmpty() && name.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || TOKEN_MARKS.indexOf(c) >= 0);
    }

    // a name for a message: at most 40 characters, and every character that is not visible ASCII as a question mark
    private static String shown(String name) {
        StringBuilder shown = new StringBuilder();
        name.chars().limit(MAX_SHOWN).forEach(c -> shown.append(c > ' ' && c < 0x7f ? (char) c : c == ' ' ? ' ' : '?'));
        return name.length() > MAX_SHOWN ? shown + "..." : shown.toString();
    }

    private void request(Request request, StepAddress at) {
        login(request.login(), at, "request");
        headers(request.headers(), at, "the request " + request.id());
        sign(request.body(), at);
        accepts(request.accept(), at);
        steps(request.steps(), at);
    }

    // a feed: its login, its headers and accepts, the queries of its start, its next and its stop, the name of its next,
    // and its steps
    private void feed(Feed feed, StepAddress at) {
        login(feed.login(), at, "feed");
        headers(feed.headers(), at, "the feed " + feed.id());
        accepts(feed.accept(), at);
        if (feed.start().query() != null) {
            query(feed.start().query(), false, at.part("start"), "query");
        }
        steps(feed.steps(), at);
        StepAddress next = at.part("next");
        if (!feed.next().name().equals(feed.start().name())) {
            findings.error(ModelCheckCodes.NEXT_NAME, next, "name", "The next value of the feed " + feed.id()
                    + " is named " + feed.next().name() + ", and its paging value is " + feed.start().name()
                    + ": a feed has one paging value, which its start and its next name");
        }
        query(feed.next().query(), false, next, "query");
        if (feed.stop() != null) {
            query(feed.stop().left(), false, at.part("stop"), "left");
            query(feed.stop().right(), false, at.part("stop"), "right");
        }
    }

    private void login(String login, StepAddress at, String kind) {
        if (login != null && !loginIds.contains(login)) {
            findings.error(ModelCheckCodes.UNKNOWN_AUTH, at, "login", "The " + kind + " names the login " + login
                    + ", which the specification does not have");
        }
    }

    // a body signed by an identity the specification does not have
    private void sign(RequestBody body, StepAddress at) {
        Sign sign = switch (body) {
            case Text text -> text.sign();
            case Form form -> form.sign();
            case null, default -> null;
        };
        if (sign != null && !identityIds.contains(sign.identity())) {
            findings.error(ModelCheckCodes.UNKNOWN_IDENTITY, at.part("body"), "sign",
                    "The body is signed by the identity " + sign.identity()
                            + ", which the specification does not have");
        }
    }

    private void accepts(List<Accept> accepts, StepAddress at) {
        for (Accept accept : accepts) {
            if (accept.when() != null) {
                query(accept.when().query(), false, at, "accept");
            }
        }
    }

    // the steps of the request, and under its items and each steps, without recursion: a model may nest deeply
    private void steps(List<Step> steps, StepAddress function) {
        Deque<Placed> pending = new ArrayDeque<>();
        pushAll(steps, function, false, pending);
        boolean hasItems = false;
        while (!pending.isEmpty()) {
            Placed placed = pending.pop();
            if (placed.step() instanceof Items && !placed.nested()) {
                if (hasItems) {
                    findings.error(ModelCheckCodes.MORE_THAN_ONE_ITEMS, placed.at(), null,
                            "The function " + idOf(function) + " has more than one items step");
                }
                hasItems = true;
            }
            step(placed, pending);
        }
    }

    private void step(Placed placed, Deque<Placed> pending) {
        StepAddress at = placed.at();
        switch (placed.step()) {
            case Items items -> {
                if (placed.nested()) {
                    findings.error(ModelCheckCodes.NESTED_ITEMS, at, null,
                            "An items step is inside another items step or an each step");
                }
                query(items.split(), !placed.nested(), at, "split");
                query(items.key(), false, at, "key");
                items.variables().values().forEach(query -> query(query, false, at, "variables"));
                pushAll(items.steps(), at, true, pending);
            }
            case Each each -> {
                query(each.split(), false, at, "split");
                pushAll(each.steps(), at, true, pending);
            }
            case Call call -> call(call, at);
            default -> {
                // a store or a process has no query and no call
            }
        }
    }

    private void call(Call call, StepAddress at) {
        if (!functionIds.contains(call.target())) {
            findings.error(ModelCheckCodes.UNKNOWN_FUNCTION, at, TARGET,
                    "The call names the function " + call.target() + ", which the specification does not have");
        }
        call.arguments().values().forEach(query -> query(query, false, at, "arguments"));
    }

    // json-items and xml-items end a chain of inputs; the first query of the chain is the one the field holds
    private void query(Query query, boolean streamAllowed, StepAddress at, String field) {
        Query current = query;
        boolean first = true;
        while (current != null) {
            Query input = switch (current) {
                case LanguageQuery language -> language.input();
                case Eval eval -> eval.input();
                case StreamItems items -> {
                    if (!(first && streamAllowed)) {
                        findings.error(ModelCheckCodes.MISPLACED_STREAM_ITEMS, at, field, word(items.format())
                                + " is only the split of an items step directly in a request or a feed");
                    }
                    yield null;
                }
                default -> null;
            };
            current = input;
            first = false;
        }
    }

    private static String word(StreamFormat format) {
        return format == StreamFormat.JSON ? "json-items" : "xml-items";
    }

    private void pushAll(List<Step> steps, StepAddress parent, boolean nested, Deque<Placed> pending) {
        if (parent.segments().size() >= ModelChecks.MAX_DEPTH) {
            findings.tooLarge(ModelChecks.TOO_DEEP);
            return;
        }
        for (int i = steps.size() - 1; i >= 0; i--) {
            pending.push(new Placed(steps.get(i), parent.step(STEPS, i), nested));
        }
    }

    private static String idOf(StepAddress function) {
        return ((StepAddress.Function) function.segments().getFirst()).id();
    }

    // a step, its address in its function, and whether it is inside an items or each step
    private record Placed(Step step, StepAddress at, boolean nested) {
    }
}
