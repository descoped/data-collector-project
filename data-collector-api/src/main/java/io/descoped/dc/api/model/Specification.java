package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;

/**
 * A specification: what it collects into which topic, the headers and variables its requests share, the identities
 * that sign, the logins its requests use, and its functions, one of which it starts at.
 *
 * @param id          the specification's id
 * @param name        the specification's name, for people
 * @param topic       the topic the specification collects into
 * @param entryLimit  the number of entries after which a run stops, or {@code null} for no limit
 * @param headers     the headers every request sends, the values by header name, in the order written: a name
 *                    written twice has two values
 * @param variables   the variables, the value by name, in the order written; a variable declared without a value
 *                    has {@code null}. Each value is given once, when a run starts, in this order, so a later one
 *                    can read an earlier one
 * @param certificate the name of the bundle of the client certificate the requests use, or {@code null} for none
 * @param identities  the identities that sign a body, in the order written
 * @param logins      the logins whose headers a request sends, in the order written
 * @param functions   the functions by id, in the order written; the key of each is its function's id
 * @param start       the id of the function a run starts at
 */
public record Specification(String id, String name, String topic, Long entryLimit, Map<String, List<Value>> headers,
                            Map<String, Value> variables, String certificate, List<JwtIdentity> identities,
                            List<Login> logins, Map<String, Function> functions, String start) {

    /**
     * Creates the specification, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param id          the specification's id
     * @param name        the specification's name
     * @param topic       the topic
     * @param entryLimit  the number of entries after which a run stops, or {@code null}
     * @param headers     the headers every request sends
     * @param variables   the variables, a value {@code null} for a variable without a value
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @param identities  the identities
     * @param logins      the logins
     * @param functions   the functions by id
     * @param start       the id of the function a run starts at
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list, a header's list of
     *                                  values or the map of functions holds {@code null}
     * @throws IllegalArgumentException if the id, the name, the topic, the certificate, the start or a name in a map
     *                                  is blank, a header has no value, the entry limit is less than 1, or a function
     *                                  is under a key that is not its id
     */
    public Specification {
        ModelCollections.name(id, "id");
        ModelCollections.name(name, "name");
        ModelCollections.name(topic, "topic");
        if (entryLimit != null && entryLimit < 1) {
            throw new IllegalArgumentException("entryLimit is less than 1: " + entryLimit);
        }
        headers = ModelCollections.mapOfLists(headers, "headers");
        variables = ModelCollections.mapWithNulls(variables, "variables");
        ModelCollections.optionalName(certificate, "certificate");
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
     * The id, the name, the topic, the names of the headers and variables, the ids of the identities, logins and
     * functions, and the start, without a header's or a variable's value: a value may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Specification[id=" + id + ", name=" + name + ", topic=" + topic + ", headers=" + headers.keySet()
                + ", variables=" + variables.keySet() + ", identities="
                + identities.stream().map(JwtIdentity::id).toList() + ", logins="
                + logins.stream().map(Login::id).toList() + ", functions=" + functions.keySet()
                + ", start=" + start + "]";
    }
}
