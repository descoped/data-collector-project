package io.descoped.dc.test.simulator;

import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.descoped.dc.test.simulator.Documents.JSON;
import static io.descoped.dc.test.simulator.Documents.XML;
import static io.descoped.dc.test.simulator.Documents.send;

/**
 * Skatteetaten's Folkeregisteret (FREG), built from its public documentation: the OpenAPI of "Folkeregisteret
 * offentlig med hjemmel" 1.6.2 (SwaggerHub {@code skatteetaten/Folkeregisteret_Offentlig_med_hjemmel}) and
 * {@code skatteetaten.github.io/folkeregisteret-api-dokumentasjon} (the event list, lookup and extract pages). Two
 * rights packages: offentlig med hjemmel under {@value #OMH}, and the Svalbard register (BRSV) under {@value #BRSV},
 * which is not publicly documented and is served with the same shapes (regression only).
 *
 * <p>The register is made up: {@value #PERSONS} persons with synthetic identity numbers (month plus 80, the scheme of
 * Skatteetaten's synthetic test persons, which no real person has) and {@value #EVENTS} events, one creation per person
 * and then changes of name, address and marital status. Each event makes a new person document. Answers:
 * <ul>
 * <li>{@code GET /hendelser/feed?seq=} (a trailing slash allowed): events from {@code seq} inclusive, at most
 * {@value #PAGE_SIZE}, as Atom with the entries' content in the prefixed namespace {@code ns2} (as the service writes
 * it) when the Accept header names XML, else as a JSON list. Links {@code self}, {@code first} ({@code seq=0}) and,
 * on a page with entries, {@code next} ({@code seq=} the last + 1); past the end, a page with neither entries nor
 * {@code next}.</li>
 * <li>{@code GET /hendelser/{id}}: the event document ({@code dokumentForHendelse}); 404 for an unknown id.</li>
 * <li>{@code GET /personer/{id}} and {@code GET /personer/arkiv/{documentId}}: the person now, or as of the document
 * ({@code folkeregisterperson}); {@code part} chooses the information ({@code person-basis} by default, the groups
 * {@code historikk}, {@code identitetsgrunnlag-utvidet}, {@code relasjon-utvidet}, or a top-level property);
 * 404 for an unknown person or document, 406 for an unknown part.</li>
 * <li>{@code GET /uttrekk/komplett?feedsekvensnr=}: a job for every person up to and including that sequence
 * number (a higher one is lowered to the last), {@code {"jobbId", "feilmelding"}}; the job is finished at once.
 * {@code GET /uttrekk/{jobbId}/batch/{n}}: from batch 0, {@code {"dokumentidentifikator": [...]}} with the person
 * documents, {@value #BATCH_SIZE} to a batch (the size is not documented), and {@code {}} after the last; 410 for an
 * unknown job.</li>
 * </ul>
 * Authentication: the Svalbard register needs a Maskinporten token with {@value #SCOPE_BRSV}. Offentlig med hjemmel
 * takes a token with {@value #SCOPE_OMH}, or no {@code Authorization} header, which stands for the client certificate
 * the older specifications use. An unknown token gets 401, a token without the scope 403. An Accept header that names
 * neither JSON nor XML gets 406. Error bodies are {@code {"melding": ...}}: the documentation's error shapes disagree.
 * Links name {@value #HOST}, whatever host the request reached, so the answers do not depend on the test server.
 */
public final class FregSimulator implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "freg";

    static final String OMH = "/folkeregisteret/offentlig-med-hjemmel/api/v1";
    static final String BRSV = "/folkeregisteret/api/brsv/v1";
    static final String HOST = "https://folkeregisteret.api.skatteetaten.no";
    static final String SCOPE_OMH = "folkeregister:deling/offentligmedhjemmel";
    static final String SCOPE_BRSV = "folkeregister:deling/svalbardregister";
    static final String EVENT_NAMESPACE = "folkeregisteret:tilgjengeliggjoering:hendelse:v1";
    static final String PERSON_NAMESPACE = "folkeregisteret:tilgjengeliggjoering:person:v1";
    static final int PERSONS = 10;
    static final int EVENTS = 25;
    static final int PAGE_SIZE = 1000;
    static final int BATCH_SIZE = 4;
    static final OffsetDateTime FIRST = OffsetDateTime.parse("2026-02-02T08:00:00+01:00");
    static final List<String> CHANGES = List.of("endringINavn", "flyttingInnenKommune", "endringISivilstand");
    static final List<String> GIVEN_NAMES = List.of("Alfa", "Bravo", "Charlie", "Delta", "Ekko", "Foxtrot", "Golf", "Hotell", "India", "Juliett");
    static final Set<String> GROUPS = Set.of("person-basis", "historikk", "identitetsgrunnlag-utvidet", "relasjon-utvidet");
    static final Set<String> PROPERTIES = Set.of("adressebeskyttelse", "bibehold", "bostedsadresse", "brukAvSamiskSpraak",
            "deltBosted", "doedsfall", "falskIdentitet", "familierelasjon", "foedsel", "foedselINorge", "foreldreansvar",
            "forholdTilSametingetsValgmanntall", "fratattRettsligHandleevne", "identifikasjonsnummer", "identitetsgrunnlag",
            "innflytting", "kjoenn", "kontaktinformasjonForDoedsbo", "legitimasjonsdokument", "navn", "opphold",
            "oppholdPaaSvalbard", "oppholdsadresse", "postadresse", "postadresseIUtlandet", "preferertKontaktadresse",
            "rettsligHandleevne", "sivilstand", "statsborgerskap", "status", "utenlandskPersonidentifikasjon", "utflytting",
            "utlendingsmyndighetenesIdentifikasjonsnummer", "vergemaalEllerFremtidsfullmakt");
    static final String MESSAGE = "melding";

    private final MaskinportenSimulator maskinporten;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Integer> jobs = new ConcurrentHashMap<>();

    FregSimulator(MaskinportenSimulator maskinporten) {
        this.maskinporten = maskinporten;
    }

    /**
     * The requests since the last {@link #reset}, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * Forgets the requests and the extract jobs.
     */
    public void reset() {
        requests.clear();
        jobs.clear();
    }

    // the made-up register

    static String personId(int person) {
        return String.format("%02d%02d%02d%05d", person + 1, 81, 90, 10007 + 31 * person);
    }

    static int person(int sequence) {
        return (sequence - 1) % PERSONS;
    }

    static String type(int sequence) {
        return sequence <= PERSONS ? "personErOpprettet" : CHANGES.get((sequence - PERSONS - 1) / PERSONS % CHANGES.size());
    }

    static String hex(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String eventDocument(int sequence) {
        return hex("freg-event-" + sequence);
    }

    static String personDocument(int sequence) {
        return hex("freg-person-document-" + sequence);
    }

    static String time(int sequence) {
        return FIRST.plusMinutes(sequence).toString();
    }

    // a map in the order of its keys as given; Map.of iterates in an order that changes from one JVM run to the next
    static Map<String, Object> ordered(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    static Map<String, Object> event(int sequence) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("folkeregisteridentifikator", personId(person(sequence)));
        event.put("hendelsetype", type(sequence));
        event.put("hendelsesdokument", eventDocument(sequence));
        event.put("persondokument", personDocument(sequence));
        event.put("ajourholdstidspunkt", time(sequence));
        return event;
    }

    // how many events of a type the person has had up to and including the sequence number
    static int count(int person, String type, int upTo) {
        int count = 0;
        for (int sequence = 1; sequence <= upTo; sequence++) {
            if (person(sequence) == person && type(sequence).equals(type)) {
                count++;
            }
        }
        return count;
    }

    static int lastEventOf(int person, int upTo) {
        int last = 0;
        for (int sequence = 1; sequence <= upTo; sequence++) {
            if (person(sequence) == person) {
                last = sequence;
            }
        }
        return last;
    }

    static Map<String, Object> property(int sequence, boolean current, Map<String, Object> values) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("ajourholdstidspunkt", time(sequence));
        property.put("erGjeldende", current);
        property.put("kilde", "simulert");
        property.putAll(values);
        return property;
    }

    // the person as of the sequence number, with the information the parts ask for
    static Map<String, Object> personDocument(int person, int asOf, List<String> parts) {
        boolean history = parts.contains("historikk");
        boolean basis = history || parts.contains("person-basis");
        int created = person + 1;
        Map<String, Object> document = new LinkedHashMap<>();
        if (basis || parts.contains("identifikasjonsnummer")) {
            document.put("identifikasjonsnummer", List.of(property(created, true, ordered(
                    "foedselsEllerDNummer", personId(person), "identifikatortype", "foedselsnummer", "status", "iBruk"))));
        }
        if (basis || parts.contains("status")) {
            document.put("status", List.of(property(created, true, ordered("status", "bosatt"))));
        }
        if (basis || parts.contains("kjoenn")) {
            document.put("kjoenn", List.of(property(created, true, ordered("kjoenn", person % 2 == 0 ? "kvinne" : "mann"))));
        }
        if (basis || parts.contains("foedsel")) {
            document.put("foedsel", List.of(property(created, true, ordered(
                    "foedselsdato", String.format("1990-01-%02d", person + 1), "foedselsaar", "1990"))));
        }
        if (basis || parts.contains("navn")) {
            document.put("navn", versions(person, "endringINavn", asOf, history,
                    version -> ordered("fornavn", GIVEN_NAMES.get(person), "etternavn", version == 0 ? "Simulert" : "Simulert-Endret" + version)));
        }
        if (basis || parts.contains("bostedsadresse")) {
            document.put("bostedsadresse", versions(person, "flyttingInnenKommune", asOf, history,
                    version -> ordered("vegadresse", ordered(
                            "kommunenummer", "0301",
                            "adressenavn", "Simuleringsveien",
                            "adressenummer", ordered("husnummer", String.valueOf(1 + version + 10 * person)),
                            "poststed", ordered("poststedsnavn", "OSLO", "postnummer", "0001")))));
        }
        if (basis || parts.contains("relasjon-utvidet") || parts.contains("sivilstand")) {
            document.put("sivilstand", versions(person, "endringISivilstand", asOf, history,
                    version -> ordered("sivilstand", version % 2 == 0 ? "ugift" : "gift")));
        }
        if (history || parts.contains("identitetsgrunnlag-utvidet") || parts.contains("identitetsgrunnlag")) {
            document.put("identitetsgrunnlag", List.of(property(created, true, ordered("status", "ikkeKontrollert"))));
        }
        if (history || parts.contains("foedselINorge")) {
            document.put("foedselINorge", List.of(property(created, true, ordered("foedekommuneINorge", "0301"))));
        }
        return document;
    }

    interface Version {
        Map<String, Object> values(int version);
    }

    // the current value of a property, and with history the earlier ones, newest first
    static List<Map<String, Object>> versions(int person, String type, int asOf, boolean history, Version version) {
        int changes = count(person, type, asOf);
        List<Map<String, Object>> versions = new ArrayList<>();
        for (int n = changes; n >= 0 && (history || n == changes); n--) {
            int sequence = n == 0 ? person + 1 : nthEvent(person, type, n);
            versions.add(property(sequence, n == changes, version.values(n)));
        }
        return versions;
    }

    static int nthEvent(int person, String type, int n) {
        int seen = 0;
        for (int sequence = 1; sequence <= EVENTS; sequence++) {
            if (person(sequence) == person && type(sequence).equals(type) && ++seen == n) {
                return sequence;
            }
        }
        throw new IllegalStateException("no event " + n + " of " + type);
    }

    static String entity(String type) {
        return switch (type) {
            case "endringINavn" -> "navn";
            case "flyttingInnenKommune" -> "bostedsadresse";
            case "endringISivilstand" -> "sivilstand";
            default -> "identifikasjonsnummer";
        };
    }

    // the service

    @Override
    public void handle(HttpServerExchange exchange, String path) {
        String query = exchange.getQueryString();
        requests.add(exchange.getRequestMethod() + " " + path + (query.isEmpty() ? "" : "?" + query));
        String base = path.startsWith(OMH + "/") ? OMH : path.startsWith(BRSV + "/") ? BRSV : null;
        if (base == null || !"GET".equals(exchange.getRequestMethod().toString())) {
            error(exchange, 404, "Ukjent URI");
            return;
        }
        if (!authorized(exchange, base)) {
            return;
        }
        if (!Documents.acceptable(exchange)) {
            error(exchange, 406, "Ugyldig Accept");
            return;
        }
        String resource = path.substring(base.length());
        if (resource.endsWith("/")) {
            resource = resource.substring(0, resource.length() - 1);
        }
        Map<String, List<String>> parameters = Documents.query(query);
        String[] segments = resource.substring(1).split("/");
        switch (segments.length > 0 ? segments[0] : "") {
            case "hendelser" -> events(exchange, base, segments, parameters);
            case "personer" -> persons(exchange, segments, parameters);
            case "uttrekk" -> extract(exchange, base, segments, parameters);
            default -> error(exchange, 404, "Ukjent URI");
        }
    }

    boolean authorized(HttpServerExchange exchange, String base) {
        String authorization = exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION);
        if (authorization == null) {
            if (BRSV.equals(base)) {
                error(exchange, 401, "Autentisering feiler");
                return false;
            }
            return true;
        }
        Optional<String> scope = maskinporten.scopeOf(authorization);
        if (scope.isEmpty()) {
            error(exchange, 401, "Autentisering feiler");
            return false;
        }
        if (!List.of(scope.get().split(" ")).contains(BRSV.equals(base) ? SCOPE_BRSV : SCOPE_OMH)) {
            error(exchange, 403, "Ugyldig tilgang");
            return false;
        }
        return true;
    }

    void events(HttpServerExchange exchange, String base, String[] segments, Map<String, List<String>> parameters) {
        if (segments.length == 2 && "feed".equals(segments[1])) {
            Long seq = number(Documents.first(parameters, "seq"));
            if (seq == null) {
                error(exchange, 400, "Ugyldig parameter");
                return;
            }
            int from = (int) Math.clamp(seq, 1, EVENTS + 1L);
            List<Integer> page = new ArrayList<>();
            for (int sequence = from; sequence <= EVENTS && page.size() < PAGE_SIZE; sequence++) {
                page.add(sequence);
            }
            if (Documents.wantsXml(exchange)) {
                send(exchange, 200, XML, feed(base, seq, page));
            } else {
                send(exchange, 200, JSON, Documents.json(page.stream().map(s -> ordered("sekvensnummer", s, "hendelse", event(s))).toList()));
            }
            return;
        }
        if (segments.length == 2) {
            for (int sequence = 1; sequence <= EVENTS; sequence++) {
                if (eventDocument(sequence).equals(segments[1])) {
                    Map<String, Object> event = new LinkedHashMap<>();
                    event.put("folkeregisteridentifikator", personId(person(sequence)));
                    event.put("hendelsestype", type(sequence));
                    event.put("ajourholdstidspunkt", time(sequence));
                    event.put("egenskapshendelse", ordered("entitet", entity(type(sequence)),
                            "entitetsendring", sequence <= PERSONS ? "registrereNy" : "korrigere"));
                    Map<String, Object> document = new LinkedHashMap<>();
                    document.put("dokumentidentifikator", eventDocument(sequence));
                    document.put("skjemaversjon", "1.0");
                    document.put("hendelse", event);
                    answer(exchange, "dokumentForHendelse", EVENT_NAMESPACE, document);
                    return;
                }
            }
            error(exchange, 404, "Ukjent dokumentid");
            return;
        }
        error(exchange, 404, "Ukjent URI");
    }

    void persons(HttpServerExchange exchange, String[] segments, Map<String, List<String>> parameters) {
        List<String> parts = parameters.getOrDefault("part", List.of("person-basis"));
        for (String part : parts) {
            if (!GROUPS.contains(part) && !PROPERTIES.contains(part)) {
                error(exchange, 406, "Ugyldig part");
                return;
            }
        }
        if (segments.length == 3 && "arkiv".equals(segments[1])) {
            for (int sequence = 1; sequence <= EVENTS; sequence++) {
                if (personDocument(sequence).equals(segments[2])) {
                    answer(exchange, "folkeregisterperson", PERSON_NAMESPACE, personDocument(person(sequence), sequence, parts));
                    return;
                }
            }
            error(exchange, 404, "Ukjent dokumentid");
            return;
        }
        if (segments.length == 2) {
            for (int person = 0; person < PERSONS; person++) {
                if (personId(person).equals(segments[1])) {
                    answer(exchange, "folkeregisterperson", PERSON_NAMESPACE, personDocument(person, EVENTS, parts));
                    return;
                }
            }
            error(exchange, 404, "Ukjent person");
            return;
        }
        error(exchange, 404, "Ukjent URI");
    }

    void extract(HttpServerExchange exchange, String base, String[] segments, Map<String, List<String>> parameters) {
        if (segments.length == 2 && "komplett".equals(segments[1])) {
            Long upTo = number(Documents.first(parameters, "feedsekvensnr"));
            if (upTo == null) {
                error(exchange, 400, "Ugyldig parameter");
                return;
            }
            int capped = Math.clamp(upTo, 0, EVENTS);
            String job = UUID.nameUUIDFromBytes(("freg-job-" + base + "-" + capped).getBytes(StandardCharsets.UTF_8)).toString();
            jobs.put(job, capped);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("jobbId", job);
            answer.put("feilmelding", null);
            send(exchange, 200, JSON, Documents.json(answer));
            return;
        }
        if (segments.length == 4 && "batch".equals(segments[2])) {
            Integer upTo = jobs.get(segments[1]);
            Long batch = number(segments[3]);
            if (upTo == null) {
                error(exchange, 410, "Jobb med jobbid eller batch med batch id eksisterer ikke");
                return;
            }
            if (batch == null || batch < 0) {
                error(exchange, 400, "Ugyldig parameter");
                return;
            }
            List<String> documents = new ArrayList<>();
            for (int person = 0; person < PERSONS; person++) {
                int last = lastEventOf(person, upTo);
                if (last > 0) {
                    documents.add(personDocument(last));
                }
            }
            long from = batch * BATCH_SIZE;
            if (from >= documents.size()) {
                send(exchange, 200, JSON, "{}");
                return;
            }
            int start = (int) from;
            List<String> slice = documents.subList(start, Math.min(documents.size(), start + BATCH_SIZE));
            send(exchange, 200, JSON, Documents.json(ordered("dokumentidentifikator", slice)));
            return;
        }
        error(exchange, 404, "Ukjent URI");
    }

    static void answer(HttpServerExchange exchange, String root, String namespace, Map<String, Object> document) {
        if (Documents.wantsXml(exchange)) {
            send(exchange, 200, XML, Documents.xml(root, namespace, null, document));
        } else {
            send(exchange, 200, JSON, Documents.json(document));
        }
    }

    static String feed(String base, long seq, List<Integer> page) {
        String feedUrl = HOST + base + "/hendelser/feed";
        StringBuilder xml = new StringBuilder("<?xml version='1.0' encoding='UTF-8'?>\n");
        xml.append("<feed xmlns=\"http://www.w3.org/2005/Atom\">\n");
        xml.append("    <id>").append(feedUrl).append("</id>\n");
        xml.append("    <title>Offentlig hendelsesliste</title>\n");
        xml.append("    <author>\n        <name>Skatteetaten</name>\n    </author>\n");
        xml.append(link("self", feedUrl + "?seq=" + seq));
        xml.append(link("first", feedUrl + "?seq=0"));
        if (!page.isEmpty()) {
            xml.append(link("next", feedUrl + "?seq=" + (page.getLast() + 1)));
        }
        xml.append("    <updated>").append(page.isEmpty() ? time(EVENTS) : time(page.getLast())).append("</updated>\n");
        for (int sequence : page) {
            StringBuilder entry = new StringBuilder();
            entry.append("    <entry xmlns:ns2=\"").append(EVENT_NAMESPACE).append("\">\n");
            entry.append("        <title>Hendelse</title>\n");
            entry.append("        <id>tag:skatteetaten.no,2026-02-02:").append(EVENT_NAMESPACE).append(':').append(sequence).append("</id>\n");
            entry.append("        <updated>").append(time(sequence)).append("</updated>\n");
            entry.append("        <content type=\"application/xml\">");
            Documents.element(entry, "lagretHendelse", null, "ns2", ordered("sekvensnummer", sequence, "hendelse", event(sequence)));
            entry.append("</content>\n    </entry>\n");
            xml.append(entry);
        }
        xml.append("</feed>\n");
        return xml.toString();
    }

    static String link(String rel, String href) {
        return "    <link rel='" + rel + "' type='application/atom+xml' href='" + href + "'/>\n";
    }

    static Long number(String value) {
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static void error(HttpServerExchange exchange, int status, String message) {
        send(exchange, status, JSON, Documents.json(ordered(MESSAGE, message)));
    }
}
