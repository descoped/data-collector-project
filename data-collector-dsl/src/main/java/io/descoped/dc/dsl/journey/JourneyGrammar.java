package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.api.Comparison;
import io.descoped.dc.dsl.api.Method;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Parser.Failure;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.JourneyStep;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The grammar of the feature {@code journey}: the parser of the core gives it each line whose word {@code journey}
 * owns ({@link JourneyFeature}): a journey, the steps of its block that run in the browser, and the wait of a request
 * of a journey by requests; and it reads a request of a journey, a method word of {@code api} that its block takes. The
 * {@code fetch} line, the lines of a request of a journey and the steps on the page or the answer are {@code api}'s,
 * and go to its grammar.
 */
final class JourneyGrammar implements Grammar {

    /** How a message names the block of a request of a journey. */
    static final String THE_JOURNEY_REQUEST = "the request of the journey";

    // what a value may be, after what it says it is: "the URL (a string, ...)"
    private static final String KINDS_OF_VALUE = " (" + Parser.A_VALUE.substring("a value (".length());

    private final Parser p;
    private final ApiGrammar api;
    // the blocks of journeys open around the parser: in one, a method word that a URL follows starts a request
    private int journeys;

    /**
     * The grammar of journey for a parser.
     *
     * @param parser the parser it reads through
     * @param api    the grammar of api, which reads the queries, the fetcher and the steps of a journey
     */
    JourneyGrammar(Parser parser, ApiGrammar api) {
        this.p = parser;
        this.api = api;
    }

    /** A method word of api in a journey: a request of the journey, which this grammar reads as its own. */
    @Override
    public boolean takes(Word word) {
        return JourneyFeature.JOURNEY.equals(word.in()) && ApiFeature.METHODS.contains(word.word());
    }

    /** In a journey, a method word that a value follows starts a request of the journey, and closes the one before. */
    @Override
    public boolean continues(Token token, String what) {
        if (journeys == 0 || THE_JOURNEY_REQUEST.equals(what) || !ApiFeature.METHODS.contains(token.text())) {
            return false;
        }
        Token second = p.peekSecond();
        return second.is(Kind.STRING) || second.is(Kind.NUMBER) || second.isWord(Parser.TRUE)
                || second.isWord(Parser.FALSE) || second.isWord(Parser.SETTING) || second.isWord(Parser.SECRET);
    }

    /** The statement a word of journey starts, where it stands, or a request of a journey. */
    @Override
    public Statement statement(Word word) {
        if (word.in().equals(CoreFeature.SPECIFICATION)) {
            return journey();
        }
        if (takes(word)) {
            return journeyRequest();
        }
        if (JourneyFeature.JOURNEY_REQUEST.equals(word.in())) {
            return answerWait();
        }
        return switch (word.word()) {
            case JourneyFeature.GO -> goTo();
            case JourneyFeature.TYPE -> type();
            case JourneyFeature.CLICK -> click();
            case JourneyFeature.SELECT -> select();
            default -> waitFor();
        };
    }

    // a journey: its name, its URL when it has one, and its block
    private Journey journey() {
        return p.statement((sink, first) -> {
            Name name = null;
            Value url = null;
            Token open;
            try {
                name = p.name("the name of the function after 'journey'");
                // a journey a login of the authorization code grant goes through has no URL
                if (!p.is(Kind.OPEN_BRACE)) {
                    url = p.value("the URL" + KINDS_OF_VALUE + ", or '{', after the name of the function");
                }
                open = p.openBlock(Parser.TO_OPEN + JourneyFeature.JOURNEY);
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<JourneyLine> lines = new ArrayList<>();
            List<Step> steps = new ArrayList<>();
            journeys++;
            try {
                p.wordLines(open, first, JourneyFeature.JOURNEY, Parser.named(JourneyFeature.JOURNEY, name),
                        line -> {
                            switch (line) {
                                case JourneyLine journeyLine -> lines.add(journeyLine);
                                case Step step -> steps.add(step);
                                default -> throw new IllegalStateException("not a line of a journey: " + line);
                            }
                        });
            } finally {
                journeys--;
            }
            Leading close = p.closeBlock(sink);
            return new Journey(p.span(first), sink.trivia(), name, url, lines, steps, close);
        });
    }

    // a request of a journey by requests: a method word that a URL follows, and the lines of a request
    private JourneyRequest journeyRequest() {
        return p.statement((sink, first) -> {
            Method method = Method.valueOf(first.text().toUpperCase(Locale.ROOT));
            Value url = null;
            Token open;
            try {
                url = p.value(ApiGrammar.A_URL + " after '" + first.text() + "'");
                open = p.openBlock(Parser.TO_OPEN + "request");
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<JourneyStep> steps = new ArrayList<>();
            p.wordLines(open, first, JourneyFeature.JOURNEY_REQUEST, THE_JOURNEY_REQUEST, line -> {
                switch (line) {
                    case RequestLine requestLine -> lines.add(requestLine);
                    case JourneyStep step -> steps.add(step);
                    default -> throw new IllegalStateException("not a line of a request of a journey: " + line);
                }
            });
            Leading close = p.closeBlock(sink);
            return new JourneyRequest(p.span(first), sink.trivia(), method, url, lines, steps, close);
        });
    }

    // wait for query comparison query every duration up to duration: what the answer of a request is waited for
    private AnswerWait answerWait() {
        return p.statement((sink, first) -> {
            p.expectWord("for", "after 'wait'");
            Query left = api.query("'for'");
            Comparison comparison = (p.is(Kind.EQUALS) || p.is(Kind.COMPARISON)) ? Comparison.of(p.peek().text())
                    : null;
            if (comparison == null) {
                throw p.fail("a comparison (=, !=, <, <=, >, >=) after the query");
            }
            p.advance();
            Query right = api.query("'" + comparison.sign() + "'");
            p.expectWord(JourneyFeature.EVERY, "after the comparison of 'wait for'");
            Token every = p.expect(Kind.DURATION, "the wait between two sendings, a duration such as 5s, after"
                    + " 'every'");
            p.expectWord("up", "after the wait of 'every'");
            p.expectWord("to", "after 'up'");
            Token upTo = p.expect(Kind.DURATION, "the longest wait, a duration such as 30m, after 'to'");
            return new AnswerWait(p.span(first), sink.trivia(), left, comparison, right,
                    (DurationLiteral) every.value(), (DurationLiteral) upTo.value());
        });
    }

    // go to url
    private GoTo goTo() {
        return p.statement((sink, first) -> {
            p.expectWord("to", "after 'go'");
            Value url = p.value("the URL" + KINDS_OF_VALUE + " after 'to'");
            return new GoTo(p.span(first), sink.trivia(), url);
        });
    }

    // type query from secret 'name': only a secret is typed
    private TypeSecret type() {
        return p.statement((sink, first) -> {
            Query target = api.query("'type'");
            p.expectWord("from", "after the query of 'type'");
            if (!p.isWord(Parser.SECRET) || !p.peekSecond().is(Kind.RAW)) {
                throw p.fail("secret '...' after 'from': a journey types a secret only, never a literal, a"
                        + " parameter, a setting or a call");
            }
            Token word = p.advance();
            RawLiteral name = (RawLiteral) p.advance().value();
            SecretValue secret = new SecretValue(p.span(word), name);
            return new TypeSecret(p.span(first), sink.trivia(), target, secret);
        });
    }

    // click query
    private Click click() {
        return p.statement((sink, first) -> {
            Query target = api.query("'click'");
            return new Click(p.span(first), sink.trivia(), target);
        });
    }

    // select query option value
    private SelectOption select() {
        return p.statement((sink, first) -> {
            Query target = api.query("'select'");
            p.expectWord("option", "after the query of 'select'");
            Value option = p.value("the value of the option" + KINDS_OF_VALUE + " after 'option'");
            return new SelectOption(p.span(first), sink.trivia(), target, option);
        });
    }

    // wait for url value up to duration, wait for text value up to duration, wait for redirect up to duration, or wait
    // for query up to duration
    private WaitFor waitFor() {
        return p.statement((sink, first) -> {
            p.expectWord("for", "after 'wait'");
            WaitKind kind = WaitKind.ELEMENT;
            Query element = null;
            Value value = null;
            if (p.isWord(JourneyFeature.URL)) {
                p.advance();
                kind = WaitKind.URL;
                value = p.value("the URL" + KINDS_OF_VALUE + " after 'url'");
            } else if (p.isWord(JourneyFeature.TEXT)) {
                p.advance();
                kind = WaitKind.TEXT;
                value = p.value("the text" + KINDS_OF_VALUE + " after 'text'");
            } else if (p.isWord(JourneyFeature.REDIRECT)) {
                p.advance();
                kind = WaitKind.REDIRECT;
            } else {
                element = api.query("'for'");
            }
            p.expectWord("up", kind == WaitKind.ELEMENT ? "after the query of 'wait for'" : "after the "
                    + kind.word() + " of 'wait for'");
            p.expectWord("to", "after 'up'");
            Token upTo = p.expect(Kind.DURATION, "the longest wait, a duration such as 2m, after 'to'");
            return new WaitFor(p.span(first), sink.trivia(), kind, element, value, (DurationLiteral) upTo.value());
        });
    }
}
