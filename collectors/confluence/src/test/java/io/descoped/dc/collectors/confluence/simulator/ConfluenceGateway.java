package io.descoped.dc.collectors.confluence.simulator;

import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite.Attachment;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite.Content;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite.Kind;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite.Row;
import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * The Confluence Cloud gateway, {@code https://api.atlassian.com/ex/confluence/<cloudId>}, as far as the collector's
 * specifications use it, after Atlassian's REST API v2 ({@code openapi-v2.v3.json}) and v1
 * ({@code swagger.v3.json}). Served, with the checks Atlassian's files give:
 * <ul>
 * <li>{@code GET /wiki/api/v2/spaces}, {@code /pages}, {@code /blogposts}, {@code /attachments},
 * {@code /footer-comments} and {@code /inline-comments}: {@code limit} from 1 to the most 250 (400 outside it), the
 * {@code sort} each listing has, {@code status} as an array of the listing's enum (spaces take one value, the comment
 * listings none; the defaults of pages and attachments are {@code current} and {@code archived}, and a blog post's
 * {@code current}), {@code body-format} {@code storage} or {@code atlas_doc_format}, {@code description-format} of
 * spaces, and {@code cursor}. An answer holds {@code results} and {@code _links.next} (a relative URL with the
 * cursor, absent on the last page), and the same in a {@code Link} header. A parameter it does not know is a 400,
 * which Atlassian's file does not say.</li>
 * <li>{@code GET /wiki/api/v2/pages/{id}} and {@code /blogposts/{id}}: {@code body-format} of the single enum
 * ({@code export_view} among them), {@code include-labels} and {@code include-properties} (at most 50 each, with
 * {@code meta.hasMore}), {@code include-version}, {@code status}; 404 with no content when the page is gone or has
 * another status.</li>
 * <li>{@code GET /wiki/rest/api/content/{id}/child/attachment/{attachmentId}/download?version=&status=}: 302 to the
 * file host ({@link ConfluenceFiles}) when the attachment is on that content with that status, 400 for a version above
 * the latest or below 1, 404 otherwise.</li>
 * </ul>
 * Every request needs a bearer token, one the issuer gave ({@link AtlassianIssuer}) or the scoped API token
 * {@value #SCOPED_TOKEN}, else 401. The scopes of a token are not checked. A request costs points ({@link Points}):
 * 1, and 1 for each object it gives; over the pool it is 429.
 *
 * <p>A listing gives at most {@link #pageSize} things a page (4 unless a test sets it), whatever the {@code limit}, so
 * that the small site pages many times; the {@code limit} is a most, as the documentation says. Its cursor is a
 * keyset (the sort value and id of the last thing given), opaque to the client, so a walk goes on from where it was
 * while the site changes.
 *
 * <p>It is a simulated source of the gateway's origin and of the site's own ({@link #origins()}), which a case serves
 * ({@code SpecificationCase.serve}): Confluence Cloud answers the same API at the site, {@code https://<site>/wiki/...},
 * as the gateway does at {@code /ex/confluence/<cloudId>/wiki/...}. Each test makes its own.
 */
public final class ConfluenceGateway implements SimulatedSource {

    /**
     * The gateway's origin.
     */
    public static final String GATEWAY = "https://api.atlassian.com";

    /**
     * The scoped API token of the service account (made up).
     */
    public static final String SCOPED_TOKEN = "sim-scoped-api-token";

    static final String PREFIX = "/ex/confluence/";
    static final int MOST = 250;
    static final Set<String> SINGLE_FORMATS = Set.of("storage", "atlas_doc_format", "view", "export_view",
            "anonymous_export_view", "styled_view", "editor");
    static final Set<String> LIST_FORMATS = Set.of("storage", "atlas_doc_format");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final Pattern ATTACHMENT = Pattern.compile("(att)?[0-9]+");

    /**
     * A request as the gateway saw it.
     *
     * @param method        the method
     * @param target        the path after the cloud id, and the query
     * @param authorization the {@code Authorization} header, or {@code null}
     * @param status        the status it was answered with
     */
    public record Seen(String method, String target, String authorization, int status) {
    }

    private record Answer(int status, String contentType, String body, Map<String, String> headers, long cost) {

        static Answer empty(int status) {
            return new Answer(status, Documents.TEXT, "", Map.of(), 1);
        }

        static Answer json(Object document, long cost, Map<String, String> headers) {
            return new Answer(200, Documents.JSON, Documents.toJson(document), headers, cost);
        }
    }

    // what each listing takes
    private record Rules(Set<String> statuses, Set<String> defaults, boolean oneStatus, List<String> sorts, String defaultSort,
                         int defaultLimit, boolean body, boolean description) {
    }

    private static final Map<Kind, Rules> RULES = Map.of(
            Kind.SPACES, new Rules(Set.of("current", "archived", "trashed"), Set.of(), true,
                    List.of("id", "key", "name"), "id", 25, false, true),
            Kind.PAGES, new Rules(Set.of("current", "archived", "deleted", "trashed"), Set.of("current", "archived"), false,
                    List.of("id", "created-date", "modified-date", "title"), "id", 25, true, false),
            Kind.BLOGPOSTS, new Rules(Set.of("current", "deleted", "trashed"), Set.of("current"), false,
                    List.of("id", "created-date", "modified-date", "title"), "id", 25, true, false),
            Kind.ATTACHMENTS, new Rules(Set.of("current", "archived", "trashed"), Set.of("current", "archived"), false,
                    List.of("created-date", "modified-date"), "created-date", 50, false, false),
            Kind.FOOTER_COMMENTS, new Rules(null, null, false, List.of("created-date", "modified-date"), "created-date", 25, true, false),
            Kind.INLINE_COMMENTS, new Rules(null, null, false, List.of("created-date", "modified-date"), "created-date", 25, true, false));

    private static final Map<String, Kind> RESOURCES = Map.of(
            "spaces", Kind.SPACES, "pages", Kind.PAGES, "blogposts", Kind.BLOGPOSTS, "attachments", Kind.ATTACHMENTS,
            "footer-comments", Kind.FOOTER_COMMENTS, "inline-comments", Kind.INLINE_COMMENTS);

    private final ConfluenceSite site;
    private final Points points;
    private final AtlassianIssuer issuer;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile int pageSize = 4;

    ConfluenceGateway(ConfluenceSite site, Points points, AtlassianIssuer issuer) {
        this.site = site;
        this.points = points;
        this.issuer = issuer;
    }

    /**
     * The requests since the last {@link #reset}, in order; a request at the gateway by its target after the cloud id.
     *
     * @return the requests
     */
    public List<Seen> seen() {
        return List.copyOf(seen);
    }

    /**
     * The requests since the last {@link #reset}, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return seen.stream().map(request -> request.method() + " " + request.target()).toList();
    }

    /**
     * How many requests were refused for want of points.
     *
     * @return the count
     */
    public long refusals() {
        return seen.stream().filter(request -> request.status() == 429).count();
    }

    /**
     * Sets how many things a page of a listing holds at most.
     *
     * @param things the most
     */
    public void pageSize(int things) {
        this.pageSize = things;
    }

    /**
     * Forgets the requests and puts the page size back.
     */
    public void reset() {
        seen.clear();
        pageSize = 4;
    }

    /**
     * The gateway's origin and the site's.
     *
     * @return the origins
     */
    @Override
    public List<String> origins() {
        return List.of(GATEWAY, site());
    }

    // the site's origin, where the API has no prefix
    static String site() {
        return ConfluenceSite.SITE_BASE.substring(0, ConfluenceSite.SITE_BASE.indexOf("/wiki"));
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String method = exchange.method();
        String whole = exchange.target();
        int question = whole.indexOf('?');
        String path = question < 0 ? whole : whole.substring(0, question);
        String query = question < 0 ? "" : whole.substring(question + 1);
        String authorization = Exchanges.header(exchange, "Authorization");
        String target = whole;
        Answer answer;
        boolean authenticated = isAuthenticated(authorization);
        String sub = null;
        if (site().equals(exchange.origin())) {
            sub = path;
        } else if (path.startsWith(PREFIX)) {
            String rest = path.substring(PREFIX.length());
            int slash = rest.indexOf('/');
            if (slash > 0 && ConfluenceSite.CLOUD_ID.equals(rest.substring(0, slash))) {
                sub = rest.substring(slash);
                target = sub + (query.isEmpty() ? "" : "?" + query);
            }
        }
        if (!authenticated) {
            answer = new Answer(401, Documents.TEXT, "", Map.of(), 0);
        } else if (sub == null) {
            answer = Answer.empty(404);
        } else if (!"GET".equals(method)) {
            answer = Answer.empty(405);
        } else {
            answer = route(sub, Documents.query(query));
        }
        if (answer.cost() > 0) {
            Points.Refusal refusal = points.take(answer.cost());
            if (refusal != null) {
                answer = refused(refusal);
            }
        }
        seen.add(new Seen(method, target, authorization, answer.status()));
        Exchanges.send(exchange, answer.status(), answer.contentType(), answer.body(), answer.headers());
    }

    private Answer refused(Points.Refusal refusal) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Retry-After", String.valueOf(refusal.retryAfterSeconds()));
        headers.put("X-RateLimit-Limit", String.valueOf(refusal.limit()));
        headers.put("X-RateLimit-Remaining", "0");
        headers.put("X-RateLimit-Reset", refusal.resetAt().toString());
        headers.put("RateLimit-Reason", "confluence-quota-tenant-based");
        return new Answer(429, Documents.TEXT, "", headers, 0);
    }

    private boolean isAuthenticated(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return false;
        }
        String token = authorization.substring("Bearer ".length()).trim();
        return SCOPED_TOKEN.equals(token) || issuer.gave(authorization);
    }

    private Answer route(String path, Map<String, List<String>> parameters) {
        String[] segments = path.substring(1).split("/");
        if (path.startsWith("/wiki/api/v2/") && segments.length >= 4) {
            Kind kind = RESOURCES.get(segments[3]);
            if (kind != null && segments.length == 4) {
                return listing(kind, parameters);
            }
            if (segments.length == 5 && ("pages".equals(segments[3]) || "blogposts".equals(segments[3]))) {
                return detail("blogposts".equals(segments[3]), segments[4], parameters);
            }
        } else if (path.startsWith("/wiki/rest/api/content/") && segments.length == 9 && "child".equals(segments[5])
                && "attachment".equals(segments[6]) && "download".equals(segments[8])) {
            return download(segments[4], segments[7], parameters);
        }
        return Answer.empty(404);
    }

    // listings

    private record Cursor(String sort, List<String> statuses, String bodyFormat, String descriptionFormat, int limit,
                          String anchorValue, String anchorId) {

        String encode(Kind kind) {
            String text = String.join("\u0001", kind.name(), sort, String.join(",", statuses), bodyFormat == null ? "" : bodyFormat,
                    descriptionFormat == null ? "" : descriptionFormat, String.valueOf(limit), anchorValue, anchorId);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(Kind kind, String cursor) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\u0001", -1);
                if (parts.length != 8 || !kind.name().equals(parts[0])) {
                    return null;
                }
                List<String> statuses = parts[2].isEmpty() ? List.of() : List.of(parts[2].split(","));
                return new Cursor(parts[1], statuses, parts[3].isEmpty() ? null : parts[3], parts[4].isEmpty() ? null : parts[4],
                        Integer.parseInt(parts[5]), parts[6], parts[7]);
            } catch (IllegalArgumentException _) {
                return null;
            }
        }
    }

    private Answer listing(Kind kind, Map<String, List<String>> parameters) {
        Rules rules = RULES.get(kind);
        Set<String> known = new HashSet<>(Set.of("cursor", "limit", "sort"));
        if (rules.statuses() != null) {
            known.add("status");
        }
        if (rules.body()) {
            known.add("body-format");
        }
        if (rules.description()) {
            known.addAll(Set.of("description-format", "include-icon"));
        }
        if (!known.containsAll(parameters.keySet())) {
            return Answer.empty(400);
        }
        Cursor cursor;
        String given = Documents.first(parameters, "cursor");
        if (given != null) {
            cursor = Cursor.decode(kind, given);
            if (cursor == null) {
                return Answer.empty(400);
            }
        } else {
            cursor = start(rules, parameters);
            if (cursor == null) {
                return Answer.empty(400);
            }
        }
        String sortField = cursor.sort().startsWith("-") ? cursor.sort().substring(1) : cursor.sort();
        boolean descending = cursor.sort().startsWith("-");
        Comparator<Row> order = Comparator.<Row, String>comparing(row -> row.sortValue(sortField)).thenComparing(Row::id);
        if (descending) {
            order = order.reversed();
        }
        List<Row> rows = site.rows(kind).stream()
                .filter(row -> rules.statuses() == null || cursor.statuses().isEmpty() || cursor.statuses().contains(row.status()))
                .sorted(order).toList();
        if (cursor.anchorId() != null && !cursor.anchorId().isEmpty()) {
            Comparator<Row> byOrder = order;
            Row anchor = new Row() {
                @Override
                public String id() {
                    return cursor.anchorId();
                }

                @Override
                public String status() {
                    return "";
                }

                @Override
                public String sortValue(String field) {
                    return cursor.anchorValue();
                }

                @Override
                public Map<String, Object> listing(String bodyFormat, String descriptionFormat) {
                    return Map.of();
                }
            };
            rows = rows.stream().filter(row -> byOrder.compare(row, anchor) > 0).toList();
        }
        int take = Math.min(cursor.limit(), pageSize);
        List<Row> shown = rows.subList(0, Math.min(take, rows.size()));
        List<Object> results = shown.stream()
                .<Object>map(row -> row.listing(cursor.bodyFormat(), cursor.descriptionFormat())).toList();
        Map<String, Object> links = new LinkedHashMap<>();
        String resource = RESOURCES.entrySet().stream().filter(entry -> entry.getValue() == kind).findFirst().orElseThrow().getKey();
        String link = "<" + ConfluenceSite.SITE_BASE + ">; rel=\"base\"";
        if (rows.size() > shown.size()) {
            Row last = shown.get(shown.size() - 1);
            Cursor following = new Cursor(cursor.sort(), cursor.statuses(), cursor.bodyFormat(), cursor.descriptionFormat(),
                    cursor.limit(), last.sortValue(sortField), last.id());
            String next = "/wiki/api/v2/" + resource + "?cursor=" + following.encode(kind);
            links.put("next", next);
            link = "<" + next + ">; rel=\"next\", " + link;
        }
        links.put("base", ConfluenceSite.SITE_BASE);
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("results", results);
        document.put("_links", links);
        return Answer.json(document, 1 + results.size(), Map.of("Link", link));
    }

    // the first cursor of a listing, from its parameters; null for one Atlassian's file refuses
    private static Cursor start(Rules rules, Map<String, List<String>> parameters) {
        int limit = rules.defaultLimit();
        String limitText = Documents.first(parameters, "limit");
        if (limitText != null) {
            Long parsed = Documents.number(limitText);
            if (parsed == null || parsed < 1 || parsed > MOST) {
                return null;
            }
            limit = parsed.intValue();
        }
        String sort = Documents.first(parameters, "sort");
        if (sort == null) {
            sort = rules.defaultSort();
        } else if (!rules.sorts().contains(sort.startsWith("-") ? sort.substring(1) : sort)) {
            return null;
        }
        List<String> statuses = List.of();
        if (rules.statuses() != null) {
            List<String> asked = parameters.getOrDefault("status", List.of());
            if (asked.isEmpty()) {
                statuses = List.copyOf(rules.defaults());
            } else if (!rules.statuses().containsAll(asked) || (rules.oneStatus() && asked.size() > 1)) {
                return null;
            } else {
                statuses = asked;
            }
        }
        String bodyFormat = Documents.first(parameters, "body-format");
        if (bodyFormat != null && !LIST_FORMATS.contains(bodyFormat)) {
            return null;
        }
        String descriptionFormat = Documents.first(parameters, "description-format");
        if (descriptionFormat != null && !Set.of("plain", "view").contains(descriptionFormat)) {
            return null;
        }
        return new Cursor(sort, statuses, bodyFormat, descriptionFormat, limit, "", "");
    }

    // the page and the blog post of an id

    private Answer detail(boolean blog, String id, Map<String, List<String>> parameters) {
        if (!Set.of("status", "body-format", "include-labels", "include-properties", "include-version").containsAll(parameters.keySet())
                || !NUMBER.matcher(id).matches()) {
            return Answer.empty(400);
        }
        Set<String> allowed = blog ? Set.of("current", "trashed", "deleted", "historical", "draft")
                : Set.of("current", "archived", "trashed", "deleted", "historical", "draft");
        List<String> statuses = parameters.getOrDefault("status", blog ? List.of("current") : List.of("current", "archived"));
        String bodyFormat = Documents.first(parameters, "body-format");
        Boolean labels = flag(parameters, "include-labels", false);
        Boolean properties = flag(parameters, "include-properties", false);
        Boolean version = flag(parameters, "include-version", true);
        if (!allowed.containsAll(statuses) || bodyFormat != null && !SINGLE_FORMATS.contains(bodyFormat)
                || labels == null || properties == null || version == null) {
            return Answer.empty(400);
        }
        Content content = site.content(blog, id);
        if (content == null || !statuses.contains(content.status())) {
            return Answer.empty(404);
        }
        return Answer.json(content.detail(bodyFormat, labels, properties, version), 2, Map.of());
    }

    private static Boolean flag(Map<String, List<String>> parameters, String name, boolean otherwise) {
        String value = Documents.first(parameters, name);
        if (value == null) {
            return otherwise;
        }
        return switch (value) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> null;
        };
    }

    // the redirect to an attachment's file

    private Answer download(String containerId, String attachmentId, Map<String, List<String>> parameters) {
        if (!Set.of("version", "status").containsAll(parameters.keySet()) || !NUMBER.matcher(containerId).matches()
                || !ATTACHMENT.matcher(attachmentId).matches()) {
            return Answer.empty(400);
        }
        Attachment attachment = site.attachment(attachmentId);
        if (attachment == null || !attachment.containerId.equals(containerId)
                || !parameters.getOrDefault("status", List.of("current")).contains(attachment.status())) {
            return Answer.empty(404);
        }
        int version = attachment.versionNumber;
        String asked = Documents.first(parameters, "version");
        if (asked != null) {
            Long parsed = Documents.number(asked);
            if (parsed == null || parsed < 1 || parsed > attachment.versionNumber) {
                return Answer.empty(400);
            }
            version = parsed.intValue();
        }
        String location = ConfluenceSite.FILE_HOST + "/media/" + attachment.fileId() + "/" + version
                + "?token=" + ConfluenceSite.fileToken(attachment.id, version);
        return new Answer(302, Documents.TEXT, "", Map.of("Location", location), 2);
    }
}
