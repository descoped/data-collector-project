package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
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
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.OAuthProfile;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.auth.TokenBinding;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.api.model.crawl.RobotsSitemaps;
import io.descoped.dc.api.model.crawl.SitemapSource;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.dsl.BuiltIn;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A seeded generator of models that the text can say: every record of the model and every optional field, with names
 * from a small set of names of the language (many of them words of the grammar, which are names too), names of
 * headers, claims, parts and state entries that only a string holds (with <code>.</code>, <code>[]</code>,
 * <code>/</code>, <code>:</code>, a space, non-ASCII letters) and the words that start a function, and texts from an
 * alphabet with what a string and a raw literal must escape or count: quotes, backslashes,
 * <code>$</code>, braces, <code>|</code>, non-ASCII letters, a tab and a carriage return alone, and in the text of a
 * string a line feed too. The same seed gives the same model.
 */
final class RandomModels {

    private static final List<String> NAMES = List.of("a", "b2", "_c", "d-", "Content-Type", "x_y-z", "next",
            "items", "store", "with", "as", "get", "feed", "fetch", "body", "key", "is", "null", "call", "require",
            "yields", "file", "charset", "sign", "jwt", "when", "start", "stop", "every", "var", "json-items",
            "crawl", "within", "except", "sitemaps", "robots", "keep", "pages", "html", "journey", "go", "type",
            "click", "select", "wait", "option", "url", "text", "up", "to", "redirect", "level", "through");
    // the words after wait for that a query of a wait for an element cannot be: a name alone would read as one
    private static final Set<String> WAIT_WORDS = Set.of("url", "text", "redirect");
    // the names of query languages: never body, json-items or xml-items, which are terms
    private static final List<String> LANGUAGES = List.of("jq", "xpath", "regex", "as", "with", "key", "j-q");
    // the names of a header, a claim, a part and an entry of a store's state, which the text writes as a word or a
    // string: the names above, the words that start a function, and names that only a string holds
    private static final List<String> STRING_NAMES = Stream.concat(NAMES.stream(), Stream.of("post", "put",
            "delete", "X-Api.Version", "file[]", "https://example.org/role", "a b", " lead", "\u00e6\u00f8\u00e5",
            "\u4e2d", "x:y/z", "q\"\\${x}", "1a")).toList();
    // the characters of a raw literal: a lone carriage return is no line end
    private static final String CHARACTERS = "ab Z0\"\\'$${}{}|/:.,\u00e6\u00f8\u00e5\u00e9\u4e2d\t\r";
    // the characters of a string's text, which holds a line break as an escape
    private static final String TEXT_CHARACTERS = CHARACTERS + "\n";
    private static final int STEP_DEPTH = 3;
    private static final String AUTH = "auth";

    private final Random random;
    // the features the model being made uses: its query languages and the providers of its calls
    private final Set<String> used = new LinkedHashSet<>();
    private Set<String> nextNames = new HashSet<>();

    private RandomModels(long seed) {
        this.random = new Random(seed);
    }

    /** The model of a seed. */
    static Specification model(long seed) {
        return new RandomModels(seed).specification();
    }

    private Specification specification() {
        used.clear();
        List<String> ids = distinctNames(1 + random.nextInt(4));
        Map<String, Function> functions = new LinkedHashMap<>();
        for (String id : ids) {
            int kind = random.nextInt(8);
            functions.put(id, kind == 0 ? crawl(id) : kind == 7 ? journey(id) : kind < 3 ? feed(id) : request(id));
        }
        Map<String, Value> parameters = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            parameters.put(name, value());
        }
        List<Login> logins = new ArrayList<>();
        for (String id : distinctNames(random.nextInt(4))) {
            int kind = random.nextInt(5);
            logins.add(kind == 0 ? journeyLogin(id) : kind < 3 ? oauth(id) : login(id));
        }
        Source source = random.nextInt(3) == 0 ? null
                : new Source(value(), headers(), optional(() -> plain(true)), optional(this::limits),
                limitsFor(), optional(this::signer));
        Template topic = template();
        if (topic.text().isBlank()) {
            topic = new Template("t" + topic.text());
        }
        Map<String, FeatureVersion> uses = new LinkedHashMap<>();
        uses.put("api", FeatureVersion.of(1));
        used.forEach(feature -> {
            FeatureVersion version = random.nextBoolean() ? FeatureVersion.of(1)
                    : new FeatureVersion(1, random.nextInt(3));
            // a built-in domain in its version: the parser refuses another
            uses.put(feature, BuiltIn.LANGUAGE.feature(feature) != null ? FeatureVersion.of(1) : version);
        });
        return new Specification(name(), plain(true), uses, topic, parameters, source, logins, functions,
                ids.get(random.nextInt(ids.size())));
    }

    // an oauth login: its scope now and then, up to two resources, claims and origins
    private OAuthLogin oauth(String id) {
        used.add(AUTH);
        List<Value> resources = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            resources.add(value());
        }
        Map<String, Value> claims = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            claims.put(name, value());
        }
        List<Value> origins = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            origins.add(value());
        }
        // a JWT bearer grant is signed with a certificate's key or a key; client credentials and refresh token take
        // any proof
        OAuthGrant grant = switch (random.nextInt(5)) {
            case 0, 1 -> OAuthGrant.JWT_BEARER;
            case 2 -> OAuthGrant.CLIENT_CREDENTIALS;
            case 3 -> OAuthGrant.REFRESH_TOKEN;
            default -> OAuthGrant.AUTHORIZATION_CODE;
        };
        boolean code = grant == OAuthGrant.AUTHORIZATION_CODE;
        ClientProof.Kind kind = grant == OAuthGrant.JWT_BEARER
                ? random.nextBoolean() ? ClientProof.Kind.CERTIFICATE : ClientProof.Kind.KEY
                : ClientProof.Kind.values()[random.nextInt(ClientProof.Kind.values().length)];
        if (grant != OAuthGrant.JWT_BEARER) {
            claims.clear();
        }
        TokenBinding binding = random.nextInt(3) == 0 ? null
                : TokenBinding.values()[random.nextInt(TokenBinding.values().length)];
        return new OAuthLogin(id, value(), value(), new ClientProof(kind, plain(true)), grant,
                grant == OAuthGrant.REFRESH_TOKEN ? plain(true) : null, code ? name() : null, code ? value() : null,
                optional(this::value), code ? optional(this::value) : null, resources, claims,
                random.nextBoolean() ? Audience.TOKEN_ENDPOINT : Audience.ISSUER, binding,
                random.nextBoolean() ? OAuthProfile.FAPI_2 : null, origins);
    }

    // a login from a journey, of any name: whether it names a journey is for the checks of dc, not for the text
    private JourneyLogin journeyLogin(String id) {
        used.add(AUTH);
        List<Value> origins = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            origins.add(value());
        }
        return new JourneyLogin(id, name(), origins);
    }

    // the name of a login a request uses, which the text says with a word of auth
    private String loginName() {
        used.add(AUTH);
        return name();
    }

    // a login: one or two requests, the names of its next values its own, and at least one header
    private Login login(String id) {
        used.add(AUTH);
        nextNames = new HashSet<>();
        List<LoginRequest> requests = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            List<Accept> accept = new ArrayList<>();
            for (int j = random.nextInt(2); j > 0; j--) {
                accept.add(accept());
            }
            List<Next> next = new ArrayList<>();
            for (int j = random.nextInt(3); j > 0; j--) {
                Next value = next();
                if (value != null) {
                    next.add(value);
                }
            }
            requests.add(new LoginRequest(Method.values()[random.nextInt(Method.values().length)], loginUrl(),
                    optional(this::loginName), headers(), optional(this::signer), optional(this::body), optional(this::retry), accept, next,
                    optional(this::query)));
        }
        Map<String, List<Value>> headers = headers();
        if (headers.isEmpty()) {
            headers.put(stringName(), List.of(value()));
        }
        List<Value> origins = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            origins.add(value());
        }
        return new RequestLogin(id, requests, headers, origins);
    }

    // ---- functions

    private Request request(String id) {
        List<Accept> accept = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            accept.add(accept());
        }
        return new Request(id, distinctNames(random.nextInt(3)), Method.values()[random.nextInt(Method.values().length)], value(), optional(this::loginName),
                optional(this::signer), optional(this::fetch), headers(),
                optional(this::body), optional(this::retry), accept, steps(0));
    }

    // a feed: its next names its paging value, but now and then another name, which the text says as well
    private Feed feed(String id) {
        List<Accept> accept = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            accept.add(accept());
        }
        String paging = name();
        Start start = random.nextBoolean() ? Start.of(paging, value()) : Start.get(paging, value(), query());
        Stop stop = random.nextBoolean() ? null
                : new Stop(query(), Comparison.values()[random.nextInt(Comparison.values().length)], query());
        return new Feed(id, distinctNames(random.nextInt(3)), value(), optional(this::loginName), optional(this::signer),
                optional(this::fetch), headers(), optional(this::retry), accept, start, steps(0),
                new Next(random.nextInt(5) == 0 ? name() : paging, query(), add()), stop, carry(paging),
                optional(this::restart));
    }

    // the statuses that start a pass over: one or two refusals
    private Restart restart() {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            statuses.add(400 + random.nextInt(200));
        }
        return new Restart(statuses);
    }

    // the patterns and zones of a carried time
    private static final String[] PATTERNS = {"uuuu-MM-dd HH:mm", "uuuu-MM-dd'T'HH:mm:ss'Z'", "uuuuMMddHHmmss"};
    private static final String[] ZONES = {"UTC", "Europe/Oslo", "America/New_York"};

    // what a feed carries: none, or its paging value and now and then another name, each by a query
    private List<Carry> carry(String paging) {
        List<Carry> carry = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            carry.add(new Carry(i == 1 ? paging : name(), random.nextBoolean() ? new CarryQuery(query())
                    : new CarryStarted(optional(this::duration), optional(() -> PATTERNS[random.nextInt(
                    PATTERNS.length)]), optional(() -> ZONES[random.nextInt(ZONES.length)]))));
        }
        return carry;
    }

    // a crawl: a within or two, with excepts now and then, robots or a sitemap's URL or both, and its optional lines;
    // a crawl beside other functions is for the checks of dc, not for the text
    private Crawl crawl(String id) {
        used.add("crawl");
        List<Within> within = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            List<Value> except = new ArrayList<>();
            for (int j = random.nextInt(3); j > 0; j--) {
                except.add(value());
            }
            within.add(new Within(value(), except));
        }
        // each source once, as the text says them: robots, and a URL written whole (model.duplicate-sitemap); none
        // now and then when it follows links, which it does now and then, with a region or without
        FollowLinks follow = random.nextBoolean() ? new FollowLinks(1 + random.nextInt(5), optional(this::query))
                : null;
        List<SitemapSource> sitemaps = new ArrayList<>();
        Set<Object> sources = new HashSet<>();
        for (int i = (follow == null ? 1 : 0) + random.nextInt(3); i > 0; i--) {
            SitemapSource source = random.nextBoolean() ? new RobotsSitemaps() : new SitemapUrl(value());
            Object key = source instanceof SitemapUrl(var url) && !(url instanceof Template template
                    && !template.hasPlaceholders()) ? new Object() : source;
            if (sources.add(key)) {
                sitemaps.add(source);
            }
        }
        List<Value> robotsAllow = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            robotsAllow.add(value());
        }
        return new Crawl(id, value(), optional(this::loginName), optional(this::fetch), within, sitemaps, follow,
                distinctNames(random.nextInt(3)),
                optional(() -> 1L + random.nextInt(10_000)), optional(() -> 1L + random.nextInt(400)), robotsAllow);
    }

    // a journey: in a browser, its fetcher and any number of steps in the browser of every kind; or by requests, one to
    // three requests, the names of its next values its own, and a wait now and then; then its steps on the page or the
    // answer; a journey that is not the start is for the checks of dc, not for the text
    private Journey journey(String id) {
        used.add("journey");
        if (random.nextBoolean()) {
            nextNames = new HashSet<>();
            List<JourneyRequest> requests = new ArrayList<>();
            for (int i = 1 + random.nextInt(3); i > 0; i--) {
                List<Accept> accept = new ArrayList<>();
                for (int j = random.nextInt(2); j > 0; j--) {
                    accept.add(accept());
                }
                List<Next> next = new ArrayList<>();
                for (int j = random.nextInt(3); j > 0; j--) {
                    Next value = next();
                    if (value != null) {
                        next.add(value);
                    }
                }
                AnswerWait until = random.nextBoolean() ? null : new AnswerWait(query(),
                        Comparison.values()[random.nextInt(Comparison.values().length)], query(), duration(),
                        duration());
                requests.add(new JourneyRequest(Method.values()[random.nextInt(Method.values().length)], loginUrl(),
                        optional(this::loginName), headers(), optional(this::signer), optional(this::body),
                        optional(this::retry), accept, next, until));
            }
            return new Journey(id, new ByRequests(requests, optional(this::restart)), steps(0));
        }
        List<BrowserStep> browserSteps = new ArrayList<>();
        for (int i = random.nextInt(6); i > 0; i--) {
            browserSteps.add(switch (random.nextInt(5)) {
                case 0 -> new GoTo(value());
                case 1 -> new TypeSecret(query(), secret());
                case 2 -> new Click(query());
                case 3 -> new SelectOption(query(), value());
                default -> new WaitFor(switch (random.nextInt(4)) {
                    case 0 -> new WaitFor.Url(value());
                    case 1 -> new WaitFor.Text(value());
                    case 2 -> new WaitFor.Redirect();
                    default -> new WaitFor.Element(elementQuery());
                }, duration());
            });
        }
        // a journey a login of the authorization code grant goes through has no URL
        return new Journey(id, new InBrowser(optional(this::value), fetch(), browserSteps), steps(0));
    }

    // a duration longer than zero, in milliseconds, seconds, minutes or hours
    private Duration duration() {
        long amount = 1 + random.nextInt(1000);
        return switch (random.nextInt(4)) {
            case 0 -> Duration.ofMillis(amount);
            case 1 -> Duration.ofSeconds(amount);
            case 2 -> Duration.ofMinutes(amount);
            default -> Duration.ofHours(amount);
        };
    }

    private Map<String, List<Value>> headers() {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            List<Value> values = new ArrayList<>();
            for (int i = 1 + random.nextInt(2); i > 0; i--) {
                values.add(value());
            }
            headers.put(name, values);
        }
        return headers;
    }

    private RequestBody body() {
        return switch (random.nextInt(3)) {
            case 0 -> new Text(value());
            case 1 -> new Form(value());
            default -> {
                List<Part> parts = new ArrayList<>();
                for (int i = 1 + random.nextInt(3); i > 0; i--) {
                    parts.add(new Part(stringName(), optional(this::value), value(), optional(() -> plain(true))));
                }
                yield new Multipart(parts);
            }
        };
    }

    private Retry retry() {
        Duration every = switch (random.nextInt(6)) {
            case 0 -> Duration.ofMillis(1 + random.nextInt(100_000));
            case 1 -> Duration.ofSeconds(1 + random.nextInt(100_000));
            case 2 -> Duration.ofMinutes(1 + random.nextInt(1000));
            case 3 -> Duration.ofHours(1 + random.nextInt(100));
            case 4 -> Duration.ofMillis(Long.MAX_VALUE);
            default -> Duration.ofSeconds(Long.MAX_VALUE);
        };
        return new Retry(status(), every);
    }

    private Accept accept() {
        List<StatusRange> codes = new ArrayList<>();
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            int from = status();
            codes.add(new StatusRange(from, random.nextBoolean() ? from : from + random.nextInt(600 - from)));
        }
        AcceptWhen when = null;
        if (random.nextBoolean()) {
            List<String> values = new ArrayList<>();
            for (int i = 1 + random.nextInt(2); i > 0; i--) {
                values.add(plain(false));
            }
            when = new AcceptWhen(query(), values);
        }
        return new Accept(codes, when);
    }

    private int status() {
        return 100 + random.nextInt(500);
    }

    // ---- limits

    // a block of limits: each line or not, the statuses distinct in each list
    private Limits limits() {
        return new Limits(optional(() -> 1 + random.nextInt(8)),
                optional(() -> new Rate(1 + random.nextInt(100), random.nextBoolean() ? ChronoUnit.SECONDS
                        : ChronoUnit.MINUTES)), optional(() -> 1 + random.nextInt(8)), statuses(), statuses(),
                optional(() -> 1 + random.nextInt(64)), budgets(), costs());
    }

    // the budgets of a block: none to two, each with what the source says of it or not
    private List<UnitBudget> budgets() {
        List<UnitBudget> budgets = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            Duration window = List.of(Duration.ofMinutes(1), Duration.ofSeconds(90), Duration.ofHours(1),
                    Duration.ofHours(24)).get(random.nextInt(4));
            HeaderRead left = optional(this::headerRead);
            UnitBudget.Renews renews = optional(() -> new UnitBudget.Renews(headerRead(),
                    UnitBudget.Renews.Form.values()[random.nextInt(3)]));
            budgets.add(new UnitBudget(1 + random.nextInt(100_000), window, random.nextBoolean(), left, renews));
        }
        return budgets;
    }

    private HeaderRead headerRead() {
        return random.nextBoolean() ? HeaderRead.of(text(CHARACTERS, 8) + "h")
                : new HeaderRead(text(CHARACTERS, 8) + "h", text(CHARACTERS, 6) + "i", text(CHARACTERS, 3) + "k");
    }

    // the cost lines of a block: none to three, each fixed, per item or told, for any request or one path
    private List<Cost> costs() {
        List<Cost> costs = new ArrayList<>();
        for (int i = random.nextInt(4); i > 0; i--) {
            Cost.CostReading reading = switch (random.nextInt(4)) {
                case 0 -> null;
                case 1 -> new Cost.PerItem(random.nextInt(5), query());
                case 2 -> new Cost.Told(new Cost.HeaderNumber(text(CHARACTERS, 8) + "h"));
                default -> new Cost.Told(new Cost.BodyNumber(query()));
            };
            String path = optional(() -> "/" + text(CHARACTERS, 6) + "/*");
            String method = path == null || random.nextBoolean() ? null
                    : List.of("get", "head", "post", "put", "delete").get(random.nextInt(5));
            costs.add(new Cost(random.nextInt(10), reading, method, path));
        }
        return costs;
    }

    private List<Integer> statuses() {
        Set<Integer> statuses = new LinkedHashSet<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            statuses.add(status());
        }
        return new ArrayList<>(statuses);
    }

    private List<LimitsFor> limitsFor() {
        List<LimitsFor> blocks = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            blocks.add(new LimitsFor(value(), limits()));
        }
        return blocks;
    }

    // ---- steps

    private List<Step> steps(int depth) {
        List<Step> steps = new ArrayList<>();
        for (int i = random.nextInt(depth == 0 ? 5 : 3); i > 0; i--) {
            steps.add(step(depth));
        }
        return steps;
    }

    private Step step(int depth) {
        int kind = random.nextInt(depth < STEP_DEPTH ? 5 : 3);
        return switch (kind) {
            case 0 -> call();
            case 1 -> store();
            case 2 -> new ProcessStep(plain(true), distinctNames(random.nextInt(3)));
            case 3 -> items(depth);
            default -> new Each(query(), steps(depth + 1));
        };
    }

    private Call call() {
        Map<String, Query> arguments = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            arguments.put(name, random.nextInt(3) == 0 ? new Reference(name) : query());
        }
        return new Call(name(), arguments);
    }

    private Items items(int depth) {
        Map<String, Query> variables = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(3))) {
            variables.put(name, query());
        }
        return new Items(query(), query(), variables, steps(depth + 1));
    }

    private StoreStep store() {
        Value key = switch (random.nextInt(6)) {
            case 0 -> new Template(name());
            // a name the text reads as a boolean: written as a string
            case 1 -> new Template(random.nextBoolean() ? "true" : "false");
            case 2 -> template();
            case 3 -> literal();
            case 4 -> setting();
            default -> functionCall();
        };
        Map<String, Value> state = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            state.put(name, value());
        }
        return new StoreStep(key, state);
    }

    // a next value of a login of a name the login has not given yet, or null when every name is given
    private Next next() {
        List<String> free = NAMES.stream().filter(name -> !nextNames.contains(name)).toList();
        if (free.isEmpty()) {
            return null;
        }
        String name = free.get(random.nextInt(free.size()));
        nextNames.add(name);
        return new Next(name, query(), add());
    }

    // the whole number a next adds: none, a small one, or the largest the text writes after '+' or '-'
    private long add() {
        return switch (random.nextInt(4)) {
            case 0, 1 -> 0;
            case 2 -> random.nextInt(21) - 10;
            default -> random.nextBoolean() ? Long.MAX_VALUE : -Long.MAX_VALUE;
        };
    }

    // ---- queries: a pipeline of one to four terms

    // the query of a wait for an element: never a name alone that is a word after wait for
    private Query elementQuery() {
        while (true) {
            Query query = query();
            if (!(query instanceof Reference(var name) && WAIT_WORDS.contains(name))) {
                return query;
            }
        }
    }

    private Query query() {
        if (random.nextInt(6) == 0) {
            // a name alone is a query of its own, never the input of another
            return new Reference(nameTerm());
        }
        if (random.nextInt(8) == 0) {
            // and so is a whole number or a boolean
            return literal();
        }
        Query query = switch (random.nextInt(4)) {
            case 0 -> new ResponseBody();
            case 1 -> new StreamItems(random.nextBoolean() ? StreamFormat.JSON : StreamFormat.XML);
            default -> language(null);
        };
        for (int i = random.nextInt(4); i > 0; i--) {
            query = language(query);
        }
        return query;
    }

    private LanguageQuery language(Query input) {
        Map<String, String> bindings = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(3))) {
            bindings.put(name, random.nextBoolean() ? name : name());
        }
        String language = LANGUAGES.get(random.nextInt(LANGUAGES.size()));
        used.add(language);
        return new LanguageQuery(language, text(CHARACTERS, 12), input, bindings);
    }

    // ---- values and texts

    private Value value() {
        return switch (random.nextInt(7)) {
            case 0, 1 -> template();
            case 2 -> setting();
            case 3 -> functionCall();
            case 4 -> secret();
            default -> literal();
        };
    }

    // a whole number, the largest and the smallest too, or a boolean
    private Literal literal() {
        return new Literal(switch (random.nextInt(5)) {
            case 0 -> random.nextBoolean();
            case 1 -> random.nextBoolean() ? Long.MAX_VALUE : Long.MIN_VALUE;
            case 2 -> random.nextLong();
            default -> (long) random.nextInt(201) - 100;
        });
    }

    // text with names and calls in it, each in a placeholder
    private Template template() {
        StringBuilder text = new StringBuilder();
        boolean placeholder = random.nextBoolean();
        for (int i = random.nextInt(4); i > 0; i--) {
            if (placeholder) {
                text.append("${").append(random.nextBoolean() ? name() : functionCall().text()).append('}');
            } else {
                text.append(templateText());
            }
            placeholder = !placeholder;
        }
        return new Template(text.toString());
    }

    // text between the placeholders of a template: no '${' in it, since each '${' of a template starts one
    private String templateText() {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(8); i > 0; i--) {
            char c = TEXT_CHARACTERS.charAt(random.nextInt(TEXT_CHARACTERS.length()));
            if (c != '{' || text.isEmpty() || text.charAt(text.length() - 1) != '$') {
                text.append(c);
            }
        }
        return text.toString();
    }

    // the URL of a request of a login: never a call, which the text cannot write there
    private Value loginUrl() {
        Value url = value();
        return url instanceof FunctionCall ? template() : url;
    }

    // a setting, of a name a raw literal holds
    private Secret secret() {
        String name = rawText();
        return new Secret(name.isBlank() ? "s" + name : name);
    }

    private Setting setting() {
        String name = rawText();
        return new Setting(name.isBlank() ? "s" + name : name);
    }

    // a call of a function, its arguments names, texts, whole numbers, booleans and settings
    private FunctionCall functionCall() {
        List<FunctionArgument> arguments = new ArrayList<>();
        for (int i = random.nextInt(4); i > 0; i--) {
            arguments.add(switch (random.nextInt(5)) {
                case 0 -> new Reference(name());
                case 1 -> new Template(rawText());
                case 2 -> setting();
                default -> literal();
            });
        }
        String provider = name();
        used.add(provider);
        return new FunctionCall(provider, name(), arguments);
    }

    // a signer, its provider a feature of the uses line, its arguments named and each a name, a text, a whole number,
    // a boolean or a setting
    private Signer signer() {
        Map<String, FunctionArgument> arguments = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            arguments.put(name, switch (random.nextInt(5)) {
                case 0 -> new Reference(random.nextBoolean() ? name : name());
                case 1 -> new Template(rawText());
                case 2 -> setting();
                default -> literal();
            });
        }
        String provider = name();
        used.add(provider);
        return new Signer(provider, name(), arguments);
    }

    // a fetcher, a feature of the uses line, its options named and each a name, a text, a whole number, a boolean or a
    // setting
    private Fetch fetch() {
        Map<String, FunctionArgument> options = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            options.put(name, switch (random.nextInt(5)) {
                case 0 -> new Reference(random.nextBoolean() ? name : name());
                case 1 -> new Template(rawText());
                case 2 -> setting();
                default -> literal();
            });
        }
        String fetcher = name();
        used.add(fetcher);
        return new Fetch(fetcher, options);
    }

    // the text of a raw literal: no '${' in it, which a text argument of a call cannot hold
    private String rawText() {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(8); i > 0; i--) {
            char c = CHARACTERS.charAt(random.nextInt(CHARACTERS.length()));
            if (c != '{' || text.isEmpty() || text.charAt(text.length() - 1) != '$') {
                text.append(c);
            }
        }
        return text.toString();
    }

    // plain text, with '${' in it at times; not blank when it must hold a name
    private String plain(boolean notBlank) {
        String text = text(TEXT_CHARACTERS, 10) + (random.nextInt(4) == 0 ? "${a}" : "");
        return notBlank && text.isBlank() ? "p" + text : text;
    }

    private String text(String characters, int length) {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(length + 1); i > 0; i--) {
            text.append(characters.charAt(random.nextInt(characters.length())));
        }
        return text.toString();
    }

    private String name() {
        return NAMES.get(random.nextInt(NAMES.size()));
    }

    // a name a query reads alone: not a word that starts a statement
    private String nameTerm() {
        List<String> names = NAMES.stream().filter(BuiltIn::isNameTerm).toList();
        return names.get(random.nextInt(names.size()));
    }

    private String stringName() {
        return STRING_NAMES.get(random.nextInt(STRING_NAMES.size()));
    }

    private List<String> distinctNames(int count) {
        return distinct(count, this::name);
    }

    private List<String> distinctStringNames(int count) {
        return distinct(count, this::stringName);
    }

    private static List<String> distinct(int count, Supplier<String> name) {
        Set<String> names = new LinkedHashSet<>();
        while (names.size() < count) {
            names.add(name.get());
        }
        return new ArrayList<>(names);
    }

    private <T> T optional(Supplier<T> value) {
        return random.nextBoolean() ? value.get() : null;
    }
}
