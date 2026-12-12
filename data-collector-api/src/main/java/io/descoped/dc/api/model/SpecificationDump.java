package io.descoped.dc.api.model;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.CarryValue;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.api.model.crawl.RobotsSitemaps;
import io.descoped.dc.api.model.crawl.SitemapSource;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ObjIntConsumer;
import java.util.stream.Collectors;

/**
 * A model as canonical text: for golden files, and to show an author their own specification. It shows every text as
 * written, the texts of templates, calls and queries and the values of headers and variables among them, so it
 * is not for a log; the records' {@code toString} is.
 * <p>
 * The text has one line per record and per field, indented two spaces per level. A record's line is the simple name
 * of its type ({@code Request}, {@code Items}, {@code LanguageQuery}, ...), and its fields follow one level deeper, in
 * the order of the record's components. A field with a plain value is {@code name value}; a field that holds a record
 * is {@code name} with the record one level deeper; a list is {@code name} with its elements one level deeper, or
 * {@code name []} when it is empty; a map is {@code name} with one line per entry, in the map's order, the key quoted
 * and its value or record after it or one level deeper, or {@code name {}} when it is empty. A list of names is on one
 * line, {@code name ["a", "b"]}. A {@link Value} is one line, its kind and its text: {@code Template "..."},
 * {@code Literal 5}, {@code Setting "name"}, {@code Secret "name"} or {@code FunctionCall "sign.hmac(body)"}, and so is a {@link Reference},
 * {@code Reference "name"}, and a {@link Literal} as a query. Text is quoted with
 * {@code "}, with a backslash, a {@code "}, line breaks, tabs and other control characters escaped; numbers and
 * booleans are bare, as are the names of constants ({@code GET}) and durations ({@code PT15S}); a missing part is
 * {@code null}. Every field is printed, also when it is empty or
 * missing, so that a field added later shows in a diff. The functions of a specification are printed in their order,
 * each as its record, since the key of each is its id.
 */
public final class SpecificationDump {

    private static final String INDENT = "  ";
    private static final String EMPTY_MAP = " {}";
    // field names that several records have
    private static final String ID = "id";
    private static final String NAME = "name";
    private static final String VALUE = "value";
    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String QUERY = "query";
    private static final String INPUT = "input";
    private static final String HEADERS = "headers";
    private static final String REQUESTS = "requests";
    private static final String VARIABLES = "variables";
    private static final String PARAMETERS = "parameters";
    private static final String SIGNER = "signer";
    private static final String FETCH = "fetch";
    private static final String METHOD = "method";
    private static final String UNITS = "units";
    private static final String URL = "url";
    private static final String BODY = "body";
    private static final String RETRY = "retry";
    private static final String ACCEPT = "accept";
    private static final String ORIGINS = "origins";
    private static final String LOGIN = "login";
    private static final String TARGET = "target";

    private final StringBuilder text = new StringBuilder();

    private SpecificationDump() {
    }

    /**
     * The canonical text of a specification.
     *
     * @param specification the specification
     * @return the text, each line ended by a line feed
     * @throws NullPointerException if the specification is {@code null}
     */
    public static String dump(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        SpecificationDump dump = new SpecificationDump();
        dump.specification(specification);
        return dump.text.toString();
    }

    private void specification(Specification specification) {
        line(0, "Specification");
        property(1, ID, specification.id());
        property(1, NAME, specification.name());
        map(1, "uses", specification.uses(), this::version);
        node(1, "topic", specification.topic(), this::value);
        map(1, PARAMETERS, specification.parameters(), this::value);
        node(1, "source", specification.source(), this::source);
        list(1, "logins", specification.logins(), this::login);
        list(1, "functions", specification.functions().values(), this::function);
        property(1, "start", specification.start());
    }

    private void version(FeatureVersion version, int depth) {
        line(depth, "FeatureVersion " + version.major() + "." + version.minor());
    }

    private void source(Source source, int depth) {
        line(depth, "Source");
        int field = depth + 1;
        node(field, URL, source.url(), this::value);
        valueLists(field, HEADERS, source.headers());
        property(field, "certificate", source.certificate());
        node(field, "limits", source.limits(), this::limits);
        list(field, "limitsFor", source.limitsFor(), this::limitsFor);
        node(field, SIGNER, source.signer(), this::signer);
    }

    private void limits(Limits limits, int depth) {
        line(depth, "Limits");
        int field = depth + 1;
        property(field, "atOnce", limits.atOnce());
        node(field, "rate", limits.rate(), this::rate);
        property(field, "startWith", limits.startWith());
        property(field, "busyWhen", limits.busyWhen());
        property(field, "blockedWhen", limits.blockedWhen());
        property(field, "blockedUnder", limits.blockedUnder());
        list(field, "budgets", limits.budgets(), this::budget);
        list(field, "costs", limits.costs(), this::cost);
    }

    private void budget(UnitBudget budget, int depth) {
        line(depth, "UnitBudget");
        int field = depth + 1;
        property(field, UNITS, budget.units());
        property(field, "window", budget.window());
        property(field, "fixed", budget.fixed());
        node(field, "left", budget.left(), this::headerRead);
        node(field, "renews", budget.renews(), this::renews);
    }

    private void renews(UnitBudget.Renews renews, int depth) {
        line(depth, "Renews");
        node(depth + 1, "from", renews.from(), this::headerRead);
        property(depth + 1, "form", renews.form());
    }

    private void headerRead(HeaderRead read, int depth) {
        line(depth, "HeaderRead");
        property(depth + 1, "header", read.header());
        property(depth + 1, "item", read.item());
        property(depth + 1, "key", read.key());
    }

    private void cost(Cost cost, int depth) {
        line(depth, "Cost");
        int field = depth + 1;
        property(field, UNITS, cost.units());
        node(field, "reading", cost.reading(), this::costReading);
        property(field, METHOD, cost.method());
        property(field, "path", cost.path());
    }

    private void costReading(Cost.CostReading reading, int depth) {
        switch (reading) {
            case Cost.PerItem(int units, Query query) -> {
                line(depth, "PerItem");
                property(depth + 1, UNITS, units);
                node(depth + 1, QUERY, query, this::query);
            }
            case Cost.Told(Cost.NumberRead read) -> {
                line(depth, "Told");
                switch (read) {
                    case Cost.HeaderNumber(String header) -> {
                        line(depth + 1, "read");
                        line(depth + 2, "HeaderNumber");
                        property(depth + 3, "header", header);
                    }
                    case Cost.BodyNumber(Query query) -> {
                        line(depth + 1, "read");
                        line(depth + 2, "BodyNumber");
                        node(depth + 3, QUERY, query, this::query);
                    }
                }
            }
        }
    }

    private void limitsFor(LimitsFor limits, int depth) {
        line(depth, "LimitsFor");
        int field = depth + 1;
        node(field, "origin", limits.origin(), this::value);
        node(field, "limits", limits.limits(), this::limits);
    }

    private void signer(Signer signer, int depth) {
        line(depth, "Signer");
        int field = depth + 1;
        property(field, "provider", signer.provider());
        property(field, NAME, signer.name());
        map(field, "arguments", signer.arguments(), this::argument);
    }

    private void fetch(Fetch fetch, int depth) {
        line(depth, "Fetch");
        int field = depth + 1;
        property(field, "fetcher", fetch.fetcher());
        map(field, "options", fetch.options(), this::argument);
    }

    // an argument of a signer or an option of a fetcher is one line: its kind and its text
    private void argument(FunctionArgument argument, int depth) {
        switch (argument) {
            case Reference(String name) -> line(depth, "Reference " + quote(name));
            case Value value -> value(value, depth);
        }
    }

    private void rate(Rate rate, int depth) {
        line(depth, "Rate");
        property(depth + 1, REQUESTS, rate.requests());
        property(depth + 1, "per", rate.per());
    }

    private void login(Login login, int depth) {
        switch (login) {
            case RequestLogin requests -> requestLogin(requests, depth);
            case OAuthLogin oauth -> oauthLogin(oauth, depth);
            case JourneyLogin(var id, var journey, var origins) -> {
                line(depth, "JourneyLogin");
                property(depth + 1, ID, id);
                property(depth + 1, "journey", journey);
                list(depth + 1, ORIGINS, origins, this::value);
            }
        }
    }

    private void requestLogin(RequestLogin login, int depth) {
        line(depth, "RequestLogin");
        int field = depth + 1;
        property(field, ID, login.id());
        list(field, REQUESTS, login.requests(), this::loginRequest);
        valueLists(field, HEADERS, login.headers());
        list(field, ORIGINS, login.origins(), this::value);
    }

    private void oauthLogin(OAuthLogin login, int depth) {
        line(depth, "OAuthLogin");
        int field = depth + 1;
        property(field, ID, login.id());
        node(field, "issuer", login.issuer(), this::value);
        node(field, "clientId", login.clientId(), this::value);
        node(field, "client", login.client(), this::client);
        property(field, "grant", login.grant());
        property(field, "refreshToken", login.refreshToken());
        property(field, "journey", login.journey());
        node(field, "redirect", login.redirect(), this::value);
        node(field, "scope", login.scope(), this::value);
        node(field, "level", login.level(), this::value);
        list(field, "resources", login.resources(), this::value);
        map(field, "claims", login.claims(), this::value);
        property(field, "audience", login.audience());
        property(field, "binding", login.binding());
        property(field, "profile", login.profile());
        list(field, ORIGINS, login.origins(), this::value);
    }

    private void loginRequest(LoginRequest request, int depth) {
        line(depth, "LoginRequest");
        int field = depth + 1;
        property(field, METHOD, request.method());
        node(field, URL, request.url(), this::value);
        property(field, LOGIN, request.login());
        valueLists(field, HEADERS, request.headers());
        node(field, SIGNER, request.signer(), this::signer);
        node(field, BODY, request.body(), this::body);
        node(field, RETRY, request.retry(), this::retry);
        list(field, ACCEPT, request.accept(), this::accept);
        list(field, "next", request.next(), this::next);
        node(field, "expires", request.expires(), this::query);
    }

    private void function(Function function, int depth) {
        switch (function) {
            case Request request -> request(request, depth);
            case Feed feed -> feed(feed, depth);
            case Crawl crawl -> crawl(crawl, depth);
            case Journey journey -> journey(journey, depth);
            case Connector connector -> connector(connector, depth);
        }
    }

    private void connector(Connector connector, int depth) {
        line(depth, "Connector");
        int field = depth + 1;
        property(field, ID, connector.id());
        property(field, "feature", connector.feature());
        property(field, LOGIN, connector.login());
        list(field, "lines", connector.lines(), this::connectorLine);
    }

    private void connectorLine(Line line, int depth) {
        line(depth, "Line " + line.word());
        int field = depth + 1;
        line.fields().forEach((slot, fields) -> list(field, slot, fields, this::field));
        if (!line.marks().isEmpty()) {
            property(field, "marks", List.copyOf(line.marks()));
        }
        list(field, "lines", line.lines(), this::connectorLine);
    }

    private void field(Field written, int depth) {
        switch (written) {
            case Field.Name(var name) -> line(depth, "Name " + name);
            case Field.Text(var value) -> value(value, depth);
            case Field.Number(var number) -> line(depth, "Number " + number);
            case Field.Time(var duration) -> line(depth, "Time " + duration);
            case Field.Login(var login) -> line(depth, "Login " + login);
        }
    }

    private void journey(Journey journey, int depth) {
        line(depth, "Journey");
        int field = depth + 1;
        property(field, ID, journey.id());
        node(field, "walk", journey.walk(), this::walk);
        list(field, STEPS, journey.steps(), this::step);
    }

    private void walk(Journey.Walk walk, int depth) {
        line(depth, walk.kind());
        int field = depth + 1;
        switch (walk) {
            case InBrowser(var url, var fetch, var steps) -> {
                node(field, URL, url, this::value);
                node(field, FETCH, fetch, this::fetch);
                list(field, STEPS, steps, this::browserStep);
            }
            case ByRequests(var requests, var restart) -> {
                list(field, REQUESTS, requests, this::journeyRequest);
                node(field, "restart", restart, this::restart);
            }
        }
    }

    private void journeyRequest(JourneyRequest request, int depth) {
        line(depth, "JourneyRequest");
        int field = depth + 1;
        property(field, METHOD, request.method());
        node(field, URL, request.url(), this::value);
        property(field, LOGIN, request.login());
        valueLists(field, HEADERS, request.headers());
        node(field, SIGNER, request.signer(), this::signer);
        node(field, BODY, request.body(), this::body);
        node(field, RETRY, request.retry(), this::retry);
        list(field, ACCEPT, request.accept(), this::accept);
        list(field, "next", request.next(), this::next);
        node(field, "until", request.until(), this::answerWait);
    }

    private void answerWait(AnswerWait wait, int depth) {
        line(depth, "AnswerWait");
        node(depth + 1, "left", wait.left(), this::query);
        property(depth + 1, "comparison", wait.comparison());
        node(depth + 1, "right", wait.right(), this::query);
        property(depth + 1, "every", wait.every());
        property(depth + 1, "upTo", wait.upTo());
    }

    private void browserStep(BrowserStep step, int depth) {
        line(depth, step.kind());
        int field = depth + 1;
        switch (step) {
            case GoTo(var url) -> node(field, URL, url, this::value);
            case TypeSecret(var target, var secret) -> {
                node(field, TARGET, target, this::query);
                node(field, "secret", secret, this::value);
            }
            case Click(var target) -> node(field, TARGET, target, this::query);
            case SelectOption(var target, var option) -> {
                node(field, TARGET, target, this::query);
                node(field, "option", option, this::value);
            }
            case WaitFor(var until, var upTo) -> {
                switch (until) {
                    case WaitFor.Url(var url) -> node(field, URL, url, this::value);
                    case WaitFor.Text(var words) -> node(field, "text", words, this::value);
                    case WaitFor.Element(var selector) -> node(field, "selector", selector, this::query);
                    case WaitFor.Redirect _ -> property(field, "redirect", true);
                }
                property(field, "upTo", upTo);
            }
        }
    }

    private void crawl(Crawl crawl, int depth) {
        line(depth, "Crawl");
        int field = depth + 1;
        property(field, ID, crawl.id());
        node(field, URL, crawl.url(), this::value);
        property(field, LOGIN, crawl.login());
        node(field, FETCH, crawl.fetch(), this::fetch);
        list(field, "within", crawl.within(), this::within);
        list(field, "sitemaps", crawl.sitemaps(), this::sitemap);
        node(field, "follow", crawl.follow(), this::follow);
        property(field, "keep", crawl.keep());
        property(field, "pages", crawl.pages());
        property(field, "revisit", crawl.revisit());
        list(field, "robotsAllow", crawl.robotsAllow(), this::value);
    }

    private void within(Within within, int depth) {
        line(depth, "Within");
        node(depth + 1, "prefix", within.prefix(), this::value);
        list(depth + 1, "except", within.except(), this::value);
    }

    private void follow(FollowLinks follow, int depth) {
        line(depth, "FollowLinks");
        property(depth + 1, "depth", follow.depth());
        node(depth + 1, "region", follow.region(), this::query);
    }

    private void sitemap(SitemapSource source, int depth) {
        switch (source) {
            case RobotsSitemaps _ -> line(depth, "RobotsSitemaps");
            case SitemapUrl(var url) -> {
                line(depth, "SitemapUrl");
                node(depth + 1, URL, url, this::value);
            }
        }
    }

    private void request(Request request, int depth) {
        line(depth, "Request");
        int field = depth + 1;
        property(field, ID, request.id());
        property(field, PARAMETERS, request.parameters());
        property(field, METHOD, request.method());
        node(field, URL, request.url(), this::value);
        property(field, LOGIN, request.login());
        node(field, SIGNER, request.signer(), this::signer);
        node(field, FETCH, request.fetch(), this::fetch);
        valueLists(field, HEADERS, request.headers());
        node(field, BODY, request.body(), this::body);
        node(field, RETRY, request.retry(), this::retry);
        list(field, ACCEPT, request.accept(), this::accept);
        list(field, STEPS, request.steps(), this::step);
    }

    private void feed(Feed feed, int depth) {
        line(depth, "Feed");
        int field = depth + 1;
        property(field, ID, feed.id());
        property(field, PARAMETERS, feed.parameters());
        node(field, URL, feed.url(), this::value);
        property(field, LOGIN, feed.login());
        node(field, SIGNER, feed.signer(), this::signer);
        node(field, FETCH, feed.fetch(), this::fetch);
        valueLists(field, HEADERS, feed.headers());
        node(field, RETRY, feed.retry(), this::retry);
        list(field, ACCEPT, feed.accept(), this::accept);
        node(field, "start", feed.start(), this::start);
        list(field, STEPS, feed.steps(), this::step);
        node(field, "next", feed.next(), this::next);
        node(field, "stop", feed.stop(), this::stop);
        list(field, "carry", feed.carry(), this::carry);
        node(field, "restart", feed.restart(), this::restart);
    }

    private void restart(Restart restart, int depth) {
        line(depth, "Restart");
        property(depth + 1, "statuses", restart.statuses());
    }

    private void carry(Carry carry, int depth) {
        line(depth, "Carry");
        property(depth + 1, NAME, carry.name());
        node(depth + 1, VALUE, carry.value(), this::carryValue);
    }

    private void carryValue(CarryValue value, int depth) {
        switch (value) {
            case CarryQuery(var query) -> {
                line(depth, "CarryQuery");
                node(depth + 1, QUERY, query, this::query);
            }
            case CarryStarted(var minus, var pattern, var zone) -> {
                line(depth, "CarryStarted");
                property(depth + 1, "minus", minus);
                property(depth + 1, "pattern", pattern);
                property(depth + 1, "zone", zone);
            }
        }
    }

    private void start(Start start, int depth) {
        line(depth, "Start");
        int field = depth + 1;
        property(field, NAME, start.name());
        node(field, VALUE, start.value(), this::value);
        node(field, URL, start.url(), this::value);
        node(field, QUERY, start.query(), this::query);
    }

    private void next(Next next, int depth) {
        line(depth, "Next");
        property(depth + 1, NAME, next.name());
        node(depth + 1, QUERY, next.query(), this::query);
        property(depth + 1, "add", next.add());
    }

    private void stop(Stop stop, int depth) {
        line(depth, "Stop");
        node(depth + 1, "left", stop.left(), this::query);
        property(depth + 1, "comparison", stop.comparison());
        node(depth + 1, "right", stop.right(), this::query);
    }

    private void client(ClientProof client, int depth) {
        line(depth, "ClientProof");
        property(depth + 1, "kind", client.kind());
        property(depth + 1, "name", client.name());
    }

    private void retry(Retry retry, int depth) {
        line(depth, "Retry");
        property(depth + 1, "status", retry.status());
        property(depth + 1, "every", retry.every());
    }

    private void accept(Accept accept, int depth) {
        line(depth, "Accept");
        list(depth + 1, "codes", accept.codes(), this::statusRange);
        node(depth + 1, "when", accept.when(), this::acceptWhen);
    }

    private void statusRange(StatusRange range, int depth) {
        line(depth, "StatusRange");
        property(depth + 1, "from", range.from());
        property(depth + 1, "to", range.to());
    }

    private void acceptWhen(AcceptWhen when, int depth) {
        line(depth, "AcceptWhen");
        node(depth + 1, QUERY, when.query(), this::query);
        property(depth + 1, "values", when.values());
    }

    private void body(RequestBody body, int depth) {
        switch (body) {
            case Text(Value value) -> {
                line(depth, "Text");
                node(depth + 1, VALUE, value, this::value);
            }
            case Form(Value value) -> {
                line(depth, "Form");
                node(depth + 1, VALUE, value, this::value);
            }
            case Multipart(List<Part> parts) -> {
                line(depth, "Multipart");
                list(depth + 1, "parts", parts, this::part);
            }
        }
    }

    private void part(Part part, int depth) {
        line(depth, "Part");
        int field = depth + 1;
        property(field, NAME, part.name());
        node(field, "file", part.file(), this::value);
        node(field, VALUE, part.value(), this::value);
        property(field, "charset", part.charset());
    }

    private void step(Step step, int depth) {
        int field = depth + 1;
        switch (step) {
            case Call(String target, Map<String, Query> arguments) -> {
                line(depth, "Call");
                property(field, TARGET, target);
                map(field, "arguments", arguments, this::query);
            }
            case Items(Query split, Query key, Map<String, Query> variables, List<Step> steps) -> {
                line(depth, "Items");
                node(field, SPLIT, split, this::query);
                node(field, "key", key, this::query);
                map(field, VARIABLES, variables, this::query);
                list(field, STEPS, steps, this::step);
            }
            case StoreStep(Value key, Map<String, Value> state) -> {
                line(depth, "StoreStep");
                node(field, "key", key, this::value);
                map(field, "state", state, this::value);
            }
            case Each(Query split, List<Step> steps) -> {
                line(depth, "Each");
                node(field, SPLIT, split, this::query);
                list(field, STEPS, steps, this::step);
            }
            case ProcessStep(String processor, List<String> yields) -> {
                line(depth, "ProcessStep");
                property(field, "processor", processor);
                property(field, "yields", yields);
            }
        }
    }

    private void query(Query query, int depth) {
        int field = depth + 1;
        switch (query) {
            case LanguageQuery(String language, String queryText, Query input, Map<String, String> bindings) -> {
                line(depth, "LanguageQuery");
                property(field, "language", language);
                property(field, "text", queryText);
                node(field, INPUT, input, this::query);
                names(field, "bindings", bindings);
            }
            case ResponseBody() -> line(depth, "ResponseBody");
            case StreamItems(StreamFormat format) -> {
                line(depth, "StreamItems");
                property(field, "format", format);
            }
            case Reference(String name) -> line(depth, "Reference " + quote(name));
            case Literal literal -> line(depth, "Literal " + literal.text());
        }
    }

    // a value is one line: its kind and its text
    private void value(Value value, int depth) {
        switch (value) {
            case Template(String template) -> line(depth, "Template " + quote(template));
            case Literal literal -> line(depth, "Literal " + literal.text());
            case Setting(String name) -> line(depth, "Setting " + quote(name));
            case Secret(String name) -> line(depth, "Secret " + quote(name));
            case FunctionCall call -> line(depth, "FunctionCall " + quote(call.text()));
        }
    }

    // a field that holds one record, or null
    private <T> void node(int depth, String name, T node, ObjIntConsumer<T> printer) {
        if (node == null) {
            property(depth, name, null);
        } else {
            line(depth, name);
            printer.accept(node, depth + 1);
        }
    }

    // a field that holds a list of records
    private <T> void list(int depth, String name, Collection<T> nodes, ObjIntConsumer<T> printer) {
        if (nodes.isEmpty()) {
            line(depth, name + " []");
            return;
        }
        line(depth, name);
        for (T node : nodes) {
            printer.accept(node, depth + 1);
        }
    }

    // a field that maps names to records; a null value is printed after its key
    private <T> void map(int depth, String name, Map<String, T> nodeByName, ObjIntConsumer<T> printer) {
        if (nodeByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        nodeByName.forEach((key, node) -> {
            if (node == null) {
                line(depth + 1, quote(key) + " null");
            } else {
                line(depth + 1, quote(key));
                printer.accept(node, depth + 2);
            }
        });
    }

    // a field that maps names to lists of values, the headers: each list after its key, as a list field is
    private void valueLists(int depth, String name, Map<String, List<Value>> valuesByName) {
        if (valuesByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        valuesByName.forEach((key, values) -> list(depth + 1, quote(key), values, this::value));
    }

    // a field that maps names to names, the bindings of a query: one line per entry
    private void names(int depth, String name, Map<String, String> nameByName) {
        if (nameByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        nameByName.forEach((key, value) -> line(depth + 1, quote(key) + " " + quote(value)));
    }

    private void property(int depth, String name, Object value) {
        line(depth, name + " " + value(value));
    }

    private void line(int depth, String content) {
        text.append(INDENT.repeat(depth)).append(content).append('\n');
    }

    private static String value(Object value) {
        return switch (value) {
            case null -> "null";
            case String string -> quote(string);
            case Collection<?> values -> values.stream().map(SpecificationDump::value)
                    .collect(Collectors.joining(", ", "[", "]"));
            case Enum<?> constant -> constant.name();
            // numbers, booleans and durations
            default -> value.toString();
        };
    }

    private static String quote(String text) {
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == 0x85 || c == 0x2028 || c == 0x2029) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
