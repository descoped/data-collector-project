package io.descoped.dc.collectors.freg.simulator;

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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static io.descoped.dc.testkit.simulator.Documents.JSON;
import static io.descoped.dc.testkit.simulator.Documents.XML;
import static io.descoped.dc.testkit.simulator.Documents.answer;

/**
 * Skatteetaten's Folkeregisteret (FREG), built from its public documentation: the OpenAPI of "Folkeregisteret
 * offentlig med hjemmel" 1.6.2 (SwaggerHub {@code skatteetaten/Folkeregisteret_Offentlig_med_hjemmel}) and
 * {@code skatteetaten.github.io/folkeregisteret-api-dokumentasjon} (the pages on the event list, lookup, data
 * minimising, extract and endpoints, which settle what the OpenAPI leaves open). Two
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
 * <li>{@code GET /hendelser/{id}}: the event document ({@code dokumentForHendelse}), whose {@code egenskapshendelse}
 * is a list of the changed properties, each with its value, {@code entitet} and {@code entitetsendring}; 404 for an
 * unknown id.</li>
 * <li>{@code GET /personer/{id}} and {@code GET /personer/arkiv/{documentId}}: the person now, or as of the document
 * ({@code folkeregisterperson}). {@code part} chooses the information, as the data minimising page says: without a
 * property or group, and with {@code person-basis}, the basis set; a top-level property adds itself and
 * {@code identifikasjonsnummer}; {@code identitetsgrunnlag-utvidet} and {@code relasjon-utvidet} add their properties,
 * which the made-up persons do not have; {@code historikk} gives the earlier values of what is returned too. 404 for
 * an unknown person or document, 406 for an unknown part.</li>
 * <li>{@code GET /uttrekk/komplett?feedsekvensnr=}: a job for "every person document valid at the sequence number,
 * and every later change" (the extract page; a number above the last is lowered to the last), so 0 is the whole
 * register, {@code {"jobbId", "feilmelding"}}; the job is finished at once.
 * {@code GET /uttrekk/{jobbId}/batch/{n}}: from batch 0, {@code {"dokumentidentifikator": [...]}} with the person
 * documents, {@value #BATCH_SIZE} to a batch (the size is not documented), and {@code {}} after the last; 410 for an
 * unknown job.</li>
 * </ul>
 * Authentication: the Svalbard register needs a Maskinporten token with {@value #SCOPE_BRSV}. Offentlig med hjemmel
 * takes a token with {@value #SCOPE_OMH}, or no {@code Authorization} header, which stands for the client certificate
 * the older specifications use. An unknown token gets 401, a token without the scope 403. An Accept header that names
 * none of {@code application/atom+xml}, {@code application/xml} and {@code application/json} gets 406. Errors are
 * {@code {"kode", "melding"}} as the event list page documents; its only code is {@code FREG-001} (a failure of the
 * service), so the others are made up as {@code FREG-<status>}.
 * Links name {@value #HOST}, whatever origin the request was for, so the answers do not depend on the port of the
 * kit's host. It is a simulated source of the origins it is made for ({@link #origins()}), the register's and those of
 * its test environments, which a case serves ({@code SpecificationCase.serve}); each test makes its own, and what it
 * saw (requests, jobs) is its own.
 */
public final class Folkeregisteret implements SimulatedSource {

    /**
     * The path of the rights package offentlig med hjemmel.
     */
    public static final String OMH = "/folkeregisteret/offentlig-med-hjemmel/api/v1";
    /**
     * The path of the Svalbard register.
     */
    public static final String BRSV = "/folkeregisteret/api/brsv/v1";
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

    // the event types, the groups and properties of a person, and the messages, each named once
    static final String CREATED = "personErOpprettet";
    static final String NAME_CHANGED = "endringINavn";
    static final String MOVED = "flyttingInnenKommune";
    static final String MARITAL_STATUS_CHANGED = "endringISivilstand";
    static final String PERSON_BASIS = "person-basis";
    static final String HISTORY = "historikk";
    static final String IDENTITY_BASIS = "identitetsgrunnlag-utvidet";
    static final String RELATIONS = "relasjon-utvidet";
    static final String IDENTIFICATION_NUMBER = "identifikasjonsnummer";
    static final String STATUS = "status";
    static final String GENDER = "kjoenn";
    static final String BIRTH = "foedsel";
    static final String BIRTH_IN_NORWAY = "foedselINorge";
    static final String NAME_PROPERTY = "navn";
    static final String ADDRESS = "bostedsadresse";
    static final String MARITAL_STATUS = "sivilstand";
    static final String IDENTITY = "identitetsgrunnlag";
    static final List<String> BASIS = List.of(IDENTIFICATION_NUMBER, IDENTITY, STATUS, "doedsfall", MARITAL_STATUS,
            BIRTH, "statsborgerskap", GENDER, NAME_PROPERTY, ADDRESS, "oppholdsadresse", "deltBosted", "postadresse",
            "postadresseIUtlandet", "adressebeskyttelse", "kontaktinformasjonForDoedsbo");
    static final List<String> IDENTITY_BASIS_PROPERTIES = List.of("falskIdentitet", "legitimasjonsdokument", "utenlandskPersonidentifikasjon");
    static final List<String> RELATION_PROPERTIES = List.of("familierelasjon", "foreldreansvar", "vergemaalEllerFremtidsfullmakt");
    static final String UPDATED = "ajourholdstidspunkt";
    static final String EVENT = "hendelse";
    static final String MESSAGE = "melding";
    static final String UNKNOWN_URI = "Ukjent URI";
    static final String BAD_PARAMETER = "Ugyldig parameter";
    static final String AUTHENTICATION_FAILED = "Autentisering feiler";

    static final List<String> CHANGES = List.of(NAME_CHANGED, MOVED, MARITAL_STATUS_CHANGED);
    static final List<String> GIVEN_NAMES = List.of("Alfa", "Bravo", "Charlie", "Delta", "Ekko", "Foxtrot", "Golf", "Hotell", "India", "Juliett");
    static final Set<String> GROUPS = Set.of(PERSON_BASIS, HISTORY, IDENTITY_BASIS, RELATIONS);
    static final Set<String> PROPERTIES = Set.of("adressebeskyttelse", "bibehold", ADDRESS, "brukAvSamiskSpraak",
            "deltBosted", "doedsfall", "falskIdentitet", "familierelasjon", BIRTH, BIRTH_IN_NORWAY, "foreldreansvar",
            "forholdTilSametingetsValgmanntall", "fratattRettsligHandleevne", IDENTIFICATION_NUMBER, IDENTITY,
            "innflytting", GENDER, "kontaktinformasjonForDoedsbo", "legitimasjonsdokument", NAME_PROPERTY, "opphold",
            "oppholdPaaSvalbard", "oppholdsadresse", "postadresse", "postadresseIUtlandet", "preferertKontaktadresse",
            "rettsligHandleevne", MARITAL_STATUS, "statsborgerskap", STATUS, "utenlandskPersonidentifikasjon", "utflytting",
            "utlendingsmyndighetenesIdentifikasjonsnummer", "vergemaalEllerFremtidsfullmakt");

    private final List<String> origins;
    private final MaskinportenIssuer maskinporten;
    private final ScriptedSource source = new ScriptedSource();
    private final Map<String, Integer> jobs = new ConcurrentHashMap<>();

    /**
     * The register at its origins, which takes the tokens Maskinporten issues.
     *
     * @param origins      the origins it answers for, such as {@code https://folkeregisteret.api.skatteetaten.no}
     * @param maskinporten the issuer of the tokens it takes
     */
    public Folkeregisteret(List<String> origins, MaskinportenIssuer maskinporten) {
        this.origins = List.copyOf(origins);
        this.maskinporten = maskinporten;
        source.script(this::respond);
    }

    /**
     * The requests the register got, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return source.lines();
    }

    /**
     * The origins the register answers for.
     *
     * @return the origins
     */
    @Override
    public List<String> origins() {
        return origins;
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        source.serve(exchange);
    }

    // the made-up register

    static String personId(int person) {
        return String.format("%02d%02d%02d%05d", person + 1, 81, 90, 10007 + 31 * person);
    }

    static int person(int sequence) {
        return (sequence - 1) % PERSONS;
    }

    static String type(int sequence) {
        return sequence <= PERSONS ? CREATED : CHANGES.get((sequence - PERSONS - 1) / PERSONS % CHANGES.size());
    }

    // 32 hex digits, the shape of the register's document ids: the first half of a SHA-256
    static String hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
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

    static Map<String, Object> eventOf(int sequence) {
        return ordered(
                "folkeregisteridentifikator", personId(person(sequence)),
                "hendelsetype", type(sequence),
                "hendelsesdokument", eventDocument(sequence),
                "persondokument", personDocument(sequence),
                UPDATED, time(sequence));
    }

    // the event document: egenskapshendelse lists the changed property with its new value (the event list page)
    static Map<String, Object> eventDocumentOf(int sequence) {
        int person = person(sequence);
        String type = type(sequence);
        String entity = entity(type);
        Map<String, Object> change = new LinkedHashMap<>();
        Map<String, Object> value = switch (type) {
            case NAME_CHANGED -> nameOf(person, count(person, type, sequence));
            case MOVED -> addressOf(person, count(person, type, sequence));
            case MARITAL_STATUS_CHANGED -> maritalStatusOf(count(person, type, sequence));
            default -> ordered("foedselsEllerDNummer", personId(person), "identifikatortype", "foedselsnummer", STATUS, "iBruk");
        };
        Map<String, Object> property = ordered("gyldighetstidspunkt", time(sequence), "kilde", "simulert");
        property.putAll(value);
        change.put(entity, property);
        change.put("entitet", entity);
        change.put("entitetsendring", "registrereNy");
        Map<String, Object> event = ordered(
                "folkeregisteridentifikator", personId(person),
                "hendelsestype", type,
                UPDATED, time(sequence),
                "egenskapshendelse", List.of(change));
        return ordered("dokumentidentifikator", eventDocument(sequence), "skjemaversjon", "1.0", EVENT, event);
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

    // the complete extract from a sequence number: the person documents valid at it (each person's last before or at
    // it), then every later one, in order of the events that made them
    static List<String> extract(int from) {
        List<String> documents = new ArrayList<>();
        for (int person = 0; person < PERSONS; person++) {
            int last = lastEventOf(person, from);
            if (last > 0) {
                documents.add(personDocument(last));
            }
        }
        for (int sequence = from + 1; sequence <= EVENTS; sequence++) {
            documents.add(personDocument(sequence));
        }
        return documents;
    }

    static Map<String, Object> property(int sequence, boolean current, Map<String, Object> values) {
        Map<String, Object> property = ordered(UPDATED, time(sequence), "erGjeldende", current, "kilde", "simulert");
        property.putAll(values);
        return property;
    }

    // Which properties the parts ask for, as the data minimising page says. The basis set comes with person-basis, and
    // when no property or group is named. A named property comes with the identity number. Each extended group
    // brings its own properties.
    record Selection(List<String> parts) {

        boolean history() {
            return parts.contains(HISTORY);
        }

        Set<String> properties() {
            Set<String> properties = new LinkedHashSet<>();
            boolean named = false;
            for (String part : parts) {
                if (PROPERTIES.contains(part)) {
                    properties.add(IDENTIFICATION_NUMBER);
                    properties.add(part);
                    named = true;
                } else if (IDENTITY_BASIS.equals(part)) {
                    properties.addAll(IDENTITY_BASIS_PROPERTIES);
                    named = true;
                } else if (RELATIONS.equals(part)) {
                    properties.addAll(RELATION_PROPERTIES);
                    named = true;
                }
            }
            if (parts.contains(PERSON_BASIS) || !named) {
                properties.addAll(BASIS);
            }
            return properties;
        }
    }

    // the person as of the sequence number, with the properties the parts ask for, in the basis set's order; a
    // property the made-up person does not have is left out
    static Map<String, Object> personDocument(int person, int asOf, List<String> parts) {
        Selection selection = new Selection(parts);
        Set<String> wanted = selection.properties();
        Map<String, Supplier<Object>> values = values(person, asOf, selection.history());
        Map<String, Object> document = new LinkedHashMap<>();
        values.forEach((name, value) -> {
            if (wanted.contains(name)) {
                document.put(name, value.get());
            }
        });
        return document;
    }

    // the properties the made-up person has, in the order the basis set names them, and foedselINorge (not in the
    // basis set) last
    static Map<String, Supplier<Object>> values(int person, int asOf, boolean history) {
        int created = person + 1;
        Map<String, Supplier<Object>> values = new LinkedHashMap<>();
        values.put(IDENTIFICATION_NUMBER, () -> List.of(property(created, true, ordered(
                "foedselsEllerDNummer", personId(person), "identifikatortype", "foedselsnummer", STATUS, "iBruk"))));
        values.put(IDENTITY, () -> List.of(property(created, true, ordered("identitetsgrunnlagstatus", "ikkeKontrollert"))));
        values.put(STATUS, () -> List.of(property(created, true, ordered(STATUS, "bosatt"))));
        values.put(MARITAL_STATUS, () -> versions(person, MARITAL_STATUS_CHANGED, asOf, history, Folkeregisteret::maritalStatusOf));
        values.put(BIRTH, () -> List.of(property(created, true, ordered(
                "foedselsdato", String.format("1990-01-%02d", person + 1), "foedselsaar", "1990"))));
        values.put(GENDER, () -> List.of(property(created, true, ordered(GENDER, person % 2 == 0 ? "kvinne" : "mann"))));
        values.put(NAME_PROPERTY, () -> versions(person, NAME_CHANGED, asOf, history, version -> nameOf(person, version)));
        values.put(ADDRESS, () -> versions(person, MOVED, asOf, history, version -> addressOf(person, version)));
        values.put(BIRTH_IN_NORWAY, () -> List.of(property(created, true, ordered("foedekommuneINorge", "0301"))));
        return values;
    }

    static Map<String, Object> nameOf(int person, int version) {
        return ordered("fornavn", GIVEN_NAMES.get(person), "etternavn", version == 0 ? "Simulert" : "Simulert-Endret" + version);
    }

    static Map<String, Object> addressOf(int person, int version) {
        return ordered("vegadresse", ordered(
                "kommunenummer", "0301",
                "adressenavn", "Simuleringsveien",
                "adressenummer", ordered("husnummer", String.valueOf(1 + version + 10 * person)),
                "poststed", ordered("poststedsnavn", "OSLO", "postnummer", "0001")));
    }

    static Map<String, Object> maritalStatusOf(int version) {
        return ordered(MARITAL_STATUS, version % 2 == 0 ? "ugift" : "gift");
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
            case NAME_CHANGED -> NAME_PROPERTY;
            case MOVED -> ADDRESS;
            case MARITAL_STATUS_CHANGED -> MARITAL_STATUS;
            default -> IDENTIFICATION_NUMBER;
        };
    }

    // the service

    static String base(String path) {
        if (path.startsWith(OMH + "/")) {
            return OMH;
        }
        return path.startsWith(BRSV + "/") ? BRSV : null;
    }

    Answer respond(Received request) {
        String path = request.path();
        String base = base(path);
        if (base == null || !"GET".equals(request.method())) {
            return error(404, UNKNOWN_URI);
        }
        Answer refused = refusal(request.header("Authorization"), base);
        if (refused != null) {
            return refused;
        }
        if (!Documents.acceptable(request)) {
            return error(406, "Ugyldig Accept");
        }
        String resource = path.substring(base.length());
        if (resource.endsWith("/")) {
            resource = resource.substring(0, resource.length() - 1);
        }
        Map<String, List<String>> parameters = Documents.query(request);
        boolean xml = Documents.wantsXml(request);
        String[] segments = resource.substring(1).split("/");
        return switch (segments[0]) {
            case "hendelser" -> eventResource(base, segments, parameters, xml);
            case "personer" -> personResource(segments, parameters, xml);
            case "uttrekk" -> extractResource(base, segments, parameters);
            default -> error(404, UNKNOWN_URI);
        };
    }

    // the refusal of a request's credential for a rights package, or null when it is taken
    Answer refusal(String authorization, String base) {
        if (authorization == null) {
            return BRSV.equals(base) ? error(401, AUTHENTICATION_FAILED) : null;
        }
        Optional<String> scope = maskinporten.scopeOf(authorization);
        if (scope.isEmpty()) {
            return error(401, AUTHENTICATION_FAILED);
        }
        if (!List.of(scope.get().split(" ")).contains(BRSV.equals(base) ? SCOPE_BRSV : SCOPE_OMH)) {
            return error(403, "Ugyldig tilgang");
        }
        return null;
    }

    static Answer eventResource(String base, String[] segments, Map<String, List<String>> parameters, boolean xml) {
        if (segments.length != 2) {
            return error(404, UNKNOWN_URI);
        } else if ("feed".equals(segments[1])) {
            return feed(base, parameters, xml);
        }
        Optional<Integer> sequence = find(EVENTS, s -> eventDocument(s).equals(segments[1]));
        return sequence.map(s -> document("dokumentForHendelse", EVENT_NAMESPACE, eventDocumentOf(s), xml))
                .orElseGet(() -> error(404, "Ukjent dokumentid"));
    }

    static Answer feed(String base, Map<String, List<String>> parameters, boolean xml) {
        Long seq = Documents.number(Documents.first(parameters, "seq"));
        if (seq == null) {
            return error(400, BAD_PARAMETER);
        }
        int from = (int) Math.clamp(seq, 1, EVENTS + 1L);
        List<Integer> page = new ArrayList<>();
        for (int sequence = from; sequence <= EVENTS && page.size() < PAGE_SIZE; sequence++) {
            page.add(sequence);
        }
        if (xml) {
            return answer(200, XML, feed(base, seq, page));
        }
        return answer(200, JSON, Documents.toJson(page.stream().map(s -> ordered("sekvensnummer", s, EVENT, eventOf(s))).toList()));
    }

    // the first number from 1 to the last for which the test holds
    static Optional<Integer> find(int last, IntPredicate test) {
        for (int number = 1; number <= last; number++) {
            if (test.test(number)) {
                return Optional.of(number);
            }
        }
        return Optional.empty();
    }

    static Answer personResource(String[] segments, Map<String, List<String>> parameters, boolean xml) {
        List<String> parts = parameters.getOrDefault("part", List.of(PERSON_BASIS));
        if (parts.stream().anyMatch(part -> !GROUPS.contains(part) && !PROPERTIES.contains(part))) {
            return error(406, "Ugyldig part");
        } else if (segments.length == 3 && "arkiv".equals(segments[1])) {
            Optional<Integer> sequence = find(EVENTS, s -> personDocument(s).equals(segments[2]));
            return sequence.map(s -> document("folkeregisterperson", PERSON_NAMESPACE, personDocument(person(s), s, parts), xml))
                    .orElseGet(() -> error(404, "Ukjent dokumentid"));
        } else if (segments.length == 2) {
            Optional<Integer> person = find(PERSONS, p -> personId(p - 1).equals(segments[1]));
            return person.map(p -> document("folkeregisterperson", PERSON_NAMESPACE, personDocument(p - 1, EVENTS, parts), xml))
                    .orElseGet(() -> error(404, "Ukjent person"));
        }
        return error(404, UNKNOWN_URI);
    }

    Answer extractResource(String base, String[] segments, Map<String, List<String>> parameters) {
        if (segments.length == 2 && "komplett".equals(segments[1])) {
            return createJob(base, parameters);
        } else if (segments.length == 4 && "batch".equals(segments[2])) {
            return batch(segments[1], segments[3]);
        }
        return error(404, UNKNOWN_URI);
    }

    Answer createJob(String base, Map<String, List<String>> parameters) {
        Long from = Documents.number(Documents.first(parameters, "feedsekvensnr"));
        if (from == null) {
            return error(400, BAD_PARAMETER);
        }
        int capped = Math.clamp(from, 0, EVENTS);
        String job = UUID.nameUUIDFromBytes(("freg-job-" + base + "-" + capped).getBytes(StandardCharsets.UTF_8)).toString();
        jobs.put(job, capped);
        return answer(200, JSON, Documents.toJson(ordered("jobbId", job, "feilmelding", null)));
    }

    Answer batch(String job, String number) {
        Integer from = jobs.get(job);
        Long batch = Documents.number(number);
        if (from == null) {
            return error(410, "Jobb med jobbid eller batch med batch id eksisterer ikke");
        }
        if (batch == null || batch < 0) {
            return error(400, BAD_PARAMETER);
        }
        List<String> documents = extract(from);
        long first = batch * BATCH_SIZE;
        if (first >= documents.size()) {
            return answer(200, JSON, "{}");
        }
        int start = (int) first;
        List<String> slice = documents.subList(start, Math.min(documents.size(), start + BATCH_SIZE));
        return answer(200, JSON, Documents.toJson(ordered("dokumentidentifikator", slice)));
    }

    static Answer document(String root, String namespace, Map<String, Object> document, boolean xml) {
        if (xml) {
            return answer(200, XML, Documents.toXml(root, namespace, null, document));
        }
        return answer(200, JSON, Documents.toJson(document));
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
            xml.append("    <entry xmlns:ns2=\"").append(EVENT_NAMESPACE).append("\">\n");
            xml.append("        <title>Hendelse</title>\n");
            xml.append("        <id>tag:skatteetaten.no,2026-02-02:").append(EVENT_NAMESPACE).append(':').append(sequence).append("</id>\n");
            xml.append("        <updated>").append(time(sequence)).append("</updated>\n");
            xml.append("        <content type=\"application/xml\">");
            Documents.element(xml, "lagretHendelse", null, "ns2", ordered("sekvensnummer", sequence, EVENT, eventOf(sequence)));
            xml.append("</content>\n    </entry>\n");
        }
        xml.append("</feed>\n");
        return xml.toString();
    }

    static String link(String rel, String href) {
        return "    <link rel='" + rel + "' type='application/atom+xml' href='" + href + "'/>\n";
    }

    static Answer error(int status, String message) {
        return answer(status, JSON, Documents.toJson(ordered("kode", status == 500 ? "FREG-001" : "FREG-" + status, MESSAGE, message)));
    }
}
