package io.descoped.dc.core.limits;

import io.descoped.dc.core.limits.Spending.Charge;
import io.descoped.dc.core.limits.Spending.Earliest;
import io.descoped.dc.core.limits.Spending.Key;
import io.descoped.dc.core.limits.Spending.Spend;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Made-up cases of the budgets of one host on one to four instances of dc, each instance's budgets on
 * {@link Spending}, on a virtual clock, one thread, and held to an oracle that works out from the case alone what may
 * have been spent: seeded random budgets (rolling or fixed, one or two windows), attempts with costs on up to four
 * places of each instance, cost lines whose answers add units or give some back, the source's word (what is left, when
 * it renews) and holds. Shared cases share the budgets through allotments ({@link Allotments}) on one store in memory,
 * each instance renewing its lease every lease period (a second after an allotment held an attempt back, at once on a
 * hold), some crashing (their leases end, their answers in flight are never read) and some cut off from the store for
 * a while (their renewals fail, and they spend what is left of their allotments until their leases end).
 * <p>
 * For each budget, the oracle requires that the units every instance spent in every span of its window (every aligned
 * window when it is fixed), between the renewals the source said, are at most the budget, but for what answers added
 * past the reserve their attempts held (the reserve the oracle works out itself, for each instance: the most one
 * answer of the line added to it within the longest window before the attempt started). For each instance: that what
 * it spent after a word of the source it read is at most what the source said was left, until it renewed; that it
 * started no attempt in a hold it read, or took at a renewal; that its rate clock was kept (a burst of a sixtieth, then
 * the mean rate); and that it gave back every reserve, unless it crashed.
 * <p>
 * A case that breaks it is made smaller and printed with its seed and number: {@code -Dcomparison.seed=...
 * -Dcomparison.spending=...} runs it again alone, {@code -Dcomparison.spendings=...} runs more.
 */
class SpendingCasesTest {

    static final List<Duration> WINDOWS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(2),
            Duration.ofMinutes(12), Duration.ofHours(1));
    static final String UNITS = Allotments.key("host.test");
    // a shared case that runs longer than this on its virtual clock is stuck
    static final long LONGEST = Duration.ofDays(3).toMillis();
    // an attempt started
    static final long STARTED = Long.MIN_VALUE;

    record Budget(Key key, long units) {
    }

    // what the answer of an attempt does: the units it adds, the word it carries, a hold it asks for; the instance
    // that sends it
    record Attempt(long cost, int line, long added, long latency, Word word, long holdFor, int owner) {
    }

    record Word(int budget, Long left, Long renewsIn) {
    }

    // how the instances of a shared case share: their count, the lease period, when each crashes (Long.MAX_VALUE for
    // never), and when the store cannot be reached
    record Shared(int instances, long lease, List<Long> crashAt, long outageFrom, long outageTo) {
    }

    record Case(long seed, int number, long start, int places, List<Budget> budgets, int lines,
                List<Attempt> attempts, Shared shared) {

        Case with(List<Attempt> fewer) {
            return new Case(seed, number, start, places, budgets, lines, fewer, shared);
        }

        long smallest() {
            return budgets.stream().mapToLong(Budget::units).min().orElseThrow();
        }

        long longest() {
            return budgets.stream().mapToLong(budget -> budget.key().window().toMillis()).max().orElseThrow();
        }

        int instances() {
            return shared == null ? 1 : shared.instances();
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("seed " + seed + ", case " + number + ": start " + start
                    + ", places " + places + ", budgets " + budgets + ", reading lines " + lines
                    + (shared == null ? ", alone" : ", " + shared) + "\n");
            for (int i = 0; i < attempts.size(); i++) {
                text.append("  ").append(i).append(": ").append(attempts.get(i)).append('\n');
            }
            return text.toString();
        }
    }

    // what happened, in order
    sealed interface Event {
        int instance();

        long at();
    }

    record Started(int instance, int attempt, long at, long cost, int line, long reserved) implements Event {
    }

    // seen: whether the instance read the answer (it had not crashed); the source counts it either way
    record Answered(int instance, int attempt, long at, long added, boolean seen) implements Event {
    }

    record Said(int instance, long at, int budget, Long left, Long renewsAt) implements Event {
    }

    // a hold the instance read; an until below zero is a reserve it never gave back
    record Held(int instance, long at, long until) implements Event {
    }

    // a renewal of its lease on the units, with the hold it took
    record Renewed(int instance, long at, long holdUntil) implements Event {
    }

    // the cases of a full run; the fast tier runs fewer (the root POM's comparison.spendings)
    private static final int SPENDINGS = 300;

    @Test
    void thatEveryCaseKeepsItsBudgets() {
        long seed = Long.getLong("comparison.seed", 1);
        Integer only = Integer.getInteger("comparison.spending");
        int count = Integer.getInteger("comparison.spendings", SPENDINGS);
        List<Integer> numbers = only != null ? List.of(only) : IntStream.range(0, count).boxed().toList();
        List<Integer> broken = new ArrayList<>();
        Case first = null;
        Map<String, Integer> waits = new HashMap<>();
        int[] instances = new int[5];
        for (int number : numbers) {
            Case generated = generate(seed, number);
            instances[generated.instances()]++;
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
        if (only == null && count >= SPENDINGS) {
            assertEquals(Set.of("budget", "answers", "hold", "renewal"), waits.keySet(),
                    "the cases wait for every reason: " + waits);
            for (int n = 1; n <= 4; n++) {
                assertEquals(true, instances[n] > 0, "cases of " + n + " instances");
            }
        }
    }

    static Case generate(long seed, int number) {
        SplittableRandom random = new SplittableRandom(seed * 1_000_003L + number);
        List<Budget> budgets = new ArrayList<>();
        int windows = random.nextInt(1, 3);
        List<Duration> pick = new ArrayList<>(WINDOWS);
        for (int i = 0; i < windows; i++) {
            Duration window = pick.remove(random.nextInt(pick.size()));
            budgets.add(new Budget(new Key(window, random.nextBoolean()), random.nextLong(20, 200)));
        }
        long smallest = budgets.stream().mapToLong(Budget::units).min().orElseThrow();
        int lines = random.nextInt(0, 3);
        int instances = random.nextInt(1, 5);
        boolean shared = instances > 1 || random.nextBoolean();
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
            attempts.add(new Attempt(cost, line, added, random.nextLong(5, 4_000), word, holdFor,
                    random.nextInt(instances)));
        }
        long start = SpendingTest.T0 + random.nextLong(0, Duration.ofHours(1).toMillis());
        int places = random.nextInt(1, 5);
        Shared sharing = null;
        if (shared) {
            List<Long> crashAt = new ArrayList<>();
            for (int i = 0; i < instances; i++) {
                crashAt.add(random.nextInt(2) == 0 ? start + random.nextLong(0, 600_000) : Long.MAX_VALUE);
            }
            long outageFrom = Long.MAX_VALUE;
            long outageTo = Long.MAX_VALUE;
            if (random.nextInt(3) == 0) {
                outageFrom = start + random.nextLong(0, 600_000);
                outageTo = outageFrom + random.nextLong(1_000, 120_000);
            }
            sharing = new Shared(instances, random.nextLong(1_000, 30_000), crashAt, outageFrom, outageTo);
        }
        return new Case(seed, number, start, places, budgets, lines, attempts, sharing);
    }

    // runs a case: each place of each instance starts the next attempt of the instance as soon as it may; the events in
    // order
    static List<Event> run(Case generated) {
        return run(generated, new HashMap<>());
    }

    // the same, counting why an attempt waited: a budget, the answers in flight, a hold, or a renewal of its allotment
    static List<Event> run(Case generated, Map<String, Integer> waits) {
        return new Run(generated, waits).run();
    }

    // one run of a case: its instances, their places, the store they share and the attempts in flight
    static final class Run {
        private final Case generated;
        private final Map<String, Integer> waits;
        private final int count;
        private final Spending[] spendings;
        private final List<Deque<Integer>> queues = new ArrayList<>();
        private final int[] inFlight;
        private final long[] lastRenewal;
        private final boolean[] crashed;
        private final boolean[] released;
        private final Object[] lines;
        private final List<Event> events = new ArrayList<>();
        private final io.descoped.dc.api.limits.HostStateStore store = new MemoryHostStateStore(100, true);
        boolean trace;

        List<Event> events() {
            return events;
        }

        record InFlight(int instance, int attempt, Spend spend, long answerAt) {
        }

        private final PriorityQueue<InFlight> answers = new PriorityQueue<>(Comparator
                .comparingLong(InFlight::answerAt).thenComparingInt(InFlight::attempt));

        Run(Case generated, Map<String, Integer> waits) {
            this.generated = generated;
            this.waits = waits;
            this.count = generated.instances();
            this.spendings = new Spending[count];
            this.inFlight = new int[count];
            this.lastRenewal = new long[count];
            this.crashed = new boolean[count];
            this.released = new boolean[count];
            this.lines = IntStream.range(0, generated.lines()).mapToObj(line -> new Object()).toArray();
            Map<Key, Long> rules = new LinkedHashMap<>();
            generated.budgets().forEach(budget -> rules.put(budget.key(), budget.units()));
            for (int i = 0; i < count; i++) {
                spendings[i] = new Spending();
                if (generated.shared() != null) {
                    spendings[i].share(true);
                }
                spendings[i].rules(rules, generated.start());
                queues.add(new ArrayDeque<>());
            }
            for (int a = 0; a < generated.attempts().size(); a++) {
                queues.get(generated.attempts().get(a).owner()).add(a);
            }
        }

        List<Event> run() {
            long now = generated.start();
            Shared shared = generated.shared();
            if (shared != null) {
                for (int i = 0; i < count; i++) {
                    // the first allotment, as a run that declares a budget joins the host
                    renew(i, now);
                }
            }
            while (true) {
                if (shared != null && now - generated.start() > LONGEST) {
                    if (trace) {
                        for (int i = 0; i < count; i++) {
                            System.out.println("instance " + i + " crashed " + crashed[i] + " released " + released[i]
                                    + " queue " + queues.get(i) + " inFlight " + inFlight[i] + " units "
                                    + spendings[i].units(now) + " views " + spendings[i].views(now));
                        }
                        System.out.println("store " + store.update(UNITS, java.util.function.UnaryOperator.identity()));
                    }
                    throw new IllegalStateException("stuck at " + now);
                }
                answer(now);
                if (shared != null) {
                    for (int i = 0; i < count; i++) {
                        if (!crashed[i] && shared.crashAt().get(i) <= now) {
                            crashed[i] = true;
                            queues.get(i).clear();
                        }
                    }
                    for (int i = 0; i < count; i++) {
                        if (!crashed[i] && !released[i] && renewalDue(i) <= now) {
                            if (queues.get(i).isEmpty() && inFlight[i] == 0) {
                                release(i, now);
                            } else {
                                renew(i, now);
                            }
                        }
                    }
                }
                long wake = answers.isEmpty() ? Long.MAX_VALUE : answers.peek().answerAt();
                boolean started = false;
                for (int i = 0; i < count; i++) {
                    while (!crashed[i] && inFlight[i] < generated.places() && !queues.get(i).isEmpty()) {
                        long at = start(i, now);
                        if (at == STARTED) {
                            started = true;
                            continue;
                        }
                        wake = Math.min(wake, at);
                        break;
                    }
                }
                boolean done = answers.isEmpty() && IntStream.range(0, count).allMatch(i -> queues.get(i).isEmpty());
                if (done) {
                    break;
                }
                if (started) {
                    continue;
                }
                if (shared != null) {
                    for (int i = 0; i < count; i++) {
                        if (!crashed[i] && !released[i]) {
                            wake = Math.min(wake, renewalDue(i));
                        }
                        if (!crashed[i] && shared.crashAt().get(i) != Long.MAX_VALUE) {
                            wake = Math.min(wake, Math.max(now + 1, shared.crashAt().get(i)));
                        }
                    }
                }
                if (wake == Long.MAX_VALUE) {
                    throw new IllegalStateException("nothing to wait for at " + now);
                }
                now = Math.max(now + (wake <= now ? 1 : 0), wake);
            }
            for (int i = 0; i < count; i++) {
                if (!crashed[i] && spendings[i].held() != 0) {
                    events.add(new Held(i, now, -spendings[i].held()));
                }
            }
            return events;
        }

        // the answers in by now: read by their instance unless it crashed
        private void answer(long now) {
            while (!answers.isEmpty() && answers.peek().answerAt() <= now) {
                InFlight answered = answers.poll();
                int i = answered.instance();
                Attempt attempt = generated.attempts().get(answered.attempt());
                inFlight[i]--;
                boolean seen = !crashed[i];
                events.add(new Answered(i, answered.attempt(), now, attempt.added(), seen));
                if (!seen) {
                    continue;
                }
                Spending spending = spendings[i];
                spending.answered(now, answered.spend(), attempt.added());
                if (attempt.word() != null) {
                    Word word = attempt.word();
                    Long renewsAt = word.renewsIn() == null ? null : now + word.renewsIn();
                    spending.said(now, generated.budgets().get(word.budget()).key(), word.left(), renewsAt);
                    events.add(new Said(i, now, word.budget(), word.left(), renewsAt));
                }
                if (attempt.holdFor() > 0) {
                    spending.hold(now + attempt.holdFor(), now);
                    // a hold lasts at most the longest window
                    events.add(new Held(i, now, now + Math.min(attempt.holdFor(), generated.longest())));
                    if (generated.shared() != null) {
                        // a hold is renewed at once, so the others take it at their next renewal
                        renew(i, now);
                    }
                }
            }
        }

        // starts the next attempt of an instance when it may: now, or when it may next look again
        private long start(int i, long now) {
            int next = queues.get(i).peek();
            Attempt attempt = generated.attempts().get(next);
            Charge charge = new Charge(attempt.cost(), attempt.line() < 0 ? null : lines[attempt.line()],
                    attempt.line() >= 0);
            Spending spending = spendings[i];
            Earliest earliest = spending.earliest(now, charge);
            if (!earliest.answers() && !earliest.renewal() && earliest.at() <= now) {
                Spend spend = spending.spend(now, charge);
                events.add(new Started(i, next, now, attempt.cost(), attempt.line(), spend.reserved()));
                answers.add(new InFlight(i, next, spend, now + attempt.latency()));
                inFlight[i]++;
                queues.get(i).poll();
                return STARTED;
            }
            String why;
            if (earliest.answers()) {
                why = "answers";
            } else if (earliest.renewal() && earliest.at() <= now) {
                why = "renewal";
            } else {
                why = earliest.by() != null ? "budget" : "hold";
            }
            waits.merge(why, 1, Integer::sum);
            if (earliest.answers()) {
                if (inFlight[i] == 0) {
                    throw new IllegalStateException("attempt " + next + " waits for answers with none in flight");
                }
                return earliest.at() > now ? earliest.at() : Long.MAX_VALUE;
            }
            if (earliest.renewal() && earliest.at() <= now) {
                if (generated.shared() == null) {
                    throw new IllegalStateException("attempt " + next + " waits for a renewal alone");
                }
                return renewalDue(i);
            }
            if (earliest.at() == Long.MAX_VALUE) {
                throw new IllegalStateException("attempt " + next + " may never start");
            }
            return earliest.at();
        }

        // when an instance renews next: a lease period after its last, or a second after when an allotment held an
        // attempt back
        private long renewalDue(int i) {
            long lease = generated.shared().lease();
            boolean wanted = spendings[i].unitsWanted() && !queues.get(i).isEmpty();
            return lastRenewal[i] + (wanted ? Math.min(lease, 1_000) : lease);
        }

        private boolean unreachable(long now) {
            Shared shared = generated.shared();
            return now >= shared.outageFrom() && now < shared.outageTo();
        }

        private void renew(int i, long now) {
            lastRenewal[i] = now;
            if (unreachable(now)) {
                return;
            }
            Spending spending = spendings[i];
            Spending.Units units = spending.units(now);
            AtomicReference<Allotments.Renewed> renewed = new AtomicReference<>();
            store.update(UNITS, budget -> {
                Allotments.Renewed one = Allotments.renew(budget, new Allotments.Report("i" + i, units),
                        Instant.ofEpochMilli(now), Duration.ofMillis(generated.shared().lease()));
                renewed.set(one);
                return one.budget();
            });
            Allotments.Renewed one = renewed.get();
            spending.allot(units, one.granted(), one.counted(), one.holdUntil(), one.until(), now);
            events.add(new Renewed(i, now, one.holdUntil()));
        }

        private void release(int i, long now) {
            lastRenewal[i] = now;
            if (unreachable(now)) {
                return;
            }
            Spending.Units units = spendings[i].units(now);
            store.update(UNITS, budget -> Allotments.release(budget, new Allotments.Report("i" + i, units),
                    Instant.ofEpochMilli(now)));
            released[i] = true;
            // its last report takes a renewal of the source it read, as a renewal of its lease does
            events.add(new Renewed(i, now, Long.MIN_VALUE));
        }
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
        // the oracle's reserve: the most an answer of the line, read by the instance, added within the longest window
        // before the start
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
                            if (answer.seen() && answer.instance() == started.instance()
                                    && answered.line() == started.line()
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
                case Held held when held.until() < 0 -> broken.add("instance " + held.instance() + " never gave back"
                        + " a reserve of " + -held.until());
                default -> {
                    // a word, a hold and a renewal are read below
                }
            }
        }
        List<Started> started = new ArrayList<>(starts.values());
        for (int b = 0; b < generated.budgets().size(); b++) {
            Budget budget = generated.budgets().get(b);
            windows(budget, started, added, excess, renewals(events, b, -1), broken);
            for (int i = 0; i < generated.instances(); i++) {
                int instance = i;
                List<Started> its = started.stream().filter(one -> one.instance() == instance).toList();
                rate(budget, its, broken);
                words(events, b, instance, budget, its, added, excess, renewals(events, b, instance), broken);
            }
        }
        for (Event event : events) {
            long from;
            long until;
            switch (event) {
                case Held held when held.until() > 0 -> {
                    from = held.at();
                    until = held.until();
                }
                case Renewed renewed when renewed.holdUntil() != Long.MIN_VALUE -> {
                    from = renewed.at();
                    until = renewed.holdUntil();
                }
                default -> {
                    continue;
                }
            }
            for (Started one : started) {
                if (one.instance() == event.instance() && one.at() > from && one.at() < until) {
                    broken.add("attempt " + one.attempt() + " started at " + one.at() + " in the hold from " + from
                            + " to " + until);
                }
            }
        }
        return broken;
    }

    // the times the source's renewals took effect: each word with a renewal sets the one pending, which takes effect
    // at the first event of the instance that read it at or after it; every instance's when the instance is -1
    static List<Long> renewals(List<Event> events, int budget, int instance) {
        List<Long> effective = new ArrayList<>();
        Map<Integer, Long> pending = new HashMap<>();
        for (Event event : events) {
            Long waiting = pending.get(event.instance());
            if (waiting != null && event.at() >= waiting) {
                effective.add(waiting);
                pending.remove(event.instance());
            }
            if (event instanceof Said said && said.budget() == budget && said.renewsAt() != null
                    && said.renewsAt() > said.at() && (instance < 0 || said.instance() == instance)) {
                pending.put(said.instance(), said.renewsAt());
            }
        }
        return effective;
    }

    // every span of the window (every aligned window when fixed), between renewals, holds at most the budget and the
    // excess of what answers added past their reserve
    static void windows(Budget budget, List<Started> started, Map<Integer, Long> added,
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

    // what an instance spent after a word of the source it read that said what is left is at most that, until the
    // word ends: its next word on the budget, its renewal or one said before it, or else the end of dc's window
    static void words(List<Event> events, int b, int instance, Budget budget, List<Started> started,
                      Map<Integer, Long> added, Map<Integer, Long> excess, List<Long> renewals, List<String> broken) {
        List<Said> words = events.stream().filter(Said.class::isInstance).map(Said.class::cast)
                .filter(said -> said.budget() == b && said.instance() == instance).toList();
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
                broken.add("budget " + budget + ": instance " + instance + " spent " + units + " units after the"
                        + " source said " + word.left() + " were left at " + word.at() + " (allowed " + allowed + ")");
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
