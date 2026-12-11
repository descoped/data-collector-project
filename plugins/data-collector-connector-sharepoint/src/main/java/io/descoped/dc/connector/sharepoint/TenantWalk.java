package io.descoped.dc.connector.sharepoint;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.connector.sharepoint.drives.DriveWalk;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;
import io.descoped.dc.connector.sharepoint.lists.ListWalk;
import io.descoped.dc.connector.sharepoint.pages.SitePages;
import io.descoped.dc.connector.sharepoint.sites.Discovery;
import io.descoped.dc.connector.sharepoint.sites.SiteBatch;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A pass over a tenant, in an order that depends on the text and Graph's answers alone:
 * <ol>
 * <li>The sites are found ({@link Discovery}) and sorted by id.</li>
 * <li>For each site, in that order: its batch ({@link SiteBatch}: its record, its drives' and its lists' when they
 * changed), then each of its drives, sorted by id, one at a time ({@link DriveWalk}: the drive's delta, page by page),
 * then each of its lists the same way ({@link ListWalk}), then its pages ({@link SitePages}).</li>
 * <li>A site the state had and the pass did not find is asked for by its id: when Graph answers {@code 404} or
 * {@code 410} it is gone, a record at {@code site:{siteId}:gone:{pass}} and one for each of its drives and lists;
 * when Graph still gives it ({@code 200}, or {@code 403} to an app that may no longer read it) the text no longer
 * reads it, and the records are {@code unread}. Either way its parts, its pages' among them, are removed.</li>
 * <li>A site's pages the text no longer reads ({@code site-pages none}) get a record
 * {@code pages:{siteId}:unread:{pass}}, and their parts are removed.</li>
 * </ol>
 */
final class TenantWalk implements Walk {

    private static final long MB = 1L << 20;

    private final Connector connector;

    TenantWalk(Connector connector) {
        this.connector = connector;
    }

    // what the text says
    private record Wanted(Discovery.Wanted sites, SiteBatch.Named drives, SiteBatch.Named lists, boolean pages,
                          long most, boolean versions) {
    }

    @Override
    public void run(WalkContext context) throws InterruptedException {
        Wanted wanted = wanted(context);
        Graph graph = new Graph(context);
        long pass = context.state().pass();
        List<Discovery.Site> sites = Discovery.sites(graph, wanted.sites());
        Set<String> ids = new TreeSet<>();
        for (Discovery.Site site : sites) {
            ids.add(site.id());
            SiteBatch.Contents contents = SiteBatch.write(graph, site, pass, wanted.drives(), wanted.lists());
            for (String drive : contents.drives()) {
                DriveWalk.walk(graph, drive, pass, wanted.most(), wanted.versions());
            }
            for (String list : contents.lists()) {
                ListWalk.walk(graph, site.id(), list, pass);
            }
            if (wanted.pages()) {
                SitePages.walk(graph, site.id(), pass);
            } else {
                SitePages.unread(context, site.id(), pass);
            }
        }
        leftSites(context, graph, ids, pass);
    }

    // the sites the state has and the pass did not find: each is read as gone, or as no longer read
    private static void leftSites(WalkContext context, Graph graph, Set<String> ids, long pass)
            throws InterruptedException {
        for (String part : new TreeSet<>(context.state().parts())) {
            String id = part.startsWith(Parts.SITE) ? part.substring(Parts.SITE.length()) : null;
            if (id == null || ids.contains(id)) {
                continue;
            }
            boolean exists = exists(graph, id);
            // first the parts of its pages, any number, in commits of a bounded size: a run stopped among them
            // finds the site's part still there, and goes on
            SitePages.remove(context, SitePages.parts(context, id), PartChanges.none());
            JsonNode state = context.state().part(part).map(Graph::json).orElse(Graph.object());
            PartChanges changes = PartChanges.none().remove(SiteBatch.left(context, part, pass, "site", id, exists));
            for (Iterator<String> drives = state.path("drives").fieldNames(); drives.hasNext(); ) {
                String drive = drives.next();
                changes = changes.remove(SiteBatch.left(context, Parts.drive(drive), pass, "drive", drive, exists));
            }
            for (Iterator<String> lists = state.path("lists").fieldNames(); lists.hasNext(); ) {
                String list = lists.next();
                changes = changes.remove(SiteBatch.left(context, Parts.list(id, list), pass, "list", list, exists));
            }
            context.commit(changes);
        }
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
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "sites" -> {
                    all = line.has("all");
                    exceptPersonal = line.has("personal");
                    for (Value site : line.texts("site")) {
                        urls.add(context.fill(site));
                    }
                }
                case "drives" -> drives = named(line, "drive");
                case "lists" -> lists = named(line, "list");
                case "site-pages" -> pages = line.has("all");
                case "files" -> most = line.has("none") ? 0 : line.number("most") * MB;
                case "versions" -> versions = line.has("all");
                default -> {
                    // auth: the login is dc's
                }
            }
        }
        return new Wanted(new Discovery.Wanted(all, exceptPersonal, urls), drives, lists, pages, most, versions);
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
