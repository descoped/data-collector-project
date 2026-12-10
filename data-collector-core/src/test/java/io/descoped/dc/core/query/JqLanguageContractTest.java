package io.descoped.dc.core.query;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.testkit.contract.QueryLanguageContract;

import java.util.List;
import java.util.Optional;

/*
 * The query language jq holds to the contract of a query language.
 */
class JqLanguageContractTest extends QueryLanguageContract {

    @Override
    protected QueryLanguage language() {
        return new JqLanguage();
    }

    @Override
    protected byte[] document(String secret) {
        return utf8("{\"token\": \"" + secret + "\", \"n\": 5, \"items\": [{\"id\": 1}, {\"id\": 2}, {\"id\": 3}]}");
    }

    @Override
    protected Sample value() {
        return new Sample(".token", secret -> secret);
    }

    @Override
    protected Optional<Sample> split() {
        return Optional.of(new Sample(".items[]", _ -> 3));
    }

    @Override
    protected SyntaxError syntaxError() {
        // jq's parser says where it found the end of the text
        return new SyntaxError(".items[", new QuerySyntaxException.Range(7, 7));
    }

    @Override
    protected Optional<Failing> failing(String secret) {
        // jq's own message shows the value it cannot read as a number
        return Optional.of(new Failing(".token | tonumber", document(secret)));
    }

    @Override
    protected Optional<byte[]> notADocument(String secret) {
        // cut inside the string that holds the secret
        return Optional.of(utf8("{\"token\": \"" + secret));
    }

    @Override
    protected List<String> loggers() {
        // the language, and the parser of its documents
        return List.of("io.descoped.dc.core.query", "io.descoped.dc.core.document");
    }

    @Override
    protected Optional<Bound> bound() {
        return Optional.of(new Bound("$add + .n", "add", 1L, 6L, 10L, 15L));
    }
}
