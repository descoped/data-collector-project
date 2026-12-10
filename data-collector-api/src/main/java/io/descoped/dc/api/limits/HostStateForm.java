package io.descoped.dc.api.limits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The form a {@link HostStateStore} keeps a {@link StoredHost} in: a small JSON object in UTF-8 whose field
 * {@code version} says how to read the rest. This dc writes and reads version {@value #VERSION}:
 * <pre>
 * {"version":1,"limit":4,"ssthresh":4,"ceiling":2,"baselineNanos":12000000,
 *  "block":{"untilMillis":1765000000000,"why":"BLOCKED","reason":"a cf-mitigated header","count":1},
 *  "blocks":1,"lastBlockMillis":1764999100000,"writtenMillis":1764999100000,
 *  "spent":[{"windowMillis":3600000,"fixed":false,"firstMillis":1764995560000,"bucketMillis":60000,
 *            "units":[12,0,40],"sourceLeft":310,"sourceAtMillis":1764999090000,"sourceEndsMillis":1765000000000}],
 *  "holdUntilMillis":1765000000000}
 * </pre>
 * {@code spent} and {@code holdUntilMillis} are there only for a host with a budget; an older dc of this version that
 * does not know them ignores them.
 * A field that is not known is ignored, so a later dc may add one without a new version; a change an older dc would
 * read wrongly takes a new version, and a form of a version this dc does not read, or one it cannot parse, is ignored
 * and logged by the host's name alone, never a failure. Times are milliseconds since the epoch, the baseline and a
 * spacing nanoseconds.
 * <p>
 * A store that keeps the {@link Lease}s of a budget as one value keeps them in the form of {@link #writeLeases}, of the
 * same version:
 * <pre>
 * {"version":1,"leases":[{"instance":"0193a1b2-...","share":2,"parts":4,"used":2,"wants":null,"atOnce":4,
 *  "spacingNanos":null,"expiresMillis":1765000030000,
 *  "allotments":[{"windowMillis":3600000,"fixed":true,"granted":360,"spent":212,"wants":null}]}]}
 * </pre>
 * {@code allotments} are there only on a lease of a host's units key; read as none when they are missing. An
 * allotment's {@code countedMillis} and {@code counts} are there only when a word of the source counted what its
 * instance had not reported ({@link Allotment#counted()}). A store
 * that keeps a lease's numbers in columns of its own keeps its allotments as one value in the form of
 * {@link #writeAllotments}: {@code {"version":1,"allotments":[...]}}.
 */
public final class HostStateForm {

    /**
     * The version this dc writes and reads.
     */
    public static final int VERSION = 1;

    private static final Logger LOG = LoggerFactory.getLogger(HostStateForm.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    // the hosts whose kept state was logged as not read, so each is logged once per process; bounded as a store is
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private static final String VERSION_FIELD = "version";
    private static final String LIMIT = "limit";
    private static final String SSTHRESH = "ssthresh";
    private static final String CEILING = "ceiling";
    private static final String BASELINE = "baselineNanos";
    private static final String BLOCK = "block";
    private static final String UNTIL = "untilMillis";
    private static final String WHY = "why";
    private static final String REASON = "reason";
    private static final String COUNT = "count";
    private static final String BLOCKS = "blocks";
    private static final String LAST_BLOCK = "lastBlockMillis";
    private static final String WRITTEN = "writtenMillis";
    private static final String LEASES = "leases";
    private static final String INSTANCE = "instance";
    private static final String SHARE = "share";
    private static final String PARTS = "parts";
    private static final String USED = "used";
    private static final String WANTS = "wants";
    private static final String AT_ONCE = "atOnce";
    private static final String SPACING = "spacingNanos";
    private static final String EXPIRES = "expiresMillis";
    private static final String SPENT = "spent";
    private static final String WINDOW = "windowMillis";
    private static final String FIXED = "fixed";
    private static final String FIRST = "firstMillis";
    private static final String BUCKET = "bucketMillis";
    private static final String UNITS = "units";
    private static final String SOURCE_LEFT = "sourceLeft";
    private static final String SOURCE_AT = "sourceAtMillis";
    private static final String SOURCE_ENDS = "sourceEndsMillis";
    private static final String HOLD_UNTIL = "holdUntilMillis";
    // the longest a hold keeps a state past when it was written
    private static final Duration HOLD_KEPT = Duration.ofDays(1);
    private static final String ALLOTMENTS = "allotments";
    private static final String GRANTED = "granted";
    private static final String COUNTED = "countedMillis";
    private static final String COUNTS = "counts";

    private HostStateForm() {
    }

    /**
     * Writes a state in the form of this dc.
     *
     * @param state the state
     * @return the form, UTF-8 JSON
     */
    public static byte[] write(StoredHost state) {
        ObjectNode node = JSON.createObjectNode();
        node.put(VERSION_FIELD, VERSION);
        node.put(LIMIT, state.limit());
        if (state.ssthresh() != null) {
            node.put(SSTHRESH, state.ssthresh().intValue());
        }
        if (state.ceiling() != null) {
            node.put(CEILING, state.ceiling().intValue());
        }
        if (state.baseline() != null) {
            node.put(BASELINE, state.baseline().toNanos());
        }
        StoredHost.Block block = state.block();
        if (block != null) {
            ObjectNode blockNode = node.putObject(BLOCK);
            blockNode.put(UNTIL, block.until().toEpochMilli());
            blockNode.put(WHY, block.why());
            blockNode.put(REASON, block.reason());
            blockNode.put(COUNT, block.count());
        }
        if (state.blocks() > 0) {
            node.put(BLOCKS, state.blocks());
        }
        if (state.lastBlock() != null) {
            node.put(LAST_BLOCK, state.lastBlock().toEpochMilli());
        }
        node.put(WRITTEN, state.written().toEpochMilli());
        if (!state.spent().isEmpty()) {
            var array = node.putArray(SPENT);
            for (Spent spent : state.spent()) {
                ObjectNode one = array.addObject();
                one.put(WINDOW, spent.window().toMillis());
                one.put(FIXED, spent.fixed());
                one.put(FIRST, spent.first().toEpochMilli());
                one.put(BUCKET, spent.bucket().toMillis());
                var units = one.putArray(UNITS);
                spent.units().forEach(units::add);
                if (spent.sourceLeft() != null) {
                    one.put(SOURCE_LEFT, spent.sourceLeft().longValue());
                    one.put(SOURCE_AT, spent.sourceAt().toEpochMilli());
                    one.put(SOURCE_ENDS, spent.sourceEnds().toEpochMilli());
                }
            }
        }
        if (state.holdUntil() != null) {
            node.put(HOLD_UNTIL, state.holdUntil().toEpochMilli());
        }
        try {
            return JSON.writeValueAsBytes(node);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Reads a form. One of a version this dc does not read, or one it cannot parse, is logged at WARN by the host's
     * name, once per host in the process (a host listed again and again is not logged again), and read as nothing.
     *
     * @param host the host it is kept under, for the log
     * @param form the form
     * @return the state, or empty
     */
    public static Optional<StoredHost> read(String host, byte[] form) {
        JsonNode node = parse(form);
        if (node == null) {
            if (once(host)) {
                LOG.warn("The kept state of the host {} cannot be read: it is ignored", host);
            }
            return Optional.empty();
        }
        int version = node.path(VERSION_FIELD).asInt(-1);
        if (version != VERSION) {
            if (once(host)) {
                LOG.warn("The kept state of the host {} is of version {}, which this dc does not read: it is ignored",
                        host, version);
            }
            return Optional.empty();
        }
        try {
            JsonNode blockNode = node.get(BLOCK);
            StoredHost.Block block = blockNode == null || blockNode.isNull() ? null
                    : new StoredHost.Block(Instant.ofEpochMilli(required(blockNode, UNTIL).asLong()),
                    required(blockNode, WHY).asText(), required(blockNode, REASON).asText(),
                    required(blockNode, COUNT).asInt());
            return Optional.of(new StoredHost(required(node, LIMIT).asInt(), integer(node, SSTHRESH),
                    integer(node, CEILING), node.hasNonNull(BASELINE) ? Duration.ofNanos(node.get(BASELINE).asLong())
                    : null, block, node.path(BLOCKS).asInt(0), node.hasNonNull(LAST_BLOCK) ? Instant.ofEpochMilli(node.get(LAST_BLOCK).asLong())
                    : null, Instant.ofEpochMilli(required(node, WRITTEN).asLong()), spent(node),
                    node.hasNonNull(HOLD_UNTIL) ? Instant.ofEpochMilli(node.get(HOLD_UNTIL).asLong()) : null));
        } catch (IllegalArgumentException | DateTimeException _) {
            if (once(host)) {
                LOG.warn("The kept state of the host {} cannot be read: it is ignored", host);
            }
            return Optional.empty();
        }
    }

    // the units spent of each budget a form keeps; none when it keeps none
    private static List<Spent> spent(JsonNode node) {
        JsonNode array = node.get(SPENT);
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<Spent> spent = new ArrayList<>();
        for (JsonNode one : array) {
            List<Long> units = new ArrayList<>();
            JsonNode counted = required(one, UNITS);
            if (!counted.isArray()) {
                throw new IllegalArgumentException("no " + UNITS);
            }
            counted.forEach(count -> units.add(count.asLong()));
            boolean said = one.hasNonNull(SOURCE_LEFT);
            spent.add(new Spent(Duration.ofMillis(required(one, WINDOW).asLong()), one.path(FIXED).asBoolean(false),
                    Instant.ofEpochMilli(required(one, FIRST).asLong()),
                    Duration.ofMillis(required(one, BUCKET).asLong()), units,
                    said ? one.get(SOURCE_LEFT).asLong() : null,
                    said ? Instant.ofEpochMilli(required(one, SOURCE_AT).asLong()) : null,
                    said ? Instant.ofEpochMilli(required(one, SOURCE_ENDS).asLong()) : null));
        }
        return spent;
    }

    // whether a host's state not read is to be logged: the first time in the process
    private static boolean once(String host) {
        return LOGGED.size() < HostStateStore.HOSTS_KEPT && LOGGED.add(host);
    }

    /**
     * When a form was written, as a store needs it to drop the host written longest ago or to forget a stale one;
     * nothing is logged.
     *
     * @param form the form
     * @return the time, or empty when the form is not one of this dc's version, or cannot be parsed
     */
    public static Optional<Instant> written(byte[] form) {
        JsonNode node = parse(form);
        if (node == null || node.path(VERSION_FIELD).asInt(-1) != VERSION || !node.path(WRITTEN).canConvertToLong()) {
            return Optional.empty();
        }
        return Optional.of(Instant.ofEpochMilli(node.get(WRITTEN).asLong()));
    }

    /**
     * Until when a form is kept whatever its age: the later of when its block ends and when the hold of its budgets
     * ends; nothing is logged.
     *
     * @param form the form
     * @return the time, or empty when the form holds neither, is not one of this dc's version, or cannot be parsed
     */
    public static Optional<Instant> keptUntil(byte[] form) {
        JsonNode node = parse(form);
        if (node == null || node.path(VERSION_FIELD).asInt(-1) != VERSION) {
            return Optional.empty();
        }
        Instant until = null;
        if (node.path(BLOCK).path(UNTIL).canConvertToLong()) {
            until = Instant.ofEpochMilli(node.get(BLOCK).get(UNTIL).asLong());
        }
        if (node.path(HOLD_UNTIL).canConvertToLong()) {
            Instant hold = Instant.ofEpochMilli(node.get(HOLD_UNTIL).asLong());
            if (node.path(WRITTEN).canConvertToLong()) {
                // a hold keeps a state at most a day past when it was written
                Instant written = Instant.ofEpochMilli(node.get(WRITTEN).asLong());
                Instant most = written.plus(HOLD_KEPT);
                hold = hold.isAfter(most) ? most : hold;
            }
            until = until == null || hold.isAfter(until) ? hold : until;
        }
        return Optional.ofNullable(until);
    }

    /**
     * Whether a form is stale, as {@link HostStateStore#deleteStale} forgets it: written before a time, and with no
     * block and no hold of its budgets in force now. A form this dc does not read is never stale: a later dc may read
     * it.
     *
     * @param form          the form
     * @param writtenBefore the time
     * @param now           the time now
     * @return {@code true} when it is
     */
    public static boolean stale(byte[] form, Instant writtenBefore, Instant now) {
        Optional<Instant> written = written(form);
        if (written.isEmpty() || !written.get().isBefore(writtenBefore)) {
            return false;
        }
        return keptUntil(form).map(until -> !until.isAfter(now)).orElse(true);
    }

    /**
     * Writes the leases of a budget in the form of this dc.
     *
     * @param leases the leases
     * @return the form, UTF-8 JSON
     */
    public static byte[] writeLeases(List<Lease> leases) {
        ObjectNode node = JSON.createObjectNode();
        node.put(VERSION_FIELD, VERSION);
        var array = node.putArray(LEASES);
        for (Lease lease : leases) {
            ObjectNode one = array.addObject();
            one.put(INSTANCE, lease.instance());
            one.put(SHARE, lease.share());
            one.put(PARTS, lease.parts());
            one.put(USED, lease.used());
            if (lease.wants() == null) {
                one.putNull(WANTS);
            } else {
                one.put(WANTS, lease.wants().intValue());
            }
            if (lease.atOnce() == null) {
                one.putNull(AT_ONCE);
            } else {
                one.put(AT_ONCE, lease.atOnce().intValue());
            }
            if (lease.spacing() == null) {
                one.putNull(SPACING);
            } else {
                one.put(SPACING, lease.spacing().toNanos());
            }
            one.put(EXPIRES, lease.expires().toEpochMilli());
            if (!lease.allotments().isEmpty()) {
                allotments(one.putArray(ALLOTMENTS), lease.allotments());
            }
        }
        try {
            return JSON.writeValueAsBytes(node);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Reads the leases of a budget. A form of a version this dc does not read, or one it cannot parse, is logged at
     * WARN by the key alone, and read as no lease: the leases of the instances that hold one come back as they renew.
     *
     * @param key  the budget key it is kept under, for the log
     * @param form the form, or {@code null} for none
     * @return the leases
     */
    public static List<Lease> readLeases(String key, byte[] form) {
        if (form == null) {
            return List.of();
        }
        JsonNode node = parse(form);
        if (node == null || node.path(VERSION_FIELD).asInt(-1) != VERSION || !node.path(LEASES).isArray()) {
            LOG.warn("The kept leases of the host {} cannot be read: they are ignored", key);
            return List.of();
        }
        try {
            List<Lease> leases = new ArrayList<>();
            for (JsonNode one : node.get(LEASES)) {
                leases.add(new Lease(required(one, INSTANCE).asText(), required(one, SHARE).asInt(),
                        required(one, PARTS).asInt(), required(one, USED).asInt(), integer(one, WANTS),
                        integer(one, AT_ONCE), one.hasNonNull(SPACING) ? Duration.ofNanos(one.get(SPACING).asLong())
                        : null, Instant.ofEpochMilli(required(one, EXPIRES).asLong()), allotments(one.path(ALLOTMENTS))));
            }
            return List.copyOf(new Budget(null, leases).leases());
        } catch (IllegalArgumentException | DateTimeException _) {
            LOG.warn("The kept leases of the host {} cannot be read: they are ignored", key);
            return List.of();
        }
    }

    /**
     * Writes the allotments of one lease in the form of this dc, for a store that keeps a lease's numbers in columns
     * of its own.
     *
     * @param allotments the allotments
     * @return the form, UTF-8 JSON
     */
    public static byte[] writeAllotments(List<Allotment> allotments) {
        ObjectNode node = JSON.createObjectNode();
        node.put(VERSION_FIELD, VERSION);
        allotments(node.putArray(ALLOTMENTS), allotments);
        try {
            return JSON.writeValueAsBytes(node);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Reads the allotments of one lease. A form of a version this dc does not read, or one it cannot parse, is logged
     * at WARN by the key alone, and read as none: the instance that holds the lease is granted units again as it
     * renews, and until then what it held counts as spent.
     *
     * @param key  the key the lease is kept under, for the log
     * @param form the form, or {@code null} for none
     * @return the allotments
     */
    public static List<Allotment> readAllotments(String key, byte[] form) {
        if (form == null) {
            return List.of();
        }
        JsonNode node = parse(form);
        if (node == null || node.path(VERSION_FIELD).asInt(-1) != VERSION || !node.path(ALLOTMENTS).isArray()) {
            LOG.warn("The kept allotments of the host {} cannot be read: they are ignored", key);
            return List.of();
        }
        try {
            return allotments(node.get(ALLOTMENTS));
        } catch (IllegalArgumentException _) {
            LOG.warn("The kept allotments of the host {} cannot be read: they are ignored", key);
            return List.of();
        }
    }

    private static void allotments(ArrayNode array, List<Allotment> allotments) {
        for (Allotment allotment : allotments) {
            ObjectNode one = array.addObject();
            one.put(WINDOW, allotment.window().toMillis());
            one.put(FIXED, allotment.fixed());
            one.put(GRANTED, allotment.granted());
            one.put(SPENT, allotment.spent());
            if (allotment.wants() == null) {
                one.putNull(WANTS);
            } else {
                one.put(WANTS, allotment.wants().longValue());
            }
            if (allotment.counted() != null) {
                one.put(COUNTED, allotment.counted().toEpochMilli());
                one.put(COUNTS, allotment.counts());
            }
        }
    }

    // the allotments of a lease's form; none when the field is missing
    private static List<Allotment> allotments(JsonNode array) {
        if (!array.isArray()) {
            return List.of();
        }
        List<Allotment> allotments = new ArrayList<>();
        for (JsonNode one : array) {
            allotments.add(new Allotment(Duration.ofMillis(required(one, WINDOW).asLong()), required(one, FIXED)
                    .asBoolean(), required(one, GRANTED).asLong(), required(one, SPENT).asLong(),
                    one.hasNonNull(WANTS) ? one.get(WANTS).asLong() : null,
                    one.hasNonNull(COUNTED) ? Instant.ofEpochMilli(one.get(COUNTED).asLong()) : null,
                    one.hasNonNull(COUNTED) ? one.path(COUNTS).asLong() : 0));
        }
        return List.copyOf(allotments);
    }

    // the JSON object of a form, or null when it is not one
    private static JsonNode parse(byte[] form) {
        if (form == null || form.length == 0) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(form);
            return node != null && node.isObject() ? node : null;
        } catch (IOException _) {
            return null;
        }
    }

    private static JsonNode required(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException("no " + field);
        }
        return value;
    }

    private static Integer integer(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asInt() : null;
    }
}
