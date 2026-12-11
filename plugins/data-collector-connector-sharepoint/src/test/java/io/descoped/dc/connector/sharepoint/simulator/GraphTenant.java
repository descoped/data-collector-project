package io.descoped.dc.connector.sharepoint.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A SharePoint Online tenant as Microsoft Graph v1.0 shows it, laid out by a test, from Microsoft's public
 * documentation only (Graph's reference of sites, drives, lists, driveItem and listItem delta, content download,
 * versions and site pages, and the guidance on scanning at scale). It answers the requests of a scripted source
 * ({@link #answer}, {@link #headers}), at whatever origin the test maps to it:
 * <ul>
 * <li>{@code GET /v1.0/sites/getAllSites}, paged by {@code $skiptoken}, personal sites among them, or {@code 403}
 * when the app may read only granted sites ({@link #sitesSelected()});</li>
 * <li>{@code GET /v1.0/sites/{hostname}:/{path}} and {@code /v1.0/sites/{hostname}}, a site by its path, and
 * {@code /v1.0/sites/{id}}, a site by its id;
 * {@code GET /v1.0/sites/{id}/sites}, its subsites; {@code GET /v1.0/sites/{id}/drives}, its drives;
 * {@code GET /v1.0/sites/{id}/lists}, its lists: each drive as a {@code documentLibrary}, the site's pages as a
 * {@code webPageLibrary}, and its lists as {@code genericList}s;</li>
 * <li>{@code GET /v1.0/drives/{id}/root/delta}: the whole drive, the root first, then, from the {@code deltaLink} of
 * the last page, the items changed since, each in its state now, a deleted one with the {@code deleted} facet and no
 * name; paged by {@code @odata.nextLink}; {@code token=<time>} for the changes since a time; {@code 410} with
 * {@code resyncChangesApplyDifferences} and a {@code Location} for a delta link it has forgotten
 * ({@link #forgetDeltaLinks()}), and for a time too ({@link #refuseTimes()}); an item given again on the page after
 * its own ({@link #again});</li>
 * <li>{@code GET /v1.0/drives/{d}/items/{i}/permissions}: who has access to an item, its effective permissions as
 * Graph's list-permissions reference shows them: a user ({@code grantedToV2} with {@code user} and {@code siteUser}),
 * a SharePoint group, a sharing link ({@code link} with {@code type}, {@code scope} and {@code webUrl}, and
 * {@code shareId}: both secrets), an invitation; an item inherits those of its folder until a test gives it its own
 * ({@link #grant}, {@link #shareLink}, {@link #invite}, {@link #revoke}, {@link #inherit}); paged by
 * {@code $skiptoken}; {@code 404} for an item that is gone. A delta that asks, with {@code Prefer:
 * deltashowsharingchanges}, marks each item whose sharing changed since its token with
 * {@code @microsoft.graph.sharedChanged}; the items below a folder whose sharing changed are not given by that
 * change, nor marked: what the documentation leaves open, the tenant takes in the way that leaves the walk the most
 * to do;</li>
 * <li>{@code GET /v1.0/sites/{s}/lists/{l}/items/delta}: a list's items the same way, each with its {@code fields}, a
 * deleted one with {@code deleted.state};</li>
 * <li>{@code GET /v1.0/drives/{d}/items/{i}/content}: {@code 302} to a pre-authenticated URL at the file host, whose
 * {@code tempauth} is the credential; the file host answers {@code 401} to a request that carries an
 * {@code Authorization};</li>
 * <li>{@code GET /v1.0/drives/{d}/items/{i}/versions}: the file's versions, newest first, the current one first; and
 * {@code .../versions/{v}/content}, {@code 302} to a previous version's bytes, {@code 400} for the current one ("not
 * supported");</li>
 * <li>{@code GET /v1.0/sites/{s}/pages/microsoft.graph.sitePage}, the site's pages sorted by name, paged by
 * {@code $skiptoken}; {@code GET /v1.0/sites/{s}/pages/{p}/microsoft.graph.sitePage}, a page, with its
 * {@code canvasLayout} when asked by {@code $expand=canvasLayout}.</li>
 * </ul>
 * The tenant keeps its own clock ({@link #clock}), so the same changes give the same answers, byte for byte. What the
 * documentation leaves open, the tenant takes from the shapes the documentation shows: the ids (a site's
 * {@code hostname,siteCollectionId,webId}, a drive's {@code b!...}, a list item's a number), the order of an
 * enumeration (the order items were made in) and the tokens of its links (its own); a link keeps the {@code fields} of
 * a list item delta that asked for them.
 */
public final class GraphTenant {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant EPOCH = Instant.parse("2026-01-05T08:00:00Z");
    private static final Pattern DELTA = Pattern.compile("/v1\\.0/drives/([^/]+)/root/delta");
    private static final Pattern CONTENT = Pattern.compile("/v1\\.0/drives/([^/]+)/items/([^/]+)/content");
    private static final Pattern PERMISSIONS = Pattern.compile(
            "/v1\\.0/drives/([^/]+)/items/([^/]+)/permissions");
    private static final Pattern VERSIONS = Pattern.compile("/v1\\.0/drives/([^/]+)/items/([^/]+)/versions");
    private static final Pattern VERSION_CONTENT = Pattern.compile(
            "/v1\\.0/drives/([^/]+)/items/([^/]+)/versions/([^/]+)/content");
    private static final Pattern SITE_PATH = Pattern.compile("/v1\\.0/sites/([^/:]+)(?::(/.*))?");
    private static final Pattern SITE_CHILDREN = Pattern.compile("/v1\\.0/sites/([^/]+)/(sites|drives|lists)");
    private static final Pattern LIST_DELTA = Pattern.compile("/v1\\.0/sites/([^/]+)/lists/([^/]+)/items/delta");
    private static final Pattern PAGES = Pattern.compile("/v1\\.0/sites/([^/]+)/pages/microsoft\\.graph\\.sitePage");
    private static final Pattern PAGE = Pattern.compile(
            "/v1\\.0/sites/([^/]+)/pages/([^/]+)/microsoft\\.graph\\.sitePage");

    /**
     * The path of a file's pre-authenticated download at the file host.
     */
    public static final String DOWNLOAD = "/_layouts/15/download.aspx";

    private final String graph;
    private final String files;
    private final Map<String, Site> sites = new LinkedHashMap<>();
    private final Map<String, Drive> drives = new LinkedHashMap<>();
    private final Map<String, SiteList> lists = new LinkedHashMap<>();
    private int pageSize = 3;
    // the tenant's clock: minutes after EPOCH, one more for each change, so two runs over the same changes see the
    // same times
    private long minutes;
    private boolean selected;
    private boolean forgetDeltaLinks;
    private boolean refuseTimes;
    private boolean downloadUrls;
    // while a delta that asked for them is answered: the change after which an item's sharing is marked as changed
    private Long markedSince;
    private int links;
    // the ids of the pages the listing gives and a page's own request answers 404 for
    private final Set<String> hiddenPages = new HashSet<>();
    // the items a delta gives again, on the page after their own, as Graph's delta may: by the delta's base and id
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
        final List<String> driveKeys = new ArrayList<>();
        final List<String> listKeys = new ArrayList<>();
        final Map<String, Page> pages = new LinkedHashMap<>();
        long pageChanges;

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

        // the site's lists as Graph lists them: its drives as document libraries, its pages' library, its lists
        List<ObjectNode> listsJson() {
            List<ObjectNode> all = new ArrayList<>();
            for (String drive : driveKeys) {
                Drive the = GraphTenant.this.drives.get(drive);
                all.add(library(uuid("library:" + drive), the.name, "documentLibrary"));
            }
            all.add(library(uuid("sitepages:" + key), "Site Pages", "webPageLibrary"));
            listKeys.forEach(list -> all.add(GraphTenant.this.lists.get(list).json()));
            return all;
        }

        private ObjectNode library(String libraryId, String name, String template) {
            ObjectNode list = JSON.createObjectNode();
            list.put("id", libraryId);
            list.put("name", name.replace(" ", ""));
            list.put("displayName", name);
            list.put("createdDateTime", time(0));
            list.put("lastModifiedDateTime", time(0));
            list.put("webUrl", "https://" + hostname + path + "/" + name.replace(" ", ""));
            ObjectNode facet = list.putObject("list");
            facet.put("hidden", false);
            facet.put("template", template);
            return list;
        }
    }

    // what a delta lists of an item: when it was made and changed, by the change numbers of its drive or list
    private record Entry(String id, long created, long changed, boolean deleted, Supplier<ObjectNode> json) {
    }

    // the change numbers of a drive or a list, and when each was made by the tenant's clock, so a time token finds
    // its change
    private final class Changes {
        final List<Instant> at = new ArrayList<>();
        long seq;

        long next() {
            seq++;
            at.add(tick());
            return seq;
        }

        Instant at(long change) {
            return at.get((int) change - 1);
        }
    }

    private final class Drive {
        final String key;
        final String id;
        final String name;
        final String site;
        final Map<String, Item> items = new LinkedHashMap<>();
        final Changes changes = new Changes();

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
            item.changed = changes.next();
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

        List<Entry> entries() {
            return items.values().stream().map(item -> new Entry(item.id(), item.created, item.changed,
                    item.deleted, () -> item.json(this))).toList();
        }
    }

    // a previous version of a file: its number, its bytes and the change that made it
    private record Version(long number, byte[] content, long changed) {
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
        // the previous versions, newest first
        final List<Version> previous = new ArrayList<>();
        // the permissions set on the item itself, or null when it inherits its folder's
        List<ObjectNode> unique;
        // the change that last changed the item's sharing
        long sharedChange;
        int permissions;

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
            if (markedSince != null && sharedChange > markedSince) {
                item.put("@microsoft.graph.sharedChanged", "True");
            }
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
                    item.put("@microsoft.graph.downloadUrl", download(drive, this, version));
                }
            }
            return item;
        }

        ObjectNode versionJson(Drive drive, long number, byte[] bytes, long change) {
            ObjectNode json = JSON.createObjectNode();
            json.put("id", number + ".0");
            json.putObject("lastModifiedBy").putObject("user").put("displayName", "Adele Vance");
            json.put("lastModifiedDateTime", DateTimeFormatter.ISO_INSTANT.format(drive.changes.at(change)));
            json.put("size", bytes.length);
            // Graph is reported to give each version a pre-authenticated download URL too, a credential
            json.put("@microsoft.graph.downloadUrl", download(drive, this, number));
            return json;
        }
    }

    private final class SiteList {
        final String key;
        final String id;
        final String name;
        final String site;
        final Map<String, ListItem> items = new LinkedHashMap<>();
        final Changes changes = new Changes();

        SiteList(String key, String name, String site) {
            this.key = key;
            this.name = name;
            this.site = site;
            this.id = uuid("list:" + key);
        }

        ObjectNode json() {
            ObjectNode list = JSON.createObjectNode();
            list.put("id", id);
            list.put("name", name.replace(" ", ""));
            list.put("displayName", name);
            list.put("createdDateTime", time(0));
            list.put("lastModifiedDateTime", time(0));
            list.put("webUrl", "https://" + sites.get(site).hostname + sites.get(site).path + "/Lists/"
                    + name.replace(" ", ""));
            ObjectNode facet = list.putObject("list");
            facet.put("hidden", false);
            facet.put("template", "genericList");
            return list;
        }

        List<Entry> entries() {
            return items.values().stream().map(item -> new Entry(item.id, item.created, item.changed,
                    item.deleted, () -> item.json(this))).toList();
        }
    }

    private final class ListItem {
        final String key;
        final String id;
        String title;
        long version;
        long changed;
        long created;
        boolean deleted;

        ListItem(String key, String id, String title) {
            this.key = key;
            this.id = id;
            this.title = title;
        }

        ObjectNode json(SiteList list) {
            ObjectNode item = JSON.createObjectNode();
            item.put("id", id);
            ObjectNode parent = item.putObject("parentReference");
            parent.put("siteId", sites.get(list.site).id);
            ObjectNode contentType = item.putObject("contentType");
            contentType.put("id", "0x0100" + HexFormat.of().formatHex(uuid(list.key).getBytes(StandardCharsets.UTF_8),
                    0, 16).toUpperCase(java.util.Locale.ROOT));
            contentType.put("name", "Item");
            if (deleted) {
                item.putObject("deleted").put("state", "deleted");
                return item;
            }
            String eTag = "\"{" + uuid(list.key + "/" + key).toUpperCase(java.util.Locale.ROOT) + "}," + version + "\"";
            item.put("createdDateTime", time(created));
            item.put("eTag", eTag);
            item.put("lastModifiedDateTime", time(changed));
            item.put("webUrl", "https://" + sites.get(list.site).hostname + sites.get(list.site).path + "/Lists/"
                    + list.name.replace(" ", "") + "/DispForm.aspx?ID=" + id);
            item.putObject("createdBy").putObject("user").put("displayName", "Adele Vance");
            ObjectNode fields = item.putObject("fields");
            fields.put("@odata.etag", eTag);
            fields.put("id", id);
            fields.put("Title", title);
            return item;
        }
    }

    private final class Page {
        final String key;
        final String id;
        final String site;
        String html;
        long version;
        long changed;

        Page(String key, String site, String html) {
            this.key = key;
            this.site = site;
            this.html = html;
            this.id = uuid("page:" + site + "/" + key);
        }

        ObjectNode json(boolean canvas) {
            Site the = sites.get(site);
            ObjectNode page = JSON.createObjectNode();
            page.put("@odata.type", "#microsoft.graph.sitePage");
            page.put("eTag", "\"{" + id.toUpperCase(java.util.Locale.ROOT) + "}," + version + "\"");
            page.put("id", id);
            page.put("lastModifiedDateTime", time(changed));
            page.put("name", key + ".aspx");
            page.put("webUrl", "https://" + the.hostname + the.path + "/SitePages/" + key + ".aspx");
            page.put("title", key);
            page.put("pageLayout", "article");
            page.putObject("parentReference").put("siteId", the.id);
            page.putObject("publishingState").put("level", "published").put("versionId", version + ".0");
            if (canvas) {
                ArrayNode webparts = page.putObject("canvasLayout").putArray("horizontalSections").addObject()
                        .put("layout", "oneColumn").put("id", "1").put("emphasis", "none")
                        .putArray("columns").addObject().put("id", "1").put("width", 12).putArray("webparts");
                webparts.addObject().put("@odata.type", "#microsoft.graph.textWebPart")
                        .put("id", uuid(id + "/text")).put("innerHtml", html);
            }
            return page;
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

    // the clock one change on
    private Instant tick() {
        minutes++;
        return clock();
    }

    /**
     * The tenant's clock: it moves a minute with each change of a drive or a list, and stands still between them. The
     * {@code Date} of every answer and the times of versions are by it.
     *
     * @return the time now
     */
    public synchronized Instant clock() {
        return EPOCH.plus(Duration.ofMinutes(minutes));
    }

    private static String time(long minutes) {
        return DateTimeFormatter.ISO_INSTANT.format(EPOCH.plus(Duration.ofMinutes(minutes)));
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
     * Removes a site, its drives and its lists.
     *
     * @param key the site
     * @return this tenant
     */
    public synchronized GraphTenant removeSite(String key) {
        Site site = sites.remove(key);
        site.driveKeys.forEach(drives::remove);
        site.listKeys.forEach(lists::remove);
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
        sites.get(site).driveKeys.add(key);
        return this;
    }

    /**
     * Removes a drive from its site.
     *
     * @param key the drive
     * @return this tenant
     */
    public synchronized GraphTenant removeDrive(String key) {
        Drive drive = Objects.requireNonNull(drives.remove(key), key);
        sites.get(drive.site).driveKeys.remove(key);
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
     * Adds a file to a drive's root, or changes its content: the content before is a previous version.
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
     * Adds a file to a drive's root, or changes its content: the content before is a previous version.
     *
     * @param drive   the drive
     * @param key     the file's name
     * @param content its content
     * @return this tenant
     */
    public synchronized GraphTenant file(String drive, String key, byte[] content) {
        return put(drive, key, content.clone());
    }

    /**
     * Adds a file to a folder of a drive, or changes its content: the content before is a previous version. The file's
     * key is the folder's and its name, {@code folder/name}.
     *
     * @param drive   the drive
     * @param folder  the folder's key
     * @param name    the file's name
     * @param content its content
     * @return this tenant
     */
    public synchronized GraphTenant fileIn(String drive, String folder, String name, String content) {
        return put(drive, folder, folder + "/" + name, content.getBytes(StandardCharsets.UTF_8));
    }

    private GraphTenant put(String driveKey, String key, byte[] content) {
        return put(driveKey, "root", key, content);
    }

    private GraphTenant put(String driveKey, String folder, String key, byte[] content) {
        Drive drive = drives.get(driveKey);
        Item item = drive.items.get(key);
        if (item == null) {
            item = new Item(key, key, folder, content);
            drive.items.put(key, item);
            item.created = drive.changes.seq + 1;
        } else {
            if (item.content != null && content != null && !item.deleted) {
                item.previous.addFirst(new Version(item.version, item.content, item.changed));
            }
            item.content = content;
            item.deleted = false;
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
     * Gives a user a role on an item: the item gets permissions of its own, those it had until now and the user's.
     *
     * @param drive the drive
     * @param key   the item, {@code root} for the library
     * @param user  the user's display name
     * @param role  {@code read}, {@code write} or {@code owner}
     * @return this tenant
     */
    public synchronized GraphTenant grant(String drive, String key, String user, String role) {
        Item item = own(drive, key);
        ObjectNode permission = permission(item, role);
        ObjectNode who = permission.putObject("grantedToV2");
        who.putObject("user").put("id", uuid("user " + user)).put("displayName", user);
        who.putObject("siteUser").put("id", String.valueOf(item.permissions)).put("displayName", user)
                .put("loginName", user);
        return shared(drive, item, permission);
    }

    /**
     * Gives an item a sharing link: its URL and share id are secrets, since a link gives access to anyone who has it.
     *
     * @param drive the drive
     * @param key   the item, {@code root} for the library
     * @param type  {@code view}, {@code edit} or {@code embed}, which has the HTML to embed it too
     * @param scope {@code anonymous}, {@code organization} or {@code users}; {@code null} for a link with no scope,
     *              as Microsoft's own example of a view link has
     * @return this tenant
     */
    public synchronized GraphTenant shareLink(String drive, String key, String type, String scope) {
        Item item = own(drive, key);
        ObjectNode permission = permission(item, type.equals("edit") ? "write" : "read");
        String token = "link-token-" + ++links;
        ObjectNode link = permission.putObject("link");
        link.put("type", type);
        if (scope != null) {
            link.put("scope", scope);
        }
        link.put("webUrl", "https://contoso.sharepoint.com/:t:/s/" + drives.get(drive).key + "/E" + token + "?e="
                + token);
        if (type.equals("embed")) {
            link.put("webHtml", "<iframe src=\"https://contoso.sharepoint.com/embed?e=" + token + "\"></iframe>");
        }
        link.put("preventsDownload", false);
        permission.put("shareId", "u!" + token);
        return shared(drive, item, permission);
    }

    /**
     * Invites a person by e-mail address to an item.
     *
     * @param drive the drive
     * @param key   the item, {@code root} for the library
     * @param email the address
     * @param role  {@code read} or {@code write}
     * @return this tenant
     */
    public synchronized GraphTenant invite(String drive, String key, String email, String role) {
        Item item = own(drive, key);
        ObjectNode permission = permission(item, role);
        permission.putObject("invitation").put("email", email).put("signInRequired", true);
        return shared(drive, item, permission);
    }

    /**
     * Takes away the last permission an item has of its own, or gives it its own, without the last one it inherited.
     *
     * @param drive the drive
     * @param key   the item, {@code root} for the library
     * @return this tenant
     */
    public synchronized GraphTenant revoke(String drive, String key) {
        Item item = own(drive, key);
        if (!item.unique.isEmpty()) {
            item.unique.removeLast();
        }
        return shared(drive, item, null);
    }

    /**
     * Makes an item inherit the permissions of its folder again.
     *
     * @param drive the drive
     * @param key   the item, {@code root} for the library
     * @return this tenant
     */
    public synchronized GraphTenant inherit(String drive, String key) {
        Item item = drives.get(drive).items.get(key);
        item.unique = null;
        return shared(drive, item, null);
    }

    // the item with permissions of its own: a copy of what it had, when it inherited
    private Item own(String driveKey, String key) {
        Drive drive = drives.get(driveKey);
        Item item = drive.items.get(key);
        if (item.unique == null) {
            List<ObjectNode> copy = new ArrayList<>();
            effective(drive, item).forEach(permission -> copy.add(permission.deepCopy()));
            item.unique = copy;
        }
        return item;
    }

    private static ObjectNode permission(Item item, String role) {
        ObjectNode permission = JSON.createObjectNode();
        permission.put("id", String.valueOf(++item.permissions + 10));
        permission.putArray("roles").add(role);
        return permission;
    }

    // an item's sharing changed: a change of its own, which the delta marks, and no new version of its content
    private GraphTenant shared(String driveKey, Item item, ObjectNode added) {
        if (added != null) {
            item.unique.add(added);
        }
        Drive drive = drives.get(driveKey);
        item.changed = drive.changes.next();
        item.sharedChange = item.changed;
        return this;
    }

    // the permissions in force on an item: its own, else its folder's, up to the library's, which SharePoint's
    // groups give
    private List<ObjectNode> effective(Drive drive, Item item) {
        if (item.unique != null) {
            return item.unique;
        }
        if (item.key.equals("root")) {
            String site = sites.get(drive.site).path;
            List<ObjectNode> groups = new ArrayList<>();
            groups.add(group("1", "owner", "Owners", site));
            groups.add(group("2", "write", "Members", site));
            groups.add(group("3", "read", "Visitors", site));
            return groups;
        }
        return effective(drive, drive.items.get(item.folder));
    }

    private static ObjectNode group(String id, String role, String name, String site) {
        ObjectNode permission = JSON.createObjectNode();
        permission.put("id", id);
        permission.putArray("roles").add(role);
        permission.putObject("grantedToV2").putObject("siteGroup").put("id", id).put("displayName",
                site.substring(site.lastIndexOf('/') + 1) + " " + name);
        return permission;
    }

    /**
     * Adds a list to a site.
     *
     * @param site the site
     * @param key  the list's key, which its id is made from
     * @param name its display name
     * @return this tenant
     */
    public synchronized GraphTenant list(String site, String key, String name) {
        lists.put(key, new SiteList(key, name, site));
        sites.get(site).listKeys.add(key);
        return this;
    }

    /**
     * Removes a list from its site.
     *
     * @param key the list
     * @return this tenant
     */
    public synchronized GraphTenant removeList(String key) {
        SiteList list = lists.remove(key);
        sites.get(list.site).listKeys.remove(key);
        return this;
    }

    /**
     * Adds an item to a list, or changes its title.
     *
     * @param list  the list
     * @param key   the item's key
     * @param title its title
     * @return this tenant
     */
    public synchronized GraphTenant listItem(String list, String key, String title) {
        SiteList the = lists.get(list);
        ListItem item = the.items.get(key);
        if (item == null) {
            item = new ListItem(key, String.valueOf(the.items.size() + 1), title);
            the.items.put(key, item);
            item.created = the.changes.seq + 1;
        } else {
            item.title = title;
            item.deleted = false;
        }
        item.changed = the.changes.next();
        item.version++;
        return this;
    }

    /**
     * Deletes an item of a list.
     *
     * @param list the list
     * @param key  the item
     * @return this tenant
     */
    public synchronized GraphTenant deleteListItem(String list, String key) {
        SiteList the = lists.get(list);
        ListItem item = the.items.get(key);
        item.deleted = true;
        item.changed = the.changes.next();
        return this;
    }

    /**
     * Adds a page to a site, or changes its text.
     *
     * @param site the site
     * @param key  the page's name, without {@code .aspx}
     * @param html the text of its one text web part
     * @return this tenant
     */
    public synchronized GraphTenant page(String site, String key, String html) {
        Site the = sites.get(site);
        Page page = the.pages.computeIfAbsent(key, _ -> new Page(key, site, html));
        page.html = html;
        page.version++;
        page.changed = ++the.pageChanges;
        return this;
    }

    /**
     * Removes a page from its site.
     *
     * @param site the site
     * @param key  the page
     * @return this tenant
     */
    public synchronized GraphTenant removePage(String site, String key) {
        sites.get(site).pages.remove(key);
        return this;
    }

    /**
     * Makes a page's own request answer {@code 404} while the listing still gives it, as the listing and the page's
     * endpoint may briefly disagree; or answer again.
     *
     * @param site    the site
     * @param key     the page
     * @param missing whether it answers {@code 404}
     * @return this tenant
     */
    public synchronized GraphTenant pageMissing(String site, String key, boolean missing) {
        String id = sites.get(site).pages.get(key).id;
        if (missing) {
            hiddenPages.add(id);
        } else {
            hiddenPages.remove(id);
        }
        return this;
    }

    /**
     * Gives a file or a folder again in each delta that lists it, on the page after its own (or at the end): Graph's
     * delta may give an item more than once.
     *
     * @param drive the drive
     * @param key   the item
     * @return this tenant
     */
    public synchronized GraphTenant again(String drive, String key) {
        Drive the = drives.get(drive);
        again.add(deltaBase(the) + the.items.get(key).id());
        return this;
    }

    /**
     * Gives an item of a list again in each delta that lists it, on the page after its own (or at the end).
     *
     * @param list the list
     * @param key  the item
     * @return this tenant
     */
    public synchronized GraphTenant againInList(String list, String key) {
        SiteList the = lists.get(list);
        again.add(deltaBase(the) + the.items.get(key).id);
        return this;
    }

    /**
     * Makes the app one that may read only the sites it was granted ({@code Sites.Selected}): getAllSites answers
     * {@code 403}.
     *
     * @return this tenant
     */
    public synchronized GraphTenant sitesSelected() {
        this.selected = true;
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
     * Remembers the delta links it gives from now on, and gives the changes since a time again.
     *
     * @return this tenant
     */
    public synchronized GraphTenant rememberDeltaLinks() {
        this.forgetDeltaLinks = false;
        this.refuseTimes = false;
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
     * The id of a list.
     *
     * @param key the list
     * @return its id
     */
    public synchronized String listId(String key) {
        return lists.get(key).id;
    }

    /**
     * The id of an item of a list.
     *
     * @param list the list
     * @param key  the item
     * @return its id
     */
    public synchronized String listItemId(String list, String key) {
        return lists.get(list).items.get(key).id;
    }

    /**
     * The id of a page.
     *
     * @param site the site
     * @param key  the page
     * @return its id
     */
    public synchronized String pageId(String site, String key) {
        return sites.get(site).pages.get(key).id;
    }

    /**
     * What the tenant holds at the end of a pass, for {@link #expected}: its sites with their drives and lists, the
     * last change of each drive and list, and each page's version.
     */
    public static final class Mark {
        private final Map<String, Long> drives = new LinkedHashMap<>();
        private final Map<String, Long> lists = new LinkedHashMap<>();
        private final Map<String, Map<String, Long>> pages = new LinkedHashMap<>();
        private final Map<String, List<String>> sites = new LinkedHashMap<>();

        private Mark() {
        }
    }

    /**
     * Marks what the tenant holds now.
     *
     * @return the mark
     */
    public synchronized Mark mark() {
        Mark mark = new Mark();
        for (Site site : sites.values()) {
            List<String> parts = new ArrayList<>();
            site.driveKeys.forEach(drive -> parts.add("drive:" + drives.get(drive).id));
            site.listKeys.forEach(list -> parts.add("list:" + site.id + "/" + lists.get(list).id));
            mark.sites.put(site.id, parts);
            Map<String, Long> versions = new LinkedHashMap<>();
            site.pages.values().forEach(page -> versions.put(page.id, page.version));
            mark.pages.put(site.id, versions);
        }
        drives.values().forEach(drive -> mark.drives.put(drive.id, drive.changes.seq));
        lists.values().forEach(list -> mark.lists.put(list.id, list.changes.seq));
        return mark;
    }

    /**
     * The positions a pass of {@code sites all} with every drive, list and page, and no versions, must write, worked
     * out from the tenant alone: a record of each site, drive and list new since the mark ({@code site:{id}:*}, the
     * hash of its JSON left out); the items of each drive and list, all of them when it is new or its delta link was
     * forgotten, else those changed since the mark, a deleted one at {@code deleted:{pass}}; each page new or changed
     * since the mark; and a {@code gone} record of each site, drive, list and page gone since, and of each drive
     * and list of a site gone.
     *
     * @param before the mark of the pass before, or {@code null} for the first
     * @param pass   the pass
     * @return the positions, sorted
     */
    public synchronized List<String> expected(Mark before, long pass) {
        return expected(before, pass, "none");
    }

    /**
     * The positions of a pass as {@link #expected(Mark, long)} gives them, with the permissions the text asks for
     * ({@code permissions none|libraries|files}): at {@code files} each item the delta gives has its permissions at
     * {@code {position}/permissions}, a deleted one a record there; at {@code libraries} the library's root has, when
     * its drive is listed from its start or its sharing changed since the mark; and when a folder's sharing changed
     * since the mark, every item of the drive that is not deleted has them, the walk's sweep.
     *
     * @param before      the mark of the pass before, or {@code null} for the first
     * @param pass        the pass
     * @param permissions {@code none}, {@code libraries} or {@code files}
     * @return the positions, sorted
     */
    public synchronized List<String> expected(Mark before, long pass, String permissions) {
        Mark mark = before == null ? new Mark() : before;
        List<String> positions = new ArrayList<>();
        for (Site site : sites.values()) {
            boolean newSite = !mark.sites.containsKey(site.id);
            if (newSite) {
                positions.add("site:" + site.id + ":*");
            }
            List<String> had = mark.sites.getOrDefault(site.id, List.of());
            for (String key : site.driveKeys) {
                Drive drive = drives.get(key);
                Long since = mark.drives.get(drive.id);
                if (!had.contains("drive:" + drive.id)) {
                    positions.add("drive:" + drive.id + ":*");
                }
                boolean whole = since == null || forgetDeltaLinks;
                boolean swept = false;
                for (Item item : drive.items.values()) {
                    if (whole ? !item.deleted : item.changed > since) {
                        String position = position(drive, item, pass);
                        positions.add(position);
                        boolean marked = !whole && item.sharedChange > since;
                        if (permissions.equals("files") || permissions.equals("libraries")
                                && item.key.equals("root") && (whole || marked)) {
                            positions.add(position + "/permissions");
                        }
                        swept |= permissions.equals("files") && marked && !item.deleted && item.content == null;
                    }
                }
                if (swept) {
                    for (Item item : drive.items.values()) {
                        String position = position(drive, item, pass) + "/permissions";
                        if (!item.deleted && !positions.contains(position)) {
                            positions.add(position);
                        }
                    }
                }
            }
            for (String key : site.listKeys) {
                SiteList list = lists.get(key);
                Long since = mark.lists.get(list.id);
                String part = "list:" + site.id + "/" + list.id;
                if (!had.contains(part)) {
                    positions.add(part + ":*");
                }
                boolean whole = since == null || forgetDeltaLinks;
                for (ListItem item : list.items.values()) {
                    if (whole ? !item.deleted : item.changed > since) {
                        positions.add("listitem:" + site.id + "/" + list.id + "/" + item.id + ":" + (item.deleted
                                ? "deleted:" + pass : item.json(list).path("eTag").asText().replace("\"", "")));
                    }
                }
            }
            for (String gone : had) {
                if (gone.startsWith("list:") && site.listKeys.stream().noneMatch(list -> gone.equals("list:" + site.id
                        + "/" + lists.get(list).id))
                        || gone.startsWith("drive:") && site.driveKeys.stream().noneMatch(drive -> gone.equals("drive:"
                        + drives.get(drive).id))) {
                    positions.add(gone + ":gone:" + pass);
                }
            }
            Map<String, Long> versions = mark.pages.getOrDefault(site.id, Map.of());
            for (Page page : site.pages.values()) {
                if (!Long.valueOf(page.version).equals(versions.get(page.id))) {
                    positions.add("page:" + site.id + "/" + page.id + ":" + page.json(false).path("eTag").asText()
                            .replace("\"", ""));
                }
            }
            if (!newSite) {
                for (String id : versions.keySet()) {
                    if (site.pages.values().stream().noneMatch(page -> page.id.equals(id))) {
                        positions.add("page:" + site.id + "/" + id + ":gone:" + pass);
                    }
                }
            }
        }
        for (Map.Entry<String, List<String>> site : mark.sites.entrySet()) {
            if (byId(site.getKey()) == null) {
                positions.add("site:" + site.getKey() + ":gone:" + pass);
                site.getValue().forEach(part -> positions.add(part + ":gone:" + pass));
            }
        }
        return positions.stream().sorted().toList();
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
        Matcher matcher = SITE_CHILDREN.matcher(path);
        if (matcher.matches()) {
            Site site = byId(matcher.group(1));
            if (site == null) {
                return error(404, "itemNotFound");
            }
            List<ObjectNode> listed = switch (matcher.group(2)) {
                case "sites" -> sites.values().stream().filter(sub -> site.key.equals(sub.parent)).map(Site::json)
                        .toList();
                case "drives" -> site.driveKeys.stream().map(key -> drives.get(key).json()).toList();
                default -> site.listsJson();
            };
            return page(listed, null, null, null);
        }
        if ((matcher = DELTA.matcher(path)).matches()) {
            Drive drive = drive(matcher.group(1));
            return drive == null ? error(404, "itemNotFound")
                    : delta(deltaBase(drive), drive.entries(), drive.changes, request.query("token"),
                            request.header("Prefer") != null
                                    && request.header("Prefer").contains("deltashowsharingchanges"));
        }
        if ((matcher = PERMISSIONS.matcher(path)).matches()) {
            Drive drive = drive(matcher.group(1));
            Item item = drive == null ? null : item(drive, matcher.group(2));
            if (item == null) {
                return error(404, "itemNotFound");
            }
            return page(new ArrayList<>(effective(drive, item)), request.query("$skiptoken"), graph + "/drives/"
                    + drive.id + "/items/" + item.id() + "/permissions?$skiptoken=", null);
        }
        if ((matcher = CONTENT.matcher(path)).matches()) {
            Drive drive = drive(matcher.group(1));
            Item item = drive == null ? null : item(drive, matcher.group(2));
            if (item == null || item.content == null) {
                return error(404, "itemNotFound");
            }
            location.set(download(drive, item, item.version));
            return new Answer(302, null, new byte[0], Duration.ZERO);
        }
        if ((matcher = VERSIONS.matcher(path)).matches()) {
            Drive drive = drive(matcher.group(1));
            Item item = drive == null ? null : item(drive, matcher.group(2));
            if (item == null || item.content == null) {
                return error(404, "itemNotFound");
            }
            List<ObjectNode> versions = new ArrayList<>();
            versions.add(item.versionJson(drive, item.version, item.content, item.changed));
            item.previous.forEach(version -> versions.add(item.versionJson(drive, version.number(),
                    version.content(), version.changed())));
            return page(versions, null, null, null);
        }
        if ((matcher = VERSION_CONTENT.matcher(path)).matches()) {
            Drive drive = drive(matcher.group(1));
            Item item = drive == null ? null : item(drive, matcher.group(2));
            if (item == null || item.content == null) {
                return error(404, "itemNotFound");
            }
            if (matcher.group(3).equals(item.version + ".0")) {
                // "Getting the content of the current version is not supported"
                return error(400, "invalidRequest");
            }
            for (Version version : item.previous) {
                if (matcher.group(3).equals(version.number() + ".0")) {
                    location.set(download(drive, item, version.number()));
                    return new Answer(302, null, new byte[0], Duration.ZERO);
                }
            }
            return error(404, "itemNotFound");
        }
        if ((matcher = LIST_DELTA.matcher(path)).matches()) {
            Site site = byId(matcher.group(1));
            String listId = matcher.group(2);
            SiteList list = site == null ? null : site.listKeys.stream().map(lists::get)
                    .filter(each -> each.id.equals(listId)).findFirst().orElse(null);
            return list == null ? error(404, "itemNotFound")
                    : delta(deltaBase(list), list.entries(), list.changes, request.query("token"));
        }
        if ((matcher = PAGES.matcher(path)).matches()) {
            Site site = byId(matcher.group(1));
            if (site == null) {
                return error(404, "itemNotFound");
            }
            List<ObjectNode> all = site.pages.values().stream().sorted(Comparator.comparing(page -> page.key))
                    .map(page -> page.json(false)).toList();
            return page(all, request.query("$skiptoken"), graph + "/sites/" + site.id
                    + "/pages/microsoft.graph.sitePage?$skiptoken=", null);
        }
        if ((matcher = PAGE.matcher(path)).matches()) {
            Site site = byId(matcher.group(1));
            String pageId = matcher.group(2);
            if (hiddenPages.contains(pageId)) {
                return error(404, "itemNotFound");
            }
            Page page = site == null ? null : site.pages.values().stream().filter(each -> each.id.equals(pageId))
                    .findFirst().orElse(null);
            return page == null ? error(404, "itemNotFound")
                    : json(200, page.json("canvasLayout".equals(request.query("$expand"))));
        }
        if ((matcher = SITE_PATH.matcher(path)).matches()) {
            Site byId = matcher.group(2) == null ? byId(matcher.group(1)) : null;
            if (byId != null) {
                return json(200, byId.json());
            }
            String hostname = matcher.group(1);
            String sitePath = matcher.group(2) == null ? "" : matcher.group(2);
            return sites.values().stream().filter(s -> s.hostname.equals(hostname) && s.path.equals(sitePath))
                    .findFirst().map(s -> json(200, s.json())).orElseGet(() -> error(404, "itemNotFound"));
        }
        return error(400, "invalidRequest");
    }

    /**
     * The headers of the answer to a request, besides its content type: the {@code Location} of a redirect and of a
     * {@code 410}, and the {@code Date}.
     *
     * @return the headers
     */
    public synchronized Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(clock().atZone(ZoneOffset.UTC)));
        if (location.get() != null) {
            headers.put("Location", location.get());
            location.remove();
        }
        return headers;
    }

    // the position of an item's entry in a pass
    private static String position(Drive drive, Item item, long pass) {
        return "item:" + drive.id + "/" + item.id() + ":" + (item.deleted ? "deleted:" + pass
                : item.json(drive).path("eTag").asText().replace("\"", ""));
    }

    private Drive drive(String id) {
        return drives.values().stream().filter(drive -> drive.id.equals(id)).findFirst().orElse(null);
    }

    private static Item item(Drive drive, String id) {
        return drive.items.values().stream().filter(item -> item.id().equals(id) && !item.deleted).findFirst()
                .orElse(null);
    }

    private String deltaBase(Drive drive) {
        return graph + "/drives/" + drive.id + "/root/delta";
    }

    private String deltaBase(SiteList list) {
        return graph + "/sites/" + sites.get(list.site).id + "/lists/" + list.id + "/items/delta";
    }

    private String download(Drive drive, Item item, long version) {
        return files + DOWNLOAD + "?UniqueId=" + uuid(drive.key + "/" + item.key) + "&version=" + version
                + "&tempauth=v1." + HexFormat.of().formatHex(uuid(drive.key + "/" + item.key + "@" + version)
                .getBytes(StandardCharsets.UTF_8), 0, 24);
    }

    private Answer file(Received request) {
        if (request.header("Authorization") != null) {
            return new Answer(401, "text/plain", "a pre-authenticated URL takes no Authorization"
                    .getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }
        String uniqueId = request.query("UniqueId");
        String version = request.query("version");
        for (Drive drive : drives.values()) {
            for (Item item : drive.items.values()) {
                if (!uuid(drive.key + "/" + item.key).equals(uniqueId) || item.deleted || item.content == null) {
                    continue;
                }
                byte[] bytes = String.valueOf(item.version).equals(version) ? item.content : null;
                for (Version previous : item.previous) {
                    if (String.valueOf(previous.number()).equals(version)) {
                        bytes = previous.content();
                    }
                }
                if (bytes != null && download(drive, item, Long.parseLong(version))
                        .endsWith("tempauth=" + request.query("tempauth"))) {
                    return new Answer(200, "application/octet-stream", bytes, Duration.ZERO);
                }
            }
        }
        return new Answer(404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8), Duration.ZERO);
    }

    // a delta: the whole drive or list (no token, or e<upto>-<offset>), or the changes since a delta link (d<since>,
    // c<since>-<upto>-<offset>) or a time
    private Answer delta(String base, List<Entry> all, Changes changes, String token) {
        return delta(base, all, changes, token, false);
    }

    private Answer delta(String base, List<Entry> all, Changes changes, String token, boolean showSharing) {
        long since;
        long upto;
        int offset = 0;
        boolean whole;
        if (token == null) {
            whole = true;
            since = 0;
            upto = changes.seq;
        } else if (token.startsWith("e")) {
            String[] at = token.substring(1).split("-");
            whole = true;
            since = 0;
            upto = Long.parseLong(at[0]);
            offset = Integer.parseInt(at[1]);
        } else if (token.startsWith("d")) {
            if (forgetDeltaLinks) {
                return resync(base);
            }
            whole = false;
            since = Long.parseLong(token.substring(1));
            upto = changes.seq;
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
                return resync(base);
            }
            whole = false;
            since = 0;
            for (int n = 0; n < changes.at.size(); n++) {
                if (changes.at.get(n).isBefore(time)) {
                    since = n + 1L;
                }
            }
            upto = changes.seq;
        }
        long from = since;
        long to = upto;
        Predicate<Entry> listed = whole
                ? entry -> entry.created() <= to && !(entry.deleted() && entry.changed() <= to)
                : entry -> entry.changed() > from && entry.changed() <= to;
        List<Entry> entries = given(base, all.stream().filter(listed)
                .sorted(whole ? Comparator.comparingLong(Entry::created) : Comparator.comparingLong(Entry::changed))
                .toList());
        // an item whose sharing changed since the token is marked, in a delta that reads changes and asks for it
        markedSince = showSharing && !whole ? from : null;
        List<ObjectNode> page = entries.stream().skip(offset).limit(pageSize).map(entry -> entry.json().get())
                .toList();
        markedSince = null;
        String link = base + "?token=";
        int next = offset + pageSize;
        ObjectNode json = JSON.createObjectNode();
        json.put("@odata.context", graph + "/$metadata#Collection(driveItem)");
        ArrayNode value = json.putArray("value");
        page.forEach(value::add);
        if (next < entries.size()) {
            json.put("@odata.nextLink", link + (whole ? "e" + to + "-" + next : "c" + from + "-" + to + "-" + next));
        } else {
            json.put("@odata.deltaLink", link + "d" + to);
        }
        return json(200, json);
    }

    // the entries of a delta with each one given again on the page after its own
    private List<Entry> given(String base, List<Entry> entries) {
        List<Entry> given = new ArrayList<>(entries);
        for (Entry entry : entries) {
            if (again.contains(base + entry.id())) {
                int at = given.indexOf(entry);
                given.add(Math.min(given.size(), (at / pageSize + 1) * pageSize), entry);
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

    private Answer resync(String base) {
        location.set(base);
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
