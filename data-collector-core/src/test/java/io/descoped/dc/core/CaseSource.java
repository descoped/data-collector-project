package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The source a made-up case calls: the script of the scripted source for one run. It answers the pages of the case's
 * feed, the document of each entry and the referrals nested in it, all made up from the positions, and the fault of
 * the case when the run has one. A document holds the fields and the parts of its entry, so a call or an {@code each}
 * reads the same values from the entry and from the document (X13, I2).
 * <p>
 * The requests the source answers:
 * <ul>
 * <li>{@code /pages?page=p}: the page {@code p}; a page after the last one is empty;</li>
 * <li>{@code /feed?from=n}: the entries from the position {@code n} to the end of its page; from a position after the
 * last one, an empty page;</li>
 * <li>{@code /list}: every entry;</li>
 * <li>{@code /docs/n}, {@code /refs/rn} and {@code /refs2/sn}: the document of the entry {@code n} and its two
 * referrals, whatever the method.</li>
 * </ul>
 */
final class CaseSource {

    private static final String DOCS = "/docs/";
    private static final String REFS = "/refs/";
    private static final String REFS2 = "/refs2/";
    private static final String FROM = "from";
    private static final String JSON_NEXT = "\"next\": \"";
    private static final int REFUSED = 500;

    private final CaseShape shape;
    private final CaseFault fault;
    private final Runnable stop;
    private final AtomicInteger count = new AtomicInteger();
    private final List<byte[]> streamed = new CopyOnWriteArrayList<>();
    // the requests a busy host answered 429, by identity
    private final Set<Received> busied = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    /**
     * A source for one run.
     *
     * @param shape the shape of the case
     * @param fault the fault the run meets, or {@link CaseFault#NONE}
     * @param stop  what stops the run, for a fault of kind {@link Kind#STOP}
     */
    CaseSource(CaseShape shape, CaseFault fault, Runnable stop) {
        this.shape = shape;
        this.fault = fault;
        this.stop = stop;
    }

    /**
     * The answer to a request; the request that a stop names stops the run before it is answered.
     *
     * @param request the request
     * @return the answer
     */
    Answer answer(Received request) {
        int number = count.incrementAndGet();
        Answer answer;
        if (number == shape.requests().busy()) {
            busied.add(request);
            answer = Answer.text(429, "Busy");
        } else {
            answer = slowed(route(request), request);
        }
        if (fault.kind() == Kind.STOP && number == fault.at()) {
            stop.run();
        }
        return answer;
    }

    /**
     * The headers of the answer to a request, beside its content type: {@code Retry-After: 0} on the answer of a busy
     * host whose request number is odd.
     *
     * @param request the request
     * @return the headers
     */
    Map<String, String> headers(Received request) {
        return busied.contains(request) && shape.requests().busy() % 2 == 1 ? Map.of("Retry-After", "0") : Map.of();
    }

    // a document of a slow host comes late
    private Answer slowed(Answer answer, Received request) {
        int slow = shape.requests().slow();
        if (slow == 0 || !request.path().startsWith(DOCS) || answer.delay().toMillis() >= slow) {
            return answer;
        }
        return answer.after(Duration.ofMillis(slow));
    }

    /**
     * The bodies of the item streams the source sent, whose files a run must not leave in the temporary directory
     * (X4).
     *
     * @return the bodies
     */
    List<byte[]> streamed() {
        return List.copyOf(streamed);
    }

    private Answer route(Received request) {
        String path = request.path();
        if (path.startsWith(DOCS)) {
            return document(Integer.parseInt(path.substring(DOCS.length())), request);
        }
        if (path.startsWith(REFS)) {
            return referral(Integer.parseInt(path.substring(REFS.length() + 1)), 2);
        }
        if (path.startsWith(REFS2)) {
            return referral(Integer.parseInt(path.substring(REFS2.length() + 1)), 3);
        }
        return switch (path) {
            case "/pages" -> pageByNumber(Integer.parseInt(request.query("page")), request);
            case "/feed" -> pageByPosition(Integer.parseInt(request.query(FROM)), request);
            case "/list" -> list(request);
            default -> Answer.text(404, "Not found");
        };
    }

    // ---- pages ----

    private Answer pageByNumber(int page, Received request) {
        int pages = shape.pages().size();
        boolean expression = shape.paging().stopWhen();
        // an XML page with entries always links to the next: an XPath that finds nothing fails (X27, X28), so an XML
        // feed ends with an empty page without a link
        boolean linked = expression || shape.format() == Format.XML && page < pages;
        String next = page < pages - 1 || linked ? String.valueOf(page + 1) : null;
        Answer faulted = pageFault(page, request, next);
        if (faulted != null) {
            return faulted;
        }
        if (page >= pages) {
            return page(List.of(), next, "page");
        }
        if (page == shape.bare()) {
            return withoutItems(next);
        }
        int first = shape.first(page);
        return page(range(first, first + shape.pages().get(page) - 1), next, "page");
    }

    private Answer pageByPosition(int from, Received request) {
        int entries = shape.entries();
        boolean expression = shape.paging().stopWhen();
        if (from > entries) {
            return page(List.of(), expression ? String.valueOf(from) : null, FROM);
        }
        int page = shape.pageOf(from);
        int last = shape.first(page) + shape.pages().get(page) - 1;
        String next = last < entries || expression || shape.format() == Format.XML ? String.valueOf(last + 1) : null;
        Answer faulted = pageFault(page, request, next);
        if (faulted != null) {
            return faulted;
        }
        return page(range(from, last), next, FROM);
    }

    private Answer list(Received request) {
        Answer faulted = pageFault(0, request, null);
        if (faulted != null) {
            return faulted;
        }
        List<Integer> positions = range(1, shape.entries());
        if (shape.split() == Split.STREAM) {
            String body = entries(positions, shape.format() == Format.JSON ? ", " : "");
            Answer answer = shape.format() == Format.JSON ? Answer.json("[" + body + "]") : Answer.xml("<feed>" + body + "</feed>");
            streamed.add(answer.body());
            return answer;
        }
        return page(positions, null, null);
    }

    // the answer of a page that the fault hits, or null
    private Answer pageFault(int page, Received request, String next) {
        boolean retried = shape.requests().retry() == Retry.PAGE;
        if (fault.at() != page) {
            return null;
        }
        return switch (fault.kind()) {
            case PAGE_STATUS -> Answer.text(REFUSED, "Refused");
            case NOT_A_DOCUMENT -> shape.format() == Format.JSON ? Answer.json("not a document") : Answer.xml("not a document");
            case MISSING_ITEMS -> withoutItems(next);
            case RETRIED_TO_SUCCESS, RETRIED_TO_FAILURE -> retried ? retry(request) : null;
            default -> null;
        };
    }

    private static Answer withoutItems(String next) {
        return Answer.json(next == null ? "{}" : "{" + JSON_NEXT + next + "\"}");
    }

    private Answer page(List<Integer> positions, String next, String parameter) {
        if (shape.format() == Format.JSON) {
            String items = "{\"items\": [" + entries(positions, ", ") + "]";
            return Answer.json(items + (next == null ? "" : ", " + JSON_NEXT + next + "\"") + "}");
        }
        String link = next == null ? "" : "<link rel=\"next\" href=\"" + EngineCase.ORIGIN + "/"
                + ("page".equals(parameter) ? "pages" : "feed") + "?" + parameter + "=" + next + "\"/>";
        return Answer.xml("<feed>" + link + entries(positions, "") + "</feed>");
    }

    private String entries(List<Integer> positions, String separator) {
        return positions.stream().map(this::entry).collect(Collectors.joining(separator));
    }

    // an entry; the entry the fault names has no field its key reads
    private String entry(int position) {
        boolean keyless = fault.kind() == Kind.ITEM_WITHOUT_KEY && fault.at() == position;
        if (shape.format() == Format.JSON) {
            String key = keyless ? "" : "\"id\": \"%d\", \"code\": \"item-%d\", \"prev\": \"%d\", ".formatted(position, position, position - 1);
            return "{" + key + "\"name\": \"n%d\", \"ref\": \"r%d\", \"ref2\": \"s%d\", \"parts\": %s}"
                    .formatted(position, position, position, parts(position));
        }
        String key = keyless ? "" : "<id>%d</id><code>item-%d</code><prev>%d</prev>".formatted(position, position, position - 1);
        return "<entry>" + key + "<name>n%d</name><ref>r%d</ref><ref2>s%d</ref2></entry>".formatted(position, position, position);
    }

    private static String parts(int position) {
        return IntStream.range(0, position % 3).mapToObj(part -> "{\"part\": \"" + position + "-" + part + "\"}")
                .collect(Collectors.joining(", ", "[", "]"));
    }

    // ---- documents ----

    private Answer document(int position, Received request) {
        Answer faulted = documentFault(position, request);
        if (faulted != null) {
            return faulted;
        }
        return documentOf(position, 200, null);
    }

    private Answer documentFault(int position, Received request) {
        Kind kind = fault.kind();
        if (kind == Kind.PAGE_OF_FAILURES && shape.pageOf(position) == fault.at()) {
            return Answer.text(REFUSED, "Refused");
        }
        if (kind == Kind.STOP_AT_PUBLISH && position == fault.at() - 1) {
            return documentOf(position, 200, null).after(Duration.ofMillis(fault.count()));
        }
        if (fault.at() != position) {
            return null;
        }
        return switch (kind) {
            case DOCUMENT_STATUS -> fault.count() == 404 ? documentOf(position, 404, "other") : Answer.text(REFUSED, "Refused");
            case ACCEPTED_STATUS -> documentOf(position, 404, CaseText.TAKEN);
            case RETRIED_TO_SUCCESS, RETRIED_TO_FAILURE -> shape.requests().retry() == Retry.DOCUMENT ? retry(request) : null;
            default -> null;
        };
    }

    private Answer documentOf(int position, int status, String error) {
        if (shape.format() == Format.JSON) {
            String errorField = error == null ? "" : ", \"error\": \"" + error + "\"";
            return Answer.json(status, "{\"id\": \"%d\", \"name\": \"n%d\", \"ref\": \"r%d\", \"ref2\": \"s%d\", \"parts\": %s%s}"
                    .formatted(position, position, position, position, parts(position), errorField));
        }
        String errorField = error == null ? "" : "<error>" + error + "</error>";
        return xml(status, "<doc><id>%d</id><name>n%d</name><ref>r%d</ref><ref2>s%d</ref2>%s</doc>"
                .formatted(position, position, position, position, errorField));
    }

    private Answer referral(int position, int level) {
        if (fault.kind() == Kind.NESTED_STATUS && fault.at() == position && fault.count() == level) {
            return Answer.text(REFUSED, "Refused");
        }
        if (shape.format() == Format.JSON) {
            return Answer.json(level == 2 ? "{\"ref\": \"r%d\", \"ref2\": \"s%d\"}".formatted(position, position)
                    : "{\"ref2\": \"s%d\"}".formatted(position));
        }
        return Answer.xml(level == 2 ? "<referral><ref>r%d</ref><ref2>s%d</ref2></referral>".formatted(position, position)
                : "<referred><ref2>s%d</ref2></referred>".formatted(position));
    }

    // 503 for the first count requests of the line, then the answer as it should be, or a refusal
    private Answer retry(Received request) {
        if (request.repeat() < fault.count()) {
            return Answer.text(CaseText.RETRY_STATUS, "Not yet");
        }
        return fault.kind() == Kind.RETRIED_TO_FAILURE ? Answer.text(REFUSED, "Refused") : null;
    }

    private static Answer xml(int status, String xml) {
        Answer answer = Answer.xml(xml);
        return new Answer(status, answer.contentType(), answer.body(), answer.delay());
    }

    private static List<Integer> range(int from, int to) {
        List<Integer> positions = new ArrayList<>();
        for (int position = from; position <= to; position++) {
            positions.add(position);
        }
        return positions;
    }

    /**
     * The script of the source as text, for the message of a case that differs: the pages, an example of each kind of
     * answer, and the fault.
     *
     * @return the text
     */
    String describe() {
        StringBuilder text = new StringBuilder();
        text.append("a feed of ").append(shape.entries()).append(" entries in ").append(shape.format())
                .append(" pages of ").append(shape.pages()).append(" entries");
        if (shape.bare() >= 0) {
            text.append(", page ").append(shape.bare()).append(" without its items field");
        }
        text.append('\n').append("first page: ").append(example(firstRequest()));
        if (shape.item().depth() > 0 && shape.entries() > 0) {
            text.append('\n').append("/docs/1: ").append(example(DOCS + 1));
        }
        if (shape.requests().busy() > 0) {
            text.append('\n').append("busy: request ").append(shape.requests().busy()).append(" is answered 429")
                    .append(shape.requests().busy() % 2 == 1 ? " with Retry-After: 0" : "");
        }
        if (shape.requests().slow() > 0) {
            text.append('\n').append("slow: each document is answered after ").append(shape.requests().slow())
                    .append(" ms");
        }
        text.append('\n').append("fault: ").append(fault);
        return text.toString();
    }

    private String firstRequest() {
        if (!shape.feeds()) {
            return "/list";
        }
        return shape.paging().byPosition() ? "/feed?from=1" : "/pages?page=0";
    }

    private String example(String target) {
        CaseSource quiet = new CaseSource(shape, CaseFault.NONE, () -> {
        });
        Answer answer = quiet.route(new Received("GET", target, Map.of(), new byte[0], Instant.EPOCH, 0, 1));
        return answer.status() + " " + new String(answer.body(), StandardCharsets.UTF_8);
    }
}
