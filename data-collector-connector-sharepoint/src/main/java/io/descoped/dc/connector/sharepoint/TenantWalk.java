package io.descoped.dc.connector.sharepoint;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.connector.sharepoint.drives.DriveWalk;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;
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
 * <li>For each site, in that order: its batch ({@link SiteBatch}: its record and its drives' when they changed), then
 * each of its drives, sorted by id, one at a time ({@link DriveWalk}: the drive's delta, page by page).</li>
 * <li>A site the state had and Graph no longer gives is gone: a record at {@code site:{siteId}:gone:{pass}}, one for
 * each of its drives, and its parts are removed.</li>
 * </ol>
 */
final class TenantWalk implements Walk {

    private static final long MB = 1L << 20;

    private final Connector connector;

    TenantWalk(Connector connector) {
        this.connector = connector;
    }

    // what the text says
    private record Wanted(Discovery.Wanted sites, SiteBatch.Drives drives, long most) {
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
            for (String drive : SiteBatch.write(graph, site, pass, wanted.drives())) {
                DriveWalk.walk(graph, drive, pass, wanted.most());
            }
        }
        for (String part : new TreeSet<>(context.state().parts())) {
            String id = part.startsWith(Parts.SITE) ? part.substring(Parts.SITE.length()) : null;
            if (id == null || ids.contains(id)) {
                continue;
            }
            JsonNode state = context.state().part(part).map(Graph::json).orElse(Graph.object());
            PartChanges changes = PartChanges.none().remove(SiteBatch.gone(context, part, pass, "site", id));
            for (Iterator<String> drives = state.path("drives").fieldNames(); drives.hasNext(); ) {
                String drive = drives.next();
                changes = changes.remove(SiteBatch.gone(context, Parts.drive(drive), pass, "drive", drive));
            }
            context.commit(changes);
        }
    }

    private Wanted wanted(WalkContext context) {
        boolean all = false;
        boolean exceptPersonal = false;
        List<String> urls = new ArrayList<>();
        boolean allDrives = true;
        Set<String> drives = new LinkedHashSet<>();
        long most = Long.MAX_VALUE;
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "sites" -> {
                    all = line.has("all");
                    exceptPersonal = line.has("personal");
                    for (Value site : line.texts("site")) {
                        urls.add(context.fill(site));
                    }
                }
                case "drives" -> {
                    allDrives = line.has("all");
                    if (!allDrives && !line.has("none")) {
                        drives.addAll(line.names("drive"));
                    }
                }
                case "files" -> most = line.has("none") ? 0 : line.number("most") * MB;
                default -> {
                    // auth: the login is dc's
                }
            }
        }
        return new Wanted(new Discovery.Wanted(all, exceptPersonal, urls), new SiteBatch.Drives(allDrives, drives),
                most);
    }
}
