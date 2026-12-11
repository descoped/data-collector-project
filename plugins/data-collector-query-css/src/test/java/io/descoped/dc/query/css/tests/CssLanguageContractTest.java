package io.descoped.dc.query.css.tests;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.testkit.contract.QueryLanguageContract;

import java.util.Optional;

/*
 * The query language css holds to the contract of a query language: jsoup reads every sequence of bytes as HTML, a
 * selector never fails on a page, and a query that gives an attribute splits nothing.
 */
class CssLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return Css.language();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("<html><body><a class=\"token\" href=\"" + secret + "\">token</a>"
                + "<ul><li>1</li><li>2</li><li>3</li></ul></body></html>");
    }

    @Override
    protected Sample value() {
        return new Sample("a.token::attr(href)", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample("li", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        // ::attr( ) names no attribute: the place of the blank
        return new SyntaxError("a::attr( )", new QuerySyntaxException.Range(8, 9));
    }
}
