package io.descoped.dc.api.model;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static java.util.Map.entry;

// models built by hand: two follow their example specifications in examples/specs line by line, the third has every
// kind and every optional part
final class Models {

    static final String JQ = "jq";
    static final String XPATH = "xpath";
    private static final String NEXT_PAGE = "nextPage";
    private static final String AUTHORIZATION = "Authorization";
    private static final String ALTINN = "altinn";
    private static final String POSITION = "position";
    private static final String TOKEN = "token";
    private static final String BASE_URL = "baseURL";
    private static final String ENTRY = "entry";

    private Models() {
    }

    // enhetsregisteret-test-spec.dc
    static Specification enhetsregisteretTest() {
        Map<String, Value> variables = new LinkedHashMap<>();
        variables.put(BASE_URL, new Template("https://data.brreg.no/enhetsregisteret/api"));
        variables.put(NEXT_PAGE, new Expression("cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1"));
        variables.put("pageSize", new Literal(20L));

        Paginate loop = new Paginate("loop-pages-until-done", new Cursor("fromPage", NEXT_PAGE), new IsNull(NEXT_PAGE),
                30, true, call("enheter-page"));

        Request page = get("enheter-page", "${baseURL}/enheter/?page=${fromPage}&size=${pageSize}", Map.of(), List.of(),
                List.of(
                        new Items(jq("._embedded.enheter[]"), jq(".organisasjonsnummer"), Map.of(),
                                List.of(store("enhet"))),
                        new Next(NEXT_PAGE, new Eval(jq(".page.number"), "currentPageNumber",
                                new Expression("currentPageNumber + 1")))));

        return new Specification("Enhetsregisteret", "Collect enhetsregiseret", "enhetsregister", 499L,
                ordered(entry("accept", List.of(new Template("application/json")))), variables, null, List.of(), List.of(),
                functions(loop, page), "loop-pages-until-done");
    }

    // altinn3-test-spec.dc
    static Specification altinn3Test() {
        Map<String, Value> variables = new LinkedHashMap<>();
        variables.put("appId", new Expression("ENV.'ssb.altinn.appId'"));
        variables.put("clientId", new Expression("ENV.'maskinporten.clientId'"));
        variables.put("jwtGrantTimeToLiveInSeconds", new Expression("ENV.'maskinporten.jwtGrant.expiration'"));

        JwtIdentity maskinporten = new JwtIdentity("maskinporten", "ssb-test-certs", new Expression("clientId"),
                new Template("https://ver2.maskinporten.no/"),
                new Template("altinn:serviceowner/instances.read altinn:serviceowner/instances.write"),
                new Expression("jwtGrantTimeToLiveInSeconds"),
                ordered(entry("resource", new Template("https://tt02.altinn.no/maskinporten-api/"))));

        Login altinn = new Login(ALTINN, List.of(
                new LoginRequest(Method.POST, new Template("https://ver2.maskinporten.no/token/api/v1/token"), Map.of(),
                        new Form(new Template("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer"
                                + "&assertion=${JWT_GRANT}"), new Sign("maskinporten", "JWT_GRANT")),
                        null, List.of(), List.of(new Next("maskinportenToken", jq(".access_token"))),
                        jq(".expires_in")),
                new LoginRequest(Method.GET,
                        new Template("https://platform.tt02.altinn.no/authentication/api/v1/exchange/maskinporten"),
                        ordered(entry("Content-Type", List.of(new Template("plain/text"))),
                                entry(AUTHORIZATION, List.of(new Template("Bearer ${maskinportenToken}")))),
                        null, null, List.of(), List.of(new Next("altinnToken", new ResponseBody())), null)),
                ordered(entry(AUTHORIZATION, List.of(new Template("Bearer ${altinnToken}")))));

        Request page = new Request("page", Method.GET,
                new Template("https://platform.tt02.altinn.no/storage/api/v1/instances?org=ssb&appId=${appId}"),
                ALTINN, Map.of(), null, null, List.of(),
                List.of(new Items(jq(".instances[]"),
                        new LanguageQuery("regex", "([^\\/]+$)", jq(".id"), Map.of()),
                        ordered(entry("ownerPartyId", jq(".instanceOwner.partyId"))),
                        List.of(
                                new Store(new Template(ENTRY), ordered(
                                        entry("ownerPartyId", new Expression("ownerPartyId")),
                                        entry("instanceGuid", new Expression(POSITION)),
                                        entry("ackURL", new Template("https://platform.tt02.altinn.no/storage/api/v1/sbl/"
                                                + "instances/${ownerPartyId}/${position}")))),
                                new Each(jq(".data[]"), List.of(new Call("download-file", ordered(
                                        entry("dataId", jq(".id")),
                                        entry("instanceGuid", jq(".instanceGuid"))),
                                        List.of())))))));

        Request downloadFile = new Request("download-file", Method.GET, new Template(
                "https://platform.tt02.altinn.no/storage/api/v1/instances/${ownerPartyId}/${instanceGuid}/data/${dataId}"),
                ALTINN, ordered(entry("Accept", List.of(new Template("application/xml")))), null, null,
                List.of(new Accept(List.of(code(200), code(404), code(500)), null)),
                List.of(store("file-${dataId}")));

        return new Specification("ALTINN-TEST", "Altinn 3", "altinn-test", null, Map.of(), variables, null,
                List.of(maskinporten), List.of(altinn), functions(page, downloadFile), "page");
    }

    // every kind and every optional part, at least once
    static Specification everyKind() {
        Map<String, Value> variables = new LinkedHashMap<>();
        variables.put(BASE_URL, new Template("http://localhost/api"));
        variables.put(TOKEN, null);
        variables.put("start", new Expression("contentStream.lastOrInitialPosition(0)"));
        variables.put("pageSize", new Literal(-25L));
        variables.put("verbose", new Literal(true));

        JwtIdentity signer = new JwtIdentity("signer", "signer-certs", new Expression("clientId"),
                new Template("https://auth.example/"), new Template("read write"), new Template("30"),
                ordered(entry("resource", new Template("https://api.example/")),
                        entry("tenant", new Expression("tenantId"))));

        Request signIn = new Request("sign-in", Method.POST, new Template("${baseURL}/token"), null,
                ordered(entry("Content-Type", List.of(new Template("text/plain")))),
                new Text(new Template("assertion=${GRANT}"), new Sign("signer", "GRANT")),
                null,
                List.of(new Accept(List.of(new StatusRange(200, 206), code(304)), null),
                        new Accept(List.of(code(404)),
                                new AcceptWhen(jq(".code"), List.of("gone", "moved")))),
                List.of(new Call("upload", ordered(entry(TOKEN, jq(".access_token")), entry("raw", new ResponseBody())),
                        List.of())));

        Login login = new Login("api", List.of(
                new LoginRequest(Method.POST, new Template("${baseURL}/oauth/token"),
                        ordered(entry("Accept", List.of(new Template("application/json")))),
                        new Form(new Template("grant_type=client_credentials&assertion=${GRANT}"),
                                new Sign("signer", "GRANT")),
                        null, List.of(new Accept(List.of(code(200)), null)),
                        List.of(new Next("grant", jq(".access_token"))), jq(".expires_in")),
                new LoginRequest(Method.GET, new Template("${baseURL}/exchange"),
                        ordered(entry("Authorization", List.of(new Template("Bearer ${grant}")))), null,
                        new Retry(503, Duration.ofSeconds(1)), List.of(),
                        List.of(new Next("token", new ResponseBody())), null)),
                ordered(entry("Authorization", List.of(new Template("Bearer ${token}")))));

        Request upload = new Request("upload", Method.PUT, new Template("${baseURL}/upload"), "api", Map.of(),
                new Multipart(List.of(
                        new Part("meta", null, new Template("{}"), null),
                        new Part("file", new Template("${name}.csv"), new Expression("content"), "ISO-8859-1"))),
                new Retry(503, Duration.ofSeconds(2)), List.of(),
                List.of(new Call("form-post", Map.of(), List.of(TOKEN))));

        Request formPost = new Request("form-post", Method.POST, new Template("${baseURL}/form"), null, Map.of(),
                new Form(new Template("a=b&token=${token}"), null), null, List.of(),
                List.of(call("loop")));

        Paginate loop = new Paginate("loop", new Cursor("from", "start"), new IsTrue(new Expression("from > 10")), 5,
                true, new Call("page", Map.of(), List.of(TOKEN)));

        Request page = get("page", "${baseURL}/page?from=${from}", Map.of(), List.of(), List.of(
                new Items(jq(".items[]"), jq(".id"), ordered(entry("name", jq(".name"))), List.of(
                        new Store(new Template("item"), ordered(
                                entry("name", new Expression("name")),
                                entry("url", new Template("${baseURL}/items/${position}")))),
                        new Each(jq(".children[]"), List.of(
                                new ProcessStep("child-processor", List.of("childId", "childName")),
                                new Console())))),
                new Next("start", new Eval(jq(".next"), "nextFrom", new Expression("cast.toLong(nextFrom) + 1"))),
                new Next("checked", new Eval(null, null, new Expression("now()"))),
                new Next("selected", new LanguageQuery(JQ, ".x[] | select(.a == $a and .b == $b)", null,
                        ordered(entry("a", "a"), entry("b", TOKEN)))),
                new Next("last", new LanguageQuery("regex", "[0-9]+",
                        new LanguageQuery(XPATH, "/feed/link/@href", null, Map.of()), Map.of())),
                call("stream-loop")));

        Paginate streamLoop = new Paginate("stream-loop", new Cursor("marker", "nextMarker"), new IsNull("nextMarker"),
                0, false, call("stream"));

        Request stream = new Request("stream", Method.DELETE, new Template("${baseURL}/stream"), null, Map.of(), null, null,
                List.of(), List.of(
                new Items(new StreamItems(StreamFormat.JSON), jq(".id"), Map.of(), List.of(store(ENTRY))),
                new Items(new StreamItems(StreamFormat.XML), new LanguageQuery(XPATH, "/entry/id", null, Map.of()),
                        Map.of(), List.of(store(ENTRY)))));

        return new Specification("EVERY-KIND", "Every kind", "every-kind", 1000L,
                ordered(entry("accept", List.of(new Template("application/json"), new Template("application/xml"))),
                        entry("X-Trace", List.of(new Expression("traceId")))),
                variables, "client-certs", List.of(signer), List.of(login),
                functions(signIn, upload, formPost, loop, page, streamLoop, stream), "sign-in");
    }

    static LanguageQuery jq(String text) {
        return new LanguageQuery(JQ, text, null, Map.of());
    }

    static Call call(String target) {
        return new Call(target, Map.of(), List.of());
    }

    static Store store(String key) {
        return new Store(new Template(key), Map.of());
    }

    static StatusRange code(int code) {
        return new StatusRange(code, code);
    }

    static Request get(String id, String url, Map<String, List<Value>> headers, List<Accept> accept, List<Step> steps) {
        return new Request(id, Method.GET, new Template(url), null, headers, null, null, accept, steps);
    }

    static Map<String, Function> functions(Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return byId;
    }

    // the types of the package, from its compiled classes, by name
    static List<Class<?>> types() {
        Path directory = Path.of("target/classes", Models.class.getPackageName().replace('.', '/'));
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(file -> file.endsWith(".class") && !file.contains("$") && !file.startsWith("package-info"))
                    .map(file -> Models.class.getPackageName() + "." + file.substring(0, file.length() - ".class".length()))
                    .sorted()
                    .<Class<?>>map(Models::type)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Class<?> type(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    // a map in the order of its entries
    @SafeVarargs
    static <V> Map<String, V> ordered(Map.Entry<String, ? extends V>... entries) {
        Map<String, V> map = new LinkedHashMap<>();
        for (Map.Entry<String, ? extends V> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return map;
    }
}
