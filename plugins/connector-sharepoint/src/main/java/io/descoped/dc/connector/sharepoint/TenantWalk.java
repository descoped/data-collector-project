package io.descoped.dc.connector.sharepoint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.connector.sharepoint.drives.Access;
import io.descoped.dc.connector.sharepoint.drives.DriveWalk;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Commits;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;
import io.descoped.dc.connector.sharepoint.lists.ListWalk;
import io.descoped.dc.connector.sharepoint.pages.SitePages;
import io.descoped.dc.connector.sharepoint.rest.RestHeld;
import io.descoped.dc.connector.sharepoint.rest.SitePermissions;
import io.descoped.dc.connector.sharepoint.sites.Discovery;
import io.descoped.dc.connector.sharepoint.sites.Held;
import io.descoped.dc.connector.sharepoint.sites.SiteBatch;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A pass over a tenant, in an order that depends on the text and Graph's answers alone:
 * <ol>
 * <li>The sites are found ({@link Discovery}) and sorted by id.</li>
 * <li>For each site, in that order: its batch ({@link SiteBatch}: its record, its drives' and its lists' when they
 * changed; the hash of each is kept in the part of the drive or list, so a site has any number), then each of its
 * drives, sorted by id, one at a time ({@link DriveWalk}: the drive's delta, page by page), then each of its lists
 * the same way ({@link ListWalk}), then its pages ({@link SitePages}).</li>
 * <li>A site the state had and the pass did not find is asked for by its id: when Graph answers {@code 404} or
 * {@code 410} it is gone, a record at {@code site:{siteId}:gone:{pass}} and one for each of its drives and lists;
 * when Graph still gives it ({@code 200}, or {@code 403} to an app that may no longer read it) the text no longer
 * reads it, and the records are {@code unread}. Which of the two is decided once, and kept in the site's part before
 * the first record, so a run that goes on after a stop writes the same kind for the site and for its drives and
 * lists. Either way its parts, its pages' among them, are removed.</li>
 * <li>A site's pages the text no longer reads ({@code site-pages none}) get a record
 * {@code pages:{siteId}:unread:{pass}}, and their parts are removed.</li>
 * <li>With {@code permissions}, a drive's delta also gives who has access ({@link DriveWalk}).</li>
 * <li>With {@code site-permissions}, after a site's pages, who has access to the site, its lists and their items is
 * read from SharePoint's REST API with the login the text names ({@link SitePermissions}); a site that is gone has a
 * record for what was stored of it.</li>
 * </ol>
 */
final class TenantWalk implements Walk {

    private static final long MB = 1L << 20;
    // in a site's part, once a pass has found the site left: the pass, and whether Graph still gives the site
    private static final String LEFT_PASS = "leftPass";
    private static final String LEFT = "left";
    private static final String DRIVE = "drive";

    private final Connector connector;

    TenantWalk(Connector connector) {
        this.connector = connector;
    }

    // what the text says
    private record Wanted(Discovery.Wanted sites, SiteBatch.Named drives, SiteBatch.Named lists, boolean pages,
                          long most, boolean versions, Access.Wanted permissions, SitePermissions.Wanted rest) {
    }

    @Override
    public void run(WalkContext context) throws InterruptedException {
        Wanted wanted = wanted(context);
        Graph graph = new Graph(context);
        long pass = context.state().pass();
        List<Discovery.Site> sites = Discovery.sites(graph, wanted.sites());
        Held held = Held.of(context.state());
        RestHeld restHeld = RestHeld.of(context.state());
        if (wanted.rest().level() == SitePermissions.Level.NONE) {
            SitePermissions.dropAll(context, restHeld);
        }
        Set<String> ids = new TreeSet<>();
        for (Discovery.Site site : sites) {
            ids.add(site.id());
            SiteBatch.Contents contents = SiteBatch.write(graph, site, pass, wanted.drives(), wanted.lists(), held);
            for (String drive : contents.drives()) {
                DriveWalk.walk(graph, drive, pass, wanted.most(), wanted.versions(), wanted.permissions());
            }
            for (String list : contents.lists()) {
                ListWalk.walk(graph, site.id(), list, pass);
            }
            if (wanted.pages()) {
                SitePages.walk(graph, site.id(), pass);
            } else {
                SitePages.unread(context, site.id(), pass);
            }
            if (wanted.rest().level() != SitePermissions.Level.NONE) {
                SitePermissions.walk(graph, wanted.rest(), restHeld, site, contents.lists(), pass);
            }
        }
        leftSites(context, graph, held, restHeld, wanted.rest().level(), ids, pass);
    }

    // the sites the state has and the pass did not find: each is read as gone, or as no longer read
    private static void leftSites(WalkContext context, Graph graph, Held held, RestHeld restHeld,
                                  SitePermissions.Level rest, Set<String> ids, long pass) throws InterruptedException {
        for (String part : new TreeSet<>(context.state().parts())) {
            String id = part.startsWith(Parts.SITE) ? part.substring(Parts.SITE.length()) : null;
            if (id == null || ids.contains(id)) {
                continue;
            }
            boolean exists = decided(context, graph, part, id, pass);
            // first the parts of its pages, any number, in commits of a bounded size: a run stopped among them
            // finds the site's part still there, and goes on
            SitePages.remove(context, SitePages.parts(context, id), PartChanges.none());
            // then its drives and lists, the same way, and last the site's part
            Commits commits = new Commits(context);
            SiteBatch.left(context, part, pass, "site", id, exists);
            for (String drive : held.drives(id)) {
                commits.remove(SiteBatch.left(context, Parts.drive(drive), pass, DRIVE, drive, exists));
                SiteBatch.dropSweep(context, commits, DRIVE, drive);
            }
            for (String list : held.lists(id)) {
                commits.remove(SiteBatch.left(context, Parts.list(id, list), pass, "list", list, exists));
            }
            SitePermissions.leaving(context, commits, restHeld, id, rest, pass);
            commits.remove(part);
            commits.flush();
        }
    }

    // whether Graph still gives a site the pass did not find, asked once in a pass: the answer is committed in the
    // site's part before any record, and a run that goes on takes it from there
    private static boolean decided(WalkContext context, Graph graph, String part, String id, long pass)
            throws InterruptedException {
        JsonNode state = context.state().part(part).map(Graph::json).orElse(Graph.object());
        if (state.path(LEFT_PASS).asLong() == pass && state.has(LEFT)) {
            return state.path(LEFT).asBoolean();
        }
        boolean exists = exists(graph, id);
        ObjectNode decided = state instanceof ObjectNode object ? object.deepCopy() : Graph.object();
        decided.put(LEFT_PASS, pass);
        decided.put(LEFT, exists);
        context.commit(PartChanges.none().put(part, decided.toString()));
        return exists;
    }

    // whether Graph still gives a site the pass did not find
    private static boolean exists(Graph graph, String siteId) throws InterruptedException {
        Answer answer = graph.get("/sites/" + siteId);
        return switch (answer.status()) {
            case 200, 403 -> true;
            case 404, 410 -> false;
            default -> throw Graph.failed(Codes.REFUSED, "a site the pass did not find", answer);
        };
    }

    private Wanted wanted(WalkContext context) {
        boolean all = false;
        boolean exceptPersonal = false;
        List<String> urls = new ArrayList<>();
        SiteBatch.Named drives = new SiteBatch.Named(true, Set.of());
        SiteBatch.Named lists = new SiteBatch.Named(true, Set.of());
        boolean pages = true;
        long most = Long.MAX_VALUE;
        boolean versions = false;
        Access.Level permissions = Access.Level.NONE;
        boolean keepUrls = false;
        SitePermissions.Level level = SitePermissions.Level.NONE;
        String login = null;
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "sites" -> {
                    all = line.has("all");
                    exceptPersonal = line.has("personal");
                    for (Value site : line.texts("site")) {
                        urls.add(context.fill(site));
                    }
                }
                case "drives" -> drives = named(line, DRIVE);
                case "lists" -> lists = named(line, "list");
                case "site-pages" -> pages = line.has("all");
                case "files" -> most = line.has("none") ? 0 : line.number("most") * MB;
                case "versions" -> versions = line.has("all");
                case "permissions" -> permissions = access(line);
                case "links" -> keepUrls = line.has("keep-urls");
                case "site-permissions" -> {
                    level = roles(line);
                    login = line.has("none") ? null : line.login("login");
                }
                default -> {
                    // auth: the login is dc's
                }
            }
        }
        return new Wanted(new Discovery.Wanted(all, exceptPersonal, urls), drives, lists, pages, most, versions,
                new Access.Wanted(permissions, keepUrls), level == SitePermissions.Level.NONE
                ? SitePermissions.Wanted.NONE : new SitePermissions.Wanted(level, login, keepUrls));
    }

    // the permissions the line permissions reads
    private static Access.Level access(Line line) {
        if (line.has("files")) {
            return Access.Level.FILES;
        }
        return line.has("libraries") ? Access.Level.LIBRARIES : Access.Level.NONE;
    }

    // the role assignments the line site-permissions reads
    private static SitePermissions.Level roles(Line line) {
        if (line.has("none")) {
            return SitePermissions.Level.NONE;
        }
        if (line.has("items")) {
            return SitePermissions.Level.ITEMS;
        }
        return line.has("lists") ? SitePermissions.Level.LISTS : SitePermissions.Level.SITES;
    }

    private static SiteBatch.Named named(Line line, String slot) {
        boolean all = line.has("all");
        Set<String> names = new LinkedHashSet<>();
        if (!all && !line.has("none")) {
            names.addAll(line.names(slot));
        }
        return new SiteBatch.Named(all, names);
    }
}
