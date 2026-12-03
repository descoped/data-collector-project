package io.descoped.dc.core.compile;

import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.Operation;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.Value;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTemplate;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionCompiler;
import io.descoped.dc.core.el.ExpressionSyntaxException;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryCompiler;
import io.descoped.dc.core.query.QuerySyntaxException;
import net.thisptr.jackson.jq.JsonQuery;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Core's compile of a plan: what a run needs of it, compiled once when the worker is built, and the diagnostics of
 * what in it does not compile. A run needs the table of the texts its steps evaluate ({@link CompiledTexts}): every
 * text of a step that is evaluated, each compiled the way its handler evaluates it, and the variables of the
 * specification's context, as an expression (a paginate's start). When the plan has a JWT grant, which evaluates the
 * declared variables as templates, the text variables of the specification and those given to the worker are compiled
 * as templates too; without one, a variable given to the worker is never evaluated and is not looked at. A text that
 * holds an expression that is not valid is an error ({@value ExpressionCompiler#SYNTAX}, {@value ExpressionCompiler#UNTERMINATED}) at the
 * step's address, with the field (the node's record component, with the key of a map entry, as
 * {@code headers[Accept]}) and the offsets in the field's text. A variable of the specification, or one given to the
 * worker, has no step: its address is {@code null}, its field {@code variables[name]}. The message of a variable
 * given to the worker says whose it is and shows no text: it is a value the caller gave, not the specification's. A
 * function reached from two places is compiled at each; a wrong text in it is reported
 * once, at the first place.
 * <p>
 * A run needs the table of its queries too ({@link CompiledQueries}): every jq query and every regular expression of
 * a step, each compiled once; an XPath expression is checked and is compiled when it is evaluated. A query text that
 * does not compile is an error ({@value QueryCompiler#SYNTAX}) at the step's address, with the field
 * {@code expression} and, when the library says where, the offsets. A query text is not a template: a <code>${</code>
 * in a jq or an XPath text is an error ({@value QueryCompiler#TEMPLATE}), with the offsets of the <code>${...}</code>,
 * and the text is not compiled. A binding on a query that is evaluated without the run's variables, the split query of
 * a {@code ForEach} and the queries under it, is an error ({@value QueryCompiler#BINDING_OUT_OF_SCOPE}) at the field
 * {@code bindings}.
 *
 * @param texts       the compiled texts; when there is an error, without the texts that do not compile
 * @param queries     the compiled queries; when there is an error, without the queries that do not compile
 * @param diagnostics the diagnostics in the order of the plan: its steps depth first, each step's fields in the order
 *                    of the node's record components, then the specification's variables, then the variables given
 *                    to the worker
 */
public record CompiledPlan(CompiledTexts texts, CompiledQueries queries, List<Diagnostic> diagnostics) {

    private static final String EXPRESSION = "expression";
    private static final String POSITION = "positionVariableExpression";
    private static final String VARIABLES = "variables";

    /**
     * Creates the compile, with an unmodifiable copy of the diagnostics.
     *
     * @param texts       the compiled texts
     * @param queries     the compiled queries
     * @param diagnostics the diagnostics
     */
    public CompiledPlan {
        Objects.requireNonNull(texts, "texts");
        Objects.requireNonNull(queries, "queries");
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Compiles what a run of a plan needs.
     *
     * @param plan            the plan
     * @param workerVariables the variables given to the worker; they are compiled only when the plan has a JWT grant,
     *                        and a value that is not text is used as it is and is not compiled
     * @return the compiled texts and queries, and the diagnostics
     */
    public static CompiledPlan compile(Plan plan, Map<String, Object> workerVariables) {
        Compiler compiler = new Compiler();
        compiler.step(plan.root(), false);
        plan.specification().flowContext().variables().forEach((name, value) -> {
            String field = entry(VARIABLES, name);
            compiler.expression(null, field, String.valueOf(value));
            // a JWT grant evaluates a declared text as a template; a text that does not compile as one does not
            // compile as an expression either, and is reported once
            if (compiler.jwtGrant && value instanceof String text) {
                compiler.template(null, field, text);
            }
        });
        if (compiler.jwtGrant) {
            // only a JWT grant evaluates a variable given to the worker; everywhere else its value is used as it is
            workerVariables.forEach((name, value) -> {
                if (value instanceof String text) {
                    compiler.workerVariable(name, text);
                }
            });
        }
        return new CompiledPlan(CompiledTexts.of(compiler.templates, compiler.expressions),
                CompiledQueries.of(compiler.jq, compiler.regex), compiler.diagnostics);
    }

    /**
     * Whether a diagnostic is an error, so that the plan does not run.
     *
     * @return {@code true} when one is
     */
    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    // the field of an entry of a map field, as the address form names it
    private static String entry(String field, String key) {
        return field + "[" + key + "]";
    }

    private static final String BINDINGS = "bindings";
    private static final String WORKER_VARIABLE = "A variable given to the worker holds an expression that is not valid;"
            + " its text is not shown";

    // compiles the texts and the queries of the steps, each field the way its handler evaluates it
    private static final class Compiler {

        private final Map<String, CompiledTemplate> templates = new LinkedHashMap<>();
        private final Map<String, CompiledExpression> expressions = new LinkedHashMap<>();
        private final Map<String, JsonQuery> jq = new LinkedHashMap<>();
        private final Map<String, Pattern> regex = new LinkedHashMap<>();
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        // a wrong text is reported once for its place in its function, whatever place the function is reached from
        private final Set<Place> reported = new HashSet<>();
        // the plan has a JWT grant, which evaluates the declared variables as templates
        private boolean jwtGrant;

        // a step and its children; a query under the split of a ForEach is evaluated without the run's variables
        void step(PlanStep step, boolean withoutVariables) {
            node(step, step.node(), withoutVariables);
            PlanStep split = step.node() instanceof ForEach ? step.child("splitToListQuery") : null;
            for (PlanStep child : step.children()) {
                step(child, withoutVariables || child == split);
            }
        }

        private void node(PlanStep step, Base node, boolean withoutVariables) {
            switch (node) {
                case Operation operation -> operation(step, operation);
                case StringBodyPublisherProducer(Template text) -> template(step, "text", text);
                case JwtTokenBodyPublisherProducer(Identity identity, _, Template token) -> jwt(step, identity, token);
                case AddContent(Expression position, Template contentKey, Map<String, Object> state) ->
                        addContent(step, position, contentKey, state);
                case Publish(Expression position) -> value(step, POSITION, position);
                case JqPath(String expression, Map<String, String> bindings) -> {
                    bindings(step, bindings, withoutVariables);
                    if (isNotTemplate(step, expression)) {
                        query(step, expression, jq, QueryCompiler::jq);
                    }
                }
                case XPath(String expression, Map<String, String> bindings) -> {
                    bindings(step, bindings, withoutVariables);
                    if (isNotTemplate(step, expression)) {
                        checkXPath(step, expression);
                    }
                }
                case RegEx(_, String expression) -> query(step, expression, regex, QueryCompiler::regex);
                case Eval(_, _, Expression expression) -> value(step, EXPRESSION, expression);
                case Paginate(_, Map<String, String> variables, _, _, _, _, _) ->
                        variables.forEach((name, value) -> expression(step, entry(VARIABLES, name), value));
                case WhenExpressionIsTrue(Expression expression) -> {
                    expression(step, EXPRESSION, text(expression));
                    // the paginate fills the condition's text as a template for a log line
                    template(step, EXPRESSION, expression);
                }
                case WhenVariableIsNull(String identifier) -> template(step, "identifier", identifier);
                default -> {
                    // no text of its own is evaluated: its parts are steps of their own
                }
            }
        }

        // the URL, and the values of the request headers: the index of a value too when a header has more than one
        private void operation(PlanStep step, Operation operation) {
            template(step, "url", operation.url());
            if (operation.headers() != null) {
                operation.headers().forEach((name, values) -> {
                    String field = entry("headers", name);
                    for (int i = 0; i < values.size(); i++) {
                        template(step, values.size() == 1 ? field : field + "[" + i + "]", values.get(i));
                    }
                });
            }
        }

        // the identity's issuer and time to live, and the token
        private void jwt(PlanStep step, Identity identity, Template token) {
            jwtGrant = true;
            if (identity instanceof JwtIdentity(_, _, JwtClaims claims) && claims != null) {
                template(step, "identity.claims.issuer", claims.issuer());
                template(step, "identity.claims.timeToLiveInSeconds", claims.timeToLiveInSeconds());
            }
            template(step, "token", token);
        }

        // the position, the content key, and the state's keys and text values
        private void addContent(PlanStep step, Expression position, Template contentKey, Map<String, Object> state) {
            value(step, POSITION, position);
            template(step, "contentKey", contentKey);
            state.forEach((key, value) -> {
                String field = entry("state", key);
                expression(step, field, key);
                if (value instanceof String text) {
                    template(step, field, text);
                }
            });
        }

        private void template(PlanStep step, String field, Value value) {
            template(step, field, text(value));
        }

        void template(PlanStep step, String field, String text) {
            compile(step, field, text, templates, ExpressionCompiler::template);
        }

        private void value(PlanStep step, String field, Expression expression) {
            compile(step, field, text(expression), expressions, ExpressionCompiler::value);
        }

        void expression(PlanStep step, String field, String text) {
            compile(step, field, text, expressions, ExpressionCompiler::expression);
        }

        // a text is compiled at every place, since a field may refuse what another accepts, and kept once
        private <T> void compile(PlanStep step, String field, String text, Map<String, T> table,
                                 Function<String, T> compiler) {
            if (text == null) {
                return;
            }
            try {
                T compiled = compiler.apply(text);
                table.putIfAbsent(text, compiled);
            } catch (ExpressionSyntaxException e) {
                report(step, field, e.code(), new Diagnostic.Range(e.start(), e.end()), e.describe(text));
            }
        }

        // a query text, compiled once and kept by its text in its language's table
        private <T> void query(PlanStep step, String text, Map<String, T> table, Function<String, T> compiler) {
            if (text == null || table.containsKey(text)) {
                return;
            }
            try {
                table.put(text, compiler.apply(text));
            } catch (QuerySyntaxException e) {
                report(step, EXPRESSION, QueryCompiler.SYNTAX, e.range(), e.getMessage());
            }
        }

        // an XPath expression is checked only: it is compiled when it is evaluated
        private void checkXPath(PlanStep step, String text) {
            if (text == null) {
                return;
            }
            try {
                QueryCompiler.checkXPath(text);
            } catch (QuerySyntaxException e) {
                report(step, EXPRESSION, QueryCompiler.SYNTAX, e.range(), e.getMessage());
            }
        }

        // a jq or an XPath text that holds a ${ is an error, and is not compiled
        private boolean isNotTemplate(PlanStep step, String text) {
            Diagnostic.Range range = QueryCompiler.templateRange(text);
            if (range != null) {
                report(step, EXPRESSION, QueryCompiler.TEMPLATE, range, "A query text is not a template: the ${ at"
                        + " offset " + range.start() + " is not evaluated; a value of the run is given to a query with"
                        + " a binding, which the query reads as $name");
            }
            return range == null;
        }

        // the bindings of a query that is evaluated without the run's variables can have no value
        private void bindings(PlanStep step, Map<String, String> bindings, boolean withoutVariables) {
            List<String> unreadable = bindings.keySet().stream().filter(name -> !QueryCompiler.isBindingName(name)).toList();
            if (!unreadable.isEmpty()) {
                report(step, BINDINGS, QueryCompiler.BINDING_NAME, null, "A query reads a binding as $name, so its name"
                        + " is a letter or an underscore, then letters, digits and underscores: " + unreadable);
            }
            if (withoutVariables && !bindings.isEmpty()) {
                report(step, BINDINGS, QueryCompiler.BINDING_OUT_OF_SCOPE, null, "The query is the split query of a"
                        + " ForEach, or under it, which is evaluated without the run's variables: its bindings "
                        + bindings.keySet().stream().map(name -> "$" + name).toList() + " can have no value");
            }
        }

        // a variable given to the worker, as a template: it is in no specification, so its diagnostic says whose it
        // is, and it is a value the caller gave, which may be a secret, so no part of it is shown
        void workerVariable(String name, String text) {
            try {
                templates.putIfAbsent(text, ExpressionCompiler.template(text));
            } catch (ExpressionSyntaxException e) {
                diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, e.code(), null, entry(VARIABLES, name),
                        new Diagnostic.Range(e.start(), e.end()), WORKER_VARIABLE, null));
            }
        }

        private void report(PlanStep step, String field, String code, Diagnostic.Range range, String message) {
            Place place = step == null
                    ? new Place(null, List.of(), field, code, range)
                    : new Place(step.functionId(), step.address().inFunction(), field, code, range);
            if (reported.add(place)) {
                diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, code,
                        step == null ? null : step.address(), field, range, message, null));
            }
        }

        private static String text(Value value) {
            return value == null ? null : value.text();
        }
    }

    // where a wrong text is in the specification: a function, the place in it, the field, and the problem
    private record Place(String functionId, List<StepAddress.Segment> inFunction, String field, String code,
                         Diagnostic.Range range) {
    }
}
