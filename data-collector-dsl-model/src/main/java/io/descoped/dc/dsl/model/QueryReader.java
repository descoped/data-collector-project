package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Binding;
import io.descoped.dc.dsl.syntax.BodyTerm;
import io.descoped.dc.dsl.syntax.ExpressionTerm;
import io.descoped.dc.dsl.syntax.JsonItemsTerm;
import io.descoped.dc.dsl.syntax.LanguageTerm;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.NameTerm;
import io.descoped.dc.dsl.syntax.Query;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Term;
import io.descoped.dc.dsl.syntax.XmlItemsTerm;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Queries: a pipeline <code>a | b | c</code> nests, each later term taking the one before as its input, so the model
 * holds {@code c} with the input {@code b}, whose input is {@code a}. <code>t as n | ${e}</code> is
 * {@code Eval(t, n, e)}; a lone <code>${e}</code> is {@code Eval(null, null, e)}. An expression after <code>|</code>
 * reads its input by the name after <code>as</code>, so the term before it has one. A binding <code>with { a }</code>
 * binds the variable of the same name. A name alone is a {@link Reference}, the value of that name.
 */
final class QueryReader {

    private static final String INPUT = "input";

    private QueryReader() {
    }

    /**
     * The query, and the places of it and of its parts under its address.
     *
     * @param at the address of the field that holds the query
     */
    static io.descoped.dc.api.model.Query query(Reading reading, Query query, StepAddress at) {
        List<Term> terms = query.terms();
        check(reading, terms);
        io.descoped.dc.api.model.Query result = null;
        Name bind = null;
        for (Term term : terms) {
            result = term(reading, term, result, bind);
            bind = term.as();
        }
        places(reading, terms, at);
        return result;
    }

    private static io.descoped.dc.api.model.Query term(Reading reading, Term term,
                                                        io.descoped.dc.api.model.Query input, Name bind) {
        return switch (term) {
            case LanguageTerm language -> new LanguageQuery(language.language().text(), language.text().text(),
                    input, bindings(reading, language.bindings()));
            case BodyTerm _ -> new ResponseBody();
            case JsonItemsTerm _ -> new StreamItems(StreamFormat.JSON);
            case XmlItemsTerm _ -> new StreamItems(StreamFormat.XML);
            // an input without a name is reported: the expression stands alone
            case ExpressionTerm expression -> new Eval(bind == null ? null : input, bind == null ? null : bind.text(),
                    new io.descoped.dc.api.model.Expression(expression.expression().source()));
            case NameTerm name -> new Reference(name.name().text());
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

    // what the model has no place for: a term without input after '|', an expression after '|' that reads its
    // input by no name, a name that no expression reads
    private static void check(Reading reading, List<Term> terms) {
        for (int i = 0; i < terms.size(); i++) {
            Term term = terms.get(i);
            if (i > 0) {
                afterPipe(reading, terms.get(i - 1), term);
            }
            boolean expressionNext = i + 1 < terms.size() && terms.get(i + 1) instanceof ExpressionTerm;
            if (term.as() != null && !expressionNext) {
                reading.report(ModelCodes.AS_WITHOUT_EXPRESSION, term.as().span(), "'as "
                        + Reading.shown(term.as().text()) + "' names a result that only an expression after '|'"
                        + " reads, and no expression follows");
            }
        }
    }

    private static void afterPipe(Reading reading, Term before, Term term) {
        String word = withoutInput(term);
        if (term instanceof NameTerm name) {
            reading.report(ModelCodes.MISPLACED_TERM, term.span(), "'" + Reading.shown(name.name().text())
                    + "' gives the value of that name and takes no input, so it cannot stand after '|'");
        } else if (word != null) {
            reading.report(ModelCodes.MISPLACED_TERM, term.span(), "'" + word + "' reads the response and takes no"
                    + " input, so it cannot stand after '|'");
        }
        if (term instanceof ExpressionTerm && before.as() == null) {
            reading.report(ModelCodes.EXPRESSION_WITHOUT_AS, term.span(), "an expression after '|' reads the result"
                    + " before it by a name, and the term before it has no 'as'");
        }
    }

    private static String withoutInput(Term term) {
        return switch (term) {
            case BodyTerm _ -> "body";
            case JsonItemsTerm _ -> "json-items";
            case XmlItemsTerm _ -> "xml-items";
            case LanguageTerm _, ExpressionTerm _, NameTerm _ -> null;
        };
    }

    // the query at its address, its input under 'input', and the text, bindings, expression and bind of each
    private static void places(Reading reading, List<Term> terms, StepAddress at) {
        Span first = terms.getFirst().span();
        StepAddress level = at;
        for (int i = terms.size() - 1; i >= 0; i--) {
            Term term = terms.get(i);
            reading.put(level, first, term.span());
            switch (term) {
                case LanguageTerm language -> {
                    reading.put(level.part("text"), language.text().span());
                    for (Binding binding : language.bindings()) {
                        reading.put(level.part("bindings").key(binding.name().text()), binding.span());
                    }
                }
                case ExpressionTerm expression -> {
                    reading.put(level.part("expression"), expression.expression().span());
                    Name bind = i > 0 ? terms.get(i - 1).as() : null;
                    if (bind != null) {
                        reading.put(level.part("bind"), bind.span());
                    }
                }
                case BodyTerm _, JsonItemsTerm _, XmlItemsTerm _, NameTerm _ -> {
                    // no part of its own
                }
            }
            level = level.part(INPUT);
        }
    }
}
