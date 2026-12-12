package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A faulty model with a marker in every text of a template, an expression and a query: it trips every check, and the
 * marker is in no message.
 */
class ModelChecksSecretsTest {

    private static final String MARKER = "s3cr3t-marker";
    private static final Template TEMPLATE = new Template(MARKER);
    private static final FunctionCall CALL = new FunctionCall("sign", "hmac", List.of(TEMPLATE));
    private static final LanguageQuery QUERY = new LanguageQuery("jq", MARKER, null, Map.of());
    private static final String LIST = "list";
    private static final String DOCUMENT = "document";
    private static final String LOOP = "loop";
    private static final String ARGUMENT = "argument";

    @Test
    void noMessageShowsTheTextOfATemplateACallOrAQuery() {
        List<Diagnostic> diagnostics = ModelChecks.check(faulty(LIST));
        diagnostics.forEach(diagnostic -> assertFalse(diagnostic.message().contains(MARKER), diagnostic::toString));
        List<Diagnostic> withoutStart = ModelChecks.check(faulty("missing"));
        withoutStart.forEach(diagnostic -> assertFalse(diagnostic.message().contains(MARKER), diagnostic::toString));
        Set<String> codes = new TreeSet<>();
        diagnostics.forEach(diagnostic -> codes.add(diagnostic.code()));
        withoutStart.forEach(diagnostic -> codes.add(diagnostic.code()));
        Set<String> expected = new TreeSet<>(Set.of(ModelCheckCodes.NO_START_FUNCTION, ModelCheckCodes.UNKNOWN_FUNCTION,
                ModelCheckCodes.CYCLE, ModelCheckCodes.UNKNOWN_AUTH, ModelCheckCodes.MORE_THAN_ONE_ITEMS,
                ModelCheckCodes.NESTED_ITEMS, ModelCheckCodes.NEXT_NAME, ModelCheckCodes.STORE_OUTSIDE_ITEMS,
                ModelCheckCodes.MISPLACED_STREAM_ITEMS, ModelCheckCodes.UNREACHABLE_FUNCTION,
                ModelCheckCodes.HEADER_CASE, ModelCheckCodes.MISSING_ARGUMENT, ModelCheckCodes.UNKNOWN_ARGUMENT,
                ModelCheckCodes.START_PARAMETERS, ModelCheckCodes.RESERVED_NAME, ModelCheckCodes.NAME_TAKEN,
                AuthCodes.CYCLE, AuthCodes.RESERVED_CLAIM, AuthCodes.NOT_AN_ISSUER));
        assertEquals(expected, codes, () -> diagnostics.stream().map(String::valueOf)
                .collect(Collectors.joining("\n")));
    }

    private static Specification faulty(String start) {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        headers.put("Authorization", List.of(TEMPLATE));
        headers.put("authorization", List.of(CALL));
        LanguageQuery nested = new LanguageQuery("regex", MARKER, QUERY, Map.of());
        Call call = new Call(DOCUMENT, Map.of(ARGUMENT, nested));
        Text body = new Text(TEMPLATE);
        Request list = new Request(LIST, List.of("first"), Method.POST, TEMPLATE, "nobody", null, null, headers, body,
                null,
                List.of(new Accept(List.of(new StatusRange(200, 200)), new AcceptWhen(QUERY, List.of(MARKER)))),
                List.of(
                        new StoreStep(TEMPLATE, Map.of("state", CALL)),
                        new Items(QUERY, new StreamItems(StreamFormat.JSON), Map.of("variable", nested), List.of(
                                new Items(QUERY, QUERY, Map.of(), List.of()),
                                call)),
                        new Items(QUERY, QUERY, Map.of(), List.of()),
                        new Each(QUERY, List.of(new Call("unknown", Map.of(ARGUMENT, QUERY)))),
                        new Call(LOOP, Map.of())));
        Request document = new Request(DOCUMENT, List.of("needed"), Method.GET, CALL, null, null, null, Map.of(), null, null,
                List.of(),
                List.of(new Items(QUERY, QUERY, Map.of(), List.of(new Call(DOCUMENT, Map.of())))));
        Feed loop = new Feed(LOOP, List.of(), TEMPLATE, null, null, null, Map.of(), null, List.of(), Start.get("from",
                TEMPLATE, nested),
                List.of(new Call(LIST, Map.of(ARGUMENT, QUERY))), new Next("next", nested),
                new Stop(QUERY, Comparison.EQUAL, nested), List.of(), null);
        Request unused = new Request("unused", List.of("key"), Method.GET, TEMPLATE, null, null, null, Map.of(), null, null,
                List.of(), List.of());
        Map<String, Function> functions = new LinkedHashMap<>();
        for (Function function : List.of(list, document, loop, unused)) {
            functions.put(function.id(), function);
        }
        return new Specification("test", "test", Map.of(), new Template("topic"), Map.of("variable", CALL), Source.unlimited(new Template("https://example.org"), headers, null),
                List.of(new OAuthLogin("oauth", TEMPLATE, TEMPLATE, new ClientProof(ClientProof.Kind.CERTIFICATE, "bundle"), OAuthGrant.JWT_BEARER, null, null, null, TEMPLATE, null,
                                List.of(TEMPLATE), Map.of("iss", TEMPLATE), Audience.ISSUER, null, null, List.of()),
                        new RequestLogin("ring", List.of(new LoginRequest(Method.GET, TEMPLATE, "ring", headers, null,
                                null, null, List.of(), List.of(), null)), headers, List.of())), functions, start);
    }
}
