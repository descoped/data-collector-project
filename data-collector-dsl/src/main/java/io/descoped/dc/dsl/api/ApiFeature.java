package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.SlotKind;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.language.WordBuilder;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.sign;
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The feature {@code api 1}: collecting from an API. The source, the functions (a request or a feed), the lines of a
 * request, a feed's paging, the steps (call, items, each, store, process), and the query: a pipeline of terms, of
 * which a query language gives one kind. The logins are the feature {@code auth}, which builds on this one.
 */
public final class ApiFeature {

    /**
     * The name of the feature.
     */
    public static final String NAME = "api";

    /**
     * The version of the feature.
     */
    public static final Version VERSION = Version.of(1);

    /**
     * The block of the source.
     */
    public static final String SOURCE = "source";

    /**
     * The block of a request function.
     */
    public static final String REQUEST = "request";

    /**
     * The block of a feed.
     */
    public static final String FEED = "feed";

    /**
     * The block of an {@code items} step.
     */
    public static final String ITEMS = "items";

    /**
     * The block of an {@code each} step.
     */
    public static final String EACH = "each";

    /**
     * The block of the state of a {@code store}.
     */
    public static final String WITH = "with";

    /**
     * The value of a carry line that is the time its pass started.
     */
    public static final String STARTED = "started";

    /**
     * The overlap a carried time takes off, after {@code started}.
     */
    public static final String MINUS = "minus";

    /**
     * The pattern of a carried time, after {@code started}.
     */
    public static final String AS = "as";

    /**
     * The zone of a carried time, after {@code started}.
     */
    public static final String IN = "in";

    /**
     * The place of a term of a query: a word in it starts a term.
     */
    public static final String QUERY = Language.QUERY;

    /**
     * The methods of a request.
     */
    public static final List<String> METHODS = List.of("get", "post", "put", "delete");

    /**
     * The word of a block of limits of a host, in the block of the source: <code>limits { ... }</code> for the host of
     * the source's URL, <code>limits for "https://files.example.no" { ... }</code> for another.
     */
    public static final String LIMITS = "limits";

    /**
     * The word of a cap of a host, in a block of limits: <code>at most 4 at once</code>, <code>at most 10 per
     * second</code>.
     */
    public static final String AT = "at";

    /**
     * The word of where the limiter starts a host, in a block of limits: <code>start with 1 at once</code>.
     */
    public static final String START = "start";

    /**
     * The word of a status a host says "slow down" with, in a block of limits: <code>busy when status 420</code>.
     */
    public static final String BUSY = "busy";

    /**
     * The word of what tells that a host blocked dc, in a block of limits: <code>blocked when status 451</code>,
     * <code>blocked when body under 2 KB</code>.
     */
    public static final String BLOCKED = "blocked";

    /**
     * The word of a budget of units of a host, in a block of limits: <code>budget 65000 per 1h fixed</code>; it opens
     * the block of what the source's answers say of the budget.
     */
    public static final String BUDGET = "budget";

    /**
     * The word of the cost of an attempt in units of the host's budgets, in a block of limits: <code>cost 2 for get
     * "/v1/pages/*"</code>.
     */
    public static final String COST = "cost";

    /**
     * The word of what the source says is left of a budget, in the block of a budget: <code>left from header
     * "X-RateLimit-Remaining"</code>.
     */
    public static final String LEFT = "left";

    /**
     * The word of when the source says a budget renews, in the block of a budget: <code>renews from header
     * "X-RateLimit-Reset" as epoch seconds</code>.
     */
    public static final String RENEWS = "renews";

    /**
     * The word of a signer: <code>signed by provider.signer(name = argument, ...)</code>, in the block of the source
     * and as a line of a request.
     */
    public static final String SIGNED = "signed";

    /**
     * The place of the name of a provider of signers, after <code>signed by</code>: the word of a feature of signers
     * stands there.
     */
    public static final String SIGNER = Language.SIGNER;

    /**
     * The word of a fetcher: <code>fetch with name(option = value, ...)</code>, as a line of a request or a feed.
     */
    public static final String FETCH = "fetch";

    /**
     * The place of the name of a fetcher, after <code>fetch with</code>: the word of a feature of fetchers stands
     * there.
     */
    public static final String FETCHER = Language.FETCHER;

    /**
     * The name of dc's own fetcher, part of this feature: the fetcher of every request without a
     * <code>fetch with</code> line, which a text never names.
     */
    public static final String HTTP = "http";

    /**
     * The keyword of a block of limits of another host than the source's: <code>limits for "https://..."</code>.
     */
    public static final String FOR = "for";

    private static final String HEADER = "header";
    private static final String LIMIT_GROUP = "limit";
    private static final String NUMBER = "number";
    private static final String A_HEADER = "the name of a response header; a plain string";
    private static final String AN_ITEM = "an item of the header, parsed as a structured list; a plain string";
    private static final String ITS_PARAMETER = "the item parameter; a plain string";
    // the methods a cost line may hold for: a crawl asks with head besides a request's methods
    private static final List<String> METHODS_AND_HEAD = List.of("get", "head", "post", "put", "delete");
    private static final String REQUEST_LINE = "request line";
    private static final String STEP = "step";
    private static final String STRING = "string";
    private static final String VALUE = "value";
    private static final String NAME_SLOT = "name";
    private static final String QUERY_SLOT = "query";
    private static final String THE_URL = "the URL; one that starts with / is relative to the source URL";

    /**
     * The feature.
     */
    public static final Feature FEATURE = feature();

    // the grammar and the printing are package-private: the module's code gets them through the core's seam
    static {
        Features.install(NAME, (parser, handles) -> {
            ApiGrammar grammar = new ApiGrammar(parser);
            return new Features.Built(grammar.asGrammar(), grammar);
        }, new ApiPrinting());
    }

    private ApiFeature() {
    }

    private static Feature feature() {
        List<Word> words = new ArrayList<>();
        // the headers and the functions of the specification
        words.add(word(SOURCE, CoreFeature.SPECIFICATION, HEADER, 1).once()
                .follows(slot(VALUE, "the source URL, with parameter placeholders"), option(opens(SOURCE)))
                .means("The target of the requests: a request URL that starts with / is appended to the source URL."
                        + " The source's headers and signer apply to every request to the origin of its URL, and its"
                        + " limits apply to every request to its host.")
                .codes("check.no-source").build());
        for (String method : METHODS) {
            words.add(word(method, CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP, 2)
                    .follows(slot(NAME_SLOT, "the function id"), parameters(), slot(VALUE, THE_URL),
                            opens(REQUEST))
                    .means("A function that sends one " + method.toUpperCase(java.util.Locale.ROOT)
                            + " request and runs its steps on the response; a run starts at the first function of"
                            + " the specification.")
                    .codes("model.duplicate-function", "check.unreachable-function", "check.start-parameters",
                            "check.no-start-function").build());
        }
        words.add(word(FEED, CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP, 2)
                .follows(slot(NAME_SLOT, "the function id"), parameters(), slot(VALUE, THE_URL
                        + "; it reads the paging value"), opens(FEED))
                .means("A function that fetches from a source page by page: one request per page, its steps on each"
                        + " page, and the paging value advanced from page to page; dc resumes it.")
                .codes("model.duplicate-function", "variable.paging-unread", "check.unreachable-function",
                        "check.start-parameters").build());
        // the source
        words.add(header(SOURCE, 0).codes("check.header-name", "check.header-case").build());
        words.add(signed(SOURCE, "source line", 1)
                .means("The signer of every function request to the origin of the source URL: called before each"
                        + " attempt, it adds the signature headers after all other headers.")
                .codes("model.duplicate-argument").build());
        words.add(word("certificate", SOURCE, "source line", 2).once()
                .follows(slot(STRING, "the certificate bundle name; a plain string"))
                .means("The certificate bundle the HTTP client uses for TLS.").build());
        words.add(word(LIMITS, SOURCE, "source line", 3)
                .follows(option(keyword(FOR), slot(VALUE, "an origin: http:// or https://, a host and an optional"
                        + " port, with parameter placeholders")), opens(LIMITS))
                .means("A host's limits and signals: without for, those of the source URL's host; with for, those"
                        + " of the origin's host, another host a run reaches. dc's host limiter enforces them on"
                        + " every request of the run to that host, login requests included; the source has one block"
                        + " for its own host and one for each other host.")
                .codes("model.duplicate-limits", "limits.not-an-origin", "limits.own-host", "limits.duplicate-host")
                .build());
        // a block of limits
        words.add(word(AT, LIMITS, LIMIT_GROUP, 0)
                .follows(keyword("most"), slot("number", "the maximum requests, a whole number from 1"), choice(
                        List.of(keyword("at"), keyword("once")),
                        List.of(keyword("per"), choice(List.of(keyword("second")), List.of(keyword("minute"))))))
                .means("A cap on the host that the limiter never exceeds: a maximum number of concurrent requests,"
                        + " or of requests started per second or minute, evenly spaced; each kind once. When several"
                        + " tasks use one host, the strictest of their caps applies.")
                .codes("model.out-of-range", "model.duplicate-limit").build());
        words.add(word(START, LIMITS, LIMIT_GROUP, 0).once()
                .follows(keyword("with"), slot("number", "the concurrent requests, a whole number from 1"),
                        keyword("at"), keyword("once"))
                .means("The initial concurrency limit for a host the limiter knows nothing about, which it adapts"
                        + " from there; no higher than the concurrency cap. Without it, a host with a concurrency cap"
                        + " starts at the cap, and one without a cap starts at the run's thread count.")
                .codes("model.out-of-range", "limits.start-above-cap").build());
        words.add(word(BUSY, LIMITS, LIMIT_GROUP, 0)
                .follows(keyword("when"), keyword("status"), slot("number", "a status code from 100 to 599"))
                .means("A status with which the host asks dc to slow down, in addition to 429 and 503, which dc"
                        + " already treats as busy: the limiter cuts the host's concurrency limit, and pauses the"
                        + " host for the response's Retry-After when it has one.")
                .codes("model.out-of-range", "model.duplicate-limit", "limits.busy-and-blocked",
                        "limits.success-status", "limits.reserved-status", "limits.built-in-busy").build());
        words.add(word(BLOCKED, LIMITS, LIMIT_GROUP, 0)
                .follows(keyword("when"), choice(
                        List.of(keyword("status"), slot("number", "a status code from 100 to 599")),
                        List.of(keyword("body"), keyword("under"), slot("number", "a size, a whole number from 1"),
                                keyword("KB"))))
                .means("The signal that the host has blocked dc: a response with the status, or a 2xx response"
                        + " (except 204 and 205, which have no body) whose body is smaller than the size, in"
                        + " kilobytes of 1024 bytes, which is a block page and not content; the size applies to every"
                        + " request of the run to the host except login requests. The request fails, and requests to"
                        + " the host stop until its cool-down ends; the size may be set once.")
                .codes("model.out-of-range", "model.duplicate-limit", "limits.busy-and-blocked",
                        "limits.success-status", "limits.reserved-status").build());
        words.add(word(BUDGET, LIMITS, LIMIT_GROUP, 0)
                .follows(slot(NUMBER, "the units per window, a whole number from 1"), keyword("per"),
                        slot("duration", "the window, whole minutes from 1m to 24h"), option(keyword("fixed")),
                        option(opens(BUDGET)))
                .means("A budget of the host: a maximum number of units in any window of that length, or with fixed"
                        + " in each window that starts at a multiple of the length from midnight UTC (a length that"
                        + " divides a day). A request costs 1 unit unless a cost line specifies otherwise, so a"
                        + " budget without cost lines counts requests. dc spends its units evenly, with a burst of a"
                        + " sixtieth of it; a request whose units are spent waits for them to renew within"
                        + " data.collector.limits.budget-wait, and otherwise the run's work on the host ends. Every"
                        + " attempt spends units: a retry, a redirect hop to the host, a login request. When several"
                        + " tasks use one host, the lower budget for the same window applies, and the spent units are"
                        + " counted per host.")
                .codes("model.out-of-range", "limits.budget-window", "limits.duplicate-budget").build());
        words.add(word(COST, LIMITS, LIMIT_GROUP, 0)
                .follows(slot(NUMBER, "the units an attempt spends before it starts, a whole number of 0 or"
                        + " more"), option(choice(
                                List.of(keyword("plus"), slot(NUMBER, "the units per item"), keyword("per"),
                                        keyword("item"), slot(QUERY_SLOT, "the response items, as items splits"
                                                + " them")),
                                List.of(keyword("or"), choice(
                                        List.of(keyword(HEADER), slot(STRING, "the name of a response header;"
                                                + " a plain string")),
                                        List.of(slot(QUERY_SLOT, "a whole number from the response")))))),
                        option(keyword(FOR), option(choice(METHODS_AND_HEAD.stream()
                                .map(method -> List.of(keyword(method))).toList())), slot(STRING, "a path; a plain"
                                + " string: * is any characters within one segment, ** the rest of the path, only"
                                + " at its end")))
                .means("The units of the host's budgets that an attempt spends: a fixed number before it starts;"
                        + " with plus, an additional number for each item of the response once it is received; with"
                        + " or, the whole number from the response instead of the fixed cost, when the response has"
                        + " one. With for, it applies only to an attempt with the method (any method without one)"
                        + " whose path matches; the query of a URL is never matched. The first line that matches, in"
                        + " the order written, sets the cost; an attempt that no line matches costs 1. dc never reads"
                        + " a cost from a login response.")
                .codes("model.out-of-range", "limits.cost-without-budget", "limits.cost-above-budget",
                        "limits.cost-path", "limits.secret-header").build());
        // the block of a budget
        words.add(word(LEFT, BUDGET, "budget line", 0).once()
                .follows(keyword("from"), keyword(HEADER), slot(STRING, A_HEADER), option(keyword("item"),
                        slot(STRING, AN_ITEM), keyword("key"), slot(STRING, ITS_PARAMETER)))
                .means("The remaining quota the source reports: a whole number in a response header, or in the"
                        + " parameter of an item of a structured list (RFC 9651). The lower of dc's count and the"
                        + " source's applies until the budget renews; it never raises what dc may spend.")
                .codes("limits.secret-header").build());
        words.add(word(RENEWS, BUDGET, "budget line", 0).once()
                .follows(keyword("from"), keyword(HEADER), slot(STRING, A_HEADER), option(keyword("item"),
                        slot(STRING, AN_ITEM), keyword("key"), slot(STRING, ITS_PARAMETER)), keyword("as"),
                        choice(List.of(List.of(keyword("seconds")), List.of(keyword("epoch"), keyword("seconds")),
                                List.of(keyword("date")))))
                .means("When the source says the budget renews: a number of seconds after the response, a time in"
                        + " seconds since the epoch, or a date (ISO 8601 or an HTTP date). After that time, every"
                        + " unit spent before it is available again.")
                .codes("limits.secret-header").build());
        // a request
        words.addAll(requestLines(REQUEST, true));
        words.addAll(steps(REQUEST, 1));
        // a feed
        for (Word line : requestLines(FEED, true)) {
            if (!line.word().equals("body") && !line.word().equals("part")) {
                words.add(line);
            }
        }
        words.add(word("start", FEED, "paging line", 1).required().once()
                .follows(slot(NAME_SLOT, "the paging value"), sign("="), choice(
                        List.of(slot(VALUE, "the paging value of the first page")),
                        List.of(keyword("get"), slot(VALUE, "a request URL"), slot(QUERY_SLOT, "the query that"
                                + " reads the first paging value from its response"))))
                .means("The paging value of the first page, or a request that fetches it; a resumed feed starts"
                        + " where it stopped instead.").build());
        words.addAll(steps(FEED, 2));
        words.add(word("next", FEED, "paging line", 3).required().once()
                .follows(slot(NAME_SLOT, "the paging value"), sign("="), slot(QUERY_SLOT, "its value for the next"
                        + " page, read from the current page"), option(choice(List.of(sign("+")), List.of(sign("-"))),
                        slot("number", "a whole number of 0 or more")))
                .means("The paging value of the next page; when the query returns nothing, the feed ends.")
                .codes("check.next-name").build());
        words.add(word("stop", FEED, "paging line", 4).once()
                .follows(keyword("when"), slot(QUERY_SLOT, "a value of the page"), slot("comparison", "the"
                        + " comparison operator"), slot(QUERY_SLOT, "another value of the page"))
                .means("Ends the feed at a page when the comparison of two of its values is true.").build());
        words.add(word("carry", FEED, "paging line", 5)
                .follows(slot(NAME_SLOT, "the paging value, or a specification parameter"), sign("="),
                        choice(List.of(slot(QUERY_SLOT, "its value, read on the last page of the pass")),
                                List.of(keyword(STARTED),
                                        option(keyword(MINUS), slot("duration", "the overlap, more than zero")),
                                        option(keyword(AS), slot("string", "the time pattern, of fixed width; the"
                                                + " default is uuuu-MM-dd'T'HH:mm:ssxxx")),
                                        option(keyword(IN), slot("string", "the time zone; the default is UTC")))))
                .means("A value a pass ends with, read on its last page (where next returns nothing, stop is true,"
                        + " or there are no items), or the time the pass started (from the worker's clock, retained"
                        + " across the runs of the pass) minus an overlap, as a string with a fixed-width pattern and"
                        + " a time zone; persisted when every entry of the pass is written. The next pass with the"
                        + " same values starts from it: at the paging value it names, without requesting its start,"
                        + " or with the value substituted for the parameter it names, also one the feed does not"
                        + " read. A parameter value set by a task overrides it for that run. A pass from a time with"
                        + " an overlap skips the positions the previous pass listed.")
                .codes("check.carry-name", "check.carry-secret", "check.carry-pattern", "check.carry-zone")
                .build());
        words.add(word("restart", FEED, "paging line", 6).once()
                .follows(keyword("when"), keyword("status"), repeat(slot("number", "a 4xx or 5xx status")))
                .means("The statuses with which the source refuses the start of a pass that comes from an earlier"
                        + " pass (such as an expired carried delta). When the first request of the pass gets such a"
                        + " response, a new pass starts, which replaces it and skips what it wrote: from the start of"
                        + " the pass, or from the start of the feed without carried values when the refused request"
                        + " was the pass's first. A second refusal in a run fails the run.")
                .codes("check.restart-status").build());
        // an items block and an each block
        words.add(word("var", ITEMS, "variable", 0)
                .follows(slot(NAME_SLOT, "the variable name"), sign("="), slot(QUERY_SLOT, "its value, read from"
                        + " the item"))
                .means("A value of the item, which its steps can read.")
                .codes("model.duplicate-item-variable").build());
        words.addAll(steps(ITEMS, 1));
        words.addAll(steps(EACH, 0));
        // the terms of a query
        words.add(word("body", QUERY, "term", 0)
                .means("The response body of the function, as a string.").codes("model.misplaced-term").build());
        words.add(word("json-items", QUERY, "term", 0)
                .means("Each object of a top-level JSON array in a large body, parsed without holding the body in"
                        + " memory; only as the split of items directly in a request.")
                .codes("model.misplaced-term", "check.misplaced-stream-items").build());
        words.add(word("xml-items", QUERY, "term", 0)
                .means("Each child element of the root of a large XML body, parsed without holding the body in"
                        + " memory; only as the split of items directly in a request.")
                .codes("model.misplaced-term", "check.misplaced-stream-items").build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "Collecting from an API",
                "Collecting from an API: the source and how to reach it, the requests and feeds, the steps that"
                        + " split a response into items and store them, and the queries that read a response.",
                List.of(), null, blocks(), slots(), words, List.of(), List.of(), List.of(), List.of(), List.of(),
                codes());
    }

    private static Part parameters() {
        return option(sign("("), repeat(slot(NAME_SLOT, "a parameter")), sign(")"));
    }

    private static WordBuilder header(String in, int order) {
        return word(HEADER, in, in.equals(SOURCE) ? "source line" : REQUEST_LINE, order)
                .follows(slot("data-name", "the header name"), sign("="), slot(VALUE, "its value"))
                .means(in.equals(SOURCE) ? "A header sent with every function request to the origin of the source"
                        + " URL; login requests and requests to other origins do not send it."
                        : "A request header.");
    }

    // signed by provider.signer(name = argument, ...), once where it stands
    private static WordBuilder signed(String in, String group, int order) {
        return word(SIGNED, in, group, order).once()
                .follows(keyword("by"), slot(NAME_SLOT, "the name of a signer provider the uses line names"),
                        sign("."), slot(SIGNER, "the name of one of the provider's signers"), sign("("),
                        option(repeat(slot("signer-argument", "a signer argument"))), sign(")"));
    }

    /**
     * The line {@code fetch with name(option = value, ...)} where it stands, without its meaning: in a request and a
     * feed of {@code api}, and in a crawl, whose block takes it.
     *
     * @param in    the block it stands in
     * @param group its group there
     * @param order the index of its section there
     * @return the word, to be given its meaning and its codes
     */
    public static WordBuilder fetchWith(String in, String group, int order) {
        return word(FETCH, in, group, order).once()
                .follows(keyword("with"), slot(NAME_SLOT, "the name of a fetcher the uses line names"),
                        sign("("), option(repeat(slot("fetch-option", "a fetcher option"))), sign(")"));
    }

    /**
     * The request lines of {@code api} as they stand in a request of a login of {@code auth}, whose block takes them:
     * {@code header}, {@code signed}, {@code body}, {@code part}, {@code retry} and {@code accept}. They stay words of
     * {@code api}.
     *
     * @param in the block of the request of a login
     * @return the words where they stand there
     */
    public static List<Word> loginRequestLines(String in) {
        return requestLines(in, false);
    }

    // the lines of a request: with withAuth those of a function, which may fetch with another fetcher; without, those of
    // a request of a login
    private static List<Word> requestLines(String in, boolean withAuth) {
        List<Word> lines = new ArrayList<>();
        lines.add(header(in, 0).codes("check.header-name", "check.header-case").build());
        lines.add(withAuth ? signed(in, REQUEST_LINE, 0)
                .means("The request's signer, instead of the source's; the request goes to the origin of the source"
                        + " URL. Called before each attempt, it adds the signature headers after all other headers.")
                .codes("check.no-source", "check.not-for-host", "model.duplicate-argument").build()
                : signed(in, REQUEST_LINE, 0)
                .means("The login request's signer, for any destination: called before each attempt, it adds the"
                        + " signature headers after all other headers.")
                .codes("model.duplicate-argument").build());
        if (withAuth) {
            lines.add(fetchWith(in, REQUEST_LINE, 0)
                    .means("The fetcher that fetches the request, with its options, instead of http, dc's built-in"
                            + " fetcher; without the line a request uses http. A request through another fetcher has"
                            + " no login, no signer and no secret header, the source's signer does not sign it, and"
                            + " the fetcher gets only the request's own headers, never the source's.")
                    .codes("fetch.unknown", "fetch.credentials", "model.duplicate-argument").build());
        }
        lines.add(word("body", in, REQUEST_LINE, 0).once().excludes("part")
                .follows(choice(List.of(keyword("form")), List.of(keyword("text"))), slot(VALUE, "the body"))
                .means("The body of a post or a put: a form or a string, whose placeholders are resolved once.")
                .codes("lower.body-not-sent").build());
        lines.add(word("part", in, REQUEST_LINE, 0).excludes("body")
                .follows(slot("data-name", "the part name"), option(keyword("file"), slot(VALUE, "the file"
                        + " name")), sign("="), slot(VALUE, "its value"), option(keyword("charset"),
                        slot(STRING, "a charset name; a plain string")))
                .means("A part of a multipart body; the parts of a request form one body.")
                .codes("lower.unknown-charset", "lower.body-not-sent").build());
        lines.add(word("retry", in, REQUEST_LINE, 0).once()
                .follows(keyword("while"), slot("number", "a status code from 100 to 599"), keyword("every"),
                        slot("duration", "the delay before the request is retried"))
                .means("Retries a get after the delay while its response has the status, with no limit; it does not"
                        + " retry a fetch without a status.")
                .codes("lower.retry-not-taken", "lower.out-of-range", "model.out-of-range").build());
        lines.add(word("accept", in, REQUEST_LINE, 0).byDefault("200")
                .follows(repeat(slot("code", "a status code, or a range of them")), option(keyword("when"),
                        slot(QUERY_SLOT, "a value of the body"), keyword("is"), repeat(slot(STRING, "an accepted"
                                + " value; a plain string"))))
                .means("The accepted responses: the status codes, regardless of the body, or, with when, those whose"
                        + " body yields one of the values; a fetch without a status passes.")
                .codes("model.out-of-range", "model.reversed-range").build());
        return lines;
    }

    /**
     * The steps of {@code api} where they stand: {@code call}, {@code items}, {@code each}, {@code store} and
     * {@code process}, in a request, a feed, an items or an each block of {@code api}, and in a journey, whose block
     * takes them. They stay words of {@code api}.
     *
     * @param in    the block they stand in
     * @param order the index of their section there
     * @return the words where they stand there
     */
    public static List<Word> steps(String in, int order) {
        return List.of(
                word("call", in, STEP, order)
                        .follows(slot(NAME_SLOT, "the function id"), sign("("), option(repeat(slot(
                                "argument", "an argument"))), sign(")"))
                        .means("Runs another function, which returns nothing; every one of its parameters is passed,"
                                + " read from the document of the step.")
                        .codes("check.unknown-function", "check.missing-argument", "check.unknown-argument",
                                "check.cycle", "model.duplicate-argument").build(),
                word(ITEMS, in, STEP, order)
                        .follows(slot(QUERY_SLOT, "the split, which returns the items"), keyword("key"),
                                slot(QUERY_SLOT, "the key of an item, read from it: its position"), opens(ITEMS))
                        .means("Splits the response into items, each with its key, and runs the block's steps"
                                + " for each item; the items are published in source order.")
                        .codes("check.more-than-one-items", "check.nested-items", "syntax.too-deep").build(),
                word(EACH, in, STEP, order)
                        .follows(slot(QUERY_SLOT, "the split"), opens(EACH))
                        .means("Runs the block's steps for each element of the document, sequentially.")
                        .codes("syntax.too-deep").build(),
                word("store", in, STEP, order)
                        .follows(choice(List.of(slot(NAME_SLOT, "the content key")), List.of(slot(VALUE,
                                "the content key"))), option(keyword("with"), opens(WITH)))
                        .means("Buffers content under the position of the enclosing item: the item itself when"
                                + " directly in items, otherwise the response of the function.")
                        .codes("check.store-outside-items", "model.duplicate-state").build(),
                word("process", in, STEP, order)
                        .follows(slot(STRING, "the processor name; a plain string"), option(keyword("yields"),
                                repeat(slot(NAME_SLOT, "a name the processor returns"))))
                        .means("Runs a processor of the deployment on the response; later steps can read the names it"
                                + " yields.").build());
    }

    private static List<Block> blocks() {
        return List.of(
                new Block(SOURCE, "the source", "The headers of every request to the origin of its URL, the signer"
                        + " of those requests, the certificate bundle for its TLS, and the limits of the hosts a run"
                        + " reaches: the caps, budgets and signals of each.",
                        List.of("the headers", "the signer", "the certificate", "the limits"), null, List.of()),
                new Block(LIMITS, "the limits", "A host's limits (its caps and budgets), the limiter's initial"
                        + " concurrency for it, its busy and blocked signals, and what a request to it costs; dc"
                        + " decides how the limiter adapts and backs off.", List.of("the lines"), null, List.of()),
                new Block(BUDGET, "the budget", "What the source's responses report about the budget: the"
                        + " remaining quota and the renewal time; each once.", List.of("the lines"), null,
                        List.of()),
                new Block(REQUEST, "the request", "The lines of a request, then the steps that run on its"
                        + " response.", List.of("the request lines", "the steps"), null, List.of()),
                new Block(FEED, "the feed", "The lines of the feed's request, its start, the steps of each page,"
                        + " its next, its stop and what a pass carries to the next.", List.of("the request lines",
                        "the start", "the steps", "the next line", "the stop line", "the carry lines",
                        "the restart line"), null, List.of()),
                new Block(ITEMS, "the items block", "The variables of an item, then the steps that run for it.",
                        List.of("the variables", "the steps"), null, List.of()),
                new Block(EACH, "the each block", "The steps that run for each element.", List.of("the steps"),
                        null, List.of()),
                new Block(WITH, "the with block", "The state stored with an item: entries, each a name and a"
                        + " value.", List.of("the entries"), null, List.of(slot("data-name", "the entry name"),
                        sign("="), slot(VALUE, "its value"))));
    }

    private static List<SlotKind> slots() {
        return List.of(
                new SlotKind(QUERY_SLOT, "Terms joined by |, each passing its value to the next: a query"
                        + " language keyword and its query, body, json-items, xml-items, or a name alone; or a"
                        + " whole number, true or false alone, which evaluates to itself."),
                new SlotKind("binding", "A run variable a query reads as $name: name, or name = variable."),
                new SlotKind("argument", "A call argument: name = query, or a name alone, which passes the value"
                        + " with that name."),
                new SlotKind(SIGNER, "The name of a signer of a signer provider."),
                new SlotKind("signer-argument", "A signer argument: name = a name, '...', a whole number, true,"
                        + " false or setting '...'; or a name alone, which passes the value with that name. Its value"
                        + " is secret."),
                new SlotKind("fetch-option", "A fetcher option: name = a name, '...', a whole number, true, false"
                        + " or setting '...'; or a name alone, which passes the value with that name."),
                new SlotKind("code", "A status code from 100 to 599, or a range of them: 200, 429, 200..299; a"
                        + " range includes every code in it."),
                new SlotKind("comparison", "=, !=, <, <=, > or >=; a string that parses as a number is compared as"
                        + " a number."));
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("syntax.too-deep", "Items and each blocks nested more than 64 deep."),
                new DiagnosticCode("model.duplicate-function", "Two functions with the same id."),
                new DiagnosticCode("model.duplicate-argument", "Two arguments of a call or a signer, or two"
                        + " fetcher options, with the same name."),
                new DiagnosticCode("model.duplicate-state", "Two entries with the same name in the with block of a"
                        + " store."),
                new DiagnosticCode("model.duplicate-item-variable", "Two var lines with the same name in an items"
                        + " block."),
                new DiagnosticCode("model.out-of-range", "A status code outside 100 to 599, a duration that is"
                        + " zero, negative or too long, or a number in a limits block below 1 or too large."),
                new DiagnosticCode("model.reversed-range", "A range of status codes whose first code is higher than"
                        + " its last."),
                new DiagnosticCode("model.misplaced-term", "A term that takes no input, after a |."),
                new DiagnosticCode("model.duplicate-limit", "Two lines in one limits block that set the same limit:"
                        + " two at most at once, two at most per time, one status twice in busy when or in blocked"
                        + " when, or two blocked when body under."),
                new DiagnosticCode("model.duplicate-limits", "Two limits blocks of the source without for."),
                new DiagnosticCode("check.no-start-function", "The start of the specification is not one of its"
                        + " functions."),
                new DiagnosticCode("check.unknown-function", "A call names a function the specification does not"
                        + " define."),
                new DiagnosticCode("check.cycle", "Functions reachable from the start function call each other in a"
                        + " cycle."),
                new DiagnosticCode("check.more-than-one-items", "A request has more than one items step directly"
                        + " in it."),
                new DiagnosticCode("check.nested-items", "An items step inside another items or an each, in its"
                        + " function or through calls."),
                new DiagnosticCode("check.next-name", "The next of a feed names a different value than its start."),
                new DiagnosticCode("check.carry-name", "A carry of a feed that names neither its paging value nor a"
                        + " specification parameter, or one name carried twice."),
                new DiagnosticCode("check.carry-secret", "A carry of a parameter whose name is secret, or whose"
                        + " default reads a secret, a setting or a call: a carried value is persisted."),
                new DiagnosticCode("check.carry-pattern", "A carried time whose pattern Java cannot parse, or whose"
                        + " output varies in width, so its values would not compare as strings."),
                new DiagnosticCode("check.carry-zone", "A carried time with a time zone Java does not know."),
                new DiagnosticCode("check.restart-status", "A restart of a feed on no status, on a status twice, on"
                        + " 401, 429 or 503, which dc handles itself, or on a status that is not a 4xx or a 5xx."),
                new DiagnosticCode("check.store-outside-items", "A store that a call path reaches outside any"
                        + " items."),
                new DiagnosticCode("check.misplaced-stream-items", "json-items or xml-items anywhere except as the"
                        + " split of items directly in a request or a feed."),
                new DiagnosticCode("check.header-name", "A header name that is not an HTTP token."),
                new DiagnosticCode("check.missing-argument", "A call does not pass a parameter of the function it"
                        + " calls."),
                new DiagnosticCode("check.unknown-argument", "A call passes an argument the function does not"
                        + " declare."),
                new DiagnosticCode("check.start-parameters", "The start function has parameters."),
                new DiagnosticCode("check.reserved-name", "key as a name of a value, or limit, read-ahead, debug"
                        + " or previous, the task settings, as a specification parameter."),
                new DiagnosticCode("check.name-taken", "A name of a value that is already in scope in the"
                        + " function."),
                new DiagnosticCode("check.no-source", "A URL that starts with /, or a request with its own signer,"
                        + " in a specification without a source."),
                new DiagnosticCode("check.not-for-host", "A request whose URL, as written, goes to an origin its"
                        + " own signer is not for."),
                new DiagnosticCode("check.unreachable-function", "A function that no call path from the start"
                        + " function reaches; a warning."),
                new DiagnosticCode("check.header-case", "Two header names that differ only in case; a warning."),
                new DiagnosticCode("check.too-large", "A model larger than validation supports."),
                new DiagnosticCode("limits.start-above-cap", "A start with higher than the at most at once of its"
                        + " block."),
                new DiagnosticCode("limits.not-an-origin", "A literal limits for value that is not an origin."),
                new DiagnosticCode("limits.own-host", "A limits for the host of the source URL, whose limits belong"
                        + " in the source's own block."),
                new DiagnosticCode("limits.duplicate-host", "Two limits for blocks for one host."),
                new DiagnosticCode("limits.busy-and-blocked", "One status in both busy when and blocked when of a"
                        + " block."),
                new DiagnosticCode("limits.success-status", "A 2xx or 3xx status in busy when or blocked when."),
                new DiagnosticCode("limits.built-in-busy", "429 or 503 in busy when: dc already treats both as"
                        + " busy."),
                new DiagnosticCode("limits.reserved-status", "401, 404 or 410 in busy when or blocked when: dc"
                        + " handles them itself, a 401 by renewing the login, a 404 or 410 as a response."),
                new DiagnosticCode("limits.budget-window", "A budget window under 1m, over 24h or not in whole"
                        + " minutes, or fixed with a length that does not divide a day."),
                new DiagnosticCode("limits.duplicate-budget", "Two budgets for one window in one limits block."),
                new DiagnosticCode("limits.cost-without-budget", "A cost line in a limits block without a budget:"
                        + " it has no effect."),
                new DiagnosticCode("limits.cost-above-budget", "A cost higher than the smallest budget of its block:"
                        + " the request could never start."),
                new DiagnosticCode("limits.cost-path", "An invalid path in a cost line: it does not start with /,"
                        + " contains a ? or a #, or has a ** before its end."),
                new DiagnosticCode("limits.secret-header", "A cost or a budget that reads a header that carries"
                        + " credentials: Authorization, Proxy-Authorization, Cookie, Set-Cookie, WWW-Authenticate or"
                        + " Proxy-Authenticate."),
                new DiagnosticCode("fetch.unknown", "A fetch with that names http, which is never named, or a"
                        + " fetcher dc does not have."),
                new DiagnosticCode("fetch.credentials", "A request through a fetcher other than http that names a"
                        + " login or a signer, that the source's signer would sign, or that has its own secret"
                        + " header."),
                new DiagnosticCode("lower.body-not-sent", "A get or a delete with a body."),
                new DiagnosticCode("lower.retry-not-taken", "A retry on a request that is not a get."),
                new DiagnosticCode("lower.unknown-charset", "A part with a charset the JDK does not support."),
                new DiagnosticCode("lower.out-of-range", "A retry delay that does not fit a whole number of one"
                        + " unit."),
                new DiagnosticCode("variable.paging-unread", "The URL of a feed does not read its paging value."));
    }
}
