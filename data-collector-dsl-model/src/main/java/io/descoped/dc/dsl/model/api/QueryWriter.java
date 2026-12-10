package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.api.Binding;
import io.descoped.dc.dsl.api.BodyTerm;
import io.descoped.dc.dsl.api.JsonItemsTerm;
import io.descoped.dc.dsl.api.LanguageTerm;
import io.descoped.dc.dsl.api.LiteralTerm;
import io.descoped.dc.dsl.api.NameTerm;
import io.descoped.dc.dsl.api.Term;
import io.descoped.dc.dsl.api.XmlItemsTerm;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Tokens;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Queries, the mirror of {@link QueryReader}: a query and its inputs are a pipeline, the innermost input first, so
 * {@code c} with the input {@code b}, whose input is {@code a}, is <code>a | b | c</code>. A binding of a variable to
 * its own name is <code>with { a }</code>, a {@link Reference} is its name and a {@link Literal} its whole number, or
 * <code>true</code> or <code>false</code>. The inputs are walked in a loop, however many there are.
 */
public final class QueryWriter {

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
     * @param at the address of the query, the field that holds it, or {@code null} for a query outside a function
     */
    public static io.descoped.dc.dsl.api.Query query(Printing printing, Query query, StepAddress at) {
        List<Query> chain = new ArrayList<>();
        for (Query level = query; level != null; level = input(level)) {
            chain.add(level);
        }
        List<Term> terms = new ArrayList<>(chain.size());
        for (int depth = chain.size() - 1; depth >= 0; depth--) {
            terms.add(term(printing, chain.get(depth), new Place(at, depth)));
        }
        return new io.descoped.dc.dsl.api.Query(Printing.NO_SPAN, terms);
    }

    private static Query input(Query query) {
        return switch (query) {
            case LanguageQuery language -> language.input();
            case ResponseBody _, StreamItems _, Reference _, Literal _ -> null;
        };
    }

    private static Term term(Printing printing, Query query, Place place) {
        return switch (query) {
            case LanguageQuery language -> language(printing, language, place);
            case ResponseBody _ -> new BodyTerm(Printing.NO_SPAN);
            case StreamItems items -> items.format() == StreamFormat.JSON ? new JsonItemsTerm(Printing.NO_SPAN)
                    : new XmlItemsTerm(Printing.NO_SPAN);
            case Reference reference -> new NameTerm(Printing.NO_SPAN, reference(printing, reference, place));
            case Literal literal -> new LiteralTerm(Printing.NO_SPAN, ValueWriter.literal(literal));
        };
    }

    // a name the text reads alone as a name: not body, json-items or xml-items, and not a word that starts a statement
    private static Name reference(Printing printing, Reference reference, Place place) {
        if (Tokens.isName(reference.name()) && !BuiltIn.isNameTerm(reference.name())) {
            printing.report(PrintCodes.NOT_A_NAME, place.address(), "name", "the name '" + reference.name()
                    + "' is a term of a query, a boolean or a word that starts a statement in the text, never a name a"
                    + " query reads alone");
            return Printing.STAND_IN_NAME;
        }
        return name(printing, reference.name(), place, "name", "the name of the value");
    }

    private static LanguageTerm language(Printing printing, LanguageQuery query, Place place) {
        Name language;
        if (TERMS.contains(query.language())) {
            printing.report(PrintCodes.NOT_A_NAME, place.address(), LANGUAGE, "the query language '"
                    + query.language() + "' is a term of a query in the text, never the name of a language");
            language = Printing.STAND_IN_NAME;
        } else {
            language = name(printing, query.language(), place, LANGUAGE, "the query language");
            printing.uses(query.language(), place::address, LANGUAGE);
        }
        Optional<RawLiteral> written = Tokens.raw(query.text());
        RawLiteral text = written.isPresent() ? written.get()
                : raw(printing, written, query.text(), place.address());
        return new LanguageTerm(Printing.NO_SPAN, language, text, bindings(printing, query.bindings(), place));
    }

    /**
     * The raw literal {@link Tokens#raw(String)} gave for the text of a query, or, when it gave none, a stand-in and a
     * diagnostic: a line break, or that the text cannot be written as a raw literal for another reason.
     *
     * @param at the address of the query
     */
    public static RawLiteral raw(Printing printing, Optional<RawLiteral> raw, String text, StepAddress at) {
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

    /**
     * A query in a pipeline: the address of the outermost query, and how many inputs deep the query is in it.
     */
    private record Place(StepAddress at, int depth) {

        StepAddress address() {
            if (at == null) {
                return null;
            }
            StepAddress address = at;
            for (int i = 0; i < depth; i++) {
                address = address.part(INPUT);
            }
            return address;
        }
    }
}
