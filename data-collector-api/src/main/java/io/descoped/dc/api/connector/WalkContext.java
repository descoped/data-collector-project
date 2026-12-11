package io.descoped.dc.api.connector;

import io.descoped.dc.api.model.Value;

import java.util.Optional;

/**
 * What a walk asks dc for ({@link Walk}): the values of its block, its requests, its places in the stream, the commits
 * of its state, and threads. dc implements it; a connector never does.
 * <p>
 * <b>The stream.</b> The walk asks for the place of each entry in the order the stream gives them
 * ({@link #expect}), and may fill and finish the places in any order, on any thread: dc publishes them in the order
 * they were asked for. A commit ({@link #commit}) writes a {@code walk} record to the page topic after every place
 * asked for before it, with the parts of the state it changed; the places asked for since the last commit are the
 * <em>batch</em> the record closes. A run that stops goes on from the last commit: the walk is given the state of
 * that commit, asks for the batch after it again, and dc writes no position of it that the stopped run wrote. A
 * position is written once in a pass, at the first place asked for it: a place at a position asked for before in the
 * pass, in this run or one before it, stores nothing, so a source that gives an item twice, in one page or in two, is
 * written once, also across a stop. The walk makes a position unique across the parts of a pass: a part's id goes into
 * a position wherever the source gives one event in more than one part. A position that a later pass gives again is
 * written again: that is dc's rule.
 * <p>
 * <b>The state</b> is the walk's own, by part ({@link WalkState}): a part is a unit of the walk with a small JSON
 * state of its own, such as a drive with the link of its next page. A part's key is made of ids and hashes, never a
 * name, a path or an email, since the page topic keeps it.
 * <p>
 * <b>Threads.</b> {@link #expect}, {@link #commit} and {@link #restarted} are called on the thread that runs the walk
 * only; {@link #send}, {@link #state}, {@link #tasks} and the places themselves on any thread. Work at once runs on
 * dc's threads ({@link #tasks}), never on the JVM's common pool, and a stop of the run cancels it.
 * <p>
 * A rule of dc that a call breaks fails the run with a code {@code connector.*}, which the call throws; the walk lets
 * it pass. The first refusal, and the task's limit of entries, stop the walk for good: every call after it throws it
 * again, and the run ends with it when the walk returns, even when the walk caught it.
 */
public interface WalkContext {

    /**
     * The text of a value of the connector's block, filled in from the specification's parameters, as dc fills a value
     * of its own words: a template's names, a setting or a call in a slot the connector keeps hidden. dc remembers
     * the text of a setting or a call: wherever an ask puts it, in its URL or a header, a log, a message and the
     * manifest show it masked.
     *
     * @param value a value of a line of the connector's block, as the connector was given it ({@code line.text(slot)})
     * @return the text; {@code null} for {@code null}
     * @throws IllegalArgumentException if the value is not one of the block the connector was given
     */
    String fill(Value value);

    /**
     * Sends a request through dc and gives its answer: with the login of the connector's block, or the one the ask
     * names ({@link Ask#withLogin}), the source's headers and its signer on the source's origin, the limits of the
     * host, the guard against addresses dc must not reach, the redirects, which dc follows one hop at a time, and the
     * most of a body. A {@code 401} with a login renews that login alone and sends the request again; a {@code 429}, a
     * {@code 503} and the other answers a source gives when it is busy or failing are dc's to wait for and send again;
     * every other answer is the walk's, of any status. A request that dc cannot have answered fails, and the walk lets
     * the failure pass.
     * <p>
     * An ask names a login only of those the block names ({@code Connector.logins()}): its {@code auth} line's, or one
     * a slot of the kind {@code login} names, by the name the text wrote ({@code connector.login}).
     * <p>
     * The URL is a path, which dc puts after the source's URL, or an absolute URL whose origin is the source's or one
     * the block's login lists with {@code for}; an ask with another login of the block goes only to an origin that
     * login lists, never to the source's ({@code connector.origin}). Another login's origins are not the ask's, so no
     * login's session goes where it is not for. No header of the ask may carry a
     * credential: {@code Authorization}, {@code Proxy-Authorization}, {@code Cookie} and a header the configuration
     * masks are refused, as are those dc or the HTTP client sets itself ({@code connector.header}), the
     * {@code Content-Type} among them: a {@code POST}'s is the one {@link Ask#post} gives with the body.
     *
     * @param ask the request
     * @return the answer
     * @throws InterruptedException when the thread is interrupted while it waits: the run was stopped
     */
    Answer send(Ask ask) throws InterruptedException;

    /**
     * Sends a request as {@link #send} does, with its body written to a temporary file of dc's, at most
     * {@code data.collector.http.max-stream-bytes}, in place of memory: for a document that may be larger than one
     * message of the store holds ({@link #maxBodyBytes()}), which is then stored in parts ({@link Download#part}).
     *
     * @param ask the request
     * @return the download, which the walk closes
     * @throws InterruptedException when the thread is interrupted while it waits: the run was stopped
     */
    Download download(Ask ask) throws InterruptedException;

    /**
     * Asks for the next place in the stream: the place of the entry at a position, after every place asked for
     * before it. On the thread that runs the walk only.
     * <p>
     * A position is at most the store's most bytes ({@code connector.position}); a batch holds at most 10000 places
     * ({@code connector.batch}). A position asked for before in the pass gives a place that stores nothing and is no
     * entry of the task's limit.
     *
     * @param position the position of the entry
     * @return the place, which the walk fills and finishes ({@link StreamSlot#done()})
     */
    StreamSlot expect(String position);

    /**
     * Commits the batch: writes a {@code walk} record after every place asked for so far, with the parts of the state
     * the batch changed, which a run that stops after it goes on from. A commit may change parts with no place asked
     * for since the last one, and may change none. On the thread that runs the walk only.
     * <p>
     * A part's key is 1 to 200 printable ASCII characters with no space and no {@code @} ({@code connector.part}); its
     * state is JSON of at most 64 KiB, and the changes of a commit at most 1 MiB ({@code connector.state}).
     *
     * @param changes the parts the batch put and removed
     */
    void commit(PartChanges changes);

    /**
     * Tells dc that the source started a part over: it refused what the part's state asked for and the walk lists
     * the part again from its start. The next commit's {@code walk} record names the part and the code, and dc writes
     * no position again that the part wrote in this pass, nor one of the batch not yet committed. On the thread that
     * runs the walk only.
     *
     * @param part the part's key
     * @param code why, a code the connector's words declare, such as {@code catalog.reset}
     */
    void restarted(String part, String code);

    /**
     * The state of the walk: the pass, and each part as the last commit left it.
     *
     * @return the state
     */
    WalkState state();

    /**
     * A group of work at once on dc's threads, owned by the calling thread, which forks into it and joins it. Close it
     * when done with it, in a {@code try}-with-resources: what still runs is cancelled. A group left open when the walk,
     * or the piece of work that made it, ends is closed by dc, which cancels what it still runs and fails the run
     * ({@code connector.open-group}).
     *
     * @return the group
     */
    WalkTasks tasks();

    /**
     * The most bytes a body dc stores may have: the least of the most of a body dc holds and of what one message of
     * the store may hold. A larger document is downloaded ({@link #download}) and stored in parts of at most this.
     *
     * @return the most bytes
     */
    long maxBodyBytes();

    /**
     * A key of the configuration that is the connector's own: {@code data.collector.connector.<name>.<key>}. No other
     * key of the configuration is given.
     *
     * @param key the key after the connector's prefix, such as {@code page-size}
     * @return its value, or empty when it has none
     * @throws IllegalArgumentException if the key is blank
     */
    Optional<String> configuration(String key);

    /**
     * Throws when the run was stopped, so a walk that does long work of its own ends at once.
     */
    void check();
}
