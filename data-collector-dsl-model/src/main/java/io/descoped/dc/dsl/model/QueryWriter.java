package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.Tokens;
import io.descoped.dc.dsl.syntax.Binding;
import io.descoped.dc.dsl.syntax.BodyTerm;
import io.descoped.dc.dsl.syntax.ExpressionTerm;
import io.descoped.dc.dsl.syntax.JsonItemsTerm;
import io.descoped.dc.dsl.syntax.LanguageTerm;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.NameTerm;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Term;
import io.descoped.dc.dsl.syntax.XmlItemsTerm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Queries, the mirror of {@link QueryReader}: a query and its inputs are a pipeline, the innermost input first, so
 * {@code c} with the input {@code b}, whose input is {@code a}, is <code>a | b | c</code>. {@code Eval(t, n, e)} is
 * <code>t as n | ${e}</code>, and {@code Eval(null, null, e)} a lone <code>${e}</code>. A binding of a variable to its
 * own name is <code>with { a }</code>, and a {@link Reference} is its name. The inputs are walked in a loop, however
 * many there are.
 */
final class QueryWriter {

    private static final String INPUT = "input";
    private static final String LANGUAGE = "language";
    private static final String BINDINGS = "bindings";
    private static final String TEXT = "text";
    private static final String TEXT_OF_QUERY = "the text of the query";
    // the words that are terms of a query, never the name of a language
    private static final Set<String> TERMS = Set.of("body", "json-items", "xml-items");

    private QueryWriter() {
    }

    /**
     * The query as a pipeline.
     *
     * @param at the address of the query, the field that holds it
     */
    static io.descoped.dc.dsl.syntax.Query query(Printing printing, Query query, StepAddress at) {
        List<Query> chain = new ArrayList<>();
        for (Query level = query; level != null; level = input(level)) {
            chain.add(level);
        }
        List<Term> terms = new ArrayList<>(chain.size());
        for (int depth = chain.size() - 1; depth >= 0; depth--) {
            Query next = depth > 0 ? chain.get(depth - 1) : null;
            Name as = next instanceof Eval eval && eval.input() != null
                    ? name(printing, eval.bind(), new Place(at, depth - 1), "bind", "the name after 'as'") : null;
            terms.add(term(printing, chain.get(depth), as, new Place(at, depth)));
        }
        return new io.descoped.dc.dsl.syntax.Query(Printing.NO_SPAN, terms);
    }

    private static Query input(Query query) {
        return switch (query) {
            case LanguageQuery language -> language.input();
            case Eval eval -> eval.input();
            case ResponseBody _, StreamItems _, Reference _ -> null;
        };
    }

    private static Term term(Printing printing, Query query, Name as, Place place) {
        return switch (query) {
            case LanguageQuery language -> language(printing, language, as, place);
            case Eval eval -> new ExpressionTerm(Printing.NO_SPAN, expression(printing, eval, place), as);
            case ResponseBody _ -> new BodyTerm(Printing.NO_SPAN, as);
            case StreamItems items -> items.format() == StreamFormat.JSON ? new JsonItemsTerm(Printing.NO_SPAN, as)
                    : new XmlItemsTerm(Printing.NO_SPAN, as);
            case Reference reference -> new NameTerm(Printing.NO_SPAN, reference(printing, reference, place), as);
        };
    }

    // a name the text reads alone as a name: not body, json-items or xml-items, and not a word that starts a statement
    private static Name reference(Printing printing, Reference reference, Place place) {
        if (Tokens.isName(reference.name()) && !Tokens.isNameTerm(reference.name())) {
            printing.report(PrintCodes.NOT_A_NAME, place.address(), "name", "the name '" + reference.name()
                    + "' is a term of a query or a word that starts a statement in the text, never a name a query"
                    + " reads alone: write ${" + reference.name() + "}");
            return Printing.STAND_IN_NAME;
        }
        return name(printing, reference.name(), place, "name", "the name of the value");
    }

    private static LanguageTerm language(Printing printing, LanguageQuery query, Name as, Place place) {
        Name language;
        if (TERMS.contains(query.language())) {
            printing.report(PrintCodes.NOT_A_NAME, place.address(), LANGUAGE, "the query language '"
                    + query.language() + "' is a term of a query in the text, never the name of a language");
            language = Printing.STAND_IN_NAME;
        } else {
            language = name(printing, query.language(), place, LANGUAGE, "the query language");
        }
        Optional<RawLiteral> written = Tokens.raw(query.text());
        RawLiteral text = written.isPresent() ? written.get()
                : raw(printing, written, query.text(), place.address());
        return new LanguageTerm(Printing.NO_SPAN, language, text, bindings(printing, query.bindings(), place), as);
    }

    /**
     * The raw literal {@link Tokens#raw(String)} gave for the text of a query, or, when it gave none, a stand-in and a
     * diagnostic: a line break, or that the text cannot be written as a raw literal for another reason.
     *
     * @param at the address of the query
     */
    static RawLiteral raw(Printing printing, Optional<RawLiteral> raw, String text, StepAddress at) {
        if (raw.isPresent()) {
            return raw.get();
        }
        if (!ValueWriter.lineBreak(printing, text, at, TEXT, TEXT_OF_QUERY)) {
            printing.report(PrintCodes.NOT_WRITABLE, at, TEXT, TEXT_OF_QUERY + " cannot be written as a raw literal");
        }
        return Printing.STAND_IN_RAW;
    }

    private static List<Binding> bindings(Printing printing, Map<String, String> bindings, Place place) {
        List<Binding> written = new ArrayList<>(bindings.size());
        bindings.forEach((name, variable) -> {
            Name bound = name(printing, name, place, BINDINGS, "the binding");
            Name of = name.equals(variable) ? null
                    : name(printing, variable, place, BINDINGS, Printing.named("variable of the binding", name));
            written.add(new Binding(Printing.NO_SPAN, bound, of));
        });
        return written;
    }

    // the address of a query is built only for a diagnostic: it is as long as the query is deep in the pipeline
    private static Name name(Printing printing, String text, Place place, String field, String what) {
        return Tokens.isName(text) ? new Name(Printing.NO_SPAN, text)
                : printing.name(text, place.address(), field, what);
    }

    private static io.descoped.dc.dsl.syntax.Expression expression(Printing printing, Eval eval, Place place) {
        Optional<io.descoped.dc.dsl.syntax.Expression> written = Tokens.expression(eval.expression().text());
        return written.isPresent() ? written.get() : ValueWriter.expression(printing, eval.expression(),
                place.address(), "expression", "the expression of the query");
    }

    /**
     * A query in a pipeline: the address of the outermost query, and how many inputs deep the query is in it.
     */
    private record Place(StepAddress at, int depth) {

        StepAddress address() {
            StepAddress address = at;
            for (int i = 0; i < depth; i++) {
                address = address.part(INPUT);
            }
            return address;
        }
    }
}
