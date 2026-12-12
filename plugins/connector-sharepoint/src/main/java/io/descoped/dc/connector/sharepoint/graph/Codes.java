package io.descoped.dc.connector.sharepoint.graph;

/**
 * The codes of the connector {@code sharepoint}: those of its check, and those its walk fails or starts a part over
 * with, each at the start of the reason of a failure.
 */
public final class Codes {

    /**
     * A listed site is not an {@code https} URL with a host and no query or fragment.
     */
    public static final String NOT_A_SITE = "sharepoint.not-a-site";

    /**
     * A site listed twice.
     */
    public static final String SITE_TWICE = "sharepoint.site-twice";

    /**
     * A number of megabytes out of its range.
     */
    public static final String OUT_OF_RANGE = "sharepoint.out-of-range";

    /**
     * The line {@code links} is given, and the text reads no permissions.
     */
    public static final String LINKS_UNUSED = "sharepoint.links-unused";

    /**
     * The line {@code site-permissions} reads role assignments, and names no login to ask SharePoint's REST API with.
     */
    public static final String SITE_PERMISSIONS_LOGIN = "sharepoint.site-permissions-login";

    /**
     * Graph refused the changes of a drive since its delta link, and since a time, or of a list since its delta link:
     * the drive or the list is listed again from its start.
     */
    public static final String RESYNC = "sharepoint.resync";

    /**
     * The text asks for more permissions than the run that gave a drive's delta link did ({@code permissions}): the
     * link was made without them, so the drive is listed again from its start.
     */
    public static final String REREAD = "sharepoint.reread";

    /**
     * Graph answered {@code getAllSites} with {@code 403}: the app may read only the sites it was granted, which the
     * text lists.
     */
    public static final String SITES_ALL_REFUSED = "sharepoint.sites-all-refused";

    /**
     * Graph answered a listed site with {@code 404}.
     */
    public static final String SITE_NOT_FOUND = "sharepoint.site-not-found";

    /**
     * A page of a delta with neither a next link nor a delta link.
     */
    public static final String NO_LINK = "sharepoint.no-link";

    /**
     * Graph answered what the walk cannot go on from.
     */
    public static final String REFUSED = "sharepoint.refused";

    /**
     * Graph answered with what is not JSON.
     */
    public static final String NOT_JSON = "sharepoint.not-json";

    private Codes() {
    }
}
