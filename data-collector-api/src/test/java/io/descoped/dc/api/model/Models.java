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
import io.descoped.dc.api.model.api.Step;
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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static java.util.Map.entry;

// models built by hand: two follow texts of data-collector-dsl-model's tests line by line, a feed paged by its page
// number (page-model/paged-feed-spec.dc) and a token exchange (page-model/token-exchange-spec.dc), the third has every
// kind and every optional part
final class Models {

    static final String JQ = "jq";
    static final String XPATH = "xpath";
    private static final String AUTHORIZATION = "Authorization";
    private static final String PLATFORM = "platform";
    private static final String TOKEN = "token";
    private static final String ENTRY = "entry";

    private Models() {
    }

    // paged-feed-spec.dc of data-collector-dsl-model's tests
    static Specification pagedFeed() {
        Feed companies = new Feed("companies", List.of(), new Template("/companies/?page=${page}&size=20"), null,
                null, null, Map.of(), null, List.of(), Start.of("page", new Literal(0L)),
                List.of(new Items(jq("._embedded.companies[]"), jq(".number"), Map.of(),
                        List.of(store("company")))),
                new Next("page", jq(".page.number"), 1L), null, List.of(), null);

        return new Specification("Companies", "Collect the companies of a register", new java.util.TreeMap<>(Map.of("api", FeatureVersion.of(1), "jq", FeatureVersion.of(1))), new Template("companies"),
                Map.of(), Source.unlimited(new Template("https://register.example.test/api"),
                ordered(entry("accept", List.of(new Template("application/json")))), null), List.of(),
                functions(companies), "companies");
    }

    // token-exchange-spec.dc of data-collector-dsl-model's tests
    static Specification tokenExchange() {
        Map<String, Value> parameters = new LinkedHashMap<>();
        parameters.put("appId", new Setting("acme.appId"));

        OAuthLogin idp = new OAuthLogin("idp", new Template("https://login.acme.example.com/"),
                new Setting("acme.clientId"), new ClientProof(ClientProof.Kind.CERTIFICATE, "acme-certs"), OAuthGrant.JWT_BEARER, null, null, null,
                new Template("instances.read instances.write"), null,
                List.of(new Template("https://platform.acme.example.com/api/")), Map.of(), Audience.ISSUER, null, null, List.of());

        RequestLogin platform = new RequestLogin(PLATFORM, List.of(
                new LoginRequest(Method.GET,
                        new Template("/authentication/api/v1/exchange"), "idp",
                        ordered(entry("Content-Type", List.of(new Template("text/plain")))),
                        null, null, null, List.of(), List.of(new Next("platformToken", new ResponseBody())), null)),
                ordered(entry(AUTHORIZATION, List.of(new Template("Bearer ${platformToken}")))), List.of());

        Request page = new Request("page", List.of(), Method.GET,
                new Template("/storage/api/v1/instances?org=acme&appId=${appId}"),
                PLATFORM, null, null, Map.of(), null, null, List.of(),
                List.of(new Items(jq(".instances[]"),
                        new LanguageQuery("regex", "([^\\/]+$)", jq(".id"), Map.of()),
                        ordered(entry("ownerPartyId", jq(".instanceOwner.partyId"))),
                        List.of(
                                new StoreStep(new Template(ENTRY), ordered(
                                        entry("ownerPartyId", new Template("${ownerPartyId}")),
                                        entry("instanceGuid", new Template("${key}")),
                                        entry("ackURL", new Template("https://platform.acme.example.com/storage/api/v1/sbl/"
                                                + "instances/${ownerPartyId}/${key}")))),
                                new Each(jq(".data[]"), List.of(new Call("download", ordered(
                                        entry("ownerPartyId", new Reference("ownerPartyId")),
                                        entry("instanceGuid", jq(".instanceGuid")),
                                        entry("dataId", jq(".id"))))))))));

        Request downloadFile = new Request("download", List.of("ownerPartyId", "instanceGuid", "dataId"), Method.GET,
                new Template("/storage/api/v1/instances/${ownerPartyId}/${instanceGuid}/data/${dataId}"),
                PLATFORM, null, null, ordered(entry("Accept", List.of(new Template("application/xml")))), null, null,
                List.of(new Accept(List.of(code(200), code(404), code(500)), null)),
                List.of(store("file-${dataId}")));

        return new Specification("TOKEN-EXCHANGE", "Acme's documents behind a token exchange", new java.util.TreeMap<>(Map.of("api", FeatureVersion.of(1), "auth", FeatureVersion.of(1), "jq", FeatureVersion.of(1), "regex", FeatureVersion.of(1))),
                new Template("acme-documents"), parameters,
                Source.unlimited(new Template("https://platform.acme.example.com"), Map.of(), null),
                List.of(idp, platform), functions(page, downloadFile), "page");
    }

    // every kind and every optional part, at least once
    static Specification everyKind() {
        Map<String, Value> parameters = new LinkedHashMap<>();
        parameters.put("host", new Template("localhost"));
        parameters.put("start", new Literal(1L));
        parameters.put("clientId", new Setting("signer.clientId"));
        parameters.put("pageSize", new Literal(-25L));
        parameters.put("verbose", new Literal(true));
        parameters.put("password", new Secret("signer.password"));

        OAuthLogin signer = new OAuthLogin("signer", new Template("https://auth.example/"),
                new Template("${clientId}"), new ClientProof(ClientProof.Kind.CERTIFICATE, "signer-certs"), OAuthGrant.JWT_BEARER, null, null, null, new Template("read write"), null,
                List.of(new Template("https://api.example/"), new Template("https://files.example/")),
                ordered(entry("tenant", new Template("${tenantId}"))), Audience.ISSUER, null, null, List.of(new Template("https://files.example")));

        Request signIn = new Request("sign-in", List.of(), Method.POST, new Template("/token"), null,
                null, null, ordered(entry("Content-Type", List.of(new Template("text/plain")))),
                new Text(new Template("assertion=${clientId}")),
                null,
                List.of(new Accept(List.of(new StatusRange(200, 206), code(304)), null),
                        new Accept(List.of(code(404)),
                                new AcceptWhen(jq(".code"), List.of("gone", "moved")))),
                List.of(new Call("upload", ordered(entry(TOKEN, jq(".access_token")), entry("raw", new ResponseBody())))));

        RequestLogin login = new RequestLogin("api", List.of(
                new LoginRequest(Method.POST, new Template("/oauth/token"), "signer",
                        ordered(entry("Accept", List.of(new Template("application/json")))),
                        null, new Form(new Template("grant_type=client_credentials")),
                        null, List.of(new Accept(List.of(code(200)), null)),
                        List.of(new Next("grant", jq(".access_token"))), jq(".expires_in")),
                new LoginRequest(Method.GET, new Template("https://${host}/exchange"), null,
                        ordered(entry("Authorization", List.of(new Template("Bearer ${grant}")))),
                        new Signer("hmac", "sha256", ordered(entry("key", new Reference("grant")))), null,
                        new Retry(503, Duration.ofSeconds(1)), List.of(),
                        List.of(new Next("token", new ResponseBody())), null)),
                ordered(entry("Authorization", List.of(new Template("Bearer ${token}")))),
                List.of(new Template("https://files.example"), new Template("https://${host}:8443")));

        Request upload = new Request("upload", List.of(TOKEN, "raw"), Method.PUT, new Template("/upload"), "api", null, null,
                Map.of(),
                new Multipart(List.of(
                        new Part("meta", null, new Template("{}"), null),
                        new Part("file", new Template("${name}.csv"), new Template("${content}"), "ISO-8859-1"))),
                new Retry(503, Duration.ofSeconds(2)), List.of(),
                List.of(new Call("form-post", ordered(entry(TOKEN, new Reference(TOKEN))))));

        Request formPost = new Request("form-post", List.of(TOKEN), Method.POST, new Template("/form?sig=${sign.hmac(token, 'a''b')}"), null,
                new Signer("hmac", "sha256", ordered(entry("key", new Reference(TOKEN)), entry("id", new Literal(7L)))), null,
                Map.of(),
                new Form(new Template("a=b&token=${token}")), null, List.of(),
                List.of(new Call("loop", Map.of())));

        Feed loop = new Feed("loop", List.of(), new Template("/page?from=${from}"), "api",
                null, null, ordered(entry("X-Page", List.of(new Template("${from}")))), new Retry(503, Duration.ofSeconds(1)),
                List.of(new Accept(List.of(code(200)), null)), Start.of("from", new Template("${start}")), List.of(
                new Items(jq(".items[]"), jq(".id"), ordered(entry("name", jq(".name")),
                        entry("checked", new Literal(true))), List.of(
                        new StoreStep(new Template("item"), ordered(
                                entry("name", new Template("${name}")),
                                entry("url", new Template("/items/${key}")))),
                        new Each(jq(".children[]"), List.of(
                                new ProcessStep("child-processor", List.of("childId", "childName")))))),
                new Call("stream-loop", ordered(entry("folder", new Reference("from"))))),
                new Next("from", jq(".next"), 1L),
                new Stop(new LanguageQuery("regex", "[0-9]+",
                        new LanguageQuery(XPATH, "/feed/link/@href", null, Map.of()), Map.of()), Comparison.GREATER_OR_EQUAL,
                        new LanguageQuery(JQ, ".x[] | select(.a == $a and .b == $b)", null,
                                ordered(entry("a", "a"), entry("b", TOKEN)))),
                List.of(new Carry("from", new CarryQuery(jq(".delta"))),
                        new Carry("start", new CarryStarted(Duration.ofMinutes(10), "uuuu-MM-dd HH:mm",
                                "Europe/Oslo"))), new Restart(List.of(410, 404)));

        Feed streamLoop = new Feed("stream-loop", List.of("folder"), new Template("/markers/${folder}/${marker}"), null,
                new Signer("hmac", "sha256", Map.of()), null, Map.of(), null, List.of(), Start.get("marker",
                        new Template("/markers/${folder}"), jq(".first")),
                List.of(call("stream")),
                new Next("marker", jq(".next")), null, List.of(), null);

        Request stream = new Request("stream", List.of(), Method.DELETE, new Template("/stream"), null, null,
                new Fetch("files", ordered(entry("root", new Template("site")), entry("depth", new Literal(2L)),
                        entry("key", new Setting("files.key")), entry("from", new Reference(TOKEN)))), Map.of(),
                null, null,
                List.of(), List.of(
                new Items(new StreamItems(StreamFormat.JSON), jq(".id"), Map.of(), List.of(store(ENTRY))),
                new Items(new StreamItems(StreamFormat.XML), new LanguageQuery(XPATH, "/entry/id", null, Map.of()),
                        Map.of(), List.of(store(ENTRY)))));

        return new Specification("EVERY-KIND", "Every kind", new java.util.TreeMap<>(Map.of("api", new FeatureVersion(1, 2), "auth", FeatureVersion.of(1), "jq", FeatureVersion.of(1))), new Template("every-kind-${host}"),
                parameters,
                new Source(new Template("http://${host}/api"), ordered(entry("accept", List.of(new Template("application/json"), new Template("application/xml"))),
                        entry("X-Trace", List.of(new FunctionCall("trace", "id", List.of(new Reference("host"),
                                new Literal(2L), new Literal(true), new Template("x"), new Setting("trace.key")))))),
                "client-certs", new Limits(4, new Rate(10, ChronoUnit.SECONDS), 2, List.of(420), List.of(451), 2,
                List.of(new UnitBudget(5000, Duration.ofHours(1), true, new HeaderRead("RateLimit", "default", "r"),
                        new UnitBudget.Renews(HeaderRead.of("X-Reset"), UnitBudget.Renews.Form.EPOCH_SECONDS))),
                List.of(new Cost(1, new Cost.PerItem(1, jq(".results[]")), null, null),
                        new Cost(0, new Cost.Told(new Cost.HeaderNumber("X-Cost")), "post", "/graphql"),
                        new Cost(1, new Cost.Told(new Cost.BodyNumber(jq(".cost"))), null, "/v1/**"))),
                List.of(new LimitsFor(new Template("https://files.${host}"), new Limits(1, null, null, List.of(),
                        List.of(), null, List.of(), List.of()))), new Signer("hmac", "sha256", ordered(
                        entry("secret", new Setting("hmac.secret")), entry("keyId", new Template("it's"))))),
                List.of(signer, login, new JourneyLogin("bank", "walk", List.of(new Template("https://files.example")))),
                functions(signIn, upload, formPost, loop, streamLoop, stream, site(), walk(), job(), books()),
                "sign-in");
    }

    // a journey, of every step; a journey is the start of a specification that runs, which the dump does not care
    // about
    private static Journey walk() {
        LanguageQuery button = new LanguageQuery("css", "button[type=submit]", null, Map.of());
        return new Journey("walk", new InBrowser(new Template("/login"), new Fetch("browser",
                ordered(entry("engine", new Template("chromium")))), List.of(
                new GoTo(new Template("/start")),
                new TypeSecret(new LanguageQuery("css", "#ssn", null, Map.of()), new Secret("bank.ssn")),
                new SelectOption(new LanguageQuery("css", "#lang", null, Map.of()), new Template("nb")),
                new Click(button),
                new WaitFor(new WaitFor.Url(new Template("/overview")), Duration.ofMinutes(2)),
                new WaitFor(new WaitFor.Text(new Template("Welcome")), Duration.ofSeconds(30)),
                new WaitFor(new WaitFor.Element(button), Duration.ofSeconds(10)))),
                List.of(new Items(new LanguageQuery("css", ".account", null, Map.of()),
                        new LanguageQuery("css", ".number", null, Map.of()), Map.of(), List.of(store("account")))));
    }

    // a journey by requests: an extract job made, then waited for, its id handed over to a call
    private static Journey job() {
        return new Journey("job", new ByRequests(List.of(
                new JourneyRequest(Method.POST, new Template("/jobs"), null, Map.of(), null, null, null, List.of(),
                        List.of(new Next("jobId", jq(".id"))), null),
                new JourneyRequest(Method.GET, new Template("/jobs/${jobId}"), null, Map.of(), null, null, null,
                        List.of(), List.of(), new AnswerWait(jq(".status"), Comparison.EQUAL,
                        jq("\"done\""), Duration.ofSeconds(5), Duration.ofMinutes(30)))), new Restart(List.of(410))),
                List.of(new Call("books", Map.of())));
    }

    // a connector, with a field of every kind, a mark and a block; a connector is alone in a specification that runs,
    // which the dump does not care about
    private static Connector books() {
        Line shelf = new Line("shelves", Map.of("shelf", List.of(new Field.Text(new Template("fiction")),
                new Field.Text(new Template("history")))), Set.of(), List.of(
                new Line("books", Map.of("book", List.of(new Field.Name("dune"))), Set.of(), List.of())));
        Line files = new Line("files", Map.of("most", List.of(new Field.Number(100))), Set.of("up"), List.of());
        Line every = new Line("every", Map.of("period", List.of(new Field.Time(Duration.ofHours(1)))), Set.of(),
                List.of());
        return new Connector("books", "catalog", "api", List.of(shelf, files, every));
    }

    // a crawl, of every line; a crawl is alone in a specification that runs, which the dump does not care about
    private static Crawl site() {
        return new Crawl("site", new Template("/"), "api", new Fetch("browser",
                ordered(entry("wait", new Template("networkidle")))), List.of(
                new Within(new Template("/"), List.of(new Template("/login"), new Template("/search"))),
                new Within(new Template("https://files.${host}/"), List.of())),
                List.of(new RobotsSitemaps(), new SitemapUrl(new Template("/sitemap.xml"))),
                new FollowLinks(2, new LanguageQuery("css", "main", null, Map.of())), List.of("html", "pdf"),
                5000L, 7L, List.of(new Template("/data/")));
    }

    static LanguageQuery jq(String text) {
        return new LanguageQuery(JQ, text, null, Map.of());
    }

    static Call call(String target) {
        return new Call(target, Map.of());
    }

    static StoreStep store(String key) {
        return new StoreStep(new Template(key), Map.of());
    }

    static StatusRange code(int code) {
        return new StatusRange(code, code);
    }

    static Request get(String id, String url, Map<String, List<Value>> headers, List<Accept> accept, List<Step> steps) {
        return new Request(id, List.of(), Method.GET, new Template(url), null, null, null, headers, null, null, accept,
                steps);
    }

    static Map<String, Function> functions(Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return byId;
    }

    // the types of the model, the root and the packages of its features, from its compiled classes, by name
    static List<Class<?>> types() {
        Path directory = Path.of("target/classes", Models.class.getPackageName().replace('.', '/'));
        try (Stream<Path> files = Files.walk(directory)) {
            return files.map(file -> directory.relativize(file).toString())
                    .filter(file -> file.endsWith(".class") && !file.contains("$") && !file.endsWith("package-info.class"))
                    .map(file -> Models.class.getPackageName() + "."
                            + file.substring(0, file.length() - ".class".length()).replace('/', '.'))
                    .sorted()
                    .<Class<?>>map(Models::type)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Class<?> type(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    // a map in the order of its entries
    @SafeVarargs
    static <V> Map<String, V> ordered(Map.Entry<String, ? extends V>... entries) {
        Map<String, V> map = new LinkedHashMap<>();
        for (Map.Entry<String, ? extends V> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return map;
    }
}
