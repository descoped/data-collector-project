package io.descoped.dc.core.limits;

import io.descoped.dc.core.limits.Spending.Charge;
import io.descoped.dc.core.limits.Spending.Earliest;
import io.descoped.dc.core.limits.Spending.Key;
import io.descoped.dc.core.limits.Spending.Spend;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Made-up cases of the budgets of one host on one instance, each run on {@link Spending} on a virtual clock, one
 * thread, and held to an oracle that works out from the case alone what may have been spent: seeded random budgets
 * (rolling or fixed, one or two windows), attempts with costs on up to four places, cost lines whose answers add units
 * or give some back, the source's word (what is left, when it renews) and holds. For each budget, the oracle requires
 * that the units spent in every span of its window (every aligned window when it is fixed), between the renewals the
 * source said, are at most the budget, but for what answers added past the reserve their attempts held (the reserve
 * the oracle works out itself: the most one answer of the line added within the longest window before the attempt
 * started); that what was spent after a word of the source is at most what it said was left, until it renewed; that
 * no attempt started in a hold; that the rate clock was kept (a burst of a sixtieth, then the mean rate); and that
 * every reserve was given back.
 * <p>
 * A case that breaks it is made smaller and printed with its seed and number: {@code -Dcomparison.seed=...
 * -Dcomparison.spending=...} runs it again alone, {@code -Dcomparison.spendings=...} runs more.
 */
class SpendingCasesTest {

    static final List<Duration> WINDOWS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(2),
            Duration.ofMinutes(12), Duration.ofHours(1));

    record Budget(Key key, long units) {
    }

    // what the answer of an attempt does: the units it adds, the word it carries, a hold it asks for
    record Attempt(long cost, int line, long added, long latency, Word word, long holdFor) {
    }

    record Word(int budget, Long left, Long renewsIn) {
    }

    record Case(long seed, int number, long start, int places, List<Budget> budgets, int lines,
                List<Attempt> attempts) {

        Case with(List<Attempt> fewer) {
            return new Case(seed, number, start, places, budgets, lines, fewer);
        }

        long smallest() {
            return budgets.stream().mapToLong(Budget::units).min().orElseThrow();
        }

        long longest() {
            return budgets.stream().mapToLong(budget -> budget.key().window().toMillis()).max().orElseThrow();
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("seed " + seed + ", case " + number + ": start " + start
                    + ", places " + places + ", budgets " + budgets + ", reading lines " + lines + "\n");
            for (int i = 0; i < attempts.size(); i++) {
                text.append("  ").append(i).append(": ").append(attempts.get(i)).append('\n');
            }
            return text.toString();
        }
    }

    // what happened, in order
    sealed interface Event {
    }

    record Started(int attempt, long at, long cost, int line, long reserved) implements Event {
    }

    record Answered(int attempt, long at, long added) implements Event {
    }

    record Said(long at, int budget, Long left, Long renewsAt) implements Event {
    }

    record Held(long at, long until) implements Event {
    }

    @Test
    void thatEveryCaseKeepsItsBudgets() {
        long seed = Long.getLong("comparison.seed", 1);
        Integer only = Integer.getInteger("comparison.spending");
        int count = Integer.getInteger("comparison.spendings", 300);
        List<Integer> numbers = only != null ? List.of(only) : IntStream.range(0, count).boxed().toList();
        List<Integer> broken = new ArrayList<>();
        Case first = null;
        Map<String, Integer> waits = new HashMap<>();
        for (int number : numbers) {
            Case generated = generate(seed, number);
            run(generated, waits);
            if (!broken(generated).isEmpty()) {
                broken.add(number);
                if (first == null) {
                    first = generated;
                }
            }
        }
        if (first != null) {
            Case smallest = shrink(first);
            fail(broken.size() + " cases break their budgets: " + broken + "\nthe first, made smaller:\n" + smallest
                    + String.join("\n", broken(smallest)));
        }
        if (only == null) {
            assertEquals(Set.of("budget", "answers", "hold"), waits.keySet(), "the cases wait for every reason: "
                    + waits);
        }
    }

    static Case generate(long seed, int number) {
        SplittableRandom random = new SplittableRandom(seed * 1_000_003L + number);
        List<Budget> budgets = new ArrayList<>();
        int windows = random.nextInt(1, 3);
        List<Duration> pick = new ArrayList<>(WINDOWS);
        for (int i = 0; i < windows; i++) {
            Duration window = pick.remove(random.nextInt(pick.size()));
            budgets.add(new Budget(new Key(window, random.nextBoolean()), random.nextLong(20, 600)));
        }
        long smallest = budgets.stream().mapToLong(Budget::units).min().orElseThrow();
        int lines = random.nextInt(0, 3);
        List<Attempt> attempts = new ArrayList<>();
        int size = random.nextInt(20, 160);
        for (int i = 0; i < size; i++) {
            long cost = random.nextLong(0, Math.min(6, smallest + 1));
            int line = lines > 0 && random.nextInt(10) < 4 ? random.nextInt(lines) : -1;
            long added = 0;
            if (line >= 0) {
                // a count of items, or a cost the answer tells in place of the fixed one
                added = random.nextBoolean() ? random.nextLong(0, 40) : random.nextLong(-cost, 10);
            }
            Word word = null;
            if (random.nextInt(10) == 0) {
                Long left = random.nextBoolean() ? random.nextLong(0, smallest) : null;
                Long renewsIn = random.nextBoolean() ? random.nextLong(1, 120_000) : null;
                word = new Word(random.nextInt(budgets.size()), left, renewsIn);
            }
            long holdFor = random.nextInt(40) == 0 ? random.nextLong(1_000, 90_000) : 0;
            attempts.add(new Attempt(cost, line, added, random.nextLong(5, 4_000), word, holdFor));
        }
        long start = SpendingTest.T0 + random.nextLong(0, Duration.ofHours(1).toMillis());
        return new Case(seed, number, start, random.nextInt(1, 5), budgets, lines, attempts);
    }

    // runs a case on Spending: each place starts the next attempt as soon as it may; the events in order
    static List<Event> run(Case generated) {
        return run(generated, new HashMap<>());
    }

    // the same, counting why an attempt waited: a budget, the answers in flight, or a hold
    static List<Event> run(Case generated, Map<String, Integer> waits) {
        Spending spending = new Spending();
        Map<Key, Long> rules = new LinkedHashMap<>();
        generated.budgets().forEach(budget -> rules.put(budget.key(), budget.units()));
        spending.rules(rules, generated.start());
        Object[] lines = IntStream.range(0, generated.lines()).mapToObj(line -> new Object()).toArray();
        List<Event> events = new ArrayList<>();
        record InFlight(int attempt, Spend spend, long answerAt) {
        }
        PriorityQueue<InFlight> inFlight = new PriorityQueue<>(Comparator.comparingLong(InFlight::answerAt)
                .thenComparingInt(InFlight::attempt));
        long now = generated.start();
        int next = 0;
        while (next < generated.attempts().size() || !inFlight.isEmpty()) {
            while (!inFlight.isEmpty() && inFlight.peek().answerAt() <= now) {
                InFlight answered = inFlight.poll();
                Attempt attempt = generated.attempts().get(answered.attempt());
                spending.answered(now, answered.spend(), attempt.added());
                events.add(new Answered(answered.attempt(), now, attempt.added()));
                if (attempt.word() != null) {
                    Word word = attempt.word();
                    Long renewsAt = word.renewsIn() == null ? null : now + word.renewsIn();
                    spending.said(now, generated.budgets().get(word.budget()).key(), word.left(), renewsAt);
                    events.add(new Said(now, word.budget(), word.left(), renewsAt));
                }
                if (attempt.holdFor() > 0) {
                    spending.hold(now + attempt.holdFor(), now);
                    // a hold lasts at most the longest window
                    events.add(new Held(now, now + Math.min(attempt.holdFor(), generated.longest())));
                }
            }
            if (next == generated.attempts().size() && inFlight.isEmpty()) {
                break;
            }
            long wake = inFlight.isEmpty() ? Long.MAX_VALUE : inFlight.peek().answerAt();
            if (next < generated.attempts().size() && inFlight.size() < generated.places()) {
                Attempt attempt = generated.attempts().get(next);
                Charge charge = new Charge(attempt.cost(), attempt.line() < 0 ? null : lines[attempt.line()],
                        attempt.line() >= 0);
                Earliest earliest = spending.earliest(now, charge);
                if (!earliest.answers() && earliest.at() <= now) {
                    Spend spend = spending.spend(now, charge);
                    events.add(new Started(next, now, attempt.cost(), attempt.line(), spend.reserved()));
                    inFlight.add(new InFlight(next, spend, now + attempt.latency()));
                    next++;
                    continue;
                }
                waits.merge(earliest.answers() ? "answers" : earliest.by() != null ? "budget" : "hold", 1,
                        Integer::sum);
                if (!earliest.answers() || inFlight.isEmpty()) {
                    if (earliest.at() == Long.MAX_VALUE) {
                        throw new IllegalStateException("attempt " + next + " may never start");
                    }
                    wake = Math.min(wake, earliest.at());
                } else if (earliest.at() > now) {
                    wake = Math.min(wake, earliest.at());
                }
            }
            if (wake == Long.MAX_VALUE) {
                throw new IllegalStateException("nothing to wait for at " + now);
            }
            now = Math.max(now, wake);
        }
        if (spending.held() != 0) {
            events.add(new Held(now, -spending.held()));
        }
        return events;
    }

    // what breaks the oracle, in words; empty when the case keeps its budgets
    static List<String> broken(Case generated) {
        List<Event> events;
        try {
            events = run(generated);
        } catch (RuntimeException e) {
            return List.of("the run failed: " + e);
        }
        List<String> broken = new ArrayList<>();
        Map<Integer, Started> starts = new LinkedHashMap<>();
        Map<Integer, Long> added = new HashMap<>();
        Map<Integer, Long> excess = new HashMap<>();
        // the oracle's reserve: the most an answer of the line added within the longest window before the start
        List<Answered> answers = new ArrayList<>();
        for (Event event : events) {
            switch (event) {
                case Started started -> {
                    starts.put(started.attempt(), started);
                    long reserve = 0;
                    if (started.line() >= 0) {
                        long most = 0;
                        for (Answered answer : answers) {
                            Attempt answered = generated.attempts().get(answer.attempt());
                            if (answered.line() == started.line()
                                    && answer.at() > started.at() - generated.longest()) {
                                most = Math.max(most, Math.max(0, answer.added()));
                            }
                        }
                        reserve = Math.max(0, Math.min(most, generated.smallest() - started.cost()));
                    }
                    if (reserve != started.reserved()) {
                        broken.add("attempt " + started.attempt() + " held " + started.reserved()
                                + " in reserve, the oracle " + reserve);
                    }
                }
                case Answered answer -> {
                    answers.add(answer);
                    added.put(answer.attempt(), answer.added());
                    excess.put(answer.attempt(), Math.max(0, answer.added() - starts.get(answer.attempt())
                            .reserved()));
                }
                case Held held when held.until() < 0 -> broken.add("a reserve of " + -held.until()
                        + " was never given back");
                default -> {
                    // a word and a hold are read below
                }
            }
        }
        List<Started> started = new ArrayList<>(starts.values());
        for (int b = 0; b < generated.budgets().size(); b++) {
            Budget budget = generated.budgets().get(b);
            List<Long> renewals = renewals(events, b);
            windows(generated, budget, started, added, excess, renewals, broken);
            rate(budget, started, broken);
            words(events, b, budget, started, added, excess, renewals, broken);
        }
        for (Event event : events) {
            if (event instanceof Held(long at, long until) && until > 0) {
                for (Started one : started) {
                    if (one.at() > at && one.at() < until) {
                        broken.add("attempt " + one.attempt() + " started at " + one.at() + " in the hold from " + at
                                + " to " + until);
                    }
                }
            }
        }
        return broken;
    }

    // the times the source's renewals took effect: each word with a renewal sets the one pending, which takes effect
    // at the first event at or after it
    static List<Long> renewals(List<Event> events, int budget) {
        List<Long> effective = new ArrayList<>();
        Long pending = null;
        for (Event event : events) {
            long at = switch (event) {
                case Started started -> started.at();
                case Answered answered -> answered.at();
                case Said said -> said.at();
                case Held held -> held.at();
            };
            if (pending != null && at >= pending) {
                effective.add(pending);
                pending = null;
            }
            if (event instanceof Said said && said.budget() == budget && said.renewsAt() != null
                    && said.renewsAt() > said.at()) {
                pending = said.renewsAt();
            }
        }
        return effective;
    }

    // every span of the window (every aligned window when fixed), between renewals, holds at most the budget and the
    // excess of what answers added past their reserve
    static void windows(Case generated, Budget budget, List<Started> started, Map<Integer, Long> added,
                        Map<Integer, Long> excess, List<Long> renewals, List<String> broken) {
        long window = budget.key().window().toMillis();
        for (Started from : started) {
            long spanStart = budget.key().fixed() ? Math.floorDiv(from.at(), window) * window : from.at();
            long spanEnd = spanStart + window;
            // a renewal in the span ends it: what came after is counted anew
            long segmentStart = Long.MIN_VALUE;
            long segmentEnd = Long.MAX_VALUE;
            for (long renewal : renewals) {
                if (renewal <= from.at()) {
                    segmentStart = Math.max(segmentStart, renewal);
                } else {
                    segmentEnd = Math.min(segmentEnd, renewal);
                }
            }
            long units = 0;
            long allowed = budget.units();
            for (Started one : started) {
                if (one.at() >= Math.max(spanStart, segmentStart) && one.at() < Math.min(spanEnd, segmentEnd)) {
                    units += one.cost() + added.getOrDefault(one.attempt(), 0L);
                    allowed += excess.getOrDefault(one.attempt(), 0L);
                }
            }
            if (units > allowed) {
                broken.add("budget " + budget + ": " + units + " units in the window from " + from.at()
                        + " (allowed " + allowed + ")");
                return;
            }
        }
    }

    // the starts of any stretch of time spend at most a burst, the mean rate over the stretch, and what one cost is
    // above the burst
    static void rate(Budget budget, List<Started> started, List<String> broken) {
        long burst = Spending.burst(budget.units());
        double perMilli = (double) budget.units() / budget.key().window().toMillis();
        long most = started.stream().mapToLong(Started::cost).max().orElse(0);
        for (int i = 0; i < started.size(); i++) {
            long units = 0;
            for (int j = i; j < started.size(); j++) {
                units += started.get(j).cost();
                double allowed = burst + perMilli * (started.get(j).at() - started.get(i).at())
                        + Math.max(0, most - burst) + 1e-6;
                if (units > allowed) {
                    broken.add("budget " + budget + ": " + units + " units started from " + started.get(i).at()
                            + " to " + started.get(j).at() + ", past its rate clock (" + allowed + ")");
                    return;
                }
            }
        }
    }

    // what is spent after a word of the source that said what is left is at most that, until the word ends: the next
    // word on the budget, its renewal or one said before it, or else the end of dc's window
    static void words(List<Event> events, int b, Budget budget, List<Started> started, Map<Integer, Long> added,
                      Map<Integer, Long> excess, List<Long> renewals, List<String> broken) {
        List<Said> words = events.stream().filter(Said.class::isInstance).map(Said.class::cast)
                .filter(said -> said.budget() == b).toList();
        for (int i = 0; i < words.size(); i++) {
            Said word = words.get(i);
            if (word.left() == null) {
                continue;
            }
            long window = budget.key().window().toMillis();
            long end = word.renewsAt() != null && word.renewsAt() > word.at() ? word.renewsAt()
                    : budget.key().fixed() ? (Math.floorDiv(word.at(), window) + 1) * window : word.at() + window;
            for (long renewal : renewals) {
                if (renewal > word.at()) {
                    end = Math.min(end, renewal);
                }
            }
            for (int j = i + 1; j < words.size(); j++) {
                if (words.get(j).left() != null || words.get(j).renewsAt() != null) {
                    end = Math.min(end, words.get(j).at());
                    break;
                }
            }
            long units = 0;
            long allowed = word.left();
            for (Started one : started) {
                if (one.at() >= word.at() && one.at() < end) {
                    units += one.cost() + Math.max(0, added.getOrDefault(one.attempt(), 0L));
                    allowed += excess.getOrDefault(one.attempt(), 0L);
                }
            }
            if (units > allowed) {
                broken.add("budget " + budget + ": " + units + " units spent after the source said " + word.left()
                        + " were left at " + word.at() + " (allowed " + allowed + ")");
            }
        }
    }

    // the case made as small as it still breaks: halves, then single attempts, left out from the end first
    static Case shrink(Case broken) {
        Case smallest = broken;
        boolean smaller = true;
        while (smaller) {
            smaller = false;
            List<Attempt> attempts = smallest.attempts();
            for (int size = attempts.size() / 2; size >= 1 && !smaller; size /= 2) {
                for (int from = attempts.size() - size; from >= 0; from -= size) {
                    List<Attempt> fewer = new ArrayList<>(attempts.subList(0, from));
                    fewer.addAll(attempts.subList(from + size, attempts.size()));
                    Case candidate = smallest.with(fewer);
                    if (!fewer.isEmpty() && !broken(candidate).isEmpty()) {
                        smallest = candidate;
                        smaller = true;
                        break;
                    }
                }
            }
        }
        return smallest;
    }
}
