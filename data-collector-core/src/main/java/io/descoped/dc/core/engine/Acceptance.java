package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.http.HttpErrorException;
import io.descoped.dc.core.http.HttpStatus;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.core.security.Masking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The answers a request accepts: without {@code accept}, a 200 only; with it, each status code of its ranges,
 * either whatever the body, or when a query of the body gives one of the values of its {@code when}. A code one
 * {@code accept} takes without a {@code when} is accepted whatever another one says. Any other answer fails the
 * attempt with an {@link HttpErrorException}, whose message masks the URL (what a secret, a setting or a call wrote
 * in it, and its query's values), the secret headers, and gives the body by its size and type only.
 */
final class Acceptance {

    private static final Logger LOG = LoggerFactory.getLogger(Acceptance.class);

    private final Map<Integer, List<AcceptWhen>> accepted = new LinkedHashMap<>();
    private final QueryRunner queries;
    private final Masking masking;
    // the URL of an answer as a message may show it
    private final UnaryOperator<String> shown;

    Acceptance(List<Accept> accepts, QueryRunner queries, Masking masking, UnaryOperator<String> shown) {
        this.queries = queries;
        this.masking = masking;
        this.shown = shown;
        if (accepts.isEmpty()) {
            accepted.put(HttpStatus.HTTP_OK.code(), List.of());
            return;
        }
        Set<Integer> whateverTheBody = new LinkedHashSet<>();
        for (Accept accept : accepts) {
            for (StatusRange range : accept.codes()) {
                for (int code = range.from(); code <= range.to(); code++) {
                    List<AcceptWhen> conditions = accepted.computeIfAbsent(code, _ -> new ArrayList<>());
                    if (accept.when() == null) {
                        whateverTheBody.add(code);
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
     * @param url       the URL dc sent the request that got the answer to: the request's, or the last hop's of its
     *                  redirects, as the text and the redirects gave it (never another base URL the host mapping
     *                  sends it to)
     * @param variables the variables, which a query's bindings read
     * @throws HttpErrorException if the answer is not accepted
     * @throws RuntimeException   the failure of a query that cannot read the body
     */
    void check(Request request, Response response, String url, Map<String, Object> variables) {
        int status = response.statusCode();
        List<AcceptWhen> conditions = accepted.get(status);
        if (conditions != null && (conditions.isEmpty() || anyHolds(conditions, response, variables))) {
            return;
        }
        throw refused(request, response, url, status);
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
        Doc document = Doc.response(response.body(),
                DocumentKind.of(FetchedResponse.contentType(response), response.body()));
        for (AcceptWhen when : conditions) {
            String result = queries.text(when.query(), document, document, variables);
            for (String value : when.values()) {
                if (value.equals(result)) {
                    return true;
                }
            }
        }
        return false;
    }

    // the message reaches logs and /health: secret headers are masked, and the body is given by length and type only
    private HttpErrorException refused(Request request, Response response, String url, int status) {
        // a code without a name is reported with its number
        String reason = HttpStatus.find(status).map(HttpStatus::reason).orElse("Unknown status");
        if (LOG.isDebugEnabled()) {
            LOG.debug("Body of the response with status {} from {}:\n{}", status, Masking.url(shown.apply(url)),
                    new String(response.body(), StandardCharsets.UTF_8));
        }
        return new HttpErrorException(String.format(
                "Error dealing with response: %s [%s]\u00A0%s%nBody: %s%nRequestHeaders:[%n\t%s%n]%nResponseHeaders:[%n\t%s%n]",
                Masking.url(shown.apply(url)), status, reason, Masking.body(response.body(), response.headers()),
                headers(request.headers().asMap()), headers(response.headers().asMap())));
    }

    private String headers(Map<String, List<String>> headers) {
        return masking.headers(headers).entrySet().stream()
                .map(entry -> entry.getKey() + ": " + String.join("\n\t", entry.getValue()))
                .collect(Collectors.joining("\n\t"));
    }
}
