package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A specification: the features of the language it uses, what it collects into which topic, the parameters a task
 * may give, the source its requests go to,
 * the identities that sign, the logins its requests use, and its functions, one of which it starts at.
 *
 * @param id          the specification's id
 * @param name        the specification's name, for people
 * @param uses        the features of the language it uses, each with the version it is written for, in the order
 *                    written; never the core, which every specification is
 * @param topic       the topic the specification collects into, a template that may read the parameters
 * @param parameters  the parameters, the default of each by name, in the order written; a task may give another
 *                    value. Each default is given once, before a run, in this order, so a later one can read an
 *                    earlier one
 * @param source      where the requests go and how they reach it, or {@code null} when every URL is absolute and no
 *                    request shares a header or a certificate
 * @param identities  the identities that sign a body, in the order written
 * @param logins      the logins whose headers a request sends, in the order written
 * @param functions   the functions by id, in the order written; the key of each is its function's id
 * @param start       the id of the function a run starts at
 */
public record Specification(String id, String name, Map<String, FeatureVersion> uses, Template topic,
                            Map<String, Value> parameters, Source source,
                            List<JwtIdentity> identities, List<Login> logins, Map<String, Function> functions,
                            String start) {

    /**
     * Creates the specification, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param id          the specification's id
     * @param name        the specification's name
     * @param uses        the features it uses, by name
     * @param topic       the topic
     * @param parameters  the parameters, the default of each by name
     * @param source      the source, or {@code null}
     * @param identities  the identities
     * @param logins      the logins
     * @param functions   the functions by id
     * @param start       the id of the function a run starts at
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list or a map holds
     *                                  {@code null}
     * @throws IllegalArgumentException if the id, the name, the topic, the start or a name in a map is blank, or a
     *                                  function is under a key that is not its id
     */
    public Specification {
        ModelCollections.name(id, "id");
        ModelCollections.name(name, "name");
        uses = ModelCollections.map(uses, "uses");
        Objects.requireNonNull(topic, "topic");
        if (topic.text().isBlank()) {
            throw new IllegalArgumentException("the topic is blank");
        }
        parameters = ModelCollections.map(parameters, "parameters");
        identities = ModelCollections.list(identities, "identities");
        logins = ModelCollections.list(logins, "logins");
        functions = ModelCollections.map(functions, "functions");
        functions.forEach((key, function) -> {
            if (!key.equals(function.id())) {
                throw new IllegalArgumentException("the function " + function.id() + " is under the key " + key);
            }
        });
        ModelCollections.name(start, "start");
    }

    /**
     * The headers every request sends: those of the source.
     *
     * @return the headers by name, empty without a source
     */
    public Map<String, List<Value>> sourceHeaders() {
        return source == null ? Map.of() : source.headers();
    }

    /**
     * The name of the bundle of the client certificate every request uses: that of the source.
     *
     * @return the name, or {@code null} for none
     */
    public String certificate() {
        return source == null ? null : source.certificate();
    }

    /**
     * The id, the name, the features it uses, the names of the parameters, the source, the ids of the identities,
     * logins and functions, and
     * the start, without the topic, a parameter's default or the source's URL: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Specification[id=" + id + ", name=" + name + ", uses=" + uses + ", parameters="
                + parameters.keySet() + ", source="
                + source + ", identities=" + identities.stream().map(JwtIdentity::id).toList() + ", logins="
                + logins.stream().map(Login::id).toList() + ", functions=" + functions.keySet()
                + ", start=" + start + "]";
    }
}
