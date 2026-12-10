package io.descoped.dc.connector.sharepoint.graph;

/**
 * The parts of the walk, each with a state of its own: a site ({@code site:{siteId}}: its record's hash and its drives
 * with theirs) and a drive ({@code drive:{driveId}}: the link of its delta). A part's key holds ids only.
 */
public final class Parts {

    /**
     * The prefix of a site's part.
     */
    public static final String SITE = "site:";

    /**
     * The prefix of a drive's part.
     */
    public static final String DRIVE = "drive:";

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
     * The position of a record dc's walk writes when a site or a drive the state had is gone from Graph.
     *
     * @param part the part's key
     * @param pass the pass
     * @return the position: {@code site:{id}:gone:{pass}} or {@code drive:{id}:gone:{pass}}
     */
    public static String gone(String part, long pass) {
        return part + ":gone:" + pass;
    }
}
