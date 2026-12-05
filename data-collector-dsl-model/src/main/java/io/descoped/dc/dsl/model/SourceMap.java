package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the parts of a model are in the text it was read from. It is plain data and cannot be changed.
 * <p>
 * The parts of the specification are found by kind: {@link #topic()}, {@link #header(String, int)},
 * {@link #variable(String)}, {@link #identity(String)} and the others; each gives the line the author wrote. The
 * functions, their steps and the fields of both are found by a {@link StepAddress}, as a compiler's diagnostic names
 * them ({@link #find(StepAddress)}), or by the function's id and the step's index path ({@link #step(String, int,
 * int...)}):
 * <ul>
 *   <li>a function is {@code StepAddress.of(id)}, its whole text;</li>
 *   <li>a step is {@code .step("steps", i)} in a request, an {@code Items} or an {@code Each}, and
 *       {@code .step("page", 0)}, the call, in a paginate; the text of the step, from its first word;</li>
 *   <li>a field of a function or a step is {@code .part(field)}, with the name of the model record's component, an
 *       element of a list field {@code .part(field).index(i)} and an entry of a map field
 *       {@code .part(field).key(name)}; the headers of a request are {@code .part("headers").key(name).index(i)}. A
 *       field that holds a value, a query or a name is the text of that value, query or name; a field that holds a
 *       record the author writes as a line of its own ({@code body}, {@code retry}, an element of {@code accept}, a
 *       part of a multipart body, {@code cursor}, {@code until}, {@code readAhead}, {@code keepPages}) is that
 *       line;</li>
 *   <li>the parts of a query are found under the query's own address: {@code .part("input")} for its input (the text
 *       from its first term to the input's last term), {@code .part("text")} for the raw literal of a language query,
 *       {@code .part("bindings").key(name)}, {@code .part("expression")} and {@code .part("bind")} for the name after
 *       {@code as} that an expression reads;</li>
 *   <li>a login is {@code StepAddress.login(id)}, its whole text; its requests {@code .part("requests").index(i)},
 *       each the text of the request, with its fields as a request's are, its <code>next</code> lines
 *       {@code .part("next").index(j)} (their {@code name} and {@code query} under them) and the query of its
 *       <code>expires</code> {@code .part("expires")}; its headers {@code .part("headers").key(name).index(i)}. The
 *       <code>auth</code> line of a request is its {@code .part("login")}, the name of the login.</li>
 * </ul>
 * A field that the model has and the text left out (a request without a body, a paginate without
 * <code>read-ahead</code>) has no place.
 */
public final class SourceMap {

    // the field of a function that holds its steps, by the function's id
    static final String STEPS = "steps";
    static final String PAGE = "page";

    private final String file;
    private final Map<Object, SourcePlace> places;
    private final Map<String, String> stepFields;

    SourceMap(String file, Map<Object, SourcePlace> places, Map<String, String> stepFields) {
        this.file = file;
        this.places = Collections.unmodifiableMap(new LinkedHashMap<>(places));
        this.stepFields = Collections.unmodifiableMap(new LinkedHashMap<>(stepFields));
    }

    /**
     * The name of the file the text was read from.
     *
     * @return the file
     */
    public String file() {
        return file;
    }

    /**
     * The whole specification, from its first word to its closing brace.
     *
     * @return the place
     */
    public Optional<SourcePlace> specification() {
        return get(Key.of(Key.SPECIFICATION));
    }

    /**
     * The <code>topic</code> line.
     *
     * @return the place
     */
    public Optional<SourcePlace> topic() {
        return get(Key.of(Key.TOPIC));
    }

    /**
     * The <code>limit</code> line.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> limit() {
        return get(Key.of(Key.LIMIT));
    }

    /**
     * The <code>certificate</code> line.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> certificate() {
        return get(Key.of(Key.CERTIFICATE));
    }

    /**
     * A <code>header</code> line of the specification.
     *
     * @param name  the header's name, as written
     * @param index the index of the line among the lines of that name, from 0: the index of its value in the model
     * @return the place, or empty when there is no such line
     */
    public Optional<SourcePlace> header(String name, int index) {
        return get(new Key(Key.HEADER, name, null, index));
    }

    /**
     * The <code>var</code> line of a variable of the specification.
     *
     * @param name the variable's name
     * @return the place, or empty when there is no such variable
     */
    public Optional<SourcePlace> variable(String name) {
        return get(new Key(Key.VARIABLE, name, null, 0));
    }

    /**
     * An identity, from its first word to its closing brace.
     *
     * @param id the identity's id
     * @return the place, or empty when there is no such identity
     */
    public Optional<SourcePlace> identity(String id) {
        return get(new Key(Key.IDENTITY, id, null, 0));
    }

    /**
     * A line of an identity, by the name of the field of {@code JwtIdentity} it gives: {@code bundle},
     * {@code issuer}, {@code audience}, {@code scope} or {@code timeToLive} (the line <code>ttl</code>).
     *
     * @param id    the identity's id
     * @param field the field
     * @return the place, or empty when there is no such identity or field
     */
    public Optional<SourcePlace> identityField(String id, String field) {
        return get(new Key(Key.IDENTITY, id, field, 0));
    }

    /**
     * A <code>claim</code> line of an identity.
     *
     * @param id   the identity's id
     * @param name the claim's name
     * @return the place, or empty when there is no such identity or claim
     */
    public Optional<SourcePlace> claim(String id, String name) {
        return get(new Key(Key.CLAIM, id, name, 0));
    }

    /**
     * A login, from its first word to its closing brace.
     *
     * @param id the login's id
     * @return the place, or empty when there is no such login
     */
    public Optional<SourcePlace> login(String id) {
        return get(StepAddress.login(id));
    }

    /**
     * A function, from its first word to its closing brace.
     *
     * @param id the function's id
     * @return the place, or empty when there is no such function
     */
    public Optional<SourcePlace> function(String id) {
        return get(StepAddress.of(id));
    }

    /**
     * The name of a function, where it is declared.
     *
     * @param id the function's id
     * @return the place, or empty when there is no such function
     */
    public Optional<SourcePlace> functionName(String id) {
        return get(new Key(Key.FUNCTION_NAME, id, null, 0));
    }

    /**
     * A step of a function, by its index path: the index of the step in the function's steps, then, for a step
     * under an {@code Items} or an {@code Each}, its index there. The step of a paginate is its call, index 0.
     *
     * @param functionId the function's id
     * @param index      the step's index in the function
     * @param nested     the indexes in the steps of the steps on the path, in order
     * @return the place, or empty when there is no such step
     */
    public Optional<SourcePlace> step(String functionId, int index, int... nested) {
        String field = stepFields.get(functionId);
        if (field == null) {
            return Optional.empty();
        }
        StepAddress address = StepAddress.of(functionId).step(field, index);
        for (int each : nested) {
            address = address.step(STEPS, each);
        }
        return get(address);
    }

    /**
     * What an address names: a function, a step or a field of one, or a login or a part of one, as the type's
     * description says. The address may be a call path from the start function: its last function, and what follows
     * it, is found.
     *
     * @param address the address
     * @return the place, or empty when the model has no such part, or the text left it out
     * @throws NullPointerException if the address is {@code null}
     */
    public Optional<SourcePlace> find(StepAddress address) {
        Objects.requireNonNull(address, "address");
        List<StepAddress.Segment> segments = address.segments();
        int last = 0;
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i) instanceof StepAddress.Function) {
                last = i;
            }
        }
        return get(last == 0 ? address : new StepAddress(new ArrayList<>(segments.subList(last, segments.size()))));
    }

    private Optional<SourcePlace> get(Object key) {
        return Optional.ofNullable(places.get(key));
    }

    /**
     * The key of a part of the specification that is not in a function.
     *
     * @param kind  the kind of part
     * @param name  the name of the part, or {@code null}
     * @param part  the name of a part inside it, or {@code null}
     * @param index the index among the parts of that name
     */
    record Key(String kind, String name, String part, int index) {

        static final String SPECIFICATION = "specification";
        static final String TOPIC = "topic";
        static final String LIMIT = "limit";
        static final String CERTIFICATE = "certificate";
        static final String HEADER = "header";
        static final String VARIABLE = "variable";
        static final String IDENTITY = "identity";
        static final String CLAIM = "claim";
        static final String FUNCTION_NAME = "function";

        static Key of(String kind) {
            return new Key(kind, null, null, 0);
        }
    }
}
