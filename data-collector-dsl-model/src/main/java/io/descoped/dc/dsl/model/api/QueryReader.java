package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.Binding;
import io.descoped.dc.dsl.api.BodyTerm;
import io.descoped.dc.dsl.api.JsonItemsTerm;
import io.descoped.dc.dsl.api.LanguageTerm;
import io.descoped.dc.dsl.api.LiteralTerm;
import io.descoped.dc.dsl.api.NameTerm;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.api.Term;
import io.descoped.dc.dsl.api.XmlItemsTerm;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Queries: a pipeline <code>a | b | c</code> nests, each later term taking the one before as its input, so the model
 * holds {@code c} with the input {@code b}, whose input is {@code a}. A binding <code>with { a }</code> binds the
 * variable of the same name. A name alone is a {@link Reference}, the value of that name, and a whole number,
 * <code>true</code> or <code>false</code> alone a {@link Literal}, which gives itself.
 */
public final class QueryReader {

    private static final String INPUT = "input";

    private QueryReader() {
    }

    /**
     * The query, and the places of it and of its parts under its address.
     *
     * @param at the address of the field that holds the query, or {@code null} for a query outside a function (a cost
     *           line of the limits), whose place is not kept
     */
    public static io.descoped.dc.api.model.Query query(Reading reading, Query query, StepAddress at) {
        List<Term> terms = query.terms();
        for (int i = 1; i < terms.size(); i++) {
            afterPipe(reading, terms.get(i));
        }
        io.descoped.dc.api.model.Query result = null;
        for (Term term : terms) {
            result = term(reading, term, result);
        }
        if (at != null) {
            places(reading, terms, at);
        }
        return result;
    }

    private static io.descoped.dc.api.model.Query term(Reading reading, Term term,
                                                        io.descoped.dc.api.model.Query input) {
        return switch (term) {
            case LanguageTerm language -> new LanguageQuery(language.language().text(), language.text().text(),
                    input, bindings(reading, language.bindings()));
            case BodyTerm _ -> new ResponseBody();
            case JsonItemsTerm _ -> new StreamItems(StreamFormat.JSON);
            case XmlItemsTerm _ -> new StreamItems(StreamFormat.XML);
            case NameTerm name -> new Reference(name.name().text());
            case LiteralTerm literal -> switch (literal.value()) {
                case IntegerLiteral number -> new Literal(number.value());
                case BooleanLiteral bool -> new Literal(bool.value());
                // the parser gives a literal term a number or a boolean only
                default -> new Literal(Boolean.FALSE);
            };
        };
    }

    private static Map<String, String> bindings(Reading reading, List<Binding> bindings) {
        Map<String, String> variables = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (Binding binding : bindings) {
            if (reading.unique(seen, binding.name(), ModelCodes.DUPLICATE_BINDING, "the binding")) {
                Name variable = binding.variable() == null ? binding.name() : binding.variable();
                variables.put(binding.name().text(), variable.text());
            }
        }
        return variables;
    }

    // what the model has no place for: a term that takes no input after '|'
    private static void afterPipe(Reading reading, Term term) {
        String what = switch (term) {
            case BodyTerm _ -> "'body' reads the response";
            case JsonItemsTerm _ -> "'json-items' reads the response";
            case XmlItemsTerm _ -> "'xml-items' reads the response";
            case NameTerm name -> "'" + Reading.shown(name.name().text()) + "' returns the value of that name";
            case LiteralTerm _ -> "a whole number or a boolean returns itself";
            case LanguageTerm _ -> null;
        };
        if (what != null) {
            reading.report(ModelCodes.MISPLACED_TERM, term.span(), what + " and takes no input, so it cannot appear"
                    + " after '|'");
        }
    }

    // the query at its address, its input under 'input', and the text and bindings of each
    private static void places(Reading reading, List<Term> terms, StepAddress at) {
        Span first = terms.getFirst().span();
        StepAddress level = at;
        for (int i = terms.size() - 1; i >= 0; i--) {
            Term term = terms.get(i);
            reading.put(level, first, term.span());
            if (term instanceof LanguageTerm language) {
                reading.put(level.part("text"), language.text().span());
                for (Binding binding : language.bindings()) {
                    reading.put(level.part("bindings").key(binding.name().text()), binding.span());
                }
            }
            level = level.part(INPUT);
        }
    }
}
