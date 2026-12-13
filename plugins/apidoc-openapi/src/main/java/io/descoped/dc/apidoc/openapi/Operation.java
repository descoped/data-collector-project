package io.descoped.dc.apidoc.openapi;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.apidoc.openapi.Tree.Arr;
import io.descoped.dc.apidoc.openapi.Tree.Node;
import io.descoped.dc.apidoc.openapi.Tree.Obj;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code get} of a path: its parameters, those of the path item with those of the operation over them, and its
 * answer, the schema of the JSON its first 2xx response gives, whether the response declares a {@code Link} header,
 * and whether the operation declares a {@code 429}.
 *
 * @param path       the path, as the document names it
 * @param at         the place of the operation
 * @param get        the operation
 * @param parameters its parameters
 * @param answer     its answer, its schema {@code null} when it gives no JSON
 */
record Operation(String path, String at, Obj get, List<Parameter> parameters, Answer answer) {

    private static final String PARAMETERS = "parameters";
    private static final String SCHEMA = "schema";

    /**
     * A parameter of the operation.
     *
     * @param name     its name
     * @param in       where it goes: {@code query}, {@code path}, {@code header} or {@code cookie}
     * @param required whether the document requires it
     * @param schema   its schema, its references followed, or {@code null}
     * @param at       the place of its schema
     */
    record Parameter(String name, String in, boolean required, Obj schema, String at) {

        boolean inQuery() {
            return "query".equals(in);
        }
    }

    /**
     * What a {@code get} answers.
     *
     * @param schema     the schema of the JSON of its first 2xx response, its references followed, or {@code null}
     * @param at         the place of the schema
     * @param linkHeader whether the response declares a {@code Link} header
     * @param tooMany    whether the operation declares a {@code 429} response
     */
    record Answer(Obj schema, String at, boolean linkHeader, boolean tooMany) {
    }

    /**
     * The {@code get} of a path, or {@code null} when the path has none.
     *
     * @param document the document
     * @param path     the path, a name of the document's {@code paths}
     * @return the operation, or {@code null}
     * @throws ApiDocumentException if a reference cannot be followed
     */
    static Operation of(OpenApiDocument document, String path) throws ApiDocumentException {
        Obj paths = document.object(document.root().get("paths"), "#/paths");
        if (paths == null) {
            return null;
        }
        String itemAt = OpenApiDocument.child("#/paths", path);
        Obj item = document.object(paths.get(path), itemAt);
        if (item == null) {
            return null;
        }
        String at = OpenApiDocument.child(itemAt, "get");
        Obj get = document.object(item.get("get"), at);
        if (get == null) {
            return null;
        }
        Map<String, Parameter> parameters = new LinkedHashMap<>();
        parameters(document, item.get(PARAMETERS), OpenApiDocument.child(itemAt, PARAMETERS), parameters);
        parameters(document, get.get(PARAMETERS), OpenApiDocument.child(at, PARAMETERS), parameters);
        return new Operation(path, at, get, List.copyOf(parameters.values()), answer(document, get, at));
    }

    /** The parameters in the query, in the document's order. */
    List<Parameter> query() {
        return parameters.stream().filter(Parameter::inQuery).toList();
    }

    // the parameters of a list, each by its name and place, a later one over an earlier one
    private static void parameters(OpenApiDocument document, Node list, String at, Map<String, Parameter> parameters)
            throws ApiDocumentException {
        if (!(list instanceof Arr(List<Node> items))) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            String place = OpenApiDocument.child(at, String.valueOf(i));
            Obj parameter = document.object(items.get(i), place);
            String name = parameter == null ? null : OpenApiDocument.string(parameter.get("name"));
            String in = parameter == null ? null : OpenApiDocument.string(parameter.get("in"));
            if (name != null && in != null) {
                String schemaAt = OpenApiDocument.child(place, SCHEMA);
                parameters.put(in + " " + name, new Parameter(name, in,
                        "true".equals(OpenApiDocument.scalar(parameter.get("required"))),
                        document.object(parameter.get(SCHEMA), schemaAt), schemaAt));
            }
        }
    }

    // the JSON of the first 2xx response: 200, else 2XX
    private static Answer answer(OpenApiDocument document, Obj get, String at) throws ApiDocumentException {
        String responsesAt = OpenApiDocument.child(at, "responses");
        Obj responses = document.object(get.get("responses"), responsesAt);
        if (responses == null) {
            return new Answer(null, at, false, false);
        }
        boolean tooMany = responses.get("429") != null;
        for (String status : List.of("200", "2XX", "2xx")) {
            String responseAt = OpenApiDocument.child(responsesAt, status);
            Obj response = document.object(responses.get(status), responseAt);
            if (response != null) {
                return answer(document, response, responseAt, tooMany);
            }
        }
        return new Answer(null, responsesAt, false, tooMany);
    }

    private static Answer answer(OpenApiDocument document, Obj response, String at, boolean tooMany)
            throws ApiDocumentException {
        boolean link = response.get("headers") instanceof Obj(Map<String, Node> headers)
                && headers.keySet().stream().anyMatch(name -> name.equalsIgnoreCase("Link"));
        if (!(response.get("content") instanceof Obj content)) {
            return new Answer(null, at, link, tooMany);
        }
        String contentAt = OpenApiDocument.child(at, "content");
        for (String media : media(content)) {
            String mediaAt = OpenApiDocument.child(contentAt, media);
            Obj type = document.object(content.get(media), mediaAt);
            if (type != null) {
                String schemaAt = OpenApiDocument.child(mediaAt, SCHEMA);
                return new Answer(document.object(type.get(SCHEMA), schemaAt), schemaAt, link, tooMany);
            }
        }
        return new Answer(null, at, link, tooMany);
    }

    // the media types of JSON, in the document's order, then */*
    private static List<String> media(Obj content) {
        List<String> json = new ArrayList<>();
        for (String media : content.fields().keySet()) {
            String type = media.toLowerCase(Locale.ROOT).split(";", 2)[0].strip();
            if (type.equals("application/json") || type.endsWith("+json") || type.endsWith("/json")) {
                json.add(media);
            }
        }
        if (content.get("*/*") != null) {
            json.add("*/*");
        }
        return json;
    }
}
