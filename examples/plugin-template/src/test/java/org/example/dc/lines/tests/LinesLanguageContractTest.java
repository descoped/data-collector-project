package org.example.dc.lines.tests;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.testkit.contract.QueryLanguageContract;

import java.util.Optional;

/*
 * lines holds to the contract of a query language, as every query language of dc does: its hooks give a document
 * that holds a secret, a query of a value and one of a split, and a text that is not a query.
 */
class LinesLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return Lines.language();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("token=" + secret + "\nbook 1 Dune\nbook 2 Emma\nbook 3 Ulysses\n");
    }

    @Override
    protected Sample value() {
        return new Sample("token=", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample("book ", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        // a line break in the start of a line: the place of the break
        return new SyntaxError("book\n", new QuerySyntaxException.Range(4, 5));
    }
}
