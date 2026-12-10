package io.descoped.dc.core;

import io.descoped.dc.core.CaseRunner.CaseOutcome;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Made-up cases ({@link CaseGenerator}), each run on the engine: every case keeps the guarantees of the stream
 * ({@link CaseGuarantees}), with its fault and after its resume. A case that breaks one is made as small as it can be ({@link CaseShrinker}), and the
 * failure shows its seed and number, the text of its specification, the script of its source and its outcome;
 * {@code -Dcomparison.seed=... -Dcomparison.case=...} runs it again alone.
 * <p>
 * Made-up crawls ({@link CaseGenerator#crawl}) run the same way: each run's stream and page topic must be those of the
 * reference ({@link CrawlOracle}), also after its fault and its resume, whatever its places; a crawl that breaks a
 * guarantee is made smaller, and {@code -Dcomparison.seed=... -Dcomparison.crawl=...} runs it again alone.
 * <p>
 * Every made-up crawl that ends is recrawled on its unchanged site, and the recrawl is held to the crawl
 * ({@link CrawlRunner.Recrawls}).
 * <p>
 * Made-up cases of more than one listing ({@link ListingGenerator}: a list then a feed, two lists, two feeds, a job
 * created again with a new id) run three times on one topic, with a fault, resumed, and after the source grew, each
 * held to the reference ({@link ListingOracle}); {@code -Dcomparison.seed=... -Dcomparison.listing=...} runs one
 * again alone, {@code -Dcomparison.listings=...} more.
 */
@ExtendWith(TestServerExtension.class)
class GeneratedCasesTest {

    @Inject
    TestServer testServer;

    @Test
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    void thatEveryCaseKeepsTheGuaranteesOfTheStream() throws InterruptedException {
        CaseRunner runner = new CaseRunner(testServer);
        CaseCoverage coverage = new CaseCoverage();
        List<Integer> broken = new ArrayList<>();
        GeneratedCase first = null;
        String firstMessage = null;
        for (int number : CaseGenerator.numbers()) {
            GeneratedCase generated = CaseGenerator.generate(CaseGenerator.seed(), number);
            coverage.count(generated);
            CaseOutcome outcome = runner.run(generated);
            List<String> guarantees = CaseGuarantees.broken(generated, outcome);
            if (!guarantees.isEmpty()) {
                broken.add(number);
                if (first == null) {
                    first = generated;
                    firstMessage = CaseGuarantees.message(generated, guarantees, outcome);
                }
            }
        }
        if (first != null) {
            GeneratedCase smallest = CaseShrinker.shrink(first, candidate -> breaks(runner, candidate));
            CaseOutcome outcome = runner.run(smallest);
            List<String> guarantees = CaseGuarantees.broken(smallest, outcome);
            // a case that breaks by timing may not break again: then what it broke the first time is all there is
            fail(broken.size() + " cases break the guarantees: " + broken + "\nthe first, made smaller:\n"
                    + (guarantees.isEmpty()
                    ? "it did not break again (it depends on timing); as it broke the first time:\n" + firstMessage
                    : CaseGuarantees.message(smallest, guarantees, outcome)));
        }
        if (CaseGenerator.coversTheDefault()) {
            assertEquals(List.of(), coverage.missing(), "the cases cover every shape and every kind of fault: " + coverage.counts());
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.MINUTES)
    void thatEveryCrawlKeepsTheGuaranteesOfTheStream() throws InterruptedException {
        CrawlRunner runner = new CrawlRunner(testServer);
        CaseCoverage coverage = CaseCoverage.ofCrawls();
        List<Integer> broken = new ArrayList<>();
        GeneratedCrawl first = null;
        String firstMessage = null;
        for (int number : CaseGenerator.crawlNumbers()) {
            GeneratedCrawl generated = CaseGenerator.crawl(CaseGenerator.seed(), number);
            coverage.count(generated);
            CrawlRunner.CrawlOutcome outcome = runner.run(generated);
            List<String> guarantees = CaseGuarantees.broken(generated, outcome);
            if (!guarantees.isEmpty()) {
                broken.add(number);
                if (first == null) {
                    first = generated;
                    firstMessage = CaseGuarantees.message(generated, guarantees, outcome);
                }
            }
        }
        if (first != null) {
            GeneratedCrawl smallest = CaseShrinker.shrink(first, candidate -> breaks(runner, candidate));
            CrawlRunner.CrawlOutcome outcome = runner.run(smallest);
            List<String> guarantees = CaseGuarantees.broken(smallest, outcome);
            // a crawl that breaks by timing may not break again: then what it broke the first time is all there is
            fail(broken.size() + " crawls break the guarantees: " + broken + "\nthe first, made smaller:\n"
                    + (guarantees.isEmpty()
                    ? "it did not break again (it depends on timing); as it broke the first time:\n" + firstMessage
                    : CaseGuarantees.message(smallest, guarantees, outcome)));
        }
        if (CaseGenerator.coversTheDefaultCrawls()) {
            assertEquals(List.of(), coverage.missing(), "the crawls cover every line, outcome, fate, sitemap and"
                    + " kind of fault: " + coverage.counts());
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.MINUTES)
    void thatARecrawlOfEveryCrawlsUnchangedSiteGivesTheCrawlUnchanged() throws InterruptedException {
        CrawlRunner runner = new CrawlRunner(testServer);
        List<String> broken = new ArrayList<>();
        int recrawled = 0;
        int resumed = 0;
        int notModified = 0;
        for (int number : CaseGenerator.crawlNumbers()) {
            GeneratedCrawl generated = CaseGenerator.crawl(CaseGenerator.seed(), number);
            CrawlRunner.Recrawls recrawls = runner.recrawl(generated);
            if (recrawls == null) {
                continue;
            }
            recrawled++;
            resumed += recrawls.resumed() == null ? 0 : 1;
            notModified += (int) recrawls.again().stream().stream()
                    .filter(message -> message.crawlRecord().path("status").asInt() == 304).count();
            List<String> wrong = recrawls.broken();
            if (!wrong.isEmpty() && broken.add(generated + " " + wrong.getFirst()) && broken.size() == 1) {
                broken.add(generated.describe() + "\n" + recrawls);
            }
        }
        assertEquals(List.of(), broken);
        if (CaseGenerator.coversTheDefaultCrawls()) {
            assertTrue(recrawled > CaseGenerator.CRAWLS / 2 && resumed > 5 && notModified > 100,
                    "the recrawls cover resumes and 304: " + recrawled + ", " + resumed + ", " + notModified);
        }
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void thatEveryListingCaseWritesEachPositionOnceAcrossItsHandOvers() throws InterruptedException {
        List<String> broken = new ArrayList<>();
        for (int number : ListingGenerator.numbers()) {
            ListingGenerator.ListingCase listingCase = ListingGenerator.generate(CaseGenerator.seed(), number);
            List<String> wrong = ListingOracle.broken(testServer, listingCase);
            if (!wrong.isEmpty() && broken.add(number + " " + wrong.getFirst()) && broken.size() == 1) {
                broken.add(listingCase.describe() + "\n" + String.join("\n", wrong));
            }
        }
        assertEquals(List.of(), broken);
    }

    private static boolean breaks(CrawlRunner runner, GeneratedCrawl generated) {
        try {
            return !CaseGuarantees.broken(generated, runner.run(generated)).isEmpty();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean breaks(CaseRunner runner, GeneratedCase generated) {
        try {
            return !CaseGuarantees.broken(generated, runner.run(generated)).isEmpty();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
