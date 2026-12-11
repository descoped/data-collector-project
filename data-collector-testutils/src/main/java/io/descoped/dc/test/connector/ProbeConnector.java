package io.descoped.dc.test.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.grammar.Block;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Taken;
import io.descoped.dc.api.grammar.TakenWord;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static io.descoped.dc.api.grammar.Part.keyword;
import static io.descoped.dc.api.grammar.Part.slot;

/**
 * A test connector, {@code probe 1}, whose walk is what the test running it says ({@link #walk}): so a test makes a
 * walk do what a well made connector never does, and sees what dc refuses. A deployment registers it, as dc's tests
 * do in their test resources. Its words are {@code note "text"}, whose value a walk may fill, and
 * {@code also auth name}, a login beside the block's own that a walk may send an ask with ({@link #logins()}):
 * <pre>
 * probe walk {
 *   auth graph
 *   also auth rest
 *   note "first"
 * }
 * </pre>
 */
public final class ProbeConnector implements ConnectorProvider {

    /**
     * The name of the connector.
     */
    public static final String NAME = "probe";

    /**
     * The code a probe restarts a part with.
     */
    public static final String AGAIN = "probe.again";

    private static final AtomicReference<Walk> WALK = new AtomicReference<>();
    private static final AtomicReference<Connector> GIVEN = new AtomicReference<>();

    /**
     * Creates the provider.
     */
    public ProbeConnector() {
        // a provider is made to read its name
    }

    /**
     * Sets the walk of the probe's runs from now on.
     *
     * @param walk the walk
     */
    public static void walk(Walk walk) {
        WALK.set(walk);
    }

    /**
     * The value of the first line {@code note} of the function the probe was last given, as the walk was given it.
     *
     * @return the value
     */
    public static Value note() {
        return GIVEN.get().lines().stream().filter(line -> line.word().equals("note")).findFirst().orElseThrow()
                .text("text");
    }

    /**
     * The logins of the lines {@code also} of the function the probe was last given, in order, as the walk was given
     * them: each one an ask may name ({@code Ask.withLogin}).
     *
     * @return the names of the logins
     */
    public static List<String> logins() {
        return GIVEN.get().lines().stream().filter(line -> line.word().equals("also"))
                .map(line -> line.login("login")).toList();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public FeatureVersion version() {
        return new FeatureVersion(1, 0);
    }

    @Override
    public String title() {
        return "The probe";
    }

    @Override
    public String meaning() {
        return "Walks as a test of dc says, for tests.";
    }

    @Override
    public FeatureGrammar grammar() {
        return new FeatureGrammar(List.of(new Block(NAME, "the probe", "What a probe's function says.",
                List.of("the login", "the notes"), null)),
                List.of(Word.of("also", NAME, "login", 0, "A login beside the block's own, which the walk may send"
                                + " an ask with.", keyword("auth"), slot("login", SlotKind.LOGIN, "login")),
                        Word.of("note", NAME, "notes", 1, "A note the walk may read.",
                                slot("text", SlotKind.STRING, "text"))),
                List.of(new Taken(TakenWord.AUTH, NAME, 0)),
                List.of(new Code(AGAIN, "The probe's source started a part over.")));
    }

    @Override
    public Walk walk(Connector connector) {
        GIVEN.set(connector);
        Walk walk = WALK.get();
        if (walk == null) {
            throw new IllegalStateException("No walk is set for the probe");
        }
        return walk;
    }
}
