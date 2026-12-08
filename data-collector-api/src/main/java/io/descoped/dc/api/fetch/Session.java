package io.descoped.dc.api.fetch;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * A browser session a {@link Fetcher} opened for a journey ({@link Fetcher#session(SessionRequest)}): dc gives it the
 * journey's steps one at a time, in order, from one thread, each under dc's deadline, and reads the page and the
 * cookies when the steps in the browser end. A selector is a CSS selector, which the browser evaluates against the
 * page as it stands; a step acts on the first element it matches, and fails when it matches none.
 * <p>
 * A session reaches no address dc's guard refuses (loopback, private, link-local, shared or metadata). It asks
 * {@link FetcherContext#mayReach} before every URL it opens itself (the start and {@link #go}). In a session the
 * browser follows its own redirects and loads what a page asks for: those are held by an egress filter the operator
 * puts around the browser, which refuses those addresses and allows only listed hosts, and a provider opens no session
 * when the operator has given none. They are not intercepted, because the browser's reports of its traffic would carry
 * what was typed. The one request a session stops is the issuer's redirect of a login of the authorization code grant
 * ({@link SessionRequest#redirect()}), which no page can make, as only the issuer knows its state: the session asks the
 * browser to show it requests to that URL alone ({@link #waitForRedirect}).
 * <p>
 * Nothing of a session is recorded: a session never logs, nor puts in a message, a URL, a selector, a value, the
 * content of a page, a cookie, or what the browser reports of its traffic and its console, which would carry what was
 * typed. dc interrupts the thread of a step that takes longer than its deadline: a session stops then, and throws.
 * dc closes the session when the journey ends, whatever the end, and the browser with it; the close may come from
 * another thread while a step that did not stop is still in a method ({@link #close()}).
 */
public interface Session extends AutoCloseable {

    /**
     * Opens a URL in the top document, and waits until the page has loaded.
     *
     * @param url the URL, absolute
     * @throws IOException          when the page cannot be opened
     * @throws InterruptedException when the thread is interrupted
     */
    void go(URI url) throws IOException, InterruptedException;

    /**
     * Types a secret into the first element a selector matches in the top document, as a person types it; an element
     * in a frame is not looked for. Before it types, the session focuses the element and asks the secret whether it
     * may go to the origin of the top document ({@link SecretInput#mayGoTo(URI)}), and types nothing when it is not
     * one. After it typed, it checks that the document, its origin and the focused element are still the ones it
     * checked, and fails when one is not: a page that moves the focus or leaves its document between the check and
     * the typing has had the secret by then, and the failure stops the journey, but cannot take the secret back. The
     * secret's bytes are read inside {@link SecretInput#withSegment}, and no copy of them outlives the call. Once a
     * session has typed, or tried to, it gives the page and the cookies only when the top document is another than the
     * one it typed into: a script of that page may copy what was typed into the page, its title or a cookie, and a
     * matched wait on it does not make it safe to read.
     *
     * @param selector the selector of the field
     * @param secret   the secret
     * @throws IOException          when no element matches, the origin is not one the secret may go to, typing fails,
     *                              or the page changed while it typed; the message names neither the selector nor the
     *                              secret
     * @throws InterruptedException when the thread is interrupted
     */
    void type(String selector, SecretInput secret) throws IOException, InterruptedException;

    /**
     * Clicks the first element a selector matches.
     *
     * @param selector the selector
     * @throws IOException          when no element matches, or the click fails
     * @throws InterruptedException when the thread is interrupted
     */
    void click(String selector) throws IOException, InterruptedException;

    /**
     * Chooses the option of a value in the first {@code select} element a selector matches.
     *
     * @param selector the selector
     * @param value    the value of the option
     * @throws IOException          when no element matches, it is no {@code select}, or it has no option of the value
     * @throws InterruptedException when the thread is interrupted
     */
    void select(String selector, String value) throws IOException, InterruptedException;

    /**
     * Waits until the page matches a condition, at most a time.
     *
     * @param until what it waits for
     * @param upTo  the longest wait
     * @return {@code true} when the page matched, {@code false} when the time ran out first
     * @throws IOException          when the browser fails
     * @throws InterruptedException when the thread is interrupted
     */
    boolean waitFor(SessionWait until, Duration upTo) throws IOException, InterruptedException;

    /**
     * Waits until the session caught the redirect its request names ({@link SessionRequest#redirect()}), at most a
     * time, and gives its URL: the issuer's redirect to the client's redirect URI, with the code and the state in its
     * query, which the session stopped before it left the browser. The session catches it from its opening on, while
     * any step runs, and keeps the first it caught for this wait; it catches a {@code GET} of a document whose URL is
     * the redirect ({@link SessionRedirect#isIt}), and fails, unshown, every other request it is shown for. The URL is
     * secret: a session never logs it, nor puts it in a message.
     *
     * @param upTo the longest wait
     * @return the URL caught, or empty when the time ran out first
     * @throws IOException          when the session catches no redirect, or the browser fails
     * @throws InterruptedException when the thread is interrupted
     */
    Optional<URI> waitForRedirect(Duration upTo) throws IOException, InterruptedException;

    /**
     * The page as it stands: the HTML of the top document as the browser renders it, the URL it is at, without a
     * status, with the type {@code text/html}.
     *
     * @return the page
     * @throws IOException          when the page cannot be read, is larger than the most of a body dc takes
     *                              ({@link BodyTooLargeException}), or is the document the session typed into
     * @throws InterruptedException when the thread is interrupted
     */
    Fetched page() throws IOException, InterruptedException;

    /**
     * The cookies of the session that the browser would send to any of the origins, each with its domain, path,
     * {@code Secure}, {@code HttpOnly} and end as the browser holds them; dc keeps them for the run as a login's
     * cookies, and sends them only where both their rules and the login's origins allow.
     *
     * @param origins the origins, as URLs; their paths, queries and fragments are not read
     * @return the cookies; empty when there are none
     * @throws IOException          when the cookies cannot be read, or the top document is the one the session typed
     *                              into
     * @throws InterruptedException when the thread is interrupted
     */
    List<HttpCookie> cookies(List<URI> origins) throws IOException, InterruptedException;

    /**
     * Closes the session and its browser; it is not called again, and what the browser held is gone. It may be called
     * from another thread while another method of the session runs, when dc gave up on a step that did not stop at its
     * interrupt: the close then ends that method too, which throws, and the browser is closed all the same.
     */
    @Override
    void close();
}
