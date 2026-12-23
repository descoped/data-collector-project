package io.descoped.dc.apidoc.odata;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.apidoc.odata.Csdl.Annotation;
import io.descoped.dc.apidoc.odata.Csdl.BoundFunction;
import io.descoped.dc.apidoc.odata.Csdl.Coll;
import io.descoped.dc.apidoc.odata.Csdl.EntityType;
import io.descoped.dc.apidoc.odata.Csdl.Rec;
import io.descoped.dc.apidoc.odata.Csdl.Text;
import io.descoped.dc.apidoc.odata.Csdl.TypeRef;
import io.descoped.dc.apidoc.odata.Csdl.Value;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The outline of the resources a person names in a CSDL document: each path resolved segment by segment, its items,
 * paging and changes, the navigation properties it could expand, and the logins of the container's
 * {@code Authorization.SecuritySchemes}.
 */
final class Outlines {

    private static final String DELTA = "delta";
    private static final String TRACK_CHANGES = "odata.track-changes";
    private static final Pattern PARAMETER = Pattern.compile("\\{([^{}]+)}");
    private static final String VALUE = "value";

    private final Csdl csdl;
    private final boolean v401;

    Outlines(Csdl csdl) {
        this.csdl = csdl;
        this.v401 = "4.01".equals(csdl.version);
    }

    // where a path is as its segments are resolved
    private record At(EntityType type, boolean collection, String set, String name, boolean delta) {
    }

    Resource resource(String path) throws ApiDocumentException {
        if (!path.startsWith("/") || path.length() == 1) {
            throw new ApiDocumentException("the resource " + path + " is not a path from the service's root, such"
                    + " as /users");
        }
        String[] segments = path.substring(1).split("/");
        List<String> parameters = new ArrayList<>();
        At at = first(path, segments[0]);
        for (int i = 1; i < segments.length; i++) {
            at = next(path, at, segments[i], i + 1, parameters);
        }
        if (!at.collection()) {
            throw new ApiDocumentException("the resource " + path + " ends at one entity, not at a collection: a"
                    + " draft lists the items of a collection");
        }
        return outline(path, at, parameters);
    }

    private At first(String path, String segment) throws ApiDocumentException {
        Csdl.EntitySet set = csdl.sets.get(segment);
        if (set != null) {
            return new At(type(path, set.type(), 1), true, set.name(), set.name(), false);
        }
        Csdl.Singleton singleton = csdl.singletons.get(segment);
        if (singleton != null) {
            return new At(type(path, singleton.type(), 1), false, null, singleton.name(), false);
        }
        throw new ApiDocumentException("the resource " + path + " does not start with an entity set or a singleton"
                + " of the document's entity container");
    }

    private At next(String path, At at, String segment, int number, List<String> parameters)
            throws ApiDocumentException {
        if (at.delta()) {
            throw new ApiDocumentException("segment " + number + " of the resource " + path + " follows a function");
        }
        Matcher parameter = PARAMETER.matcher(segment);
        if (parameter.matches()) {
            if (!at.collection()) {
                throw new ApiDocumentException("segment " + number + " of the resource " + path + " is a key of"
                        + " something that is not a collection");
            }
            parameters.add(parameter.group(1));
            return new At(at.type(), false, null, at.name(), false);
        }
        BoundFunction function = function(at.type(), at.collection(), segment);
        if (function != null) {
            EntityType returns = type(path, function.returns().name(), number);
            boolean delta = function.name().equals(DELTA) && function.returns().collection()
                    && csdl.hierarchy(at.type().qualified()).stream()
                    .anyMatch(type -> type.qualified().equals(returns.qualified()));
            return new At(returns, function.returns().collection(), null,
                    at.collection() ? at.name() : at.name() + "-" + function.name(), delta);
        }
        if (!at.collection()) {
            for (EntityType type : csdl.hierarchy(at.type().qualified())) {
                TypeRef navigation = type.navigation().get(segment);
                if (navigation != null) {
                    return new At(type(path, navigation.name(), number), navigation.collection(), null, segment,
                            false);
                }
            }
            throw new ApiDocumentException("segment " + number + " of the resource " + path + " is not a navigation"
                    + " property or a bound function of the entity before it");
        }
        // a key as written, such as an id
        return new At(at.type(), false, null, at.name(), false);
    }

    // a function bound to the type or a base type of it, as a collection or not, with no parameter but the binding
    private BoundFunction function(EntityType type, boolean collection, String segment) {
        List<String> bindings = csdl.hierarchy(type.qualified()).stream().map(EntityType::qualified).toList();
        for (BoundFunction function : csdl.functions) {
            if ((function.name().equals(segment) || function.qualified().equals(segment))
                    && function.parameters() == 1 && function.binding().collection() == collection
                    && bindings.contains(function.binding().name())) {
                return function;
            }
        }
        return null;
    }

    /** The function delta bound to a type, as a collection or not, that returns a collection of it, or null. */
    static BoundFunction delta(Csdl csdl, String type, boolean collection) {
        EntityType entity = csdl.types.get(type);
        if (entity == null) {
            return null;
        }
        Set<String> chain = new LinkedHashSet<>();
        csdl.hierarchy(type).forEach(each -> chain.add(each.qualified()));
        for (BoundFunction function : csdl.functions) {
            if (function.name().equals(DELTA) && function.parameters() == 1
                    && function.binding().collection() == collection && chain.contains(function.binding().name())
                    && function.returns().collection() && chain.contains(function.returns().name())) {
                return function;
            }
        }
        return null;
    }

    private EntityType type(String path, String type, int number) throws ApiDocumentException {
        EntityType entity = csdl.types.get(type);
        if (entity == null) {
            throw new ApiDocumentException("segment " + number + " of the resource " + path + " is of a type that is"
                    + " not an entity type of the document");
        }
        return entity;
    }

    // the version of an item and how it is known, or neither
    private record Version(List<String> field, Found found) {
        static final Version NONE = new Version(null, null);
    }

    // the changes of a resource and the field that marks a removed item, or null
    private record Tracking(Changes changes, List<String> removed) {
    }

    private Resource outline(String path, At at, List<String> parameters) {
        List<EntityType> hierarchy = csdl.hierarchy(at.type().qualified());
        List<String> notes = new ArrayList<>();
        String type = at.type().qualified();
        notes.add("Its items are of the type " + type + (at.set() == null ? "." : ", of the entity set " + at.set()
                + "."));
        Version version = version(at, hierarchy);
        Tracking tracking = tracking(path, at, notes);
        notes.add("$select is not set: without it a service returns all of " + at.type().name() + "'s structural"
                + " properties or a default set of them, as it chooses. Name what to store with $select.");
        notes.add("The service chooses the page size; Prefer: odata.maxpagesize=n requests one.");
        ItemShape items = new ItemShape(at.type().name(), List.of(VALUE), key(hierarchy), Found.DECLARED,
                version.field(), version.found(), tracking.removed());
        Paging paging = new Paging.NextLink(List.of(v401 ? "@nextLink" : "@odata.nextLink"), Found.DECLARED);
        return new Resource(at.name(), path, parameters, items, paging, null, tracking.changes(), List.of(),
                expandable(hierarchy, at.set()), schemeNames(), notes);
    }

    // the key of the type or of the nearest base type that has one
    private static List<List<String>> key(List<EntityType> hierarchy) {
        for (EntityType each : hierarchy) {
            if (!each.key().isEmpty()) {
                return each.key();
            }
        }
        return List.of();
    }

    // the version the entity set's OptimisticConcurrency declares, or a property whose name suggests one
    private Version version(At at, List<EntityType> hierarchy) {
        Annotation concurrency = at.set() == null ? null
                : csdl.annotation(csdl.setTarget(at.set()), Csdl.CORE + ".OptimisticConcurrency");
        if (concurrency != null && concurrency.value() instanceof Coll(var paths) && !paths.isEmpty()
                && paths.getFirst() instanceof Text(var first) && !first.isBlank()) {
            return new Version(List.of(first.split("/")), Found.DECLARED);
        }
        List<String> named = byName(hierarchy);
        return named.isEmpty() ? Version.NONE : new Version(named, Found.BY_NAME);
    }

    // how the resource gives its changes, with the notes on its changes and its order
    private Tracking tracking(String path, At at, List<String> notes) {
        List<String> deltaLink = List.of(v401 ? "@deltaLink" : "@odata.deltaLink");
        if (at.delta()) {
            notes.add("The function delta, bound to what is before it and returning a collection of "
                    + at.type().qualified() + ", is read as change tracking: the service's convention, not an"
                    + " annotation of OData.");
            notes.add("Order: a delta has no order.");
            return new Tracking(new Changes.DeltaLink(deltaLink, null, path, Found.BY_NAME), List.of("@removed"));
        }
        if (at.set() != null && tracked(at.set())) {
            if (!v401) {
                notes.add("Deletions: OData 4.0 returns a removed entity as an object whose @odata.context ends in"
                        + " $deletedEntity and whose id is its entity-id, not its key: write how the key is read "
                                + "from it.");
            }
            notes.add("Order: a delta has no order.");
            return new Tracking(new Changes.DeltaLink(deltaLink, TRACK_CHANGES, path, Found.DECLARED),
                    v401 ? List.of("@removed") : null);
        }
        if (at.collection() && delta(csdl, at.type().qualified(), true) != null && at.set() != null) {
            notes.add("The service has a function delta bound to this collection: draft " + path + "/delta for"
                    + " its changes.");
        }
        notes.add("Order: OData does not order pages without $orderby, which this draft does not set.");
        return new Tracking(new Changes.NoChanges(), null);
    }

    // a property eTag or etag of a string, which a name suggests changes with each change; empty when there is none
    private static List<String> byName(List<EntityType> hierarchy) {
        for (EntityType type : hierarchy) {
            for (Map.Entry<String, String> property : type.properties().entrySet()) {
                if ((property.getKey().equals("eTag") || property.getKey().equals("etag"))
                        && property.getValue().equals("Edm.String")) {
                    return List.of(property.getKey());
                }
            }
        }
        return List.of();
    }

    private boolean tracked(String set) {
        Annotation tracking = csdl.annotation(csdl.setTarget(set), Csdl.CAPABILITIES + ".ChangeTracking");
        if (tracking == null) {
            return false;
        }
        // ChangeTracking's Supported defaults to true
        return !(tracking.value() instanceof Rec(_, var properties)
                && properties.get("Supported") instanceof Text(var supported) && supported.equals("false"));
    }

    // the navigation properties of the type and its base types, but those the entity set says cannot be expanded
    private List<String> expandable(List<EntityType> hierarchy, String set) {
        Set<String> names = new LinkedHashSet<>();
        hierarchy.forEach(type -> names.addAll(type.navigation().keySet()));
        Annotation restrictions = set == null ? null
                : csdl.annotation(csdl.setTarget(set), Csdl.CAPABILITIES + ".ExpandRestrictions");
        if (restrictions != null && restrictions.value() instanceof Rec(_, var properties)) {
            if (properties.get("Expandable") instanceof Text(var expandable) && expandable.equals("false")) {
                return List.of();
            }
            if (properties.get("NonExpandableProperties") instanceof Coll(var paths)) {
                paths.forEach(path -> {
                    if (path instanceof Text(var name)) {
                        names.remove(name);
                    }
                });
            }
        }
        // a name too long for a draft is left out of the list
        return names.stream().filter(name -> name.length() <= 80).toList();
    }

    // ---- the logins

    // the authorizations the container's security schemes name, in their order
    private List<String> schemeNames() {
        List<String> names = new ArrayList<>();
        Annotation schemes = csdl.annotation(csdl.containerTarget(), Csdl.AUTHORIZATION + ".SecuritySchemes");
        if (schemes != null && schemes.value() instanceof Coll(var values)) {
            for (Value value : values) {
                if (value instanceof Rec(_, var properties)
                        && properties.get("Authorization") instanceof Text(var name) && !name.isBlank()
                        && !names.contains(name)) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    // the scopes a security scheme requires of an authorization
    private List<String> requiredScopes(String authorization) {
        Annotation schemes = csdl.annotation(csdl.containerTarget(), Csdl.AUTHORIZATION + ".SecuritySchemes");
        List<String> scopes = new ArrayList<>();
        if (schemes != null && schemes.value() instanceof Coll(var values)) {
            for (Value value : values) {
                if (value instanceof Rec(_, var properties)
                        && properties.get("Authorization") instanceof Text(var name) && name.equals(authorization)
                        && properties.get("RequiredScopes") instanceof Coll(var required)) {
                    required.forEach(scope -> {
                        if (scope instanceof Text(var text) && !text.isBlank()) {
                            scopes.add(text);
                        }
                    });
                }
            }
        }
        return scopes;
    }

    /** The logins of the authorizations the container's security schemes name. */
    List<LoginOption> logins() {
        List<String> named = schemeNames();
        Map<String, LoginOption> logins = new LinkedHashMap<>();
        Annotation authorizations = csdl.annotation(csdl.containerTarget(), Csdl.AUTHORIZATION + ".Authorizations");
        if (authorizations == null || !(authorizations.value() instanceof Coll(var values))) {
            return List.of();
        }
        for (Value value : values) {
            if (value instanceof Rec(var type, var properties) && type != null
                    && properties.get("Name") instanceof Text(var name) && named.contains(name)
                    && !logins.containsKey(name)) {
                LoginOption login = login(type.substring(type.lastIndexOf('.') + 1), name, properties);
                if (login != null) {
                    logins.put(name, login);
                }
            }
        }
        return List.copyOf(logins.values());
    }

    private LoginOption login(String kind, String name, Map<String, Value> properties) {
        return switch (kind) {
            case "OpenIDConnect" -> new LoginOption.ClientCredentials(name, text(properties, "IssuerUrl"), null,
                    requiredScopes(name));
            case "OAuth2ClientCredentials" -> new LoginOption.ClientCredentials(name, null,
                    text(properties, "TokenUrl"), requiredScopes(name));
            case "OAuth2AuthCode" -> new LoginOption.PersonLogin(name, "authorization code");
            case "OAuth2Implicit" -> new LoginOption.PersonLogin(name, "implicit");
            case "OAuth2Password" -> new LoginOption.PersonLogin(name, "password");
            case "ApiKey" -> {
                String location = text(properties, "Location");
                String in = location == null ? "header"
                        : location.substring(location.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
                String keyName = text(properties, "KeyName");
                yield keyName == null ? null : new LoginOption.ApiKey(name, in, keyName);
            }
            case "Http" -> {
                String scheme = text(properties, "Scheme");
                yield scheme == null ? null : new LoginOption.HttpAuth(name, scheme.toLowerCase(Locale.ROOT));
            }
            default -> null;
        };
    }

    private static String text(Map<String, Value> properties, String property) {
        return properties.get(property) instanceof Text(var text) && !text.isBlank() ? text : null;
    }
}
