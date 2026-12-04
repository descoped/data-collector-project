package io.descoped.dc.core.lower;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.ResponsePredicate;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.PAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The rules of the lowering that the examples show only in part: how a duration is given back as an amount and a
 * unit, and how the accepts of a request become one status validation.
 */
class LoweringRulesTest {

    @Test
    void aDurationIsAWholeAmountOfTheLargestUnitItIsAWholeNumberOf() {
        assertEquals(Optional.of(new Values.Amount(15, TimeUnit.SECONDS)), Values.amount(Duration.ofSeconds(15)));
        assertEquals(Optional.of(new Values.Amount(90, TimeUnit.SECONDS)), Values.amount(Duration.ofSeconds(90)));
        assertEquals(Optional.of(new Values.Amount(2, TimeUnit.MINUTES)), Values.amount(Duration.ofSeconds(120)));
        assertEquals(Optional.of(new Values.Amount(1, TimeUnit.HOURS)), Values.amount(Duration.ofHours(1)));
        assertEquals(Optional.of(new Values.Amount(1500, TimeUnit.MILLISECONDS)),
                Values.amount(Duration.ofMillis(1500)));
        assertEquals(Optional.of(new Values.Amount(1, TimeUnit.NANOSECONDS)), Values.amount(Duration.ofNanos(1)));
        assertEquals(Optional.empty(), Values.amount(Duration.ofHours(Integer.MAX_VALUE + 1L)));
    }

    // a range gives the codes it holds that today's nodes know; a code accepted whatever the body in one accept is
    // accepted whatever the body, also when another accept has a condition for it
    @Test
    void theAcceptsOfARequestAreOneStatusValidation() {
        AcceptWhen when = new AcceptWhen(LoweringDiagnosticsTest.jq(".code"), List.of("A", "B"));
        List<Accept> accepts = List.of(
                new Accept(List.of(new StatusRange(200, 299)), null),
                new Accept(List.of(new StatusRange(404, 404), new StatusRange(410, 410)), when),
                new Accept(List.of(new StatusRange(410, 410)), null));
        Get get = (Get) Lowering.lower(LoweringDiagnosticsTest.specification(LoweringDiagnosticsTest.request(
                PAGE, Method.GET, null, null, accepts))).orElseThrow().functions().get(PAGE);
        HttpStatusValidation validation = (HttpStatusValidation) get.responseValidators().getFirst();
        Map<HttpStatus, List<ResponsePredicate>> success = validation.success();
        assertEquals(List.of(200, 201, 202, 203, 204, 205, 206, 404, 410),
                success.keySet().stream().map(HttpStatus::code).toList());
        assertEquals(2, success.get(HttpStatus.HTTP_NOT_FOUND).size());
        assertEquals(List.of(), success.get(HttpStatus.HTTP_GONE));
        assertEquals(List.of(), success.get(HttpStatus.HTTP_OK));
        assertEquals(List.of(), validation.failed());
    }

    @Test
    void withoutAnAcceptOnly200IsAccepted() {
        Get get = (Get) Lowering.lower(LoweringDiagnosticsTest.specification(LoweringDiagnosticsTest.get()))
                .orElseThrow().functions().get(PAGE);
        assertEquals(List.of(new HttpStatusValidation(Map.of(HttpStatus.HTTP_OK, List.of()), List.of())),
                get.responseValidators());
    }
}
