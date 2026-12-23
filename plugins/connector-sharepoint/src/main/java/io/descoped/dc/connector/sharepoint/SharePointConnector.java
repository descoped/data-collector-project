package io.descoped.dc.connector.sharepoint;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.sites.Discovery;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The connector {@code sharepoint 1}: the sites of SharePoint Online, their document libraries and their files, read
 * through Microsoft Graph with the login of its block. Its source is Graph ({@code https://graph.microsoft.com/v1.0}),
 * and every request goes there; a file's download is Graph's redirect to the file's host, which dc follows without the
 * login. With {@code site-permissions} who has access to the sites, lists and list items is read from SharePoint's REST
 * API on the tenant's host, with another login of the block, whose token is for that host. See {@link TenantWalk} for
 * the walk, and {@code docs/sharepoint.md} of this module for an operator's setup.
 */
public final class SharePointConnector implements ConnectorProvider {

    /**
     * Creates the provider; it does nothing else.
     */
    public SharePointConnector() {
        // a provider is made to read its name: nothing to do
    }

    @Override
    public String name() {
        return SharePointWords.NAME;
    }

    @Override
    public FeatureVersion version() {
        return new FeatureVersion(1, 0);
    }

    @Override
    public String title() {
        return "SharePoint";
    }

    @Override
    public String meaning() {
        return "Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, following "
                + "their delta links, and the permissions on its sites, lists and list items through SharePoint's REST "
                + "API.";
    }

    @Override
    public FeatureGrammar grammar() {
        return SharePointWords.grammar();
    }

    @Override
    public List<Problem> check(Connector connector) {
        List<Problem> problems = new ArrayList<>();
        boolean reads = connector.lines().stream().anyMatch(line -> (line.word().equals("permissions")
                || line.word().equals("site-permissions")) && !line.has("none"));
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "sites" -> sites(line, problems);
                case "files" -> files(line, problems);
                case "site-permissions" -> sitePermissions(line, problems);
                case "links" -> links(line, reads, problems);
                default -> {
                    // drives: names, nothing to check
                }
            }
        }
        return problems;
    }

    // the line links matters only to a text that reads permissions or role assignments
    private static void links(Line line, boolean reads, List<Problem> problems) {
        if (!reads) {
            problems.add(new Problem(line, null, Codes.LINKS_UNUSED, "The line links is given and the specification"
                    + " reads no permissions or role assignments"));
        }
    }

    // each listed site an https URL with a host and no query or fragment, and listed once
    private static void sites(Line line, List<Problem> problems) {
        Set<String> seen = new HashSet<>();
        for (Value site : line.texts("site")) {
            if (!(site instanceof Template(String text)) || text.contains("${")) {
                continue;
            }
            if (!Discovery.isSite(text)) {
                problems.add(new Problem(line, "site", Codes.NOT_A_SITE, "A listed site is not an https URL with a"
                        + " host and no query or fragment"));
            } else if (!seen.add(withoutTrailingSlashes(text))) {
                problems.add(new Problem(line, "site", Codes.SITE_TWICE, "A site is listed twice"));
            }
        }
    }

    // the most megabytes of the line files: above 0, and at most MOST_MB
    private static void files(Line line, List<Problem> problems) {
        Long most = line.number("most");
        if (most != null && (most == 0 || most > SharePointWords.MOST_MB)) {
            problems.add(new Problem(line, "most", Codes.OUT_OF_RANGE, "The maximum megabytes in the line files is 0 or"
                    + " above " + SharePointWords.MOST_MB));
        }
    }

    // a login named when role assignments are read, and only then
    private static void sitePermissions(Line line, List<Problem> problems) {
        if (!line.has("none") && !line.has("with")) {
            problems.add(new Problem(line, "login", Codes.SITE_PERMISSIONS_LOGIN, "The line site-permissions reads"
                    + " role assignments and names no login after with auth"));
        } else if (line.has("none") && line.has("with")) {
            problems.add(new Problem(line, "login", Codes.SITE_PERMISSIONS_LOGIN, "The line site-permissions reads"
                    + " none and names a login: leave it out"));
        }
    }

    // a site's URL without the slashes that end it, so that two ways to write one site are one
    private static String withoutTrailingSlashes(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    @Override
    public Walk walk(Connector connector) {
        return new TenantWalk(connector);
    }
}
