package io.descoped.dc.core.engine;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.http.HttpErrorException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The answers a request accepts: without {@code accept}, a 200 only; with it, each known status code of its ranges,
 * either whatever the body, or when a query of the body gives one of the values of its {@code when}. A code one
 * {@code accept} takes without a {@code when} is accepted whatever another one says. Any other answer fails the
 * attempt with an {@link HttpErrorException}, whose message masks the URL's query and the secret headers and gives
 * the body by its size and type only.
 */
final class Acceptance {

    private static final Logger LOG = LoggerFactory.getLogger(Acceptance.class);

    private final Map<Integer, List<AcceptWhen>> accepted = new LinkedHashMap<>();
    private final QueryRunner queries;
    private final Masking masking;

    Acceptance(List<Accept> accepts, QueryRunner queries, Masking masking) {
        this.queries = queries;
        this.masking = masking;
        if (accepts.isEmpty()) {
            accepted.put(HttpStatus.HTTP_OK.code(), List.of());
            return;
        }
        Set<Integer> whateverTheBody = new LinkedHashSet<>();
        for (Accept accept : accepts) {
            for (StatusRange range : accept.codes()) {
                for (HttpStatus status : HttpStatus.range(range.from(), range.to())) {
                    List<AcceptWhen> conditions = accepted.computeIfAbsent(status.code(), _ -> new ArrayList<>());
                    if (accept.when() == null) {
                        whateverTheBody.add(status.code());
                    } else {
                        conditions.add(accept.when());
                    }
                }
            }
        }
        whateverTheBody.forEach(code -> accepted.put(code, List.of()));
    }

    /**
     * Checks an answer.
     *
     * @param request   the request
     * @param response  the answer
     * @param variables the variables, which a query's bindings read
     * @throws HttpErrorException if the answer is not accepted
     * @throws RuntimeException   the failure of a query that cannot read the body
     */
    void check(Request request, Response response, Map<String, Object> variables) {
        int status = response.statusCode();
        List<AcceptWhen> conditions = accepted.get(status);
        if (conditions != null && (conditions.isEmpty() || anyHolds(conditions, response, variables))) {
            return;
        }
        throw refused(request, response, status);
    }

    /**
     * Whether an {@code accept} takes a status code, whatever the body or when its query holds.
     *
     * @param status the status code
     * @return {@code true} when one does
     */
    boolean takes(int status) {
        return accepted.containsKey(status);
    }

    private boolean anyHolds(List<AcceptWhen> conditions, Response response, Map<String, Object> variables) {
        for (AcceptWhen when : conditions) {
            String result = queries.text(when.query(), Doc.of(response.body()), response.body(), variables);
            for (String value : when.values()) {
                if (value.equals(result)) {
                    return true;
                }
            }
        }
        return false;
    }

    // the message reaches logs and /health: secret headers are masked, and the body is given by length and type only
    private HttpErrorException refused(Request request, Response response, int status) {
        // a server may answer with a code HttpStatus does not list: it is reported with its number
        String reason = HttpStatus.find(status).map(HttpStatus::reason).orElse("Unknown status");
        if (LOG.isDebugEnabled()) {
            LOG.debug("Body of the response with status {} from {}:\n{}", status, Masking.url(response.url()),
                    new String(response.body(), StandardCharsets.UTF_8));
        }
        return new HttpErrorException(String.format(
                "Error dealing with response: %s [%s] %s%nBody: %s%nRequestHeaders:[%n\t%s%n]%nResponseHeaders:[%n\t%s%n]",
                Masking.url(response.url()), status, reason, Masking.body(response.body(), response.headers()),
                headers(request.headers().asMap()), headers(response.headers().asMap())));
    }

    private String headers(Map<String, List<String>> headers) {
        return masking.headers(headers).entrySet().stream()
                .map(entry -> entry.getKey() + ": " + String.join("\n\t", entry.getValue()))
                .collect(Collectors.joining("\n\t"));
    }
}
