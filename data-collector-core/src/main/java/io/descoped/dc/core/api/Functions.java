package io.descoped.dc.core.api;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.core.engine.AcceptDefaults;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.JourneyRestarted;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.Page;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.Rehearsal;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.Secrets;
import io.descoped.dc.core.engine.Slot;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Runs the functions of a specification and their steps.
 * <p>
 * A call reads its arguments from the document of the frame it is made in (a function's own response, an item, or an
 * element of an {@code each}), each in the scope of the frame; with no document, it gives none. The called function
 * sees the parameters of the specification and its arguments, nothing else of its caller, and gives nothing back. A
 * request function fetches its response, and its steps read that response: so a call nested to any depth reads what
 * its own function fetched. A step after a call reads its own function's response.
 * <p>
 * A feed runs its pages ({@link FeedLoop}): each page is a {@code get} of the feed's URL with the page's paging value,
 * with the feed's headers, login, retry and accepts, and runs the feed's steps on its answer; its next value is read
 * once its items are counted, or after its steps when it has no items, and its stop after its steps. A page without
 * items reads neither: it ends the stream.
 * <p>
 * A journey, the start of its specification, runs its steps in the browser first ({@link StartRun}); its steps on
 * the page then run on the page the browser ended on, as a request function's steps on its response. A crawl and a
 * connector's walk are the start and the one function of their specifications, and run as their {@link StartRun}.
 * <p>
 * A {@code store} directly in an item stores the item, with its state, under the item's slot; anywhere else under the
 * item (in an {@code each}, or in a called function) it stores the response of its function. A {@code process} step
 * sets variables of the later steps of its function ({@link Processes}). The temporary file of an item stream is
 * deleted when the steps of its function have ended, however they end.
 * <p>
 * A run that debugs logs each response once it is fetched: its status and URL (masked), the variables (secret values
 * masked) and the body. In a dry run ({@link Rehearsal}) a call is told, with the request its function would send
 * first, and not followed, and nothing is logged; every other step runs as in a run.
 */
public final class Functions {

    private static final Logger LOG = LoggerFactory.getLogger(Functions.class);

    /**
     * The code of a run whose feed finds no value of a carry on the page its pass ends at: nothing of the pass's end is
     * kept, so the next run reads that page again.
     */
    static final String CARRY_MISSING = "carry.missing";

    /**
     * The code of a run whose feed carries a value longer than {@link #MOST_CARRIED} bytes.
     */
    public static final String CARRY_TOO_LONG = "carry.too-long";

    /**
     * The most bytes of a carried value, as text in UTF-8, which keeps the state of a page topic small.
     */
    public static final int MOST_CARRIED = 64 * 1024;

    private final Map<String, Function> functions;
    // the request of a page of each feed, and the request of its start when a request finds it, by the feed's id
    private final Map<String, Request> pages = new LinkedHashMap<>();
    // the page request of a feed with a restart line, which accepts its restart statuses too
    private final Map<String, Request> restarting = new LinkedHashMap<>();
    // in a run that goes on after the hand-over of a journey by requests, the statuses of its restart, which the first
    // request its steps send takes once; null when none waits
    private final AtomicReference<Restart> handOverRestart = new AtomicReference<>();
    private final Map<String, Request> starts = new LinkedHashMap<>();
    // the Accept dc sends with a function's request when its text sets none, by the function's id, and with the
    // request that finds a feed's start
    private final Map<String, String> accepts = new LinkedHashMap<>();
    private final Map<String, String> startAccepts = new LinkedHashMap<>();
    private final RequestSender sender;
    private final QueryRunner queries;
    private final Values values;
    private final ItemFanOut items;
    private final StreamWriter writer;
    private final TopicState committed;
    private final Processes processes;
    private final Secrets secrets;
    private final EngineEvents events;
    private final RunControl control;
    private final int readAhead;
    private final boolean debug;
    // the dry run the steps run in, or null in a run
    private final Rehearsal rehearsal;
    // the parameters a task gave a value, which wins over one a feed carries
    private final Set<String> given;
    // what the time a pass starts is read from
    private final Clock clock;
    // the runs of the specification's journey, its start, and of its crawl, which a journey that gives the crawl's
    // login its session stands beside; empty when it has neither
    private final List<StartRun> runs;
    // whether the steps of an items step reach a listing, worked out once for each step
    private final Map<Items, Boolean> nested = new ConcurrentHashMap<>();

    public Functions(Map<String, Function> functions, RequestSender sender, QueryRunner queries, Values values,
                     ItemFanOut items, StreamWriter writer, TopicState committed, Processes processes,
                     Secrets secrets, EngineEvents events, RunControl control, int readAhead, boolean debug,
                     Rehearsal rehearsal, List<StartRun> runs, Set<String> given, Clock clock) {
        this.given = given;
        this.clock = clock;
        this.functions = functions;
        this.sender = sender;
        this.queries = queries;
        this.values = values;
        this.items = items;
        this.writer = writer;
        this.committed = committed;
        this.processes = processes;
        this.secrets = secrets;
        this.events = events;
        this.control = control;
        this.readAhead = readAhead;
        this.debug = debug;
        this.rehearsal = rehearsal;
        this.runs = List.copyOf(runs);
        AcceptDefaults defaults = new AcceptDefaults(queries.compiled());
        functions.values().forEach(function -> {
            switch (function) {
                case Request request -> accepts.put(request.id(), defaults.of(request));
                case Feed feed -> {
                    pages.put(feed.id(), feed.page());
                    if (feed.restart() != null) {
                        restarting.put(feed.id(), restarting(feed.page(), feed.restart()));
                    }
                    accepts.put(feed.id(), defaults.ofPage(feed));
                    if (feed.start().isRequest()) {
                        starts.put(feed.id(), feed.startRequest());
                        startAccepts.put(feed.id(), defaults.ofStart(feed));
                    }
                }
                case Crawl _ -> {
                    // a crawl sends its own requests (its StartRun)
                }
                case Journey _ -> {
                    // a journey's browser opens its pages, or its requests are sent, by its StartRun
                }
                case Connector _ -> {
                    // a connector's walk sends its own requests (its StartRun)
                }
            }
        });
    }

    /**
     * Runs a function as the start of a run.
     *
     * @param id    the function's id
     * @param start the frame of the start
     */
    public void start(String id, Frame start) {
        run(functions.get(id), start.variables(), start.startOf(id));
    }

    /**
     * Runs a request function on its own, under a page that no feed reads: the one page of a dry run.
     *
     * @param id         the function's id
     * @param variables  its variables: the parameters of the specification and its own
     * @param parameters the values of the specification's parameters
     * @param page       the page
     */
    public void alone(String id, Map<String, Object> variables, Map<String, Object> parameters, Page page) {
        request((Request) functions.get(id), variables, Frame.start(variables, parameters).startOf(id), page, null,
                null);
    }

    /**
     * Sends the request of a request function, or of a feed's page, as a run sends it, and gives its answer. No step
     * runs on it, and a {@code retry while} is not followed: an answer with the status it waits out is accepted and
     * given as it is. The one answer is the caller's, which deletes its file.
     *
     * @param id        the id of a request function or a feed
     * @param variables its variables: the parameters of the specification and its own, and a feed's paging value
     * @return the answer
     */
    public Fetched fetch(String id, Map<String, Object> variables) {
        control.check();
        Request request = functions.get(id) instanceof Feed ? pages.get(id) : (Request) functions.get(id);
        return sender.send(waitedOut(request), accepts.get(id), variables, null, false);
    }

    // a request that also accepts the status its retry while waits out, so that such an answer is given, not refused
    private static Request waitedOut(Request request) {
        if (request.retry() == null) {
            return request;
        }
        int status = request.retry().status();
        // a request without accept accepts a 200 only, which it keeps beside the status waited out
        List<Accept> accept = new ArrayList<>(request.accept().isEmpty()
                ? List.of(new Accept(List.of(new StatusRange(200, 200)), null)) : request.accept());
        accept.add(new Accept(List.of(new StatusRange(status, status)), null));
        return new Request(request.id(), request.parameters(), request.method(), request.url(), request.login(),
                request.signer(), request.fetch(), request.headers(), request.body(), request.retry(), accept,
                request.steps());
    }

    /**
     * Runs one page of a feed.
     *
     * @param feed      the feed
     * @param variables the page's variables, with its paging value
     * @param caller    the frame the feed was called in
     * @param page      the page
     */
    public void page(Feed feed, Map<String, Object> variables, Frame caller, Page page) {
        control.check();
        if (page.isRestartable() && feed.restart() != null) {
            request(restarting.get(feed.id()), variables, caller, page, feed, feed.restart());
        } else {
            request(pages.get(feed.id()), variables, caller, page, feed, null);
        }
    }

    /**
     * The paging value of the first page of a feed that does not resume: its start's value, or what its start's query
     * reads from the answer to the start's request: the start's value as {@link Values#value} gives it.
     *
     * @param feed        the feed
     * @param variables   the feed's variables
     * @param caller      the frame the feed was called in
     * @param restartable whether the start's request is the first of a pass from what an earlier pass left, which the
     *                    source may refuse with a status of the feed's restart line
     * @return the value, or {@code null} when the start gives nothing
     * @throws Restarted when the source refused a restartable start with a status of the feed's restart line
     */
    public Object start(Feed feed, Map<String, Object> variables, Frame caller, boolean restartable) {
        Start start = feed.start();
        if (!start.isRequest()) {
            return values.value(start.value(), variables, "start");
        }
        control.check();
        Restart journey = handOverRestart.getAndSet(null);
        Request request = journey == null ? starts.get(feed.id()) : restarting(starts.get(feed.id()), journey);
        if (restartable) {
            request = restarting(request, feed.restart());
        }
        Retry retry = request.retry() != null ? request.retry() : caller.retry();
        Fetched fetched = sender.send(request, startAccepts.get(feed.id()), variables, retry, false);
        refusedAfterHandOver(journey, fetched);
        if (restartable && feed.restart().statuses().contains(fetched.response().statusCode())) {
            fetched.deleteFile();
            throw new Restarted(fetched.response().statusCode());
        }
        try {
            debug(feed.id(), caller.function(variables, fetched, retry));
            return queries.value(start.query(), fetched.document(), fetched.document(), variables);
        } finally {
            fetched.deleteFile();
        }
    }

    private void run(Function function, Map<String, Object> variables, Frame caller) {
        switch (function) {
            case Request request -> request(request, variables, caller, null, null, null);
            case Feed feed -> feed(feed, variables, caller);
            case Crawl crawlFunction -> crawl(crawlFunction);
            case Journey journeyFunction -> journey(journeyFunction, variables, caller);
            case Connector connector -> connector(connector);
        }
    }

    // a journey, the start function of its specification: its steps in the browser, then its steps on the page the
    // browser ended on, as a request function's on its response; or its requests, then its steps on the last answer,
    // which see the values its requests read
    private void journey(Journey function, Map<String, Object> variables, Frame caller) {
        StartRun start = startRun(function);
        if (start == null) {
            throw new IllegalStateException("The journey " + function.id() + " runs only as its specification's"
                    + " start");
        }
        Fetched page;
        try {
            page = start.run(sender);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
        if (page == null) {
            // only a crawl and a walk read no page, and neither is a journey
            throw new IllegalStateException("The journey " + function.id() + " did not end on a page");
        }
        // a run that goes on after the hand-over: the job the hand-over left may have expired, which the first
        // request of the steps tells with a restart status; the journey then starts over, once
        handOverRestart.set(start.afterHandOver());
        try {
            handOver(function, variables, caller, start, page);
        } catch (RuntimeException e) {
            JourneyRestarted refused = JourneyRestarted.in(e);
            if (refused == null) {
                throw e;
            }
            Fetched again;
            try {
                again = start.restart(sender, refused.status());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RunFailedException(interrupted);
            }
            handOver(function, variables, caller, start, again);
        } finally {
            handOverRestart.set(null);
        }
        start.ended();
        // a crawl beside the journey, whose login the journey gave its session, runs once the journey has ended
        for (Function other : functions.values()) {
            if (other instanceof Crawl crawl) {
                crawl(crawl);
            }
        }
    }

    // the hand-over: the steps of a journey on its page or its answer, which see the values its requests read
    private void handOver(Journey function, Map<String, Object> variables, Frame caller, StartRun start,
                          Fetched page) {
        Map<String, Object> seen = new LinkedHashMap<>(variables);
        seen.putAll(start.values());
        try {
            Frame frame = caller.function(seen, page, null);
            debug(function.id(), frame);
            steps(function.id(), function.steps(), frame, null, null, false);
        } finally {
            page.deleteFile();
        }
    }

    // the first request of the steps after a journey's hand-over in a run that goes on from it, answered with a status
    // of the journey's restart: the journey starts over
    private static void refusedAfterHandOver(Restart journey, Fetched fetched) {
        if (journey != null && journey.statuses().contains(fetched.response().statusCode())) {
            fetched.deleteFile();
            throw new JourneyRestarted(fetched.response().statusCode());
        }
    }

    // the run of a function that is not api's own, or null when there is none
    private StartRun startRun(Function function) {
        return runs.stream().filter(run -> run.isOf(function)).findFirst().orElse(null);
    }

    // a connector, the start function of its specification, the only one: its walk
    private void connector(Connector function) {
        StartRun start = startRun(function);
        if (start == null) {
            throw new IllegalStateException("The connector " + function.id() + " runs only as its specification's"
                    + " start");
        }
        try {
            start.run(sender);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
    }

    // a crawl, the start function of its specification, the only one
    private void crawl(Crawl function) {
        StartRun start = startRun(function);
        if (start == null) {
            throw new IllegalStateException("The crawl " + function.id() + " runs only as its specification's start");
        }
        try {
            start.run(sender);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
    }

    private void feed(Feed feed, Map<String, Object> variables, Frame caller) {
        control.feedStarted();
        events.feedStarted(feed.id(), readAhead);
        try {
            new FeedLoop(feed, caller, this, writer, committed, events, readAhead, secrets.in(feed.id()), given,
                    clock).run(variables);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } finally {
            control.feedEnded();
        }
    }

    // a call's variables: the specification's parameters, then each argument, read from the caller's document in the
    // caller's scope
    private Map<String, Object> arguments(Call call, Frame frame) {
        Map<String, Object> variables = new LinkedHashMap<>(frame.parameters());
        if (frame.document() != null) {
            call.arguments().forEach((name, query) -> variables.put(name,
                    queries.value(query, frame.document(), frame.responseDocument(), frame.variables())));
        }
        return variables;
    }

    // a request function, or the page of a feed: its request, then its steps on its response; then the file of an
    // item stream is deleted
    private void request(Request request, Map<String, Object> variables, Frame caller, Page page, Feed feed,
                         Restart restart) {
        Retry retry = request.method() == Method.GET && request.retry() != null ? request.retry() : caller.retry();
        Restart journey = handOverRestart.getAndSet(null);
        Request sent = journey == null ? request : restarting(request, journey);
        Fetched fetched = sender.send(sent, accepts.get(request.id()), variables, retry, streamsItems(request));
        refusedAfterHandOver(journey, fetched);
        if (restart != null && restart.statuses().contains(fetched.response().statusCode())) {
            fetched.deleteFile();
            throw new Restarted(fetched.response().statusCode());
        }
        try {
            Frame frame = caller.function(variables, fetched, retry);
            debug(request.id(), frame);
            steps(request.id(), request.steps(), frame, page, feed, request.method() == Method.GET);
        } finally {
            fetched.deleteFile();
        }
    }

    // a request that also accepts the statuses of a restart, a feed's or a journey's, so that such an answer is read,
    // not refused
    public static Request restarting(Request page, Restart restart) {
        // a page without accept accepts a 200 only, which it keeps beside the restart statuses
        List<Accept> accept = new ArrayList<>(page.accept().isEmpty()
                ? List.of(new Accept(List.of(new StatusRange(200, 200)), null)) : page.accept());
        accept.add(new Accept(restart.statuses().stream().map(status -> new StatusRange(status, status)).toList(),
                null));
        return new Request(page.id(), page.parameters(), page.method(), page.url(), page.login(), page.signer(),
                page.fetch(), page.headers(), page.body(), page.retry(), accept, page.steps());
    }

    private static boolean streamsItems(Request request) {
        return request.steps().stream().anyMatch(step -> step instanceof Items items && items.split() instanceof StreamItems);
    }

    // the steps of a request function, or of a journey on its page; its items run in a group of their own, which ends
    // with the function; a failure of a get's own steps is told as the get's
    private void steps(String id, List<Step> steps, Frame frame, Page page, Feed feed, boolean get) {
        boolean hasItems = steps.stream().anyMatch(Items.class::isInstance);
        try (TaskGroup group = hasItems ? TaskGroup.failFast() : null) {
            ownSteps(id, steps, frame, group, page, feed, get);
            if (group != null) {
                group.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
    }

    // the steps that run on the function's thread, which are a page's when it has one; a failure of one of them is the
    // failure of a get, and one of an item is not
    private void ownSteps(String id, List<Step> steps, Frame frame, TaskGroup group, Page page, Feed feed,
                          boolean get) {
        try {
            if (page != null) {
                page.fetched(frame.response());
            }
            Next next = new Next(feed, frame);
            runSteps(id, steps, frame, group, page, next);
            if (page != null) {
                boolean stop = false;
                if (!page.isEndOfStream()) {
                    next.run();
                    stop = feed != null && feed.stop() != null
                            && Stops.holds(feed, queries, frame.document(), frame.responseDocument(),
                            frame.variables());
                }
                boolean endsPass = !page.isCut() && (page.isEndOfStream() || next.value == null || stop);
                if (endsPass && feed != null && page.listing() != null && !feed.carry().isEmpty()) {
                    page.carried(carried(feed, frame, page.listing()));
                }
                page.stepsDone(next.value, stop);
            }
        } catch (RuntimeException e) {
            if (get) {
                events.getFailed(Masking.url(frame.response().shown().url()), e);
            }
            throw e;
        }
    }

    // the values a feed's pass carries to the next, read on the page where it ends; each is stored, so it must be found
    // and fit, and a message names the feed and the value, never what it holds
    private Map<String, Object> carried(Feed feed, Frame frame, Listing listing) {
        Map<String, Object> carried = new LinkedHashMap<>();
        for (Carry carry : feed.carry()) {
            if (carry.value() instanceof CarryStarted started) {
                carried.put(carry.name(), time(started, listing.started()));
            } else if (carry.value() instanceof CarryQuery(var query)) {
                Object value = queries.value(query, frame.responseDocument(), frame.responseDocument(),
                        frame.variables());
                if (value == null) {
                    throw new RunFailedException(CARRY_MISSING + ": The feed '" + feed.id() + "' found no value for"
                            + " its carry " + carry.name() + " on the last page of its pass");
                }
                if (ValueText.of(value).getBytes(StandardCharsets.UTF_8).length > MOST_CARRIED) {
                    throw new RunFailedException(CARRY_TOO_LONG + ": The carry " + carry.name() + " of the feed '"
                            + feed.id() + "' is longer than " + MOST_CARRIED + " bytes");
                }
                carried.put(carry.name(), value);
            }
        }
        return carried;
    }

    // a carried time: when the pass started, less its overlap, in its pattern and zone, which the checks read
    private static String time(CarryStarted started, Instant at) {
        Instant time = started.minus() == null ? at : at.minus(started.minus());
        return DateTimeFormatter.ofPattern(started.patternOrDefault(), Locale.ROOT)
                .withZone(ZoneId.of(started.zoneOrDefault())).format(time);
    }

    // the next value of the page of a feed, read once, from its response
    private final class Next implements Runnable {
        private final Feed feed;
        private final Frame frame;
        private boolean read;
        private Object value;

        Next(Feed feed, Frame frame) {
            this.feed = feed;
            this.frame = frame;
        }

        @Override
        public void run() {
            if (feed != null && !read) {
                read = true;
                value = queries.next(feed.next(), "the feed '" + feed.id() + "'", frame.responseDocument(),
                        frame.responseDocument(), frame.variables());
            }
        }
    }

    // the steps in order; the next value is read at the items; a response without items ends the steps. The items of a
    // request function or a journey are a list (a listing of one page); those of a feed's page are the feed's
    private void runSteps(String id, List<Step> steps, Frame frame, TaskGroup group, Page page, Runnable next) {
        for (int index = 0; index < steps.size(); index++) {
            Step step = steps.get(index);
            int at = index;
            if (step instanceof Items itemsStep) {
                Listing listing = page != null ? page.listing() : list(id, frame);
                boolean reaches = nested.computeIfAbsent(itemsStep,
                        written -> reachesListing(written.steps(), new HashSet<>()));
                if (!items.run(itemsStep, id, frame, group, page, listing, reaches, next,
                        item -> item(itemsStep, item, at))) {
                    return;
                }
            } else {
                step(step, frame, at);
            }
        }
    }

    // whether steps reach a listing: items of their own, or a call, directly, in an each or through the requests it
    // calls, to a feed or to a function with items. An item that reaches one runs even when its entry is skipped as
    // written, so that its listing resumes; the others make no request then
    private boolean reachesListing(List<Step> steps, Set<String> seen) {
        for (Step step : steps) {
            boolean reaches = switch (step) {
                case Items _ -> true;
                case Each each -> reachesListing(each.steps(), seen);
                case Call call -> seen.add(call.target()) && switch (functions.get(call.target())) {
                    case Feed _ -> true;
                    case Request request -> reachesListing(request.steps(), seen);
                    default -> false;
                };
                default -> false;
            };
            if (reaches) {
                return true;
            }
        }
        return false;
    }

    // the listing of the items of a request function or a journey, as its call path reaches them
    private Listing list(String id, Frame frame) {
        Function function = functions.get(id);
        Map<String, List<Value>> headers = function instanceof Request request ? request.headers() : Map.of();
        String declared = Listing.values(function.parameters(), headers, frame.variables(), secrets.in(id));
        try {
            return Listing.of(Listing.LIST, frame.path(), id, declared, committed);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
    }

    private void item(Items itemsStep, Frame item, int at) {
        for (Step step : itemsStep.steps()) {
            step(step, item, at);
        }
    }

    // a step starts only while the run is not stopped; a call's path names the index of the step it is in, at
    private void step(Step step, Frame frame, int at) {
        control.check();
        switch (step) {
            case Call call -> call(call, frame, at);
            case StoreStep store -> store(store, frame);
            case Each each -> each(each, frame, at);
            case ProcessStep process -> processes.run(process, frame);
            case Items _ -> throw new IllegalStateException("A checked model has no " + step.kind() + " here");
        }
    }

    // a call runs its function; in a dry run it is told, with the request its function would send first, and not
    // followed
    private void call(Call call, Frame frame, int at) {
        Map<String, Object> arguments = arguments(call, frame);
        if (rehearsal == null) {
            run(functions.get(call.target()), arguments, frame.called(at, call.target()));
        } else {
            rehearsal.called(call, arguments, firstRequest(call, arguments, frame.parameters()), frame.slot());
        }
    }

    // the request a called function sends first: a request function's own, a feed's start request, or the request of
    // a feed's first page from its start's value
    private io.descoped.dc.core.http.Request firstRequest(Call call, Map<String, Object> arguments,
                                                         Map<String, Object> parameters) {
        return switch (functions.get(call.target())) {
            case Request request -> sender.request(request, accepts.get(request.id()), arguments);
            case Feed feed -> feed.start().isRequest()
                    ? sender.request(starts.get(feed.id()), startAccepts.get(feed.id()), arguments)
                    : sender.request(pages.get(feed.id()), accepts.get(feed.id()), FeedLoop.pageVariables(feed,
                    arguments, start(feed, arguments, Frame.start(arguments, parameters), false)));
            case Crawl function -> throw new IllegalStateException("The crawl " + function.id() + " is the only"
                    + " function of its specification: nothing calls it");
            case Journey function -> throw new IllegalStateException("The journey " + function.id() + " is the"
                    + " start of its specification: nothing calls it");
            case Connector function -> throw new IllegalStateException("The connector " + function.id() + " is the"
                    + " only function of its specification: nothing calls it");
        };
    }

    // stores at the position of the item the frame is under: the item itself with its state, or the function's response
    private void store(StoreStep store, Frame frame) {
        Slot slot = frame.slot();
        if (frame.isItem()) {
            Map<String, Object> state = new LinkedHashMap<>();
            store.state().forEach((name, value) ->
                    state.put(name, values.fillPublic(value, frame.variables(), "state[" + name + "]")));
            String key = values.fillPublic(store.key(), frame.variables(), "contentKey");
            writer.entry(slot, key, frame.document().bytes(), frame.response().info(), state);
        } else {
            String key = values.fillPublic(store.key(), frame.variables(), "contentKey");
            writer.document(slot, key, frame.body(), frame.response().info());
        }
    }

    // the steps of an each run on each element of its split, in order, each element in a frame of its own
    private void each(Each each, Frame frame, int at) {
        for (Doc part : queries.items(each.split(), frame.document(), frame.variables())) {
            // the element is written before its steps run, as it was split
            part.bytes();
            Frame element = frame.element(part);
            for (Step step : each.steps()) {
                step(step, element, at);
            }
        }
    }

    // a response of a run that debugs, at INFO: the URL masked, the variables masked, the body; nothing in a dry run,
    // whose response and variables its caller sent
    private void debug(String function, Frame frame) {
        if (!debug || rehearsal != null || !LOG.isInfoEnabled()) {
            return;
        }
        String variables = secrets.in(function).variables(frame.variables()).entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(", "));
        // the URL as it is shown, so what a secret, a setting or a call wrote in it is masked
        String url = Masking.url(frame.response().shown().finalUrl());
        int status = frame.response().response().statusCode();
        byte[] body = frame.body();
        LOG.info("\nState:\n\tURL [{}]: {}\n\tVariables: {}\n\tBody: {}", status, url, variables,
                body == null ? "" : new String(body, StandardCharsets.UTF_8));
    }
}
