package io.descoped.dc.core.handler;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;
import io.descoped.dc.core.executor.SpecificationRun;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Executes a {@code JwtTokenBodyPublisherProducer} node: signs a JWT (RS256) with the key pair of the identity's SSL
 * bundle, with the certificate chain as {@code x5c} header, the identity's issuer, audience and claims, and an
 * expiry of the evaluated time-to-live. The issuer and the time to live are evaluated over the context's variables, where
 * each variable the specification declares or the worker was given is its written text, evaluated; a value the run
 * gave a variable is never evaluated. It binds the token to the node's variable and returns the evaluated token
 * expression as bytes, the {@code BodyPublisherProducer} state.
 */
public class JwtTokenBodyPublisherProducerHandler extends AbstractHandler<JwtTokenBodyPublisherProducer> {

    private static final Logger LOG = LoggerFactory.getLogger(JwtTokenBodyPublisherProducerHandler.class);

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public JwtTokenBodyPublisherProducerHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        // the issuer and the time to live see the declared variables evaluated, and every other variable as it is
        ExecutionContext jwtTokenContext = new ExecutionContext.Builder().of(context).variables(claimVariables(context)).build();

        // create jwt grant
        JwtIdentity jwtIdentity = (JwtIdentity) node.identity();

        JWTCreator.Builder jwtBuilder = JWT.create();

        CertificateFactory certificateFactory = context.services().get(CertificateFactory.class);
        CertificateContext certificateContext = certificateFactory.getCertificateContext(jwtIdentity.headerClaims().sslBundleName());

        KeyPair keyPair = certificateContext.keyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        RSAPrivateKey privateKey = (RSAPrivateKey) keyPair.getPrivate();
        Algorithm algorithm = Algorithm.RSA256(publicKey, privateKey);

        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("alg", jwtIdentity.headerClaims().alg());
        headers.put("x5c", List.of(certificateContext.clientCertificates()).stream().map(this::getEncodedCertificate).toList());
        jwtBuilder.withHeader(headers);

        jwtBuilder.withIssuer(evaluateExpression(jwtTokenContext, jwtIdentity.claims().issuer()));
        jwtBuilder.withAudience(jwtIdentity.claims().audience());

        // custom claims
        for (Map.Entry<String, String> entry : jwtIdentity.claims().claims().entrySet()) {
            jwtBuilder.withClaim(entry.getKey(), entry.getValue());
        }

        String ttl = evaluateExpression(jwtTokenContext, jwtIdentity.claims().timeToLiveInSeconds());
        if (ttl == null || "null".equals(ttl)) {
            throw new IllegalStateException("Jwt time-to-live is NOT defined!");
        }
        long expirationInSeconds = Long.parseLong(ttl);
        OffsetDateTime now = Instant.now().atOffset(ZoneOffset.UTC);
        jwtBuilder.withIssuedAt(now.toInstant());
        jwtBuilder.withExpiresAt(now.plusSeconds(expirationInSeconds).toInstant());
        jwtBuilder.withJWTId(UUID.randomUUID().toString());

        String token = jwtBuilder.sign(algorithm);

        ExecutionContext evalContext = ExecutionContext.of(context);
        evalContext.variable(node.bindTo(), token);

        String jwtGrant = evaluateExpression(evalContext, text(node.token()));

        LOG.info("Produce signed JwtGrant");
        return ExecutionContext.empty().state(BodyPublisherProducer.class, jwtGrant.getBytes());
    }

    byte[] getEncodedCertificate(X509Certificate crt) {
        try {
            crt.checkValidity();
            return crt.getEncoded();
        } catch (CertificateEncodingException | CertificateExpiredException | CertificateNotYetValidException e) {
            throw new RuntimeException(e);
        }
    }

    // The variables the issuer and the time to live are evaluated over: the context's variables as they are, and for
    // each variable the specification declares or the worker was given, its written text evaluated as a template, in
    // the written order, each over the context's variables. A value the run gave a variable (from a response, an
    // execute's input, a paginate) may be data from outside and is never evaluated; a declared value that is not text
    // is used as it is.
    private Map<String, Object> claimVariables(ExecutionContext context) {
        Map<String, Object> variables = new LinkedHashMap<>(context.variables());
        SpecificationRun run = context.services().get(SpecificationRun.class);
        if (run == null) {
            // a producer run without a worker has no declared variables
            return variables;
        }
        run.declaredVariables().forEach((name, declared) -> variables.put(name,
                declared instanceof String text ? evaluateExpression(context, text) : declared));
        return variables;
    }

    // a template: the token, the issuer, the time to live and the declared variables are compiled with the run
    private String evaluateExpression(ExecutionContext context, String text) {
        return CompiledTexts.of(context).template(text).text(ExpressionScope.of(context));
    }

}
