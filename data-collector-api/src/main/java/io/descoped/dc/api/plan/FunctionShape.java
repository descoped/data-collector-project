package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.WaitFor;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The checks of {@link ModelChecks} that one function decides alone, whichever call path reaches it, and so are made
 * on every function, reached or not: a call of a function the specification does not have, a call that misses a
 * parameter of its function or gives one it does not take, a login the specification does not have, more than one items
 * step in the function, an items step inside items or each, a next value of a feed that has another name than its
 * paging value, json-items or xml-items elsewhere than as the split of items directly in the request or the feed,
 * headers whose names differ only in case, a name of a parameter, a paging value or an item's variable that is
 * {@code key} or that the function already sees, a URL that starts with {@code /} without a source, and a URL that goes to an
 * origin the request's login or signer is not for ({@link HostBinding}). Its addresses start at the function: they do
 * not depend on the call path. The same checks are made on every login by requests, its addresses starting at the
 * login, and on every request of a journey by requests, whose values are named as a function's parameters are.
 */
final class FunctionShape {

    static final String STEPS = "steps";
    static final String TARGET = "target";
    private static final String ARGUMENTS = "arguments";
    static final String HEADERS = "headers";
    static final String KEY = "key";
    private static final String URL = "url";
    private static final String NAME = "name";
    private static final String TOKEN_MARKS = "!#$%&'*+-.^_`|~";
    private static final int MAX_SHOWN = 40;
    // the statuses dc answers itself, which a restart cannot name
    private static final Set<Integer> RESTART_RESERVED = Set.of(401, 429, 503);

    // the parameters of each function, by its id
    private final Map<String, List<String>> parameters;
    private final Set<String> specificationParameters;
    private final boolean hasSource;
    private final Set<String> loginIds;
    private final HostBinding hosts;
    private final CheckFindings findings;

    FunctionShape(Map<String, List<String>> parameters, Set<String> specificationParameters, boolean hasSource,
                  Set<String> loginIds, HostBinding hosts, CheckFindings findings) {
        this.parameters = parameters;
        this.specificationParameters = specificationParameters;
        this.hasSource = hasSource;
        this.loginIds = loginIds;
        this.hosts = hosts;
        this.findings = findings;
    }

    // the message of a name that is key, the key of an item
    static String keyTaken(String what) {
        return "The name of " + what + " is key, which is the key of an item: give it another name";
    }

    /**
     * Checks one login by requests: the headers it gives, and each of its requests as a request is checked, the login
     * it uses among them.
     *
     * @param login the login
     */
    void check(RequestLogin login) {
        StepAddress at = StepAddress.login(login.id());
        String of = " of the login " + login.id();
        headers(login.headers(), at, "the login " + login.id());
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            String what = "the request " + (i + 1) + of;
            login(request.login(), requestAt, "request " + (i + 1) + of);
            url(request.url(), requestAt, URL);
            // a login's request goes where its URL says, signed by its own signer wherever that is
            hosts.check(requestAt, URL, request.url(), request.login(), null, what);
            headers(request.headers(), requestAt, what);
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
        Set<String> seen = new LinkedHashSet<>(specificationParameters);
        for (String parameter : function.parameters()) {
            name(parameter, "the parameter " + parameter + " of the function " + function.id(), seen, at,
                    "parameters");
            seen.add(parameter);
        }
        switch (function) {
            case Request request -> request(request, at, seen);
            case Feed feed -> feed(feed, at, seen);
            case Crawl crawl -> crawl(crawl, at);
            case Journey journey -> journey(journey, at, seen);
            // a connector: its login; what it writes in its block is checked by dc and by the connector
            case Connector connector -> login(connector.login(), at, "connector");
        }
    }

    // a journey: in a browser, its URLs, which start with / only with a source; by requests, each request as a
    // request is checked, and the names of the values it reads; then its steps on the page or the answer, as a
    // request's; its own checks are dc's
    private void journey(Journey journey, StepAddress at, Set<String> seen) {
        switch (journey.walk()) {
            case InBrowser browser -> {
                if (browser.url() != null) {
                    url(browser.url(), at, URL);
                }
                for (int i = 0; i < browser.steps().size(); i++) {
                    StepAddress step = at.part("browserSteps").index(i);
                    switch (browser.steps().get(i)) {
                        case GoTo(var url) -> url(url, step, URL);
                        case WaitFor(WaitFor.Url(var url), _) -> url(url, step, "until");
                        default -> {
                            // a selector, a secret or a text is not a URL
                        }
                    }
                }
            }
            case ByRequests requests -> requests(journey.id(), requests, at, seen);
        }
        steps(journey.steps(), at, seen);
    }

    // the requests of a journey: each as a request is checked, its login and its signer among them; the queries of its
    // values and of its wait; and the name of each value, which the steps of the journey see beside the parameters of
    // the specification: not key, and not a parameter's
    private void requests(String id, ByRequests walk, StepAddress at, Set<String> seen) {
        String of = " of the journey " + id;
        for (int i = 0; i < walk.requests().size(); i++) {
            JourneyRequest request = walk.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            String what = "the request " + (i + 1) + of;
            login(request.login(), requestAt, "request " + (i + 1) + of);
            url(request.url(), requestAt, URL);
            hosts.check(requestAt, URL, request.url(), request.login(), request.signer(), what);
            headers(request.headers(), requestAt, what);
            accepts(request.accept(), requestAt);
            for (int j = 0; j < request.next().size(); j++) {
                Next next = request.next().get(j);
                StepAddress field = requestAt.part("next").index(j);
                query(next.query(), false, field, "query");
                name(next.name(), "the value " + next.name() + of, seen, field, NAME);
            }
            AnswerWait wait = request.until();
            if (wait != null) {
                query(wait.left(), false, requestAt.part("until"), "left");
                query(wait.right(), false, requestAt.part("until"), "right");
            }
        }
        if (walk.restart() != null) {
            restart("The journey " + id + " starts over ", walk.restart(), at.part("restart"));
        }
    }

    // a crawl: its login, and its URL and prefixes, which start with / only with a source; its own checks are dc's
    private void crawl(Crawl crawl, StepAddress at) {
        login(crawl.login(), at, "crawl");
        url(crawl.url(), at, URL);
        hosts.check(at, URL, crawl.url(), crawl.login(), null, "the crawl " + crawl.id());
        for (int i = 0; i < crawl.within().size(); i++) {
            Within within = crawl.within().get(i);
            StepAddress withinAt = at.part("within").index(i);
            url(within.prefix(), withinAt, "prefix");
            for (int j = 0; j < within.except().size(); j++) {
                url(within.except().get(j), withinAt.part("except").index(j), null);
            }
        }
        for (int i = 0; i < crawl.sitemaps().size(); i++) {
            if (crawl.sitemaps().get(i) instanceof SitemapUrl(var url)) {
                url(url, at.part("sitemaps").index(i), null);
            }
        }
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            url(crawl.robotsAllow().get(i), at.part("robotsAllow").index(i), null);
        }
    }

    // a name a function adds to what it sees: not key, and not one it already sees
    private void name(String name, String what, Set<String> seen, StepAddress at, String field) {
        if (KEY.equals(name)) {
            findings.error(ModelCheckCodes.RESERVED_NAME, at, field, keyTaken(what));
        } else if (seen.contains(name)) {
            findings.error(ModelCheckCodes.NAME_TAKEN, at, field, "The name of " + what + " is " + name + ", and the"
                    + " function already sees a value of that name: one name is one value");
        }
    }

    // a URL whose text starts with '/' is relative to the source, which the specification must have
    private void url(io.descoped.dc.api.model.Value url, StepAddress at, String field) {
        if (!hasSource && url.text().startsWith("/")) {
            findings.error(ModelCheckCodes.NO_SOURCE, at, field, "The URL starts with /, which is relative to the"
                    + " source, and the specification has no source");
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
        name.chars().limit(MAX_SHOWN).forEach(c -> shown.append(c >= ' ' && c < 0x7f ? (char) c : '?'));
        return name.length() > MAX_SHOWN ? shown + "..." : shown.toString();
    }

    private void request(Request request, StepAddress at, Set<String> seen) {
        login(request.login(), at, "request");
        url(request.url(), at, URL);
        hosts.check(at, URL, request.url(), request.login(), request.signer(), "the request " + request.id());
        headers(request.headers(), at, "the request " + request.id());
        accepts(request.accept(), at);
        steps(request.steps(), at, seen);
    }

    // a feed: its login, its headers and accepts, the queries of its start, its next and its stop, the name of its next,
    // and its steps
    private void feed(Feed feed, StepAddress at, Set<String> seen) {
        login(feed.login(), at, "feed");
        url(feed.url(), at, URL);
        hosts.check(at, URL, feed.url(), feed.login(), feed.signer(), "the feed " + feed.id());
        headers(feed.headers(), at, "the feed " + feed.id());
        accepts(feed.accept(), at);
        if (feed.start().query() != null) {
            url(feed.start().url(), at.part("start"), URL);
            hosts.check(at.part("start"), URL, feed.start().url(), feed.login(), feed.signer(), "the start of the"
                    + " feed " + feed.id());
            query(feed.start().query(), false, at.part("start"), "query");
        }
        String paging = feed.start().name();
        name(paging, "the paging value " + paging + " of the feed " + feed.id(), seen, at.part("start"), NAME);
        Set<String> page = new LinkedHashSet<>(seen);
        page.add(paging);
        steps(feed.steps(), at, page);
        StepAddress next = at.part("next");
        if (!feed.next().name().equals(feed.start().name())) {
            findings.error(ModelCheckCodes.NEXT_NAME, next, NAME, "The next value of the feed " + feed.id()
                    + " is named " + feed.next().name() + ", and its paging value is " + feed.start().name()
                    + ": a feed has one paging value, which its start and its next name");
        }
        query(feed.next().query(), false, next, "query");
        if (feed.stop() != null) {
            query(feed.stop().left(), false, at.part("stop"), "left");
            query(feed.stop().right(), false, at.part("stop"), "right");
        }
        carry(feed, at);
        if (feed.restart() != null) {
            restart("The feed " + feed.id() + " starts a pass over ", feed.restart(), at.part("restart"));
        }
    }

    // the statuses of a feed's or a journey's restart: at least one, each once, each a refusal (a 4xx or a 5xx) that dc
    // does not answer itself: a 401 runs the login again, and a 429 or a 503 is the host limiter's to wait on
    private void restart(String of, Restart restart, StepAddress at) {
        if (restart.statuses().isEmpty()) {
            findings.error(ModelCheckCodes.RESTART_STATUS, at, "statuses", of + "on no status");
        }
        Set<Integer> seen = new HashSet<>();
        for (int status : restart.statuses()) {
            if (status < 400 || status > 599) {
                findings.error(ModelCheckCodes.RESTART_STATUS, at, "statuses", of + "when status " + status
                        + ", which is not a refusal: a source refuses with a 4xx or a 5xx");
            } else if (RESTART_RESERVED.contains(status)) {
                findings.error(ModelCheckCodes.RESTART_STATUS, at, "statuses", of + "when status " + status
                        + ", which dc answers itself: a 401 runs the login again, and a 429 or a 503 makes the host's"
                        + " limiter wait and ask again");
            }
            if (!seen.add(status)) {
                findings.error(ModelCheckCodes.RESTART_STATUS, at, "statuses", of + "when status " + status
                        + ", which it names twice");
            }
        }
    }

    // the carried values of a feed: each names its paging value or a parameter of the specification, once
    private void carry(Feed feed, StepAddress at) {
        Set<String> carried = new LinkedHashSet<>();
        for (int i = 0; i < feed.carry().size(); i++) {
            Carry carry = feed.carry().get(i);
            StepAddress line = at.part("carry").index(i);
            String name = carry.name();
            if (!name.equals(feed.start().name()) && !specificationParameters.contains(name)) {
                findings.error(ModelCheckCodes.CARRY_NAME, line, NAME, "The feed " + feed.id() + " carries " + name
                        + ", which is neither its paging value " + feed.start().name() + " nor a parameter of the"
                        + " specification: the next pass starts from its paging value or sees a parameter");
            } else if (!carried.add(name)) {
                findings.error(ModelCheckCodes.CARRY_NAME, line, NAME, "The feed " + feed.id() + " carries " + name
                        + " twice: a pass ends with one value of it");
            }
            switch (carry.value()) {
                case CarryQuery(var query) -> query(query, false, line, "query");
                case CarryStarted started -> started(feed, carry.name(), started, line);
            }
        }
    }

    // a carried time: a zone Java knows, and a pattern Java reads whose text has one width in that zone
    private void started(Feed feed, String name, CarryStarted started, StepAddress line) {
        ZoneId zone = null;
        try {
            zone = ZoneId.of(started.zoneOrDefault());
        } catch (DateTimeException _) {
            findings.error(ModelCheckCodes.CARRY_ZONE, line, "zone", "The feed " + feed.id() + " carries " + name
                    + " as a time in the zone '" + started.zoneOrDefault() + "', which Java does not know");
        }
        DateTimeFormatter formatter;
        try {
            formatter = DateTimeFormatter.ofPattern(started.patternOrDefault(), Locale.ROOT);
        } catch (IllegalArgumentException _) {
            findings.error(ModelCheckCodes.CARRY_PATTERN, line, "pattern", "The feed " + feed.id() + " carries "
                    + name + " as a time in the pattern '" + started.patternOrDefault() + "', which Java cannot"
                    + " read");
            return;
        }
        if (zone != null && !oneWidth(formatter.withZone(zone))) {
            findings.error(ModelCheckCodes.CARRY_PATTERN, line, "pattern", "The feed " + feed.id() + " carries "
                    + name + " as a time in the pattern '" + started.patternOrDefault() + "', whose text varies in"
                    + " width, so its values do not compare as text: write each field with a fixed width (uuuu,"
                    + " MM, dd, HH, mm, ss, xxx), never the name of a month or a day");
        }
    }

    // whether a formatter writes times of each month, early and late in the day, in two years, all of one width
    private static boolean oneWidth(DateTimeFormatter formatter) {
        Set<Integer> widths = new LinkedHashSet<>();
        for (int year : new int[]{2001, 2038}) {
            for (int month = 1; month <= 12; month++) {
                for (int day : new int[]{1, 28}) {
                    for (int hour : new int[]{0, 13}) {
                        Instant time = LocalDateTime.of(year, month, day, hour, 5, 7).toInstant(ZoneOffset.UTC);
                        try {
                            widths.add(formatter.format(time).length());
                        } catch (DateTimeException _) {
                            return false;
                        }
                    }
                }
            }
        }
        return widths.size() == 1;
    }

    private void login(String login, StepAddress at, String kind) {
        if (login != null && !loginIds.contains(login)) {
            findings.error(ModelCheckCodes.UNKNOWN_AUTH, at, "login", "The " + kind + " names the login " + login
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
    private void steps(List<Step> steps, StepAddress function, Set<String> seen) {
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
            step(placed, pending, seen);
        }
    }

    private void step(Placed placed, Deque<Placed> pending, Set<String> seen) {
        StepAddress at = placed.at();
        switch (placed.step()) {
            case Items(var split, var key, var variables, var steps) -> {
                if (placed.nested()) {
                    findings.error(ModelCheckCodes.NESTED_ITEMS, at, null,
                            "An items step is inside another items step or an each step");
                }
                query(split, !placed.nested(), at, "split");
                query(key, false, at, "key");
                Set<String> item = new LinkedHashSet<>(seen);
                variables.forEach((name, query) -> {
                    query(query, false, at, "variables");
                    name(name, "the variable " + name + " of the items", item, at.part("variables").key(name), null);
                    item.add(name);
                });
                pushAll(steps, at, true, pending);
            }
            case Each(var split, var steps) -> {
                query(split, false, at, "split");
                pushAll(steps, at, true, pending);
            }
            case Call call -> call(call, at);
            default -> {
                // a store or a process has no query and no call
            }
        }
    }

    private void call(Call call, StepAddress at) {
        List<String> taken = parameters.get(call.target());
        if (taken == null) {
            findings.error(ModelCheckCodes.UNKNOWN_FUNCTION, at, TARGET,
                    "The call names the function " + call.target() + ", which the specification does not have");
        } else {
            for (String parameter : taken) {
                if (!call.arguments().containsKey(parameter)) {
                    findings.error(ModelCheckCodes.MISSING_ARGUMENT, at, ARGUMENTS, "The call of " + call.target()
                            + " does not give its parameter " + parameter + ": a function sees only what its call"
                            + " gives it and the parameters of the specification");
                }
            }
            for (String argument : call.arguments().keySet()) {
                if (!taken.contains(argument)) {
                    findings.error(ModelCheckCodes.UNKNOWN_ARGUMENT, at, ARGUMENTS, "The call of " + call.target()
                            + " gives " + argument + ", which the function does not take: it takes "
                            + (taken.isEmpty() ? "no parameter" : String.join(", ", taken)));
                }
            }
        }
        call.arguments().values().forEach(query -> query(query, false, at, ARGUMENTS));
    }

    // json-items and xml-items end a chain of inputs; the first query of the chain is the one the field holds
    private void query(Query query, boolean streamAllowed, StepAddress at, String field) {
        Query current = query;
        boolean first = true;
        while (current != null) {
            Query input = switch (current) {
                case LanguageQuery language -> language.input();
                case StreamItems(var format) -> {
                    if (!(first && streamAllowed)) {
                        findings.error(ModelCheckCodes.MISPLACED_STREAM_ITEMS, at, field, word(format)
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
