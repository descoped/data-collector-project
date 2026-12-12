package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthProfile;
import io.descoped.dc.api.model.auth.TokenBinding;
import io.descoped.dc.api.model.connector.Connector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The main proof of the law: 2,000 seeded random models ({@link RandomModels}), each printed, which must give a text
 * that is a fixed point of the formatter, and read back to a model equal to it. A failure names the seed. And the
 * generator is honest: what it gives has every record type the model has, every subtype of each sealed family, every
 * constant of each enum, every field filled, and every optional field left out; and the texts printed from it hold
 * names written as strings, the words that start a function as entries of a store's state, and the escapes
 * <code>\n</code>, <code>\r</code> and <code>\t</code>.
 */
class RandomModelsTest {

    private static final long FIRST_SEED = 20_261_204L;
    private static final int MODELS = 2_000;
    private static final String MODEL_PACKAGE = "io.descoped.dc.api.model";

    // the fields a model may leave out: null, empty, false or 0
    private static final Set<String> OPTIONAL = Set.of("Specification.parameters", "Specification.source",
            "Source.headers", "Source.certificate", "Source.limits", "Source.limitsFor", "Limits.atOnce",
            "Limits.rate", "Limits.startWith", "Limits.busyWhen", "Limits.blockedWhen", "Limits.blockedUnder",
            "Request.parameters",
            "Feed.parameters",
            "Specification.logins", "FeatureVersion.minor", "OAuthLogin.scope", "OAuthLogin.resources",
            "OAuthLogin.claims", "OAuthLogin.origins", "OAuthLogin.refreshToken", "OAuthLogin.binding", "OAuthLogin.profile", "LoginRequest.login", "LoginRequest.headers", "LoginRequest.body", "LoginRequest.retry",
            "LoginRequest.accept", "LoginRequest.next", "LoginRequest.expires", "Request.login", "Request.headers", "Request.body", "Request.retry", "Request.accept", "Request.steps", "Part.file", "Part.charset", "Accept.when", "Feed.login", "Feed.headers", "Feed.retry",
            "Feed.accept", "Feed.steps", "Feed.stop", "Feed.carry", "Feed.restart", "CarryStarted.minus", "CarryStarted.pattern",
            "CarryStarted.zone", "Start.value", "Start.url", "Start.query",
            "Call.arguments", "Items.variables", "Items.steps", "Each.steps", "StoreStep.state",
            "ProcessStep.yields", "LanguageQuery.input", "LanguageQuery.bindings", "FunctionCall.arguments",
            "Source.signer", "Request.signer", "Feed.signer", "LoginRequest.signer", "RequestLogin.origins",
            "Signer.arguments", "Request.fetch", "Feed.fetch", "Fetch.options", "Crawl.login", "Crawl.keep",
            "Crawl.pages", "Crawl.revisit", "Crawl.robotsAllow", "Within.except", "Crawl.sitemaps", "Crawl.fetch", "Crawl.follow",
            "FollowLinks.region", "InBrowser.steps", "Journey.steps", "JourneyLogin.origins", "InBrowser.url", "OAuthLogin.journey",
            "JourneyRequest.login", "JourneyRequest.headers", "JourneyRequest.signer", "JourneyRequest.body",
            "JourneyRequest.retry", "JourneyRequest.accept", "JourneyRequest.next", "JourneyRequest.until", "ByRequests.restart",
            "OAuthLogin.redirect", "OAuthLogin.level", "Limits.budgets", "Limits.costs", "UnitBudget.fixed",
            "UnitBudget.left", "UnitBudget.renews", "HeaderRead.item", "HeaderRead.key", "Cost.units", "Cost.reading",
            "Cost.method", "Cost.path", "PerItem.units");

    @Test
    void everyRandomModelPrintsAndReadsBackAsItself() {
        int printed = 0;
        for (long seed = FIRST_SEED; seed < FIRST_SEED + MODELS; seed++) {
            Specification model = RandomModels.model(seed);
            String context = "seed " + seed;
            Printed.assertReadsBack(model, Printed.text(model, context), context);
            printed++;
        }
        assertEquals(MODELS, printed);
    }

    @Test
    void theSameSeedGivesTheSameModel() {
        assertEquals(RandomModels.model(FIRST_SEED), RandomModels.model(FIRST_SEED));
    }

    @Test
    void thePrintedTextsHoldStringNamesFunctionWordsAsEntriesAndTheNewEscapes() {
        String texts = LongStream.range(FIRST_SEED, FIRST_SEED + MODELS / 4)
                .mapToObj(seed -> Printed.text(RandomModels.model(seed), "seed " + seed))
                .collect(Collectors.joining());
        for (String written : List.of("header \"X-Api.Version\" = ", "claim \"https://example.org/role\" = ",
                "part \"file[]\"", "\"a b\" = ", "\"æøå\"", "\"q\\\"\\\\\\${x}\"")) {
            assertTrue(texts.contains(written), written);
        }
        // an entry of a with block is the one line that starts with a name and a value after its '='
        for (String entry : List.of("get", "post", "put", "delete", "feed")) {
            assertTrue(Pattern.compile("(?m)^ +" + entry + " = ").matcher(texts).find(), entry);
        }
        for (String escape : List.of("\\n", "\\r", "\\t")) {
            assertTrue(texts.contains(escape), escape);
        }
    }

    @Test
    void someModelsStartAtAFunctionThatIsNotTheirFirst() {
        assertTrue(models().stream().anyMatch(model -> !model.functions().keySet().iterator().next()
                .equals(model.start())));
    }

    @Test
    void theModelsHaveEveryRecordTypeEverySubtypeAndEveryConstant() {
        Coverage coverage = coverage();
        assertEquals(names(reachableRecords()), names(coverage.types));
        Set<Object> constants = new HashSet<>(Arrays.asList(Method.values()));
        constants.addAll(Arrays.asList(StreamFormat.values()));
        constants.addAll(Arrays.asList(Comparison.values()));
        constants.addAll(Arrays.asList(OAuthGrant.values()));
        constants.addAll(Arrays.asList(ClientProof.Kind.values()));
        constants.addAll(Arrays.asList(Audience.values()));
        constants.addAll(Arrays.asList(TokenBinding.values()));
        constants.addAll(Arrays.asList(OAuthProfile.values()));
        constants.addAll(Arrays.asList(UnitBudget.Renews.Form.values()));
        // the time of a rate: a second or a minute
        constants.addAll(List.of(ChronoUnit.SECONDS, ChronoUnit.MINUTES));
        assertEquals(constants, coverage.constants);
    }

    @Test
    void theModelsFillEveryFieldAndLeaveOutEveryOptionalOne() {
        Coverage coverage = coverage();
        Set<String> fields = new TreeSet<>();
        for (Class<?> type : reachableRecords()) {
            for (RecordComponent component : type.getRecordComponents()) {
                fields.add(type.getSimpleName() + "." + component.getName());
            }
        }
        assertEquals(fields, coverage.present);
        assertEquals(new TreeSet<>(OPTIONAL), coverage.absent);
    }

    private static List<Specification> models() {
        return LongStream.range(FIRST_SEED, FIRST_SEED + MODELS).mapToObj(RandomModels::model).toList();
    }

    private static Set<String> names(Set<Class<?>> types) {
        return types.stream().map(Class::getSimpleName).collect(Collectors.toCollection(TreeSet::new));
    }

    // the record types of the model reachable from a specification: through the fields, the elements of lists and
    // the values of maps, and the subtypes of the sealed families
    // every record of the model a specification reaches, but a connector's, whose lines are a connector's own words:
    // its texts and models are made up with its grammar (ConnectorTextTest)
    private static Set<Class<?>> reachableRecords() {
        Set<Class<?>> seen = new HashSet<>();
        Set<Class<?>> records = new HashSet<>();
        Deque<Type> types = new ArrayDeque<>(List.of(Specification.class));
        while (!types.isEmpty()) {
            Type type = types.pop();
            if (type instanceof ParameterizedType parameterized) {
                types.addAll(Arrays.asList(parameterized.getActualTypeArguments()));
            } else if (type instanceof Class<?> clazz && (clazz.getPackageName().equals(MODEL_PACKAGE)
                    || clazz.getPackageName().startsWith(MODEL_PACKAGE + "."))
                    && clazz != Connector.class && seen.add(clazz)) {
                if (clazz.isSealed()) {
                    types.addAll(Arrays.asList(clazz.getPermittedSubclasses()));
                }
                if (clazz.isRecord()) {
                    records.add(clazz);
                    Arrays.stream(clazz.getRecordComponents()).map(RecordComponent::getGenericType)
                            .forEach(types::add);
                }
            }
        }
        return records;
    }

    private static Coverage coverage() {
        Coverage coverage = new Coverage();
        models().forEach(coverage::walk);
        return coverage;
    }

    /** What the models hold: their record types, enum constants, and the fields seen filled and left out. */
    private static final class Coverage {
        private final Set<Class<?>> types = new HashSet<>();
        private final Set<Object> constants = new HashSet<>();
        private final Set<String> present = new TreeSet<>();
        private final Set<String> absent = new TreeSet<>();

        void walk(Object root) {
            Deque<Object> values = new ArrayDeque<>(List.of(root));
            while (!values.isEmpty()) {
                Object value = values.pop();
                switch (value) {
                    case Record part -> visit(part, values);
                    case Collection<?> collection -> collection.stream().filter(Objects::nonNull)
                            .forEach(values::push);
                    case Map<?, ?> map -> map.values().stream().filter(Objects::nonNull)
                            .forEach(values::push);
                    case Enum<?> constant -> constants.add(constant);
                    default -> {
                        // a leaf: a text, a number, a duration
                    }
                }
            }
        }

        private void visit(Record part, Deque<Object> values) {
            types.add(part.getClass());
            for (RecordComponent component : part.getClass().getRecordComponents()) {
                Object field = read(part, component);
                String name = part.getClass().getSimpleName() + "." + component.getName();
                // the value of a literal is always there, also when it is false or 0
                (part instanceof Literal || filled(field) ? present : absent).add(name);
                if (field != null) {
                    values.push(field);
                }
            }
        }

        private static boolean filled(Object field) {
            return switch (field) {
                case null -> false;
                case Collection<?> collection -> !collection.isEmpty();
                case Map<?, ?> map -> !map.isEmpty();
                case Boolean flag -> flag;
                case Integer number -> number != 0;
                default -> true;
            };
        }

        private static Object read(Record part, RecordComponent component) {
            try {
                return component.getAccessor().invoke(part);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
