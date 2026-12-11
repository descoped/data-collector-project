package io.descoped.dc.connector.sharepoint.graph;

/**
 * The parts of the walk, each with a state of its own: a site ({@code site:{siteId}}: its record's hash and the pass
 * that listed its drives and lists), a drive ({@code drive:{driveId}}) and a list ({@code list:{siteId}/{listId}}),
 * each with the hash of its record, its site and the link of its delta, a site's pages ({@code pages:{siteId}}: the
 * pass that read them last), each page ({@code page:{siteId}/{pageId}}: its eTag) and, only while a drive's permissions
 * are swept, the sweep ({@code sweep:{driveId}}), so a site of any number of
 * drives, lists and pages keeps a state of its own for each. A part's key holds ids only.
 */
public final class Parts {

    /**
     * The prefix of the part of a drive's permissions sweep.
     */
    public static final String SWEEP = "sweep:";

    /**
     * The prefix of a site's part.
     */
    public static final String SITE = "site:";

    /**
     * The prefix of a drive's part.
     */
    public static final String DRIVE = "drive:";

    /**
     * The prefix of a list's part.
     */
    public static final String LIST = "list:";

    /**
     * The prefix of the part of a site's pages.
     */
    public static final String PAGES = "pages:";

    /**
     * The prefix of a page's part.
     */
    public static final String PAGE = "page:";

    private Parts() {
    }

    /**
     * The part of a site.
     *
     * @param siteId the site's id
     * @return the part's key
     */
    public static String site(String siteId) {
        return SITE + siteId;
    }

    /**
     * The part of a drive.
     *
     * @param driveId the drive's id
     * @return the part's key
     */
    public static String drive(String driveId) {
        return DRIVE + driveId;
    }

    /**
     * The part of a list.
     *
     * @param siteId the list's site
     * @param listId the list's id
     * @return the part's key
     */
    public static String list(String siteId, String listId) {
        return LIST + siteId + "/" + listId;
    }

    /**
     * The part of the sweep of a drive's permissions: the drive listed from its start for the permissions of each item
     * alone, when a folder's sharing changed and Graph does not say which items below it that changed.
     *
     * @param driveId the drive's id
     * @return the part's key
     */
    public static String sweep(String driveId) {
        return SWEEP + driveId;
    }

    /**
     * The part of a site's pages.
     *
     * @param siteId the site's id
     * @return the part's key
     */
    public static String pages(String siteId) {
        return PAGES + siteId;
    }

    /**
     * The part of a page.
     *
     * @param siteId the page's site
     * @param pageId the page's id
     * @return the part's key
     */
    public static String page(String siteId, String pageId) {
        return pagesOf(siteId) + pageId;
    }

    /**
     * The start of the key of each page's part of a site.
     *
     * @param siteId the site's id
     * @return {@code page:{siteId}/}
     */
    public static String pagesOf(String siteId) {
        return PAGE + siteId + "/";
    }

    /**
     * The position of a record dc's walk writes when a site, a drive, a list or a page the state had is gone from
     * Graph.
     *
     * @param part the part's key
     * @param pass the pass
     * @return the position: {@code site:{id}:gone:{pass}}, {@code drive:{id}:gone:{pass}},
     *         {@code list:{siteId}/{listId}:gone:{pass}} or {@code page:{siteId}/{pageId}:gone:{pass}}
     */
    public static String gone(String part, long pass) {
        return part + ":gone:" + pass;
    }

    /**
     * The position of a record dc's walk writes when a site, a drive or a list the state had still is in Graph and the
     * text no longer reads it, or a site's pages the text no longer reads.
     *
     * @param part the part's key
     * @param pass the pass
     * @return the position: {@code site:{id}:unread:{pass}}, {@code drive:{id}:unread:{pass}},
     *         {@code list:{siteId}/{listId}:unread:{pass}} or {@code pages:{siteId}:unread:{pass}}
     */
    public static String unread(String part, long pass) {
        return part + ":unread:" + pass;
    }
}
