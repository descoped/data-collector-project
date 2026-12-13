package io.descoped.dc.core.api;

import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.Slot;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where a step runs: the variables it reads, the parameters of the specification, the document its queries read, the
 * response of the function it is a step of, and, under an item, the item's slot in the stream. A frame belongs to one
 * thread; a call, an item and an element of an {@code each} run in a new frame made from it. A call gives the function
 * it calls the parameters of the specification and its arguments, nothing else of the frame.
 *
 * @param variables  the variables, which the frame's own steps add to ({@code process})
 * @param parameters the values of the specification's parameters, which every function sees
 * @param document   the document queries read: the function's response, the item, or the element of an
 *                   {@code each}; {@code null} before any request
 * @param response   the response of the function, {@code null} before any request
 * @param slot       the slot of the item the frame is under, or {@code null}
 * @param isItem     whether the frame is the item itself, whose {@code store} stores the item; under a call or in an
 *                   {@code each}, a {@code store} stores the function's response
 * @param retry      the {@code retry while} rule of the nearest {@code get} on the path that has one, or {@code null}
 * @param path       the call path of the frame's function from the start function: the start function's id, and for
 *                   each call on the way, the index of its step and the function it calls ({@link #called}); the
 *                   key of the function's listing is made from it ({@link Listing})
 */
public record Frame(Map<String, Object> variables, Map<String, Object> parameters, Doc document, Fetched response,
                    Slot slot, boolean isItem, Retry retry, String path) {

    /**
     * The frame of a run's start, before any request: its variables are the parameters.
     *
     * @param parameters the values of the specification's parameters
     * @return the frame
     */
    public static Frame start(Map<String, Object> parameters) {
        return start(parameters, parameters);
    }

    /**
     * The frame of a function that runs alone, before any request.
     *
     * @param variables  the function's variables: the parameters and its own
     * @param parameters the values of the specification's parameters
     * @return the frame
     */
    public static Frame start(Map<String, Object> variables, Map<String, Object> parameters) {
        return new Frame(new LinkedHashMap<>(variables), parameters, null, null, null, false, null, "");
    }

    /**
     * The frame of a function that fetched a response.
     *
     * @param variables its variables
     * @param response  its response
     * @param retry     its {@code retry while} rule
     * @return the frame, under the same item as this one
     */
    Frame function(Map<String, Object> variables, Fetched response, Retry retry) {
        return new Frame(new LinkedHashMap<>(variables), parameters, response.document(), response, slot, false,
                retry, path);
    }

    /**
     * The frame of an item.
     *
     * @param variables the item's variables
     * @param item      the item
     * @param itemSlot  its slot
     * @return the frame
     */
    Frame item(Map<String, Object> variables, Doc item, Slot itemSlot) {
        return new Frame(new LinkedHashMap<>(variables), parameters, item, response, itemSlot, true, retry, path);
    }

    /**
     * The frame of an element of an {@code each}.
     *
     * @param element the element
     * @return the frame, with a copy of the variables
     */
    Frame element(Doc element) {
        return new Frame(new LinkedHashMap<>(variables), parameters, element, response, slot, false, retry, path);
    }

    /**
     * The frame a function starts in as the start of a run, or alone: its call path is its id.
     *
     * @param function the function's id
     * @return the frame, with the same variables
     */
    Frame startOf(String function) {
        return new Frame(variables, parameters, document, response, slot, isItem, retry, function);
    }

    /**
     * The frame a call is made from: the call path of the function it calls.
     *
     * @param step     the index of the call's step in the steps of its function, or of the items or each step it is in
     * @param function the id of the function it calls
     * @return the frame, with the same variables
     */
    Frame called(int step, String function) {
        return new Frame(variables, parameters, document, response, slot, isItem, retry,
                path + "#" + step + ">" + function);
    }

    /**
     * The body of the response as a document, which {@code body} reads.
     *
     * @return the document, or {@code null} before any request
     */
    Doc responseDocument() {
        return response == null ? null : response.document();
    }

    /**
     * The bytes of the body of the response.
     *
     * @return the body, or {@code null} before any request
     */
    byte[] body() {
        return response == null ? null : response.body();
    }
}
