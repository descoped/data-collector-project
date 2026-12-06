package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.value.Values;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names a specification makes secret by what they hold, beside those secret by their names: every header a login
 * gives; every parameter whose default reads a setting ({@code setting 'name'}, also as an argument of a call), makes
 * a call of a function, or reads such a parameter; and every header, of the source, a function or a login, whose value
 * does one of these. So a value of the configuration, or what a function makes of it, never reaches a log, a message,
 * the health output or a dry run's answer under a name that does not look secret.
 */
final class SecretNames {

    private SecretNames() {
    }

    /**
     * The names.
     *
     * @param model the model of the specification
     * @return the names, in the order found
     */
    static Set<String> of(Specification model) {
        Set<String> names = new LinkedHashSet<>(Logins.headerNames(model.logins()));
        Set<String> parameters = new LinkedHashSet<>();
        model.parameters().forEach((name, value) -> {
            if (secret(value, parameters)) {
                parameters.add(name);
            }
        });
        names.addAll(parameters);
        headers(model.sourceHeaders(), parameters, names);
        for (Function function : model.functions().values()) {
            switch (function) {
                case Request request -> headers(request.headers(), parameters, names);
                case Feed feed -> headers(feed.headers(), parameters, names);
            }
        }
        for (Login login : model.logins()) {
            for (LoginRequest request : login.requests()) {
                headers(request.headers(), parameters, names);
            }
        }
        return names;
    }

    private static void headers(Map<String, List<Value>> headers, Collection<String> parameters, Set<String> names) {
        headers.forEach((name, values) -> {
            if (values.stream().anyMatch(value -> secret(value, parameters))) {
                names.add(name);
            }
        });
    }

    // a value that reads a setting, makes a call, or reads a parameter that does
    private static boolean secret(Value value, Collection<String> parameters) {
        return Values.readsSetting(value) || !Values.calls(value).isEmpty()
                || Values.names(value).stream().anyMatch(parameters::contains);
    }
}
