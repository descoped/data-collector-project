package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Where the parts of a model are in the text it was read from. It is plain data and cannot be changed.
 * <p>
 * The parts of the specification are found by kind: {@link #topic()}, {@link #parameter(String)},
 * {@link #source()}, {@link #header(String, int)}, {@link #login(String)} and the others; each gives the line the
 * author wrote. The functions, their steps and the fields of both are found by a {@link StepAddress}, as a
 * compiler's diagnostic names them ({@link #find(StepAddress)}), or by the function's id and the step's index path
 * ({@link #step(String, int, int...)}):
 * <ul>
 *   <li>a function is {@code StepAddress.of(id)}, its whole text; its parameters are
 *       {@code .part("parameters").index(i)}, each the name;</li>
 *   <li>a step is {@code .step("steps", i)} in a request, a feed, an {@code Items} or an {@code Each}; the text of
 *       the step, from its first word;</li>
 *   <li>a field of a function or a step is {@code .part(field)}, with the name of the model record's component, an
 *       element of a list field {@code .part(field).index(i)} and an entry of a map field
 *       {@code .part(field).key(name)}; the headers of a request are {@code .part("headers").key(name).index(i)}. A
 *       field that holds a value, a query or a name is the text of that value, query or name; a field that holds a
 *       record the author writes as a line of its own ({@code body}, {@code retry}, an element of {@code accept}, a
 *       part of a multipart body, and the {@code start}, {@code next} and {@code stop} of a feed) is that line, with
 *       its own fields under it ({@code .part("start").part("url")});</li>
 *   <li>the parts of a query are found under the query's own address: {@code .part("input")} for its input (the text
 *       from its first term to the input's last term), {@code .part("text")} for the raw literal of a language query,
 *       and {@code .part("bindings").key(name)}; the {@code + n} or {@code - n} of a next is its
 *       {@code .part("add")};</li>
 *   <li>a login is {@code StepAddress.login(id)}, its whole text; its requests {@code .part("requests").index(i)},
 *       each the text of the request, with its fields as a request's are, its <code>next</code> lines
 *       {@code .part("next").index(j)} (their {@code name} and {@code query} under them) and the query of its
 *       <code>expires</code> {@code .part("expires")}; its headers {@code .part("headers").key(name).index(i)}. The
 *       <code>auth</code> line of a request, or of a request of a login, is its {@code .part("login")}, the name of
 *       the login; its <code>for</code> lines are {@code .part("origins").index(i)}. The lines of an
 *       <code>oauth</code> login are {@code .part(field)}, by the field of {@code OAuthLogin}: {@code issuer},
 *       {@code clientId}, {@code client}, {@code grant}, {@code scope}, {@code binding} and {@code profile}, and the
 *       name of a refresh token {@code .part("refreshToken")}; its <code>resource</code>
 *       lines {@code .part("resources").index(i)} and its <code>claim</code> lines
 *       {@code .part("claims").key(name)}.</li>
 *   <li>the <code>signed by</code> line of a request, a feed or a request of a login is its {@code .part("signer")},
 *       and each argument {@code .part("signer").part("arguments").key(name)};</li>
 *   <li>the <code>fetch with</code> line of a request or a feed is its {@code .part("fetch")}, and each option
 *       {@code .part("fetch").part("options").key(name)};</li>
 *   <li>a crawl's <code>auth</code> line is its {@code .part("login")}; each <code>within</code> line
 *       {@code .part("within").index(i)} ({@code site:within[1]}), its prefix {@code .part("prefix")} and each except
 *       {@code .part("except").index(j)} under it; the <code>sitemaps</code> line {@code .part("sitemaps")} and each
 *       source on it {@code .part("sitemaps").index(k)} ({@code site:sitemaps[0]}); the <code>follow</code> line
 *       {@code .part("follow")}, its depth {@code .part("depth")} and its query {@code .part("region")} under it;
 *       the <code>keep</code> line
 *       {@code .part("keep")} and each kind {@code .part("keep").index(k)}; the number of its
 *       <code>pages at most</code> {@code .part("pages")}; and the prefix of each <code>robots allow</code>
 *       {@code .part("robotsAllow").index(i)}.</li>
 *   <li>a journey's <code>fetch with</code> line is its {@code .part("fetch")}; each step in the browser
 *       {@code .part("browserSteps").index(i)} ({@code login:browserSteps[2]}), with its URL {@code .part("url")}, its
 *       selector {@code .part("target")}, the secret of a <code>type</code> {@code .part("secret")}, the option of a
 *       <code>select</code> {@code .part("option")}, what a <code>wait for</code> waits for {@code .part("until")} and
 *       its longest wait {@code .part("upTo")} under it; each request of a journey by requests
 *       {@code .part("requests").index(i)} ({@code extract:requests[0]}), its lines as a request's, each of its
 *       <code>next</code> lines {@code .part("next").index(j)} and its <code>wait for</code> {@code .part("until")}
 *       under it; its steps on the page or the answer are a request's. A login from a journey has the name of its
 *       journey at {@code .part("journey")}.</li>
 *   <li>a connector's <code>auth</code> line is its {@code .part("login")}, the name of the login; each other line of
 *       its block {@code .step("lines", i)}, the text of the line, and the lines of the block a line opens
 *       {@code .step("lines", j)} under it; what a line wrote in a slot is {@code .part(slot).index(k)} under the
 *       line, the value as written ({@code books:lines[0]:lines[1].shelf[0]}).</li>
 * </ul>
 * A field that the model has and the text left out (a request without a body, a feed without <code>stop</code>) has
 * no place.
 */
public final class SourceMap {

    // the field of a function, of an items step and of an each step that holds its steps
    private static final String STEPS = "steps";

    private final String file;
    private final Map<Object, SourcePlace> places;
    private final Set<String> functions;

    SourceMap(String file, Map<Object, SourcePlace> places, Set<String> functions) {
        this.file = file;
        this.places = Collections.unmodifiableMap(new LinkedHashMap<>(places));
        this.functions = Collections.unmodifiableSet(new LinkedHashSet<>(functions));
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
     * The <code>source</code>, from its first word to the end of its URL, or of its block when it has one.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> source() {
        return get(Key.of(Key.SOURCE));
    }

    /**
     * The URL of the <code>source</code>.
     *
     * @return the place, or empty when the text has no source
     */
    public Optional<SourcePlace> sourceUrl() {
        return get(Key.of(Key.SOURCE_URL));
    }

    /**
     * The <code>certificate</code> line of the source.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> certificate() {
        return get(Key.of(Key.CERTIFICATE));
    }

    /**
     * The <code>signed by</code> line of the source.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> signer() {
        return get(Key.of(Key.SIGNER));
    }

    /**
     * An argument of the <code>signed by</code> line of the source.
     *
     * @param name the name of the argument
     * @return the place, or empty when the text has no such argument
     */
    public Optional<SourcePlace> signerArgument(String name) {
        return get(new Key(Key.SIGNER, name, null, 0));
    }

    /**
     * The <code>limits</code> block of the source, without <code>for</code>.
     *
     * @return the place, or empty when the text has none
     */
    public Optional<SourcePlace> limits() {
        return get(Key.of(Key.LIMITS));
    }

    /**
     * A <code>limits for</code> block of the source, by its index among them in the model.
     *
     * @param index the index, from 0
     * @return the place, or empty when the text has no such block
     */
    public Optional<SourcePlace> limitsFor(int index) {
        return get(new Key(Key.LIMITS, null, null, index + 1));
    }

    /**
     * A <code>header</code> line of the source.
     *
     * @param name  the header's name, as written
     * @param index the index of the line among the lines of that name, from 0: the index of its value in the model
     * @return the place, or empty when there is no such line
     */
    public Optional<SourcePlace> header(String name, int index) {
        return get(new Key(Key.HEADER, name, null, index));
    }

    /**
     * The <code>uses</code> line, for what it lacks, such as {@code api}.
     *
     * @return the place
     */
    public Optional<SourcePlace> uses() {
        return get(Key.of(Key.USES));
    }

    /**
     * A feature of the <code>uses</code> line, its name and its version.
     *
     * @param feature the feature's name
     * @return the place, or empty when the line does not name it
     */
    public Optional<SourcePlace> use(String feature) {
        return get(new Key(Key.USE, feature, null, 0));
    }

    /**
     * The <code>parameter</code> line of a parameter of the specification.
     *
     * @param name the parameter's name
     * @return the place, or empty when there is no such parameter
     */
    public Optional<SourcePlace> parameter(String name) {
        return get(new Key(Key.PARAMETER, name, null, 0));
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
     * under an {@code Items} or an {@code Each}, its index there.
     *
     * @param functionId the function's id
     * @param index      the step's index in the function
     * @param nested     the indexes in the steps of the steps on the path, in order
     * @return the place, or empty when there is no such step
     */
    public Optional<SourcePlace> step(String functionId, int index, int... nested) {
        if (!functions.contains(functionId)) {
            return Optional.empty();
        }
        StepAddress address = StepAddress.of(functionId).step(STEPS, index);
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
        static final String SOURCE = "source";
        static final String SOURCE_URL = "source-url";
        static final String CERTIFICATE = "certificate";
        static final String SIGNER = "signer";
        static final String LIMITS = "limits";
        static final String HEADER = "header";
        static final String PARAMETER = "parameter";
        static final String USES = "uses";
        static final String USE = "use";
        static final String FUNCTION_NAME = "function";

        static Key of(String kind) {
            return new Key(kind, null, null, 0);
        }
    }
}
