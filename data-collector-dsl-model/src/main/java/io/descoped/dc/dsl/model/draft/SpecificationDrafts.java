package io.descoped.dc.dsl.model.draft;

import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.model.PrintNotes;
import io.descoped.dc.dsl.model.PrintNotes.Place;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drafts the model of a specification from the outline of an API document, for a person to review before it runs.
 * <p>
 * The draft has one function for each resource of the outline: a feed when the resource pages, a <code>get</code>
 * when it does not, each with an <code>items</code> step whose key is the item's key, and its version when the outline
 * has one, so each change of an item is a position of its own. A resource that gives its changes by a delta link has
 * the link carried to the next pass, and <code>restart when status 410</code>. The source is the origin of the
 * service, and every path is written whole from it, since a service's next link may be a path from the origin. A
 * login dc runs (OAuth 2.0's client credentials, a key or a token in a header, a client certificate) is written with
 * the names of its credentials, never their values; of the others a comment says what a person writes instead.
 * <p>
 * Every place where the document is silent on what a collection needs is a note at its place
 * ({@link PrintNotes}), each a sentence of the generator's own with the outline's names in it: the order, deletions,
 * logins, limits, the options not set. What a person must act on before the draft runs is also a warning
 * ({@link DraftCodes}). The outline holds no free text of the document (its records refuse it), so no note quotes the
 * document.
 * <p>
 * It is a pure function of the outline and the choices, and knows no format: no name of a format, a service or a
 * vocabulary is in it but what the outline gives.
 */
public final class SpecificationDrafts {

    // a name of the language: an ASCII letter or '_', then ASCII letters, digits, '_' and '-' (\w is ASCII here)
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][\\w-]*");
    // a field a jq path writes after a dot, with no quotes
    private static final Pattern JQ_NAME = Pattern.compile("[A-Za-z_]\\w*");
    // a parameter of a path: its name in braces
    private static final Pattern PATH_PARAMETER = Pattern.compile("\\{([^{}]+)}");
    // a placeholder of a template: a dollar sign, then a name in braces
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^{}]+)}");
    // an absolute URL: its origin, and its path
    private static final Pattern URL = Pattern.compile("(https?://[^/?#\\s]+)(/[^?#\\s]*)?");

    private static final String JQ = "jq";
    private static final String NO_SERVICE_ROOT = "https://service.invalid";
    private static final String NO_ISSUER = "https://issuer.invalid/";
    private static final int GONE = 410;
    // the most names a note lists, then "and n more"
    private static final int MOST_LISTED = 20;
    // the width of a note's text, the comment's indent and "// " apart
    private static final int WIDTH = 116;
    // the step of an offset when the document gives no page size
    private static final long GUESSED_STEP = 100;

    private SpecificationDrafts() {
    }

    /**
     * Drafts a specification.
     *
     * @param outline the outline of the document, with the resources a person chose
     * @param choices the id and the topic
     * @return the draft
     * @throws NullPointerException     if the outline or the choices are {@code null}
     * @throws IllegalArgumentException if the outline has no resource, or the id is not a name of the language
     */
    public static Draft draft(ApiOutline outline, DraftChoices choices) {
        Objects.requireNonNull(outline, "outline");
        Objects.requireNonNull(choices, "choices");
        if (outline.resources().isEmpty()) {
            throw new IllegalArgumentException("an outline without a resource drafts nothing");
        }
        if (!NAME.matcher(choices.id()).matches()) {
            throw new IllegalArgumentException("the id is not a name of the language");
        }
        return new Drafting(outline, choices).draft();
    }

    // one draft: the model as it is built, its notes and its warnings
    private static final class Drafting {

        private final ApiOutline outline;
        private final DraftChoices choices;
        private final Map<String, Value> parameters = new LinkedHashMap<>();
        // the names a parameter of the draft never takes: the key of an item and the settings of a task, which the
        // checks of the model reserve, and the paging values of the feeds drafted so far, which no parameter may
        // shadow
        private final Set<String> notParameters = new HashSet<>(List.of("key", "limit", "read-ahead", "debug",
                "previous"));
        private final Map<String, List<Value>> sourceHeaders = new LinkedHashMap<>();
        private final List<Login> logins = new ArrayList<>();
        private final Map<String, Function> functions = new LinkedHashMap<>();
        private final List<Diagnostic> warnings = new ArrayList<>();
        private final Map<Place, List<String>> notes = new LinkedHashMap<>();
        // the logins the draft writes, by the outline's name: the id of an oauth login, or "" for one of the source
        private final Map<String, String> writtenLogins = new LinkedHashMap<>();
        // the parameters of the paths, by the document's name: the draft's parameter each is
        private final Map<String, String> pathParameters = new LinkedHashMap<>();
        private String certificate;
        private String origin;
        private String servicePath;

        Drafting(ApiOutline outline, DraftChoices choices) {
            this.outline = outline;
            this.choices = choices;
        }

        Draft draft() {
            service();
            outline.variables().forEach(this::variable);
            loginsOf();
            outline.resources().forEach(this::resource);
            if (functions.isEmpty()) {
                throw new IllegalArgumentException("no resource of the outline can be written");
            }
            String start = functions.keySet().iterator().next();
            Map<String, FeatureVersion> uses = new LinkedHashMap<>();
            uses.put("api", FeatureVersion.of(1));
            if (!logins.isEmpty()) {
                uses.put("auth", FeatureVersion.of(1));
            }
            uses.put(JQ, FeatureVersion.of(1));
            String topic = choices.topic() == null ? choices.id().toLowerCase(Locale.ROOT) : choices.topic();
            if (choices.topic() == null) {
                note(Place.topic(), 2, "The topic is the id in lower case; specify another when you draft (--topic).");
            }
            specificationNotes();
            Specification specification = new Specification(choices.id(), "Draft: " + names() + " of "
                    + outline.title(), uses, new Template(topic), parameters,
                    new Source(new Template(origin), sourceHeaders, certificate, null, List.of(), null), logins,
                    functions, start);
            return new Draft(specification, new PrintNotes(notes), warnings);
        }

        // ---- the service

        private void service() {
            Matcher url = outline.serviceRoot() == null ? null : URL.matcher(outline.serviceRoot());
            if (url != null && url.matches() && !url.group(1).contains("${")) {
                origin = braces(url.group(1));
                String path = url.group(2) == null ? "" : url.group(2);
                servicePath = braces(path.endsWith("/") ? path.substring(0, path.length() - 1) : path);
                return;
            }
            parameters.put("service", new Template(NO_SERVICE_ROOT));
            origin = "${service}";
            servicePath = "";
            note(Place.parameter("service"), 2, (outline.serviceRoot() == null ? "The document does not specify"
                    + " the service URL" : "The service's root is not an absolute URL dc can write")
                    + ": set the root here, or specify it when you draft (--service). " + NO_SERVICE_ROOT + " is a"
                    + " name that never resolves (RFC 2606). Each path below is written after the root; when the"
                    + " service's links are paths from its origin, make the source the origin and write the"
                    + " root's path in front of each start.");
            warn(DraftCodes.NO_SERVICE, null, "parameters", "the document does not specify the service URL: the"
                    + " parameter service is " + NO_SERVICE_ROOT);
        }

        // each server variable of the URL, a name in braces, becomes a placeholder of the draft's parameter of that
        // name
        private String braces(String text) {
            Matcher parameter = PATH_PARAMETER.matcher(text);
            StringBuilder written = new StringBuilder();
            while (parameter.find()) {
                parameter.appendReplacement(written, Matcher.quoteReplacement("${" + name(parameter.group(1),
                        "the variable " + parameter.group(1)) + "}"));
            }
            parameter.appendTail(written);
            return written.toString();
        }

        private void variable(ApiOutline.ServerVariable variable) {
            String name = name(variable.name(), "the variable " + variable.name());
            parameters.putIfAbsent(name, new Template(plain(variable.defaultValue())));
            note(Place.parameter(name), 2, "A variable of the service's URL" + (variable.values().isEmpty() ? ""
                    : ", one of " + listed(variable.values())) + ".");
        }

        // ---- the logins

        private void loginsOf() {
            boolean runs = false;
            for (LoginOption option : outline.logins()) {
                runs |= login(option);
            }
            if (outline.logins().isEmpty()) {
                note(Place.source(), 2, "The document declares no security scheme: this draft has no login, and"
                        + " its requests are sent without one. Write one (auth.md) and bind its credentials.");
                warn(DraftCodes.NO_LOGIN, null, "logins", "the document declares no login");
            } else if (!runs) {
                warn(DraftCodes.NO_LOGIN, null, "logins", "the document declares no login dc runs as written");
            }
            note(Place.source(), 2, "The document declares no limits or costs: write the source's (api.md, Limits).");
        }

        // whether dc runs the login as the draft writes it
        private boolean login(LoginOption option) {
            return switch (option) {
                case LoginOption.ClientCredentials credentials -> clientCredentials(credentials);
                case LoginOption.PersonLogin person -> {
                    note(Place.source(), 2, "Security scheme " + option.name() + ": OAuth 2.0 by " + person.grant()
                            + ", where a person signs in. dc runs it only as a journey (journey.md), and never the"
                            + " password grant (OAuth 2.1 has none). This draft does not write it.");
                    warn(DraftCodes.LOGIN_NOT_WRITTEN, null, "logins", "the login " + option.name() + " needs a"
                            + " person");
                    yield false;
                }
                case LoginOption.ApiKey key -> apiKey(key);
                case LoginOption.HttpAuth http -> httpAuth(http);
                case LoginOption.MutualTls(String name) -> {
                    certificate = name;
                    note(Place.source(), 2, "Security scheme " + name + ": a client certificate. Name the"
                            + " certificate bundle (data.collector.ssl-bundle.*) on the source's certificate line.");
                    writtenLogins.put(name, "");
                    yield true;
                }
            };
        }

        private boolean clientCredentials(LoginOption.ClientCredentials credentials) {
            String id = unique(name(credentials.name(), "the login " + credentials.name()),
                    logins.stream().map(Login::id).toList());
            String secret = id + "-client-secret";
            boolean issued = credentials.issuer() != null && !credentials.issuer().contains("${");
            Value scope = credentials.scopes().isEmpty() ? null
                    : new Template(plain(String.join(" ", credentials.scopes())));
            logins.add(new OAuthLogin(id, new Template(issued ? credentials.issuer() : NO_ISSUER),
                    new Setting(id + ".clientId"), new ClientProof(ClientProof.Kind.SECRET, secret),
                    OAuthGrant.CLIENT_CREDENTIALS, null, null, null, scope, null, List.of(), Map.of(),
                    Audience.ISSUER, null, null, List.of()));
            Place place = Place.login(id);
            note(place, 2, "Security scheme " + credentials.name() + ": OAuth 2.0's client credentials. Its client"
                    + " id is the setting " + id + ".clientId and its secret the secret " + secret + ": names,"
                    + " never values. Bind the secret to the issuer (data.collector.credentials." + secret
                    + ".issuers) before a run.");
            if (!issued) {
                note(place, 2, "The document declares " + (credentials.tokenUrl() == null ? "no issuer"
                        : "only the token URL " + credentials.tokenUrl()) + ": dc reads the issuer's metadata (RFC"
                        + " 8414). Write the issuer here; " + NO_ISSUER + " never resolves.");
                warn(DraftCodes.NO_ISSUER, StepAddress.login(id), "issuer", "the document declares no issuer for the"
                        + " login " + id);
            }
            writtenLogins.put(credentials.name(), id);
            return true;
        }

        private boolean apiKey(LoginOption.ApiKey key) {
            if (!"header".equals(key.in())) {
                note(Place.source(), 2, "Security scheme " + key.name() + ": a key in the " + key.in() + " "
                        + key.keyName() + ". dc sends a secret in a header; a key in a URL is seen by every"
                        + " server and log on its way. This draft does not write it.");
                warn(DraftCodes.LOGIN_NOT_WRITTEN, null, "logins", "the login " + key.name() + " is a key in the "
                        + key.in());
                return false;
            }
            String parameter = secretParameter(key.name());
            sourceHeaders.computeIfAbsent(key.keyName(), _ -> new ArrayList<>())
                    .add(new Template("${" + parameter + "}"));
            note(Place.source(), 2, "Security scheme " + key.name() + ": the key in the header " + key.keyName()
                    + ", from the secret " + parameter + ". Bind it to the source's origin"
                    + " (data.collector.credentials." + parameter + ".origins).");
            writtenLogins.put(key.name(), "");
            return true;
        }

        private boolean httpAuth(LoginOption.HttpAuth http) {
            String scheme = http.scheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("bearer") && !scheme.equals("basic")) {
                note(Place.source(), 2, "Security scheme " + http.name() + ": HTTP " + http.scheme() + ", which"
                        + " this draft does not write.");
                warn(DraftCodes.LOGIN_NOT_WRITTEN, null, "logins", "the login " + http.name() + " is HTTP "
                        + http.scheme());
                return false;
            }
            String parameter = secretParameter(http.name());
            String prefix = scheme.equals("bearer") ? "Bearer " : "Basic ";
            sourceHeaders.computeIfAbsent("Authorization", _ -> new ArrayList<>())
                    .add(new Template(prefix + "${" + parameter + "}"));
            note(Place.source(), 2, "Security scheme " + http.name() + ": HTTP " + scheme + ", from the secret "
                    + parameter + (scheme.equals("basic") ? ", which contains the user and password as Basic encodes"
                    + " them" : "") + ". Bind it to the source's origin (data.collector.credentials." + parameter
                    + ".origins).");
            writtenLogins.put(http.name(), "");
            return true;
        }

        // a parameter that reads a secret of its name
        private String secretParameter(String scheme) {
            String named = name(scheme, "the login " + scheme);
            String parameter = unique(named, takenByParameters());
            if (!parameter.equals(named)) {
                note(Place.specification(), 0, "The secret of the login " + scheme + " would be named " + named
                        + ", which the draft or a task already uses: the draft names it " + parameter + ".");
                warn(DraftCodes.RENAMED, null, "parameters", "the secret of the login " + scheme + " is named "
                        + parameter);
            }
            parameters.put(parameter, new Secret(parameter));
            return parameter;
        }

        // ---- the resources

        // what every function of a resource is written with: its id and address, its login or null, the resource,
        // its items step, the item's name and the lines of its note
        private record Listing(String id, StepAddress at, String login, Resource resource, List<Step> steps,
                               String item, List<String> lines) {
        }

        private void resource(Resource resource) {
            String id = unique(name(resource.name(), "the resource " + resource.name()), functions.keySet());
            StepAddress at = StepAddress.of(id);
            List<String> lines = new ArrayList<>();
            lines.add(resource.name() + ": " + resource.path() + ".");
            String path = path(resource, resource.path());
            if (path == null) {
                return;
            }
            ItemShape items = resource.items();
            String item = name(items.name(), "the item " + items.name());
            Changes changes = resource.changes();
            Paging paging = resource.paging();
            if (changes instanceof Changes.DeltaLink && !(paging instanceof Paging.NextLink)) {
                lines.add("The last page gives a delta link, but the pages do not follow by a link it could"
                        + " replace, so this draft does not use it.");
                warn(DraftCodes.NO_DELTA, at, null, "the delta link of " + id + " is not used");
                changes = new Changes.NoChanges();
            }
            String start = changes instanceof Changes.DeltaLink delta ? path(resource, delta.path()) : path;
            if (start == null) {
                return;
            }
            Listing listing = new Listing(id, at, login(resource, lines), resource,
                    List.of(items(items, item, changes, at.step("steps", 0))), item, lines);
            Function function = switch (paging) {
                case Paging.NextLink(List<String> field, Found how) -> {
                    lines.add("Paged by " + field(field) + ", " + found(how) + ": each page returns the next page's"
                            + " URL, and the last none.");
                    yield linked(listing, sized(start, resource), jqQuery(jq(field)), changes);
                }
                case Paging.Cursor(String parameter, List<String> field, Found how) -> {
                    lines.add("Paged by the cursor " + field(field) + ", " + found(how) + ", which the parameter "
                            + parameter + " requests the next page with.");
                    String base = sized(start, resource);
                    String f = jq(field);
                    // the path's parameters reach the query as bindings, since a query's text is no template
                    Map<String, String> bindings = new LinkedHashMap<>();
                    String link = jqText(base + (base.contains("?") ? "&" : "?") + parameter + "=", bindings);
                    yield linked(listing, base, new LanguageQuery(JQ, "if " + f + " then " + link + " + (" + f
                            + " | @uri) else null end", null, bindings), changes);
                }
                case Paging.Offset(String parameter, Found how) -> counted(listing, start, parameter, "offset", 0,
                        step(resource, at), "Paged by the offset " + parameter + ", " + found(how) + "; the feed"
                                + " ends at a page with no " + item + ".");
                case Paging.PageNumber(String parameter, long first, Found how) -> counted(listing, start,
                        parameter, "page", first, 1, "Paged by the page number " + parameter + ", " + found(how)
                                + ", from " + first + "; the feed ends at a page with no " + item + ".");
                case Paging.LinkHeader _ -> {
                    lines.add("The service paginates by its Link header (RFC 8288), which api does not support yet:"
                            + " this draft requests only the first page.");
                    warn(DraftCodes.LINK_HEADER, at, null, id + " paginates by its Link header");
                    yield get(listing, sized(start, resource));
                }
                case Paging.NoPaging _ -> {
                    lines.add("No paging was found: this draft sends one request. If the service paginates, declare "
                            + "how.");
                    warn(DraftCodes.NO_PAGING, at, null, "no paging of " + id);
                    yield get(listing, sized(start, resource));
                }
            };
            if (changes instanceof Changes.NoChanges) {
                lines.add(function instanceof Feed ? "Changes: the document declares no way to request what changed. A"
                        + " later run requests the feed's last page again and writes what it gained: a change on an"
                        + " earlier page is not seen. Carry a value to list every " + item + " in each pass (api.md,"
                        + " carry)." : "Changes: the document declares no way to request what changed. A later run"
                        + " lists it again and writes what it has not written.");
            }
            lines.addAll(resource.notes());
            if (!resource.unset().isEmpty()) {
                lines.add("Not set: " + options(resource.unset()) + ".");
            }
            if (!resource.expandable().isEmpty()) {
                lines.add("Not expanded: " + listed(resource.expandable()) + ".");
            }
            functions.put(id, function);
            note(Place.at(at), 2, lines.toArray(String[]::new));
        }

        // the path from the origin, with each parameter of the path a parameter of the draft; null when it cannot be
        // written
        private String path(Resource resource, String path) {
            if (path.contains("${")) {
                note(Place.source(), 2, "The path of " + resource.name() + " cannot be written: it holds ${.");
                warn(DraftCodes.RENAMED, null, "functions", "the path of " + resource.name() + " is left out");
                return null;
            }
            Matcher parameter = PATH_PARAMETER.matcher(path);
            StringBuilder written = new StringBuilder(servicePath);
            while (parameter.find()) {
                parameter.appendReplacement(written, Matcher.quoteReplacement("${" + pathParameter(resource,
                        parameter.group(1)) + "}"));
            }
            parameter.appendTail(written);
            return written.toString();
        }

        // the draft's parameter of a parameter of a path: the one the same name of the document has already, or a
        // new one; a path never reads a parameter the draft made for something else (a secret, the service, a
        // variable of its URL, a parameter of another name of the document), since a task would then send its value
        // in the path
        private String pathParameter(Resource resource, String parameter) {
            String made = pathParameters.get(parameter);
            if (made != null) {
                return made;
            }
            String named = name(parameter, "the parameter " + parameter);
            String name = unique(named, takenByParameters());
            if (!name.equals(named)) {
                note(Place.specification(), 0, "The parameter " + parameter + " of the path of " + resource.name()
                        + " would be " + named + ", which the draft or a task already uses: the draft names it " + name
                        + ".");
                warn(DraftCodes.RENAMED, null, "parameters", "the parameter " + parameter + " of the path of "
                        + resource.name() + " is named " + name);
            }
            pathParameters.put(parameter, name);
            parameters.put(name, new Template(name));
            note(Place.parameter(name), 2, "A parameter of the path of " + resource.name() + ": a task gives it"
                    + " (PUT /tasks?" + name + "=...).");
            return name;
        }

        // the path with the page size the document gives
        private static String sized(String path, Resource resource) {
            if (resource.pageSize() == null) {
                return path;
            }
            return path + (path.contains("?") ? "&" : "?") + resource.pageSize().parameter() + "="
                    + resource.pageSize().most();
        }

        private long step(Resource resource, StepAddress at) {
            if (resource.pageSize() != null) {
                return resource.pageSize().most();
            }
            warn(DraftCodes.NO_PAGE_SIZE, at, "next", "no page size of " + at);
            return GUESSED_STEP;
        }

        // the login a resource's requests use: the first of the document's that the draft writes as a login
        private String login(Resource resource, List<String> lines) {
            List<String> oauth = resource.logins().stream()
                    .filter(name -> writtenLogins.containsKey(name) && !writtenLogins.get(name).isEmpty())
                    .toList();
            if (oauth.size() > 1) {
                lines.add("The document lets it use more logins: " + listed(oauth.subList(1, oauth.size()))
                        + ". This draft uses the first.");
            }
            return oauth.isEmpty() ? null : writtenLogins.get(oauth.getFirst());
        }

        // a feed paged by a link: the start is the first page's URL, the next the link a page gives
        private Feed linked(Listing listing, String start, LanguageQuery next, Changes changes) {
            StepAddress at = listing.at();
            List<String> lines = listing.lines();
            String link = unique("link", parameters.keySet());
            notParameters.add(link);
            Map<String, List<Value>> headers = new LinkedHashMap<>();
            List<Carry> carry = List.of();
            Restart restart = null;
            if (changes instanceof Changes.DeltaLink delta) {
                carry = List.of(new Carry(link, new CarryQuery(jqQuery(jq(delta.field())))));
                // OData Version 4.01, Part 1: Protocol, 11.3.2 Using Delta Links: "If the delta link is no longer
                // valid, the service responds with 410 Gone, and SHOULD include the URL for refetching the entire
                // set in the Location header of the response." So a pass from a link the service has forgotten starts
                // the feed over
                restart = new Restart(List.of(GONE));
                if (delta.prefer() != null) {
                    headers.put("Prefer", List.of(new Template(plain(delta.prefer()))));
                    note(Place.at(at.part("headers").key("Prefer").index(0)), 4, "Requests that the service track the"
                            + " changes: its last page then returns a delta link.");
                }
                lines.add("Changes: the last page returns " + field(delta.field()) + ", " + found(delta.found())
                        + ", which the pass carries; the next pass requests from it what changed since.");
                note(Place.at(at.part("restart")), 4, "A delta link the service no longer has returns 410 Gone:"
                        + " the feed then lists from its start.");
            }
            return new Feed(listing.id(), List.of(), new Template("${" + link + "}"), listing.login(), null, null,
                    headers, null, List.of(), Start.of(link, new Template(start)), listing.steps(),
                    new Next(link, next), null, carry, restart);
        }

        // a feed paged by a number in its URL, from a first value by a step
        private Feed counted(Listing listing, String start, String parameter, String value, long first, long step,
                             String paging) {
            Resource resource = listing.resource();
            listing.lines().add(paging);
            String name = unique(value, parameters.keySet());
            notParameters.add(name);
            String url = start + (start.contains("?") ? "&" : "?") + parameter + "=${" + name + "}";
            if (resource.pageSize() != null && !resource.pageSize().parameter().equals(parameter)) {
                url = url + "&" + resource.pageSize().parameter() + "=" + resource.pageSize().most();
            }
            if (step == GUESSED_STEP && resource.pageSize() == null) {
                note(Place.at(listing.at().part("next")), 4, "The document declares no page size: the step of 100 is a"
                        + " guess.");
            }
            return new Feed(listing.id(), List.of(), new Template(url), listing.login(), null, null, Map.of(), null,
                    List.of(), Start.of(name, new Literal(first)), listing.steps(),
                    new Next(name, new Reference(name), step), null, List.of(), null);
        }

        private static Request get(Listing listing, String path) {
            return new Request(listing.id(), List.of(), Method.GET, new Template(path), listing.login(), null, null,
                    Map.of(), null, null, List.of(), listing.steps());
        }

        // the items step: split, key and version, stored by the item's name
        private Items items(ItemShape shape, String item, Changes changes, StepAddress at) {
            List<String> lines = new ArrayList<>();
            String split = shape.split().isEmpty() ? ".[]" : jq(shape.split()) + "[]";
            List<List<String>> key = shape.key();
            if (key.isEmpty()) {
                key = List.of(List.of("id"));
                lines.add("The document declares no key of " + item + ": id is a guess. Write the field that"
                        + " identifies one.");
                warn(DraftCodes.NO_KEY, at, "key", "no key of " + item);
            } else {
                lines.add("The key is " + fields(key) + ", " + found(shape.keyFound()) + ".");
            }
            String keyQuery;
            if (shape.version() != null) {
                keyQuery = parts(key) + " + \"@\" + (" + jq(shape.version()) + " // \"deleted\" | tostring)";
                lines.add(field(shape.version()) + ", " + found(shape.versionFound()) + ", makes each version its own "
                        + "position; a removed "
                        + item + ", which has none, is written once.");
            } else {
                keyQuery = key.size() == 1 ? jq(key.getFirst()) : parts(key);
                lines.add(item + " has no version: with the key alone each " + item + " is written once, and a change"
                        + " a later pass lists is never written. Add a value that changes with each change.");
                warn(DraftCodes.NO_VERSION, at, "key", item + " has no version");
            }
            if (changes instanceof Changes.DeltaLink && shape.removed() != null) {
                lines.add("Deletions: a removed " + item + " is returned with " + field(shape.removed()) + ".");
            }
            note(Place.at(at), 4, lines.toArray(String[]::new));
            return new Items(jqQuery(split), jqQuery(keyQuery), Map.of(), List.of(new StoreStep(new Template(item),
                    Map.of())));
        }

        // ---- the notes

        private void specificationNotes() {
            List<String> paths = outline.resources().stream().map(Resource::path).toList();
            note(Place.specification(), 0, "A draft by dc from " + outline.format() + " document (" + outline.title()
                    + "), for " + listed(paths) + ". It is for a person to review before it runs. Each comment states"
                    + " what the document does not: act on it, then delete it.");
            outline.notes().forEach(line -> note(Place.specification(), 0, line));
        }

        private String names() {
            List<String> names = outline.resources().stream().map(Resource::name).toList();
            return String.join(", ", names);
        }

        // the lines of a note, each wrapped to the width at its indent
        private void note(Place place, int indent, String... texts) {
            List<String> lines = notes.computeIfAbsent(place, _ -> new ArrayList<>());
            for (String text : texts) {
                lines.addAll(wrapped(PrintNotes.written(text), WIDTH - indent));
            }
        }

        private void warn(String code, StepAddress at, String field, String message) {
            warnings.add(Diagnostic.warning(code, at, field, message));
        }

        // a name of the language for a name of the document; a note and a warning when it is not one
        private String name(String text, String what) {
            if (NAME.matcher(text).matches()) {
                return text;
            }
            String written = text.replaceAll("[^\\w-]", "-");
            if (written.isEmpty() || !Character.isLetter(written.charAt(0)) && written.charAt(0) != '_') {
                written = "x" + written;
            }
            note(Place.specification(), 0, what + " is not a name of the language: the draft names it " + written
                    + ".");
            warn(DraftCodes.RENAMED, null, null, what + " is named " + written);
            return written;
        }

        // the names a new parameter of the draft may not take
        private Set<String> takenByParameters() {
            Set<String> taken = new HashSet<>(parameters.keySet());
            taken.addAll(notParameters);
            return taken;
        }

        private static String unique(String name, Collection<String> taken) {
            Set<String> names = new HashSet<>(taken);
            String unique = name;
            for (int n = 2; names.contains(unique); n++) {
                unique = name + "-" + n;
            }
            return unique;
        }

        // ---- the queries and the texts

        // a text with placeholders as a jq expression of strings: each ${name} is $name, bound to the name, which a
        // jq variable may hold only as letters, digits and _
        private static String jqText(String text, Map<String, String> bindings) {
            Matcher placeholder = PLACEHOLDER.matcher(text);
            List<String> parts = new ArrayList<>();
            int from = 0;
            while (placeholder.find()) {
                if (placeholder.start() > from) {
                    parts.add(jqString(text.substring(from, placeholder.start())));
                }
                String variable = jqVariable(placeholder.group(1), bindings);
                bindings.put(variable, placeholder.group(1));
                parts.add("($" + variable + " | tostring)");
                from = placeholder.end();
            }
            if (from < text.length() || parts.isEmpty()) {
                parts.add(jqString(text.substring(from)));
            }
            return String.join(" + ", parts);
        }

        // the jq variable of a name: the name bound already, or the name with _ for what jq cannot read, made unique
        private static String jqVariable(String name, Map<String, String> bindings) {
            for (Map.Entry<String, String> binding : bindings.entrySet()) {
                if (binding.getValue().equals(name)) {
                    return binding.getKey();
                }
            }
            String variable = name.replaceAll("\\W", "_");
            return unique(Character.isDigit(variable.charAt(0)) ? "_" + variable : variable, bindings.keySet());
        }

        private static LanguageQuery jqQuery(String text) {
            return new LanguageQuery(JQ, text, null, Map.of());
        }

        // a field as a jq path: .name, or ."name" for one that is not a plain name
        private static String jq(List<String> field) {
            StringBuilder path = new StringBuilder();
            for (String name : field) {
                path.append('.').append(JQ_NAME.matcher(name).matches() ? name : jqString(name));
            }
            return path.toString();
        }

        // a jq string; a quote of the raw literal the query is written in is written as its escape
        private static String jqString(String text) {
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\u0027") + "\"";
        }

        // the fields of a key joined by /, each as text
        private static String parts(List<List<String>> key) {
            List<String> parts = new ArrayList<>(key.size());
            for (List<String> field : key) {
                parts.add("(" + jq(field) + " | tostring)");
            }
            return String.join(" + \"/\" + ", parts);
        }

        // a text with no placeholder, for a template: a ${ is written as $ { would not be read back
        private static String plain(String text) {
            return text.replace("${", "$ {");
        }

        private static String field(List<String> field) {
            return String.join(".", field);
        }

        private static String fields(List<List<String>> fields) {
            return String.join(" and ", fields.stream().map(Drafting::field).toList());
        }

        private static String found(Found found) {
            return found == Found.DECLARED ? "as the document declares" : "chosen by its name";
        }

        private static String options(List<ApiOutline.QueryOption> options) {
            List<String> written = new ArrayList<>();
            for (ApiOutline.QueryOption option : options) {
                written.add(option.name() + (option.values().isEmpty() ? "" : " (" + String.join(", ",
                        option.values().subList(0, Math.min(option.values().size(), MOST_LISTED))) + ")")
                        + (option.required() ? ", required" : ""));
            }
            return listed(written);
        }

        // at most 20, then "and n more"
        private static String listed(List<String> names) {
            if (names.size() <= MOST_LISTED) {
                return String.join(", ", names);
            }
            return String.join(", ", names.subList(0, MOST_LISTED)) + " and " + (names.size() - MOST_LISTED)
                    + " more";
        }

        // a text in lines of at most the width, broken at spaces; a word longer than the width is a line of its own
        private static List<String> wrapped(String text, int width) {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            for (String word : text.split(" ")) {
                if (word.isEmpty()) {
                    continue;
                }
                if (!line.isEmpty() && line.length() + 1 + word.length() > width) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                if (!line.isEmpty()) {
                    line.append(' ');
                }
                line.append(word);
            }
            if (!line.isEmpty()) {
                lines.add(line.toString());
            }
            return lines;
        }
    }
}
