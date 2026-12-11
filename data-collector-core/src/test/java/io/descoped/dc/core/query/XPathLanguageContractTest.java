package io.descoped.dc.core.query;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.testkit.contract.QueryLanguageContract;

import java.util.List;
import java.util.Optional;

/*
 * The query language xpath holds to the contract of a query language. The JDK's XPath says what is wrong with an
 * expression, but not where.
 */
class XPathLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return new XPathLanguage();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("<doc><token>" + secret + "</token><n>5</n><item>1</item><item>2</item><item>3</item></doc>");
    }

    @Override
    protected Sample value() {
        return new Sample("/doc/token", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample("/doc/item", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        return new SyntaxError("/doc/[", null);
    }

    @Override
    protected Optional<Failing> failing(String secret) {
        // a path that finds nothing fails
        return Optional.of(new Failing("/doc/nothing", document(secret)));
    }

    @Override
    protected Optional<byte[]> notADocument(String secret) {
        // cut inside the text that holds the secret
        return Optional.of(utf8("<doc><token>" + secret));
    }

    @Override
    protected List<String> loggers() {
        // the language, and the parser of its documents
        return List.of("io.descoped.dc.core.query", "io.descoped.dc.core.document");
    }

    @Override
    protected Optional<Bound> bound() {
        return Optional.of(new Bound("/doc/item[. = $i]", "i", 2L, "2", 3L, "3"));
    }
}
