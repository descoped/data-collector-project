package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.connector.sharepoint.simulator.EntraIssuer;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant.Grant;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Made-up walks of {@code sharepoint 1} over the simulated tenant: a tenant of one to three sites, each with drives,
 * files and folders, perhaps a list with items and pages, a page size of one to three, and one to three passes, each
 * after changes (files added, changed and deleted, list items added, changed and deleted, pages added, changed and
 * removed, lists and sites added and removed, an item given again on a later page), perhaps after Graph forgot every
 * delta link, and each perhaps stopped by a publish its store refuses; read with {@code versions latest} or
 * {@code versions all}, and with {@code permissions none}, {@code libraries} or {@code files}: with the last two,
 * the layout and the changes also give items permissions of their own, a sharing link, an invitation, and take them
 * away, a folder's and the library's too, which Graph's delta marks as {@code sharedChanged}; and with
 * {@code site-permissions none}, {@code sites}, {@code lists} or {@code items}, the role assignments of sites, lists and
 * list items change and are given up again, which SharePoint's REST API gives. Each case is made from a
 * {@link SplittableRandom} of the seed and its number; what the permissions add is made from a second one of its own,
 * and what the role assignments add from a third, so a walk without them is the walk it was.
 * <p>
 * Each pass of a run nothing disturbed is held to what the tenant alone says it must write
 * ({@link GraphTenant#expected}), and each run that was stopped and resumed to that run
 * ({@link StreamGuarantees}). {@code -Dsharepoint.seed=... -Dsharepoint.walk=...} runs one case again alone,
 * {@code -Dsharepoint.walks=...} more.
 */
class SharePointWalksTest {

    static final int WALKS = 100;
    // one site in this many has some 750 drives and lists, more than a part of the walk's state could hold hashes of
    static final int BIG_ONE_IN = 60;
    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TOPIC = "sharepoint-walks";
    static final String TENANT = "aaaabbbb-0000-cccc-1111-dddd2222eeee";
    static final String CLIENT_ID = "11112222-bbbb-3333-cccc-4444dddd5555";
    static final TestKey KEY = TestKey.ec();
    // the login of SharePoint's REST API, which the walks that read role assignments declare
    static final String REST_LOGIN = """
              auth rest oauth {
                issuer "https://login.microsoftonline.com/aaaabbbb-0000-cccc-1111-dddd2222eeee/v2.0"
                client id "11112222-bbbb-3333-cccc-4444dddd5555"
                client key "walks-key"
                audience token endpoint
                grant client credentials
                scope "https://contoso.sharepoint.com/.default"
                for "https://contoso.sharepoint.com"
              }

            """;
    static final String TEXT = """
            specification SHAREPOINT_WALKS "Made-up walks of a tenant" {
              uses api 1, sharepoint 1
              topic "sharepoint-walks"
              source "https://graph.microsoft.com/v1.0"

              sharepoint contoso {
                sites all
                files up to 1 MB
              }
            }
            """;

    // a step of the tenant's layout or a change between passes
    private record Op(String text, Consumer<GraphTenant> apply) {
        @Override
        public String toString() {
            return text;
        }
    }

    // a pass: the changes before it, whether Graph forgot its delta links, and where it stops (below 0: nowhere)
    private record Pass(List<Op> changes, boolean resync, double stop) {
    }

    private record WalkCase(long seed, int number, int pageSize, boolean versions, String permissions, String rest,
                            List<Op> layout, List<Pass> passes) {

        // whether a site of the case has many drives and lists
        boolean big() {
            return layout.size() > 600;
        }

        String text() {
            String more = (versions ? "\n    versions all" : "")
                    + (permissions.equals("none") ? "" : "\n    permissions " + permissions)
                    + (rest.equals("none") ? "" : "\n    site-permissions " + rest + " with auth rest");
            String text = TEXT.replace("files up to 1 MB", "files up to 1 MB" + more);
            return rest.equals("none") ? text
                    : text.replace("uses api 1, sharepoint 1", "uses api 1, auth 1, sharepoint 1")
                    .replace("  sharepoint contoso {", REST_LOGIN + "  sharepoint contoso {");
        }

        String describe() {
            StringBuilder text = new StringBuilder("seed " + seed + " walk " + number + ", page size " + pageSize
                    + (versions ? ", versions all" : "") + ", permissions " + permissions
                    + ", site-permissions " + rest + "\n  layout: " + layout);
            for (int n = 0; n < passes.size(); n++) {
                Pass pass = passes.get(n);
                text.append("\n  pass ").append(n + 1).append(": ").append(pass.changes())
                        .append(pass.resync() ? ", delta links forgotten" : "")
                        .append(pass.stop() < 0 ? "" : ", stopped at " + pass.stop());
            }
            return text.toString();
        }
    }

    // what the cases covered
    private static final class Coverage {
        int stops;
        int resyncs;
        int laterPasses;
        int goneSites;
        int versions;
        int bigSites;
        int goneDrives;
        int accesses;
        int gonePermissions;
        int roles;
        int goneRoles;

        @Override
        public String toString() {
            return "stops " + stops + ", resyncs " + resyncs + ", later passes " + laterPasses + ", gone sites "
                    + goneSites + ", gone drives " + goneDrives + ", big sites " + bigSites
                    + ", previous versions stored " + versions + ", permissions stored " + accesses
                    + ", permissions gone with their item " + gonePermissions + ", role assignments stored " + roles
                    + ", role assignments gone " + goneRoles;
        }
    }

    // the generator's view of the tenant, to choose what a change touches
    private static final class Model {
        final SplittableRandom random;
        final List<Op> ops = new ArrayList<>();
        final List<String> sites = new ArrayList<>();
        final List<String> files = new ArrayList<>();
        final List<String> lists = new ArrayList<>();
        // the drives that are no site's first, which a change may remove
        final List<String> spare = new ArrayList<>();
        final List<String> items = new ArrayList<>();
        final List<String> pages = new ArrayList<>();
        // what the permissions of the case add: its own random, so the rest of the case is the same without them
        final SplittableRandom sharing;
        final boolean shared;
        // what the role assignments of SharePoint's REST API add: its own random, and its own counter of names
        final SplittableRandom roles;
        final String rest;
        int given;
        final List<String> libraries = new ArrayList<>();
        final List<String> folders = new ArrayList<>();
        int made;
        boolean bigMade;

        Model(SplittableRandom random, SplittableRandom sharing, boolean shared, SplittableRandom roles, String rest) {
            this.random = random;
            this.sharing = sharing;
            this.shared = shared;
            this.roles = roles;
            this.rest = rest;
        }

        // a change of who has a role on a site, a list or a list item: its own given, or given up for its parent's
        void restGrant() {
            if (rest.equals("none")) {
                return;
            }
            int n = given++;
            String role = List.of("Read", "Edit", "Contribute", "Full Control").get(roles.nextInt(4));
            switch (roles.nextInt(8)) {
                case 0, 1 -> {
                    if (!sites.isEmpty()) {
                        String site = sites.get(roles.nextInt(sites.size()));
                        op("site access " + site + " " + n, tenant -> tenant.siteAccess(site,
                                Grant.group("Owners " + n, "Full Control"), Grant.user("user" + n, role)));
                    }
                }
                case 2 -> {
                    if (!sites.isEmpty()) {
                        String site = sites.get(roles.nextInt(sites.size()));
                        op("site inherits " + site, tenant -> tenant.inheritSite(site));
                    }
                }
                case 3, 4 -> {
                    if (!lists.isEmpty()) {
                        String list = lists.get(roles.nextInt(lists.size()));
                        op("list access " + list + " " + n, tenant -> tenant.listAccess(list,
                                Grant.user("user" + n, role)));
                    }
                }
                case 5 -> {
                    if (!lists.isEmpty()) {
                        String list = lists.get(roles.nextInt(lists.size()));
                        op("list inherits " + list, tenant -> tenant.inheritList(list));
                    }
                }
                case 6 -> {
                    if (!items.isEmpty()) {
                        String item = items.get(roles.nextInt(items.size()));
                        op("item access " + item + " " + n, tenant -> tenant.itemAccess(item.substring(0,
                                item.indexOf('/')), item.substring(item.indexOf('/') + 1), Grant.user("user" + n,
                                role), Grant.group("Members " + n, "Read")));
                    }
                }
                default -> {
                    if (!items.isEmpty()) {
                        String item = items.get(roles.nextInt(items.size()));
                        op("item inherits " + item, tenant -> tenant.inheritItem(item.substring(0,
                                item.indexOf('/')), item.substring(item.indexOf('/') + 1)));
                    }
                }
            }
        }

        // something given to or taken from an item's access: a user, a link or an invitation, on a file, a folder or
        // the library
        void share() {
            if (!shared || libraries.isEmpty()) {
                return;
            }
            String drive = libraries.get(sharing.nextInt(libraries.size()));
            List<String> own = new ArrayList<>(List.of("root"));
            folders.stream().filter(folder -> folder.startsWith(drive + "/"))
                    .map(folder -> folder.substring(drive.length() + 1)).forEach(own::add);
            files.stream().filter(file -> file.startsWith(drive + "/")).map(file -> file.substring(drive.length() + 1))
                    .forEach(own::add);
            String key = own.get(sharing.nextInt(own.size()));
            int n = made++;
            switch (sharing.nextInt(6)) {
                case 0, 1 -> op("grant " + drive + "/" + key + " user" + n, tenant -> tenant.grant(drive, key,
                        "User " + n, "read"));
                case 2 -> op("link " + drive + "/" + key, tenant -> tenant.shareLink(drive, key, "view",
                        "organization"));
                case 3 -> op("invite " + drive + "/" + key, tenant -> tenant.invite(drive, key, "u" + n
                        + "@contoso.com", "write"));
                case 4 -> op("revoke " + drive + "/" + key, tenant -> tenant.revoke(drive, key));
                default -> op("inherit " + drive + "/" + key, tenant -> tenant.inherit(drive, key));
            }
        }

        void op(String text, Consumer<GraphTenant> apply) {
            ops.add(new Op(text, apply));
        }

        <T> T any(List<T> from) {
            return from.get(random.nextInt(from.size()));
        }

        void site() {
            String site = "s" + made++;
            sites.add(site);
            op("site " + site, tenant -> tenant.site(site, "/sites/" + site));
            // one site in BIG_ONE_IN has many drives and lists, 70 KB of hashes: more than the 64 KiB dc allows a part
            // of the walk's state, where a site's part held them
            // one in a case, since each run walks every drive and list again
            boolean big = random.nextInt(BIG_ONE_IN) == 0 && !bigMade;
            bigMade |= big;
            int drives = big ? 450 + random.nextInt(40) : 1 + random.nextInt(2);
            for (int d = 0; d < drives; d++) {
                // a key of 49 characters makes a drive's id of 100, longer than Graph's 66, so that fewer drives pass
                // the 64 KiB
                String drive = d == 0 ? site + "-d0" : (site + "-d" + d + "-").concat("x".repeat(49)).substring(0, 49);
                op("drive " + drive, tenant -> tenant.drive(site, drive, "Documents " + drive));
                libraries.add(drive);
                if (d > 0) {
                    spare.add(drive);
                }
                if (random.nextInt(3) == 0) {
                    op("folder " + drive + "/folder", tenant -> tenant.folder(drive, "folder"));
                    folders.add(drive + "/folder");
                    if (shared && sharing.nextBoolean()) {
                        int inside = made++;
                        op("file " + drive + "/folder/in" + inside, tenant -> tenant.fileIn(drive, "folder",
                                "in" + inside, "inside " + inside));
                    }
                }
                int count = big && d > 1 ? 0 : random.nextInt(5);
                for (int f = 0; f < count; f++) {
                    String file = drive + "/f" + made++;
                    file(file);
                    if (random.nextInt(3) == 0) {
                        // a file edited before the first pass: its first version is a previous one
                        file(file);
                    }
                }
                if (!big && sharing.nextBoolean()) {
                    share();
                }
            }
            if (big) {
                int many = 250 + random.nextInt(40);
                for (int n = 0; n < many; n++) {
                    list(site, site + "-l" + n, n < 2 ? random.nextInt(4) : 0);
                }
            } else if (random.nextBoolean()) {
                list(site, site + "-l", random.nextInt(4));
            }
            int count = random.nextInt(3);
            for (int p = 0; p < count; p++) {
                page(site + "/P" + made++);
            }
        }

        void file(String file) {
            String drive = file.substring(0, file.indexOf('/'));
            String name = file.substring(file.indexOf('/') + 1);
            String content = "content " + made++;
            if (!files.contains(file)) {
                files.add(file);
            }
            op("file " + file + " '" + content + "'", tenant -> tenant.file(drive, name, content));
        }

        void list(String site, String list, int count) {
            lists.add(list);
            op("list " + list, tenant -> tenant.list(site, list, "List " + list));
            for (int n = 0; n < count; n++) {
                item(list + "/i" + made++);
            }
        }

        void item(String item) {
            String list = item.substring(0, item.indexOf('/'));
            String key = item.substring(item.indexOf('/') + 1);
            String title = "title " + made++;
            if (!items.contains(item)) {
                items.add(item);
            }
            op("item " + item + " '" + title + "'", tenant -> tenant.listItem(list, key, title));
        }

        void page(String page) {
            String site = page.substring(0, page.indexOf('/'));
            String key = page.substring(page.indexOf('/') + 1);
            String html = "<p>" + made++ + "</p>";
            if (!pages.contains(page)) {
                pages.add(page);
            }
            op("page " + page + " " + html, tenant -> tenant.page(site, key, html));
        }

        void change() {
            switch (random.nextInt(13)) {
                case 0, 1 -> {
                    if (!files.isEmpty()) {
                        file(any(files));
                    }
                }
                case 2 -> {
                    List<String> drives = sites.stream().map(site -> site + "-d0").toList();
                    if (!drives.isEmpty()) {
                        file(any(drives) + "/f" + made++);
                    }
                }
                case 3 -> {
                    if (!files.isEmpty()) {
                        String file = any(files);
                        files.remove(file);
                        op("delete " + file, tenant -> tenant.delete(file.substring(0, file.indexOf('/')),
                                file.substring(file.indexOf('/') + 1)));
                    }
                }
                case 4 -> {
                    if (!items.isEmpty()) {
                        item(any(items));
                    }
                }
                case 5 -> {
                    if (!lists.isEmpty()) {
                        item(any(lists) + "/i" + made++);
                    }
                }
                case 6 -> {
                    if (!items.isEmpty()) {
                        String item = any(items);
                        items.remove(item);
                        op("delete item " + item, tenant -> tenant.deleteListItem(item.substring(0,
                                item.indexOf('/')), item.substring(item.indexOf('/') + 1)));
                    }
                }
                case 7 -> {
                    if (!pages.isEmpty() && random.nextBoolean()) {
                        page(any(pages));
                    } else if (!sites.isEmpty()) {
                        page(any(sites) + "/P" + made++);
                    }
                }
                case 8 -> {
                    if (!pages.isEmpty()) {
                        String page = any(pages);
                        pages.remove(page);
                        op("remove page " + page, tenant -> tenant.removePage(page.substring(0, page.indexOf('/')),
                                page.substring(page.indexOf('/') + 1)));
                    }
                }
                case 9 -> site();
                case 10 -> {
                    if (sites.size() > 1) {
                        String site = any(sites);
                        sites.remove(site);
                        files.removeIf(file -> file.startsWith(site + "-"));
                        libraries.removeIf(drive -> drive.startsWith(site + "-"));
                        folders.removeIf(folder -> folder.startsWith(site + "-"));
                        spare.removeIf(drive -> drive.startsWith(site + "-"));
                        lists.removeIf(list -> list.startsWith(site + "-"));
                        items.removeIf(item -> item.startsWith(site + "-"));
                        pages.removeIf(page -> page.startsWith(site + "/"));
                        op("remove site " + site, tenant -> tenant.removeSite(site));
                    } else if (!lists.isEmpty()) {
                        String list = any(lists);
                        lists.remove(list);
                        items.removeIf(item -> item.startsWith(list + "/"));
                        op("remove list " + list, tenant -> tenant.removeList(list));
                    }
                }
                case 12 -> {
                    if (!spare.isEmpty()) {
                        String drive = any(spare);
                        spare.remove(drive);
                        libraries.remove(drive);
                        folders.removeIf(folder -> folder.startsWith(drive + "/"));
                        files.removeIf(file -> file.startsWith(drive + "/"));
                        op("remove drive " + drive, tenant -> tenant.removeDrive(drive));
                    }
                }
                default -> {
                    if (!files.isEmpty()) {
                        String file = any(files);
                        op("again " + file, tenant -> tenant.again(file.substring(0, file.indexOf('/')),
                                file.substring(file.indexOf('/') + 1)));
                    }
                }
            }
        }

        List<Op> take() {
            List<Op> taken = List.copyOf(ops);
            ops.clear();
            return taken;
        }
    }

    private static long seed() {
        return Long.getLong("sharepoint.seed", 1);
    }

    private static List<Integer> numbers() {
        Integer one = Integer.getInteger("sharepoint.walk");
        return one != null ? List.of(one)
                : IntStream.range(0, Integer.getInteger("sharepoint.walks", WALKS)).boxed().toList();
    }

    private static WalkCase generate(long seed, int number) {
        SplittableRandom random = new SplittableRandom(seed * 1_000_003L + number);
        SplittableRandom sharing = new SplittableRandom(seed * 7_000_001L + number);
        String permissions = List.of("none", "libraries", "files").get(sharing.nextInt(3));
        SplittableRandom roles = new SplittableRandom(seed * 13_000_019L + number);
        String rest = List.of("none", "sites", "lists", "items").get(roles.nextInt(4));
        Model model = new Model(random, sharing, !permissions.equals("none"), roles, rest);
        int sites = 1 + random.nextInt(3);
        for (int n = 0; n < sites; n++) {
            model.site();
        }
        if (!model.files.isEmpty() && random.nextInt(3) == 0) {
            String file = model.any(model.files);
            model.op("again " + file, tenant -> tenant.again(file.substring(0, file.indexOf('/')),
                    file.substring(file.indexOf('/') + 1)));
        }
        for (int c = roles.nextInt(4); c > 0; c--) {
            model.restGrant();
        }
        List<Op> layout = model.take();
        List<Pass> passes = new ArrayList<>();
        int count = 1 + random.nextInt(3);
        for (int n = 0; n < count; n++) {
            if (n > 0) {
                int changes = 1 + random.nextInt(4);
                for (int c = 0; c < changes; c++) {
                    model.change();
                }
            }
            if (n > 0) {
                int shares = sharing.nextInt(3);
                for (int c = 0; c < shares; c++) {
                    model.share();
                }
            }
            if (n > 0) {
                for (int c = roles.nextInt(4); c > 0; c--) {
                    model.restGrant();
                }
            }
            boolean resync = n > 0 && random.nextInt(4) == 0;
            double stop = random.nextBoolean() ? random.nextDouble() : -1;
            passes.add(new Pass(model.take(), resync, stop));
        }
        // a site of 500 libraries would ask for the permissions of each, which the walks' minute has no room for
        boolean big = layout.size() > 600;
        return new WalkCase(seed, number, 1 + random.nextInt(3), random.nextBoolean(), big ? "none" : permissions,
                big ? "none" : rest, layout, passes);
    }

    // the case's source answers the tenant's Graph and its SharePoint host, and, for a text with a login of the REST API,
    // the issuer
    private static SpecificationCase engineCase(GraphTenant tenant, EntraIssuer entra, WalkCase walkCase) {
        SpecificationCase engineCase = SpecificationCase.open().scripted(GRAPH).scripted(FILES);
        if (!walkCase.rest().equals("none")) {
            try {
                engineCase.scripted(EntraIssuer.HOST).bindIssuers("walks-key", entra.issuer())
                        .secrets(Files.createTempDirectory("walks"), Map.of("walks-key", KEY.pem()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        engineCase.source().script(request -> entra.serves(request) ? entra.answer(request) : tenant.answer(request));
        engineCase.source().answerHeaders(request -> entra.serves(request) ? entra.headers(request) : tenant.headers());
        return engineCase;
    }

    private static EntraIssuer issuer() {
        return new EntraIssuer(TENANT).clientKey(CLIENT_ID, KEY.publicKey()).tokenEndpointAudience().sharePoint(FILES);
    }

    private static GraphTenant tenant(WalkCase walkCase, EntraIssuer entra) {
        GraphTenant tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(walkCase.pageSize())
                .restPageSize(1 + walkCase.pageSize() % 3).restTokens(entra::sharePointToken);
        walkCase.layout().forEach(op -> op.apply().accept(tenant));
        return tenant;
    }

    // the positions a pass wrote, a record's hash of its JSON left out, sorted
    private static List<String> written(List<Message> before, List<Message> after) {
        return after.subList(before.size(), after.size()).stream().map(Message::position).map(position ->
                        position.matches(".*/permissions:[0-9a-f]{16}")
                                ? position.substring(0, position.lastIndexOf(':')) + ":*"
                                : position.matches("(site|drive|list):.*") && !position.contains(":gone:")
                                ? position.substring(0, position.lastIndexOf(':')) + ":*" : position)
                .sorted().toList();
    }

    // what a case breaks: each pass of its undisturbed run to the tenant, and its stopped runs to the undisturbed one
    private List<String> broken(WalkCase walkCase, Coverage coverage) throws InterruptedException {
        List<String> wrong = new ArrayList<>();
        List<List<Message>> reference = new ArrayList<>();
        EntraIssuer entra = issuer();
        GraphTenant tenant = tenant(walkCase, entra);
        coverage.bigSites += walkCase.big() ? 1 : 0;
        try (SpecificationCase engineCase = engineCase(tenant, entra, walkCase)) {
            GraphTenant.Mark mark = null;
            List<Message> before = List.of();
            for (int n = 0; n < walkCase.passes().size(); n++) {
                Pass pass = walkCase.passes().get(n);
                change(tenant, pass);
                List<String> expected = tenant.expected(mark, n + 1L, walkCase.permissions(), walkCase.rest());
                Ending ending = engineCase.run(walkCase.text());
                if (!ending.isCompleted()) {
                    wrong.add("pass " + (n + 1) + " ended " + ending);
                    return wrong;
                }
                List<Message> after = engineCase.messages(TOPIC);
                List<String> written = written(before, after);
                if (!written.equals(expected)) {
                    List<String> missing = new ArrayList<>(expected);
                    missing.removeAll(written);
                    List<String> extra = new ArrayList<>(written);
                    extra.removeAll(expected);
                    wrong.add("pass " + (n + 1) + " wrote " + extra + " and not " + missing);
                }
                List<String> positions = after.subList(before.size(), after.size()).stream()
                        .map(Message::position).toList();
                if (new HashSet<>(positions).size() != positions.size()) {
                    wrong.add("pass " + (n + 1) + " wrote a position twice in a pass");
                }
                if (pass.resync()) {
                    tenant.rememberDeltaLinks();
                }
                coverage.laterPasses += n > 0 ? 1 : 0;
                coverage.resyncs += pass.resync() ? 1 : 0;
                coverage.goneSites += (int) written.stream().filter(position -> position.startsWith("site:")
                        && position.contains(":gone:")).count();
                coverage.goneDrives += (int) written.stream().filter(position -> position.startsWith("drive:")
                        && position.contains(":gone:")).count();
                coverage.accesses += (int) written.stream().filter(position -> position.endsWith("/permissions")).count();
                coverage.roles += (int) written.stream().filter(position -> position.endsWith("/permissions:*")).count();
                coverage.goneRoles += (int) written.stream().filter(position -> position.matches(".*/permissions:gone:\\d+"))
                        .count();
                coverage.gonePermissions += (int) after.subList(before.size(), after.size()).stream()
                        .filter(message -> message.contents().containsKey("permissions-gone")).count();
                coverage.versions += (int) after.subList(before.size(), after.size()).stream()
                        .flatMap(message -> message.contents().keySet().stream())
                        .filter(key -> key.startsWith("version/")).count();
                mark = tenant.mark();
                reference.add(after);
                before = after;
            }
        }
        if (!wrong.isEmpty() || walkCase.passes().stream().allMatch(pass -> pass.stop() < 0)) {
            return wrong;
        }
        entra = issuer();
        tenant = tenant(walkCase, entra);
        try (SpecificationCase engineCase = engineCase(tenant, entra, walkCase)) {
            List<Message> before = List.of();
            for (int n = 0; n < walkCase.passes().size(); n++) {
                Pass pass = walkCase.passes().get(n);
                change(tenant, pass);
                List<Message> undisturbed = reference.get(n);
                if (pass.stop() >= 0 && undisturbed.size() > before.size()) {
                    int at = before.size() + (int) (pass.stop() * (undisturbed.size() - before.size()));
                    String stop = undisturbed.get(at).position();
                    Ending refused = engineCase.run(walkCase.text(),
                            RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, stop));
                    if (!refused.isFailed()) {
                        wrong.add("pass " + (n + 1) + " stopped at " + stop + " ended " + refused);
                        return wrong;
                    }
                    coverage.stops++;
                    List<Message> interrupted = engineCase.messages(TOPIC);
                    Ending resumed = engineCase.run(walkCase.text());
                    if (!resumed.isCompleted()) {
                        wrong.add("pass " + (n + 1) + " resumed after " + stop + " ended " + resumed);
                        return wrong;
                    }
                    List<Message> after = engineCase.messages(TOPIC);
                    for (String broken : StreamGuarantees.broken(from(undisturbed, before.size()),
                            from(interrupted, before.size()), from(after, before.size()))) {
                        wrong.add("pass " + (n + 1) + " stopped at " + stop + ": " + broken);
                    }
                    if (!stored(after).equals(stored(undisturbed))) {
                        wrong.add("pass " + (n + 1) + " stopped at " + stop + " and resumed is not the stream");
                    }
                } else {
                    engineCase.run(walkCase.text()).assertCompleted();
                    if (!stored(engineCase.messages(TOPIC)).equals(stored(undisturbed))) {
                        wrong.add("pass " + (n + 1) + " is not the stream of the run nothing disturbed");
                    }
                }
                if (pass.resync()) {
                    tenant.rememberDeltaLinks();
                }
                if (!wrong.isEmpty()) {
                    return wrong;
                }
                before = undisturbed;
            }
        }
        return wrong;
    }

    // the messages of a topic a pass wrote: a later pass may write a position an earlier one did, after a restart
    private static List<Message> from(List<Message> messages, int earlier) {
        return messages.subList(Math.min(earlier, messages.size()), messages.size());
    }

    // what a run stored of each message: its position and its contents, less the manifest, which holds the times of
    // its requests
    private static List<String> stored(List<Message> messages) {
        return messages.stream().map(message -> message.position() + message.contents().entrySet().stream()
                .filter(entry -> !entry.getKey().equals("manifest.json")).sorted(Map.Entry.comparingByKey())
                .map(entry -> " " + entry.getKey() + "=" + new String(entry.getValue(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining())).toList();
    }

    private static void change(GraphTenant tenant, Pass pass) {
        pass.changes().forEach(op -> op.apply().accept(tenant));
        if (pass.resync()) {
            tenant.forgetDeltaLinks().refuseTimes();
        }
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void eachPassWritesWhatTheTenantSaysAndAStoppedPassResumesToTheSameStream() throws InterruptedException {
        List<String> broken = new ArrayList<>();
        Coverage coverage = new Coverage();
        for (int number : numbers()) {
            WalkCase walkCase = generate(seed(), number);
            List<String> wrong = broken(walkCase, coverage);
            if (!wrong.isEmpty() && broken.add(number + " " + wrong.getFirst()) && broken.size() == 1) {
                broken.add(walkCase.describe() + "\n" + wrong.stream().collect(Collectors.joining("\n")));
            }
        }
        assertEquals(List.of(), broken);
        if (numbers().size() == WALKS) {
            assertTrue(coverage.stops > 40 && coverage.resyncs > 8 && coverage.laterPasses > 70
                    && coverage.goneSites > 5 && coverage.versions > 25 && coverage.bigSites > 0
                    && coverage.goneDrives > 10 && coverage.accesses > 500 && coverage.gonePermissions > 0
                    && coverage.roles > 100 && coverage.goneRoles > 8,
                    coverage.toString());
        }
    }
}
