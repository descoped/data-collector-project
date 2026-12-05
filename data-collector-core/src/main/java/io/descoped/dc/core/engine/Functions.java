package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Console;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.executor.CommittedPositions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Runs the functions of a specification and their steps.
 * <p>
 * A call reads its arguments, in order, from the document of the frame it is made in (a function's own response, an
 * item, or an element of an {@code each}), each argument seeing those before it; with no document, it sets none. Its
 * {@code require} names must then be set. The called function sees the caller's variables and its arguments, and
 * gives nothing back. A request function fetches its response, and its steps read that response: so a call nested to
 * any depth reads what its own function fetched. A step after a call reads its own function's response.
 * <p>
 * A {@code store} directly in an item stores the item, with its state, under the item's slot; anywhere else under the
 * item (in an {@code each}, or in a called function) it stores the response of its function. The {@code next} values
 * of a function are read after its items are counted, or where the first {@code next} is when it has no items. A
 * {@code process} step sets variables of the later steps of its function ({@link Processes}).
 * <p>
 * The temporary file of an item stream is deleted when the steps of its function have ended, however they end.
 * <p>
 * In a dry run ({@link Rehearsal}) a call is told, with the request its function would send first, and not followed,
 * and a {@code console} logs nothing; every other step runs as in a run.
 */
final class Functions {

    private static final Logger LOG = LoggerFactory.getLogger(Functions.class);

    private final Map<String, Function> functions;
    private final RequestSender sender;
    private final QueryRunner queries;
    private final Expressions expressions;
    private final ItemFanOut items;
    private final StreamWriter writer;
    private final CommittedPositions committed;
    private final Processes processes;
    private final Masking masking;
    private final EngineEvents events;
    private final RunControl control;
    // the dry run the steps run in, or null in a run
    private final Rehearsal rehearsal;

    Functions(Map<String, Function> functions, RequestSender sender, QueryRunner queries, Expressions expressions,
              ItemFanOut items, StreamWriter writer, CommittedPositions committed, Processes processes,
              Masking masking, EngineEvents events, RunControl control, Rehearsal rehearsal) {
        this.functions = functions;
        this.sender = sender;
        this.queries = queries;
        this.expressions = expressions;
        this.items = items;
        this.writer = writer;
        this.committed = committed;
        this.processes = processes;
        this.masking = masking;
        this.events = events;
        this.control = control;
        this.rehearsal = rehearsal;
    }

    /**
     * Runs a function as the start of a run.
     *
     * @param id    the function's id
     * @param start the frame of the start
     */
    void start(String id, Frame start) {
        run(functions.get(id), start.variables(), start);
    }

    /**
     * Runs a request function on its own, under a page that no paginate reads: the one page of a dry run.
     *
     * @param id        the function's id
     * @param variables its variables
     * @param page      the page
     */
    void alone(String id, Map<String, Object> variables, Page page) {
        request((Request) functions.get(id), variables, Frame.start(variables), page);
    }

    /**
     * Runs the call of a paginate's page.
     *
     * @param call      the call
     * @param variables the page's variables, with its cursor
     * @param document  the document the call's arguments read, or {@code null}
     * @param body      the body {@code body} reads, or {@code null}
     * @param caller    the frame the paginate was called in
     * @param page      the page
     */
    void page(Call call, Map<String, Object> variables, Doc document, byte[] body, Frame caller, Page page) {
        control.check();
        Map<String, Object> arguments = arguments(call, variables, document, body);
        if (functions.get(call.target()) instanceof Request request) {
            request(request, arguments, caller, page);
        } else {
            run(functions.get(call.target()), arguments, caller);
        }
    }

    private void run(Function function, Map<String, Object> variables, Frame caller) {
        switch (function) {
            case Request request -> request(request, variables, caller, null);
            case Paginate paginate -> paginate(paginate, variables, caller);
        }
    }

    private void paginate(Paginate paginate, Map<String, Object> variables, Frame caller) {
        control.paginateStarted();
        events.paginateStarted(paginate.id(), paginate.readAhead());
        try {
            new PageLoop(paginate, caller, this, writer, committed, expressions, events).run(variables);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } finally {
            control.paginateEnded();
        }
    }

    // a call's variables: the caller's, then each argument, read from the caller's document
    private Map<String, Object> arguments(Call call, Map<String, Object> callers, Doc document, byte[] body) {
        Map<String, Object> variables = new LinkedHashMap<>(callers);
        if (document != null) {
            call.arguments().forEach((name, query) -> variables.put(name, queries.value(query, document, body, variables)));
        }
        for (String name : call.require()) {
            if (!variables.containsKey(name)) {
                throw new ExecutionException(String.format("Required input variable: '%s' NOT found!", name));
            }
        }
        return variables;
    }

    // a request function: its request, then its steps on its response; then the file of an item stream is deleted
    private void request(Request request, Map<String, Object> variables, Frame caller, Page page) {
        Retry retry = request.method() == Method.GET && request.retry() != null ? request.retry() : caller.retry();
        Fetched fetched = sender.send(request, variables, retry, streamsItems(request));
        try {
            steps(request, caller.function(variables, fetched, retry), page);
        } finally {
            fetched.deleteFile();
        }
    }

    private static boolean streamsItems(Request request) {
        return request.steps().stream().anyMatch(step -> step instanceof Items items && items.split() instanceof StreamItems);
    }

    // the steps of a request function; its items run in a group of their own, which ends with the function
    private void steps(Request request, Frame frame, Page page) {
        boolean hasItems = request.steps().stream().anyMatch(Items.class::isInstance);
        Map<String, Object> next = new LinkedHashMap<>();
        try (TaskGroup group = hasItems ? TaskGroup.failFast() : null) {
            ownSteps(request, frame, group, page, next);
            if (group != null) {
                group.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExecutionException(e);
        }
    }

    // the steps that run on the function's thread, which are a page's when it has one; a failure of one of them is the
    // failure of a get, and one of an item is not
    private void ownSteps(Request request, Frame frame, TaskGroup group, Page page, Map<String, Object> next) {
        try {
            if (page != null) {
                if (page.isKept() && page.cursor() == null) {
                    throw new ExecutionException(String.format(
                            "Unable to resolve position for function %s.addPageContent(%s)!", request.id(), "cursor"));
                }
                page.fetched(frame.response());
            }
            runSteps(request, frame, group, page, next);
            if (page != null) {
                page.stepsDone(next);
            }
        } catch (RuntimeException e) {
            if (request.method() == Method.GET) {
                events.getFailed(Masking.url(frame.response().info().getUrl()), e);
            }
            throw e;
        }
    }

    // the steps in order: the next values are read once, at the items or at the first next; a response without items
    // ends the steps
    private void runSteps(Request request, Frame frame, TaskGroup group, Page page, Map<String, Object> next) {
        boolean nextRead = false;
        for (Step step : request.steps()) {
            if (step instanceof Items itemsStep) {
                nextRead = true;
                if (!items.run(itemsStep, request.id(), frame, group, page, () -> next(request, frame, next),
                        item -> item(itemsStep, item))) {
                    return;
                }
            } else if (!(step instanceof Next)) {
                step(step, frame);
            } else if (!nextRead) {
                nextRead = true;
                next(request, frame, next);
            }
        }
    }

    // every next of the function, read from its response, in order; each is a variable of its later steps
    private void next(Request request, Frame frame, Map<String, Object> next) {
        for (Step step : request.steps()) {
            if (step instanceof Next(String name, io.descoped.dc.api.model.Query query)) {
                Object value = queries.value(query, Doc.of(frame.body()), frame.body(), frame.variables());
                frame.variables().put(name, value);
                next.put(name, value);
            }
        }
    }

    private void item(Items itemsStep, Frame item) {
        for (Step step : itemsStep.steps()) {
            step(step, item);
        }
    }

    // a step starts only while the run is not stopped
    private void step(Step step, Frame frame) {
        control.check();
        switch (step) {
            case Call call -> call(call, frame);
            case Store store -> store(store, frame);
            case Each each -> each(each, frame);
            case Console _ -> console(frame);
            case ProcessStep process -> processes.run(process, frame);
            case Items _, Next _ -> throw new IllegalStateException("A checked model has no " + step.kind() + " here");
        }
    }

    // a call runs its function; in a dry run it is told, with the request its function would send first, and not
    // followed
    private void call(Call call, Frame frame) {
        Map<String, Object> arguments = arguments(call, frame.variables(), frame.document(), frame.body());
        if (rehearsal == null) {
            run(functions.get(call.target()), arguments, frame);
        } else {
            rehearsal.called(call, arguments, firstRequest(call, arguments, frame), frame.slot());
        }
    }

    // the request a called function sends first: a request function's own, or that of a paginate's first page, whose
    // call reads its arguments from the document of the frame the paginate is called in
    private io.descoped.dc.api.http.Request firstRequest(Call call, Map<String, Object> arguments, Frame frame) {
        return switch (functions.get(call.target())) {
            case Request request -> sender.request(request, arguments);
            case Paginate paginate -> {
                Map<String, Object> page = new LinkedHashMap<>(arguments);
                page.put(paginate.cursor().alias(), PageLoop.cursor(paginate, arguments));
                yield firstRequest(paginate.page(), arguments(paginate.page(), page, frame.document(), frame.body()),
                        frame);
            }
        };
    }

    // stores at the position of the item the frame is under: the item itself with its state, or the function's response
    private void store(Store store, Frame frame) {
        Slot slot = frame.slot();
        if (frame.isItem()) {
            Map<String, Object> state = new LinkedHashMap<>();
            store.state().forEach((name, value) ->
                    state.put(name, expressions.fill(value, frame.variables(), "state[" + name + "]")));
            String key = expressions.fill(store.key(), frame.variables(), "contentKey");
            writer.entry(slot, key, frame.document().bytes(), frame.response().info(), state);
        } else {
            String key = expressions.fill(store.key(), frame.variables(), "contentKey");
            writer.document(slot, key, frame.body(), frame.response().info());
        }
    }

    // the steps of an each run on each element of its split, in order, each element in a frame of its own
    private void each(Each each, Frame frame) {
        DocumentParserFeature parser = QueryRunner.parser(each.split());
        for (Object part : queries.list(each.split(), frame.document(), frame.variables())) {
            Frame element = frame.element(new Doc(part, parser.serialize(part)));
            for (Step step : each.steps()) {
                step(step, element);
            }
        }
    }

    // the state at a step, at DEBUG: the URL masked, the variables masked, the document; nothing in a dry run, whose
    // response and variables its caller sent
    private void console(Frame frame) {
        if (rehearsal != null || !LOG.isDebugEnabled()) {
            return;
        }
        String variables = masking.variables(frame.variables()).entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(", "));
        String url = frame.response() == null ? "N/A" : Masking.url(frame.response().response().url());
        int status = frame.response() == null ? -1 : frame.response().response().statusCode();
        byte[] body = frame.document() == null ? new byte[0] : frame.document().bytes();
        LOG.debug("\nState:\n\tURL [{}]: {}\n\tVariables: {}\n\tBody: {}", status, url, variables,
                body == null ? "" : new String(body, StandardCharsets.UTF_8));
    }
}
