package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.limits.HostRules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What a dry run of one page records of the engine ({@code ModelEngine.rehearse} of the executor): the positions of the
 * page's items, in the page's order (of a crawl, its one entry's), what became of a crawl's entry, each call a step makes, which is told here in place of running the called function,
 * the URL of each request made, as a dry run shows it, the headers dc would add to it, and what the text says of each
 * host as the run filled it in.
 * The function's own request, and what its items store, are what the setup's client and content store get. A run has
 * none.
 */
public final class Rehearsal implements Page.Listener {

    /**
     * A call a step made, which the dry run did not follow.
     *
     * @param position  the position of the item the call is under, or {@code null} for a call outside the items
     * @param function  the id of the called function
     * @param arguments the call's own arguments, in its order, as they were read
     * @param request   the request the called function would send first: its own, a feed's start request, or that
     *                  of a feed's first page
     */
    public record Called(String position, String function, Map<String, Object> arguments, Request request) {
    }

    /**
     * What became of the one entry of a crawl's dry run, as the record a run writes says it, and what its page says.
     *
     * @param url        the canonical URL of the entry
     * @param depth      its depth
     * @param outcome    the label of what became of it
     * @param status     the status of the saved response, or {@code null} when it was not read as an answer
     * @param kind       the kind of its document, or {@code null} when none was read
     * @param code       the code of a redirect not followed or a body refused, or {@code null}
     * @param noindex    whether the page says {@code noindex}, in a robots meta element or an {@code X-Robots-Tag}
     * @param nofollow   whether the page says {@code nofollow}
     * @param overridden whether the override lifted a directive of its page
     * @param links      how many links its page has, or {@code null} when they were not read
     * @param listed     the links its record lists, each with the label of its fate; a dry run reads no robots.txt,
     *                   so no link is disallowed
     */
    public record Crawled(String url, int depth, String outcome, Integer status, String kind, String code,
                          boolean noindex, boolean nofollow, boolean overridden, Integer links, List<Link> listed) {

        /**
         * A link of the page and its fate.
         *
         * @param url  its canonical URL, or {@code null} when it is no URL of a crawl
         * @param fate the label of its fate
         */
        public record Link(String url, String fate) {
        }
    }

    /**
     * What the steps of the page did.
     *
     * @param positions   the positions of the page's items, in the page's order; empty when it has none
     * @param calls       the calls, those of one item in its order; items run at once, so the calls of two items come
     *                    in no fixed order
     * @param next        the paging value of the feed's next page, or {@code null} when there is none, it is not read
     *                    yet, or the function is no feed
     * @param endOfStream whether the page found no items, which ends the stream
     * @param ends        whether the feed ends at the page: its next value is {@code null}, or its stop holds; or
     *                    {@code null} when the function is no feed, or the page ended the stream or failed
     * @param keptPage    the mark the page's record would have in the page topic (its kind, key and fields, without
     *                    the state), or {@code null} when it is not kept
     * @param failure     the failure that ended the steps, or {@code null}
     * @param urls        the URL of each request made, by the request (the same object), as a dry run shows it: the
     *                    URL filled in, with each name that is secret, each setting and each call of a function
     *                    written as the mask
     * @param defaults    the headers dc would add to each request made, by the request (the same object): their
     *                    values by name
     * @param hostRules   what the text says of each host, by host, filled in once as a run fills it; empty when the
     *                    text says nothing, or when filling it in failed
     * @param refused     why the limits of the text cannot be had (a {@code limits for} whose origin, filled in, is
     *                    not an origin or names a host another block has), as a run would fail before its first
     *                    request; or {@code null}
     * @param redirect    the origin the saved response redirects to, which a run would follow and a dry run does not,
     *                    or {@code null} when it is no redirect dc follows
     * @param crawled     what became of a crawl's entry, or {@code null} when the function is no crawl, or the dry run
     *                    failed before the entry was fetched
     */
    public record Outcome(List<String> positions, List<Called> calls, Object next, boolean endOfStream,
                          Boolean ends, String keptPage, RuntimeException failure, Map<Request, String> urls,
                          Map<Request, Map<String, String>> defaults, Map<String, HostRules> hostRules, String refused,
                          String redirect, Crawled crawled) {
    }

    private final List<String> positions = Collections.synchronizedList(new ArrayList<>());
    private final List<Called> calls = Collections.synchronizedList(new ArrayList<>());
    private final Map<Request, String> urls = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<Request, Map<String, String>> defaults = Collections.synchronizedMap(new IdentityHashMap<>());
    // the rules of the hosts and why they could not be had, set together, once
    private final AtomicReference<HostLimitsGiven> limits = new AtomicReference<>(new HostLimitsGiven(Map.of(), null));
    // the origin a saved response redirects to, or null
    private final AtomicReference<String> redirect = new AtomicReference<>();
    // what became of a crawl's entry, or null
    private final AtomicReference<Crawled> crawled = new AtomicReference<>();

    // what the text says of each host, filled in as a run fills it, and why it could not be (or null)
    private record HostLimitsGiven(Map<String, HostRules> rules, String refused) {
    }

    public Rehearsal() {
        // filled as the steps run
    }

    // a call a step made, told in place of running it
    public void called(Call call, Map<String, Object> variables, Request request, Slot slot) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        call.arguments().keySet().forEach(name -> arguments.put(name, variables.get(name)));
        calls.add(new Called(slot == null ? null : slot.position(), call.target(), arguments, request));
    }

    // the URL of a request made, as a dry run shows it, and the headers dc would add to it
    void shown(Request request, String url, Map<String, String> added) {
        urls.put(request, url);
        defaults.put(request, Collections.unmodifiableMap(new LinkedHashMap<>(added)));
    }

    // the origin a saved response redirects to, which a dry run does not follow
    void redirected(String origin) {
        redirect.compareAndSet(null, origin);
    }

    // what became of a crawl's entry
    public void crawled(Crawled entry) {
        crawled.set(entry);
    }

    // what the text says of each host, as the engine filled it in, or why it could not
    public void hostRules(Map<String, HostRules> rules, String why) {
        limits.set(new HostLimitsGiven(Map.copyOf(rules), why));
    }

    // what the steps did, once they have ended
    public Outcome outcome(Page page, Boolean ends, String keptPage, RuntimeException failure) {
        Object next = page == null ? null : page.next();
        boolean endOfStream = page != null && page.isEndOfStream();
        Map<Request, String> shown;
        synchronized (urls) {
            shown = Collections.unmodifiableMap(new IdentityHashMap<>(urls));
        }
        Map<Request, Map<String, String>> added;
        synchronized (defaults) {
            added = Collections.unmodifiableMap(new IdentityHashMap<>(defaults));
        }
        synchronized (positions) {
            synchronized (calls) {
                HostLimitsGiven given = limits.get();
                return new Outcome(List.copyOf(positions), List.copyOf(calls), next, endOfStream,
                        failure == null ? ends : null, failure == null ? keptPage : null, failure, shown,
                        added, given.rules(), given.refused(), redirect.get(), crawled.get());
            }
        }
    }

    /**
     * The page's items are counted: their positions are kept.
     *
     * @param items the positions, in the page's order
     */
    @Override
    public void expected(List<String> items) {
        positions.addAll(items);
    }

    /**
     * Positions of the page were released: nothing to do, no feed reads ahead.
     *
     * @param count how many
     */
    @Override
    public void released(int count) {
        // no feed reads ahead
    }

    /**
     * Something about the page changed: nothing to do, no feed waits for it.
     */
    @Override
    public void changed() {
        // no feed waits for the page
    }
}
