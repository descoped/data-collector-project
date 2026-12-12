package io.descoped.dc.dsl.model.draft;

import java.util.List;

/**
 * The codes of the warnings of a draft ({@link SpecificationDrafts}): what the document does not give and a person
 * must write before the draft runs as a collection should. Each is also a comment in the draft, at its place.
 */
public final class DraftCodes {

    /**
     * The document declares no login dc can run, so the draft has none and its requests go without one.
     */
    public static final String NO_LOGIN = "draft.no-login";

    /**
     * An item has no version for its key: with the key alone an item is written once, and a change a later pass
     * lists is never written.
     */
    public static final String NO_VERSION = "draft.no-version";

    /**
     * The reader found no key of an item: the draft keys it by {@code id}, a guess.
     */
    public static final String NO_KEY = "draft.no-key";

    /**
     * The document gives a token URL and no issuer of a client credentials login: dc reads an issuer's metadata (RFC
     * 8414), so the draft's issuer is {@code https://issuer.invalid/}, which a person replaces.
     */
    public static final String NO_ISSUER = "draft.no-issuer";

    /**
     * A login of the document is one dc does not run as written: a person's sign-in (a journey writes it), a key in
     * the query or a cookie. A comment says what a person writes instead.
     */
    public static final String LOGIN_NOT_WRITTEN = "draft.login-not-written";

    /**
     * Where the service is was not given, nor is it in the document: the draft's parameter {@code service} is
     * {@code https://service.invalid}, a name that never resolves.
     */
    public static final String NO_SERVICE = "draft.no-service";

    /**
     * A resource pages by its {@code Link} header (RFC 8288), which dc cannot read: the draft asks its first page
     * alone.
     */
    public static final String LINK_HEADER = "draft.link-header";

    /**
     * The reader found no paging of a resource: the draft asks it once.
     */
    public static final String NO_PAGING = "draft.no-paging";

    /**
     * A resource pages by an offset and the document gives no page size: the draft's step is 100, a guess.
     */
    public static final String NO_PAGE_SIZE = "draft.no-page-size";

    /**
     * A resource's changes come by a delta link, but its pages do not follow by a link the delta link could replace:
     * the draft lists every item on each pass.
     */
    public static final String NO_DELTA = "draft.no-delta";

    /**
     * A resource pages by a cursor and its path has parameters: the next page's link the draft writes is the path
     * with the cursor, without the values of the path's parameters, which a person writes into it.
     */
    public static final String NEXT_DROPS_PATH = "draft.next-drops-path";

    /**
     * A name of the document is not a name of the language, or a parameter of a path has the name of a parameter
     * the draft has already, so the draft names it otherwise; or a path or a field it cannot write, which it leaves
     * out: the comment at the place says which.
     */
    public static final String RENAMED = "draft.renamed";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(NO_LOGIN, NO_VERSION, NO_KEY, NO_ISSUER, LOGIN_NOT_WRITTEN,
            NO_SERVICE, LINK_HEADER, NO_PAGING, NO_PAGE_SIZE, NO_DELTA, NEXT_DROPS_PATH, RENAMED);

    private DraftCodes() {
    }
}
