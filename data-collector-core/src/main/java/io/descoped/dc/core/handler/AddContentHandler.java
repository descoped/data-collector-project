package io.descoped.dc.core.handler;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Executes an {@code AddContent} node: buffers content in the content store of the flow's topic, under the evaluated
 * position and content key. When the {@code ADD_BODY_CONTENT} state is true it buffers the response body as a
 * document; otherwise it buffers the current page entry's content as a pagination entry, with the node's state
 * evaluated.
 */
public class AddContentHandler extends AbstractNodeHandler<AddContent> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public AddContentHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        CompiledTexts texts = CompiledTexts.of(context);
        ExpressionScope scope = ExpressionScope.of(context);
        String position = texts.expression(text(node.positionVariableExpression())).string(scope);

        PageEntryState pageEntryState = context.state(PageEntryState.class);

        ContentStore contentStore = context.services().get(ContentStore.class);

        boolean bufferResponseBody = Boolean.TRUE.equals(context.state(ParallelHandler.ADD_BODY_CONTENT));

        // evaluate state - single expression for key and multiple expressions for value
        HttpRequestInfo httpRequestInfo = context.state(HttpRequestInfo.class);
        // Limitation: only save state for response-type: entry is supported
        Map<String, Object> evaluatedState = new LinkedHashMap<>();
        if (!bufferResponseBody && !node.state().isEmpty()) {
            evaluateState(texts, scope, evaluatedState);
        }

        String topicName = topic(context);
        if (topicName == null) {
            throw new IllegalStateException("Unable to resolve topic!");
        }

        String contentKey = texts.template(text(node.contentKey())).text(scope, "contentKey");

        byte[] content = bufferResponseBody ? context.state(Response.class).body() : pageEntryState.content;

        // feature request: decompression of 'content' can be handled here.

        if (bufferResponseBody) {
            contentStore.bufferDocument(topicName, position, contentKey, content, httpRequestInfo);
        } else {
            contentStore.bufferPaginationEntryDocument(topicName, position, contentKey, content, httpRequestInfo, evaluatedState);
        }

        return ExecutionContext.empty();
    }

    // a key with an expression is the value of its first expression, which must be a String; a text value is a
    // template
    private void evaluateState(CompiledTexts texts, ExpressionScope scope, Map<String, Object> evaluatedState) {
        for (Map.Entry<String, Object> entry : node.state().entrySet()) {
            String key = (String) texts.expression(entry.getKey()).valueOr(scope, entry.getKey());

            Object value = entry.getValue();

            if (value instanceof String text) {
                value = texts.template(text).text(scope, "state[" + entry.getKey() + "]");
            }

            evaluatedState.put(key, value);
        }
    }
}
