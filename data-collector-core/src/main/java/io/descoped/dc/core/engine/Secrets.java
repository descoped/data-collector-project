package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.auth.TokenBinding;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.Values;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The names a specification makes secret by what they hold, beside those secret by their names
 * ({@link Masking#isSecret}), and the masking of the run and of each function with them. Secret are:
 * <ul>
 *     <li>every header a login gives;</li>
 *     <li>a parameter of the specification whose default reads a setting ({@code setting 'name'}, also as an argument
 *     of a call), is a secret ({@code secret 'name'}), makes a call of a function, or reads a secret name;</li>
 *     <li>a parameter of a function that a call gives a value reading a secret name of the caller (a name, or a binding
 *     of a query), and a {@code var} of an item that reads one: these are secret in their function only, since a
 *     name of one function is no name of another. A call in an {@code items} or an {@code each}, and a call of a
 *     feed, count too, until no more names are found;</li>
 *     <li>a header of the source, a function or a login's request whose value reads a setting or a secret, makes a call
 *     or reads a secret name of its scope;</li>
 *     <li>every header a signer of the specification adds, as its provider names them, and every name an argument of a
 *     signer reads, everywhere.</li>
 * </ul>
 * So a value of the configuration, or what a function makes of it, never reaches a log, a message, the health output,
 * a page mark or a dry run's answer under a name that does not look secret.
 */
public final class Secrets {

    private static final String AUTHORIZATION = "Authorization";

    private final Masking masking;
    private final Map<String, Masking> functions;

    private Secrets(Masking masking, Map<String, Masking> functions) {
        this.masking = masking;
        this.functions = functions;
    }

    /**
     * The secrets of a specification, with the names the configuration makes secret.
     *
     * @param configuration the configuration
     * @param model         the model of the specification
     * @return the secrets
     */
    public static Secrets of(ConfigurationMap configuration, Specification model) {
        return of(Masking.of(configuration), model);
    }

    /**
     * The secrets of a specification, beside the names a masking makes secret.
     *
     * @param base  the masking of the names secret by their names
     * @param model the model of the specification
     * @return the secrets
     */
    static Secrets of(Masking base, Specification model) {
        Set<String> names = new LinkedHashSet<>(headerNames(model.logins()));
        names.addAll(signers(model));
        Set<String> parameters = new LinkedHashSet<>();
        model.parameters().forEach((name, value) -> {
            if (secret(value, other -> base.isSecret(other) || parameters.contains(other))) {
                parameters.add(name);
            }
        });
        names.addAll(parameters);
        Masking everywhere = base.withSecretHeaders(names);
        Map<String, Set<String>> held = new LinkedHashMap<>();
        model.functions().keySet().forEach(id -> held.put(id, new LinkedHashSet<>()));
        boolean found = true;
        while (found) {
            found = false;
            for (Function function : model.functions().values()) {
                Set<String> own = held.get(function.id());
                found |= steps(steps(function), name -> everywhere.isSecret(name) || own.contains(name), own, held);
            }
        }
        headers(model.sourceHeaders(), everywhere::isSecret, names);
        for (Function function : model.functions().values()) {
            Set<String> own = held.get(function.id());
            headers(headers(function), name -> everywhere.isSecret(name) || own.contains(name), names);
        }
        for (Login login : model.logins()) {
            for (LoginRequest request : requests(login)) {
                headers(request.headers(), everywhere::isSecret, names);
            }
        }
        for (JourneyRequest request : journeyRequests(model)) {
            headers(request.headers(), everywhere::isSecret, names);
        }
        Masking masking = base.withSecretHeaders(names);
        Map<String, Masking> functions = new LinkedHashMap<>();
        held.forEach((id, own) -> functions.put(id, masking.withSecretHeaders(own)));
        return new Secrets(masking, Map.copyOf(functions));
    }

    /**
     * The masking of the run: the names secret by their names, and those secret everywhere by what they hold.
     *
     * @return the masking
     */
    public Masking masking() {
        return masking;
    }

    /**
     * The masking in a function: that of the run, and the names of the function a call or an item made secret.
     *
     * @param function the id of the function
     * @return the masking
     */
    public Masking in(String function) {
        return functions.getOrDefault(Objects.requireNonNull(function, "function"), masking);
    }

    // the headers the signers of the specification add, and the names their arguments read, in one set: the set is
    // read both as the names of secret headers and as the names of secret values, so a variable that shares its name
    // with a header a signer adds is secret too, and a header that shares its name with a name an argument reads is
    // masked too. Both err on the side of masking: they fail safe
    private static Set<String> signers(Specification model) {
        List<Signer> signers = signersOf(model);
        Set<String> names = new LinkedHashSet<>();
        if (signers.isEmpty()) {
            return names;
        }
        SignerProviders providers = SignerProviders.installed();
        for (Signer signer : signers) {
            ProvidedSigner provided = providers.find(signer.provider(), signer.name());
            if (provided != null) {
                names.addAll(provided.headers());
            }
            signer.arguments().values().stream().filter(Reference.class::isInstance)
                    .map(argument -> ((Reference) argument).name()).forEach(names::add);
        }
        return names;
    }

    /**
     * Every signer of a specification: the source's, each function's, each of a journey's requests and each of a
     * login's requests.
     *
     * @param model the model of the specification
     * @return the signers, in the order of the model
     */
    public static List<Signer> signersOf(Specification model) {
        List<Signer> signers = new ArrayList<>();
        if (model.source() != null && model.source().signer() != null) {
            signers.add(model.source().signer());
        }
        for (Function function : model.functions().values()) {
            Signer signer = switch (function) {
                case Request request -> request.signer();
                case Feed feed -> feed.signer();
                case Crawl _, Journey _, Connector _ -> null;
            };
            if (signer != null) {
                signers.add(signer);
            }
        }
        model.logins().forEach(login -> requests(login).stream().map(LoginRequest::signer)
                .filter(Objects::nonNull).forEach(signers::add));
        journeyRequests(model).stream().map(JourneyRequest::signer).filter(Objects::nonNull).forEach(signers::add);
        return signers;
    }

    // the requests of the journeys by requests of a specification, in the order of the model
    private static List<JourneyRequest> journeyRequests(Specification model) {
        return model.functions().values().stream()
                .flatMap(function -> function instanceof Journey journey
                        && journey.walk() instanceof ByRequests requests ? requests.requests().stream()
                        : Stream.empty())
                .toList();
    }

    private static List<Step> steps(Function function) {
        return switch (function) {
            case Request request -> request.steps();
            case Feed feed -> feed.steps();
            case Crawl _, Connector _ -> List.of();
            case Journey journey -> journey.steps();
        };
    }

    private static Map<String, List<Value>> headers(Function function) {
        return switch (function) {
            case Request request -> request.headers();
            case Feed feed -> feed.headers();
            case Crawl _, Journey _, Connector _ -> Map.of();
        };
    }

    // the parameters of the called functions, and the variables of the items, that read a secret name; whether one was
    // found that was not before
    private static boolean steps(List<Step> steps, Predicate<String> secret, Set<String> own,
                                 Map<String, Set<String>> held) {
        boolean found = false;
        for (Step step : steps) {
            switch (step) {
                case Call(var callee, var arguments) -> {
                    Set<String> target = held.get(callee);
                    if (target != null) {
                        for (Map.Entry<String, Query> argument : arguments.entrySet()) {
                            if (reads(argument.getValue()).stream().anyMatch(secret)) {
                                found |= target.add(argument.getKey());
                            }
                        }
                    }
                }
                case Items items -> {
                    for (Map.Entry<String, Query> variable : items.variables().entrySet()) {
                        if (reads(variable.getValue()).stream().anyMatch(secret)) {
                            found |= own.add(variable.getKey());
                        }
                    }
                    found |= steps(items.steps(), secret, own, held);
                }
                case Each each -> found |= steps(each.steps(), secret, own, held);
                default -> {
                    // a store and a process step give no name a secret
                }
            }
        }
        return found;
    }

    // the names a query reads: a name alone, and the names its bindings give, through its inputs
    private static Set<String> reads(Query query) {
        Set<String> names = new LinkedHashSet<>();
        Query current = query;
        while (current != null) {
            Query input = null;
            switch (current) {
                case Reference(var name) -> names.add(name);
                case LanguageQuery language -> {
                    language.bindings().values().stream().filter(Objects::nonNull).forEach(names::add);
                    input = language.input();
                }
                default -> {
                    // the body, an item stream and a literal read no name
                }
            }
            current = input;
        }
        return names;
    }

    private static void headers(Map<String, List<Value>> headers, Predicate<String> secret, Set<String> names) {
        headers.forEach((name, values) -> {
            if (values.stream().anyMatch(value -> secret(value, secret))) {
                names.add(name);
            }
        });
    }

    // a value that reads a setting or a secret, makes a call, or reads a secret name
    private static boolean secret(Value value, Predicate<String> secret) {
        return Values.readsSetting(value) || Values.readsSecret(value) || !Values.calls(value).isEmpty()
                || Values.names(value).stream().anyMatch(secret);
    }

    /**
     * The requests of a login: those of a login by requests, none of an {@code oauth} login, whose requests dc makes.
     *
     * @param login the login
     * @return the requests
     */
    private static List<LoginRequest> requests(Login login) {
        return login instanceof RequestLogin requests ? requests.requests() : List.of();
    }

    /**
     * The headers a login gives, as the text writes them: those of a login by requests, and the
     * {@code Authorization} header of an {@code oauth} login.
     *
     * @param login the login
     * @return the names of the headers
     */
    public static List<String> givenHeaders(Login login) {
        return switch (login) {
            case RequestLogin requests -> List.copyOf(requests.headers().keySet());
            case OAuthLogin oauth -> oauth.binding() == TokenBinding.DPOP
                    ? List.of(AUTHORIZATION, LoginSessions.DPOP_HEADER) : List.of(AUTHORIZATION);
            // a login from a journey gives the cookies of the journey's session, and no header
            case JourneyLogin _ -> List.of();
        };
    }

    /**
     * The names of the headers the logins give and those their requests fill from a value, which a run masks as it
     * masks a secret header.
     *
     * @param logins the logins
     * @return the names
     */
    static List<String> headerNames(List<Login> logins) {
        List<String> names = new ArrayList<>();
        logins.forEach(login -> {
            names.addAll(givenHeaders(login));
            // a login's own requests may send a value an earlier request of it gave, under any name: every header of
            // theirs that is filled from a value is masked, a header of plain text (a Content-Type) is not
            requests(login).forEach(request -> request.headers().forEach((name, values) -> {
                if (values.stream().anyMatch(Secrets::filled)) {
                    names.add(name);
                }
            }));
        });
        return names;
    }

    // a value that is filled when the request is sent: a text with ${...} in it, a setting, a secret or a call
    private static boolean filled(Value value) {
        return !Values.names(value).isEmpty() || Values.readsSetting(value) || Values.readsSecret(value)
                || !Values.calls(value).isEmpty();
    }
}
