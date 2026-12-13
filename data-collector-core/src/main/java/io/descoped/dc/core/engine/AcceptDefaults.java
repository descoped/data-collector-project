package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.query.CompiledQueries;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code Accept} dc sends with a request whose text sets none: what reads the answer decides it, as the model says
 * before anything is sent. When every query that reads the response is of one language, it is that language's own
 * ({@link QueryLanguage#accept()}). Otherwise it is {@link #ANY}: nothing reads the answer (it is only stored), queries
 * of more than one kind do, its {@code body} is read as it is, a processor, whose code dc does not see into, may read
 * it, or an item stream ({@code json-items}, {@code xml-items}) reads it: that is a file, often one the source serves
 * under a media type of its own, such as {@code application/gzip}, and refuses to give as JSON or XML. A query that
 * reads an item, or an element of an {@code each}, reads no answer; {@code body} reads it wherever it stands.
 */
public final class AcceptDefaults {

    /**
     * Any media type.
     */
    static final String ANY = "*/*";
    /**
     * JSON: what the requests dc makes for an {@code oauth} login are answered with.
     */
    static final String JSON = "application/json";
    /**
     * A page of a crawl: HTML first, then any document, which a crawl stores raw.
     */
    public static final String CRAWL = "text/html, application/xhtml+xml;q=0.9, */*;q=0.8";
    /**
     * A sitemap of a crawl: XML, or a list of URLs in text or gzip.
     */
    public static final String SITEMAP = "application/xml, text/xml;q=0.9, */*;q=0.8";
    /**
     * The {@code robots.txt} of an origin of a crawl.
     */
    public static final String ROBOTS = "text/plain, */*;q=0.8";

    private final CompiledQueries queries;

    public AcceptDefaults(CompiledQueries queries) {
        this.queries = queries;
    }

    /**
     * Of a request function: its steps, and the queries its {@code accept} lines read the answer with.
     *
     * @param request the function
     * @return the {@code Accept}
     */
    public String of(Request request) {
        Set<String> read = new LinkedHashSet<>();
        steps(request.steps(), true, read);
        accepts(request.accept(), read);
        return one(read);
    }

    /**
     * Of a page of a feed: its steps, its {@code next}, its {@code stop}, its {@code carry} and its {@code accept}
     * lines.
     *
     * @param feed the feed
     * @return the {@code Accept}
     */
    public String ofPage(Feed feed) {
        Set<String> read = new LinkedHashSet<>();
        steps(feed.steps(), true, read);
        query(feed.next().query(), true, read);
        if (feed.stop() != null) {
            query(feed.stop().left(), true, read);
            query(feed.stop().right(), true, read);
        }
        feed.carry().forEach(carry -> {
            if (carry.value() instanceof CarryQuery(var query)) {
                query(query, true, read);
            }
        });
        accepts(feed.accept(), read);
        return one(read);
    }

    /**
     * Of the request that finds the start of a feed: the start's query and the feed's {@code accept} lines.
     *
     * @param feed a feed whose start is a request
     * @return the {@code Accept}
     */
    public String ofStart(Feed feed) {
        Set<String> read = new LinkedHashSet<>();
        query(feed.start().query(), true, read);
        accepts(feed.accept(), read);
        return one(read);
    }

    /**
     * Of a request of a login: its {@code next} values, its {@code expires} and its {@code accept} lines.
     *
     * @param request the request
     * @return the {@code Accept}
     */
    public String of(LoginRequest request) {
        Set<String> read = new LinkedHashSet<>();
        for (Next next : request.next()) {
            query(next.query(), true, read);
        }
        if (request.expires() != null) {
            query(request.expires(), true, read);
        }
        accepts(request.accept(), read);
        return one(read);
    }

    /**
     * Of a request of a journey by requests: its {@code next} values, its {@code wait for} and its {@code accept}
     * lines, and, of its last request, the steps the journey hands over to, which read its answer.
     *
     * @param request  the request
     * @param handOver the journey's steps when the request is its last, else none
     * @return the {@code Accept}
     */
    public String of(JourneyRequest request, List<Step> handOver) {
        Set<String> read = new LinkedHashSet<>();
        for (Next next : request.next()) {
            query(next.query(), true, read);
        }
        if (request.until() != null) {
            query(request.until().left(), true, read);
            query(request.until().right(), true, read);
        }
        steps(handOver, true, read);
        accepts(request.accept(), read);
        return one(read);
    }

    private static String one(Set<String> read) {
        return read.size() == 1 ? read.iterator().next() : ANY;
    }

    private void accepts(List<Accept> accepts, Set<String> read) {
        for (Accept accept : accepts) {
            if (accept.when() != null) {
                query(accept.when().query(), true, read);
            }
        }
    }

    // onResponse: whether the steps read the response, and not an item or an element of it
    private void steps(List<Step> steps, boolean onResponse, Set<String> read) {
        for (Step step : steps) {
            switch (step) {
                case Items(Query split, Query key, Map<String, Query> variables, List<Step> itemSteps) -> {
                    query(split, onResponse, read);
                    query(key, false, read);
                    variables.values().forEach(variable -> query(variable, false, read));
                    steps(itemSteps, false, read);
                }
                case Each(Query split, List<Step> eachSteps) -> {
                    query(split, onResponse, read);
                    steps(eachSteps, false, read);
                }
                case Call call -> call.arguments().values().forEach(argument -> query(argument, onResponse, read));
                case ProcessStep _ -> read.add(ANY);
                case StoreStep _ -> {
                    // what is stored is taken as the source gives it
                }
            }
        }
    }

    private void query(Query query, boolean onResponse, Set<String> read) {
        switch (query) {
            case LanguageQuery written -> {
                QueryLanguage language = queries.language(written.language());
                if (language.readsInput()) {
                    query(written.input(), onResponse, read);
                } else if (onResponse) {
                    read.add(language.accept());
                }
            }
            case ResponseBody _ -> read.add(ANY);
            case StreamItems _ when onResponse -> read.add(ANY);
            case StreamItems _ -> {
                // an item stream read from an item reads no document of the response
            }
            case Reference _ -> {
                // a name reads no document
            }
            case Literal _ -> {
                // nor does a literal
            }
        }
    }
}
