package io.descoped.dc.api.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The diagnostics of one run of {@link ModelChecks}, and the order they are given in: by address, the specification
 * first, then by code, field and message.
 */
final class CheckFindings {

    private static final Comparator<Diagnostic> ORDER = Comparator
            .comparing(Diagnostic::address, Comparator.nullsFirst(CheckFindings::compare))
            .thenComparing(Diagnostic::code)
            .thenComparing(Diagnostic::field, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Diagnostic::message);

    private final List<Diagnostic> diagnostics = new ArrayList<>();
    // what is reported once: a cycle by its functions, a step by its function and its place there
    private final Set<List<Object>> reported = new HashSet<>();
    private boolean tooLarge;

    /**
     * Adds an error.
     *
     * @param code    the code, one of {@link ModelCheckCodes}
     * @param address the address, or {@code null} for the specification
     * @param field   the field, or {@code null}
     * @param message the message, which names ids and names only
     */
    void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }

    /**
     * Adds a warning.
     *
     * @param code    the code, one of {@link ModelCheckCodes}
     * @param address the address, or {@code null} for the specification
     * @param field   the field, or {@code null}
     * @param message the message, which names ids and names only
     */
    void warning(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.warning(code, address, field, message));
    }

    /**
     * Adds an error the first time its key is given, and nothing after.
     *
     * @param key     what makes the finding the same: the code and what it is about
     * @param code    the code
     * @param address the address
     * @param field   the field, or {@code null}
     * @param message the message
     */
    void errorOnce(List<Object> key, String code, StepAddress address, String field, String message) {
        if (reported.add(key)) {
            error(code, address, field, message);
        }
    }

    /**
     * Adds the error of a model larger than the checks follow, once.
     *
     * @param message the message
     */
    void tooLarge(String message) {
        if (!tooLarge) {
            tooLarge = true;
            error(ModelCheckCodes.TOO_LARGE, null, null, message);
        }
    }

    /**
     * Whether the model was larger than the checks follow.
     *
     * @return {@code true} when it was
     */
    boolean isTooLarge() {
        return tooLarge;
    }

    /**
     * The diagnostics, in their order.
     *
     * @return an unmodifiable list
     */
    List<Diagnostic> sorted() {
        return diagnostics.stream().sorted(ORDER).toList();
    }

    // segment by segment: a function before a login before a step before a part, an index or a key; a shorter address
    // first
    private static int compare(StepAddress left, StepAddress right) {
        List<StepAddress.Segment> a = left.segments();
        List<StepAddress.Segment> b = right.segments();
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
            int order = compare(a.get(i), b.get(i));
            if (order != 0) {
                return order;
            }
        }
        return Integer.compare(a.size(), b.size());
    }

    private static int compare(StepAddress.Segment left, StepAddress.Segment right) {
        int order = Integer.compare(rank(left), rank(right));
        if (order != 0) {
            return order;
        }
        return switch (left) {
            case StepAddress.Function(String id) -> id.compareTo(((StepAddress.Function) right).id());
            case StepAddress.Login(String id) -> id.compareTo(((StepAddress.Login) right).id());
            case StepAddress.Step(String field, int index) -> {
                StepAddress.Step step = (StepAddress.Step) right;
                int byField = field.compareTo(step.field());
                yield byField != 0 ? byField : Integer.compare(index, step.index());
            }
            case StepAddress.Part(String field) -> field.compareTo(((StepAddress.Part) right).field());
            case StepAddress.Index(int index) -> Integer.compare(index, ((StepAddress.Index) right).index());
            case StepAddress.Key(String key) -> key.compareTo(((StepAddress.Key) right).key());
        };
    }

    private static int rank(StepAddress.Segment segment) {
        return switch (segment) {
            case StepAddress.Function _ -> 0;
            case StepAddress.Login _ -> 1;
            case StepAddress.Step _ -> 2;
            case StepAddress.Part _ -> 3;
            case StepAddress.Index _ -> 4;
            case StepAddress.Key _ -> 5;
        };
    }
}
