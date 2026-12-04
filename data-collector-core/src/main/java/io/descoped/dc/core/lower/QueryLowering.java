package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.XmlToken;
import io.descoped.dc.api.plan.StepAddress;

/**
 * Lowers the queries of the model to today's query nodes: a language query to {@code JqPath}, {@code XPath} or
 * {@code RegEx}, an evaluation to {@code Eval}, the response body to {@code Body} and the items of a stream to
 * {@code JsonToken} or {@code XmlToken}.
 */
final class QueryLowering {

    private static final String JQ = "jq";
    private static final String XPATH = "xpath";
    private static final String REGEX = "regex";
    private static final String INPUT = "input";

    private final Findings findings;

    QueryLowering(Findings findings) {
        this.findings = findings;
    }

    /**
     * Lowers a query.
     *
     * @param query   the query
     * @param address the address of the query: the part of its step that holds it
     * @return the node; when there is a diagnostic, whatever comes closest, which is not used
     */
    io.descoped.dc.api.node.Query query(Query query, StepAddress address) {
        return switch (query) {
            case LanguageQuery language -> language(language, address);
            case Eval eval -> new io.descoped.dc.api.node.Eval(
                    eval.input() == null ? null : query(eval.input(), address.part(INPUT)), eval.bind(),
                    Values.expression(eval.expression()));
            case ResponseBody _ -> new Body();
            case StreamItems items -> items.format() == StreamFormat.JSON ? new JsonToken() : new XmlToken();
        };
    }

    private io.descoped.dc.api.node.Query language(LanguageQuery query, StepAddress address) {
        return switch (query.language()) {
            case JQ -> {
                readsTheDocument(query, address);
                yield new JqPath(query.text(), query.bindings());
            }
            case XPATH -> {
                readsTheDocument(query, address);
                yield new XPath(query.text(), query.bindings());
            }
            case REGEX -> regex(query, address);
            default -> {
                findings.error(LoweringCodes.UNKNOWN_LANGUAGE, address, "language", "The query language "
                        + query.language() + " is not one of " + JQ + ", " + XPATH + " and " + REGEX);
                yield new Body();
            }
        };
    }

    // a jq or XPath node reads the current document, and has no input
    private void readsTheDocument(LanguageQuery query, StepAddress address) {
        if (query.input() != null) {
            findings.error(LoweringCodes.INPUT_NOT_TAKEN, address, INPUT, "A " + query.language()
                    + " query reads the current document and takes no input");
        }
    }

    // a regular expression reads the text its input gives, and has no bindings
    private RegEx regex(LanguageQuery query, StepAddress address) {
        if (query.input() == null) {
            findings.error(LoweringCodes.INPUT_MISSING, address, INPUT,
                    "A regular expression reads the result of a query before it, and has none");
        }
        if (!query.bindings().isEmpty()) {
            findings.error(LoweringCodes.BINDINGS_NOT_TAKEN, address, "bindings",
                    "A regular expression takes no bindings");
        }
        return new RegEx(query.input() == null ? null : query(query.input(), address.part(INPUT)), query.text());
    }
}
