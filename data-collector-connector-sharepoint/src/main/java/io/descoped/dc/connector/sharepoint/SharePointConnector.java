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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The connector {@code sharepoint 1}: the sites of SharePoint Online, their document libraries and their files, read
 * through Microsoft Graph with the login of its block. Its source is Graph ({@code https://graph.microsoft.com/v1.0}),
 * and every request goes there; a file's download is Graph's redirect to the file's host, which dc follows without the
 * login. See {@link TenantWalk} for the walk, and {@code docs/user/sharepoint.md} for an operator's setup.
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
        return "Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, by their"
                + " delta links.";
    }

    @Override
    public FeatureGrammar grammar() {
        return SharePointWords.grammar();
    }

    @Override
    public List<Problem> check(Connector connector) {
        List<Problem> problems = new ArrayList<>();
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "sites" -> sites(line, problems);
                case "files" -> {
                    Long most = line.number("most");
                    if (most != null && (most == 0 || most > SharePointWords.MOST_MB)) {
                        problems.add(new Problem(line, "most", Codes.OUT_OF_RANGE, "The most megabytes of the"
                                + " line files is 0 or above " + SharePointWords.MOST_MB));
                    }
                }
                default -> {
                    // drives: names, nothing to check
                }
            }
        }
        return problems;
    }

    // each listed site an https URL with a host and no query or fragment, and listed once
    private static void sites(Line line, List<Problem> problems) {
        Set<String> seen = new HashSet<>();
        for (Value site : line.texts("site")) {
            if (!(site instanceof Template(String text)) || text.contains("${")) {
                continue;
            }
            if (!isSite(text)) {
                problems.add(new Problem(line, "site", Codes.NOT_A_SITE, "A listed site is not an https URL with a"
                        + " host and no query or fragment"));
            } else if (!seen.add(text.replaceAll("/+$", ""))) {
                problems.add(new Problem(line, "site", Codes.SITE_TWICE, "A site is listed twice"));
            }
        }
    }

    private static boolean isSite(String text) {
        try {
            URI uri = new URI(text);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawQuery() == null
                    && uri.getRawFragment() == null && uri.getRawUserInfo() == null;
        } catch (URISyntaxException _) {
            return false;
        }
    }

    @Override
    public Walk walk(Connector connector) {
        return new TenantWalk(connector);
    }
}
