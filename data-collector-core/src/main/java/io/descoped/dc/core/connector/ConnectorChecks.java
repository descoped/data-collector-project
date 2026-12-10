package io.descoped.dc.core.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Part;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.value.Values;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * dc's checks of the block of a connector ({@link ConnectorCodes}), beside the checks on the model and those of every
 * value (its names and calls, {@code ModelVariables} and {@code ModelTexts}): no value reads a secret
 * ({@link ConnectorCodes#SECRET}), and a value reads a setting or a call only in a slot the connector marks hidden
 * ({@link ConnectorCodes#HIDDEN_VALUE}), directly or through a parameter; then the connector's own check
 * ({@link ConnectorProvider#check(Connector)}), given the tree, whose problems dc reports at the place of their line,
 * which it finds by identity among the lines it gave, with the code the problem gives, which must be one the
 * connector's words declare ({@link ConnectorCodes#UNKNOWN_LINE}, {@link ConnectorCodes#UNKNOWN_CODE} for a broken
 * provider). A message of dc's names a value by its slot and line, never by what it holds. dc does not run a
 * connector yet: {@link #notBuilt(Specification)} refuses each.
 */
public final class ConnectorChecks {

    private final Specification model;
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    private ConnectorChecks(Specification model) {
        this.model = model;
    }

    /**
     * Checks the connectors of a model.
     *
     * @param model      the model, whose uses names each connector it has
     * @param connectors the connectors dc has
     * @return the errors, connector by connector: its values in the order written, then its own check's; empty when
     * the model has no connector
     * @throws IllegalStateException if a connector's own check fails, or gives no list
     */
    public static List<Diagnostic> check(Specification model, ConnectorProviders connectors) {
        ConnectorChecks checks = new ConnectorChecks(model);
        for (Function function : model.functions().values()) {
            if (function instanceof Connector connector) {
                Optional<ConnectorProvider> provider = connectors.find(connector.feature());
                Optional<FeatureGrammar> grammar = connectors.grammar(connector.feature());
                if (provider.isPresent() && grammar.isPresent()) {
                    checks.connector(connector, provider.get(), grammar.get());
                }
            }
        }
        return List.copyOf(checks.diagnostics);
    }

    /**
     * Refuses each connector of a model: dc does not run one yet.
     *
     * @param model the model
     * @return an error for each connector; empty when the model has none
     */
    public static List<Diagnostic> notBuilt(Specification model) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Function function : model.functions().values()) {
            if (function instanceof Connector connector) {
                diagnostics.add(Diagnostic.error(ConnectorCodes.NOT_BUILT, StepAddress.of(connector.id()), null,
                        "The function " + connector.id() + " is of the connector " + connector.feature() + ", which"
                                + " dc reads and checks, and does not run yet"));
            }
        }
        return diagnostics;
    }

    private void connector(Connector connector, ConnectorProvider provider, FeatureGrammar grammar) {
        Map<String, Word> words = new HashMap<>();
        grammar.words().forEach(word -> words.put(word.in() + " " + word.word(), word));
        Map<Line, StepAddress> addresses = new IdentityHashMap<>();
        lines(connector, connector.lines(), connector.feature(), StepAddress.of(connector.id()), words, addresses);
        List<Problem> problems;
        try {
            problems = provider.check(connector);
        } catch (RuntimeException e) {
            // the provider's message is not shown: the class of the failure says what went wrong
            throw new IllegalStateException("The connector provider '" + connector.feature() + "' failed to check"
                    + " the function " + connector.id() + " with " + e.getClass().getName(), e);
        }
        if (problems == null) {
            throw new IllegalStateException("The connector provider '" + connector.feature() + "' gave no list of"
                    + " problems for the function " + connector.id());
        }
        Set<String> codes = new HashSet<>(grammar.codes().stream().map(Code::code).toList());
        StepAddress at = StepAddress.of(connector.id());
        for (Problem problem : problems) {
            StepAddress line = addresses.get(problem.line());
            if (line == null) {
                error(ConnectorCodes.UNKNOWN_LINE, at, null, "The connector " + connector.feature() + " gives a"
                        + " problem at a line that is not one of the block of the function " + connector.id()
                        + " it was given: the provider is broken");
            } else if (!codes.contains(problem.code())) {
                error(ConnectorCodes.UNKNOWN_CODE, line, problem.slot(), "The connector " + connector.feature()
                        + " gives a problem with a code its words do not declare: the provider is broken");
            } else {
                error(problem.code(), line, problem.slot(), problem.message());
            }
        }
    }

    private void lines(Connector connector, List<Line> lines, String block, StepAddress at, Map<String, Word> words,
                       Map<Line, StepAddress> addresses) {
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            StepAddress address = at.step("lines", i);
            addresses.put(line, address);
            Word word = words.get(block + " " + line.word());
            line.fields().forEach((slot, fields) -> {
                for (int k = 0; k < fields.size(); k++) {
                    if (fields.get(k) instanceof Field.Text(var value)) {
                        value(connector, line, slot, word != null && hidden(word.follows(), slot), value,
                                address.part(slot).index(k));
                    }
                }
            });
            String opens = word == null ? null : opens(word.follows());
            if (opens != null) {
                lines(connector, line.lines(), opens, address, words, addresses);
            }
        }
    }

    private void value(Connector connector, Line line, String slot, boolean hidden, Value value, StepAddress at) {
        String of = "The " + slot + " of the line " + line.word() + " of the connector " + connector.id();
        if (reads(value, Values::readsSecret, new HashSet<>())) {
            error(ConnectorCodes.SECRET, at, null, of + " reads a secret, directly or through a parameter: a"
                    + " connector's credentials are its login's, which dc applies");
        } else if (!hidden && reads(value, each -> Values.readsSetting(each) || !Values.calls(each).isEmpty(),
                new HashSet<>())) {
            error(ConnectorCodes.HIDDEN_VALUE, at, null, of + " reads a setting or a call, directly or through a"
                    + " parameter, and the slot is not one the connector keeps hidden: it takes no setting or call");
        }
    }

    // whether a value reads what the test finds, directly or through a parameter of the specification
    private boolean reads(Value value, Predicate<Value> test, Set<String> seen) {
        if (test.test(value)) {
            return true;
        }
        for (String name : Values.names(value)) {
            Value parameter = model.parameters().get(name);
            if (parameter != null && seen.add(name) && reads(parameter, test, seen)) {
                return true;
            }
        }
        return false;
    }

    // whether the slot of the name, among the parts and those they hold, is hidden
    private static boolean hidden(List<Part> parts, String slot) {
        for (Part part : parts) {
            boolean found = switch (part) {
                case Part.Slot(var name, _, _, var hidden) -> name.equals(slot) && hidden;
                case Part.Option(var inner) -> hidden(inner, slot);
                case Part.Repeat(var inner) -> hidden(inner, slot);
                case Part.Choice(var choices) -> choices.stream().anyMatch(choice -> hidden(choice, slot));
                case Part.Keyword _, Part.Sign _, Part.Opens _ -> false;
            };
            if (found) {
                return true;
            }
        }
        return false;
    }

    // the block a word opens: its last part
    private static String opens(List<Part> parts) {
        return !parts.isEmpty() && parts.getLast() instanceof Part.Opens(var block) ? block : null;
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }
}
