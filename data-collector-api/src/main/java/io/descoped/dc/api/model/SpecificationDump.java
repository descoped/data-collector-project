package io.descoped.dc.api.model;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ObjIntConsumer;
import java.util.stream.Collectors;

/**
 * A model as canonical text: for golden files, and to show an author their own specification. It shows every text as
 * written, the texts of templates, expressions and queries and the values of headers and variables among them, so it
 * is not for a log; the records' {@code toString} is.
 * <p>
 * The text has one line per record and per field, indented two spaces per level. A record's line is the simple name
 * of its type ({@code Request}, {@code Items}, {@code LanguageQuery}, ...), and its fields follow one level deeper, in
 * the order of the record's components. A field with a plain value is {@code name value}; a field that holds a record
 * is {@code name} with the record one level deeper; a list is {@code name} with its elements one level deeper, or
 * {@code name []} when it is empty; a map is {@code name} with one line per entry, in the map's order, the key quoted
 * and its value or record after it or one level deeper, or {@code name {}} when it is empty. A list of names is on one
 * line, {@code name ["a", "b"]}. A {@link Value} is one line, its kind and its text: {@code Template "..."} or
 * {@code Expression "..."}. Text is quoted with {@code "}, with a backslash, a {@code "}, line breaks, tabs and other
 * control characters escaped; numbers and booleans are bare, as are the names of constants ({@code GET}) and
 * durations ({@code PT15S}); a missing part is {@code null}. Every field is printed, also when it is empty or
 * missing, so that a field added later shows in a diff. The functions of a specification are printed in their order,
 * each as its record, since the key of each is its id.
 */
public final class SpecificationDump {

    private static final String INDENT = "  ";
    private static final String EMPTY_MAP = " {}";
    // field names that several records have
    private static final String ID = "id";
    private static final String NAME = "name";
    private static final String VALUE = "value";
    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String QUERY = "query";
    private static final String INPUT = "input";
    private static final String HEADERS = "headers";
    private static final String VARIABLES = "variables";
    private static final String VARIABLE = "variable";
    private static final String EXPRESSION = "expression";
    private static final String SIGN = "sign";
    private static final String METHOD = "method";
    private static final String URL = "url";
    private static final String BODY = "body";
    private static final String RETRY = "retry";
    private static final String ACCEPT = "accept";

    private final StringBuilder text = new StringBuilder();

    private SpecificationDump() {
    }

    /**
     * The canonical text of a specification.
     *
     * @param specification the specification
     * @return the text, each line ended by a line feed
     * @throws NullPointerException if the specification is {@code null}
     */
    public static String dump(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        SpecificationDump dump = new SpecificationDump();
        dump.specification(specification);
        return dump.text.toString();
    }

    private void specification(Specification specification) {
        line(0, "Specification");
        property(1, ID, specification.id());
        property(1, NAME, specification.name());
        property(1, "topic", specification.topic());
        property(1, "entryLimit", specification.entryLimit());
        valueLists(1, HEADERS, specification.headers());
        map(1, VARIABLES, specification.variables(), this::value);
        property(1, "certificate", specification.certificate());
        list(1, "identities", specification.identities(), this::identity);
        list(1, "logins", specification.logins(), this::login);
        list(1, "functions", specification.functions().values(), this::function);
        property(1, "start", specification.start());
    }

    private void identity(JwtIdentity identity, int depth) {
        line(depth, "JwtIdentity");
        int field = depth + 1;
        property(field, ID, identity.id());
        property(field, "bundle", identity.bundle());
        node(field, "issuer", identity.issuer(), this::value);
        node(field, "audience", identity.audience(), this::value);
        node(field, "scope", identity.scope(), this::value);
        node(field, "timeToLive", identity.timeToLive(), this::value);
        map(field, "claims", identity.claims(), this::value);
    }

    private void login(Login login, int depth) {
        line(depth, "Login");
        int field = depth + 1;
        property(field, ID, login.id());
        list(field, "requests", login.requests(), this::loginRequest);
        valueLists(field, HEADERS, login.headers());
    }

    private void loginRequest(LoginRequest request, int depth) {
        line(depth, "LoginRequest");
        int field = depth + 1;
        property(field, METHOD, request.method());
        node(field, URL, request.url(), this::value);
        valueLists(field, HEADERS, request.headers());
        node(field, BODY, request.body(), this::body);
        node(field, RETRY, request.retry(), this::retry);
        list(field, ACCEPT, request.accept(), this::accept);
        list(field, "next", request.next(), this::step);
        node(field, "expires", request.expires(), this::query);
    }

    private void function(Function function, int depth) {
        switch (function) {
            case Request request -> request(request, depth);
            case Paginate paginate -> paginate(paginate, depth);
        }
    }

    private void request(Request request, int depth) {
        line(depth, "Request");
        int field = depth + 1;
        property(field, ID, request.id());
        property(field, METHOD, request.method());
        node(field, URL, request.url(), this::value);
        property(field, "login", request.login());
        valueLists(field, HEADERS, request.headers());
        node(field, BODY, request.body(), this::body);
        node(field, RETRY, request.retry(), this::retry);
        list(field, ACCEPT, request.accept(), this::accept);
        list(field, STEPS, request.steps(), this::step);
    }

    private void paginate(Paginate paginate, int depth) {
        line(depth, "Paginate");
        int field = depth + 1;
        property(field, ID, paginate.id());
        node(field, "cursor", paginate.cursor(), this::cursor);
        node(field, "until", paginate.until(), this::condition);
        property(field, "readAhead", paginate.readAhead());
        property(field, "keepPages", paginate.keepPages());
        node(field, "page", paginate.page(), this::step);
    }

    private void cursor(Cursor cursor, int depth) {
        line(depth, "Cursor");
        property(depth + 1, "alias", cursor.alias());
        property(depth + 1, VARIABLE, cursor.variable());
    }

    private void condition(Condition condition, int depth) {
        switch (condition) {
            case IsNull(String variable) -> {
                line(depth, "IsNull");
                property(depth + 1, VARIABLE, variable);
            }
            case IsTrue(Expression expression) -> {
                line(depth, "IsTrue");
                node(depth + 1, EXPRESSION, expression, this::value);
            }
        }
    }

    private void retry(Retry retry, int depth) {
        line(depth, "Retry");
        property(depth + 1, "status", retry.status());
        property(depth + 1, "every", retry.every());
    }

    private void accept(Accept accept, int depth) {
        line(depth, "Accept");
        list(depth + 1, "codes", accept.codes(), this::statusRange);
        node(depth + 1, "when", accept.when(), this::acceptWhen);
    }

    private void statusRange(StatusRange range, int depth) {
        line(depth, "StatusRange");
        property(depth + 1, "from", range.from());
        property(depth + 1, "to", range.to());
    }

    private void acceptWhen(AcceptWhen when, int depth) {
        line(depth, "AcceptWhen");
        node(depth + 1, QUERY, when.query(), this::query);
        property(depth + 1, "values", when.values());
    }

    private void body(RequestBody body, int depth) {
        switch (body) {
            case Text(Value value, Sign sign) -> {
                line(depth, "Text");
                node(depth + 1, VALUE, value, this::value);
                node(depth + 1, SIGN, sign, this::sign);
            }
            case Form(Value value, Sign sign) -> {
                line(depth, "Form");
                node(depth + 1, VALUE, value, this::value);
                node(depth + 1, SIGN, sign, this::sign);
            }
            case Multipart(List<Part> parts) -> {
                line(depth, "Multipart");
                list(depth + 1, "parts", parts, this::part);
            }
        }
    }

    private void sign(Sign sign, int depth) {
        line(depth, "Sign");
        property(depth + 1, "identity", sign.identity());
        property(depth + 1, "bind", sign.bind());
    }

    private void part(Part part, int depth) {
        line(depth, "Part");
        int field = depth + 1;
        property(field, NAME, part.name());
        node(field, "file", part.file(), this::value);
        node(field, VALUE, part.value(), this::value);
        property(field, "charset", part.charset());
    }

    private void step(Step step, int depth) {
        int field = depth + 1;
        switch (step) {
            case Call(String target, Map<String, Query> arguments, List<String> require) -> {
                line(depth, "Call");
                property(field, "target", target);
                map(field, "arguments", arguments, this::query);
                property(field, "require", require);
            }
            case Items(Query split, Query key, Map<String, Query> variables, List<Step> steps) -> {
                line(depth, "Items");
                node(field, SPLIT, split, this::query);
                node(field, "key", key, this::query);
                map(field, VARIABLES, variables, this::query);
                list(field, STEPS, steps, this::step);
            }
            case Store(Value key, Map<String, Value> state) -> {
                line(depth, "Store");
                node(field, "key", key, this::value);
                map(field, "state", state, this::value);
            }
            case Next(String name, Query query) -> {
                line(depth, "Next");
                property(field, NAME, name);
                node(field, QUERY, query, this::query);
            }
            case Each(Query split, List<Step> steps) -> {
                line(depth, "Each");
                node(field, SPLIT, split, this::query);
                list(field, STEPS, steps, this::step);
            }
            case ProcessStep(String processor, List<String> yields) -> {
                line(depth, "ProcessStep");
                property(field, "processor", processor);
                property(field, "yields", yields);
            }
            case Console() -> line(depth, "Console");
        }
    }

    private void query(Query query, int depth) {
        int field = depth + 1;
        switch (query) {
            case LanguageQuery(String language, String queryText, Query input, Map<String, String> bindings) -> {
                line(depth, "LanguageQuery");
                property(field, "language", language);
                property(field, "text", queryText);
                node(field, INPUT, input, this::query);
                names(field, "bindings", bindings);
            }
            case Eval(Query input, String bind, Expression expression) -> {
                line(depth, "Eval");
                node(field, INPUT, input, this::query);
                property(field, "bind", bind);
                node(field, EXPRESSION, expression, this::value);
            }
            case ResponseBody() -> line(depth, "ResponseBody");
            case StreamItems(StreamFormat format) -> {
                line(depth, "StreamItems");
                property(field, "format", format);
            }
        }
    }

    // a value is one line: its kind and its text
    private void value(Value value, int depth) {
        switch (value) {
            case Template(String template) -> line(depth, "Template " + quote(template));
            case Expression(String expression) -> line(depth, "Expression " + quote(expression));
            case Literal literal -> line(depth, "Literal " + literal.text());
        }
    }

    // a field that holds one record, or null
    private <T> void node(int depth, String name, T node, ObjIntConsumer<T> printer) {
        if (node == null) {
            property(depth, name, null);
        } else {
            line(depth, name);
            printer.accept(node, depth + 1);
        }
    }

    // a field that holds a list of records
    private <T> void list(int depth, String name, Collection<T> nodes, ObjIntConsumer<T> printer) {
        if (nodes.isEmpty()) {
            line(depth, name + " []");
            return;
        }
        line(depth, name);
        for (T node : nodes) {
            printer.accept(node, depth + 1);
        }
    }

    // a field that maps names to records; a null value is printed after its key
    private <T> void map(int depth, String name, Map<String, T> nodeByName, ObjIntConsumer<T> printer) {
        if (nodeByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        nodeByName.forEach((key, node) -> {
            if (node == null) {
                line(depth + 1, quote(key) + " null");
            } else {
                line(depth + 1, quote(key));
                printer.accept(node, depth + 2);
            }
        });
    }

    // a field that maps names to lists of values, the headers: each list after its key, as a list field is
    private void valueLists(int depth, String name, Map<String, List<Value>> valuesByName) {
        if (valuesByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        valuesByName.forEach((key, values) -> list(depth + 1, quote(key), values, this::value));
    }

    // a field that maps names to names, the bindings of a query: one line per entry
    private void names(int depth, String name, Map<String, String> nameByName) {
        if (nameByName.isEmpty()) {
            line(depth, name + EMPTY_MAP);
            return;
        }
        line(depth, name);
        nameByName.forEach((key, value) -> line(depth + 1, quote(key) + " " + quote(value)));
    }

    private void property(int depth, String name, Object value) {
        line(depth, name + " " + value(value));
    }

    private void line(int depth, String content) {
        text.append(INDENT.repeat(depth)).append(content).append('\n');
    }

    private static String value(Object value) {
        return switch (value) {
            case null -> "null";
            case String string -> quote(string);
            case Collection<?> values -> values.stream().map(SpecificationDump::value)
                    .collect(Collectors.joining(", ", "[", "]"));
            case Enum<?> constant -> constant.name();
            // numbers, booleans and durations
            default -> value.toString();
        };
    }

    private static String quote(String text) {
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f || c == 0x85 || c == 0x2028 || c == 0x2029) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
