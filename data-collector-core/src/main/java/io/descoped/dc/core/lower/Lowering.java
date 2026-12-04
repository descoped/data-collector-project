package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Lowers the model of a specification ({@link io.descoped.dc.api.model}) to today's nodes
 * ({@link io.descoped.dc.api.node}), as the JSON reader and the builders give them, so that the engine runs a
 * specification read from text.
 * <p>
 * The lowering is a function of the model alone: it reads no file, looks up no service and loads no class, and keeps
 * nothing between calls. What it makes of each kind:
 * <ul>
 *   <li>the specification: its headers, variables, topic ({@code global.topic}) and entry limit
 *       ({@code MAX_NUMBER_OF_ITERATIONS}, as text) in the flow context; its certificate and identities in the
 *       security. A value is text: a template as written, an expression in <code>${</code> and <code>}</code>;</li>
 *   <li>an identity: a {@code JwtIdentity} with the header claims {@code alg} {@code RS256} and the bundle, and its
 *       issuer, audience, scope, time to live ({@code timeToLiveInSeconds}) and other claims as claims, sorted by
 *       name;</li>
 *   <li>a paginate: a {@code Paginate} whose variable is the cursor's alias, set to the cursor's variable, whose one
 *       target is the call of the page, whose threshold is the read-ahead, and which adds the page content at the
 *       alias when it keeps pages; its condition a {@code WhenVariableIsNull} or a
 *       {@code WhenExpressionIsTrue};</li>
 *   <li>a request: its operation, accepts, retry and body as {@code RequestLowering} says, its steps as
 *       {@code StepLowering} says and its queries as {@code QueryLowering} says.</li>
 * </ul>
 * The lowering runs {@link ModelChecks} first, and lowers only a model whose records fit together: when the checks give
 * an error, the result is their diagnostics and nothing is lowered. Their warnings do not stop it: they are the
 * diagnostics of a lowered specification, and come first among the diagnostics of a lowering that fails. The rest
 * of the lowering relies on a checked model: every call names a function of the specification, every signed body an
 * identity of it, every store is inside items on every call path, and every next step is directly in its function.
 * <p>
 * What today's nodes cannot hold is a diagnostic, with a code of {@link LoweringCodes}, never an exception. (Where
 * the lowering relies on the checks it guards itself with an {@code IllegalStateException}, which a model that
 * went through {@link #lower} cannot reach.) A
 * diagnostic's address is in the model's terms, as the source map of a text reads it: the function's id, then the
 * index path of the step through the {@code steps} of the function and of the items and each blocks it is in (the
 * call of a paginate is its {@code page}, index 0), then the parts down to what is wrong, such as
 * {@code :split:input}; its field is the component of that part, or {@code null} for the whole step. A diagnostic
 * about the specification has no address. No message shows the text of a template, an expression or a query.
 */
public final class Lowering {

    private static final String GLOBAL_TOPIC = "global.topic";
    private static final String MAX_NUMBER_OF_ITERATIONS = "MAX_NUMBER_OF_ITERATIONS";
    private static final String ALG = "RS256";
    private static final String TIME_TO_LIVE_IN_SECONDS = "timeToLiveInSeconds";
    private static final Set<String> FIELD_CLAIMS = Set.of("issuer", "audience", "scope", TIME_TO_LIVE_IN_SECONDS);

    private final Specification model;
    private final Findings findings = new Findings();

    private Lowering(Specification model) {
        this.model = model;
    }

    /**
     * Lowers a model to today's nodes.
     *
     * @param model the model
     * @return the specification with the warnings of the checks, or the errors of the checks, or the diagnostics of
     * what today's nodes cannot hold
     * @throws NullPointerException if the model is {@code null}
     */
    public static LoweredSpecification lower(Specification model) {
        Objects.requireNonNull(model, "model");
        return new Lowering(model).lower();
    }

    private LoweredSpecification lower() {
        List<Diagnostic> checks = ModelChecks.check(model);
        if (checks.stream().anyMatch(Diagnostic::isError)) {
            return new LoweredSpecification(null, checks);
        }
        Map<String, JwtIdentity> identities = new LinkedHashMap<>();
        model.identities().forEach(identity -> identities.put(identity.id(), identity(identity)));
        QueryLowering queries = new QueryLowering(findings);
        StepLowering steps = new StepLowering(queries, findings);
        RequestLowering requests = new RequestLowering(identities, steps, queries, findings);
        Map<String, Node> functions = new LinkedHashMap<>();
        for (Function function : model.functions().values()) {
            functions.put(function.id(), switch (function) {
                case Request request -> requests.request(request);
                case Paginate paginate -> paginate(paginate, steps);
            });
        }
        if (!findings.diagnostics().isEmpty()) {
            List<Diagnostic> diagnostics = new ArrayList<>(checks);
            diagnostics.addAll(findings.diagnostics());
            return new LoweredSpecification(null, diagnostics);
        }
        Security security = new Security(model.certificate(), new ArrayList<Identity>(identities.values()));
        return new LoweredSpecification(new io.descoped.dc.api.Specification(model.id(), model.name(), flowContext(),
                security, model.start(), functions), checks);
    }

    private FlowContext flowContext() {
        Map<String, Object> variables = new LinkedHashMap<>();
        model.variables().forEach((name, value) -> variables.put(name, Values.text(value)));
        Map<Object, Object> globalState = new LinkedHashMap<>();
        globalState.put(GLOBAL_TOPIC, model.topic());
        if (model.entryLimit() != null) {
            globalState.put(MAX_NUMBER_OF_ITERATIONS, model.entryLimit().toString());
        }
        return new FlowContext(Values.headers(model.headers()), variables, globalState);
    }

    // the fields of the identity are claims, as the other claims are; a claim may not have a field's name
    private JwtIdentity identity(io.descoped.dc.api.model.JwtIdentity identity) {
        Map<String, String> claims = new TreeMap<>();
        identity.claims().forEach((name, value) -> {
            if (FIELD_CLAIMS.contains(name)) {
                findings.error(LoweringCodes.RESERVED_NAME, null,
                        "identities[" + identity.id() + "]:claims[" + name + "]",
                        "The claim " + name + " of the identity " + identity.id() + " is one of its fields");
            } else {
                claims.put(name, Values.text(value));
            }
        });
        claims.put("issuer", Values.text(identity.issuer()));
        claims.put("audience", Values.text(identity.audience()));
        claims.put("scope", Values.text(identity.scope()));
        claims.put(TIME_TO_LIVE_IN_SECONDS, Values.text(identity.timeToLive()));
        return new JwtIdentity(identity.id(), new JwtHeaderClaims().alg(ALG).x509CertChain(identity.bundle()),
                new JwtClaims(claims));
    }

    private io.descoped.dc.api.node.Paginate paginate(Paginate paginate, StepLowering steps) {
        Execute page = steps.call(paginate.page(), StepAddress.of(paginate.id()).step("page", 0));
        Cursor cursor = paginate.cursor();
        Condition condition = switch (paginate.until()) {
            case IsNull isNull -> new WhenVariableIsNull(isNull.variable());
            case IsTrue isTrue -> new WhenExpressionIsTrue(Values.expression(isTrue.expression()));
        };
        return new io.descoped.dc.api.node.Paginate(paginate.id(),
                Map.of(cursor.alias(), "${" + cursor.variable() + "}"), List.of(page), paginate.readAhead(),
                condition, paginate.keepPages(), paginate.keepPages() ? cursor.alias() : null);
    }
}
