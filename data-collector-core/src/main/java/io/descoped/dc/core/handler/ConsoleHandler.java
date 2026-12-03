package io.descoped.dc.core.handler;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.security.Masking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * Executes a {@code Console} node: logs at debug level the response's URL and status code, the context's variables
 * (masked) and the current entry's content or the response body.
 */
public class ConsoleHandler extends AbstractNodeHandler<Console> {

    private static final Logger LOG = LoggerFactory.getLogger(ConsoleHandler.class);

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public ConsoleHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        super.execute(context);
        Response response = context.state(Response.class);
        PageEntryState pageEntryState = context.state(PageEntryState.class);

        Masking masking = Masking.of(context.services().get(ConfigurationMap.class));
        String variables = masking.variables(context.variables()).entrySet().stream()
                .map(entry -> String.format("%s=%s", entry.getKey(), entry.getValue()))
                .collect(Collectors.joining(", "));

        String url = response == null ? "N/A" : Masking.url(response.url());
        int statusCode = response == null ? -1 : response.statusCode();
        byte[] responseBody = response == null ? new byte[0] : response.body();
        byte[] body = pageEntryState == null ? responseBody : pageEntryState.content;
        String bodyText = body == null ? "" : new String(body, StandardCharsets.UTF_8);

        LOG.debug("\nState:\n\tURL [{}]: {}\n\tVariables: {}\n\tBody: {}", statusCode, url, variables, bodyText);

        return ExecutionContext.empty();
    }

}
