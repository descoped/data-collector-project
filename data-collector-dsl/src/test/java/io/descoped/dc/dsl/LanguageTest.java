package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.language.WordBuilder;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tables of the language: no feature takes a word of the core or of another feature, every word stands in a
 * block a feature defines and says what it means, and the parser reads each block by its table.
 */
class LanguageTest {

    private static final Version ONE = Version.of(1);

    private static Feature language(String name) {
        return Feature.queryLanguage(name, ONE, name + " query", "A query.", new Feature.Queries("A value.", false,
                false, true), List.of());
    }

    private static Feature functions(String name) {
        return Feature.functions(name, ONE, "Functions.", List.of(new FeatureFunction("f", "A function.", List.of(),
                "text")), List.of());
    }

    @Test
    void theCoreApiAndTheQueryLanguagesOfDcTakeNoWordTwice() {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(language("jq"));
        features.add(language("xpath"));
        features.add(language("regex"));
        features.add(language("css"));
        features.add(functions("sign"));
        Language language = new Language(features);
        Map<String, String> owners = new HashMap<>();
        for (Feature feature : language.features()) {
            for (Word word : feature.words()) {
                String owner = owners.putIfAbsent(word.word(), feature.name());
                assertTrue(owner == null || owner.equals(feature.name()), word.word() + " is a word of " + owner
                        + " and of " + feature.name());
            }
        }
        assertEquals(CoreFeature.NAME, language.ownerOf("topic").name());
        assertEquals(ApiFeature.NAME, language.ownerOf("items").name());
        assertEquals("jq", language.ownerOf("jq").name());
    }

    @Test
    void aFeatureThatTakesAWordOfTheCoreOrOfAnotherFeatureIsRefused() {
        List<Feature> builtIn = BuiltIn.LANGUAGE.features();
        for (String taken : List.of("topic", "uses", "parameter", "items", "get", "body", "next")) {
            List<Feature> features = new ArrayList<>(builtIn);
            features.add(language(taken));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new Language(features), taken);
            assertTrue(refused.getMessage().contains("is a keyword of"), refused.getMessage());
        }
        List<Feature> twice = new ArrayList<>(builtIn);
        twice.add(language("jq"));
        twice.add(functions("jq"));
        assertThrows(IllegalArgumentException.class, () -> new Language(twice));
        for (String later : BuiltIn.LANGUAGE.reserved()) {
            List<Feature> features = new ArrayList<>(builtIn);
            features.add(language(later));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new Language(features), later);
            assertTrue(refused.getMessage().contains("is reserved"), refused.getMessage());
        }
    }

    @Test
    void everyWordStandsInABlockAndSaysWhatItMeans() {
        for (Feature feature : BuiltIn.LANGUAGE.features()) {
            assertNotNull(feature.meaning(), feature.name());
            for (Word word : feature.words()) {
                assertFalse(word.meaning() == null || word.meaning().isBlank(), word.word() + " says what it means");
                Block block = BuiltIn.LANGUAGE.block(word.in());
                if (block != null) {
                    assertTrue(word.order() < Math.max(1, block.sections().size()), word.word() + " in "
                            + block.name() + " stands in a section of its block");
                    for (String excluded : word.excludes()) {
                        assertNotNull(BuiltIn.LANGUAGE.word(word.in(), excluded), word.word() + " excludes "
                                + excluded + ", a word of " + word.in());
                    }
                }
            }
            for (Block block : feature.blocks()) {
                if (block.atLeastOne() != null) {
                    assertFalse(BuiltIn.LANGUAGE.group(block.name(), block.atLeastOne()).isEmpty(), block.name()
                            + " must have a " + block.atLeastOne() + ", a group of its words");
                }
            }
        }
    }

    @Test
    void everyCodeOfAFeatureHasAMeaningAndTheConformanceCodesAreTheCores() {
        for (Feature feature : BuiltIn.LANGUAGE.features()) {
            for (DiagnosticCode code : feature.codes()) {
                assertFalse(code.meaning().isBlank(), code.code());
            }
        }
        List<String> core = CoreFeature.FEATURE.codes().stream().map(DiagnosticCode::code).toList();
        assertTrue(core.containsAll(SpecCodes.ALL), "the core lists every code of conformance");
        assertTrue(core.containsAll(SyntaxCodes.ALL), "the core lists every code of the syntax");
    }

    // auth builds on api, crawl and journey: a request, a feed, a crawl and a request of a journey take its auth line,
    // and the blocks of a login by requests take api's request words, which stay api's; a feature may do neither with
    // a feature it does not build on
    @Test
    void aBlockOfAuthTakesTheRequestWordsOfApiWhichStayApis() {
        Language language = BuiltIn.LANGUAGE;
        assertEquals(List.of(ApiFeature.NAME, CrawlFeature.NAME, JourneyFeature.NAME),
                AuthFeature.FEATURE.buildsOn());
        assertEquals(AuthFeature.NAME, language.ownerOf("auth").name());
        assertEquals(AuthFeature.NAME, language.owner(language.word(ApiFeature.REQUEST, "auth")).name());
        assertEquals(AuthFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY_REQUEST, "auth")).name());
        assertEquals(AuthFeature.NAME, language.owner(language.word(AuthFeature.LOGIN_REQUEST, "expires")).name());
        for (String word : List.of("get", "post", "put", "delete", "header")) {
            assertEquals(ApiFeature.NAME, language.owner(language.word(AuthFeature.LOGIN, word)).name(), word);
        }
        for (String word : List.of("header", "signed", "body", "part", "retry", "accept", "next")) {
            assertEquals(ApiFeature.NAME, language.owner(language.word(AuthFeature.LOGIN_REQUEST, word)).name(),
                    word);
        }
        assertEquals(AuthFeature.NAME, language.blockOwner(AuthFeature.LOGIN).name());
        assertEquals(List.of(), language.words(AuthFeature.OAUTH).stream()
                .filter(word -> !language.owner(word).name().equals(AuthFeature.NAME)).toList(), "oauth takes none");

        Word get = language.word(AuthFeature.LOGIN, "get");
        Block block = new Block("other-block", "the other block", "A block.", List.of("the lines"), null, List.of());
        Word inOther = new Word("get", "other-block", "line", 0, List.of(), false, true, List.of(), null, "A word.",
                List.of(), 0);
        List<Feature> takesFromNoBase = List.of(CoreFeature.FEATURE, ApiFeature.FEATURE, domain(List.of(), block,
                List.of(), List.of(new Feature.Taken(ApiFeature.NAME, inOther))));
        IllegalArgumentException notABase = assertThrows(IllegalArgumentException.class,
                () -> new Language(takesFromNoBase));
        assertTrue(notABase.getMessage().contains("takes get"), notABase.getMessage());
        List<Feature> takesIntoAnother = List.of(CoreFeature.FEATURE, ApiFeature.FEATURE, CrawlFeature.FEATURE,
                JourneyFeature.FEATURE,
                AuthFeature.FEATURE, domain(List.of(ApiFeature.NAME), block, List.of(),
                        List.of(new Feature.Taken(ApiFeature.NAME, get))));
        IllegalArgumentException notItsBlock = assertThrows(IllegalArgumentException.class,
                () -> new Language(takesIntoAnother));
        assertTrue(notItsBlock.getMessage().contains("not a block of its own"), notItsBlock.getMessage());
        Word inRequest = new Word("other", ApiFeature.REQUEST, "line", 0, List.of(), false, true, List.of(), null,
                "A word.", List.of(), 0);
        List<Feature> addsToNoBase = List.of(CoreFeature.FEATURE, ApiFeature.FEATURE, domain(List.of(), block,
                List.of(inRequest), List.of()));
        IllegalArgumentException notBuilt = assertThrows(IllegalArgumentException.class,
                () -> new Language(addsToNoBase));
        assertTrue(notBuilt.getMessage().contains("does not build on"), notBuilt.getMessage());
        List<Feature> authAlone = List.of(CoreFeature.FEATURE, AuthFeature.FEATURE);
        assertThrows(IllegalArgumentException.class, () -> new Language(authAlone),
                "auth without api, which it builds on");
    }

    // conformance holds the rule: a word of auth needs auth on the uses line, and a login by requests, whose block
    // takes api's words, needs api
    @Test
    void aWordOfAuthNeedsAuthAndALoginByRequestsNeedsApi() {
        List<SyntaxDiagnostic> noAuth = SpecificationParser.parse("t.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  auth login oauth {
                    issuer "https://i.example/"
                    grant jwt bearer
                  }
                  get f "/f" {
                    auth login
                  }
                }
                """).diagnostics();
        assertEquals(List.of(SpecCodes.NOT_IN_USES), noAuth.stream().map(SyntaxDiagnostic::code).toList());
        assertTrue(noAuth.getFirst().message().startsWith("'auth' is a keyword of the feature auth"),
                noAuth.getFirst().message());
        List<SyntaxDiagnostic> noApi = SpecificationParser.parse("t.dc", """
                specification S "s" {
                  uses auth 1
                  topic "t"
                  auth login {
                    post "/token" {}
                    header a = "b"
                  }
                }
                """).diagnostics();
        List<SyntaxDiagnostic> notInUses = noApi.stream()
                .filter(diagnostic -> diagnostic.code().equals(SpecCodes.NOT_IN_USES)).toList();
        assertEquals(1, notInUses.size(), noApi::toString);
        assertEquals(5, notInUses.getFirst().span().line(), "at post, the first word of api, in the login");
        assertTrue(notInUses.getFirst().message().startsWith("'post' is a keyword of the feature api"),
                notInUses.getFirst().message());
    }

    // crawl builds on api and takes one of its words, fetch; auth builds on crawl too and adds its auth line to the
    // crawl's block; a crawl, and its auth line, need their features on the uses line
    @Test
    void aCrawlIsAWordOfCrawlWhoseBlockTakesTheAuthLineOfAuth() {
        Language language = BuiltIn.LANGUAGE;
        assertEquals(List.of(CoreFeature.NAME, ApiFeature.NAME, CrawlFeature.NAME, JourneyFeature.NAME,
                        AuthFeature.NAME),
                language.features().stream().map(Feature::name).toList());
        assertEquals(List.of(ApiFeature.NAME), CrawlFeature.FEATURE.buildsOn());
        assertEquals(List.of(ApiFeature.FETCH), CrawlFeature.FEATURE.takes().stream()
                .map(taken -> taken.word().word()).toList());
        assertEquals(ApiFeature.NAME, language.owner(language.word(CrawlFeature.CRAWL, ApiFeature.FETCH)).name());
        assertEquals(CrawlFeature.NAME, language.owner(language.word(CoreFeature.SPECIFICATION, "crawl")).name());
        assertEquals(AuthFeature.NAME, language.owner(language.word(CrawlFeature.CRAWL, "auth")).name());
        // in the order of the tables: crawl's words, auth's line, then the words taken
        assertEquals(List.of("within", "sitemaps", "follow", "keep", "pages", "revisit", "robots", "auth", "fetch"),
                language.words(CrawlFeature.CRAWL).stream().map(Word::word).toList());
        assertFalse(language.reserved().contains("crawl"), "crawl is a word of crawl 1 now");
        assertFalse(language.reserved().contains("follow"), "follow is a word of crawl 1 now");

        List<SyntaxDiagnostic> noCrawl = SpecificationParser.parse("t.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  crawl site "https://example.org/" {
                    auth login
                    within "https://example.org/"
                    sitemaps from robots
                  }
                }
                """).diagnostics();
        assertEquals(List.of(SpecCodes.NOT_IN_USES, SpecCodes.NOT_IN_USES), noCrawl.stream()
                .map(SyntaxDiagnostic::code).toList());
        assertTrue(noCrawl.get(0).message().startsWith("'crawl' is a keyword of the feature crawl"),
                noCrawl.get(0).message());
        assertTrue(noCrawl.get(1).message().startsWith("'auth' is a keyword of the feature auth"),
                noCrawl.get(1).message());
    }

    // journey builds on api and takes its fetch line, its request words, its restart line and its steps, which stay
    // api's; auth adds a login from a journey and the auth line of a request of a journey; a journey, and a login from
    // one, need their features on the uses line
    @Test
    void aJourneyIsAWordOfJourneyWhoseBlockTakesTheFetchAndTheStepsOfApi() {
        Language language = BuiltIn.LANGUAGE;
        assertEquals(List.of(ApiFeature.NAME), JourneyFeature.FEATURE.buildsOn());
        assertEquals(List.of(ApiFeature.FETCH, "get", "post", "put", "delete", "header", "signed", "body", "part",
                        "retry", "accept", "next", "restart", "call", ApiFeature.ITEMS, ApiFeature.EACH, "store",
                        "process"),
                JourneyFeature.FEATURE.takes().stream().map(taken -> taken.word().word()).toList());
        assertEquals(JourneyFeature.NAME, language.owner(language.word(CoreFeature.SPECIFICATION, "journey")).name());
        assertEquals(ApiFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY, ApiFeature.FETCH)).name());
        assertEquals(ApiFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY, ApiFeature.ITEMS)).name());
        assertEquals(ApiFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY, "get")).name());
        assertEquals(ApiFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY_REQUEST, "next")).name());
        assertEquals(JourneyFeature.NAME, language.owner(language.word(JourneyFeature.JOURNEY_REQUEST, "wait"))
                .name());
        assertFalse(language.word(JourneyFeature.JOURNEY, ApiFeature.FETCH).required(),
                "a journey by requests has no fetcher: the reader asks one of a journey in a browser");
        // in the order of the tables: journey's words, then the words taken
        assertEquals(List.of("go", "type", "click", "select", "wait", "fetch", "get", "post", "put", "delete",
                "restart", "call", "items", "each", "store", "process"), language.words(JourneyFeature.JOURNEY).stream()
                .map(Word::word).toList());
        assertEquals(AuthFeature.NAME, language.owner(language.word(AuthFeature.FROM_JOURNEY, AuthFeature.FOR))
                .name());

        List<SyntaxDiagnostic> noJourney = SpecificationParser.parse("t.dc", """
                specification S "s" {
                  uses api 1, css 1, browser 1
                  topic "t"
                  auth bank from login
                  journey login "https://example.org/" {
                    fetch with browser()
                    click css 'button'
                  }
                }
                """).diagnostics();
        assertEquals(List.of(SpecCodes.NOT_IN_USES, SpecCodes.NOT_IN_USES), noJourney.stream()
                .map(SyntaxDiagnostic::code).toList());
        assertTrue(noJourney.get(0).message().startsWith("'auth' is a keyword of the feature auth"),
                noJourney.get(0).message());
        assertTrue(noJourney.get(1).message().startsWith("'journey' is a keyword of the feature journey"),
                noJourney.get(1).message());
    }

    // a domain feature named other, of one block, with the words and the taken words given
    private static Feature domain(List<String> buildsOn, Block block, List<Word> words, List<Feature.Taken> takes) {
        List<Word> all = new ArrayList<>(words);
        all.add(new Word("other-word", block.name(), "line", 0, List.of(), false, true, List.of(), null, "A word.",
                List.of(), 0));
        return new Feature("other", ONE, Feature.Kind.DOMAIN, "Other", "Another.", buildsOn, null, List.of(block),
                List.of(), all, takes, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void theParserReadsEachBlockByItsTable() {
        // a required word missing, a word that stands once written twice, two words that exclude each other, and a
        // word out of the order of its block's sections
        String text = """
                specification S "s" {
                  uses api 1, auth 1, jq 1
                  topic "t"
                  topic "u"
                  source "https://example.org" {
                    certificate "bundle"
                    header a = "b"
                  }
                  auth id oauth {
                    issuer "https://i.example/"
                  }
                  post f "/f" {
                    body text "x"
                    part a = "y"
                    store f
                  }
                }
                """;
        List<String> codes = SpecificationParser.parse("table.dc", text).diagnostics().stream()
                .map(SyntaxDiagnostic::code).toList();
        assertEquals(List.of(SyntaxCodes.REPEATED, SyntaxCodes.OUT_OF_ORDER, SyntaxCodes.MISSING,
                SyntaxCodes.EXCLUDED), codes);
    }

    // a connector made of one word in its function's block, to break one rule at a time
    private static Feature connector(String name, List<String> buildsOn, List<Block> blocks, List<Word> words,
                                     List<Feature.Taken> takes, List<DiagnosticCode> codes) {
        return Feature.connector(name, Version.of(1), "A connector", "Reads a made-up API.", buildsOn, blocks, words,
                takes, codes);
    }

    private static Block block(String name) {
        return new Block(name, "the block", "A block.", List.of("the lines"), null, List.of());
    }

    private static Word line(String in, Part... parts) {
        return WordBuilder.word("read", in, "line", 0).follows(parts).means("Reads.").build();
    }

    private static String refused(Feature connector) {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(connector);
        return assertThrows(IllegalArgumentException.class, () -> new Language(features)).getMessage();
    }

    @Test
    void aConnectorIsHeldToTheRulesThatLetOneGrammarReadIt() {
        List<Block> one = List.of(block("shop"));
        Word read = line("shop", Part.named("item", "string", "an item"));
        assertTrue(refused(connector("shop", List.of(), one, List.of(read), List.of(), List.of()))
                .endsWith("builds on api, has a name of the language and reserves no keyword"));
        assertTrue(refused(connector("shop", List.of("api"), List.of(block("store")), List.of(), List.of(),
                List.of())).endsWith("has the block of its function first, named as the connector"));
        assertTrue(refused(connector("shop", List.of("api"), List.of(block("shop"), block("aisle")), List.of(read),
                List.of(), List.of())).contains("names every other block shop-<block>, not aisle"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(read), List.of(),
                List.of(new DiagnosticCode("other.code", "A code.")))).contains("not other.code"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.slot("string",
                "an item"))), List.of(), List.of())).contains("has a slot without a name"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop",
                Part.named("item", "string", "an item"), Part.named("item", "number", "a count"))), List.of(),
                List.of())).contains("named item twice"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.named("item", "query",
                "a query"))), List.of(), List.of())).contains("not query"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.sign("+"))),
                List.of(), List.of())).contains("not +"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop",
                Part.option(Part.named("item", "string", "an item")))), List.of(), List.of()))
                .contains("starts an option with a keyword or a sign"));
        // a slot that names a login of auth: the connector builds on auth
        Word withLogin = line("shop", Part.keyword("with"), Part.named("buyer", "login", "a login"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(withLogin), List.of(), List.of()))
                .contains("builds on auth, since read has a slot of the kind login"));
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(connector("shop", List.of("api", "auth"), one, List.of(withLogin), List.of(), List.of()));
        assertEquals("shop", new Language(features).feature("shop").name());
    }

    @Test
    void aConnectorIsHeldToTheRulesOfTheChoicesRepeatsAndBlocksOfItsWords() {
        List<Block> one = List.of(block("shop"));
        Word read = line("shop", Part.named("item", "string", "an item"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.choice(
                List.of(Part.named("a", "string", "a")), List.of(Part.named("b", "number", "b"))))), List.of(),
                List.of())).contains("at most one that starts with a slot"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.choice(
                List.of(Part.keyword("all")), List.of(Part.keyword("all"), Part.keyword("now"))))), List.of(),
                List.of())).contains("with different keywords"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.repeat(Part.repeat(
                Part.named("a", "string", "a"))))), List.of(), List.of())).contains("holds only keywords, signs and"
                + " slots in it"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.repeat(Part.keyword("a"),
                Part.keyword("b")))), List.of(), List.of())).contains("one slot at least"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop",
                Part.option(Part.keyword("from"), Part.named("a", "string", "a")),
                Part.option(Part.keyword("from"), Part.named("b", "string", "b")))), List.of(), List.of()))
                .contains("starts two with from"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(line("shop", Part.opens("shop"))),
                List.of(), List.of())).contains("opens a block of its own, but its function's"));
        List<Block> two = List.of(block("shop"), block("shop-aisle"));
        assertTrue(refused(connector("shop", List.of("api"), two, List.of(line("shop", Part.opens("shop-aisle"),
                Part.keyword("now"))), List.of(), List.of())).contains("as the last part of a keyword"));
        assertTrue(refused(connector("shop", List.of("api"), two, List.of(line("shop", Part.opens("shop-aisle")),
                WordBuilder.word("aisle", "shop-aisle", "line", 0).follows(Part.opens("shop-aisle"))
                        .means("Opens itself.").build()), List.of(), List.of()))
                .contains("has no block that opens itself, as shop-aisle does"));
        assertTrue(refused(connector("shop", List.of("api"), one, List.of(WordBuilder.word("pages", "request", "line",
                0).means("A word in another feature's block.").build()), List.of(), List.of()))
                .contains("has its keywords in its own blocks"));
        assertTrue(refused(connector("shop", List.of("api", "crawl"), one, List.of(read),
                List.of(new Feature.Taken("crawl", CrawlFeature.FEATURE.words().getFirst())), List.of()))
                .contains("takes no keyword but auth's login line"));
        // a name of a built-in feature, a word of one, or a function word is no connector's name
        assertTrue(refused(connector("topic", List.of("api"), List.of(block("topic")), List.of(line("topic",
                Part.named("a", "string", "a"))), List.of(), List.of()))
                .contains("the keyword topic of topic is a keyword of core"));
    }

    // an empty repeat is no part: it is refused where it is made, so no rule of the language meets one, an alternative
    // of a choice that starts with a repeat among them
    @Test
    void aRepeatRepeatsOnePartAtLeast() {
        assertEquals("a repeat repeats one part at least", assertThrows(IllegalArgumentException.class,
                () -> new Part.Repeat(List.of(), ",")).getMessage());
        assertThrows(IllegalArgumentException.class, Part::repeat);
    }

    // a connector's own words are scoped to its blocks: two connectors share one, and one may be a word of another
    // feature or a word kept for later
    @Test
    void aConnectorsOwnWordsAreItsOwnInItsBlocksAlone() {
        Feature shop = connector("shop", List.of("api"), List.of(block("shop")), List.of(
                WordBuilder.word("get", "shop", "line", 0).follows(Part.named("path", "string", "a path"))
                        .means("A word of api.").build(),
                WordBuilder.word("if", "shop", "line", 0).means("A word kept for later.").build()),
                List.of(), List.of());
        Feature market = connector("market", List.of("api"), List.of(block("market")), List.of(
                WordBuilder.word("get", "market", "line", 0).means("A word of shop too.").build()),
                List.of(), List.of());
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(shop);
        features.add(market);
        Language language = new Language(features);
        assertEquals("api", language.ownerOf("get").name());
        assertEquals("shop", language.owner(language.word("shop", "get")).name());
        assertEquals("market", language.owner(language.word("market", "get")).name());
        assertTrue(language.taken("shop"));
    }
}
