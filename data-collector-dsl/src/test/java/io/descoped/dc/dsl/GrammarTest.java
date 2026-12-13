package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Accept;
import io.descoped.dc.dsl.api.AtMost;
import io.descoped.dc.dsl.api.Binding;
import io.descoped.dc.dsl.api.BlockedBody;
import io.descoped.dc.dsl.api.Budget;
import io.descoped.dc.dsl.api.Cost;
import io.descoped.dc.dsl.api.CostAnswer;
import io.descoped.dc.dsl.api.HeaderRead;
import io.descoped.dc.dsl.api.LeftFrom;
import io.descoped.dc.dsl.api.RenewsForm;
import io.descoped.dc.dsl.api.RenewsFrom;
import io.descoped.dc.dsl.api.BlockedStatus;
import io.descoped.dc.dsl.api.Body;
import io.descoped.dc.dsl.api.BodyEncoding;
import io.descoped.dc.dsl.api.BodyTerm;
import io.descoped.dc.dsl.api.BusyStatus;
import io.descoped.dc.dsl.api.Call;
import io.descoped.dc.dsl.api.Certificate;
import io.descoped.dc.dsl.api.Code;
import io.descoped.dc.dsl.api.Comparison;
import io.descoped.dc.dsl.api.Each;
import io.descoped.dc.dsl.api.Feed;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.JsonItemsTerm;
import io.descoped.dc.dsl.api.LanguageTerm;
import io.descoped.dc.dsl.api.LimitKind;
import io.descoped.dc.dsl.api.Limits;
import io.descoped.dc.dsl.api.LiteralTerm;
import io.descoped.dc.dsl.api.Method;
import io.descoped.dc.dsl.api.NameTerm;
import io.descoped.dc.dsl.api.Next;
import io.descoped.dc.dsl.api.Part;
import io.descoped.dc.dsl.api.Process;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Retry;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.api.Source;
import io.descoped.dc.dsl.api.Start;
import io.descoped.dc.dsl.api.StartWith;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.api.Stop;
import io.descoped.dc.dsl.api.Store;
import io.descoped.dc.dsl.api.Term;
import io.descoped.dc.dsl.api.XmlItemsTerm;
import io.descoped.dc.dsl.auth.Auth;
import io.descoped.dc.dsl.auth.AuthFrom;
import io.descoped.dc.dsl.auth.AuthRequest;
import io.descoped.dc.dsl.auth.Claim;
import io.descoped.dc.dsl.auth.ClientId;
import io.descoped.dc.dsl.auth.ClientProof;
import io.descoped.dc.dsl.auth.Expires;
import io.descoped.dc.dsl.auth.Grant;
import io.descoped.dc.dsl.auth.GrantKind;
import io.descoped.dc.dsl.auth.Issuer;
import io.descoped.dc.dsl.auth.LoginOrigin;
import io.descoped.dc.dsl.auth.OAuth;
import io.descoped.dc.dsl.auth.ProofKind;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.auth.Resource;
import io.descoped.dc.dsl.auth.Scope;
import io.descoped.dc.dsl.crawl.Crawl;
import io.descoped.dc.dsl.crawl.FollowLinks;
import io.descoped.dc.dsl.crawl.Keep;
import io.descoped.dc.dsl.crawl.Pages;
import io.descoped.dc.dsl.crawl.Revisit;
import io.descoped.dc.dsl.crawl.RobotsAllow;
import io.descoped.dc.dsl.crawl.RobotsSitemaps;
import io.descoped.dc.dsl.crawl.SitemapSource;
import io.descoped.dc.dsl.crawl.SitemapUrl;
import io.descoped.dc.dsl.crawl.Sitemaps;
import io.descoped.dc.dsl.crawl.Within;
import io.descoped.dc.dsl.journey.AnswerWait;
import io.descoped.dc.dsl.journey.Click;
import io.descoped.dc.dsl.journey.GoTo;
import io.descoped.dc.dsl.journey.Journey;
import io.descoped.dc.dsl.journey.JourneyRequest;
import io.descoped.dc.dsl.journey.SelectOption;
import io.descoped.dc.dsl.journey.TypeSecret;
import io.descoped.dc.dsl.journey.WaitFor;
import io.descoped.dc.dsl.journey.WaitKind;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Uses;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.dsl.syntax.VersionLiteral;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every production of the grammar has a test named for it, with its smallest valid form, each optional part and each
 * alternative. {@link #everyProductionOfTheGrammarHasATest()} reads the grammar from the documents of the language,
 * {@code docs/language/*.md} (the core's, {@code api}'s, {@code auth}'s, {@code crawl}'s, {@code journey}'s, and the
 * {@code term} of each query language), and checks that none is missing:
 *
 * <table>
 *     <caption>Productions and their tests</caption>
 *     <tr><th>Production</th><th>Test</th><th>Production</th><th>Test</th></tr>
 *     <tr><td>file</td><td>{@link #file()}</td><td>step</td><td>{@link #step()}</td></tr>
 *     <tr><td>header</td><td>{@link #header()}</td><td>call</td><td>{@link #call()}</td></tr>
 *     <tr><td>login</td><td>{@link #login()}</td><td>argument</td><td>{@link #argument()}</td></tr>
 *     <tr><td>oauth-line</td><td>{@link #oauthLine()}</td><td>items</td><td>{@link #items()}</td></tr>
 *     <tr><td>function</td><td>{@link #function()}</td><td>each</td><td>{@link #each()}</td></tr>
 *     <tr><td>request</td><td>{@link #request()}</td><td>store</td><td>{@link #store()}</td></tr>
 *     <tr><td>method</td><td>{@link #method()}</td><td>next</td><td>{@link #next()}</td></tr>
 *     <tr><td>request-line</td><td>{@link #requestLine()}</td><td>process</td><td>{@link #process()}</td></tr>
 *     <tr><td>codes</td><td>{@link #codes()}</td><td>query</td><td>{@link #query()}</td></tr>
 *     <tr><td>code</td><td>{@link #code()}</td><td>term</td><td>{@link #term()}</td></tr>
 *     <tr><td>feed</td><td>{@link #feed()}</td><td>binding</td><td>{@link #binding()}</td></tr>
 *     <tr><td>start</td><td>{@link #start()}</td><td>value</td><td>{@link #value()}</td></tr>
 *     <tr><td>stop</td><td>{@link #stop()}</td><td>comparison</td><td>{@link #comparison()}</td></tr>
 *     <tr><td>data-name</td><td>{@link #dataName()}</td><td></td><td></td></tr>
 *     <tr><td>login-request</td><td>{@link #loginRequest()}</td><td>login-step</td><td>{@link #loginStep()}</td></tr>
 *     <tr><td>source</td><td>{@link #source()}</td><td>source-line</td><td>{@link #sourceLine()}</td></tr>
 *     <tr><td>parameters</td><td>{@link #parameters()}</td><td>uses</td><td>{@link #uses()}</td></tr>
 *     <tr><td>feature-use</td><td>{@link #featureUse()}</td><td>version</td><td>{@link #version()}</td></tr>
 *     <tr><td>signed</td><td>{@link #signed()}</td><td>signer-arg</td><td>{@link #signerArg()}</td></tr>
 *     <tr><td>limit-line</td><td>{@link #limitLine()}</td><td>crawl</td><td>{@link #crawl()}</td></tr>
 *     <tr><td>budget-line</td><td>{@link #budgetLine()}</td><td>header-read</td><td>{@link #headerRead()}</td></tr>
 *     <tr><td>cost-method</td><td>{@link #costMethod()}</td><td></td><td></td></tr>
 *     <tr><td>crawl-line</td><td>{@link #crawlLine()}</td><td>sitemap</td><td>{@link #sitemap()}</td></tr>
 *     <tr><td>journey</td><td>{@link #journey()}</td><td>journey-step</td><td>{@link #journeyStep()}</td></tr>
 *     <tr><td>journey-request</td><td>{@link #journeyRequest()}</td><td></td><td></td></tr>
 * </table>
 * It also holds the shape of every document of a feature, dc's own, each plug-in's and the plug-in template's: it
 * opens with {@code ## An example}, a whole text, and then {@code ## Grammar}; and the grammar of a query language, a
 * fetcher or a connector writes each of its words, and the words it takes, as one alternative, as the generated
 * tables of its document write them, and no other alternative that starts with a word.
 */
class GrammarTest {

    private static final String URL = "\"u\"";

    /** The directory of the documents of the language, from the root of the repository. */
    static final String LANGUAGE = "docs/language";

    /** The document of the core, which holds its grammar and its layout. */
    static final String CORE = LANGUAGE + "/core.md";

    private static final String GRAMMAR = "## Grammar";

    private static final String AN_EXAMPLE = "## An example";

    private static final String GENERATED = "<!-- generated ";

    /** The documents of the plug-in template, from the root of the repository. */
    private static final String TEMPLATE = "examples/plugin-template/docs";

    /** The kinds of feature whose every word is one alternative of its grammar, written as its table writes it. */
    private static final Set<String> WORD_KINDS = Set.of("query-language", "fetcher", "connector");

    // ---- the productions

    @Test
    void file() {
        Specification smallest = specification("specification S \"s\" { uses api 1 topic \"t\" get f \"u\" {} }");
        assertEquals("S", smallest.id().text());
        assertEquals("\"s\"", smallest.name().written());
        assertInstanceOf(Topic.class, smallest.headers().getFirst());
        assertEquals(1, smallest.functions().size());

        Specification full = specification("""
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter a = 1
                  get f "u" {}
                  feed p "u" { start a = 1 next a = body }
                }""");
        assertEquals(2, full.headers().size());
        assertEquals(2, full.functions().size());
        assertEquals(0, full.span().start());
    }

    @Test
    void uses() {
        Uses smallest = specification("specification S \"s\" { uses api 1 topic \"t\" get f \"u\" {} }").uses();
        assertEquals(List.of("api"), smallest.features().stream().map(use -> use.feature().text()).toList());

        Uses full = specification("""
                specification S "s" {
                  uses api 1, jq 1.2, xpath 1, sign 2
                  topic "t"
                  get f "u" {}
                }""").uses();
        assertEquals(List.of("api", "jq", "xpath", "sign"), full.features().stream()
                .map(use -> use.feature().text()).toList());
    }

    @Test
    void featureUse() {
        FeatureUse use = specification("specification S \"s\" { uses api 1, my-feature 3 topic \"t\" get f \"u\" {} }")
                .uses().features().get(1);
        assertEquals("my-feature", use.feature().text());
        assertEquals(3, use.version().major());
    }

    @Test
    void version() {
        VersionLiteral major = specification("specification S \"s\" { uses api 1 topic \"t\" get f \"u\" {} }")
                .uses().features().getFirst().version();
        assertEquals("1", major.written());
        assertEquals(1, major.major());
        assertEquals(0, major.minor());

        // the version of a feature the parser reads by its kind, which the check compares
        VersionLiteral minor = specification("specification S \"s\" { uses api 1, jq 1.12 topic \"t\" get f \"u\""
                + " {} }").uses().features().get(1).version();
        assertEquals("1.12", minor.written());
        assertEquals(1, minor.major());
        assertEquals(12, minor.minor());
    }

    @Test
    void header() {
        Specification specification = specification(wrap("""
                topic "t"
                parameter a = "1"
                parameter b = "${a}"
                source "https://example.org"
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client certificate "b"
                 grant jwt bearer
                }
                auth login {
                 post "u" {}
                 header Authorization = "Bearer ${token}"
                }"""));
        var headers = specification.headers();
        assertEquals("\"t\"", assertInstanceOf(Topic.class, headers.get(0)).topic().written());
        Parameter parameter = assertInstanceOf(Parameter.class, headers.get(1));
        assertEquals("a", parameter.name().text());
        assertEquals("\"1\"", written(parameter.value()));
        assertEquals("\"${a}\"", written(assertInstanceOf(Parameter.class, headers.get(2)).value()));
        assertInstanceOf(Source.class, headers.get(3));
        assertInstanceOf(OAuth.class, headers.get(4));
        assertInstanceOf(Auth.class, headers.get(5));
    }

    @Test
    void source() {
        Source smallest = (Source) specification(wrap("source \"https://example.org\"")).headers().getFirst();
        assertEquals("\"https://example.org\"", written(smallest.url()));
        assertEquals(List.of(), smallest.lines());
        assertNull(smallest.close());

        Source empty = (Source) specification(wrap("source \"${base}\" {}")).headers().getFirst();
        assertEquals("\"${base}\"", written(empty.url()));
        assertEquals(List.of(), empty.lines());
        assertNotNull(empty.close());

        Source full = (Source) specification(wrap("""
                source "https://example.org" {
                 header accept = "application/json"
                 certificate "b"
                }""")).headers().getFirst();
        assertEquals(2, full.lines().size());
    }

    @Test
    void sourceLine() {
        Source source = (Source) specification(wrap("""
                source "u" {
                 header accept = "application/json"
                 header "X-Api.Version" = 2
                 certificate "b"
                }""")).headers().getFirst();
        HeaderLine header = assertInstanceOf(HeaderLine.class, source.lines().get(0));
        assertEquals("accept", header.name().text());
        assertEquals("\"application/json\"", written(header.value()));
        assertEquals("2", written(assertInstanceOf(HeaderLine.class, source.lines().get(1)).value()));
        assertEquals("\"b\"", assertInstanceOf(Certificate.class, source.lines().get(2)).bundle().written());

        Source signed = (Source) specification(wrap("""
                source "u" {
                 header accept = "application/json"
                 signed by hmac.sha256(keyId = 'k')
                 certificate "b"
                }""")).headers().getFirst();
        assertInstanceOf(SignedBy.class, signed.lines().get(1));

        Source limited = (Source) specification(wrap("""
                source "u" {
                 certificate "b"
                 limits {
                 }
                 limits for "https://files.example" {
                  at most 1 at once
                 }
                }""")).headers().getFirst();
        Limits own = assertInstanceOf(Limits.class, limited.lines().get(1));
        assertFalse(own.forOrigin());
        assertNull(own.origin());
        assertEquals(List.of(), own.lines());
        Limits other = assertInstanceOf(Limits.class, limited.lines().get(2));
        assertTrue(other.forOrigin());
        assertEquals("\"https://files.example\"", written(other.origin()));
        assertEquals(1, other.lines().size());
    }

    @Test
    void limitLine() {
        Source source = (Source) specification(wrap("""
                source "u" {
                 limits {
                  at most 4 at once
                  at most 10 per second
                  at most 60 per minute
                  start with 1 at once
                  busy when status 420
                  blocked when status 451
                  blocked when body under 2 KB
                 }
                }""")).headers().getFirst();
        List<?> lines = assertInstanceOf(Limits.class, source.lines().getFirst()).lines();
        AtMost atOnce = assertInstanceOf(AtMost.class, lines.get(0));
        assertEquals(4, atOnce.count().value());
        assertEquals(LimitKind.AT_ONCE, atOnce.kind());
        assertEquals(LimitKind.PER_SECOND, assertInstanceOf(AtMost.class, lines.get(1)).kind());
        assertEquals(LimitKind.PER_MINUTE, assertInstanceOf(AtMost.class, lines.get(2)).kind());
        assertEquals(1, assertInstanceOf(StartWith.class, lines.get(3)).count().value());
        assertEquals(420, assertInstanceOf(BusyStatus.class, lines.get(4)).status().value());
        assertEquals(451, assertInstanceOf(BlockedStatus.class, lines.get(5)).status().value());
        assertEquals(2, assertInstanceOf(BlockedBody.class, lines.get(6)).kilobytes().value());
    }

    @Test
    void costLine() {
        List<?> budgets = assertInstanceOf(Limits.class, ((Source) specification(wrap("""
                source "u" {
                 limits {
                  budget 1250 per 1m
                  budget 65000 per 1h fixed {
                  }
                  cost 2
                  cost 1 plus 1 per item jq '.results[]'
                  cost 1 or header "X-Cost"
                  cost 1 or jq '.cost' for "/graphql"
                  cost 2 for get "/v1/pages/*"
                 }
                }
                get f "u" {}""")).headers().getFirst()).lines().getFirst()).lines();
        Budget rolling = assertInstanceOf(Budget.class, budgets.get(0));
        assertEquals(1250, rolling.units().value());
        assertEquals("1m", rolling.window().written());
        assertFalse(rolling.fixed());
        assertNull(rolling.close());
        Budget fixed = assertInstanceOf(Budget.class, budgets.get(1));
        assertTrue(fixed.fixed());
        assertEquals(List.of(), fixed.lines());
        assertNotNull(fixed.close());
        Cost plain = assertInstanceOf(Cost.class, budgets.get(2));
        assertNull(plain.answer());
        assertNull(plain.path());
        CostAnswer.PerItem perItem = assertInstanceOf(CostAnswer.PerItem.class,
                assertInstanceOf(Cost.class, budgets.get(3)).answer());
        assertEquals(1, perItem.units().value());
        assertEquals("\"X-Cost\"", assertInstanceOf(CostAnswer.ToldByHeader.class,
                assertInstanceOf(Cost.class, budgets.get(4)).answer()).header().written());
        Cost told = assertInstanceOf(Cost.class, budgets.get(5));
        assertInstanceOf(CostAnswer.ToldByQuery.class, told.answer());
        assertNull(told.method());
        assertEquals("\"/graphql\"", told.path().written());
        assertEquals("get", assertInstanceOf(Cost.class, budgets.get(6)).method());
    }

    @Test
    void budgetLine() {
        Budget budget = assertInstanceOf(Budget.class, assertInstanceOf(Limits.class, ((Source) specification(
                wrap("""
                        source "u" {
                         limits {
                          budget 5000 per 1h {
                           left from header "x-ratelimit-remaining"
                           renews from header "x-ratelimit-reset" as epoch seconds
                          }
                          budget 10 per 1m {
                           renews from header "Retry" as seconds
                          }
                          budget 10 per 2m {
                           renews from header "Reset" as date
                          }
                         }
                        }
                        get f "u" {}""")).headers().getFirst()).lines().getFirst()).lines().getFirst());
        LeftFrom left = assertInstanceOf(LeftFrom.class, budget.lines().getFirst());
        assertEquals("\"x-ratelimit-remaining\"", left.header().name().written());
        RenewsFrom renews = assertInstanceOf(RenewsFrom.class, budget.lines().get(1));
        assertEquals(RenewsForm.EPOCH_SECONDS, renews.form());
        Source source = (Source) specification(wrap("""
                source "u" {
                 limits {
                  budget 10 per 1m {
                   renews from header "Retry" as seconds
                  }
                  budget 10 per 2m {
                   renews from header "Reset" as date
                  }
                 }
                }
                get f "u" {}""")).headers().getFirst();
        List<?> lines = assertInstanceOf(Limits.class, source.lines().getFirst()).lines();
        assertEquals(RenewsForm.SECONDS, assertInstanceOf(RenewsFrom.class, ((Budget) lines.get(0)).lines()
                .getFirst()).form());
        assertEquals(RenewsForm.DATE, assertInstanceOf(RenewsFrom.class, ((Budget) lines.get(1)).lines()
                .getFirst()).form());
    }

    @Test
    void headerRead() {
        Budget budget = assertInstanceOf(Budget.class, assertInstanceOf(Limits.class, ((Source) specification(
                wrap("""
                        source "u" {
                         limits {
                          budget 65000 per 1h fixed {
                           left from header "RateLimit" item "global-app-quota" key "r"
                           renews from header "RateLimit" as seconds
                          }
                         }
                        }
                        get f "u" {}""")).headers().getFirst()).lines().getFirst()).lines().getFirst());
        HeaderRead item = assertInstanceOf(LeftFrom.class, budget.lines().getFirst()).header();
        assertEquals("\"RateLimit\"", item.name().written());
        assertEquals("\"global-app-quota\"", item.item().written());
        assertEquals("\"r\"", item.key().written());
        HeaderRead whole = assertInstanceOf(RenewsFrom.class, budget.lines().get(1)).header();
        assertNull(whole.item());
        assertNull(whole.key());
    }

    @Test
    void costMethod() {
        List<?> lines = assertInstanceOf(Limits.class, ((Source) specification(wrap("""
                source "u" {
                 limits {
                  budget 100 per 1m
                  cost 1 for get "/a"
                  cost 1 for head "/a"
                  cost 1 for post "/a"
                  cost 1 for put "/a"
                  cost 1 for delete "/a"
                 }
                }
                get f "u" {}""")).headers().getFirst()).lines().getFirst()).lines();
        assertEquals(List.of("get", "head", "post", "put", "delete"), lines.subList(1, 6).stream()
                .map(line -> ((Cost) line).method()).toList());
    }

    @Test
    void signed() {
        Source smallest = (Source) specification(wrap("source \"u\" {\n signed by hmac.sha256()\n}")).headers()
                .getFirst();
        SignedBy none = assertInstanceOf(SignedBy.class, smallest.lines().getFirst());
        assertEquals("hmac", none.provider().text());
        assertEquals("sha256", none.signer().text());
        assertEquals(List.of(), none.arguments());

        Request request = (Request) specification(wrap("""
                get f(keyId) "/u" {
                 auth login
                 signed by hmac.sha256(keyId, secret = setting 's', count = 2, strict = true, label = 'x')
                }""")).functions().getFirst();
        SignedBy full = assertInstanceOf(SignedBy.class, request.lines().get(1));
        assertEquals(List.of("keyId", "secret", "count", "strict", "label"), full.arguments().stream()
                .map(argument -> argument.name().text()).toList());
    }

    @Test
    void fetch() {
        Request none = (Request) specification(wrap("get f \"/u\" {\n fetch with files()\n}")).functions()
                .getFirst();
        FetchWith smallest = assertInstanceOf(FetchWith.class, none.lines().getFirst());
        assertEquals("files", smallest.fetcher().text());
        assertEquals(List.of(), smallest.options());

        Feed feed = (Feed) specification(wrap("""
                feed f(root) "/u?p=${p}" {
                 fetch with files(root, depth = 2, strict = true, label = 'x', key = setting 'k')
                 start p = 1
                 next p = body
                }""")).functions().getFirst();
        FetchWith full = assertInstanceOf(FetchWith.class, feed.lines().getFirst());
        assertEquals(List.of("root", "depth", "strict", "label", "key"), full.options().stream()
                .map(option -> option.name().text()).toList());
        assertNull(full.options().getFirst().value(), "a name alone");
        assertInstanceOf(SettingValue.class, full.options().getLast().value());
    }

    @Test
    void fetchOption() {
        Request request = (Request) specification(wrap("""
                get f "/u" {
                 fetch with files(
                  root,
                  key = setting 'files.key'
                 )
                }""")).functions().getFirst();
        FetchWith fetch = assertInstanceOf(FetchWith.class, request.lines().getFirst());
        assertNull(fetch.options().get(0).value(), "a name alone");
        assertInstanceOf(SettingValue.class, fetch.options().get(1).value());
    }

    @Test
    void signerArg() {
        Source source = (Source) specification(wrap("""
                source "u" {
                 signed by hmac.sha256(
                  keyId,
                  secret = setting 'hmac.secret'
                 )
                }""")).headers().getFirst();
        SignedBy signed = assertInstanceOf(SignedBy.class, source.lines().getFirst());
        assertNull(signed.arguments().get(0).value(), "a name alone");
        assertInstanceOf(SettingValue.class, signed.arguments().get(1).value());
    }

    @Test
    void parameters() {
        Request none = (Request) specification(wrap("get f \"u\" {}")).functions().getFirst();
        assertEquals(List.of(), none.parameters());
        Request one = (Request) specification(wrap("get f(id) \"/u/${id}\" {}")).functions().getFirst();
        assertEquals(List.of("id"), names(one.parameters()));
        Feed many = (Feed) specification(wrap("feed p(a, b, c) \"u\" { start x = 1 next x = body }")).functions()
                .getFirst();
        assertEquals(List.of("a", "b", "c"), names(many.parameters()));
    }

    @Test
    void login() {
        Auth smallest = (Auth) specification(wrap("auth login {\n post \"u\" {}\n header a = \"b\"\n}"))
                .headers().getFirst();
        assertEquals("login", smallest.name().text());
        assertEquals(1, smallest.requests().size());
        assertEquals(List.of("a"), smallest.headers().stream().map(header -> header.name().text()).toList());

        Auth full = (Auth) specification(wrap("""
                auth login {
                 post "u" {}
                 put "${v}" {}
                 header Authorization = "Bearer ${token}"
                 header "X-Api.Key" = setting 'api.key'
                }""")).headers().getFirst();
        assertEquals(List.of(Method.POST, Method.PUT), full.requests().stream().map(AuthRequest::method).toList());
        assertEquals(List.of("Authorization", "X-Api.Key"), full.headers().stream()
                .map(header -> header.name().text()).toList());

        Auth forOrigins = (Auth) specification(wrap("""
                auth login {
                 post "u" {}
                 header a = "b"
                 for "https://files.example.org"
                 for "${other}"
                }""")).headers().getFirst();
        assertEquals(List.of("\"https://files.example.org\"", "\"${other}\""), forOrigins.origins().stream()
                .map(origin -> written(origin.origin())).toList());

        // a login from a journey, with no block, and with the origins of its block
        AuthFrom from = (AuthFrom) specification(wrap("auth bank from login")).headers().getFirst();
        assertEquals("bank", from.name().text());
        assertEquals("login", from.journey().text());
        assertEquals(List.of(), from.origins());
        assertNull(from.close());
        AuthFrom fromWithOrigins = (AuthFrom) specification(wrap("""
                auth bank from login {
                 for "https://api.example.org"
                }""")).headers().getFirst();
        assertEquals(List.of("\"https://api.example.org\""), fromWithOrigins.origins().stream()
                .map(origin -> written(origin.origin())).toList());
        assertNotNull(fromWithOrigins.close());
    }

    @Test
    void loginRequest() {
        Auth auth = (Auth) specification(wrap("""
                auth login {
                 delete "d" {}
                 post "${url}/token" {
                  header accept = "a"
                  auth other
                  body form "x"
                  retry while 404 every 1s
                  accept 200
                  next token = jq '.access_token'
                  expires after jq '.expires_in' seconds
                  next other = body
                 }
                 header Authorization = "Bearer ${token}"
                }
                get f "u" {}""")).headers().getFirst();
        AuthRequest smallest = auth.requests().getFirst();
        assertEquals(Method.DELETE, smallest.method());
        assertEquals("\"d\"", written(smallest.url()));
        assertEquals(List.of(), smallest.lines());
        assertEquals(List.of(), smallest.steps());
        AuthRequest full = auth.requests().get(1);
        assertEquals(5, full.lines().size());
        assertEquals("other", assertInstanceOf(RequestAuth.class, full.lines().get(1)).name().text());
        assertInstanceOf(Body.class, full.lines().get(2));
        assertEquals(3, full.steps().size());
    }

    @Test
    void loginStep() {
        AuthRequest request = ((Auth) specification(wrap("""
                auth login {
                 post "u" {
                  next token = jq '.t'
                  expires after jq '.e' | jq '. - 10' seconds
                 }
                 header Authorization = "Bearer ${token}"
                }""")).headers().getFirst()).requests().getFirst();
        assertEquals("token", assertInstanceOf(Next.class, request.steps().get(0)).name().text());
        Expires expires = assertInstanceOf(Expires.class, request.steps().get(1));
        assertEquals(2, expires.seconds().terms().size());
    }

    @Test
    void oauthLine() {
        OAuth smallest = (OAuth) specification(wrap("""
                auth id oauth {
                 issuer "https://i.example/"
                 grant jwt bearer
                }""")).headers().getFirst();
        assertEquals("id", smallest.name().text());
        assertEquals(2, smallest.lines().size());

        OAuth oauth = (OAuth) specification(wrap("""
                auth maskinporten oauth {
                 issuer "https://test.maskinporten.no/"
                 client id setting 'client'
                 client certificate "b"
                 grant jwt bearer
                 scope "s"
                 resource "https://api.example/"
                 resource "https://other.example/"
                 claim consumer_org = "999999999"
                 for "https://files.example"
                }""")).headers().getFirst();
        var lines = oauth.lines();
        assertEquals("\"https://test.maskinporten.no/\"", written(assertInstanceOf(Issuer.class, lines.get(0)).value()));
        assertEquals("setting 'client'", written(assertInstanceOf(ClientId.class, lines.get(1)).value()));
        assertEquals("\"b\"", assertInstanceOf(ClientProof.class, lines.get(2)).name().written());
        assertEquals(GrantKind.JWT_BEARER, assertInstanceOf(Grant.class, lines.get(3)).kind());
        assertEquals("\"s\"", written(assertInstanceOf(Scope.class, lines.get(4)).value()));
        assertEquals("\"https://api.example/\"", written(assertInstanceOf(Resource.class, lines.get(5)).value()));
        assertInstanceOf(Resource.class, lines.get(6));
        Claim claim = assertInstanceOf(Claim.class, lines.get(7));
        assertEquals("consumer_org", claim.name().text());
        assertEquals("\"999999999\"", written(claim.value()));
        assertEquals("\"https://files.example\"", written(assertInstanceOf(LoginOrigin.class, lines.get(8)).origin()));
    }

    @Test
    void function() {
        var functions = specification(wrap("get f \"u\" {}\nfeed p \"u\" { start a = 1 next a = body }")).functions();
        assertInstanceOf(Request.class, functions.get(0));
        assertInstanceOf(Feed.class, functions.get(1));
        assertInstanceOf(Crawl.class, specification(crawlText("within \"/\"\nsitemaps from robots")).functions()
                .getFirst());
    }

    @Test
    void request() {
        Request smallest = request("");
        assertEquals("f", smallest.name().text());
        assertEquals(URL, written(smallest.url()));
        assertEquals(List.of(), smallest.lines());
        assertEquals(List.of(), smallest.steps());

        Request callUrl = (Request) specification(wrap("get f sign.url(base, '/u') {}")).functions().getFirst();
        assertEquals("sign.url(base, '/u')", written(callUrl.url()));

        Request full = request("header a = \"b\"\nretry while 404 every 1s\nprocess \"p\"\nstore x");
        assertEquals(2, full.lines().size());
        assertEquals(2, full.steps().size());
    }

    @Test
    void method() {
        var functions = specification(wrap("get a \"u\" {}\npost b \"u\" {}\nput c \"u\" {}\ndelete d \"u\" {}"))
                .functions();
        List<Method> methods = functions.stream().map(function -> ((Request) function).method()).toList();
        assertEquals(List.of(Method.GET, Method.POST, Method.PUT, Method.DELETE), methods);
    }

    @Test
    void requestLine() {
        List<RequestLine> lines = request("""
                header a = "${b}"
                body form "f"
                retry while 404 every 15s
                accept 200
                auth login""").lines();
        assertEquals("a", assertInstanceOf(HeaderLine.class, lines.get(0)).name().text());
        assertEquals("login", assertInstanceOf(RequestAuth.class, lines.get(4)).name().text());
        Body form = assertInstanceOf(Body.class, lines.get(1));
        assertEquals(BodyEncoding.FORM, form.encoding());
        assertEquals(BodyEncoding.TEXT, assertInstanceOf(Body.class, request("body text \"${t}\"").lines()
                .getFirst()).encoding());
        Body called = assertInstanceOf(Body.class, request("body form sign.grant('x')").lines().getFirst());
        assertEquals("sign.grant('x')", written(called.value()));
        List<RequestLine> parts = request("""
                part p = "v"
                part q file "f.txt" = "${v}" charset "UTF-8\"""").lines();
        Part smallest = assertInstanceOf(Part.class, parts.get(0));
        assertNull(smallest.file());
        assertNull(smallest.charset());
        Part full = assertInstanceOf(Part.class, parts.get(1));
        assertEquals("\"f.txt\"", written(full.file()));
        assertEquals("\"${v}\"", written(full.value()));
        assertEquals("\"UTF-8\"", full.charset().written());
        Retry retry = assertInstanceOf(Retry.class, lines.get(2));
        assertEquals(404, retry.status().value());
        assertEquals(15, retry.every().amount());
        assertEquals("s", retry.every().unit());
        assertInstanceOf(Accept.class, lines.get(3));
    }

    @Test
    void codes() {
        List<RequestLine> lines = request("""
                accept 200
                accept 200, 404, 500
                accept 404 when xpath '/e' is "A"
                accept 410, 412 when jq '.c' is "B", "C", "D\"""").lines();
        Accept one = (Accept) lines.get(0);
        assertEquals(1, one.codes().size());
        assertNull(one.when());
        assertEquals(List.of(), one.values());
        assertEquals(3, ((Accept) lines.get(1)).codes().size());
        Accept when = (Accept) lines.get(2);
        assertNotNull(when.when());
        assertEquals(List.of("\"A\""), when.values().stream().map(StringLiteral::written).toList());
        assertEquals(3, ((Accept) lines.get(3)).values().size());
    }

    @Test
    void code() {
        List<Code> codes = ((Accept) request("accept 200, 200..206").lines().getFirst()).codes();
        assertEquals(200, codes.get(0).from().value());
        assertNull(codes.get(0).to());
        assertEquals(200, codes.get(1).from().value());
        assertEquals(206, codes.get(1).to().value());
    }

    @Test
    void feed() {
        Feed smallest = feed("start a = 1\nnext a = body");
        assertEquals("p", smallest.name().text());
        assertEquals(URL, written(smallest.url()));
        assertEquals(List.of(), smallest.lines());
        assertEquals(List.of(), smallest.steps());
        assertEquals(2, smallest.paging().size());

        Feed full = feed("""
                header a = "b"
                auth login
                retry while 404 every 1s
                accept 200
                start a = 1
                items body key body {}
                call f()
                next a = jq '.next'
                stop when jq '.page' >= jq '.pages'""");
        assertEquals(4, full.lines().size());
        assertEquals(2, full.steps().size());
        assertInstanceOf(Start.class, full.paging().get(0));
        assertInstanceOf(Next.class, full.paging().get(1));
        assertInstanceOf(Stop.class, full.paging().get(2));
    }

    @Test
    void start() {
        Start value = (Start) feed("start page = 1\nnext page = body").paging().getFirst();
        assertEquals("page", value.name().text());
        assertEquals("1", written(value.value()));
        assertNull(value.url());
        assertNull(value.query());

        Start request = (Start) feed("start id = get \"u\" jq '.id'\nnext id = body").paging().getFirst();
        assertNull(request.value());
        assertEquals(URL, written(request.url()));
        assertEquals(1, request.query().terms().size());
    }

    @Test
    void stop() {
        Stop stop = (Stop) feed("start a = 1\nnext a = body\nstop when jq '.page' >= jq '.pages' | jq '. - 1'")
                .paging().get(2);
        assertEquals(1, stop.left().terms().size());
        assertEquals(Comparison.GREATER_OR_EQUAL, stop.comparison());
        assertEquals(2, stop.right().terms().size());
    }

    @Test
    void comparison() {
        List<Comparison> signs = new ArrayList<>();
        for (String sign : List.of("=", "!=", "<", "<=", ">", ">=")) {
            signs.add(((Stop) feed("start a = 1\nnext a = body\nstop when body " + sign + " body").paging().get(2))
                    .comparison());
        }
        assertEquals(List.of(Comparison.EQUAL, Comparison.NOT_EQUAL, Comparison.LESS, Comparison.LESS_OR_EQUAL,
                Comparison.GREATER, Comparison.GREATER_OR_EQUAL), signs);
    }

    @Test
    void step() {
        List<Step> steps = steps("""
                call f()
                items body key body {}
                each jq '.a' {}
                store x
                process "p\"""");
        assertInstanceOf(Call.class, steps.get(0));
        assertInstanceOf(Items.class, steps.get(1));
        assertInstanceOf(Each.class, steps.get(2));
        assertInstanceOf(Store.class, steps.get(3));
        assertInstanceOf(Process.class, steps.get(4));
    }

    @Test
    void call() {
        List<Step> steps = steps("""
                call f()
                call g(a = body)
                call h(a = body, b = jq '.b', c = c)
                call i(x)
                call j(x, y = body, z)""");
        Call smallest = (Call) steps.get(0);
        assertEquals("f", smallest.function().text());
        assertEquals(List.of(), smallest.arguments());
        assertEquals(1, ((Call) steps.get(1)).arguments().size());
        assertEquals(3, ((Call) steps.get(2)).arguments().size());
        assertNull(((Call) steps.get(3)).arguments().getFirst().query());
        assertEquals(3, ((Call) steps.get(4)).arguments().size());
    }

    @Test
    void argument() {
        Call call = (Call) steps("call f(accessToken = jq '.access_token')").getFirst();
        var argument = call.arguments().getFirst();
        assertEquals("accessToken", argument.name().text());
        assertEquals(1, argument.query().terms().size());

        var bare = ((Call) steps("call f(folderId)").getFirst()).arguments().getFirst();
        assertEquals("folderId", bare.name().text());
        assertNull(bare.query());
    }

    @Test
    void items() {
        Items smallest = (Items) steps("items json-items key jq '.id' {}").getFirst();
        assertInstanceOf(JsonItemsTerm.class, smallest.split().terms().getFirst());
        assertInstanceOf(LanguageTerm.class, smallest.key().terms().getFirst());
        assertEquals(List.of(), smallest.variables());
        assertEquals(List.of(), smallest.steps());

        Items full = (Items) steps("""
                items jq '.a[]' key jq '.id' | regex '[0-9]+' {
                 var a = jq '.a'
                 var b = body
                 store entry
                }""").getFirst();
        assertEquals(2, full.key().terms().size());
        assertEquals(List.of("a", "b"), full.variables().stream().map(variable -> variable.name().text()).toList());
        assertEquals(1, full.steps().size());
    }

    @Test
    void each() {
        Each smallest = (Each) steps("each jq '.data[]' {}").getFirst();
        assertEquals(List.of(), smallest.steps());
        Each full = (Each) steps("each jq '.data[]' {\n store x\n call f()\n}").getFirst();
        assertEquals(2, full.steps().size());
    }

    @Test
    void store() {
        List<Step> steps = steps("""
                store entry
                store "file-${id}"
                store "${key}"
                store entry with {}
                store entry with {
                 a = "${a}"
                 b = "b"
                }""");
        Store name = (Store) steps.get(0);
        assertEquals("entry", name.name().text());
        assertNull(name.value());
        assertNull(name.state());
        Store string = (Store) steps.get(1);
        assertNull(string.name());
        assertEquals("\"file-${id}\"", written(string.value()));
        assertEquals("\"${key}\"", written(((Store) steps.get(2)).value()));
        assertEquals(List.of(), ((Store) steps.get(3)).state().entries());
        var entries = ((Store) steps.get(4)).state().entries();
        assertEquals(List.of("a", "b"), entries.stream().map(entry -> entry.name().text()).toList());
        assertEquals("\"${a}\"", written(entries.getFirst().value()));
    }

    @Test
    void next() {
        Next next = (Next) feed("start nextPage = 1\nnext nextPage = jq '.page' + 1").paging().get(1);
        assertEquals("nextPage", next.name().text());
        assertEquals(1, next.query().terms().size());
        assertFalse(next.offset().minus());
        assertEquals(1, next.offset().amount().value());
        Next back = (Next) feed("start p = 1\nnext p = p - 2").paging().get(1);
        assertTrue(back.offset().minus());
        assertEquals("p", assertInstanceOf(NameTerm.class, back.query().terms().getFirst()).name().text());
        assertNull(((Next) feed("start p = 1\nnext p = body").paging().get(1)).offset());
    }

    @Test
    void process() {
        List<Step> steps = steps("process \"p\"\nprocess \"q\" yields a\nprocess \"r\" yields a, b");
        assertEquals("\"p\"", ((Process) steps.get(0)).processor().written());
        assertEquals(List.of(), ((Process) steps.get(0)).yields());
        assertEquals(List.of("a"), names(((Process) steps.get(1)).yields()));
        assertEquals(List.of("a", "b"), names(((Process) steps.get(2)).yields()));
    }

    @Test
    void query() {
        Query one = nextQuery("jq '.a'");
        assertEquals(1, one.terms().size());
        Query three = nextQuery("xpath '/a' | regex '[0-9]+' | jq '.'");
        assertEquals(3, three.terms().size());
        assertInstanceOf(LanguageTerm.class, three.terms().get(2));
    }

    @Test
    void term() {
        Query query = nextQuery("jq '.a' | jq '.b' with { b } | body | json-items | xml-items");
        List<Term> terms = query.terms();
        LanguageTerm language = assertInstanceOf(LanguageTerm.class, terms.get(0));
        assertEquals("jq", language.language().text());
        assertEquals(".a", language.text().text());
        assertEquals(List.of(), language.bindings());
        LanguageTerm bound = assertInstanceOf(LanguageTerm.class, terms.get(1));
        assertEquals(1, bound.bindings().size());
        assertInstanceOf(BodyTerm.class, terms.get(2));
        assertInstanceOf(JsonItemsTerm.class, terms.get(3));
        assertInstanceOf(XmlItemsTerm.class, terms.get(4));
        NameTerm name = assertInstanceOf(NameTerm.class, nextQuery("cursor").terms().getFirst());
        assertEquals("cursor", name.name().text());
        Stop stop = (Stop) feed("start a = 1\nnext a = body\nstop when jq '.n' = 0").paging().get(2);
        LiteralTerm zero = assertInstanceOf(LiteralTerm.class, stop.right().terms().getFirst());
        assertEquals(0, assertInstanceOf(IntegerLiteral.class, zero.value()).value());
        Stop done = (Stop) feed("start a = 1\nnext a = body\nstop when jq '.done' = true").paging().get(2);
        assertInstanceOf(BooleanLiteral.class, ((LiteralTerm) done.right().terms().getFirst()).value());
    }

    @Test
    void binding() {
        LanguageTerm term = (LanguageTerm) nextQuery("jq '.[$a, $b]' with { a, b = other }").terms().getFirst();
        List<Binding> bindings = term.bindings();
        assertEquals("a", bindings.get(0).name().text());
        assertNull(bindings.get(0).variable());
        assertEquals("b", bindings.get(1).name().text());
        assertEquals("other", bindings.get(1).variable().text());
    }

    @Test
    void value() {
        List<Parameter> vars = specification(wrap("""
                parameter a = "text ${x} \\" end"
                parameter b = setting 'x.y'
                parameter c = 5
                parameter d = -1
                parameter e = true
                parameter f = false""")).headers().stream()
                .filter(Parameter.class::isInstance).map(Parameter.class::cast).toList();
        StringLiteral string = assertInstanceOf(StringLiteral.class, vars.get(0).value());
        assertEquals(3, string.parts().size());
        assertInstanceOf(SettingValue.class, vars.get(1).value());
        assertInstanceOf(CallValue.class, specification(wrap("parameter c = sign.hmac()")).headers().stream()
                .filter(Parameter.class::isInstance).map(Parameter.class::cast).toList().getFirst().value());
        assertEquals(5, assertInstanceOf(IntegerLiteral.class, vars.get(2).value()).value());
        assertEquals(-1, assertInstanceOf(IntegerLiteral.class, vars.get(3).value()).value());
        assertTrue(assertInstanceOf(BooleanLiteral.class, vars.get(4).value()).value());
        assertFalse(assertInstanceOf(BooleanLiteral.class, vars.get(5).value()).value());
        assertEquals("-1", written(vars.get(3).value()));
        assertEquals("false", written(vars.get(5).value()));
    }

    @Test
    void setting() {
        SettingValue setting = assertInstanceOf(SettingValue.class, specification(wrap("parameter b = setting 'x.y'"))
                .headers().stream().filter(Parameter.class::isInstance).map(Parameter.class::cast).toList().getFirst()
                .value());
        assertEquals("x.y", setting.name().text());
    }

    // secret '...' is a value: the name of a secret of the worker's secrets provider
    @Test
    void secret() {
        SecretValue secret = assertInstanceOf(SecretValue.class, specification(wrap("parameter b = secret 'x.y'"))
                .headers().stream().filter(Parameter.class::isInstance).map(Parameter.class::cast).toList().getFirst()
                .value());
        assertEquals("x.y", secret.name().text());
    }

    // each proof of the client, and the client credentials grant
    @Test
    void oauthClientProofsAndGrants() {
        for (ProofKind kind : ProofKind.values()) {
            OAuth oauth = (OAuth) specification(wrap("auth id oauth {\n issuer \"https://i.example/\"\n client id"
                    + " \"c\"\n client " + kind.word() + " \"n\"\n grant client credentials\n}")).headers().getFirst();
            ClientProof proof = assertInstanceOf(ClientProof.class, oauth.lines().get(2));
            assertEquals(kind, proof.kind());
            assertEquals("\"n\"", proof.name().written());
            assertEquals(GrantKind.CLIENT_CREDENTIALS, assertInstanceOf(Grant.class, oauth.lines().get(3)).kind());
        }
    }

    // the refresh token grant names its secret; bind dpop or tls; profile fapi 2, the one profile at its one version;
    // bind and profile once each, after what the grant asks for
    @Test
    void oauthRefreshTokenBindingAndProfile() {
        OAuth oauth = (OAuth) specification(wrap("""
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client key "k"
                 grant refresh token "bank-refresh"
                 scope "s"
                 bind dpop
                 profile fapi 2
                }""")).headers().getFirst();
        Grant grant = assertInstanceOf(Grant.class, oauth.lines().get(3));
        assertEquals(GrantKind.REFRESH_TOKEN, grant.kind());
        assertEquals("\"bank-refresh\"", grant.refreshToken().written());
        assertEquals("dpop", assertInstanceOf(io.descoped.dc.dsl.auth.Bind.class, oauth.lines().get(5)).kind());
        io.descoped.dc.dsl.auth.Profile profile = assertInstanceOf(io.descoped.dc.dsl.auth.Profile.class,
                oauth.lines().get(6));
        assertEquals(List.of("fapi", 2L), List.of(profile.name(), profile.version()));
        OAuth tls = (OAuth) specification(wrap("""
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client tls "b"
                 grant client credentials
                 bind tls
                }""")).headers().getFirst();
        assertEquals("tls", assertInstanceOf(io.descoped.dc.dsl.auth.Bind.class, tls.lines().get(4)).kind());

        String head = """
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client key "k"
                 grant client credentials
                """;
        // the mistake is at the word that is wrong: the version, the binding, the second bind, the missing name
        assertEquals(List.of("8:17 " + SyntaxCodes.EXPECTED), mistakes(wrap(head + " profile fapi 1\n}")));
        assertEquals(List.of("8:9 " + SyntaxCodes.EXPECTED), mistakes(wrap(head + " bind bearer\n}")));
        assertEquals(List.of("9:4 " + SyntaxCodes.REPEATED), mistakes(wrap(head + " bind dpop\n bind tls\n}")));
        assertEquals(List.of("8:3 " + SyntaxCodes.EXPECTED), mistakes(wrap("""
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client key "k"
                 grant refresh token
                }""")));
    }

    // audience token endpoint: beside the grant, before or after it, once, before what the grant asks for, and only
    // those two words
    @Test
    void oauthAudience() {
        String head = """
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                 client certificate "b"
                """;
        for (String lines : List.of(" audience token endpoint\n grant client credentials\n",
                " grant client credentials\n audience token endpoint\n")) {
            OAuth oauth = (OAuth) specification(wrap(head + lines + " scope \"s\"\n}")).headers().getFirst();
            assertEquals(1, oauth.lines().stream().filter(io.descoped.dc.dsl.auth.Audience.class::isInstance)
                    .count(), lines);
        }
        String granted = head + " grant client credentials\n";
        assertEquals(List.of("8:13 " + SyntaxCodes.EXPECTED), mistakes(wrap(granted + " audience issuer\n}")));
        assertEquals(List.of("9:3 " + SyntaxCodes.EXPECTED), mistakes(wrap(granted + " audience token\n}")));
        assertEquals(List.of("9:4 " + SyntaxCodes.REPEATED), mistakes(wrap(granted
                + " audience token endpoint\n audience token endpoint\n}")));
        assertEquals(List.of("9:4 " + SyntaxCodes.OUT_OF_ORDER), mistakes(wrap(granted
                + " scope \"s\"\n audience token endpoint\n}")));
    }

    // a call of a function: its provider, its function and its arguments
    @Test
    void functionCall() {
        CallValue call = callValue("sign.hmac()");
        assertEquals("sign", call.provider().text());
        assertEquals("hmac", call.function().text());
        assertEquals(List.of(), call.arguments());
        assertEquals(2, callValue("sign.hmac(a, b)").arguments().size());
    }

    // an argument of a call is a name, a raw literal, a whole number, true, false or a setting
    @Test
    void callArgument() {
        CallValue call = callValue("sign.hmac(a, 'b', -2, true, setting 'k')");
        assertEquals(5, call.arguments().size());
        assertInstanceOf(Name.class, call.arguments().get(0));
        assertInstanceOf(RawLiteral.class, call.arguments().get(1));
        assertEquals(-2, assertInstanceOf(IntegerLiteral.class, call.arguments().get(2)).value());
        assertInstanceOf(BooleanLiteral.class, call.arguments().get(3));
        assertInstanceOf(SettingValue.class, call.arguments().get(4));
    }

    private static CallValue callValue(String call) {
        return assertInstanceOf(CallValue.class, specification(wrap("parameter c = " + call)).headers().stream()
                .filter(Parameter.class::isInstance).map(Parameter.class::cast).toList().getFirst().value());
    }

    // a number and a boolean are values wherever a value is taken: a header, a line of a login, a body
    @Test
    void aNumberAndABooleanAreValuesWhereverAValueIsTaken() {
        Specification specification = specification(wrap("""
                source "u" {
                 header X-Page-Size = 20
                }
                auth id oauth {
                 issuer "https://i.example/"
                 grant jwt bearer
                 scope 30
                 claim admin = false
                }
                post f "u" {
                 body text 42
                 store entry with {
                  count = -7
                  done = true
                 }
                }"""));
        assertEquals("20", written(((HeaderLine) ((Source) specification.headers().get(0)).lines().getFirst())
                .value()));
        OAuth oauth = (OAuth) specification.headers().get(1);
        assertEquals(30, assertInstanceOf(IntegerLiteral.class, ((Scope) oauth.lines().get(2)).value()).value());
        assertEquals("false", written(((Claim) oauth.lines().get(3)).value()));
        Request request = (Request) specification.functions().getFirst();
        assertEquals("42", written(((Body) request.lines().getFirst()).value()));
        var entries = ((Store) request.steps().getFirst()).state().entries();
        assertEquals(List.of("-7", "true"), entries.stream().map(entry -> written(entry.value())).toList());
    }

    // in a store, true and false are booleans, the content keys true and false; any other word is a name
    @Test
    void aStoreOfTrueOrFalseHasABooleanAsItsKey() {
        List<Step> steps = steps("store true\nstore false\nstore truth");
        assertTrue(assertInstanceOf(BooleanLiteral.class, ((Store) steps.get(0)).value()).value());
        assertNull(((Store) steps.get(0)).name());
        assertFalse(assertInstanceOf(BooleanLiteral.class, ((Store) steps.get(1)).value()).value());
        assertEquals("truth", ((Store) steps.get(2)).name().text());
    }

    @Test
    void dataName() {
        Specification specification = specification(wrap("""
                source "u" {
                 header "X-Api.Version" = "1"
                }
                auth id oauth {
                 issuer "https://i.example/"
                 grant jwt bearer
                 claim "https://example.org/role" = "r"
                }
                post f "u" {
                 header accept = "a"
                 part "file[]" file "a.txt" = "x"
                 store entry with {
                  "a b" = "v"
                  get = "g"
                 }
                }"""));
        assertEquals("\"X-Api.Version\"", ((HeaderLine) ((Source) specification.headers().get(0)).lines().getFirst())
                .name().written());
        Claim claim = (Claim) ((OAuth) specification.headers().get(1)).lines().get(2);
        assertEquals("https://example.org/role", claim.name().text());
        Request request = (Request) specification.functions().getFirst();
        assertEquals("accept", ((HeaderLine) request.lines().get(0)).name().written());
        assertEquals("file[]", ((Part) request.lines().get(1)).name().text());
        Store store = (Store) request.steps().getFirst();
        assertEquals(List.of("\"a b\"", "get"), store.state().entries().stream().map(entry -> entry.name().written())
                .toList());
    }

    // ---- the crawl

    @Test
    void crawl() {
        Crawl smallest = crawl("within \"/\"\nsitemaps from robots");
        assertEquals("site", smallest.name().text());
        assertEquals("\"/\"", written(smallest.url()));
        assertEquals(2, smallest.lines().size());

        Crawl full = crawl("""
                auth login
                within "/" except "/logg-inn", "/sok"
                within "https://filer.example.no/"
                sitemaps from robots, "/sitemap-extra.xml"
                keep html, pdf, docx, xlsx
                pages at most 5000
                revisit after 7 days
                robots allow "/data/"
                robots allow "/open/\"""");
        assertEquals(List.of(RequestAuth.class, Within.class, Within.class, Sitemaps.class, Keep.class, Pages.class,
                Revisit.class, RobotsAllow.class, RobotsAllow.class), full.lines().stream().map(Object::getClass).toList());
        Crawl parameter = (Crawl) specification("""
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  parameter start = "https://example.org/"
                  crawl site "${start}" {
                    within "${start}"
                    sitemaps from "${start}sitemap.xml"
                  }
                }""").functions().getFirst();
        assertEquals("\"${start}\"", written(parameter.url()));
    }

    @Test
    void crawlLine() {
        List<?> lines = crawl("""
                auth login
                within "/" except "/a", "/b"
                within "https://other.example.org/"
                sitemaps from robots
                keep html
                pages at most 10
                revisit after 30 days
                robots allow "/data/\"""").lines();
        assertEquals("login", assertInstanceOf(RequestAuth.class, lines.get(0)).name().text());
        Within except = assertInstanceOf(Within.class, lines.get(1));
        assertEquals("\"/\"", written(except.prefix()));
        assertEquals(List.of("\"/a\"", "\"/b\""), except.except().stream().map(GrammarTest::written).toList());
        Within whole = assertInstanceOf(Within.class, lines.get(2));
        assertEquals("\"https://other.example.org/\"", written(whole.prefix()));
        assertEquals(List.of(), whole.except());
        assertInstanceOf(Sitemaps.class, lines.get(3));
        assertEquals(List.of("html"), names(assertInstanceOf(Keep.class, lines.get(4)).kinds()));
        assertEquals(10, assertInstanceOf(Pages.class, lines.get(5)).most().value());
        assertEquals(30, assertInstanceOf(Revisit.class, lines.get(6)).days().value());
        assertEquals("\"/data/\"", written(assertInstanceOf(RobotsAllow.class, lines.get(7)).prefix()));

        Keep kinds = (Keep) crawl("within \"/\"\nsitemaps from robots\nkeep html, pdf, docx").lines().get(2);
        assertEquals(List.of("html", "pdf", "docx"), names(kinds.kinds()));
    }

    // follow links to a depth, in the regions a query of css matches or in the whole page; the query needs its
    // language on the uses line
    @Test
    void follow() {
        Crawl crawl = (Crawl) specification(crawlText("""
                within "/"
                follow links in css 'main, nav' to depth 3""")
                .replace("auth 1", "auth 1, css 1")).functions().getFirst();
        FollowLinks follow = assertInstanceOf(FollowLinks.class, crawl.lines().get(1));
        assertEquals(3, follow.depth().value());
        LanguageTerm region = assertInstanceOf(LanguageTerm.class, follow.region().terms().getFirst());
        assertEquals("css", region.language().text());
        FollowLinks whole = (FollowLinks) crawl("within \"/\"\nsitemaps from robots\nfollow links to depth 1")
                .lines().get(2);
        assertNull(whole.region());
        assertEquals(1, whole.depth().value());
        assertEquals(List.of("7:21 " + SpecCodes.NOT_IN_USES), mistakes(crawlText("""
                within "/"
                follow links in css 'main' to depth 2""")));
    }

    @Test
    void sitemap() {
        Crawl crawl = (Crawl) specification(crawlText("""
                within "/"
                sitemaps from robots, "/sitemap.xml", setting 'sitemap', robots.url('x')""")
                .replace("auth 1", "auth 1, robots 1")).functions().getFirst();
        Sitemaps sitemaps = (Sitemaps) crawl.lines().get(1);
        List<SitemapSource> sources = sitemaps.sources();
        assertEquals(4, sources.size());
        assertInstanceOf(RobotsSitemaps.class, sources.get(0));
        assertEquals("\"/sitemap.xml\"", written(assertInstanceOf(SitemapUrl.class, sources.get(1)).url()));
        assertEquals("setting 'sitemap'", written(assertInstanceOf(SitemapUrl.class, sources.get(2)).url()));
        // robots and a '.' is a call of a function of a provider named robots, not the sitemaps of robots.txt
        assertEquals("robots.url('x')", written(assertInstanceOf(SitemapUrl.class, sources.get(3)).url()));
    }

    // a crawl must have a within and a source of URLs (sitemaps, follow or both), and its lines stand in the order of
    // its sections
    @Test
    void aCrawlHoldsItsScopeItsSitemapsAndTheOrderOfItsLines() {
        assertEquals(List.of("5:3 " + SyntaxCodes.MISSING), mistakes(crawlText("keep html")));
        assertEquals(List.of("7:5 " + SyntaxCodes.OUT_OF_ORDER), mistakes(crawlText("""
                sitemaps from robots
                within "/"
                keep html""")));
        assertEquals(List.of("8:5 " + SyntaxCodes.REPEATED), mistakes(crawlText("""
                within "/"
                sitemaps from robots
                sitemaps from "/sitemap.xml\"""")));
        assertEquals(List.of(), mistakes(crawlText("""
                within "/"
                sitemaps from robots
                follow links to depth 2""")));
        assertEquals(List.of(), mistakes(crawlText("""
                within "/"
                follow links to depth 2""")));
        assertEquals(List.of("8:5 " + SyntaxCodes.REPEATED), mistakes(crawlText("""
                within "/"
                follow links to depth 2
                follow links to depth 3""")));
        assertEquals(List.of("7:21 " + SyntaxCodes.EXPECTED), mistakes(crawlText("""
                within "/"
                follow links to dept 2""")));
        assertEquals(List.of("7:5 " + SyntaxCodes.EXPECTED), mistakes(crawlText("""
                within "/" except
                sitemaps from robots""")));
    }

    private static Crawl crawl(String lines) {
        return (Crawl) specification(crawlText(lines)).functions().getFirst();
    }

    // a specification of one crawl, with its lines
    private static String crawlText(String lines) {
        StringBuilder text = new StringBuilder("""
                specification S "s" {
                  uses api 1, crawl 1, auth 1
                  topic "t"
                  source "https://www.example.org"
                  crawl site "/" {
                """);
        lines.lines().forEach(line -> text.append("    ").append(line).append('\n'));
        return text.append("  }\n}\n").toString();
    }

    // ---- what the grammar holds of a block's lines

    // a line that stands once in its block is a mistake the second time, reported at the second and read all the
    // same; a step, and so a block of steps, may stand any number of times
    @Test
    void aLineThatStandsOnceIsRepeatedTheSecondTimeAndAStepMayRepeat() {
        String retries = wrap("""
                get f "u" {
                  retry while 404 every 1s
                  retry while 500 every 2s
                  items body key body {}
                  items body key body {}
                }""");
        assertEquals(List.of("6:5 " + SyntaxCodes.REPEATED), mistakes(retries));
        Request request = (Request) SpecificationParser.parse("test.dc", retries).tree().specification().functions()
                .getFirst();
        assertEquals(2, request.lines().size());
        assertEquals(2, request.steps().size());
        String paging = wrap("""
                feed p "u" {
                  start a = 1
                  start b = 2
                  next a = body
                  next b = body
                }""");
        assertEquals(List.of("6:5 " + SyntaxCodes.REPEATED, "8:5 " + SyntaxCodes.REPEATED), mistakes(paging));
        Feed feed = (Feed) SpecificationParser.parse("test.dc", paging).tree().specification().functions().getFirst();
        assertEquals(4, feed.paging().size());
    }

    // a body and a part do not stand in one request; a line a block must have is reported at the block; a source's
    // headers come before its certificate
    @Test
    void aBlockHoldsWhichLinesStandTogetherWhichItMustHaveAndTheirOrder() {
        assertEquals(List.of("6:5 " + SyntaxCodes.EXCLUDED), mistakes(wrap("""
                post f "u" {
                  body text "b"
                  part p = "v"
                }""")));
        assertEquals(List.of("3:3 " + SyntaxCodes.MISSING), mistakes(wrap("""
                auth id oauth {
                 issuer "https://i.example/"
                 client id "c"
                }""")));
        assertEquals(List.of("6:4 " + SyntaxCodes.OUT_OF_ORDER), mistakes(wrap("""
                source "u" {
                 header accept = "application/json"
                 certificate "b"
                 header "X-Api.Version" = 2
                }""")));
    }

    // ---- the journey

    @Test
    void journey() {
        Journey smallest = journey("fetch with browser()");
        assertEquals("login", smallest.name().text());
        assertEquals("\"/logg-inn\"", written(smallest.url()));
        assertEquals(List.of(FetchWith.class), smallest.lines().stream().map(Object::getClass).toList());
        assertEquals(List.of(), smallest.steps());

        Journey full = journey("""
                fetch with browser(engine = 'chromium')
                type css '#ssn' from secret 'bank.ssn'
                click css 'button[type=submit]'
                wait for url "/oversikt" up to 2m
                items css '.account' key css '.number' {
                  store item
                }""");
        assertEquals(List.of(FetchWith.class, TypeSecret.class, Click.class, WaitFor.class), full.lines().stream()
                .map(Object::getClass).toList());
        assertEquals(List.of(Items.class), full.steps().stream().map(Object::getClass).toList());
    }

    @Test
    void journeyStep() {
        List<?> lines = journey("""
                fetch with browser()
                go to "/konto"
                type css '#ssn' from secret 'bank.ssn'
                click css 'button'
                select css '#lang' option "nb"
                wait for url "/oversikt" up to 2m
                wait for text "Velkommen" up to 30s
                wait for css '.account' up to 1m""").lines();
        assertEquals("\"/konto\"", written(assertInstanceOf(GoTo.class, lines.get(1)).url()));
        TypeSecret type = assertInstanceOf(TypeSecret.class, lines.get(2));
        assertEquals("'#ssn'", assertInstanceOf(LanguageTerm.class, type.target().terms().getFirst()).text()
                .written());
        assertEquals("'bank.ssn'", type.secret().name().written());
        assertInstanceOf(Click.class, lines.get(3));
        SelectOption select = assertInstanceOf(SelectOption.class, lines.get(4));
        assertEquals("\"nb\"", written(select.option()));
        WaitFor url = assertInstanceOf(WaitFor.class, lines.get(5));
        assertEquals(WaitKind.URL, url.kind());
        assertEquals("\"/oversikt\"", written(url.value()));
        assertEquals("2m", url.upTo().written());
        assertEquals(WaitKind.TEXT, assertInstanceOf(WaitFor.class, lines.get(6)).kind());
        WaitFor element = assertInstanceOf(WaitFor.class, lines.get(7));
        assertEquals(WaitKind.ELEMENT, element.kind());
        assertNull(element.value());
        assertNotNull(element.element());

        // a journey types a secret only, never a literal; its steps in the browser come before its steps on the page;
        // whether it has its fetcher is the reader's to say, since a journey by requests has none
        assertEquals(List.of("7:26 " + SyntaxCodes.EXPECTED), mistakes(journeyText("""
                fetch with browser()
                type css '#ssn' from "12345678901\"""")));
        assertEquals(List.of(), mistakes(journeyText("click css 'button'")));
        assertEquals(List.of("8:5 " + SyntaxCodes.OUT_OF_ORDER), mistakes(journeyText("""
                fetch with browser()
                items css '.a' key css '.b' {}
                click css 'button'""")));
    }

    @Test
    void journeyRequest() {
        String text = """
                specification S "s" {
                  uses api 1, journey 1, auth 1, jq 1
                  topic "t"
                  source "https://www.example.org"
                  journey job {
                    delete "/old" {}
                    post "/jobs?from=${from}" {
                      auth token
                      header accept = "application/json"
                      body text "{}"
                      accept 201
                      next jobId = jq '.id'
                    }
                    get "/jobs/${jobId}" {
                      next parts = jq '.parts' + 1
                      wait for jq '.status' = jq '"done"' every 5s up to 30m
                    }
                    call batches(jobId = jobId)
                  }
                }
                """;
        Journey journey = (Journey) specification(text).functions().getFirst();
        assertNull(journey.url());
        List<?> lines = journey.lines();
        assertEquals(List.of(JourneyRequest.class, JourneyRequest.class, JourneyRequest.class), lines.stream()
                .map(Object::getClass).toList());
        JourneyRequest smallest = assertInstanceOf(JourneyRequest.class, lines.getFirst());
        assertEquals(Method.DELETE, smallest.method());
        assertEquals(List.of(), smallest.lines());
        assertEquals(List.of(), smallest.steps());
        JourneyRequest create = assertInstanceOf(JourneyRequest.class, lines.get(1));
        assertEquals(Method.POST, create.method());
        assertEquals(4, create.lines().size());
        assertEquals("token", assertInstanceOf(RequestAuth.class, create.lines().getFirst()).name().text());
        assertEquals("jobId", assertInstanceOf(Next.class, create.steps().getFirst()).name().text());
        JourneyRequest status = assertInstanceOf(JourneyRequest.class, lines.get(2));
        assertEquals(2, status.steps().size());
        AnswerWait wait = assertInstanceOf(AnswerWait.class, status.steps().get(1));
        assertEquals("5s", wait.every().written());
        assertEquals("30m", wait.upTo().written());
        assertEquals(List.of(Call.class), journey.steps().stream().map(Object::getClass).toList());

        // the request lines come before the next and wait lines, a request has one wait at most, and a journey by
        // requests ends its requests before its steps
        assertEquals(List.of("12:7 " + SyntaxCodes.OUT_OF_ORDER), mistakes(text.replace(
                "accept 201\n      next jobId = jq '.id'", "next jobId = jq '.id'\n      accept 201")));
        assertEquals(List.of("19:5 " + SyntaxCodes.OUT_OF_ORDER), mistakes(text.replace(
                "call batches(jobId = jobId)\n", "call batches(jobId = jobId)\n    get \"/more\" {}\n")));
    }

    private static Journey journey(String lines) {
        return (Journey) specification(journeyText(lines)).functions().getFirst();
    }

    // a specification of one journey, with its lines
    private static String journeyText(String lines) {
        StringBuilder text = new StringBuilder("""
                specification S "s" {
                  uses api 1, journey 1, css 1, browser 1
                  topic "t"
                  source "https://www.example.org"
                  journey login "/logg-inn" {
                """);
        lines.lines().forEach(line -> text.append("    ").append(line).append('\n'));
        return text.append("  }\n}\n").toString();
    }

    // ---- no production is missing

    @Test
    void everyProductionOfTheGrammarHasATest() throws Exception {
        Set<String> productions = new TreeSet<>();
        try (Stream<Path> documents = Files.list(repository().resolve(LANGUAGE))) {
            for (Path document : documents.filter(file -> file.toString().endsWith(".md")).sorted().toList()) {
                String text = Files.readString(document);
                if (text.contains(GRAMMAR)) {
                    productions.addAll(productions(text));
                }
            }
        }
        assertEquals(53, productions.size(), productions::toString);
        Set<String> tests = Arrays.stream(GrammarTest.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Test.class) && !Modifier.isStatic(method.getModifiers()))
                .map(java.lang.reflect.Method::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> missing = new TreeSet<>(productions);
        missing.removeAll(tests);
        assertTrue(missing.isEmpty(), () -> "productions without a test: " + missing);
    }

    /** The production names of the grammar in a document, in camel case: {@code jwt-line} is {@code jwtLine}. */
    private static Set<String> productions(String document) {
        String block = document.split(GRAMMAR, 2)[1].split("```", 3)[1];
        // the block's first line is its fence's language, ebnf
        String grammar = block.substring(block.indexOf('\n') + 1);
        Matcher matcher = Pattern.compile("(?m)^([a-z][a-z-]*)\\s*(=|$)").matcher(grammar);
        Set<String> productions = new TreeSet<>();
        while (matcher.find()) {
            productions.add(camelCase(matcher.group(1)));
        }
        return productions;
    }

    private static String camelCase(String name) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : name.toCharArray()) {
            if (c == '-') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    // ---- the documents of the features: an example, then the grammar

    @Test
    void everyDocumentOfAFeatureOpensWithAnExampleAndThenItsGrammar() throws IOException {
        List<Path> documents = featureDocuments();
        assertTrue(documents.size() >= 12, () -> "the documents of the features were not found: " + documents);
        List<String> wrong = new ArrayList<>();
        for (Path document : documents) {
            String text = Files.readString(document);
            List<String> headings = headings(text);
            Path name = repository().relativize(document);
            if (headings.size() < 2 || !headings.get(0).equals(AN_EXAMPLE) || !headings.get(1).equals(GRAMMAR)) {
                wrong.add(name + " opens with " + headings.subList(0, Math.min(2, headings.size())));
            } else if (!text.split(AN_EXAMPLE + "\n", 2)[1].split(GRAMMAR + "\n", 2)[0].contains("```dc\n")) {
                wrong.add(name + " has no text under " + AN_EXAMPLE);
            }
        }
        assertTrue(wrong.isEmpty(), () -> "each document of a feature opens with " + AN_EXAMPLE + ", a text that uses "
                + "the feature, and then its " + GRAMMAR + ": " + wrong);
    }

    @Test
    void theGrammarOfAQueryLanguageAFetcherOrAConnectorWritesEachOfItsWords() throws IOException {
        Pattern kinds = Pattern.compile("(?m)^\\| Kind \\| ([a-z-]+) \\|$");
        int held = 0;
        for (Path document : featureDocuments()) {
            String text = Files.readString(document);
            Matcher kind = kinds.matcher(text);
            if (!kind.find() || !WORD_KINDS.contains(kind.group(1))) {
                continue;
            }
            Set<String> written = new TreeSet<>(written(text, "words"));
            if (text.contains(GENERATED + "takes -->")) {
                written.addAll(written(text, "takes"));
            }
            String block = text.split(GRAMMAR + "\n", 2)[1].split("```", 3)[1];
            List<String> alternatives = alternatives(block.substring(block.indexOf('\n') + 1));
            Set<String> missing = new TreeSet<>(written);
            alternatives.forEach(missing::remove);
            Set<String> unknown = alternatives.stream()
                    .filter(alternative -> alternative.startsWith("\"") && !written.contains(alternative))
                    .collect(Collectors.toCollection(TreeSet::new));
            Path name = repository().relativize(document);
            assertTrue(missing.isEmpty(), () -> name + ": words its grammar does not write as its tables do: "
                    + missing);
            assertTrue(unknown.isEmpty(), () -> name + ": alternatives that are no word of its tables: " + unknown);
            held++;
        }
        assertTrue(held >= 7, "the grammars of jq, xpath, regex, css, browser, sharepoint and lines were not all read");
    }

    // every document of a feature, one that holds its generated table "about": dc's own in docs/language, each
    // plug-in's in the docs of its module, and the plug-in template's
    private static List<Path> featureDocuments() throws IOException {
        Path root = repository();
        List<Path> folders = new ArrayList<>(List.of(root.resolve(LANGUAGE), root.resolve(TEMPLATE)));
        try (Stream<Path> plugins = Files.list(root.resolve("plugins"))) {
            plugins.map(plugin -> plugin.resolve("docs")).filter(Files::isDirectory).forEach(folders::add);
        }
        List<Path> documents = new ArrayList<>();
        for (Path folder : folders) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.filter(file -> file.toString().endsWith(".md")).toList()) {
                    if (Files.readString(file).contains(GENERATED + "about -->")) {
                        documents.add(file);
                    }
                }
            }
        }
        return documents.stream().sorted().toList();
    }

    // the headings of the second level of a document, outside its fenced blocks
    private static List<String> headings(String document) {
        List<String> headings = new ArrayList<>();
        boolean fenced = false;
        for (String line : document.lines().toList()) {
            if (line.startsWith("```")) {
                fenced = !fenced;
            } else if (!fenced && line.startsWith("## ")) {
                headings.add(line.strip());
            }
        }
        return headings;
    }

    // the column "Written" of a generated table of a document, each cell in the tokens of the grammar
    private static List<String> written(String document, String table) {
        String rows = document.split(GENERATED + table + " -->\n", 2)[1].split("<!-- end generated", 2)[0];
        List<String> lines = rows.lines().toList();
        List<String> header = cells(lines.getFirst());
        int column = header.indexOf("Written");
        assertTrue(column > 0, () -> "the table " + table + " has no column Written: " + header);
        List<String> written = new ArrayList<>();
        for (String row : lines.subList(2, lines.size())) {
            String cell = cells(row).get(column);
            written.add(String.join(" ", tokens(cell.substring(1, cell.length() - 1).replace("\\|", "|"))));
        }
        return written;
    }

    // the cells of a row of a table; a | escaped with a backslash stays in its cell
    private static List<String> cells(String row) {
        String[] cells = row.split("(?<!\\\\)\\|", -1);
        return Arrays.stream(cells, 1, cells.length - 1).map(String::strip).toList();
    }

    // the alternatives of the productions of a grammar, each in its tokens: "name = a | b ;" gives a and b
    private static List<String> alternatives(String grammar) {
        List<String> tokens = tokens(grammar);
        List<String> alternatives = new ArrayList<>();
        int at = 0;
        while (at < tokens.size()) {
            assertEquals("=", tokens.get(at + 1), () -> "a production is a name, = and its alternatives: " + grammar);
            at += 2;
            List<String> alternative = new ArrayList<>();
            int depth = 0;
            for (; depth > 0 || !tokens.get(at).equals(";"); at++) {
                String token = tokens.get(at);
                if (depth == 0 && token.equals("|")) {
                    alternatives.add(String.join(" ", alternative));
                    alternative.clear();
                } else {
                    depth += switch (token) {
                        case "(", "[", "{" -> 1;
                        case ")", "]", "}" -> -1;
                        default -> 0;
                    };
                    alternative.add(token);
                }
            }
            alternatives.add(String.join(" ", alternative));
            at++;
        }
        return alternatives;
    }

    // the tokens of a text in the notation of the grammar: a word or a sign in quotes, or a run of other characters
    private static List<String> tokens(String grammar) {
        Matcher token = Pattern.compile("\"[^\"]*\"|[^\\s\"]+").matcher(grammar);
        List<String> tokens = new ArrayList<>();
        while (token.find()) {
            tokens.add(token.group());
        }
        return tokens;
    }

    static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(CORE))) {
                return dir;
            }
        }
        throw new IllegalStateException(CORE + " not found above " + Path.of("").toAbsolutePath());
    }

    // ---- helpers

    // the lines in a specification: its topic after their headers, unless they have one, and a function unless they
    // have one
    private static String wrap(String body) {
        StringBuilder text = new StringBuilder("""
                specification S "s" {
                  uses api 1, auth 1, jq 1, xpath 1, regex 1, sign 1, hmac 1, files 1
                """);
        boolean topic = body.contains("topic ");
        for (String line : body.lines().toList()) {
            if (!topic && line.matches("(get|post|put|delete|feed) .*")) {
                text.append("  topic \"t\"\n");
                topic = true;
            }
            text.append("  ").append(line).append('\n');
        }
        if (!topic) {
            text.append("  topic \"t\"\n");
        }
        if (!body.contains("get ") && !body.contains("feed ")) {
            text.append("  get f \"u\" {}\n");
        }
        return text.append("}\n").toString();
    }

    private static Specification specification(String text) {
        return Texts.valid(text).tree().specification();
    }

    // each diagnostic of a text as line:column code
    private static List<String> mistakes(String text) {
        return SpecificationParser.parse("test.dc", text).diagnostics().stream()
                .map(diagnostic -> diagnostic.span().line() + ":" + diagnostic.span().column() + " "
                        + diagnostic.code())
                .toList();
    }

    private static Request request(String lines) {
        StringBuilder body = new StringBuilder("get f \"u\" {\n");
        lines.lines().forEach(line -> body.append("  ").append(line).append('\n'));
        return (Request) specification(wrap(body.append("}").toString())).functions().getFirst();
    }

    private static List<Step> steps(String lines) {
        return request(lines).steps();
    }

    private static Feed feed(String lines) {
        StringBuilder body = new StringBuilder("feed p \"u\" {\n");
        lines.lines().forEach(line -> body.append("  ").append(line).append('\n'));
        return (Feed) specification(wrap(body.append("}").toString())).functions().getFirst();
    }

    private static Query nextQuery(String query) {
        return ((Next) feed("start n = 1\nnext n = " + query).paging().get(1)).query();
    }

    private static String written(Value value) {
        return switch (value) {
            case StringLiteral string -> string.written();
            case SettingValue setting -> "setting " + setting.name().written();
            case SecretValue secret -> "secret " + secret.name().written();
            case CallValue call -> call.provider().written() + "." + call.function().written() + "("
                    + String.join(", ", call.arguments().stream().map(argument -> switch (argument) {
                        case Name name -> name.written();
                        case RawLiteral raw -> raw.written();
                        case IntegerLiteral number -> number.written();
                        case BooleanLiteral bool -> bool.written();
                        case SettingValue setting -> "setting " + setting.name().written();
                    }).toList()) + ")";
            case IntegerLiteral number -> number.written();
            case BooleanLiteral bool -> bool.written();
        };
    }

    private static List<String> names(List<Name> names) {
        List<String> texts = new ArrayList<>();
        names.forEach(name -> texts.add(name.text()));
        return texts;
    }
}
