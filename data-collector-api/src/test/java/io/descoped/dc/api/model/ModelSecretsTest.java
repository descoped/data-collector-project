package io.descoped.dc.api.model;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Comparison;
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
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.api.model.crawl.RobotsSitemaps;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static io.descoped.dc.api.model.Models.ordered;
import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// the toString of a record never shows what may be a secret: every record is built with a marker in each such field,
// and no record's text holds the marker; the dump, which is not for a log, shows it
class ModelSecretsTest {

    private static final String MARKER = "s3cr3t-marker";
    private static final long MARKER_NUMBER = 5_318_008_271L;
    private static final Template TEMPLATE = new Template(MARKER);
    // a setting's name is not a secret, its value is; a call's arguments may be
    private static final Setting SETTING = new Setting("token");
    private static final FunctionCall CALL = new FunctionCall("sign", "hmac", List.of(TEMPLATE, SETTING));
    private static final LanguageQuery QUERY = new LanguageQuery(Models.JQ, MARKER, null, Map.of());
    private static final String REQUEST = "request";
    private static final String FEED = "feed";
    private static final String BOUND = "bound";
    // a signer's arguments may each be a secret
    private static final Signer SIGNER = new Signer("hmac", "sha256", ordered(entry("secret", TEMPLATE),
            entry("key", SETTING)));
    // a fetcher's options may each be a secret
    private static final Fetch FETCH = new Fetch("files", ordered(entry("root", TEMPLATE), entry("key", SETTING)));

    @Test
    void noRecordShowsASecretInItsText() {
        List<Object> records = records();
        for (Object model : records) {
            assertFalse(model.toString().contains(MARKER), () -> model.getClass().getSimpleName() + ": " + model);
        }
        Literal literal = new Literal(MARKER_NUMBER);
        assertFalse(literal.toString().contains(Long.toString(MARKER_NUMBER)), literal::toString);
        Set<Class<?>> built = records.stream().map(Object::getClass).collect(Collectors.toCollection(HashSet::new));
        built.add(Literal.class);
        Set<Class<?>> all = Models.types().stream().filter(Class::isRecord).collect(Collectors.toSet());
        assertEquals(all, built, "every record of the package is built here");
    }

    @Test
    void theDumpShowsTheSecretsAsWritten() {
        assertTrue(SpecificationDump.dump(specification()).contains(MARKER));
    }

    // one of each record, each field that may be a secret holding the marker
    private static List<Object> records() {
        Specification specification = specification();
        Request request = (Request) specification.functions().get(REQUEST);
        Feed feed = (Feed) specification.functions().get(FEED);
        Accept accept = request.accept().getFirst();
        Multipart multipart = new Multipart(List.of(new Part("part", TEMPLATE, TEMPLATE, "UTF-8")));
        RequestLogin login = (RequestLogin) specification.logins().getFirst();
        List<Object> records = new ArrayList<>(List.of(specification, specification.logins().getLast(), login,
                login.requests().getFirst(),
                request, feed, feed.start(), Start.of("from", TEMPLATE), feed.next(), feed.stop(), feed.carry().getFirst(),
                feed.carry().getFirst().value(), feed.restart(),
                new CarryStarted(Duration.ofMinutes(10), null, null), accept, accept.when(),
                accept.codes().getFirst(), request.retry(), request.body(), new Form(TEMPLATE), multipart,
                multipart.parts().getFirst(), TEMPLATE, SETTING, CALL, QUERY,
                new ResponseBody(), new StreamItems(StreamFormat.XML), specification.source(),
                specification.source().limits(), specification.source().limits().rate(),
                specification.source().limitsFor().getFirst(), new Reference("argument"),
                specification.uses().get("api"), SIGNER, FETCH,
                // the name of a secret or of a credential is not the secret: the provider holds what it names
                new Secret("password"), new ClientProof(ClientProof.Kind.KEY, "client-key")));
        records.addAll(List.of(new UnitBudget(10, Duration.ofMinutes(1), false, HeaderRead.of("left"), null),
                new HeaderRead("h", "item", "key"), new Cost(1, new Cost.PerItem(1, QUERY), "get", "/a")));
        records.addAll(request.steps());
        Within within = new Within(TEMPLATE, List.of(TEMPLATE));
        SitemapUrl sitemap = new SitemapUrl(TEMPLATE);
        FollowLinks follow = new FollowLinks(2, new LanguageQuery("css", "main", null, Map.of()));
        records.addAll(List.of(new Crawl("site", TEMPLATE, "login", FETCH, List.of(within),
                List.of(new RobotsSitemaps(), sitemap), follow, List.of("html"), 10L, 7L, List.of(TEMPLATE)), within,
                sitemap, new RobotsSitemaps(), follow));
        // a selector, a URL and a value of a journey may each read a parameter; the name of the secret it types is
        // not the secret
        GoTo go = new GoTo(TEMPLATE);
        TypeSecret type = new TypeSecret(QUERY, new Secret("bank.ssn"));
        Click click = new Click(QUERY);
        SelectOption select = new SelectOption(QUERY, TEMPLATE);
        List<WaitFor> waits = List.of(new WaitFor(new WaitFor.Url(TEMPLATE), Duration.ofSeconds(1)),
                new WaitFor(new WaitFor.Text(TEMPLATE), Duration.ofSeconds(1)),
                new WaitFor(new WaitFor.Element(QUERY), Duration.ofSeconds(1)));
        InBrowser browser = new InBrowser(TEMPLATE, FETCH, List.of(go, type, click, select, waits.getFirst()));
        records.addAll(List.of(new Journey("walk", browser, List.of(new Items(QUERY, QUERY, Map.of(), List.of()))),
                browser, go, type, click, select, new JourneyLogin("bank", "walk", List.of(TEMPLATE))));
        // a journey by requests: a request's URL, headers, signer and body may each hold a secret, and what it reads
        // and waits for is a query of the answer
        AnswerWait until = new AnswerWait(QUERY, Comparison.EQUAL, QUERY, Duration.ofSeconds(1),
                Duration.ofMinutes(1));
        JourneyRequest step = new JourneyRequest(Method.POST, TEMPLATE, "signer", Map.of("x-key", List.of(TEMPLATE)),
                SIGNER, new Text(TEMPLATE), null, List.of(), List.of(new Next("job", QUERY)), until);
        ByRequests requests = new ByRequests(List.of(step), null);
        records.addAll(List.of(new Journey("job", requests, List.of()), requests, step, until));
        // a wait shows what it waits for, whose text holds no secret either
        records.addAll(waits);
        // a connector's line shows the names of its slots, never what they hold
        records.add(new Connector("books", "catalog", "login", List.of(new Line("shelves",
                Map.of("shelf", List.of(new Field.Text(TEMPLATE), new Field.Text(SETTING))), Set.of("all"),
                List.of()))));
        return records;
    }

    private static Specification specification() {
        Map<String, Value> parameters = new LinkedHashMap<>();
        parameters.put("password", TEMPLATE);
        parameters.put("token", SETTING);
        parameters.put("signed", CALL);
        OAuthLogin identity = new OAuthLogin("signer", TEMPLATE, TEMPLATE, new ClientProof(ClientProof.Kind.CERTIFICATE, MARKER), OAuthGrant.JWT_BEARER, null, null, null, TEMPLATE, null,
                List.of(TEMPLATE), ordered(entry("claim", TEMPLATE)), Audience.ISSUER, null, null, List.of(TEMPLATE));
        RequestLogin login = new RequestLogin("login", List.of(new LoginRequest(Method.POST, TEMPLATE, "signer",
                ordered(entry("Authorization", List.of(TEMPLATE))), null, new Text(TEMPLATE), null, List.of(),
                List.of(new Next("token", QUERY)), QUERY)), ordered(entry("Authorization", List.of(CALL))), List.of());
        Request request = new Request(REQUEST, List.of(), Method.POST, TEMPLATE, "login",
                null, null, ordered(entry("Authorization", List.of(TEMPLATE, CALL))), new Text(TEMPLATE),
                new Retry(503, Duration.ofSeconds(1)),
                List.of(new Accept(List.of(new StatusRange(200, 206)), new AcceptWhen(QUERY, List.of("accepted")))),
                List.of(
                        new Call(FEED, ordered(entry("argument", QUERY))),
                        new Items(QUERY, QUERY, ordered(entry("variable", QUERY)), List.of(
                                new StoreStep(TEMPLATE, ordered(entry("state", TEMPLATE), entry("other", CALL))))),
                        new Each(QUERY, List.of()),
                        new ProcessStep("processor", List.of("yielded")),
                        new StoreStep(CALL, Map.of())));
        Feed feed = new Feed(FEED, List.of(), TEMPLATE, "login", null, FETCH, ordered(entry("Authorization", List.of(TEMPLATE,
                CALL))),
                new Retry(503, Duration.ofSeconds(1)), List.of(), Start.get("from", TEMPLATE, QUERY),
                List.of(new Call(REQUEST, ordered(entry("argument", QUERY)))),
                new Next("from", new LanguageQuery("regex", MARKER, QUERY, ordered(entry(BOUND, "token")))),
                new Stop(QUERY, Comparison.LESS, new Literal(MARKER_NUMBER)),
                List.of(new Carry("from", new CarryQuery(QUERY))), new Restart(List.of(410)));
        return new Specification("secrets", "Secrets", Map.of("api", FeatureVersion.of(1)), new Template("secrets"),
                parameters,
                new Source(TEMPLATE, ordered(entry("Authorization", List.of(TEMPLATE))), "certificates",
                        new Limits(2, new Rate(1, ChronoUnit.MINUTES), 1, List.of(420), List.of(451), 2, List.of(), List.of()),
                        List.of(new LimitsFor(TEMPLATE, new Limits(1, null, null, List.of(), List.of(), null, List.of(), List.of()))),
                        SIGNER),
                List.of(login, identity),
                Models.functions(request, feed), REQUEST);
    }
}
