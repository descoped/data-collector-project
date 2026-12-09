package io.descoped.dc.collectors.sirius;

import io.descoped.dc.test.simulator.Documents;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.undertow.server.HttpServerExchange;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.descoped.dc.test.simulator.Documents.JSON;
import static io.descoped.dc.test.simulator.Documents.XML;
import static io.descoped.dc.test.simulator.Documents.send;

/**
 * Skatteetaten's Sirius tax return sharing (skattemelding, stages {@code utkast} and {@code fastsatt}) as the example
 * specifications call it: the old, open API under {@value #BASE}. The event lists follow their first OpenAPI versions
 * on SwaggerHub ({@code skattemelding-utkast-hendelser-api} and {@code skattemelding-fastsatt-hendelser-api} 1.0.0),
 * the tax return lookup and its error codes the archived documentation page {@code reference_skattemelding.html} of
 * datasamarbeid-api-dokumentasjon (2019-08-20), and {@code hendelsetype} the code list {@code hendelsetyper.xml}.
 * Only what the examples exercise is served.
 *
 * <p>The data is made up: {@value #PERSONS} persons with synthetic identity numbers (month plus 80, which no real
 * person has) and {@value #EVENTS} events per stage. Answers:
 * <ul>
 * <li>{@code GET /{stage}/hendelser/?fraSekvensnummer=&antall=}: at most {@code antall} events from
 * {@code fraSekvensnummer} inclusive, as {@code hendelser} XML when the Accept header names XML, else JSON; a short
 * page is the end of the list, and past it the list is empty. A missing or non-positive parameter gets 400 with FA-001
 * to FA-004.</li>
 * <li>{@code GET /{stage}/{rettighetspakke}/{inntektsaar}/{personidentifikator}?gjelderPaaTidspunkt=}: the tax
 * return ({@code skattemeldingUtflatet}). 404 SM-001 for an unknown person, 404 SM-002 when the person has no tax
 * return that year, 410 SM-013 when it was deleted by {@code gjelderPaaTidspunkt} (the last event for it by then is of
 * type {@code slettet}); 400 for a bad rights package
 * (SM-003), identity number (SM-006), year (SM-008, 2018 and 2019 are supported) or time (SM-012). Every
 * {@value #EVERY}th event, from the 7th, names an unknown person, from the 17th a year without a tax return, and from
 * the 27th a deleted one.</li>
 * </ul>
 * A method other than GET gets 405 (its code made up). Errors are {@code feil} ({@code kode}, {@code melding}, {@code korrelasjonsid}), in XML when the Accept header
 * names XML. The client certificate is the credential, which plain HTTP on the test server cannot show, so no request
 * is refused for its credentials. The state (requests) is shared by every test in the JVM, which is safe while test
 * classes run one at a time.
 */
public final class SiriusSimulator implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "sirius";

    static final String BASE = "/api/formueinntekt/skattemelding";
    static final int PERSONS = 40;
    static final int EVENTS = 150;
    static final int EVERY = 30;
    static final Set<String> STAGES = Set.of("utkast", "fastsatt");
    static final Set<String> YEARS = Set.of("2018", "2019");
    static final String RIGHTS_PACKAGE = "ssb";
    static final String EVENT_NAMESPACE = "urn:no:skatteetaten:datasamarbeid:hendelser:v1";
    static final String ERROR_NAMESPACE = "urn:no:skatteetaten:datasamarbeid:feil:v1";
    static final String RETURN_NAMESPACE = "urn:no:skatteetaten:datasamarbeid:skattemeldingutflatet:v2019";
    static final OffsetDateTime FIRST = OffsetDateTime.parse("2026-03-02T08:00:00Z");
    static final String DELETED = "slettet";
    static final String NEW = "ny";
    static final String EVENT_LIST = "hendelser";
    static final String BAD_INPUT = "Ugyldig input";

    private final List<String> requests = new CopyOnWriteArrayList<>();

    SiriusSimulator() {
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
     * Forgets the requests.
     */
    public void reset() {
        requests.clear();
    }

    // the made-up data

    static String personId(int person) {
        return String.format("%02d%02d%02d%05d", person % 28 + 1, 81 + person / 28, 85, 20011 + 37 * person);
    }

    static int person(int sequence) {
        return (sequence - 1) % PERSONS;
    }

    // the event names an identity number no person has
    static boolean unknownPerson(int sequence) {
        return sequence % EVERY == 7;
    }

    // the event names a year the person has no tax return for: odd persons have none for 2019
    static boolean noReturnThatYear(int sequence) {
        return sequence % EVERY == 17;
    }

    static boolean deletion(int sequence) {
        return sequence % EVERY == 27;
    }

    static String identifier(int sequence) {
        return unknownPerson(sequence) ? String.format("%02d%02d%02d%05d", 28, 92, 85, 99000 + sequence) : personId(person(sequence));
    }

    static String year(int sequence) {
        if (noReturnThatYear(sequence)) {
            return "2019";
        }
        return person(sequence) % 2 == 1 ? "2018" : String.valueOf(2018 + sequence % 2);
    }

    static int personOfNoReturn(int sequence) {
        int person = person(sequence);
        return person % 2 == 1 ? person : (person + 1) % PERSONS;
    }

    static Map<String, Object> event(int sequence) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("sekvensnummer", sequence);
        event.put("identifikator", noReturnThatYear(sequence) ? personId(personOfNoReturn(sequence)) : identifier(sequence));
        event.put("gjelderPeriode", year(sequence));
        event.put("registreringstidspunkt", FIRST.plusMinutes(sequence).toString());
        event.put("hendelsetype", deletion(sequence) ? DELETED : NEW);
        return event;
    }

    // the person's number, or -1 for an identity number no person has
    static int personOf(String identifier) {
        for (int person = 0; person < PERSONS; person++) {
            if (personId(person).equals(identifier)) {
                return person;
            }
        }
        return -1;
    }

    // whether the person's tax return for the year was deleted at the time (now when none is given): the last event
    // for it registered by then is of type slettet
    static boolean deletedReturn(String identifier, String year, String time) {
        OffsetDateTime at = time == null || time.isEmpty() ? null : OffsetDateTime.parse(time);
        boolean deleted = false;
        for (int sequence = 1; sequence <= EVENTS && (at == null || !FIRST.plusMinutes(sequence).isAfter(at)); sequence++) {
            Map<String, Object> event = event(sequence);
            if (identifier.equals(event.get("identifikator")) && year.equals(event.get("gjelderPeriode"))) {
                deleted = DELETED.equals(event.get("hendelsetype"));
            }
        }
        return deleted;
    }

    static Map<String, Object> taxReturn(String stage, int person, String year) {
        Map<String, Object> account = new LinkedHashMap<>();
        account.put("kontonummer", String.format("9999%07d", 1000 + person));
        account.put("bankensNavn", "Simulert Bank");
        account.put("innskudd", 10000 + 1000 * person);
        Map<String, Object> taxReturn = new LinkedHashMap<>();
        taxReturn.put("personidentifikator", personId(person));
        taxReturn.put("inntektsaar", year);
        taxReturn.put("stadie", stage);
        taxReturn.put("konto", List.of(account));
        taxReturn.put("formue", 50000 + 2500 * person);
        return taxReturn;
    }

    // the service

    @Override
    public void handle(HttpServerExchange exchange, String path) {
        String query = exchange.getQueryString();
        requests.add(exchange.getRequestMethod() + " " + path + (query.isEmpty() ? "" : "?" + query));
        String resource = path.startsWith(BASE + "/") ? path.substring(BASE.length() + 1) : "";
        if (resource.endsWith("/")) {
            resource = resource.substring(0, resource.length() - 1);
        }
        String[] segments = resource.split("/");
        if (!"GET".equals(exchange.getRequestMethod().toString())) {
            error(exchange, 405, "FA-405", "Bare GET er støttet");
        } else if (!STAGES.contains(segments[0])) {
            error(exchange, 404, "SM-004", "Prosesstype må være fastsatt eller utkast");
        } else if (segments.length == 2 && EVENT_LIST.equals(segments[1])) {
            eventList(exchange, Documents.query(query));
        } else if (segments.length == 4) {
            lookup(exchange, segments, Documents.query(query));
        } else {
            error(exchange, 404, "FA-010", "Fant ingen informasjon");
        }
    }

    static void eventList(HttpServerExchange exchange, Map<String, List<String>> parameters) {
        Long from = Documents.number(Documents.first(parameters, "fraSekvensnummer"));
        Long count = Documents.number(Documents.first(parameters, "antall"));
        if (from == null) {
            error(exchange, 400, "FA-001", "fraSekvensnummer mangler");
        } else if (from <= 0) {
            error(exchange, 400, "FA-002", "fraSekvensnummer må være større enn 0");
        } else if (count == null) {
            error(exchange, 400, "FA-003", "antall mangler");
        } else if (count <= 0) {
            error(exchange, 400, "FA-004", "antall må være større enn 0");
        } else {
            List<Map<String, Object>> events = new ArrayList<>();
            for (long sequence = from; sequence <= EVENTS && events.size() < count; sequence++) {
                events.add(event((int) sequence));
            }
            if (Documents.wantsXml(exchange)) {
                send(exchange, 200, XML, Documents.toXml(EVENT_LIST, EVENT_NAMESPACE, null, Map.of("hendelse", events)));
            } else {
                send(exchange, 200, JSON, Documents.toJson(Map.of(EVENT_LIST, events)));
            }
        }
    }

    static void lookup(HttpServerExchange exchange, String[] segments, Map<String, List<String>> parameters) {
        String stage = segments[0];
        String year = segments[2];
        String identifier = segments[3];
        String time = Documents.first(parameters, "gjelderPaaTidspunkt");
        int person = personOf(identifier);
        if (!RIGHTS_PACKAGE.equals(segments[1])) {
            error(exchange, 400, "SM-003", "Ugyldig rettighetspakke");
        } else if (!identifier.matches("\\d{11}")) {
            error(exchange, 400, "SM-006", "Personidentifikator må være 11 siffer");
        } else if (!YEARS.contains(year)) {
            error(exchange, 400, "SM-008", "Inntektsåret er ikke støttet");
        } else if (time != null && !time.isEmpty() && !validTime(time)) {
            error(exchange, 400, "SM-012", "Ugyldig gjelderPaaTidspunkt");
        } else if (person < 0) {
            error(exchange, 404, "SM-001", "Fant ingen person for personidentifikator");
        } else if ("2019".equals(year) && person % 2 == 1) {
            error(exchange, 404, "SM-002", "Fant ikke noen skattemelding for inntektsåret");
        } else if (deletedReturn(identifier, year, time)) {
            error(exchange, 410, "SM-013", "Skattemeldingen finnes ikke lenger");
        } else if (Documents.wantsXml(exchange)) {
            send(exchange, 200, XML, Documents.toXml("skattemeldingUtflatet", RETURN_NAMESPACE, null, taxReturn(stage, person, year)));
        } else {
            send(exchange, 200, JSON, Documents.toJson(taxReturn(stage, person, year)));
        }
    }

    static boolean validTime(String time) {
        try {
            OffsetDateTime.parse(time);
            return true;
        } catch (DateTimeParseException _) {
            return false;
        }
    }

    // the error body; its correlation id is made from the code, so the answer is the same each time
    static void error(HttpServerExchange exchange, int status, String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("kode", code);
        error.put("melding", message);
        error.put("korrelasjonsid", UUID.nameUUIDFromBytes(("sirius-" + code).getBytes(StandardCharsets.UTF_8)).toString());
        if (Documents.wantsXml(exchange)) {
            send(exchange, status, XML, Documents.toXml("feil", ERROR_NAMESPACE, null, error));
        } else {
            send(exchange, status, JSON, Documents.toJson(error));
        }
    }
}
