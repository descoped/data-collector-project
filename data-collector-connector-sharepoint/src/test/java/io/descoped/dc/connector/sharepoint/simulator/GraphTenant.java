package io.descoped.dc.connector.sharepoint.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A SharePoint Online tenant as Microsoft Graph v1.0 shows it, laid out by a test, from Microsoft's public
 * documentation only (Graph's reference of sites, drives, driveItem delta and content download, and the guidance on
 * scanning at scale). It answers the requests of a scripted source ({@link #answer}, {@link #headers}), at whatever
 * origin the test maps to it:
 * <ul>
 * <li>{@code GET /v1.0/sites/getAllSites}, paged by {@code $skiptoken}, personal sites among them, or {@code 403}
 * when the app may read only granted sites ({@link #sitesSelected()});</li>
 * <li>{@code GET /v1.0/sites/{hostname}:/{path}} and {@code /v1.0/sites/{hostname}}, a site by its path;
 * {@code GET /v1.0/sites/{id}/sites}, its subsites; {@code GET /v1.0/sites/{id}/drives}, its drives;</li>
 * <li>{@code GET /v1.0/drives/{id}/root/delta}: the whole drive, the root first, then, from the {@code deltaLink} of
 * the last page, the items changed since, each in its state now, a deleted one with the {@code deleted} facet and no
 * name; paged by {@code @odata.nextLink}; {@code token=<time>} for the changes since a time; {@code 410} with
 * {@code resyncChangesApplyDifferences} and a {@code Location} for a delta link it has forgotten
 * ({@link #forgetDeltaLinks()}), and for a time too ({@link #refuseTimes()});</li>
 * <li>{@code GET /v1.0/drives/{d}/items/{i}/content}: {@code 302} to a pre-authenticated URL at the file host, whose
 * {@code tempauth} is the credential; the file host answers {@code 401} to a request that carries an
 * {@code Authorization}.</li>
 * </ul>
 * What the documentation leaves open, the tenant takes from the shapes the documentation shows: the ids (a site's
 * {@code hostname,siteCollectionId,webId}, a drive's {@code b!...}), the order of an enumeration (the order items
 * were made in) and the tokens of its links (its own).
 */
public final class GraphTenant {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant EPOCH = Instant.parse("2026-01-05T08:00:00Z");
    private static final Pattern DRIVE_PATH = Pattern.compile("/v1\\.0/drives/([^/]+)/(root/delta|items/([^/]+)/content)");
    private static final Pattern SITE_PATH = Pattern.compile("/v1\\.0/sites/([^/:]+)(?::(/.*))?");
    private static final Pattern SITE_CHILDREN = Pattern.compile("/v1\\.0/sites/([^/]+)/(sites|drives)");

    /**
     * The path of a file's pre-authenticated download at the file host.
     */
    public static final String DOWNLOAD = "/_layouts/15/download.aspx";

    private final String graph;
    private final String files;
    private final Map<String, Site> sites = new LinkedHashMap<>();
    private final Map<String, Drive> drives = new LinkedHashMap<>();
    private int pageSize = 3;
    private boolean selected;
    private boolean forgetDeltaLinks;
    private boolean refuseTimes;
    private boolean downloadUrls;
    // the ids of the items a delta gives again, on the page after their own, as Graph's delta may
    private final Set<String> again = new HashSet<>();
    // the Location of the answer this thread gave last: a redirect's, or a 410's
    private final ThreadLocal<String> location = new ThreadLocal<>();

    private final class Site {
        final String key;
        final String id;
        final String hostname;
        final String path;
        final boolean personal;
        final String parent;
        final List<String> drives = new ArrayList<>();

        Site(String key, String hostname, String path, boolean personal, String parent) {
            this.key = key;
            this.hostname = hostname;
            this.path = path;
            this.personal = personal;
            this.parent = parent;
            this.id = hostname + "," + uuid("collection:" + (parent == null ? key : parent)) + "," + uuid("web:" + key);
        }

        ObjectNode json() {
            ObjectNode site = JSON.createObjectNode();
            site.put("id", id);
            site.put("name", key);
            site.put("displayName", key.toUpperCase(java.util.Locale.ROOT));
            site.put("webUrl", "https://" + hostname + path);
            site.put("createdDateTime", time(0));
            site.put("lastModifiedDateTime", time(0));
            site.put("isPersonalSite", personal);
            site.putObject("siteCollection").put("hostname", hostname);
            return site;
        }
    }

    private final class Drive {
        final String key;
        final String id;
        final String name;
        final String site;
        final Map<String, Item> items = new LinkedHashMap<>();
        // the change of each change number, so a time token finds its change
        final List<Instant> changes = new ArrayList<>();
        long seq;

        Drive(String key, String name, String site) {
            this.key = key;
            this.name = name;
            this.site = site;
            this.id = "b!" + HexFormat.of().formatHex(key.getBytes(StandardCharsets.UTF_8));
            Item root = new Item("root", "root", null, null);
            items.put(root.key, root);
            change(root);
        }

        void change(Item item) {
            seq++;
            changes.add(now());
            item.changed = seq;
            item.version++;
        }

        ObjectNode json() {
            ObjectNode drive = JSON.createObjectNode();
            drive.put("id", id);
            drive.put("name", name);
            drive.put("driveType", sites.get(site).personal ? "business" : "documentLibrary");
            drive.put("webUrl", "https://" + sites.get(site).hostname + sites.get(site).path + "/" + name);
            drive.put("createdDateTime", time(0));
            drive.put("lastModifiedDateTime", time(0));
            return drive;
        }
    }

    private final class Item {
        final String key;
        final String name;
        final String folder;
        byte[] content;
        long version;
        long changed;
        long created;
        boolean deleted;

        Item(String key, String name, String folder, byte[] content) {
            this.key = key;
            this.name = name;
            this.folder = folder;
            this.content = content;
        }

        String id() {
            return key.equals("root") ? "01ROOT" : "01" + HexFormat.of().formatHex(key.getBytes(StandardCharsets.UTF_8))
                    .toUpperCase(java.util.Locale.ROOT);
        }

        ObjectNode json(Drive drive) {
            ObjectNode item = JSON.createObjectNode();
            item.put("id", id());
            if (deleted) {
                item.putObject("deleted").put("state", "deleted");
                item.putObject("parentReference").put("driveId", drive.id).put("driveType", "documentLibrary");
                return item;
            }
            item.put("name", name);
            item.put("eTag", "\"{" + uuid(drive.key + "/" + key).toUpperCase(java.util.Locale.ROOT) + "}," + version
                    + "\"");
            item.put("cTag", "\"c:{" + uuid(drive.key + "/" + key).toUpperCase(java.util.Locale.ROOT) + "},"
                    + version + "\"");
            item.put("createdDateTime", time(created));
            item.put("lastModifiedDateTime", time(changed));
            ObjectNode parent = item.putObject("parentReference");
            parent.put("driveId", drive.id);
            parent.put("driveType", "documentLibrary");
            if (key.equals("root")) {
                item.putObject("root");
                item.putObject("folder").put("childCount", drive.items.size() - 1);
                item.put("size", 0);
                return item;
            }
            parent.put("id", drive.items.get(folder).id());
            parent.put("path", "/drive/root:");
            if (content == null) {
                item.putObject("folder").put("childCount", 0);
                item.put("size", 0);
            } else {
                item.put("size", content.length);
                item.putObject("file").put("mimeType", "application/octet-stream");
                if (downloadUrls) {
                    item.put("@microsoft.graph.downloadUrl", download(drive, this));
                }
            }
            return item;
        }
    }

    /**
     * A tenant with nothing in it.
     *
     * @param graph the base of Graph's links, such as {@code https://graph.microsoft.com/v1.0}
     * @param files the origin of the file host, such as {@code https://contoso.sharepoint.com}
     */
    public GraphTenant(String graph, String files) {
        this.graph = graph;
        this.files = files;
    }

    private static String uuid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String time(long minutes) {
        return DateTimeFormatter.ISO_INSTANT.format(EPOCH.plus(Duration.ofMinutes(minutes)));
    }

    private Instant now() {
        return Instant.now();
    }

    /**
     * Sets how many elements a page of a listing or a delta holds.
     *
     * @param size the size
     * @return this tenant
     */
    public synchronized GraphTenant pageSize(int size) {
        this.pageSize = size;
        return this;
    }

    /**
     * Adds a site at the tenant's host, {@code contoso.sharepoint.com}.
     *
     * @param key  the site's name, which its ids are made from
     * @param path its server-relative path, such as {@code /sites/hr}
     * @return this tenant
     */
    public synchronized GraphTenant site(String key, String path) {
        sites.put(key, new Site(key, "contoso.sharepoint.com", path, false, null));
        return this;
    }

    /**
     * Adds a personal site (OneDrive for Business), at {@code contoso-my.sharepoint.com}.
     *
     * @param key  the site's name
     * @param path its path, such as {@code /personal/adele_contoso_com}
     * @return this tenant
     */
    public synchronized GraphTenant personalSite(String key, String path) {
        sites.put(key, new Site(key, "contoso-my.sharepoint.com", path, true, null));
        return this;
    }

    /**
     * Adds a subsite of a site.
     *
     * @param parent the site
     * @param key    the subsite's name
     * @param path   its path
     * @return this tenant
     */
    public synchronized GraphTenant subsite(String parent, String key, String path) {
        sites.put(key, new Site(key, sites.get(parent).hostname, path, false, parent));
        return this;
    }

    /**
     * Removes a site and its drives.
     *
     * @param key the site
     * @return this tenant
     */
    public synchronized GraphTenant removeSite(String key) {
        Site site = sites.remove(key);
        site.drives.forEach(drives::remove);
        return this;
    }

    /**
     * Adds a drive (a document library) to a site.
     *
     * @param site the site
     * @param key  the drive's key, which its id is made from
     * @param name its name
     * @return this tenant
     */
    public synchronized GraphTenant drive(String site, String key, String name) {
        drives.put(key, new Drive(key, name, site));
        sites.get(site).drives.add(key);
        return this;
    }

    /**
     * Adds a folder to a drive's root.
     *
     * @param drive the drive
     * @param key   the folder's name
     * @return this tenant
     */
    public synchronized GraphTenant folder(String drive, String key) {
        return put(drive, key, null);
    }

    /**
     * Adds a file to a drive's root, or changes its content.
     *
     * @param drive   the drive
     * @param key     the file's name
     * @param content its content
     * @return this tenant
     */
    public synchronized GraphTenant file(String drive, String key, String content) {
        return file(drive, key, content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Adds a file to a drive's root, or changes its content.
     *
     * @param drive   the drive
     * @param key     the file's name
     * @param content its content
     * @return this tenant
     */
    public synchronized GraphTenant file(String drive, String key, byte[] content) {
        return put(drive, key, content.clone());
    }

    private GraphTenant put(String driveKey, String key, byte[] content) {
        Drive drive = drives.get(driveKey);
        Item item = drive.items.get(key);
        if (item == null) {
            item = new Item(key, key, "root", content);
            drive.items.put(key, item);
            item.created = drive.seq + 1;
        } else {
            item.content = content;
        }
        drive.change(item);
        return this;
    }

    /**
     * Deletes a file or a folder.
     *
     * @param drive the drive
     * @param key   the item
     * @return this tenant
     */
    public synchronized GraphTenant delete(String drive, String key) {
        Drive the = drives.get(drive);
        Item item = the.items.get(key);
        item.deleted = true;
        the.change(item);
        return this;
    }

    /**
     * Refuses {@code getAllSites} with {@code 403}, as Graph does for an app granted {@code Sites.Selected}.
     *
     * @return this tenant
     */
    public synchronized GraphTenant sitesSelected() {
        this.selected = true;
        return this;
    }

    /**
     * Gives an item of a drive again in each delta that lists it, on the page after its own (or at the end): Graph's
     * delta may give an item more than once.
     *
     * @param drive the drive
     * @param key   the item
     * @return this tenant
     */
    public synchronized GraphTenant again(String drive, String key) {
        again.add(itemId(drive, key));
        return this;
    }

    /**
     * Forgets every delta link given so far: each answers {@code 410}.
     *
     * @return this tenant
     */
    public synchronized GraphTenant forgetDeltaLinks() {
        this.forgetDeltaLinks = true;
        return this;
    }

    /**
     * Refuses the changes since a time too, with {@code 410}.
     *
     * @return this tenant
     */
    public synchronized GraphTenant refuseTimes() {
        this.refuseTimes = true;
        return this;
    }

    /**
     * Gives each file of a delta its {@code @microsoft.graph.downloadUrl}, as Graph may.
     *
     * @return this tenant
     */
    public synchronized GraphTenant downloadUrls() {
        this.downloadUrls = true;
        return this;
    }

    /**
     * The id of a site.
     *
     * @param key the site
     * @return its id
     */
    public synchronized String siteId(String key) {
        return sites.get(key).id;
    }

    /**
     * The id of a drive.
     *
     * @param key the drive
     * @return its id
     */
    public synchronized String driveId(String key) {
        return drives.get(key).id;
    }

    /**
     * The id of an item.
     *
     * @param drive the drive
     * @param key   the item
     * @return its id
     */
    public synchronized String itemId(String drive, String key) {
        return drives.get(drive).items.get(key).id();
    }

    /**
     * The answer to a request.
     *
     * @param request the request
     * @return the answer
     */
    public synchronized Answer answer(Received request) {
        location.remove();
        String path = request.path();
        if (path.equals(DOWNLOAD)) {
            return file(request);
        }
        if (!request.method().equals("GET")) {
            return error(405, "invalidRequest");
        }
        if (path.equals("/v1.0/sites/getAllSites")) {
            if (selected) {
                return error(403, "accessDenied");
            }
            List<ObjectNode> all = sites.values().stream().map(Site::json).toList();
            return page(all, request.query("$skiptoken"), graph + "/sites/getAllSites?$skiptoken=", null);
        }
        Matcher children = SITE_CHILDREN.matcher(path);
        if (children.matches()) {
            Site site = byId(children.group(1));
            if (site == null) {
                return error(404, "itemNotFound");
            }
            List<ObjectNode> listed = children.group(2).equals("sites")
                    ? sites.values().stream().filter(sub -> site.key.equals(sub.parent)).map(Site::json).toList()
                    : site.drives.stream().map(key -> drives.get(key).json()).toList();
            return page(listed, null, null, null);
        }
        Matcher drive = DRIVE_PATH.matcher(path);
        if (drive.matches()) {
            Drive the = drives.values().stream().filter(d -> d.id.equals(drive.group(1))).findFirst().orElse(null);
            if (the == null) {
                return error(404, "itemNotFound");
            }
            return drive.group(3) == null ? delta(the, request.query("token")) : content(the, drive.group(3));
        }
        Matcher site = SITE_PATH.matcher(path);
        if (site.matches()) {
            String hostname = site.group(1);
            String sitePath = site.group(2) == null ? "" : site.group(2);
            return sites.values().stream().filter(s -> s.hostname.equals(hostname) && s.path.equals(sitePath))
                    .findFirst().map(s -> json(200, s.json())).orElseGet(() -> error(404, "itemNotFound"));
        }
        return error(400, "invalidRequest");
    }

    /**
     * The headers of the answer to a request, besides its content type: the {@code Location} of a redirect and of a
     * {@code 410}, and the {@code Date}.
     *
     * @param request the request
     * @return the headers
     */
    public synchronized Map<String, String> headers(Received request) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(now().atZone(ZoneOffset.UTC)));
        if (location.get() != null) {
            headers.put("Location", location.get());
            location.remove();
        }
        return headers;
    }

    private String download(Drive drive, Item item) {
        return files + DOWNLOAD + "?UniqueId=" + uuid(drive.key + "/" + item.key) + "&tempauth=v1."
                + HexFormat.of().formatHex(uuid(drive.key + "/" + item.key + "@" + item.version)
                .getBytes(StandardCharsets.UTF_8), 0, 24);
    }

    private Answer content(Drive drive, String itemId) {
        Item item = drive.items.values().stream().filter(i -> i.id().equals(itemId) && !i.deleted).findFirst()
                .orElse(null);
        if (item == null || item.content == null) {
            return error(404, "itemNotFound");
        }
        location.set(download(drive, item));
        return new Answer(302, null, new byte[0], Duration.ZERO);
    }

    private Answer file(Received request) {
        if (request.header("Authorization") != null) {
            return new Answer(401, "text/plain", "a pre-authenticated URL takes no Authorization"
                    .getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }
        String uniqueId = request.query("UniqueId");
        for (Drive drive : drives.values()) {
            for (Item item : drive.items.values()) {
                if (uuid(drive.key + "/" + item.key).equals(uniqueId) && !item.deleted && item.content != null
                        && download(drive, item).endsWith("tempauth=" + request.query("tempauth"))) {
                    return new Answer(200, "application/octet-stream", item.content, Duration.ZERO);
                }
            }
        }
        return new Answer(404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8), Duration.ZERO);
    }

    // a delta: the whole drive (no token, or e<upto>-<offset>), or the changes since a delta link (d<since>,
    // c<since>-<upto>-<offset>) or a time
    private Answer delta(Drive drive, String token) {
        long since;
        long upto;
        int offset = 0;
        boolean whole;
        if (token == null) {
            whole = true;
            since = 0;
            upto = drive.seq;
        } else if (token.startsWith("e")) {
            String[] at = token.substring(1).split("-");
            whole = true;
            since = 0;
            upto = Long.parseLong(at[0]);
            offset = Integer.parseInt(at[1]);
        } else if (token.startsWith("d")) {
            if (forgetDeltaLinks) {
                return resync(drive);
            }
            whole = false;
            since = Long.parseLong(token.substring(1));
            upto = drive.seq;
        } else if (token.startsWith("c")) {
            String[] at = token.substring(1).split("-");
            whole = false;
            since = Long.parseLong(at[0]);
            upto = Long.parseLong(at[1]);
            offset = Integer.parseInt(at[2]);
        } else {
            Instant time;
            try {
                time = Instant.parse(token);
            } catch (DateTimeParseException _) {
                return error(400, "invalidRequest");
            }
            if (refuseTimes) {
                return resync(drive);
            }
            whole = false;
            since = 0;
            for (int n = 0; n < drive.changes.size(); n++) {
                if (drive.changes.get(n).isBefore(time)) {
                    since = n + 1L;
                }
            }
            upto = drive.seq;
        }
        long from = since;
        long to = upto;
        Predicate<Item> listed = whole
                ? item -> item.created <= to && !(item.deleted && item.changed <= to)
                : item -> item.changed > from && item.changed <= to;
        List<Item> items = drive.items.values().stream().filter(listed)
                .sorted(whole ? (a, b) -> Long.compare(a.created, b.created)
                        : (a, b) -> Long.compare(a.changed, b.changed)).toList();
        items = given(items);
        List<ObjectNode> page = items.stream().skip(offset).limit(pageSize).map(item -> item.json(drive)).toList();
        String base = graph + "/drives/" + drive.id + "/root/delta?token=";
        int next = offset + pageSize;
        ObjectNode json = JSON.createObjectNode();
        json.put("@odata.context", graph + "/$metadata#Collection(driveItem)");
        ArrayNode value = json.putArray("value");
        page.forEach(value::add);
        if (next < items.size()) {
            json.put("@odata.nextLink", base + (whole ? "e" + to + "-" + next : "c" + from + "-" + to + "-" + next));
        } else {
            json.put("@odata.deltaLink", base + "d" + to);
        }
        return json(200, json);
    }

    // the items of a delta with each one given again on the page after its own
    private List<Item> given(List<Item> items) {
        List<Item> given = new ArrayList<>(items);
        for (Item item : items) {
            if (again.contains(item.id())) {
                int at = given.indexOf(item);
                given.add(Math.min(given.size(), (at / pageSize + 1) * pageSize), item);
            }
        }
        return given;
    }

    private Answer page(List<ObjectNode> all, String skip, String nextBase, String context) {
        int offset = skip == null ? 0 : Integer.parseInt(skip);
        ObjectNode json = JSON.createObjectNode();
        if (context != null) {
            json.put("@odata.context", context);
        }
        ArrayNode value = json.putArray("value");
        int end = nextBase == null ? all.size() : Math.min(all.size(), offset + pageSize);
        all.subList(Math.min(offset, all.size()), end).forEach(value::add);
        if (end < all.size()) {
            json.put("@odata.nextLink", nextBase + end);
        }
        return json(200, json);
    }

    private Site byId(String id) {
        return sites.values().stream().filter(site -> site.id.equals(id)).findFirst().orElse(null);
    }

    private Answer resync(Drive drive) {
        location.set(graph + "/drives/" + drive.id + "/root/delta");
        ObjectNode json = JSON.createObjectNode();
        ObjectNode error = json.putObject("error");
        error.put("code", "resyncChangesApplyDifferences");
        error.put("message", "Resync required. Replace any local items with the server's version.");
        return json(410, json);
    }

    private static Answer error(int status, String code) {
        ObjectNode json = JSON.createObjectNode();
        ObjectNode error = json.putObject("error");
        error.put("code", code);
        error.put("message", "The simulated tenant answered " + status);
        return json(status, json);
    }

    private static Answer json(int status, ObjectNode json) {
        return Answer.json(status, json.toString());
    }
}
