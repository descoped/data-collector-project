package io.descoped.dc.core.handler;

import io.descoped.dc.api.Builders;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.builder.BodyContainsBuilder;
import io.descoped.dc.api.node.builder.HttpStatusValidationBuilder;
import io.descoped.dc.api.node.builder.ResponsePredicateBuilder;
import io.descoped.dc.test.plan.PlanSteps;
import io.descoped.dc.core.http.HttpErrorException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpStatusValidationHandlerTest {

    static List<ValidatorPredicate> httpStatusValidationBuilderProvider() {
        List<ValidatorPredicate> validators = new ArrayList<>();
        validators.add(new ValidatorPredicate(200, null, null));
        validators.add(new ValidatorPredicate(404, "SM-001", new BodyContainsBuilder(Builders.xpath("/feil/kode"), "SM-001")));
        validators.add(new ValidatorPredicate(404, "SM-002", new BodyContainsBuilder(Builders.xpath("/feil/kode"), "SM-002")));
        return validators;
    }

    public static Response mockResponse(ValidatorPredicate validatorPredicate) {
        return new Response() {
            @Override
            public String url() {
                return "http://example.com";
            }

            @Override
            public Headers headers() {
                return new Headers();
            }

            @Override
            public int statusCode() {
                return validatorPredicate.statusCode;
            }

            @Override
            public byte[] body() {
                return validatorPredicate.statusCode == 200 ? new byte[0] :
                        ("<?xml version='1.0' encoding='UTF-8'?>" +
                                "<feil xmlns=\"urn:no:skatteetaten:datasamarbeid:feil:v1\">" +
                                "  <kode>" + validatorPredicate.errorCode + "</kode>" +
                                "</feil>"
                        ).getBytes();
            }

            @Override
            public <R> Optional<BodyHandler<R>> bodyHandler() {
                return Optional.empty();
            }

            @Override
            public Optional<Response> previousResponse() {
                return Optional.empty();
            }
        };
    }

    @Test
    void allValidators() {
        assertDoesNotThrow(() -> {
            HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
            for (ValidatorPredicate validatorPredicate : httpStatusValidationBuilderProvider()) {
                if (validatorPredicate.builder == null) {
                    builder.success(validatorPredicate.statusCode);
                } else {
                    builder.success(validatorPredicate.statusCode, validatorPredicate.builder);
                }

                HttpStatusValidationHandler handler = new HttpStatusValidationHandler(PlanSteps.of(builder.build()));

                Response mockResponse = mockResponse(validatorPredicate);

                ExecutionContext context = ExecutionContext.empty().state(Response.class, mockResponse);
                handler.execute(context);
            }
        }, "Validator did not succeed with validation rules!");
    }

    @ParameterizedTest
    @MethodSource("httpStatusValidationBuilderProvider")
    void eachValidator(ValidatorPredicate validatorPredicate) {
        assertDoesNotThrow(() -> {
            HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
            if (validatorPredicate.builder == null) {
                builder.success(validatorPredicate.statusCode);
            } else {
                builder.success(validatorPredicate.statusCode, validatorPredicate.builder);
            }
            HttpStatusValidationHandler handler = new HttpStatusValidationHandler(PlanSteps.of(builder.build()));

            Response mockResponse = mockResponse(validatorPredicate);

            ExecutionContext context = ExecutionContext.empty().state(Response.class, mockResponse);
            handler.execute(context);

        }, "Validator did not succeed with validation rules!");
    }

    @Test
    void validateSuccess() {
        assertDoesNotThrow(() -> {
            HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
            builder.successRange(200, 299);
            HttpStatusValidationHandler handler = new HttpStatusValidationHandler(PlanSteps.of(builder.build()));
            handler.execute(ExecutionContext.empty().state(Response.class, mockResponse(new ValidatorPredicate(200, null, null))));
        }, "Validator did not succeed with 200");
    }

    @Test
    void validateFailure() {
        HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
        builder.successRange(200, 299);
        HttpStatusValidationHandler handler = new HttpStatusValidationHandler(PlanSteps.of(builder.build()));
        ExecutionContext context = ExecutionContext.empty()
                .state(Request.class, Request.newRequestBuilder().GET().url("http://example.com").build())
                .state(Response.class, mockResponse(new ValidatorPredicate(500, null, null)));
        assertThrows(HttpErrorException.class, () -> handler.execute(context), "Validator did not fail for 500");
    }

    // a server may answer with a code HttpStatus does not list (429): it is refused and reported as any other, with
    // its number; before, the report itself failed with "HttpStatusCode is not supported" (A8)
    @Test
    void thatACodeThatIsNotKnownIsRefusedAndReportedWithItsNumber() {
        HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
        builder.success(200);
        HttpStatusValidationHandler handler = new HttpStatusValidationHandler(PlanSteps.of(builder.build()));
        ExecutionContext context = ExecutionContext.empty()
                .state(Request.class, Request.newRequestBuilder().GET().url("http://example.com").build())
                .state(Response.class, mockResponse(new ValidatorPredicate(429, null, null)));

        HttpErrorException refused = assertThrows(HttpErrorException.class, () -> handler.execute(context));

        assertTrue(refused.getMessage().contains("[429]"), refused.getMessage());
    }

    // as the SKE specifications declare it: a 404 is a success when its body names one of the allowed errors
    static HttpStatusValidationHandler notFoundAllowedFor(String... errorCodes) {
        HttpStatusValidationBuilder builder = new HttpStatusValidationBuilder();
        builder.success(200);
        for (String code : errorCodes) {
            builder.success(404, new BodyContainsBuilder(Builders.xpath("/feil/kode"), code));
        }
        return new HttpStatusValidationHandler(PlanSteps.of(builder.build()));
    }

    static ExecutionContext notFound(String errorCode) {
        return ExecutionContext.empty()
                .state(Request.class, Request.newRequestBuilder().GET().url("http://example.com").build())
                .state(Response.class, mockResponse(new ValidatorPredicate(404, errorCode, null)));
    }

    @Test
    void thatAStatusWithPredicatesIsASuccessWhenOneHolds() {
        HttpStatusValidationHandler handler = notFoundAllowedFor("SM-001", "SM-002");
        assertDoesNotThrow(() -> handler.execute(notFound("SM-001")));
        assertDoesNotThrow(() -> handler.execute(notFound("SM-002")));
        ExecutionContext other = notFound("SM-003");
        assertThrows(HttpErrorException.class, () -> handler.execute(other), "a 404 with another error is a failure");
    }

    static class ValidatorPredicate {
        final int statusCode;
        final String errorCode;
        final ResponsePredicateBuilder builder;

        ValidatorPredicate(int statusCode, String errorCode, ResponsePredicateBuilder builder) {
            this.statusCode = statusCode;
            this.errorCode = errorCode;
            this.builder = builder;
        }
    }
}
