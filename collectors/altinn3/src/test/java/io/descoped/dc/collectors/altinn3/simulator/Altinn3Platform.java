package io.descoped.dc.collectors.altinn3.simulator;

import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static io.descoped.dc.testkit.simulator.Documents.JSON;
import static io.descoped.dc.testkit.simulator.Documents.TEXT;
import static io.descoped.dc.testkit.simulator.Documents.XML;
import static io.descoped.dc.testkit.simulator.Documents.answer;

/**
 * Altinn 3's platform as a service owner reads it, after the public documentation on docs.altinn.studio: the
 * Maskinporten token exchange of Altinn Authentication and the instances and data elements of Altinn Storage. Only what
 * the example specification exercises is served.
 *
 * <p>The data is made up: {@value #INSTANCES} instances of the app {@value #APP_ID}, each with a form (XML) and every
 * third with an attachment too. Answers:
 * <ul>
 * <li>{@code GET /authentication/api/v1/exchange/maskinporten} with a Maskinporten token that has the scope
 * {@value #SCOPE_READ}: an Altinn token, as plain text; 401 otherwise.</li>
 * <li>{@code GET /storage/api/v1/instances?org=&appId=}: {@code {"count", "self", "next", "instances"}}, the
 * instances of the app, all on one page (Storage's default page size is 100), {@code next} null; 400 without
 * {@code org} or {@code appId}, 403 for an org other than {@value #ORG}. An instance's {@code id} is
 * {@code {partyId}/{instanceGuid}}.</li>
 * <li>{@code GET /storage/api/v1/instances/{partyId}/{instanceGuid}/data/{dataGuid}}: the data element's content; 404
 * for an unknown one. The attachment of the 4th instance is gone (404) and that of the 10th fails (500): the example
 * accepts both.</li>
 * </ul>
 * Storage takes an Altinn token from the exchange, and answers 401 to anything else; a method other than {@code GET}
 * gets 405. Links name the platform's origin, whatever host the request reached. It is a simulated source of that
 * origin ({@link #origins()}), which a case serves ({@code SpecificationCase.serve}); each test makes its own, and
 * what it saw (requests, tokens) is its own.
 */
public final class Altinn3Platform implements SimulatedSource {

    static final String EXCHANGE = "/authentication/api/v1/exchange/maskinporten";
    static final String INSTANCES_PATH = "/storage/api/v1/instances";
    static final String SCOPE_READ = "altinn:serviceowner/instances.read";
    static final String ORG = "ssb";
    static final String APP_ID = "ssb/simulert-skjema";
    static final int INSTANCES = 12;
    static final int GONE = 3;
    static final int FAILING = 9;
    static final String CREATED = "created";
    static final String TOKEN_PREFIX = "simulated-altinn-";
    static final String BEARER = "Bearer ";
    static final String INSTANCE = "instance";
    static final String FORM = "form";
    static final String ATTACHMENT = "attachment";

    private final String origin;
    private final MaskinportenIssuer maskinporten;
    private final ScriptedSource source = new ScriptedSource();
    private final Set<String> tokens = ConcurrentHashMap.newKeySet();

    /**
     * The platform at an origin, which exchanges the tokens Maskinporten issues.
     *
     * @param origin       the platform's origin, such as {@code https://platform.tt02.altinn.no}
     * @param maskinporten the issuer of the tokens it exchanges
     */
    public Altinn3Platform(String origin, MaskinportenIssuer maskinporten) {
        this.origin = origin;
        this.maskinporten = maskinporten;
        source.script(this::respond);
    }

    /**
     * The requests the platform got, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return source.lines();
    }

    /**
     * The platform's origin.
     *
     * @return the origin
     */
    @Override
    public List<String> origins() {
        return List.of(origin);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        source.serve(exchange);
    }

    // a token Storage takes, as if the exchange had issued it (for tests of Storage alone)
    void issue(String token) {
        tokens.add(token);
    }

    // the made-up data

    static String partyId(int instance) {
        return String.valueOf(50001000 + instance);
    }

    static String guid(String kind, int instance) {
        return UUID.nameUUIDFromBytes(("altinn-" + kind + "-" + instance).getBytes(StandardCharsets.UTF_8)).toString();
    }

    static String time(int instance, int minutes) {
        return String.format("2026-04-%02dT09:%02d:00Z", 1 + instance, minutes);
    }

    static boolean hasAttachment(int instance) {
        return instance % 3 == 0;
    }

    static Map<String, Object> dataElement(int instance, String kind, String dataType, String contentType, String filename) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("id", guid(kind, instance));
        element.put("instanceGuid", guid(INSTANCE, instance));
        element.put("dataType", dataType);
        element.put("filename", filename);
        element.put("contentType", contentType);
        element.put("size", content(instance, kind).getBytes(StandardCharsets.UTF_8).length);
        element.put("locked", true);
        element.put(CREATED, time(instance, 5));
        element.put("lastChanged", time(instance, 5));
        return element;
    }

    static Map<String, Object> instanceOf(int instance) {
        List<Map<String, Object>> data = new ArrayList<>();
        data.add(dataElement(instance, FORM, "model", XML, null));
        if (hasAttachment(instance)) {
            data.add(dataElement(instance, ATTACHMENT, "vedlegg", XML, "vedlegg.xml"));
        }
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("isArchived", true);
        status.put("isSoftDeleted", false);
        status.put("isHardDeleted", false);
        status.put("readStatus", "Unread");
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", partyId(instance) + "/" + guid(INSTANCE, instance));
        document.put("instanceOwner", Map.of("partyId", partyId(instance)));
        document.put("appId", APP_ID);
        document.put("org", ORG);
        document.put("status", status);
        document.put("data", data);
        document.put(CREATED, time(instance, 0));
        document.put("lastChanged", time(instance, 5));
        return document;
    }

    // the content of a data element: kind is form or attachment
    static String content(int instance, String kind) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("skjema", kind);
        form.put("virksomhet", "Simulert virksomhet " + (instance + 1));
        form.put("omsetning", 100000 + 2500 * instance);
        return Documents.toXml("Skjema", null, null, form);
    }

    // the instance and kind of a data element, or empty when there is none
    static Optional<int[]> element(String partyId, String instanceGuid, String dataGuid) {
        for (int instance = 0; instance < INSTANCES; instance++) {
            if (partyId(instance).equals(partyId) && guid(INSTANCE, instance).equals(instanceGuid)) {
                if (guid(FORM, instance).equals(dataGuid)) {
                    return Optional.of(new int[]{instance, 0});
                }
                if (hasAttachment(instance) && guid(ATTACHMENT, instance).equals(dataGuid)) {
                    return Optional.of(new int[]{instance, 1});
                }
            }
        }
        return Optional.empty();
    }

    // the service

    Answer respond(Received request) {
        String path = request.path();
        String authorization = request.header("Authorization");
        if (!"GET".equals(request.method())) {
            return answer(405, TEXT, "");
        } else if (EXCHANGE.equals(path)) {
            return tokenExchange(authorization);
        } else if (!issued(authorization)) {
            return answer(401, TEXT, "");
        } else if (INSTANCES_PATH.equals(path)) {
            return instanceList(Documents.query(request));
        } else if (path.startsWith(INSTANCES_PATH + "/")) {
            return data(path.substring(INSTANCES_PATH.length() + 1).split("/"));
        }
        return answer(404, TEXT, "");
    }

    Answer tokenExchange(String authorization) {
        boolean read = authorization != null && maskinporten.scopeOf(authorization)
                .map(scope -> List.of(scope.split(" ")).contains(SCOPE_READ)).orElse(false);
        if (!read) {
            return answer(401, TEXT, "");
        }
        String token = TOKEN_PREFIX + sha256(authorization.substring(BEARER.length()).trim());
        tokens.add(token);
        return answer(200, TEXT, token);
    }

    boolean issued(String authorization) {
        return authorization != null && authorization.startsWith(BEARER) && tokens.contains(authorization.substring(BEARER.length()).trim());
    }

    Answer instanceList(Map<String, List<String>> parameters) {
        String org = Documents.first(parameters, "org");
        String appId = Documents.first(parameters, "appId");
        if (org == null || appId == null) {
            return answer(400, TEXT, "org and appId are required");
        }
        if (!ORG.equals(org)) {
            return answer(403, TEXT, "");
        }
        List<Map<String, Object>> instances = new ArrayList<>();
        for (int instance = 0; APP_ID.equals(appId) && instance < INSTANCES; instance++) {
            instances.add(instanceOf(instance));
        }
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("count", instances.size());
        page.put("self", origin + INSTANCES_PATH + "?org=" + org + "&appId=" + appId);
        page.put("next", null);
        page.put("instances", instances);
        return answer(200, JSON, Documents.toJson(page));
    }

    static Answer data(String[] segments) {
        Optional<int[]> element = segments.length == 4 && "data".equals(segments[2])
                ? element(segments[0], segments[1], segments[3]) : Optional.empty();
        if (element.isEmpty()) {
            return answer(404, TEXT, "");
        }
        int instance = element.get()[0];
        boolean attachment = element.get()[1] == 1;
        if (attachment && instance == GONE) {
            return answer(404, TEXT, "");
        } else if (attachment && instance == FAILING) {
            return answer(500, TEXT, "");
        }
        return answer(200, XML, content(instance, attachment ? ATTACHMENT : FORM));
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
