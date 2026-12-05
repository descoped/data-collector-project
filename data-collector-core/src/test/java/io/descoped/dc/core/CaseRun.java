package io.descoped.dc.core;

import java.util.List;
import java.util.stream.Collectors;

/**
 * What a caller sees of one run of a made-up case: how it ended, the stream and its pages after it, and the requests
 * the source got.
 *
 * @param end      how the run ended: {@code COMPLETED}, {@code FAILED}, {@code CANCELED}, {@code HUNG} (it did not end
 *                 within its time) or {@code REFUSED} (the worker was not built)
 * @param causes   the failure and its causes, outermost first, each as its class's simple name and its message
 * @param stream   the messages of the topic, in stream order
 * @param pages    the messages of {@code <topic>-pages}, in stream order
 * @param requests the requests the source got, each as {@link CaseRunner#request} writes it, sorted: two threads may send at
 *                 the same moment
 */
record CaseRun(String end, List<String> causes, List<StreamMessage> stream, List<StreamMessage> pages,
               List<String> requests) {

    /**
     * A run that ended as completed.
     */
    static final String COMPLETED = "COMPLETED";

    /**
     * A run that failed.
     */
    static final String FAILED = "FAILED";

    /**
     * A run that was stopped.
     */
    static final String CANCELED = "CANCELED";

    /**
     * A run that did not end within its time.
     */
    static final String HUNG = "HUNG";

    /**
     * The content key of the manifest, as the rawdata store keeps it.
     */
    static final String MANIFEST = "manifest.json=";

    /**
     * The content key of the {@code store} in an entry's {@code each}, which stores the page.
     */
    static final String PAGE_PART = "part=";

    CaseRun {
        causes = List.copyOf(causes);
        stream = List.copyOf(stream);
        pages = List.copyOf(pages);
        requests = List.copyOf(requests);
    }

    /**
     * The positions of the stream, in order.
     *
     * @return the positions
     */
    List<String> positions() {
        return stream.stream().map(StreamMessage::position).toList();
    }

    /**
     * The positions of the kept pages, in order.
     *
     * @return the positions
     */
    List<String> pagePositions() {
        return pages.stream().map(StreamMessage::position).toList();
    }

    @Override
    public String toString() {
        return end + (causes.isEmpty() ? "" : " " + causes)
                + "\n    stream " + positions()
                + "\n    pages " + pagePositions()
                + "\n    requests " + requests.size() + ":\n      " + String.join("\n      ", requests)
                + "\n    messages:\n      " + stream.stream().map(StreamMessage::toString).collect(Collectors.joining("\n      "));
    }

    /**
     * A message of a topic: its position, and each content key with its content as text (the manifest without the
     * values that differ between two runs of one engine).
     *
     * @param position the position
     * @param contents the contents, in the order of the message
     */
    record StreamMessage(String position, List<String> contents) {

        StreamMessage {
            contents = List.copyOf(contents);
        }

        /**
         * What the run stored of the entry, the same whichever page it came on: the message without its manifest,
         * which names the request of the page and the length of its answer, and with the content of a {@code store}
         * in the entry's {@code each} written as its key only, since that stores the page as the source sent it (X14
         * in docs/new-engine.md). A run that meets a fault in a page, or a resume that asks for a page from where it
         * starts, stores the entry from another answer of the page.
         *
         * @return the message
         */
        StreamMessage stored() {
            return new StreamMessage(position, contents.stream()
                    .filter(content -> !content.startsWith(MANIFEST))
                    .map(content -> content.startsWith(PAGE_PART) ? PAGE_PART : content)
                    .toList());
        }

        @Override
        public String toString() {
            return position + " " + contents;
        }
    }
}
