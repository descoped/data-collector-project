package io.descoped.dc.core.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Part;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * dc's checks of the block of a connector ({@link ConnectorCodes}), beside the checks on the model and those of every
 * value (its names and calls, {@code ModelVariables} and {@code ModelTexts}): no value reads a secret
 * ({@link ConnectorCodes#SECRET}), and a value reads a setting or a call only in a slot the connector marks hidden
 * ({@link ConnectorCodes#HIDDEN_VALUE}), directly or through a parameter, in every line of the block, whatever made
 * the model; each line's word is one of the block it stands in ({@link ConnectorCodes#UNKNOWN_WORD}), each field a slot
 * of its word ({@link ConnectorCodes#UNKNOWN_SLOT}), and only a word that opens a block has lines
 * ({@link ConnectorCodes#NO_BLOCK}); a login stands only in a slot of the kind {@code login}, which holds nothing else
 * ({@link ConnectorCodes#LOGIN_SLOT}), and names a login the specification has ({@link ConnectorCodes#UNKNOWN_LOGIN}),
 * which, unless it is the block's own, lists the origins it goes to ({@link ConnectorCodes#LOGIN_ORIGINS});
 * then, when dc found nothing, the connector's own check
 * ({@link ConnectorProvider#check(Connector)}), given the tree, whose problems dc reports at the place of their line,
 * which it finds by identity among the lines it gave, with the code the problem gives, which must be one the
 * connector's words declare ({@link ConnectorCodes#UNKNOWN_LINE}, {@link ConnectorCodes#UNKNOWN_CODE} for a broken
 * provider, and {@link ConnectorCodes#CHECK_FAILED} when its check throws or gives no list, with the class of the
 * failure alone). A message of dc's names a value by its slot and line, never by what it holds. A connector is the one
 * function of its specification, beside its logins ({@link ConnectorCodes#NOT_ALONE}), and its specification has a
 * source ({@link ConnectorCodes#NO_SOURCE}).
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
     * @return the errors, connector by connector: whether it is alone and has a source, its values in the order
     * written, then its own check's; empty when the model has no connector
     */
    public static List<Diagnostic> check(Specification model, ConnectorProviders connectors) {
        ConnectorChecks checks = new ConnectorChecks(model);
        for (Function function : model.functions().values()) {
            if (function instanceof Connector connector) {
                checks.alone(connector);
                Optional<ConnectorProvider> provider = connectors.find(connector.feature());
                Optional<FeatureGrammar> grammar = connectors.grammar(connector.feature());
                if (provider.isPresent() && grammar.isPresent()) {
                    checks.connector(connector, provider.get(), grammar.get());
                }
            }
        }
        return List.copyOf(checks.diagnostics);
    }

    // a connector is the one function of its specification, beside its logins, and its specification has a source
    private void alone(Connector connector) {
        StepAddress at = StepAddress.of(connector.id());
        if (model.functions().size() > 1) {
            error(ConnectorCodes.NOT_ALONE, at, null, "The function " + connector.id() + " is of the connector "
                    + connector.feature() + ", which must be the only function of its specification: only its logins"
                    + " may appear beside it");
        }
        if (model.source() == null) {
            error(ConnectorCodes.NO_SOURCE, at, null, "The function " + connector.id() + " is of the connector "
                    + connector.feature() + ", whose requests go to the source's origin: the specification has no"
                    + " source");
        }
    }

    private void connector(Connector connector, ConnectorProvider provider, FeatureGrammar grammar) {
        Map<String, Word> words = new HashMap<>();
        grammar.words().forEach(word -> words.put(word.in() + " " + word.word(), word));
        // the block each line stands in, null under a line whose word is not known or opens none
        Map<Line, String> blocks = new IdentityHashMap<>();
        blocks(connector.lines(), connector.feature(), words, blocks);
        Map<Line, StepAddress> addresses = new IdentityHashMap<>();
        int before = diagnostics.size();
        // every line, whatever made the model: its word and slots against the connector's words, and its values
        ConnectorValues.lines(connector, (line, at) -> {
            addresses.put(line, at);
            line(connector, line, at, blocks.get(line), words);
        });
        if (diagnostics.size() > before) {
            // a block dc refused is not given to the connector's own check
            return;
        }
        problems(connector, provider, grammar, addresses);
    }

    private static void blocks(List<Line> lines, String block, Map<String, Word> words, Map<Line, String> blocks) {
        for (Line line : lines) {
            blocks.put(line, block);
            Word word = block == null ? null : words.get(block + " " + line.word());
            blocks(line.lines(), word == null ? null : opens(word.follows()), words, blocks);
        }
    }

    private void line(Connector connector, Line line, StepAddress at, String block, Map<String, Word> words) {
        Word word = block == null ? null : words.get(block + " " + line.word());
        String of = " of the connector " + connector.id();
        if (block != null && word == null) {
            error(ConnectorCodes.UNKNOWN_WORD, at, null, "The line " + line.word() + of + " is not a keyword of the"
                    + " block it appears in, " + block);
        }
        if (word != null && !line.lines().isEmpty() && opens(word.follows()) == null) {
            error(ConnectorCodes.NO_BLOCK, at, null, "The line " + line.word() + of + " has lines of a block, and"
                    + " its keyword opens none");
        }
        line.fields().forEach((slot, fields) -> {
            Part.Slot part = word == null ? null : slot(word.follows(), slot);
            if (word != null && part == null) {
                error(ConnectorCodes.UNKNOWN_SLOT, at.part(slot), null, "The line " + line.word() + of + " has a"
                        + " field " + slot + ", which is no slot of its keyword");
            }
            for (int k = 0; k < fields.size(); k++) {
                Field field = fields.get(k);
                if (field instanceof Field.Text(var value)) {
                    value(connector, line, slot, part != null && part.hidden(), value, at.part(slot).index(k));
                }
                if (part != null) {
                    login(connector, line, slot, part, field, at.part(slot).index(k));
                }
            }
        });
    }

    // a login in a slot of the kind login, and only there, which names a login of the specification
    private void login(Connector connector, Line line, String slot, Part.Slot part, Field field, StepAddress at) {
        String of = "The " + slot + " of the line " + line.word() + " of the connector " + connector.id();
        boolean loginSlot = part.kind() == SlotKind.LOGIN;
        if (field instanceof Field.Login(var login)) {
            if (!loginSlot) {
                error(ConnectorCodes.LOGIN_SLOT, at, null, of + " contains a login, and the slot is not one of the kind"
                        + " login");
            } else {
                Optional<Login> declared = model.logins().stream().filter(each -> each.id().equals(login))
                        .findFirst();
                if (declared.isEmpty()) {
                    error(ConnectorCodes.UNKNOWN_LOGIN, at, null, of + " names the login " + login + ", which the"
                            + " specification does not have");
                } else if (!login.equals(connector.login()) && declared.get().origins().isEmpty()) {
                    error(ConnectorCodes.LOGIN_ORIGINS, at, null, of + " names the login " + login + ", which lists"
                            + " no origin with for: a login beside the block's own goes only to the origins it lists,"
                            + " never to the source's");
                }
            }
        } else if (loginSlot) {
            error(ConnectorCodes.LOGIN_SLOT, at, null, of + " is of the kind login, and contains no login");
        }
    }

    private void problems(Connector connector, ConnectorProvider provider, FeatureGrammar grammar,
                          Map<Line, StepAddress> addresses) {
        StepAddress at = StepAddress.of(connector.id());
        List<Problem> problems;
        try {
            problems = provider.check(connector);
        } catch (RuntimeException e) {
            // nothing of the failure but its class: its message and its cause are the provider's, and may hold a value
            error(ConnectorCodes.CHECK_FAILED, at, null, "The connector " + connector.feature() + " failed to check"
                    + " the function " + connector.id() + " with " + e.getClass().getName() + ": the provider is"
                    + " broken");
            return;
        }
        if (problems == null) {
            error(ConnectorCodes.CHECK_FAILED, at, null, "The connector " + connector.feature() + " returned no list of"
                    + " problems for the function " + connector.id() + ": the provider is broken");
            return;
        }
        Set<String> codes = new HashSet<>(grammar.codes().stream().map(Code::code).toList());
        for (Problem problem : problems) {
            StepAddress line = addresses.get(problem.line());
            if (line == null) {
                error(ConnectorCodes.UNKNOWN_LINE, at, null, "The connector " + connector.feature() + " reports a"
                        + " problem at a line that is not in the block of the function " + connector.id()
                        + " it was passed: the provider is broken");
            } else if (!codes.contains(problem.code())) {
                error(ConnectorCodes.UNKNOWN_CODE, line, problem.slot(), "The connector " + connector.feature()
                        + " reports a problem with a code its keywords do not declare: the provider is broken");
            } else {
                error(problem.code(), line, problem.slot(), problem.message());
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

    // the slot of the name among the parts and those they hold, or null
    private static Part.Slot slot(List<Part> parts, String name) {
        for (Part part : parts) {
            Part.Slot found = switch (part) {
                case Part.Slot slot -> slot.name().equals(name) ? slot : null;
                case Part.Option(var inner) -> slot(inner, name);
                case Part.Repeat(var inner) -> slot(inner, name);
                case Part.Choice(var choices) -> choices.stream().map(choice -> slot(choice, name))
                        .filter(Objects::nonNull).findFirst().orElse(null);
                case Part.Keyword _, Part.Sign _, Part.Opens _ -> null;
            };
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    // the block a word opens: its last part
    private static String opens(List<Part> parts) {
        return !parts.isEmpty() && parts.getLast() instanceof Part.Opens(var block) ? block : null;
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }
}
