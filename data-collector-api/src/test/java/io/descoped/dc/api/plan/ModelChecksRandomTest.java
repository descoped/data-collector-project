package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 500 random small models, valid by the records and wired at random (calls to any function or to none, cycles,
 * steps anywhere, json-items anywhere, headers in any case): the checks never throw, always end, give the same
 * diagnostics twice, and give only their own codes.
 */
class ModelChecksRandomTest {

    private static final long SEED = 20261204L;
    private static final int MODELS = 500;
    private static final List<String> IDS = List.of("a", "b", "c", "d", "e");
    private static final String UNKNOWN = "x";
    private static final String NEXT = "next";
    private static final String VALUE = "v";

    @Test
    void randomModelsNeverMakeTheChecksThrowAndAlwaysEnd() {
        Set<String> codes = codes();
        Random random = new Random(SEED);
        List<Specification> models = new ArrayList<>();
        for (int i = 0; i < MODELS; i++) {
            models.add(new RandomModel(random).specification());
        }
        assertTimeoutPreemptively(Duration.ofMinutes(1), () -> {
            for (Specification model : models) {
                List<Diagnostic> diagnostics = ModelChecks.check(model);
                assertEquals(diagnostics, ModelChecks.check(model));
                assertTrue(diagnostics.stream().allMatch(diagnostic -> codes.contains(diagnostic.code())),
                        diagnostics::toString);
            }
        });
    }

    private static Set<String> codes() {
        return Arrays.stream(ModelCheckCodes.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()))
                .map(ModelChecksRandomTest::value)
                .collect(Collectors.toSet());
    }

    private static String value(Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    // one random model
    private static final class RandomModel {

        private final Random random;

        RandomModel(Random random) {
            this.random = random;
        }

        Specification specification() {
            int count = 1 + random.nextInt(IDS.size());
            Map<String, Function> functions = new LinkedHashMap<>();
            for (String id : IDS.subList(0, count)) {
                functions.put(id, random.nextInt(4) == 0 ? feed(id) : request(id));
            }
            List<Login> logins = random.nextBoolean() ? List.of() : List.of(new OAuthLogin("grant",
                    new Template("https://maskinporten.no/"), new Template("c"), new ClientProof(ClientProof.Kind.CERTIFICATE, "bundle"), OAuthGrant.JWT_BEARER, null, null, null,
                    new Template("s"), null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
            String start = random.nextInt(10) == 0 ? UNKNOWN : IDS.get(random.nextInt(count));
            return new Specification("random", "random", Map.of(), new Template("topic"), Map.of(), Source.unlimited(new Template("https://example.org"), headers(), null), logins,
                    functions, start);
        }

        private Feed feed(String id) {
            Start start = random.nextBoolean() ? Start.of(NEXT, new Template("1"))
                    : Start.get(NEXT, new Template("s"), query(0));
            Stop stop = random.nextBoolean() ? null : new Stop(query(0), Comparison.LESS, query(0));
            return new Feed(id, List.of(), new Template("u"), null, null, null, headers(), null, List.of(), start, steps(0),
                    new Next(random.nextInt(4) == 0 ? "other" : NEXT, query(0)), stop, List.of(), null);
        }

        private Request request(String id) {
            RequestBody body = switch (random.nextInt(4)) {
                case 0 -> new Text(new Template("t"));
                case 1 -> new Form(new Setting("f"));
                default -> null;
            };
            return new Request(id, List.of(), Method.POST, new Template("u"), login(), null, null, headers(), body, null,
                    List.of(), steps(0));
        }

        private String login() {
            return random.nextBoolean() ? null : random.nextBoolean() ? "grant" : "nobody";
        }

        private Map<String, List<Value>> headers() {
            Map<String, List<Value>> headers = new LinkedHashMap<>();
            for (String name : List.of("Accept", "accept", "ACCEPT", "Authorization")) {
                if (random.nextInt(3) == 0) {
                    headers.put(name, List.of(new Template(VALUE)));
                }
            }
            return headers;
        }

        private List<Step> steps(int depth) {
            List<Step> steps = new ArrayList<>();
            int count = random.nextInt(4);
            for (int i = 0; i < count; i++) {
                steps.add(step(depth));
            }
            return steps;
        }

        private Step step(int depth) {
            int kind = random.nextInt(depth < 3 ? 6 : 4);
            return switch (kind) {
                case 0, 3 -> call();
                case 1 -> new StoreStep(new Template("k"), Map.of());
                case 2 -> new ProcessStep("processor", List.of("yielded"));
                case 4 -> new Items(query(0), query(0), Map.of(VALUE, query(0)), steps(depth + 1));
                default -> new Each(query(0), steps(depth + 1));
            };
        }

        private Call call() {
            String target = random.nextInt(8) == 0 ? UNKNOWN : IDS.get(random.nextInt(IDS.size()));
            return new Call(target, random.nextBoolean() ? Map.of() : Map.of("argument", query(0)));
        }

        private Query query(int depth) {
            Query input = depth < 2 && random.nextBoolean() ? query(depth + 1) : null;
            return switch (random.nextInt(5)) {
                case 0 -> new LanguageQuery("jq", ".q", input, Map.of());
                case 1 -> input == null ? new Literal(1L) : new Reference("n");
                case 2 -> new ResponseBody();
                case 3 -> new StreamItems(random.nextBoolean() ? StreamFormat.JSON : StreamFormat.XML);
                default -> new LanguageQuery("regex", "[0-9]+", input, Map.of("b", VALUE));
            };
        }
    }
}
