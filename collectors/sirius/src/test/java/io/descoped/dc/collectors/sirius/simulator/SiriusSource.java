package io.descoped.dc.collectors.sirius.simulator;

import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.descoped.dc.testkit.simulator.Documents.JSON;
import static io.descoped.dc.testkit.simulator.Documents.XML;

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
 * names XML. The client certificate is the credential, which plain HTTP on the kit's host cannot show, so no request
 * is refused for its credentials. It is a simulated source of one origin ({@link #origins()}), which a case serves
 * ({@code SpecificationCase.serve}); each test makes its own.
 */
public final class SiriusSource implements SimulatedSource {

    /**
     * The path of the tax return sharing, under which each stage has its event list and its tax returns.
     */
    public static final String BASE = "/api/formueinntekt/skattemelding";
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

    private final String origin;
    private final ScriptedSource source = new ScriptedSource();

    /**
     * The tax return sharing at an origin.
     *
     * @param origin its origin, such as {@code https://api.example.com}
     */
    public SiriusSource(String origin) {
        this.origin = origin;
        source.script(SiriusSource::answer);
    }

    /**
     * The requests the source got, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return source.lines();
    }

    // the made-up data

    /**
     * The synthetic identity number of a made-up person.
     *
     * @param person the person, from 0
     * @return the identity number
     */
    public static String personId(int person) {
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

    /**
     * The origin of the tax return sharing.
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

    static Answer answer(Received request) {
        String path = request.path();
        String resource = path.startsWith(BASE + "/") ? path.substring(BASE.length() + 1) : "";
        if (resource.endsWith("/")) {
            resource = resource.substring(0, resource.length() - 1);
        }
        String[] segments = resource.split("/");
        boolean xml = Documents.wantsXml(request);
        if (!"GET".equals(request.method())) {
            return error(xml, 405, "FA-405", "Bare GET er støttet");
        } else if (!STAGES.contains(segments[0])) {
            return error(xml, 404, "SM-004", "Prosesstype må være fastsatt eller utkast");
        } else if (segments.length == 2 && EVENT_LIST.equals(segments[1])) {
            return eventList(xml, Documents.query(request));
        } else if (segments.length == 4) {
            return lookup(xml, segments, Documents.query(request));
        }
        return error(xml, 404, "FA-010", "Fant ingen informasjon");
    }

    static Answer eventList(boolean xml, Map<String, List<String>> parameters) {
        Long from = Documents.number(Documents.first(parameters, "fraSekvensnummer"));
        Long count = Documents.number(Documents.first(parameters, "antall"));
        if (from == null) {
            return error(xml, 400, "FA-001", "fraSekvensnummer mangler");
        } else if (from <= 0) {
            return error(xml, 400, "FA-002", "fraSekvensnummer må være større enn 0");
        } else if (count == null) {
            return error(xml, 400, "FA-003", "antall mangler");
        } else if (count <= 0) {
            return error(xml, 400, "FA-004", "antall må være større enn 0");
        }
        List<Map<String, Object>> events = new ArrayList<>();
        for (long sequence = from; sequence <= EVENTS && events.size() < count; sequence++) {
            events.add(event((int) sequence));
        }
        if (xml) {
            return Documents.answer(200, XML, Documents.toXml(EVENT_LIST, EVENT_NAMESPACE, null, Map.of("hendelse", events)));
        }
        return Documents.answer(200, JSON, Documents.toJson(Map.of(EVENT_LIST, events)));
    }

    static Answer lookup(boolean xml, String[] segments, Map<String, List<String>> parameters) {
        String stage = segments[0];
        String year = segments[2];
        String identifier = segments[3];
        String time = Documents.first(parameters, "gjelderPaaTidspunkt");
        int person = personOf(identifier);
        if (!RIGHTS_PACKAGE.equals(segments[1])) {
            return error(xml, 400, "SM-003", "Ugyldig rettighetspakke");
        } else if (!identifier.matches("\\d{11}")) {
            return error(xml, 400, "SM-006", "Personidentifikator må være 11 siffer");
        } else if (!YEARS.contains(year)) {
            return error(xml, 400, "SM-008", "Inntektsåret er ikke støttet");
        } else if (time != null && !time.isEmpty() && !validTime(time)) {
            return error(xml, 400, "SM-012", "Ugyldig gjelderPaaTidspunkt");
        } else if (person < 0) {
            return error(xml, 404, "SM-001", "Fant ingen person for personidentifikator");
        } else if ("2019".equals(year) && person % 2 == 1) {
            return error(xml, 404, "SM-002", "Fant ikke noen skattemelding for inntektsåret");
        } else if (deletedReturn(identifier, year, time)) {
            return error(xml, 410, "SM-013", "Skattemeldingen finnes ikke lenger");
        } else if (xml) {
            return Documents.answer(200, XML, Documents.toXml("skattemeldingUtflatet", RETURN_NAMESPACE, null,
                    taxReturn(stage, person, year)));
        }
        return Documents.answer(200, JSON, Documents.toJson(taxReturn(stage, person, year)));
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
    static Answer error(boolean xml, int status, String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("kode", code);
        error.put("melding", message);
        error.put("korrelasjonsid", UUID.nameUUIDFromBytes(("sirius-" + code).getBytes(StandardCharsets.UTF_8)).toString());
        if (xml) {
            return Documents.answer(status, XML, Documents.toXml("feil", ERROR_NAMESPACE, null, error));
        }
        return Documents.answer(status, JSON, Documents.toJson(error));
    }
}
