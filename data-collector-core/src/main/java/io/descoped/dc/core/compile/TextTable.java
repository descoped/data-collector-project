package io.descoped.dc.core.compile;

import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.core.fetch.FetchCodes;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.journey.JourneyCodes;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryCodes;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.signing.SignerCodes;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.value.FunctionCodes;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.SpecCodes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The queries of a model as they are compiled, the calls of functions its values make, and the diagnostics of those
 * that do not compile or name a function no provider gives. A query is kept once for its language. A query that does
 * not compile is an error at its place, {@link QueryCodes#SYNTAX} with the problem the query's language gives and its
 * range the offsets in the text; a call of a function no provider gives is an error {@link FunctionCodes#UNKNOWN} at
 * the value's place, a signer no provider gives, or one given other arguments than it takes, an error of
 * {@link SignerCodes} at the place of its {@code signed by}, and a fetcher dc does not have, its options wrong, or a
 * request through it with credentials, an error of {@link FetchCodes} at the place of its {@code fetch with}. The
 * same problem at the same place is reported once.
 */
public final class TextTable {

    private static final String BINDINGS = "bindings";
    private static final String SPLIT = "split";
    // the field of a language query that holds its text
    private static final String QUERY_TEXT = "text";
    // the field of a request that holds its fetch with
    private static final String FETCH = "fetch";

    private final QueryLanguages languages;
    private final FunctionProviders functions;
    private final SignerProviders signers;
    private final FetcherProviders fetchers;
    private final Set<String> uses;
    private final LanguageFeatures features;
    private final Map<String, Map<String, CompiledQuery>> queries = new LinkedHashMap<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final Set<Place> reported = new HashSet<>();

    /**
     * An empty table, for the queries of the given languages and the calls of the given functions.
     *
     * @param languages the languages
     * @param functions the functions
     * @param signers   the signers
     * @param fetchers  the fetchers
     * @param uses      the features the specification names on its uses line
     * @param features  the features dc has, which say what a name of the wrong kind is
     */
    public TextTable(QueryLanguages languages, FunctionProviders functions, SignerProviders signers,
                     FetcherProviders fetchers, Set<String> uses, LanguageFeatures features) {
        this.languages = languages;
        this.functions = functions;
        this.signers = signers;
        this.fetchers = fetchers;
        this.uses = uses;
        this.features = features;
    }

    /**
     * Checks the calls a value makes: each names a provider dc has and a function it gives. A call in a text is found
     * at its <code>${...}</code>, a call that is the whole value at its field.
     *
     * @param at    the address of what holds the value, or {@code null} for the specification
     * @param field the field, or {@code null}
     * @param value the value, or {@code null}
     */
    void value(StepAddress at, String field, Value value) {
        switch (value) {
            case FunctionCall call -> call(at, field, call, null);
            case Template template -> {
                List<Diagnostic.Range> placeholders = placeholders(template.text());
                int placeholder = 0;
                for (Template.Part part : template.parts()) {
                    switch (part) {
                        case Template.Call(var call) -> call(at, field, call, placeholders.get(placeholder++));
                        case Template.Name _ -> placeholder++;
                        case Template.Plain _ -> {
                            // plain text calls nothing
                        }
                    }
                }
            }
            case null, default -> {
                // a literal and a setting call nothing
            }
        }
    }

    private void call(StepAddress at, String field, FunctionCall call, Diagnostic.Range range) {
        // the features of the uses line are those dc has: a provider it names is one dc has
        ProvidedFunction function = functions.find(call.provider(), call.function());
        if (!uses.contains(call.provider()) || !functions.hasProvider(call.provider())) {
            report(at, field, SpecCodes.NOT_IN_USES, range, "The call " + call.provider() + "." + call.function()
                    + ": " + features.whyNot(call.provider(), Feature.Kind.FUNCTIONS));
        } else if (function == null) {
            report(at, field, FunctionCodes.UNKNOWN, range, "The call " + call.provider() + "." + call.function()
                    + " names a function the provider " + call.provider() + " does not give: "
                    + has(functions.functions(call.provider()), "no function"));
        } else if (function.arguments().size() != call.arguments().size()) {
            report(at, field, FunctionCodes.ARGUMENTS, range, "The call " + call.provider() + "." + call.function()
                    + " gives " + call.arguments().size() + " arguments; the function takes "
                    + function.arguments().size());
        }
    }

    /**
     * Checks a {@code signed by}: it names a provider of signers the uses line names, and a signer it gives, with
     * every argument the signer takes and no other.
     *
     * @param at     the address of the request, or {@code null} for the source
     * @param field  the field of the signer
     * @param signer the signer, or {@code null}
     */
    void signer(StepAddress at, String field, Signer signer) {
        if (signer == null) {
            return;
        }
        String called = signer.provider() + "." + signer.name();
        if (!uses.contains(signer.provider()) || !signers.hasProvider(signer.provider())) {
            report(at, field, SpecCodes.NOT_IN_USES, null, "The signer " + called + ": "
                    + features.whyNot(signer.provider(), Feature.Kind.SIGNERS));
            return;
        }
        ProvidedSigner provided = signers.find(signer.provider(), signer.name());
        if (provided == null) {
            report(at, field, SignerCodes.UNKNOWN, null, "The signer " + called + " names a signer the provider "
                    + signer.provider() + " does not give: " + has(List.copyOf(signers.signers(signer.provider())
                    .keySet()), "no signer"));
            return;
        }
        List<String> takes = provided.arguments().stream().map(ProvidedFunction.Argument::name).toList();
        List<String> missing = takes.stream().filter(name -> !signer.arguments().containsKey(name)).toList();
        List<String> unknown = signer.arguments().keySet().stream().filter(name -> !takes.contains(name)).toList();
        if (!missing.isEmpty() || !unknown.isEmpty()) {
            report(at, field, SignerCodes.ARGUMENTS, null, "The signer " + called + " takes the arguments " + takes
                    + (missing.isEmpty() ? "" : "; it is not given " + missing)
                    + (unknown.isEmpty() ? "" : "; it is given " + unknown + ", which it does not take"));
        }
    }

    /**
     * Checks a {@code fetch with}: it names a fetcher the uses line names and dc has, never {@code http}; it gives
     * every option the fetcher requires and no other, each of its type, and the fetcher's own check finds nothing
     * wrong with those the text writes; and the request has no login, no signer and no secret header of its own, nor
     * goes, as its text says, to a source that signs. The problems with the options are one diagnostic.
     *
     * @param at            the address of the request
     * @param fetch         the fetch, or {@code null}
     * @param credentials   whether the request names a login or a signer of its own
     * @param sourceSigns   whether the request goes to the source's origin, as its URL starts with {@code /}, and the
     *                      source has a signer
     * @param secretHeaders the names of the request's own headers that are secret, by their names or by what they hold
     */
    void fetch(StepAddress at, Fetch fetch, boolean credentials, boolean sourceSigns, List<String> secretHeaders) {
        if (fetch == null) {
            return;
        }
        String name = fetch.fetcher();
        if (FetchInfo.HTTP.equals(name)) {
            report(at, FETCH, FetchCodes.UNKNOWN, null, "The fetcher http is the fetcher of every request without a"
                    + " fetch with line, and part of api: it is never named");
            return;
        }
        if (!uses.contains(name)) {
            report(at, FETCH, SpecCodes.NOT_IN_USES, null, "The fetcher " + name + ": "
                    + features.whyNot(name, Feature.Kind.FETCHER));
            return;
        }
        if (!fetchers.hasProvider(name)) {
            report(at, FETCH, FetchCodes.UNKNOWN, null, "The fetcher " + name + ": "
                    + features.whyNot(name, Feature.Kind.FETCHER));
            return;
        }
        if (credentials || sourceSigns) {
            report(at, FETCH, FetchCodes.CREDENTIALS, null, "A request through the fetcher " + name + " "
                    + (credentials ? "names a login or a signer" : "goes to the source, whose signer would sign it")
                    + ": a fetcher may make requests of its own, which dc cannot sign; such a request fetches"
                    + " through http");
        } else if (!secretHeaders.isEmpty()) {
            report(at, FETCH, FetchCodes.CREDENTIALS, null, "A request through the fetcher " + name + " has the"
                    + " secret header " + String.join(", ", secretHeaders) + ": no secret goes to another fetcher"
                    + " than http, which may send it on to another origin; such a request fetches through http");
        }
        List<String> problems = optionProblems(name, fetch);
        if (!problems.isEmpty()) {
            report(at, FETCH, FetchCodes.OPTIONS, null, "The fetcher " + name + ": " + String.join("; ", problems));
        }
    }

    /**
     * Checks the fetcher of a journey as a fetch with is checked, and that it offers browser sessions
     * ({@link JourneyCodes#NO_SESSIONS}).
     *
     * @param at          the address of the journey
     * @param fetch       its fetch with
     * @param sourceSigns whether its URL goes to the source and the source has a signer
     */
    public void session(StepAddress at, Fetch fetch, boolean sourceSigns) {
        int before = diagnostics.size();
        fetch(at, fetch, false, sourceSigns, List.of());
        if (diagnostics.size() > before || fetch == null) {
            return;
        }
        if (fetchers.find(fetch.fetcher()).filter(FetcherProvider::sessions).isEmpty()) {
            report(at, FETCH, JourneyCodes.NO_SESSIONS, null, "The fetcher " + fetch.fetcher() + " offers no browser"
                    + " sessions, which a journey runs in");
        }
    }

    // what is wrong with the options of a fetch: required ones missing, others given, a written value of another
    // type; then what the fetcher's own check says of the options the text writes
    private List<String> optionProblems(String name, Fetch fetch) {
        List<FetcherOption> takes = fetchers.options(name);
        List<String> problems = new ArrayList<>();
        List<String> names = takes.stream().map(FetcherOption::name).toList();
        List<String> missing = takes.stream().filter(option -> option.required()
                && !fetch.options().containsKey(option.name())).map(FetcherOption::name).toList();
        List<String> unknown = fetch.options().keySet().stream().filter(option -> !names.contains(option)).toList();
        if (!missing.isEmpty()) {
            problems.add("it requires the options " + missing + ", which are not given");
        }
        if (!unknown.isEmpty()) {
            problems.add("it takes the options " + names + ", and is given " + unknown + ", which it does not take");
        }
        Map<String, Object> written = new LinkedHashMap<>();
        for (FetcherOption option : takes) {
            FunctionArgument value = fetch.options().get(option.name());
            Object text = switch (value) {
                case Template(var plain) -> plain;
                case Literal(var literal) -> literal;
                case null, default -> null;
            };
            if (text == null) {
                continue;
            }
            if (!fits(option.type(), text)) {
                problems.add("the option " + option.name() + " is " + option.type().written() + ", and is given"
                        + " another type");
            } else {
                written.put(option.name(), text);
            }
        }
        if (problems.isEmpty()) {
            problems.addAll(checked(name, written));
        }
        return problems;
    }

    // a value written in the text fits the type of an option
    private static boolean fits(ArgumentType type, Object value) {
        return switch (type) {
            case TEXT -> value instanceof String;
            case WHOLE_NUMBER -> value instanceof Long;
            case BOOLEAN -> value instanceof Boolean;
            case ANY -> true;
            // a key is a signer's argument, never a fetcher's option: no written value fits it
            case KEY -> false;
        };
    }

    // the fetcher's own check of the written options; a check that fails is a problem, by the class of what it threw
    private List<String> checked(String name, Map<String, Object> written) {
        try {
            // a fetcher no provider gives is reported before its options are checked
            List<String> problems = fetchers.find(name)
                    .map(provider -> provider.check(Collections.unmodifiableMap(written)))
                    .orElse(List.of());
            return problems == null ? List.of() : problems.stream().filter(Objects::nonNull).toList();
        } catch (RuntimeException e) {
            return List.of("its check of the options failed with " + e.getClass().getName());
        }
    }

    // the range of each ${...} of a template's text, in order: each ${ starts one, which ends at the first } outside
    // the quotes of a text argument ('...', a quote written twice)
    private static List<Diagnostic.Range> placeholders(String text) {
        List<Diagnostic.Range> ranges = new ArrayList<>();
        int start = text.indexOf("${");
        while (start >= 0) {
            int i = start + 2;
            boolean quoted = false;
            while (i < text.length() && (quoted || text.charAt(i) != '}')) {
                if (text.charAt(i) == '\'') {
                    quoted = !quoted;
                }
                i++;
            }
            int end = Math.min(i + 1, text.length());
            ranges.add(new Diagnostic.Range(start, end));
            start = text.indexOf("${", end);
        }
        return ranges;
    }

    private static String has(List<String> names, String none) {
        return names.isEmpty() ? "it has " + none : "it has " + String.join(", ", names);
    }

    /**
     * The language of a name, which the limits of dc have found among the providers.
     *
     * @param name the name
     * @return the language
     */
    QueryLanguage language(String name) {
        return Objects.requireNonNull(languages.find(name), "a checked model within the limits names a language dc has");
    }

    /**
     * Compiles a query, once for its language and its text. A text that does not compile is not kept, so it is
     * reported at each place it is in.
     *
     * @param at       the address of the query
     * @param language its language
     * @param text     its text
     */
    void query(StepAddress at, QueryLanguage language, String text) {
        query(at, QUERY_TEXT, language, text);
    }

    /**
     * Compiles a query, once for its language and its text, reported at a field of its own: the query of a cost line
     * of the limits, which has no address.
     *
     * @param at       the address of the query, or {@code null}
     * @param field    the field a failure is reported at
     * @param language its language
     * @param text     its text
     */
    void query(StepAddress at, String field, QueryLanguage language, String text) {
        Map<String, CompiledQuery> texts = queries.computeIfAbsent(language.name(), name -> new LinkedHashMap<>());
        if (text == null || texts.containsKey(text)) {
            return;
        }
        try {
            texts.put(text, Objects.requireNonNull(language.compile(text), "compiled query"));
        } catch (QuerySyntaxException e) {
            report(at, field, QueryCodes.SYNTAX, range(e.range()), "The " + language.title() + " \"" + text
                    + "\" does not compile: " + e.problem());
        } catch (RuntimeException e) {
            // a provider that fails otherwise: its message is not shown, since it may hold anything, so the class of
            // the failure alone says what went wrong
            report(at, field, QueryCodes.SYNTAX, null, "The " + language.title() + " \"" + text
                    + "\" does not compile: the language failed with " + e.getClass().getName());
        }
    }

    /**
     * Checks that the split of an {@code items} or an {@code each} step splits: a query of a language whose compiled
     * query {@linkplain CompiledQuery#splits() splits}, or an item stream. A query that gives one value, the response
     * body, a name and a literal are an error at the step's field {@code split}; a query that did not compile is already
     * one.
     *
     * @param at    the address of the step
     * @param split its split
     */
    void split(StepAddress at, Query split) {
        String what = switch (split) {
            case LanguageQuery query -> {
                CompiledQuery compiled = queries.getOrDefault(query.language(), Map.of()).get(query.text());
                yield compiled == null || compiled.splits() ? null
                        : "The " + language(query.language()).title() + " \"" + query.text() + "\" gives one value";
            }
            case StreamItems _ -> null;
            case ResponseBody _ -> "The response body is one value";
            case Reference _ -> "A name gives one value";
            case Literal _ -> "A whole number or a boolean is one value";
        };
        if (what != null) {
            report(at, SPLIT, QueryCodes.NOT_A_SPLIT, null, what + " and splits nothing: the split of items or"
                    + " each is a query that gives a list, such as jq '.items[]', xpath '/feed/entry' or css 'li'");
        }
    }

    /**
     * Whether the text of a query of a language that reads the document holds no <code>${</code>; one that does is an
     * error, and is not compiled.
     *
     * @param at       the address of the query
     * @param language its language
     * @param text     the text
     * @return {@code true} when it holds none
     */
    boolean isNotTemplate(StepAddress at, QueryLanguage language, String text) {
        Diagnostic.Range range = QueryCodes.templateRange(text);
        if (range != null) {
            String how = language.takesBindings()
                    ? "a value of the run is given to a query with a binding, which the query reads as $name"
                    : "a " + language.title() + " takes no value of the run";
            report(at, QUERY_TEXT, QueryCodes.TEMPLATE, range, "A query text is not a template: the ${ at offset "
                    + range.start() + " is not evaluated; " + how);
        }
        return range == null;
    }

    /**
     * Checks the bindings of a query whose language takes them: each name is one a query reads as {@code $name}, and
     * a query that is evaluated without the run's variables has none.
     *
     * @param at               the address of the query
     * @param bindings         the bindings
     * @param withoutVariables whether the query is evaluated without the run's variables
     */
    void bindings(StepAddress at, Map<String, String> bindings, boolean withoutVariables) {
        List<String> unreadable = bindings.keySet().stream().filter(name -> !QueryCodes.isBindingName(name))
                .toList();
        if (!unreadable.isEmpty()) {
            report(at, BINDINGS, QueryCodes.BINDING_NAME, null, "A query reads a binding as $name, so its name"
                    + " is a letter or an underscore, then letters, digits and underscores: " + unreadable);
        }
        if (withoutVariables && !bindings.isEmpty()) {
            report(at, BINDINGS, QueryCodes.BINDING_OUT_OF_SCOPE, null, "The query is the split query of a"
                    + " ForEach, or under it, which is evaluated without the run's variables: its bindings "
                    + bindings.keySet().stream().map(name -> "$" + name).toList() + " can have no value");
        }
    }

    private void report(StepAddress at, String field, String code, Diagnostic.Range range, String message) {
        if (reported.add(new Place(at, field, code, range))) {
            diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, code, at, field, range, message, null));
        }
    }

    /**
     * The compiled queries.
     *
     * @return the table
     */
    CompiledQueries queries() {
        return CompiledQueries.of(languages, queries);
    }

    /**
     * The diagnostics, in the order they were found.
     *
     * @return the diagnostics
     */
    public List<Diagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }

    // where a problem is: the address and field of what holds the text, the code and the offsets
    private record Place(StepAddress at, String field, String code, Diagnostic.Range range) {
    }

    // the place of a query's problem in its text, as a diagnostic gives it
    private static Diagnostic.Range range(QuerySyntaxException.Range range) {
        return range == null ? null : new Diagnostic.Range(range.start(), range.end());
    }
}
