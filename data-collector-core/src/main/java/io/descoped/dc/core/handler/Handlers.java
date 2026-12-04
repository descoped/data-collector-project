package io.descoped.dc.core.handler;

import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusRetryWhile;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.Sequence;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.XmlToken;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.document.JqPathParser;
import io.descoped.dc.core.document.JsonTokenParser;
import io.descoped.dc.core.document.XPathParser;
import io.descoped.dc.core.document.XmlTokenParser;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The table of the handlers: the handler of each node type, made with the plan step it executes, and the support
 * handlers (the document parsers of the query types), each registered with its constructor.
 */
public final class Handlers {

    private static final Map<Class<? extends Base>, Function<PlanStep, AbstractHandler<?>>> NODE_HANDLERS = handlers();
    private static final Map<SupportKey, Supplier<?>> SUPPORT_HANDLERS = supportHandlers();

    private Handlers() {
    }

    private static Map<Class<? extends Base>, Function<PlanStep, AbstractHandler<?>>> handlers() {
        Map<Class<? extends Base>, Function<PlanStep, AbstractHandler<?>>> table = new HashMap<>();
        register(table, AddContent.class, AddContentHandler::new);
        register(table, Body.class, BodyHandler::new);
        register(table, BodyContains.class, BodyContainsHandler::new);
        register(table, BodyPublisher.class, BodyPublisherHandler::new);
        register(table, Console.class, ConsoleHandler::new);
        register(table, Delete.class, DeleteHandler::new);
        register(table, Eval.class, EvalHandler::new);
        register(table, Execute.class, ExecuteHandler::new);
        register(table, ForEach.class, ForEachHandler::new);
        register(table, Get.class, GetHandler::new);
        register(table, HttpStatusRetryWhile.class, HttpStatusRetryWhileHandler::new);
        register(table, HttpStatusValidation.class, HttpStatusValidationHandler::new);
        register(table, JqPath.class, JqPathHandler::new);
        register(table, JsonToken.class, JsonTokenHandler::new);
        register(table, JwtTokenBodyPublisherProducer.class, JwtTokenBodyPublisherProducerHandler::new);
        register(table, NextPage.class, NextPageHandler::new);
        register(table, Paginate.class, PaginateHandler::new);
        register(table, Parallel.class, ParallelHandler::new);
        register(table, Post.class, PostHandler::new);
        register(table, Process.class, ProcessHandler::new);
        register(table, Publish.class, PublishHandler::new);
        register(table, Put.class, PutHandler::new);
        register(table, RegEx.class, RegExHandler::new);
        register(table, Sequence.class, SequenceHandler::new);
        register(table, StringBodyPublisherProducer.class, StringBodyPublisherProducerHandler::new);
        register(table, WhenExpressionIsTrue.class, WhenExpressionIsNotTrueHandler::new);
        register(table, WhenVariableIsNull.class, WhenVariableIsNullHandler::new);
        register(table, XPath.class, XPathHandler::new);
        register(table, XmlToken.class, XmlTokenHandler::new);
        return Map.copyOf(table);
    }

    private static Map<SupportKey, Supplier<?>> supportHandlers() {
        Map<SupportKey, Supplier<?>> table = new HashMap<>();
        registerSupport(table, JqPath.class, DocumentParserFeature.class, JqPathParser::new);
        registerSupport(table, JsonToken.class, DocumentParserFeature.class, JsonTokenParser::new);
        registerSupport(table, XPath.class, DocumentParserFeature.class, XPathParser::new);
        registerSupport(table, XmlToken.class, DocumentParserFeature.class, XmlTokenParser::new);
        return Map.copyOf(table);
    }

    private static <N extends Base> void register(Map<Class<? extends Base>, Function<PlanStep, AbstractHandler<?>>> table,
                                                  Class<N> nodeClass,
                                                  Function<PlanStep, ? extends AbstractHandler<N>> constructor) {
        table.put(nodeClass, constructor::apply);
    }

    private static <S> void registerSupport(Map<SupportKey, Supplier<?>> table, Class<? extends Base> nodeClass,
                                            Class<S> selectorClass, Supplier<? extends S> constructor) {
        table.put(new SupportKey(nodeClass, selectorClass), constructor);
    }

    /**
     * Creates the handler of a plan step, registered for the type of the step's node: the node's class, a record.
     *
     * @param step the step
     * @param <N>  the type of the step's node
     * @return a new handler of the step
     * @throws IllegalStateException if no handler is registered for the node's type
     */
    @SuppressWarnings("unchecked") // the handler registered for a node type is an AbstractHandler of that type
    public static <N extends Base> AbstractHandler<N> createHandlerFor(PlanStep step) {
        Class<?> nodeClass = step.node().getClass();
        Function<PlanStep, AbstractHandler<?>> constructor = NODE_HANDLERS.get(nodeClass);
        if (constructor == null) {
            throw new IllegalStateException("No handler is registered for the node type " + nodeClass.getName());
        }
        return (AbstractHandler<N>) constructor.apply(step);
    }

    /**
     * Creates the support handler registered for a node type and a selector class.
     *
     * @param forNodeClass  the node type
     * @param selectorClass the selector class
     * @param <R>           the type of the support handler
     * @return a new support handler
     * @throws IllegalStateException if no support handler is registered for the pair
     */
    @SuppressWarnings("unchecked") // the caller names the support handler's type
    public static <R> R createSupportHandlerFor(Class<? extends Base> forNodeClass, Class<?> selectorClass) {
        Supplier<?> constructor = SUPPORT_HANDLERS.get(new SupportKey(forNodeClass, selectorClass));
        if (constructor == null) {
            throw new IllegalStateException("No " + selectorClass.getName() + " is registered for the node type "
                    + forNodeClass.getName());
        }
        return (R) constructor.get();
    }

    // the node types that have a handler; the test checks the table against the handler classes of this package
    static Set<Class<? extends Base>> nodeTypes() {
        return NODE_HANDLERS.keySet();
    }

    private record SupportKey(Class<?> nodeClass, Class<?> selectorClass) {
    }
}
