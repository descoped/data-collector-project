package io.descoped.dc.core.lower;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.BodyPart;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.FormEncoding;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusRetryWhile;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.Operation;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.ResponsePredicate;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.Validator;
import io.descoped.dc.api.plan.StepAddress;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lowers a {@link Request} to today's operation of its method: {@code Get}, {@code Post}, {@code Put} or
 * {@code Delete}. Its accepts become one {@code HttpStatusValidation}: each range of codes expanded to the codes it
 * holds that today's nodes know, a code with a {@code when} accepted when the query gives one of the values (a
 * {@code BodyContains} each), a code without one accepted whatever the body; without an accept, only 200. Its retry
 * becomes the {@code HttpStatusRetryWhile} of a get, the time between tries as a whole amount of one unit. Its body
 * becomes a {@code BodyPublisher}: a text as plain text, a form as URL encoded data, each signed by its identity when
 * it has a sign, and parts as a multipart body.
 */
final class RequestLowering {

    private static final String BODY = "body";
    private static final String ACCEPT = "accept";

    private final Map<String, JwtIdentity> identities;
    private final StepLowering steps;
    private final QueryLowering queries;
    private final Findings findings;

    RequestLowering(Map<String, JwtIdentity> identities, StepLowering steps, QueryLowering queries, Findings findings) {
        this.identities = identities;
        this.steps = steps;
        this.queries = queries;
        this.findings = findings;
    }

    /**
     * Lowers a request.
     *
     * @param request the request
     * @return the operation
     */
    Operation request(Request request) {
        StepAddress at = StepAddress.of(request.id());
        Template url = Values.template(request.url());
        Map<String, List<String>> headers = Values.headers(request.headers());
        List<Validator> validators = List.of(validation(request.accept(), at));
        StepLowering.FunctionSteps lowered = steps.function(request.id(), request.steps());
        Method method = request.method();
        if (method == Method.GET || method == Method.DELETE) {
            sendsNoBody(request, at);
        }
        if (method != Method.GET && request.retry() != null) {
            findings.error(LoweringCodes.RETRY_NOT_TAKEN, at, "retry", "Only a get retries while a status lasts");
        }
        return switch (method) {
            case GET -> new Get(request.id(), url, headers, retry(request.retry(), at), validators, lowered.nodes(),
                    lowered.returnVariables());
            case POST -> new Post(request.id(), url, headers, body(request, at), validators, lowered.nodes(),
                    lowered.returnVariables());
            case PUT -> new Put(request.id(), url, headers, body(request, at), validators, lowered.nodes(),
                    lowered.returnVariables());
            case DELETE -> new Delete(request.id(), url, headers, validators, lowered.nodes(),
                    lowered.returnVariables());
        };
    }

    private void sendsNoBody(Request request, StepAddress at) {
        if (request.body() != null) {
            findings.error(LoweringCodes.BODY_NOT_SENT, at, BODY, "A " + request.method() + " sends no body");
        }
    }

    // the codes each accept holds; a code accepted without a condition in one accept is accepted whatever the body
    private HttpStatusValidation validation(List<Accept> accepts, StepAddress at) {
        if (accepts.isEmpty()) {
            return new HttpStatusValidation(Map.of(HttpStatus.HTTP_OK, List.of()), List.of());
        }
        Map<HttpStatus, List<ResponsePredicate>> success = new LinkedHashMap<>();
        Set<HttpStatus> whateverTheBody = new LinkedHashSet<>();
        for (int i = 0; i < accepts.size(); i++) {
            Accept accept = accepts.get(i);
            StepAddress acceptAt = at.part(ACCEPT).index(i);
            List<ResponsePredicate> predicates = predicates(accept.when(), acceptAt.part("when"));
            for (HttpStatus status : statuses(accept.codes(), acceptAt)) {
                success.computeIfAbsent(status, _ -> new ArrayList<>()).addAll(predicates);
                if (accept.when() == null) {
                    whateverTheBody.add(status);
                }
            }
        }
        whateverTheBody.forEach(status -> success.put(status, List.of()));
        return new HttpStatusValidation(success, List.of());
    }

    // the codes of the ranges that today's nodes know, in order
    private List<HttpStatus> statuses(List<StatusRange> ranges, StepAddress acceptAt) {
        List<HttpStatus> statuses = new ArrayList<>();
        for (StatusRange range : ranges) {
            List<HttpStatus> known = HttpStatus.range(range.from(), range.to());
            if (known.isEmpty()) {
                findings.error(LoweringCodes.UNKNOWN_STATUS, acceptAt, "codes", "The range " + range.from() + ".."
                        + range.to() + " holds no status code today's nodes know");
            }
            statuses.addAll(known);
        }
        return statuses;
    }

    private List<ResponsePredicate> predicates(AcceptWhen when, StepAddress at) {
        if (when == null) {
            return List.of();
        }
        io.descoped.dc.api.node.Query query = queries.query(when.query(), at.part("query"));
        return when.values().stream().<ResponsePredicate>map(value -> new BodyContains(query, value)).toList();
    }

    private List<HttpStatusRetryWhile> retry(Retry retry, StepAddress at) {
        if (retry == null) {
            return List.of();
        }
        Optional<Values.Amount> every = Values.amount(retry.every());
        if (every.isEmpty()) {
            findings.error(LoweringCodes.OUT_OF_RANGE, at.part("retry"), "every",
                    "The time between tries is more than a whole number of one time unit holds");
            return List.of();
        }
        return List.of(new HttpStatusRetryWhile(retry.status(), every.get().unit(), every.get().amount()));
    }

    private BodyPublisher body(Request request, StepAddress at) {
        StepAddress bodyAt = at.part(BODY);
        return switch (request.body()) {
            case null -> null;
            case Text text -> new BodyPublisher(FormEncoding.TEXT_PLAIN, producer(text.value(), text.sign(), at),
                    null, List.of());
            case Form form -> new BodyPublisher(FormEncoding.APPLICATION_X_WWW_FORM_URLENCODED, null,
                    producer(form.value(), form.sign(), at), List.of());
            case Multipart multipart -> new BodyPublisher(FormEncoding.MULTIPART_FORM_DATA, null, null,
                    parts(multipart.parts(), bodyAt.part("parts")));
        };
    }

    private BodyPublisherProducer producer(Value value, Sign sign, StepAddress at) {
        if (sign == null) {
            return new StringBodyPublisherProducer(Values.template(value));
        }
        JwtIdentity identity = identities.get(sign.identity());
        if (identity == null) {
            findings.error(LoweringCodes.UNKNOWN_IDENTITY, at.part(BODY), "sign",
                    "The body is signed by an identity the specification does not have: " + sign.identity());
        }
        return new JwtTokenBodyPublisherProducer(identity, sign.bind(), Values.template(value));
    }

    private List<BodyPart> parts(List<Part> parts, StepAddress at) {
        List<BodyPart> bodyParts = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            bodyParts.add(new BodyPart(part.name(), Values.text(part.file()), Values.text(part.value()),
                    charset(part.charset(), at.index(i))));
        }
        return bodyParts;
    }

    // a part without a charset is UTF-8, as the builders make it
    private Charset charset(String name, StepAddress at) {
        if (name == null) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            findings.error(LoweringCodes.UNKNOWN_CHARSET, at, "charset", "The charset " + name + " is not known");
            return StandardCharsets.UTF_8;
        }
    }
}
