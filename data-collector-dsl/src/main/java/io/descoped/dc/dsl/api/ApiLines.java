package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Line;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SettingValue;

import java.util.List;

import static io.descoped.dc.dsl.syntax.Line.COMMA;
import static io.descoped.dc.dsl.syntax.Line.EQUALS;
import static io.descoped.dc.dsl.syntax.Line.OPEN;

/**
 * What the features that build on {@code api} write of its words: a {@code next} line, a query, a signer and a
 * fetcher, as {@link Line}s that the printing of each feature puts in its statements.
 */
public final class ApiLines {

    private ApiLines() {
    }

    /**
     * A {@code next} line: {@code next name = query}, and {@code + n} or {@code - n}. It is a line of a feed, and of a
     * login's request, which {@code auth} prints.
     *
     * @param next the line
     * @return the line to print
     */
    public static Line next(Next next) {
        Line line = query(new Line().word("next").name(next.name()).word(EQUALS), next.query());
        if (next.offset() != null) {
            line.word(next.offset().minus() ? "-" : "+").word(next.offset().amount().written());
        }
        return line;
    }

    /**
     * A query: its terms, separated by {@code |}.
     *
     * @param line  the line it is added to
     * @param query the query
     * @return the line
     */
    public static Line query(Line line, Query query) {
        for (int i = 0; i < query.terms().size(); i++) {
            if (i > 0) {
                line.word("|");
            }
            term(line, query.terms().get(i));
        }
        return line;
    }

    private static void term(Line line, Term term) {
        switch (term) {
            case LanguageTerm language -> {
                line.name(language.language()).word(language.text().written());
                bindings(line, language.bindings());
            }
            case BodyTerm _ -> line.word("body");
            case JsonItemsTerm _ -> line.word("json-items");
            case XmlItemsTerm _ -> line.word("xml-items");
            case NameTerm name -> line.name(name.name());
            case LiteralTerm literal -> line.value(literal.value());
        }
    }

    private static void bindings(Line line, List<Binding> bindings) {
        if (bindings.isEmpty()) {
            return;
        }
        line.word("with").word(OPEN);
        for (int i = 0; i < bindings.size(); i++) {
            if (i > 0) {
                line.tight(COMMA);
            }
            Binding binding = bindings.get(i);
            line.name(binding.name());
            if (binding.variable() != null) {
                line.word(EQUALS).name(binding.variable());
            }
        }
        line.word("}");
    }

    /**
     * A signer, <code>signed by provider.signer(a = 'x', b)</code>: no space around the dot and in the parentheses,
     * one around each <code>=</code>.
     *
     * @param line   the line it is added to
     * @param signed the signer
     * @return the line
     */
    public static Line signer(Line line, SignedBy signed) {
        line.word("signed").word("by").name(signed.provider()).tight(".").tight(signed.signer().written()).tight("(");
        List<SignerArgument> arguments = signed.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            named(line, i, arguments.get(i).name(), arguments.get(i).value());
        }
        return line.tight(")");
    }

    /**
     * A fetcher, <code>fetch with files(root = 'site')</code>: no space before and in the parentheses, one around
     * each <code>=</code>.
     *
     * @param line  the line it is added to
     * @param fetch the fetcher
     * @return the line
     */
    public static Line fetcher(Line line, FetchWith fetch) {
        line.word("fetch").word("with").name(fetch.fetcher()).tight("(");
        List<FetchOption> options = fetch.options();
        for (int i = 0; i < options.size(); i++) {
            named(line, i, options.get(i).name(), options.get(i).value());
        }
        return line.tight(")");
    }

    // the i-th of a signer's arguments or a fetcher's options: its name, and = its value when it has one
    private static void named(Line line, int i, Name name, CallArgument value) {
        if (i > 0) {
            line.tight(COMMA).name(name);
        } else {
            line.tight(name.written());
        }
        if (value != null) {
            line.word(EQUALS);
            switch (value) {
                case Name written -> line.name(written);
                case RawLiteral raw -> line.word(raw.written());
                case IntegerLiteral number -> line.word(number.written());
                case BooleanLiteral bool -> line.word(bool.written());
                case SettingValue setting -> line.word("setting").word(setting.name().written());
            }
        }
    }
}
