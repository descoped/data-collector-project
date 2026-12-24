package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.api.Carry;
import io.descoped.dc.dsl.api.Each;
import io.descoped.dc.dsl.api.Feed;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.JsonItemsTerm;
import io.descoped.dc.dsl.api.Process;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Start;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.api.XmlItemsTerm;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.crawl.Crawl;
import io.descoped.dc.dsl.journey.Journey;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.TextPart;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.server.JsonAnswers;

import java.util.List;
import java.util.Locale;

/**
 * What the text of a specification declares, for an editor beside the text: its id, topic, features, parameters and
 * functions, with their lines. It is read from the syntax tree, so a text that is still being written has the outline
 * of what could be read, and it says nothing of whether the specification can run.
 */
final class SpecificationOutline {

    private static final String NAME = "name";
    private static final String LINE = "line";
    private static final String TYPE = "type";
    private static final String PARAMETERS = "parameters";
    private static final String DEFAULT = "default";

    private final String text;

    private SpecificationOutline(String text) {
        this.text = text;
    }

    static ObjectNode of(String text) {
        ParseResult parsed = SpecificationParser.parse(SpecificationBody.BODY, text, SpecificationCheck.language());
        return new SpecificationOutline(text).answer(parsed);
    }

    private ObjectNode answer(ParseResult parsed) {
        ObjectNode answer = JsonAnswers.object();
        Specification specification = parsed.tree() == null ? null : parsed.tree().specification();
        answer.put("complete", !parsed.hasErrors() && specification != null);
        answer.put("id", specification == null ? null : name(specification.id()));
        answer.put(NAME, specification == null ? null : string(specification.name()));
        answer.putNull("topic");
        ArrayNode uses = answer.putArray("uses");
        ArrayNode parameters = answer.putArray(PARAMETERS);
        ArrayNode functions = answer.putArray("functions");
        if (specification == null) {
            return answer;
        }
        if (specification.uses() != null) {
            specification.uses().features().stream().filter(use -> use.feature() != null && use.version() != null)
                    .forEach(use -> uses.addObject().put("feature", use.feature().text())
                            .put("version", use.version().written()));
        }
        specification.headers().forEach(header -> {
            if (header instanceof Topic topic) {
                answer.put("topic", string(topic.topic()));
            } else if (header instanceof Parameter parameter && parameter.name() != null) {
                value(parameters.addObject().put(NAME, parameter.name().text()), parameter.value())
                        .put(LINE, parameter.span().line());
            }
        });
        specification.functions().stream().filter(function -> nameOf(function) != null)
                .forEach(function -> function(functions.addObject(), function));
        return answer;
    }

    private static Name nameOf(Function function) {
        return switch (function) {
            case Request request -> request.name();
            case Feed feed -> feed.name();
            case Crawl crawl -> crawl.name();
            case Journey journey -> journey.name();
            case ConnectorFunction connector -> connector.name();
        };
    }

    // a connector's kind is `connector`, and its feature says which: any connector the server has
    private void function(ObjectNode node, Function function) {
        node.put("id", nameOf(function).text());
        List<Name> parameters = List.of();
        List<Step> steps = List.of();
        Start start = null;
        boolean carries = false;
        String connector = null;
        String kind;
        switch (function) {
            case Request request -> {
                kind = request.method() == null ? "get" : request.method().name().toLowerCase(Locale.ROOT);
                parameters = request.parameters();
                steps = request.steps();
            }
            case Feed feed -> {
                kind = "feed";
                parameters = feed.parameters();
                steps = feed.steps();
                start = feed.paging().stream().filter(Start.class::isInstance).map(Start.class::cast)
                        .filter(line -> line.name() != null).findFirst().orElse(null);
                carries = feed.paging().stream().anyMatch(Carry.class::isInstance);
            }
            case Crawl _ -> kind = "crawl";
            case Journey journey -> {
                kind = "journey";
                steps = journey.steps();
            }
            case ConnectorFunction declared -> {
                kind = "connector";
                connector = name(declared.feature());
            }
        }
        node.put("kind", kind);
        node.put("connector", connector);
        ArrayNode names = node.putArray(PARAMETERS);
        parameters.forEach(parameter -> names.add(parameter.text()));
        paging(node, start);
        node.put("carries", carries);
        node.put("items-file", steps.stream().anyMatch(SpecificationOutline::readsItemsFile));
        node.put("process", steps.stream().anyMatch(SpecificationOutline::processes));
        node.put(LINE, function.span().line());
    }

    // the paging value of a feed; its default is null when the source gives it, by a request of its own
    private void paging(ObjectNode node, Start start) {
        if (start == null) {
            node.putNull("paging");
            return;
        }
        ObjectNode paging = node.putObject("paging").put(NAME, start.name().text());
        if (start.value() == null) {
            paging.put(TYPE, "request").putNull(DEFAULT);
        } else {
            value(paging, start.value());
        }
    }

    private static boolean readsItemsFile(Step step) {
        return switch (step) {
            case Items items -> items.split() != null && items.split().terms().stream()
                    .anyMatch(term -> term instanceof JsonItemsTerm || term instanceof XmlItemsTerm)
                    || items.steps().stream().anyMatch(SpecificationOutline::readsItemsFile);
            case Each each -> each.steps().stream().anyMatch(SpecificationOutline::readsItemsFile);
            default -> false;
        };
    }

    private static boolean processes(Step step) {
        return switch (step) {
            case Process _ -> true;
            case Items items -> items.steps().stream().anyMatch(SpecificationOutline::processes);
            case Each each -> each.steps().stream().anyMatch(SpecificationOutline::processes);
            default -> false;
        };
    }

    // a value as its type and its text: a string without its quotes, anything else as the text writes it, so a
    // setting or a secret is its name in the text, never its value
    private ObjectNode value(ObjectNode node, Value value) {
        return switch (value) {
            case null -> node.putNull(TYPE).putNull(DEFAULT);
            case StringLiteral literal -> {
                boolean template = literal.parts().stream().anyMatch(Placeholder.class::isInstance);
                yield node.put(TYPE, template ? "template" : "string").put(DEFAULT, string(literal));
            }
            case IntegerLiteral literal -> node.put(TYPE, "integer").put(DEFAULT, literal.value());
            case BooleanLiteral literal -> node.put(TYPE, "boolean").put(DEFAULT, literal.value());
            case SettingValue setting -> node.put(TYPE, "setting").put(DEFAULT, written(setting));
            case SecretValue secret -> node.put(TYPE, "secret").put(DEFAULT, written(secret));
            case CallValue call -> node.put(TYPE, "call").put(DEFAULT, written(call));
        };
    }

    private String written(Value value) {
        return text.substring(value.span().start(), value.span().end());
    }

    private static String name(Name name) {
        return name == null ? null : name.text();
    }

    private static String string(StringLiteral literal) {
        if (literal == null) {
            return null;
        }
        StringBuilder string = new StringBuilder();
        literal.parts().forEach(part -> string.append(switch (part) {
            case TextPart plain -> plain.text();
            case Placeholder placeholder -> placeholder.written();
        }));
        return string.toString();
    }
}
