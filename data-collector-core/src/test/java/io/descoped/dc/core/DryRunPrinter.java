package io.descoped.dc.core;

import io.descoped.dc.core.executor.DryRun;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Prints the result of a dry run of one page as text an author can read: the request, each item with what it would
 * store and the calls it would make, the calls outside the items, the next paging value, how the page ends, and a
 * failure. A stored content that the result shows as text is printed under its line, each line after {@code | }.
 * <pre>
 * dry run of page
 * request GET https://source.test/list?from=1
 *   accept: application/json
 * item 1
 *   store item (entry) application/json, 10 bytes, sha256:...
 *     state a = x
 *     | {"id":"1"}
 *   call doc(id = 1)
 *     request GET https://source.test/doc/1
 * next 2
 * ends false
 * keep page {"feed":"page","values":"e3b0c44298fc1c14","page":1,"next":2}
 * </pre>
 */
public final class DryRunPrinter {

    private DryRunPrinter() {
    }

    /**
     * The result as text, with the text of each stored content.
     *
     * @param result the result
     * @return the text, a line feed after each line
     */
    public static String print(DryRun.Result result) {
        return print(result, true);
    }

    /**
     * The result as text.
     *
     * @param result   the result
     * @param contents whether a stored content shown as text is printed
     * @return the text, a line feed after each line
     */
    public static String print(DryRun.Result result, boolean contents) {
        StringBuilder text = new StringBuilder();
        text.append("dry run of ").append(result.function()).append('\n');
        request(text, "", result.request());
        for (DryRun.Item item : result.items()) {
            text.append("item ").append(item.position()).append('\n');
            for (DryRun.Stored stored : item.stored()) {
                stored(text, stored, contents);
            }
            calls(text, "  ", item.calls());
        }
        calls(text, "", result.calls());
        if (result.next() != null) {
            text.append("next ").append(result.next()).append('\n');
        }
        if (result.endOfStream()) {
            text.append("end of stream\n");
        }
        if (result.ends() != null) {
            text.append("ends ").append(result.ends()).append('\n');
        }
        if (result.keptPage() != null) {
            text.append("keep page ").append(result.keptPage()).append('\n');
        }
        if (result.redirect() != null) {
            text.append("redirect to ").append(result.redirect()).append('\n');
        }
        if (result.failure() != null) {
            result.failure().lines().forEach(line -> text.append("failure ").append(line).append('\n'));
        }
        return text.toString();
    }

    private static void request(StringBuilder text, String indent, DryRun.SentRequest request) {
        if (request == null) {
            text.append(indent).append("request not made\n");
            return;
        }
        text.append(indent).append("request ").append(request.method()).append(' ').append(request.url()).append('\n');
        if (request.auth() != null) {
            text.append(indent).append("  auth ").append(request.auth()).append(" (not run)\n");
        }
        request.headers().forEach((name, values) -> values.forEach(value ->
                text.append(indent).append("  ").append(name).append(": ").append(value).append('\n')));
    }

    private static void stored(StringBuilder text, DryRun.Stored stored, boolean contents) {
        text.append("  store ").append(stored.key()).append(stored.entry() ? " (entry) " : " (document) ")
                .append(stored.contentType()).append(", ").append(stored.size()).append(" bytes, sha256:")
                .append(stored.sha256()).append('\n');
        stored.state().forEach((name, value) ->
                text.append("    state ").append(name).append(" = ").append(value).append('\n'));
        if (contents && stored.text() != null) {
            stored.text().lines().forEach(line -> text.append("    | ").append(line).append('\n'));
        }
    }

    private static void calls(StringBuilder text, String indent, List<DryRun.ReportedCall> calls) {
        for (DryRun.ReportedCall call : calls) {
            text.append(indent).append("call ").append(call.function()).append('(')
                    .append(arguments(call.arguments())).append(")\n");
            request(text, indent + "  ", call.request());
        }
    }

    private static String arguments(Map<String, Object> arguments) {
        return arguments.entrySet().stream()
                .map(entry -> entry.getKey() + " = " + entry.getValue())
                .collect(Collectors.joining(", "));
    }
}
