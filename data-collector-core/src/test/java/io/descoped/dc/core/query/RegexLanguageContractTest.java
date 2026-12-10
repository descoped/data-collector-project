package io.descoped.dc.core.query;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.testkit.contract.QueryLanguageContract;

import java.util.Optional;

/*
 * The query language regex holds to the contract of a query language: it reads the text of its input, splits nothing,
 * takes no binding, and a regular expression never fails on a text.
 */
class RegexLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return new RegexLanguage();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("token=" + secret + "; n=5");
    }

    @Override
    protected Sample value() {
        return new Sample("contract-secret-[0-9a-f-]+", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.empty();
    }

    @Override
    protected SyntaxError syntaxError() {
        // the JDK says where: the end of the text, for a group that is not closed
        return new SyntaxError("a(b", new QuerySyntaxException.Range(3, 3));
    }
}
