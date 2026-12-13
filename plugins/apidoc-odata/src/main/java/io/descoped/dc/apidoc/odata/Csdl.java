package io.descoped.dc.apidoc.odata;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.apidoc.odata.XmlTree.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the reader takes of a CSDL XML document (OData Version 4.01, Part 3: CSDL): the version, the entity types with
 * their base types, keys, properties and navigation properties, the bound functions, the entity container with its
 * entity sets and singletons, and the annotations of the vocabularies, each by its target. An alias is resolved to its
 * namespace, so every type and term is known by its namespace and name. An {@code edmx:Reference} gives the aliases
 * of the vocabularies it includes, and is never fetched.
 */
final class Csdl {

    static final String EDMX = "http://docs.oasis-open.org/odata/ns/edmx";
    static final String EDM = "http://docs.oasis-open.org/odata/ns/edm";

    static final String CORE = "Org.OData.Core.V1";
    static final String CAPABILITIES = "Org.OData.Capabilities.V1";
    static final String AUTHORIZATION = "Org.OData.Authorization.V1";

    private static final String NAME = "Name";
    private static final String NAMESPACE = "Namespace";
    private static final String TYPE = "Type";
    private static final String ANNOTATION = "Annotation";
    private static final String COLLECTION = "Collection(";

    final String version;
    final Map<String, EntityType> types = new LinkedHashMap<>();
    final List<BoundFunction> functions = new ArrayList<>();
    final Map<String, EntitySet> sets = new LinkedHashMap<>();
    final Map<String, Singleton> singletons = new LinkedHashMap<>();
    // the annotations of each target, by its full name: "ns.Container/set", "ns.Type", "ns.Container"
    final Map<String, List<Annotation>> annotations = new HashMap<>();
    String containerName;
    String containerNamespace;
    private final Map<String, String> aliases = new HashMap<>();

    /** A type by its namespace and name, and whether it is a collection of it. */
    record TypeRef(String name, boolean collection) {
    }

    record EntityType(String name, String qualified, String baseType, List<List<String>> key,
                      Map<String, String> properties, Map<String, TypeRef> navigation, int line) {
    }

    record BoundFunction(String name, String qualified, TypeRef binding, int parameters, TypeRef returns) {
    }

    record EntitySet(String name, String type, int line) {
    }

    record Singleton(String name, String type) {
    }

    /** An annotation: its term by its namespace and name, and its value. */
    record Annotation(String term, Value value) {
    }

    /** The value of an annotation: a text, a record of values, or a collection of them. */
    sealed interface Value permits Text, Rec, Coll {
    }

    record Text(String text) implements Value {
    }

    record Rec(String type, Map<String, Value> properties) implements Value {
    }

    record Coll(List<Value> values) implements Value {
    }

    private Csdl(String version) {
        this.version = version;
    }

    static Csdl of(Element root) throws ApiDocumentException {
        if (!root.namespace().equals(EDMX) || !root.name().equals("Edmx")) {
            throw new ApiDocumentException(root.at() + ": the root is not an edmx:Edmx of OData's namespace");
        }
        String version = root.attribute("Version");
        if (!"4.0".equals(version) && !"4.01".equals(version)) {
            throw new ApiDocumentException(root.at() + ": the version of the document is not 4.0 or 4.01");
        }
        Csdl csdl = new Csdl(version);
        for (Element reference : root.children(EDMX, "Reference")) {
            for (Element include : reference.children(EDMX, "Include")) {
                csdl.alias(include.attribute(NAMESPACE), include.attribute("Alias"));
            }
        }
        List<Element> schemas = new ArrayList<>();
        for (Element services : root.children(EDMX, "DataServices")) {
            schemas.addAll(services.children(EDM, "Schema"));
        }
        if (schemas.isEmpty()) {
            throw new ApiDocumentException(root.at() + ": the document has no schema");
        }
        for (Element schema : schemas) {
            csdl.alias(schema.attribute(NAMESPACE), schema.attribute("Alias"));
        }
        for (Element schema : schemas) {
            csdl.schema(schema);
        }
        return csdl;
    }

    private void alias(String namespace, String alias) throws ApiDocumentException {
        if (namespace == null) {
            throw new ApiDocumentException("a schema or an include has no namespace");
        }
        if (alias != null) {
            aliases.put(alias, namespace);
        }
    }

    private void schema(Element schema) throws ApiDocumentException {
        String namespace = schema.attribute(NAMESPACE);
        for (Element type : schema.children(EDM, "EntityType")) {
            EntityType entity = entityType(namespace, type);
            types.put(entity.qualified(), entity);
        }
        for (Element function : schema.children(EDM, "Function")) {
            function(namespace, function);
        }
        for (Element container : schema.children(EDM, "EntityContainer")) {
            container(namespace, container);
        }
        for (Element group : schema.children(EDM, "Annotations")) {
            String target = group.attribute("Target");
            if (target != null) {
                annotations(target(target), group);
            }
        }
    }

    private EntityType entityType(String namespace, Element type) throws ApiDocumentException {
        String name = required(type, NAME);
        List<List<String>> key = new ArrayList<>();
        for (Element keys : type.children(EDM, "Key")) {
            for (Element ref : keys.children(EDM, "PropertyRef")) {
                key.add(List.of(required(ref, NAME).split("/")));
            }
        }
        Map<String, String> properties = new LinkedHashMap<>();
        for (Element property : type.children(EDM, "Property")) {
            properties.put(required(property, NAME), qualified(required(property, TYPE)));
        }
        Map<String, TypeRef> navigation = new LinkedHashMap<>();
        for (Element property : type.children(EDM, "NavigationProperty")) {
            navigation.put(required(property, NAME), typeRef(required(property, TYPE)));
        }
        String qualified = namespace + "." + name;
        annotations(qualified, type);
        String base = type.attribute("BaseType");
        return new EntityType(name, qualified, base == null ? null : qualified(base), key, properties, navigation,
                type.line());
    }

    private void function(String namespace, Element function) throws ApiDocumentException {
        if (!"true".equals(function.attribute("IsBound"))) {
            return;
        }
        List<Element> parameters = function.children(EDM, "Parameter");
        List<Element> returns = function.children(EDM, "ReturnType");
        if (parameters.isEmpty() || returns.isEmpty()) {
            return;
        }
        String name = required(function, NAME);
        functions.add(new BoundFunction(name, namespace + "." + name,
                typeRef(required(parameters.getFirst(), TYPE)), parameters.size(),
                typeRef(required(returns.getFirst(), TYPE))));
    }

    private void container(String namespace, Element container) throws ApiDocumentException {
        if (containerName != null) {
            throw new ApiDocumentException(container.at() + ": the document has a second entity container");
        }
        containerName = required(container, NAME);
        containerNamespace = namespace;
        String qualified = namespace + "." + containerName;
        annotations(qualified, container);
        for (Element set : container.children(EDM, "EntitySet")) {
            String name = required(set, NAME);
            sets.put(name, new EntitySet(name, qualified(required(set, "EntityType")), set.line()));
            annotations(qualified + "/" + name, set);
        }
        for (Element singleton : container.children(EDM, "Singleton")) {
            String name = required(singleton, NAME);
            singletons.put(name, new Singleton(name, qualified(required(singleton, TYPE))));
        }
    }

    // the annotations an element holds, for a target
    private void annotations(String target, Element holder) {
        for (Element annotation : holder.children(EDM, ANNOTATION)) {
            String term = annotation.attribute("Term");
            if (term != null) {
                annotations.computeIfAbsent(target, _ -> new ArrayList<>())
                        .add(new Annotation(qualified(term), value(annotation)));
            }
        }
    }

    // the value of an annotation or a property value: an attribute of a constant or a path, or a child expression
    private Value value(Element holder) {
        for (String constant : List.of("Bool", "String", "Int", "Decimal", "EnumMember", "Path", "PropertyPath",
                "NavigationPropertyPath", "AnnotationPath")) {
            String text = holder.attribute(constant);
            if (text != null) {
                return new Text(text);
            }
        }
        for (Element child : holder.children()) {
            if (child.namespace().equals(EDM) && !child.name().equals(ANNOTATION)) {
                return expression(child);
            }
        }
        return new Text("");
    }

    private Value expression(Element element) {
        return switch (element.name()) {
            case "Record" -> {
                Map<String, Value> properties = new LinkedHashMap<>();
                for (Element property : element.children(EDM, "PropertyValue")) {
                    String name = property.attribute("Property");
                    if (name != null) {
                        properties.put(name, value(property));
                    }
                }
                String type = element.attribute(TYPE);
                yield new Rec(type == null ? null : qualified(type), properties);
            }
            case "Collection" -> {
                List<Value> values = new ArrayList<>();
                for (Element child : element.children()) {
                    if (child.namespace().equals(EDM) && !child.name().equals(ANNOTATION)) {
                        values.add(expression(child));
                    }
                }
                yield new Coll(values);
            }
            default -> new Text(element.text());
        };
    }

    // a type or a term by its namespace: an alias replaced by its namespace
    String qualified(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return name;
        }
        String prefix = name.substring(0, dot);
        return aliases.getOrDefault(prefix, prefix) + name.substring(dot);
    }

    private TypeRef typeRef(String type) {
        if (type.startsWith(COLLECTION) && type.endsWith(")")) {
            return new TypeRef(qualified(type.substring(COLLECTION.length(), type.length() - 1)), true);
        }
        return new TypeRef(qualified(type), false);
    }

    // a target: its first part, a type or a container, by its namespace; the rest as written
    private String target(String target) {
        int slash = target.indexOf('/');
        return slash < 0 ? qualified(target) : qualified(target.substring(0, slash)) + target.substring(slash);
    }

    private static String required(Element element, String attribute) throws ApiDocumentException {
        String value = element.attribute(attribute);
        if (value == null || value.isBlank()) {
            throw new ApiDocumentException(element.at() + ": an element has no " + attribute);
        }
        return value;
    }

    // ---- what the reader asks of it

    /** An entity type and its base types, the type first. */
    List<EntityType> hierarchy(String type) {
        List<EntityType> chain = new ArrayList<>();
        EntityType at = types.get(type);
        while (at != null && chain.size() < types.size() && !chain.contains(at)) {
            chain.add(at);
            at = at.baseType() == null ? null : types.get(at.baseType());
        }
        return chain;
    }

    /** The annotation of a term on a target, or {@code null}. */
    Annotation annotation(String target, String term) {
        for (Annotation annotation : annotations.getOrDefault(target, List.of())) {
            if (annotation.term().equals(term)) {
                return annotation;
            }
        }
        return null;
    }

    /** The target of an entity set of the container. */
    String setTarget(String set) {
        return containerNamespace + "." + containerName + "/" + set;
    }

    /** The target of the container. */
    String containerTarget() {
        return containerNamespace + "." + containerName;
    }

    /** The namespace of the schema that holds the container, or of the first type when there is none. */
    String title() {
        if (containerNamespace != null) {
            return containerNamespace;
        }
        return types.isEmpty() ? "OData" : types.values().iterator().next().qualified()
                .substring(0, types.values().iterator().next().qualified().lastIndexOf('.'));
    }
}
