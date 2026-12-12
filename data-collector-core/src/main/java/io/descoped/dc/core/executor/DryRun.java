package io.descoped.dc.core.executor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.crawl.CrawlRecord;
import io.descoped.dc.core.crawl.Links;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.ModelEngine;
import io.descoped.dc.core.engine.Rehearsal;
import io.descoped.dc.core.engine.Secrets;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.limits.Caps;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostPreview;
import io.descoped.dc.core.limits.HostRules;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.limits.Signals;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.SecretSource;
import io.descoped.dc.core.value.Values;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The dry run of one page: a request function, a feed or a crawl of a specification tried against a saved response,
 * with nothing sent and nothing stored, to see what a run would do with that response.
 * <p>
 * The model is checked first, as a worker checks it with the values given for its parameters
 * ({@link SpecificationCheck}), and the defaults of the others are evaluated. Then the engine runs the function's
 * steps, the steps a run runs, with the arguments given for the function's
 * own parameters, as a call gives them: the function's request is made and answered with the saved response, and its
 * steps run on that response. A feed runs its first page: its paging value is the argument of its name when one is
 * given, or else its start's value; then its {@code next} is read, and its {@code stop}. A crawl fetches one entry: its
 * URL, or the argument {@code url}, at the depth of the argument {@code depth} (0 when it is not given), and gives its
 * outcome, its kind, the directives of its page and its links with their fates ({@link CrawledEntry}); robots.txt is
 * not read, so no link is {@code disallowed}, and the result says so; its sitemaps are not read and its links are not
 * followed.
 * Each request is shown with the headers the text gives, and beside them those dc would add by default.
 * What it differs in from a run:
 * <ul>
 *     <li>No request leaves: the HTTP client answers the function's own request with the saved response, once. A
 *     {@code call} is told, with its arguments and the request its function would send first, and not followed. An
 *     answer that {@code accept} refuses fails at once, without a second attempt. A saved response that is a
 *     redirect a run would follow is told by the origin it leads to, and not followed: the steps do not run.</li>
 *     <li>Nothing is stored: what the items store is kept by position and given back; the topic has no last position,
 *     as one no run has written to; no page document is written, and the position it would have is given back.</li>
 *     <li>The entry limit is not applied, and no response is logged.</li>
 *     <li>No login runs: a request that uses one is made with each header of its login as the mask, {@code ****} (the
 *     {@code Authorization} header of an {@code oauth} login), and the request names its login. A {@code 401} does not
 *     renew it.</li>
 * </ul>
 * It refuses ({@link DryRunRefusedException}) an argument missing for a parameter of the function, an argument the
 * function does not take (a crawl takes {@code url}, a text, and {@code depth}, a whole number from 0), a feed whose start is a request and whose paging value the arguments do not give (a dry
 * run has one answer, the page's), a function with a
 * {@code process} step (a processor is code dc does not see into, which could send or store), and a saved response
 * whose status the function's {@code retry while} answers by sending the request again (a dry run has one answer).
 * <p>
 * Every value the result shows under a name that is secret (a credential's header or name, those the configuration's
 * {@code data.collector.secret-headers} adds, and every header a login gives) is
 * masked, written as {@code ****}: a header of a request, an argument of a call, the next paging value of a feed and a value of an item's
 * state. The URL
 * is shown as it was filled in.
 */
public final class DryRun {

    /**
     * The most bytes of a stored content that the result shows as text.
     */
    public static final int TEXT_LIMIT = 4096;

    private static final ObjectMapper KEPT = new ObjectMapper();
    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";
    private static final String NAP = "data.collector.http.request.napOnRetryInMillis";

    private DryRun() {
    }

    /**
     * A response saved from a source, which the function's request is answered with.
     *
     * @param status  the status code
     * @param headers the headers, by name, in any case
     * @param body    the body
     */
    public record SavedResponse(int status, Map<String, List<String>> headers, byte[] body) {

        /**
         * Creates the response, with copies of its headers and body.
         *
         * @throws NullPointerException if the headers or the body are {@code null}
         */
        public SavedResponse {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            Objects.requireNonNull(headers, "headers").forEach((name, values) -> copy.put(name, List.copyOf(values)));
            headers = Collections.unmodifiableMap(copy);
            body = Objects.requireNonNull(body, "body").clone();
        }

        /**
         * The body, a copy.
         *
         * @return the body
         */
        @Override
        public byte[] body() {
            return body.clone();
        }

        /**
         * Whether the other is a saved response with the same status, headers and body.
         *
         * @param other the other
         * @return whether they are equal
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof SavedResponse(int otherStatus, var otherHeaders, var otherBody)
                    && status == otherStatus && headers.equals(otherHeaders) && Arrays.equals(body, otherBody);
        }

        /**
         * The hash of the status, the headers and the body.
         *
         * @return the hash
         */
        @Override
        public int hashCode() {
            return 31 * Objects.hash(status, headers) + Arrays.hashCode(body);
        }

        /**
         * The status, the names of the headers and the size of the body; header values and the body are not shown.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "SavedResponse[status=" + status + ", headers=" + headers.keySet() + ", body=" + body.length + " bytes]";
        }
    }

    /**
     * A request as the engine made it, not sent.
     *
     * @param method  the method
     * @param url     the URL, filled in, with each name that is secret, each setting and each call of a function
     *                written as the mask
     * @param headers the headers the text gives, the values of secret ones masked, those of its login among them
     * @param auth    the id of the login the request uses, which the dry run did not run, or {@code null}
     * @param defaults the headers a run would add, as the text gives none of their names: {@code User-Agent},
     *                {@code Accept} and, when the configuration names languages, {@code Accept-Language}; none secret
     */
    public record SentRequest(String method, String url, Map<String, List<String>> headers, String auth,
                              Map<String, String> defaults) {
    }

    /**
     * What an item would store at its position.
     *
     * @param key         the content key
     * @param entry       whether it is the item itself, with its state ({@code entry}); else a document fetched under
     *                    the item
     * @param contentType the content type a store would write in the manifest: the response's, or
     *                    {@code application/octet-stream}; {@code null} for a record dc writes itself, a crawl's
     *                    record of its entry
     * @param size        the size of the content, in bytes
     * @param sha256      the SHA-256 of the content, in hex
     * @param text        the content as text, when it is UTF-8 and at most {@link #TEXT_LIMIT} bytes; else
     *                    {@code null}
     * @param state       the state stored with an entry, values under a secret name masked; empty for a document
     */
    public record Stored(String key, boolean entry, String contentType, int size, String sha256, String text,
                         Map<String, Object> state) {
    }

    /**
     * A call a step made, told and not followed.
     *
     * @param function  the id of the called function
     * @param arguments the call's own arguments, as they were read, values under a secret name masked
     * @param request   the request the called function would send first: its own, a feed's start request, or that
     *                  of a feed's first page
     */
    public record ReportedCall(String function, Map<String, Object> arguments, SentRequest request) {
    }

    /**
     * An item of the page.
     *
     * @param position the item's position
     * @param stored   what it would store, in order
     * @param calls    the calls its steps made, in order
     */
    public record Item(String position, List<Stored> stored, List<ReportedCall> calls) {
    }

    /**
     * The limits that would hold for the host of the function's request if a run sent it now: what the text says of
     * the host (its {@code limits} block, or a {@code limits for} block of its origin), combined with the caps of the
     * tasks running on the host, and what the host limiter holds for it. No URL, no header and no body.
     *
     * @param host              the host's name, or the mask when the host is secret
     * @param atOnce            the most requests in flight at once, the strictest of the text and the running tasks
     *                          (no more than their places together), or {@code null} for none
     * @param spacingMillis     the least time between two starts, in milliseconds, the longest of them, or
     *                          {@code null} for none
     * @param start             the limit at once the host would start at, or {@code null} when the limiter holds the
     *                          host already: its limit is in its state
     * @param busyWhen          the statuses the text says are busy, besides 429 and 503
     * @param blockedWhen       the statuses the text says are a block
     * @param blockedUnderBytes the size in bytes under which a 2xx answer is a block page, or {@code null} for none
     * @param state             what the host limiter holds for the host now, or {@code null} when it holds nothing or
     *                          the host is masked
     * @param cost              the units of the host's budgets the request would spend before it is sent (its cost
     *                          line's, else 1), or {@code null} when the text gives the host no budget
     */
    public record HostLimitsPreview(String host, Integer atOnce, Long spacingMillis, Integer start,
                                    List<Integer> busyWhen, List<Integer> blockedWhen, Long blockedUnderBytes,
                                    HostStatus state, Integer cost) {
    }

    /**
     * A link of a crawl's page and its fate, as the page's record lists it.
     *
     * @param url  its canonical URL, or {@code null} when it is no URL of a crawl
     * @param fate its fate: {@code followed}, {@code seen}, {@code out-of-scope}, {@code excepted}, {@code too-deep},
     *             {@code nofollow}, {@code cut} or {@code not-a-url}; never {@code disallowed} in a dry run
     */
    public record CrawledLink(String url, String fate) {
    }

    /**
     * What a crawl would do with its entry: its record's facts, the directives of its page and its links with their
     * fates, as a run decides them against a frontier that holds the entry alone.
     *
     * @param url        the canonical URL of the entry
     * @param depth      its depth
     * @param outcome    what became of it: {@code stored}, {@code not-kept}, {@code noindex}, {@code gone},
     *                   {@code refused}, {@code failed}, {@code too-large} or {@code redirect}
     * @param status     the status of the saved response, or {@code null} when it was not read as an answer
     * @param kind       the kind of its document, or {@code null} when none was read
     * @param code       the code of a redirect not followed or a body refused, or {@code null}
     * @param noindex    whether its page says {@code noindex}
     * @param nofollow   whether its page says {@code nofollow}
     * @param overridden whether the override lifted a directive of its page, on a host the operator lists
     * @param links      how many links its page has, or {@code null} when they were not read (the crawl follows no
     *                   links, or the page is no HTML that was read)
     * @param listed     the first links of its page, at most 4 096, each with its fate; empty when none were read
     * @param robots     what the dry run says of robots.txt, which it does not read
     */
    public record CrawledEntry(String url, int depth, String outcome, Integer status, String kind, String code,
                               boolean noindex, boolean nofollow, boolean overridden, Integer links,
                               List<CrawledLink> listed, String robots) {
    }

    /**
     * What the page would do.
     *
     * @param function    the id of the function tried
     * @param request     the function's own request, which the saved response answered, or {@code null} when it was
     *                    not made: a value of the request failed
     * @param items       the items, in the page's order
     * @param calls       the calls of steps outside the items, in order
     * @param next        the paging value of the feed's next page, masked when the paging value's name is secret, or
     *                    {@code null} when there is none or the function is no feed
     * @param endOfStream whether the page found no items, which ends the stream
     * @param ends        whether the feed ends at the page (its next value is {@code null}, or its {@code stop}
     *                    holds), or {@code null} when the function is no feed, or the page ended the stream or failed
     * @param keptPage    the mark the page's record would have in the page topic, its kind, key and fields without
     *                    the state, with its {@code page} and {@code next} masked when the paging value's name is
     *                    secret, or {@code null}
     * @param failure     the failure that ended the steps, its message and those of its causes, or {@code null}: what
     *                    the steps did before it is in the other fields
     * @param limits      the limits that would hold for the host of the function's request, or {@code null} when the
     *                    request was not made or its URL has no host
     * @param redirect    the origin the saved response redirects to, which a run would follow and a dry run does not
     *                    (the steps do not run: the failure says so), or {@code null} when it is no redirect dc follows
     * @param crawl       what a crawl would do with its entry, or {@code null} when the function is no crawl, or the
     *                    dry run failed before the entry was fetched
     */
    public record Result(String function, SentRequest request, List<Item> items, List<ReportedCall> calls,
                         Object next, boolean endOfStream, Boolean ends, String keptPage,
                         String failure, HostLimitsPreview limits, String redirect, CrawledEntry crawl) {
    }

    /**
     * What a crawl's dry run says of robots.txt.
     */
    public static final String ROBOTS_NOT_READ = "robots.txt is not read in a dry run: a run reads it first, fetches"
            + " no URL it disallows, and gives a link to one the fate disallowed";

    /**
     * Tries a request function or a feed of a specification against a saved response.
     *
     * @param model         the model of the specification
     * @param function      the id of the request function or the feed
     * @param response      the saved response
     * @param parameters    the values given for the specification's parameters, as text, as a task gives them
     * @param arguments     the values of the function's parameters, as a call gives them, and a feed's paging value
     *                      under its name
     * @param configuration the configuration the settings of the specification read (its keys under {@code data.collector.settings.}),
     *                      and the secret headers ({@code data.collector.secret-headers}) and the headers dc adds
     *                      ({@code data.collector.http.user-agent}, {@code .contact} and {@code .accept-language}) are read from
     * @return what the page would do
     * @throws PlanException            when the check of the model finds an error, a given parameter among them
     * @throws DryRunRefusedException   when the function cannot be tried (a journey and a connector are refused before the check), or
     *                                  the default of a parameter the dry run does not give cannot be evaluated
     * @throws NullPointerException     if an argument is {@code null}
     */
    public static Result run(Specification model, String function, SavedResponse response,
                             Map<String, String> parameters, Map<String, ?> arguments,
                             Map<String, String> configuration) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(response, "response");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(arguments, "arguments");
        Objects.requireNonNull(configuration, "configuration");
        if (model.functions().get(function) instanceof Connector) {
            throw new DryRunRefusedException("The function '" + function + "' is of a connector, which dc does not"
                    + " run yet: a dry run tries no connector");
        }
        if (model.functions().get(function) instanceof Journey) {
            throw new DryRunRefusedException("The function '" + function + "' is a journey, whose page is the one a"
                    + " browser ends on, or the answer to the last of its requests, each of which reads the one before:"
                    + " a dry run opens no browser and tries one page, so it tries no journey");
        }
        SpecificationCheck check = SpecificationCheck.of(model, parameters);
        if (check.hasErrors()) {
            throw new PlanException(check.diagnostics());
        }
        refuse(model, function, response, arguments);

        Map<String, String> settings = new LinkedHashMap<>(configuration);
        settings.put(RETRY_COUNT, "1");
        settings.put(NAP, "0");
        ConfigurationMap configurationMap = new ConfigurationMap(settings);
        Secrets secrets = Secrets.of(configurationMap, model);
        CompiledModel compiled = check.compiledModel();
        DryRunClient client = new DryRunClient(response);
        DryRunStore store = new DryRunStore();
        // no entry limit, no read-ahead and no log of the response
        // a dry run reads no secret: each is the mask where it goes
        Values read = Values.of(configurationMap).withSecrets(SecretSource.MASKED);
        Map<String, Object> values;
        String topic;
        try {
            values = Worker.parameterValues(model, read, parameters);
            topic = Worker.filledTopic(model, read, values);
        } catch (ParameterException e) {
            throw new DryRunRefusedException(e.getMessage() + ": give the parameter a value in the dry run");
        }
        ModelEngine.Setup setup = new ModelEngine.Setup(model, topic, store, client, configurationMap,
                read, compiled.queries(), null, CredentialStore.of(Map.of()), values, parameters.keySet(), Map.of(),
                null,
                new AtomicLong(-1), 0, false, new TopicState(), DryRun::noProcessor, EngineEvents.NONE,
                // a dry run takes no place at any host, and checks no address: it sends nothing
                new HostLimiters(), AddressGuard.of(Map.of(), AddressGuard.Resolver.SYSTEM), null, Clock.systemUTC());
        Rehearsal.Outcome outcome = new ModelEngine(setup).rehearse(function, new LinkedHashMap<>(arguments));
        Result result = result(model, function, outcome, client, store, secrets);
        return new Result(result.function(), result.request(), result.items(), result.calls(), result.next(),
                result.endOfStream(), result.ends(), result.keptPage(), result.failure(), limits(outcome,
                configurationMap, secrets, client, result.request()), outcome.redirect(), crawled(outcome.crawled()));
    }

    // what became of a crawl's entry, as its record says it
    private static CrawledEntry crawled(Rehearsal.Crawled crawled) {
        if (crawled == null) {
            return null;
        }
        CrawlRecord written = crawled.crawlRecord();
        Links links = written.links();
        return new CrawledEntry(written.entry().url(), written.entry().depth(), written.outcome().label(),
                written.status(), written.kind(), written.code(), crawled.noindex(), crawled.nofollow(),
                written.overridden(), links == null ? null : links.total(), links == null ? List.of()
                : links.listed().stream().map(link -> new CrawledLink(link.url(), link.fate().label())).toList(),
                ROBOTS_NOT_READ);
    }

    // the limits that would hold for the host of the request the saved response answered, as the server's tasks
    // share the host limiter; the host is masked when the URL as shown does not show it
    private static HostLimitsPreview limits(Rehearsal.Outcome outcome, ConfigurationMap configuration,
                                            Secrets secrets, DryRunClient client, SentRequest shown) {
        io.descoped.dc.core.http.Request answered = client.answered();
        if (answered == null || shown == null) {
            return null;
        }
        if (outcome.refused() != null) {
            throw new DryRunRefusedException(outcome.refused());
        }
        // what the text says of the hosts, as the dry run filled it in: nothing is filled in again
        HostPreview preview = ModelEngine.preview(outcome.hostRules(), configuration, secrets.masking(),
                answered.url(), HostLimiters.shared());
        if (preview == null) {
            return null;
        }
        // a host the URL as shown masks is masked here too, and so is its state, which names it
        boolean shownHost = preview.host().equals(RunLimits.host(shown.url()));
        Caps caps = preview.caps();
        Signals signals = preview.signals();
        return new HostLimitsPreview(shownHost ? preview.host() : Masking.MASK, caps.atOnce(),
                caps.minSpacing() == null ? null : caps.minSpacing().toMillis(),
                preview.start(), signals.busy().stream().sorted().toList(),
                signals.blocked().stream().sorted().toList(),
                signals.blockedUnderBytes() == 0 ? null : signals.blockedUnderBytes(),
                preview.state() == null || !shownHost ? null
                        : io.descoped.dc.core.health.HostLimits.host(preview.host()).orElse(null),
                cost(outcome.hostRules().get(preview.host()), answered));
    }

    // the units of the host's budgets a request would spend before it is sent, or null when the host has no budget
    private static Integer cost(HostRules rules, io.descoped.dc.core.http.Request request) {
        if (rules == null || rules.budgets().isEmpty()) {
            return null;
        }
        io.descoped.dc.api.model.api.Cost line = rules.cost(request.method().name(), request.url());
        return line == null ? 1 : line.units();
    }

    private static Processor noProcessor(String name) {
        throw new IllegalStateException("A dry run runs no processor");
    }

    // what a dry run cannot do, said before anything runs
    private static void refuse(Specification model, String id, SavedResponse response, Map<String, ?> arguments) {
        Set<String> given = arguments.keySet();
        Function function = model.functions().get(id);
        if (function == null) {
            throw new DryRunRefusedException("The specification has no function '" + id + "'");
        }
        if (function instanceof Crawl) {
            refuseCrawl(id, arguments);
            return;
        }
        List<String> takes = new ArrayList<>(function.parameters());
        if (function instanceof Feed feed) {
            takes.add(feed.start().name());
        }
        for (String name : function.parameters()) {
            if (!given.contains(name)) {
                throw new DryRunRefusedException("The function '" + id + "' takes the parameter " + name
                        + ", and no argument gives it");
            }
        }
        for (String name : given) {
            if (!takes.contains(name)) {
                throw new DryRunRefusedException("The function '" + id + "' takes no parameter " + name
                        + (takes.isEmpty() ? ": it takes none" : ": it takes " + String.join(", ", takes)));
            }
        }
        if (function instanceof Feed feed && feed.start().isRequest() && !given.contains(feed.start().name())) {
            throw new DryRunRefusedException("The start of the feed '" + id + "' is a request, and a dry run has one"
                    + " answer, the page's: give the paging value as the argument " + feed.start().name());
        }
        Request request = firstRequest(model, id);
        List<Step> steps = new ArrayList<>();
        walk(request.steps(), steps);
        for (Step step : steps) {
            if (step instanceof ProcessStep process) {
                throw new DryRunRefusedException("The function '" + id + "' has a process step ('" + process.processor()
                        + "'): a dry run runs no processor, which is code dc does not see into and could send or store;"
                        + " try a function it calls, with what the processor yields given as its arguments");
            }
        }
        if (request.method() == Method.GET && request.retry() != null && request.retry().status() == response.status()) {
            throw new DryRunRefusedException("The saved response has the status " + response.status()
                    + ", which the retry while of the function '" + id + "' answers by sending the request again after "
                    + request.retry().every() + ": a dry run has one answer; save the answer that ends the retry");
        }
    }

    // a crawl takes the URL of its entry, a text, and its depth, a whole number from 0
    private static void refuseCrawl(String id, Map<String, ?> arguments) {
        for (Map.Entry<String, ?> argument : arguments.entrySet()) {
            Object value = argument.getValue();
            switch (argument.getKey()) {
                case "url" -> {
                    if (!(value instanceof String)) {
                        throw new DryRunRefusedException("The argument url of the crawl '" + id + "' is not a text");
                    }
                }
                case "depth" -> {
                    if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() < 0
                            || ((Number) value).longValue() > Integer.MAX_VALUE) {
                        throw new DryRunRefusedException("The argument depth of the crawl '" + id + "' is not a whole"
                                + " number from 0");
                    }
                }
                default -> throw new DryRunRefusedException("The crawl '" + id + "' takes no argument "
                        + argument.getKey() + ": it takes url and depth");
            }
        }
    }

    // every step, depth first, those under items and each too
    private static void walk(List<Step> steps, List<Step> all) {
        for (Step step : steps) {
            all.add(step);
            switch (step) {
                case Items items -> walk(items.steps(), all);
                case Each each -> walk(each.steps(), all);
                default -> {
                    // no step under it
                }
            }
        }
    }

    // the request of a function: a request function's own, or that of a page of a feed
    private static Request firstRequest(Specification model, String id) {
        return switch (model.functions().get(id)) {
            case Request request -> request;
            case Feed feed -> feed.page();
            case Crawl crawl -> throw new IllegalStateException("a dry run refuses the crawl " + crawl.id());
            case Journey journey -> throw new IllegalStateException("a dry run refuses the journey " + journey.id());
            case Connector connector -> throw new IllegalStateException("a dry run refuses the connector "
                    + connector.id());
        };
    }

    private static Result result(Specification model, String function, Rehearsal.Outcome outcome,
                                 DryRunClient client, DryRunStore store, Secrets secrets) {
        Masking masking = secrets.masking();
        Map<String, List<DryRunStore.Buffered>> buffered = store.buffered();
        Map<String, List<ReportedCall>> callsByPosition = new LinkedHashMap<>();
        List<ReportedCall> calls = new ArrayList<>();
        for (Rehearsal.Called called : outcome.calls()) {
            ReportedCall call = new ReportedCall(called.function(), masked(called.arguments(),
                    secrets.in(called.function())),
                    sent(called.request(), model.functions().get(called.function()), outcome, masking));
            if (called.position() == null) {
                calls.add(call);
            } else {
                callsByPosition.computeIfAbsent(called.position(), _ -> new ArrayList<>()).add(call);
            }
        }
        List<Item> items = new ArrayList<>();
        for (String position : outcome.positions()) {
            // a position the page gives twice shows what was buffered under it at its first item
            List<Stored> stored = new ArrayList<>();
            List<DryRunStore.Buffered> documents = buffered.remove(position);
            if (documents != null) {
                documents.forEach(document -> stored.add(stored(document, masking)));
            }
            List<ReportedCall> itemCalls = callsByPosition.remove(position);
            items.add(new Item(position, List.copyOf(stored), itemCalls == null ? List.of() : List.copyOf(itemCalls)));
        }
        return new Result(function, sent(client.answered(), model.functions().get(function), outcome, masking),
                List.copyOf(items), List.copyOf(calls), next(model.functions().get(function), outcome.next(), secrets.in(function)),
                outcome.endOfStream(), outcome.ends(),
                keptPage(model.functions().get(function), outcome.keptPage(), secrets.in(function)),
                failure(outcome.failure()), null, outcome.redirect(), null);
    }

    // the next paging value of a feed, masked when its name is secret
    private static Object next(Function function, Object next, Masking masking) {
        if (!(function instanceof Feed feed) || next == null) {
            return null;
        }
        Map<String, Object> named = new LinkedHashMap<>();
        named.put(feed.start().name(), next);
        return masking.variables(named).get(feed.start().name());
    }

    // the mark of the kept page, its paging values masked as the next value is when their name is secret
    private static String keptPage(Function function, String keptPage, Masking masking) {
        if (keptPage == null || !(function instanceof Feed feed) || !masking.isSecret(feed.start().name())) {
            return keptPage;
        }
        try {
            ObjectNode mark = (ObjectNode) KEPT.readTree(keptPage);
            mark.put("page", Masking.MASK);
            if (mark.hasNonNull("next")) {
                mark.put("next", Masking.MASK);
            }
            return KEPT.writeValueAsString(mark);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The mark of a kept page is plain JSON", e);
        }
    }

    // a request as a dry run shows it: its URL as the engine told it, with each name that is secret, each setting and
    // each call of a function written as the mask (the mask alone for a request the engine did not tell), and its
    // headers masked
    private static SentRequest sent(io.descoped.dc.core.http.Request request, Function function, Rehearsal.Outcome outcome,
                                    Masking masking) {
        if (request == null) {
            return null;
        }
        Map<String, List<String>> headers = new LinkedHashMap<>(masking.headers(request.headers().asMap()));
        String login = switch (function) {
            case Request own -> own.login();
            case Feed feed -> feed.page().login();
            case Crawl crawl -> crawl.login();
            case Journey _ -> null;
            case Connector connector -> connector.login();
        };
        return new SentRequest(request.method().name(), outcome.urls().getOrDefault(request, Masking.MASK),
                Collections.unmodifiableMap(headers), login, outcome.defaults().getOrDefault(request, Map.of()));
    }

    private static Stored stored(DryRunStore.Buffered document, Masking masking) {
        byte[] content = document.content();
        FetchInfo info = document.info();
        return new Stored(document.key(), document.entry(), info == null ? null : info.contentType(), content.length,
                sha256(content), text(content), masked(document.state(), masking));
    }

    // values under a secret name masked, in order; a value may be null
    private static Map<String, Object> masked(Map<String, ?> values, Masking masking) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(masking.variables(values)));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // the content as text, when it is UTF-8 and small
    private static String text(byte[] content) {
        if (content.length > TEXT_LIMIT) {
            return null;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException _) {
            return null;
        }
    }

    // the message of the failure and of each cause, the class named where a message is missing
    private static String failure(RuntimeException failure) {
        if (failure == null) {
            return null;
        }
        List<String> messages = new ArrayList<>();
        for (Throwable cause = failure; cause != null && messages.size() < 8; cause = cause.getCause()) {
            String message = cause.getMessage();
            messages.add(cause.getClass().getSimpleName() + (message == null ? "" : ": " + message));
        }
        return String.join("\ncaused by ", messages);
    }
}
