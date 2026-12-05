package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Comparison;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Start;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Stop;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.Tokens;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A seeded generator of models that the text can say: every record of the model and every optional field, with names
 * from a small set of names of the language (many of them words of the grammar, which are names too), names of
 * headers, claims, parts and state entries that only a string holds (with <code>.</code>, <code>[]</code>,
 * <code>/</code>, <code>:</code>, a space, non-ASCII letters) and the words that start a function, and texts from an
 * alphabet with what a string, a raw literal and an expression must escape or count: quotes, backslashes,
 * <code>$</code>, braces, <code>|</code>, non-ASCII letters, a tab and a carriage return alone, and in the text of a
 * string a line feed too. The same seed gives the same model.
 */
final class RandomModels {

    private static final List<String> NAMES = List.of("a", "b2", "_c", "d-", "Content-Type", "x_y-z", "next",
            "items", "store", "with", "as", "get", "feed", "fetch", "body", "key", "is", "null", "call", "require",
            "yields", "file", "charset", "sign", "jwt", "when", "start", "stop", "every", "var", "json-items");
    // the names of query languages: never body, json-items or xml-items, which are terms
    private static final List<String> LANGUAGES = List.of("jq", "xpath", "regex", "as", "with", "key", "j-q");
    // the names of a header, a claim, a part and an entry of a store's state, which the text writes as a word or a
    // string: the names above, the words that start a function, and names that only a string holds
    private static final List<String> STRING_NAMES = Stream.concat(NAMES.stream(), Stream.of("post", "put",
            "delete", "X-Api.Version", "file[]", "https://example.org/role", "a b", " lead", "\u00e6\u00f8\u00e5",
            "\u4e2d", "x:y/z", "q\"\\${x}", "1a")).toList();
    // the characters of a raw literal and of a quoted string in an expression: a lone carriage return is no line end
    private static final String CHARACTERS = "ab Z0\"\\'$${}{}|/:.,\u00e6\u00f8\u00e5\u00e9\u4e2d\t\r";
    // the characters of a string's text, which holds a line break as an escape
    private static final String TEXT_CHARACTERS = CHARACTERS + "\n";
    // the characters of an expression outside its quotes and braces
    private static final String EXPRESSION_CHARACTERS = "ab1 +-.:?!$|\\\u00e6";
    private static final String QUOTES = "'\"`";
    private static final int STEP_DEPTH = 3;

    private final Random random;
    private Set<String> nextNames = new HashSet<>();

    private RandomModels(long seed) {
        this.random = new Random(seed);
    }

    /** The model of a seed. */
    static Specification model(long seed) {
        return new RandomModels(seed).specification();
    }

    private Specification specification() {
        List<String> ids = distinctNames(1 + random.nextInt(4));
        Map<String, Function> functions = new LinkedHashMap<>();
        for (String id : ids) {
            functions.put(id, random.nextInt(3) == 0 ? feed(id) : request(id));
        }
        Map<String, Value> parameters = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            parameters.put(name, value());
        }
        List<JwtIdentity> identities = new ArrayList<>();
        for (String id : distinctNames(random.nextInt(3))) {
            identities.add(identity(id));
        }
        List<Login> logins = new ArrayList<>();
        for (String id : distinctNames(random.nextInt(3))) {
            logins.add(login(id));
        }
        Source source = random.nextInt(3) == 0 ? null
                : new Source(value(), headers(), optional(() -> plain(true)));
        Template topic = template();
        if (topic.text().isBlank()) {
            topic = new Template("t" + topic.text());
        }
        return new Specification(name(), plain(true), topic, parameters, source, identities, logins, functions,
                ids.get(random.nextInt(ids.size())));
    }

    private JwtIdentity identity(String id) {
        Map<String, Value> claims = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            claims.put(name, value());
        }
        return new JwtIdentity(id, plain(true), value(), value(), value(), value(), claims);
    }

    // a login: one or two requests, the names of its next values its own, and at least one header
    private Login login(String id) {
        nextNames = new HashSet<>();
        List<LoginRequest> requests = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            List<Accept> accept = new ArrayList<>();
            for (int j = random.nextInt(2); j > 0; j--) {
                accept.add(accept());
            }
            List<Next> next = new ArrayList<>();
            for (int j = random.nextInt(3); j > 0; j--) {
                Next value = next();
                if (value != null) {
                    next.add(value);
                }
            }
            requests.add(new LoginRequest(Method.values()[random.nextInt(Method.values().length)], value(),
                    headers(), optional(this::body), optional(this::retry), accept, next, optional(this::query)));
        }
        Map<String, List<Value>> headers = headers();
        if (headers.isEmpty()) {
            headers.put(stringName(), List.of(value()));
        }
        return new Login(id, requests, headers);
    }

    // ---- functions

    private Request request(String id) {
        List<Accept> accept = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            accept.add(accept());
        }
        return new Request(id, distinctNames(random.nextInt(3)), Method.values()[random.nextInt(Method.values().length)], value(), optional(this::name),
                headers(),
                optional(this::body), optional(this::retry), accept, steps(0));
    }

    // a feed: its next names its paging value, but now and then another name, which the text says as well
    private Feed feed(String id) {
        List<Accept> accept = new ArrayList<>();
        for (int i = random.nextInt(3); i > 0; i--) {
            accept.add(accept());
        }
        String paging = name();
        Start start = random.nextBoolean() ? Start.of(paging, value()) : Start.get(paging, value(), query());
        Stop stop = random.nextBoolean() ? null
                : new Stop(query(), Comparison.values()[random.nextInt(Comparison.values().length)], query());
        return new Feed(id, distinctNames(random.nextInt(3)), value(), optional(this::name), headers(), optional(this::retry), accept, start, steps(0),
                new Next(random.nextInt(5) == 0 ? name() : paging, query()), stop);
    }

    private Map<String, List<Value>> headers() {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            List<Value> values = new ArrayList<>();
            for (int i = 1 + random.nextInt(2); i > 0; i--) {
                values.add(value());
            }
            headers.put(name, values);
        }
        return headers;
    }

    private RequestBody body() {
        return switch (random.nextInt(3)) {
            case 0 -> new Text(value(), optional(this::sign));
            case 1 -> new Form(value(), optional(this::sign));
            default -> {
                List<Part> parts = new ArrayList<>();
                for (int i = 1 + random.nextInt(3); i > 0; i--) {
                    parts.add(new Part(stringName(), optional(this::value), value(), optional(() -> plain(true))));
                }
                yield new Multipart(parts);
            }
        };
    }

    private Sign sign() {
        return new Sign(name(), name());
    }

    private Retry retry() {
        Duration every = switch (random.nextInt(6)) {
            case 0 -> Duration.ofMillis(1 + random.nextInt(100_000));
            case 1 -> Duration.ofSeconds(1 + random.nextInt(100_000));
            case 2 -> Duration.ofMinutes(1 + random.nextInt(1000));
            case 3 -> Duration.ofHours(1 + random.nextInt(100));
            case 4 -> Duration.ofMillis(Long.MAX_VALUE);
            default -> Duration.ofSeconds(Long.MAX_VALUE);
        };
        return new Retry(status(), every);
    }

    private Accept accept() {
        List<StatusRange> codes = new ArrayList<>();
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            int from = status();
            codes.add(new StatusRange(from, random.nextBoolean() ? from : from + random.nextInt(600 - from)));
        }
        AcceptWhen when = null;
        if (random.nextBoolean()) {
            List<String> values = new ArrayList<>();
            for (int i = 1 + random.nextInt(2); i > 0; i--) {
                values.add(plain(false));
            }
            when = new AcceptWhen(query(), values);
        }
        return new Accept(codes, when);
    }

    private int status() {
        return 100 + random.nextInt(500);
    }

    // ---- steps

    private List<Step> steps(int depth) {
        List<Step> steps = new ArrayList<>();
        for (int i = random.nextInt(depth == 0 ? 5 : 3); i > 0; i--) {
            steps.add(step(depth));
        }
        return steps;
    }

    private Step step(int depth) {
        int kind = random.nextInt(depth < STEP_DEPTH ? 5 : 3);
        return switch (kind) {
            case 0 -> call();
            case 1 -> store();
            case 2 -> new ProcessStep(plain(true), distinctNames(random.nextInt(3)));
            case 3 -> items(depth);
            default -> new Each(query(), steps(depth + 1));
        };
    }

    private Call call() {
        Map<String, Query> arguments = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(4))) {
            arguments.put(name, random.nextInt(3) == 0 ? new Reference(name) : query());
        }
        return new Call(name(), arguments);
    }

    private Items items(int depth) {
        Map<String, Query> variables = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(3))) {
            variables.put(name, query());
        }
        return new Items(query(), query(), variables, steps(depth + 1));
    }

    private Store store() {
        Value key = switch (random.nextInt(5)) {
            case 0 -> new Template(name());
            // a name the text reads as a boolean: written as a string
            case 1 -> new Template(random.nextBoolean() ? "true" : "false");
            case 2 -> template();
            case 3 -> literal();
            default -> expression();
        };
        Map<String, Value> state = new LinkedHashMap<>();
        for (String name : distinctStringNames(random.nextInt(3))) {
            state.put(name, value());
        }
        return new Store(key, state);
    }

    // a next value of a login of a name the login has not given yet, or null when every name is given
    private Next next() {
        List<String> free = NAMES.stream().filter(name -> !nextNames.contains(name)).toList();
        if (free.isEmpty()) {
            return null;
        }
        String name = free.get(random.nextInt(free.size()));
        nextNames.add(name);
        return new Next(name, query());
    }

    // ---- queries: a pipeline of one to four terms

    private Query query() {
        if (random.nextInt(6) == 0) {
            // a name alone is a query of its own, never the input of another
            return new Reference(nameTerm());
        }
        Query query = switch (random.nextInt(5)) {
            case 0 -> new ResponseBody();
            case 1 -> new StreamItems(random.nextBoolean() ? StreamFormat.JSON : StreamFormat.XML);
            case 2 -> new Eval(null, null, expression());
            default -> language(null);
        };
        for (int i = random.nextInt(4); i > 0; i--) {
            query = random.nextBoolean() ? language(query) : new Eval(query, name(), expression());
        }
        return query;
    }

    private LanguageQuery language(Query input) {
        Map<String, String> bindings = new LinkedHashMap<>();
        for (String name : distinctNames(random.nextInt(3))) {
            bindings.put(name, random.nextBoolean() ? name : name());
        }
        return new LanguageQuery(LANGUAGES.get(random.nextInt(LANGUAGES.size())), text(CHARACTERS, 12), input,
                bindings);
    }

    // ---- values and texts

    private Value value() {
        return switch (random.nextInt(5)) {
            case 0, 1 -> template();
            case 2, 3 -> expression();
            default -> literal();
        };
    }

    // a whole number, the largest and the smallest too, or a boolean
    private Literal literal() {
        return new Literal(switch (random.nextInt(5)) {
            case 0 -> random.nextBoolean();
            case 1 -> random.nextBoolean() ? Long.MAX_VALUE : Long.MIN_VALUE;
            case 2 -> random.nextLong();
            default -> (long) random.nextInt(201) - 100;
        });
    }

    private Template template() {
        StringBuilder text = new StringBuilder();
        boolean expression = random.nextBoolean();
        for (int i = random.nextInt(4); i > 0; i--) {
            if (expression) {
                text.append("${").append(expressionSource(0)).append('}');
            } else {
                text.append(templateText());
            }
            expression = !expression;
        }
        return new Template(text.toString());
    }

    // text between the expressions of a template: no '${' in it, since each '${' of a template starts one
    private String templateText() {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(8); i > 0; i--) {
            char c = TEXT_CHARACTERS.charAt(random.nextInt(TEXT_CHARACTERS.length()));
            if (c != '{' || text.isEmpty() || text.charAt(text.length() - 1) != '$') {
                text.append(c);
            }
        }
        return text.toString();
    }

    private Expression expression() {
        return new Expression(expressionSource(0));
    }

    // an expression whose braces balance and whose quotes close, with braces and escaped quotes inside its quotes
    private String expressionSource(int depth) {
        StringBuilder source = new StringBuilder();
        for (int i = random.nextInt(5); i > 0; i--) {
            switch (random.nextInt(depth < 2 ? 4 : 3)) {
                case 0, 1 -> source.append(text(EXPRESSION_CHARACTERS, 4));
                case 2 -> quoted(source);
                default -> source.append('{').append(expressionSource(depth + 1)).append('}');
            }
        }
        return source.toString();
    }

    private void quoted(StringBuilder source) {
        char quote = QUOTES.charAt(random.nextInt(QUOTES.length()));
        source.append(quote);
        for (int i = random.nextInt(6); i > 0; i--) {
            char c = CHARACTERS.charAt(random.nextInt(CHARACTERS.length()));
            if (c == quote || c == '\\') {
                source.append('\\');
            }
            source.append(c);
        }
        source.append(quote);
    }

    // plain text, with '${' in it at times; not blank when it must hold a name
    private String plain(boolean notBlank) {
        String text = text(TEXT_CHARACTERS, 10) + (random.nextInt(4) == 0 ? "${a}" : "");
        return notBlank && text.isBlank() ? "p" + text : text;
    }

    private String text(String characters, int length) {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(length + 1); i > 0; i--) {
            text.append(characters.charAt(random.nextInt(characters.length())));
        }
        return text.toString();
    }

    private String name() {
        return NAMES.get(random.nextInt(NAMES.size()));
    }

    // a name a query reads alone: not a word that starts a statement
    private String nameTerm() {
        List<String> names = NAMES.stream().filter(Tokens::isNameTerm).toList();
        return names.get(random.nextInt(names.size()));
    }

    private String stringName() {
        return STRING_NAMES.get(random.nextInt(STRING_NAMES.size()));
    }

    private List<String> distinctNames(int count) {
        return distinct(count, this::name);
    }

    private List<String> distinctStringNames(int count) {
        return distinct(count, this::stringName);
    }

    private static List<String> distinct(int count, Supplier<String> name) {
        Set<String> names = new LinkedHashSet<>();
        while (names.size() < count) {
            names.add(name.get());
        }
        return new ArrayList<>(names);
    }

    private <T> T optional(Supplier<T> value) {
        return random.nextBoolean() ? value.get() : null;
    }
}
