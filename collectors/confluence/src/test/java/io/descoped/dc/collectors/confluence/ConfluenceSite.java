package io.descoped.dc.collectors.confluence;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The made-up Confluence Cloud site the simulator serves: 3 spaces, 12 pages (one with three versions, one archived,
 * one trashed, one with 55 labels), 2 blog posts, 7 attachments (one archived, one that claims 300 MiB, one that gives no size), 5 footer
 * comments and 3 inline comments. Every name, text and id is invented; nothing is read from a real site.
 *
 * <p>The shapes are those of Atlassian's REST API v2 ({@code openapi-v2.v3.json}): the fields of {@code SpaceBulk},
 * {@code PageBulk}, {@code BlogPostBulk}, {@code AttachmentBulk}, {@code FooterCommentModel} and
 * {@code InlineCommentModel}, and a {@code Version} on everything but a space. A listing gives the current version of
 * each thing only. A test changes the site with the methods below, which stamp the simulator's clock.
 *
 * <p>What Atlassian does not document, the site decides, and the README of the collector lists it as to verify:
 * whether trashing or archiving changes a page's modified date (it does not, unless a test says so with
 * {@link #statusChangesModifiedDate}).
 */
public final class ConfluenceSite {

    /**
     * The cloud id of the site (made up).
     */
    public static final String CLOUD_ID = "0f1e2d3c-4b5a-4968-8776-655443322110";

    /**
     * The base URL of the site's web UI, in {@code _links.base} (made up).
     */
    public static final String SITE_BASE = "https://simulated.atlassian.test/wiki";

    /**
     * The origin of the host the download redirects to (made up).
     */
    public static final String FILE_HOST = "https://files.simulated.test";

    /**
     * What the large attachment claims, more than the 256 MiB the specifications leave to fetch.
     */
    public static final long LARGE_SIZE = 300L * 1024 * 1024;

    static final String FIRST = "2026-05-04T08:00:00.000Z";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(ZoneOffset.UTC);
    private static final Instant T0 = Instant.parse(FIRST);
    static final String LABEL_PREFIX = "global";

    /**
     * What a listing is a listing of.
     */
    public enum Kind {
        /**
         * Spaces.
         */
        SPACES,
        /**
         * Pages.
         */
        PAGES,
        /**
         * Blog posts.
         */
        BLOGPOSTS,
        /**
         * Attachments.
         */
        ATTACHMENTS,
        /**
         * Footer comments.
         */
        FOOTER_COMMENTS,
        /**
         * Inline comments.
         */
        INLINE_COMMENTS
    }

    /**
     * One thing of a listing.
     */
    interface Row {

        String id();

        String status();

        /**
         * The value of the sort field of the listing; {@code field} is the name without its sign.
         */
        String sortValue(String field);

        Map<String, Object> listing(String bodyFormat, String descriptionFormat);
    }

    private final SimulatedClock clock;
    private boolean statusChangesModifiedDate;
    private final List<Space> spaces = new ArrayList<>();
    private final List<Content> pages = new ArrayList<>();
    private final List<Content> blogPosts = new ArrayList<>();
    private final List<Attachment> attachments = new ArrayList<>();
    private final List<Comment> comments = new ArrayList<>();

    ConfluenceSite(SimulatedClock clock) {
        this.clock = clock;
        reset();
    }

    // time

    static String time(Instant instant) {
        return TIME.format(instant);
    }

    private static String minutes(long fromStart) {
        return time(T0.plusSeconds(fromStart * 60));
    }

    // the site

    /**
     * Puts the site back as it was made.
     */
    public synchronized void reset() {
        statusChangesModifiedDate = false;
        spaces.clear();
        pages.clear();
        blogPosts.clear();
        attachments.clear();
        comments.clear();
        spaces.add(new Space("10001", "ENG", "Engineering", "global", "current", "The pages of the engineering team."));
        spaces.add(new Space("10002", "HR", "People and Culture", "global", "current", "Policies and onboarding."));
        spaces.add(new Space("10003", "OLD", "Archive 2019", "global", "archived", "Kept for reference."));

        String[][] pageRows = {
                {"300001", "10001", "Engineering handbook", "current", "3"},
                {"300002", "10001", "Release process", "current", "1"},
                {"300003", "10001", "On-call rota", "current", "2"},
                {"300004", "10001", "Architecture overview", "current", "1"},
                {"300005", "10001", "Coding standards", "current", "1"},
                {"300006", "10001", "Retrospective notes", "current", "1"},
                {"300007", "10002", "Onboarding checklist", "current", "2"},
                {"300008", "10002", "Leave policy", "current", "1"},
                {"300009", "10002", "Benefits", "current", "1"},
                {"300010", "10002", "Holiday calendar", "current", "1"},
                {"300011", "10003", "Project Atlas (2019)", "archived", "1"},
                {"300012", "10003", "Draft: office move", "trashed", "1"}};
        for (int i = 0; i < pageRows.length; i++) {
            String[] row = pageRows[i];
            int version = Integer.parseInt(row[4]);
            Content page = new Content(false, row[0], row[1], row[2], row[3], "sim-account-" + (1 + i % 3),
                    minutes(i * 10L - 1440), version, minutes((i + 1) * 10L + (version - 1) * 60L));
            pages.add(page);
        }
        Content handbook = pages.get(0);
        handbook.storage = "<p>Welcome to the engineering handbook.</p><ac:structured-macro ac:name=\"toc\" ac:schema-version=\"1\"/>"
                + "<h2>Chapters</h2><ul><li>Release process</li><li>On-call rota</li></ul>";
        handbook.rendered = "<div class=\"toc-macro\"><ul><li>Chapters</li></ul></div><p>Welcome to the engineering handbook.</p>"
                + "<h2>Chapters</h2><ul><li>Release process</li><li>On-call rota</li></ul>";
        handbook.labels.addAll(List.of("handbook", "engineering"));
        handbook.properties.put("editor", "v2");
        for (int label = 1; label <= 55; label++) {
            pages.get(1).labels.add(String.format("label-%02d", label));
        }
        blogPosts.add(new Content(true, "400001", "10001", "Release 4.0 announced", "current", "sim-account-1",
                minutes(5), 1, minutes(300)));
        blogPosts.add(new Content(true, "400002", "10002", "Welcome our new colleagues", "current", "sim-account-2",
                minutes(15), 2, minutes(410)));

        attachments.add(new Attachment("att600001", "300001", false, "architecture.png", "image/png", "current", 1, 1, 400));
        attachments.add(new Attachment("att600002", "300001", false, "handbook.pdf", "application/pdf", "current", 2, 2, 410));
        attachments.add(new Attachment("att600003", "300002", false, "release-checklist.txt", "text/plain", "current", 1, 3, 420));
        attachments.add(new Attachment("att600004", "300007", false, "contract-template.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "archived", 1, 4, 430));
        attachments.add(new Attachment("att600005", "400001", true, "announcement.txt", "text/plain", "current", 1, 5, 440));
        Attachment large = new Attachment("att600006", "300002", false, "site-backup.zip", "application/zip", "current", 1, 6, 450);
        large.declaredSize = LARGE_SIZE;
        attachments.add(large);
        // a listing that gives no fileSize, which the text must not take for a small file
        Attachment unsized = new Attachment("att600007", "300004", false, "scan.pdf", "application/pdf", "current", 1, 7, 460);
        unsized.sizeUnknown = true;
        attachments.add(unsized);

        comments.add(new Comment("500001", false, "300001", null, null, null, 1, 500, "<p>Thanks for writing this down.</p>"));
        comments.add(new Comment("500002", false, "300001", null, null, "500001", 1, 510, "<p>Agreed, it was needed.</p>"));
        comments.add(new Comment("500003", false, "300001", null, null, null, 2, 590, "<p>Added a chapter on testing.</p>"));
        comments.add(new Comment("500004", false, null, "400001", null, null, 1, 520, "<p>Congratulations to the team.</p>"));
        comments.add(new Comment("500005", false, null, null, "att600001", null, 1, 530, "<p>The diagram is out of date.</p>"));
        comments.add(inline(new Comment("510001", true, "300001", null, null, null, 1, 540, "<p>Which version is meant here?</p>"), "open"));
        comments.add(inline(new Comment("510002", true, "300003", null, null, null, 1, 550, "<p>Fixed.</p>"), "resolved"));
        comments.add(inline(new Comment("510003", true, "300007", null, null, null, 1, 560, "<p>Please check the link.</p>"), "reopened"));
    }

    private static Comment inline(Comment comment, String resolution) {
        comment.resolution = resolution;
        return comment;
    }

    /**
     * Whether trashing, archiving and restoring a page stamps a new modified date, which Atlassian does not document.
     * Off when the site is made.
     *
     * @param value {@code true} for a status change that stamps the date
     */
    public synchronized void statusChangesModifiedDate(boolean value) {
        this.statusChangesModifiedDate = value;
    }

    // what a listing and a detail read

    synchronized List<Row> rows(Kind kind) {
        List<Row> rows = new ArrayList<>();
        switch (kind) {
            case SPACES -> rows.addAll(spaces);
            case PAGES -> rows.addAll(pages);
            case BLOGPOSTS -> rows.addAll(blogPosts);
            case ATTACHMENTS -> rows.addAll(attachments);
            case FOOTER_COMMENTS -> comments.stream().filter(comment -> !comment.inline).forEach(rows::add);
            case INLINE_COMMENTS -> comments.stream().filter(comment -> comment.inline).forEach(rows::add);
        }
        return rows;
    }

    synchronized Content content(boolean blog, String id) {
        return (blog ? blogPosts : pages).stream().filter(content -> content.id.equals(id)).findFirst().orElse(null);
    }

    synchronized Attachment attachment(String id) {
        return attachments.stream().filter(attachment -> attachment.id.equals(id)).findFirst().orElse(null);
    }

    synchronized Attachment attachmentByFile(String fileId) {
        return attachments.stream().filter(attachment -> attachment.fileId().equals(fileId)).findFirst().orElse(null);
    }

    /**
     * The token the file host wants in the URL it was redirected to, which the download's redirect carries.
     *
     * @param attachment the attachment's id
     * @param version    the version
     * @return the token
     */
    static String fileToken(String attachment, int version) {
        return "ft-" + UUID.nameUUIDFromBytes(("file-token " + attachment + " " + version).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 16);
    }

    /**
     * The bytes of an attachment's version.
     *
     * @param attachment the attachment
     * @param version    the version
     * @return the bytes
     */
    static byte[] bytes(Attachment attachment, int version) {
        return ("Simulated file " + attachment.title + ", version " + version + "\n").getBytes(StandardCharsets.UTF_8);
    }

    // the changes a test makes

    /**
     * Edits a page or a blog post: a new version with a new body, stamped now.
     *
     * @param id   the id
     * @param text the new text of the body
     */
    public synchronized void edit(String id, String text) {
        Content content = find(id);
        content.versionNumber++;
        content.versionAt = time(clock.now());
        content.storage = "<p>" + text + "</p>";
        content.rendered = "<p>" + text + "</p>";
    }

    /**
     * Gives a page or a blog post a status: archived, trashed or current again.
     *
     * @param id     the id
     * @param status the status
     */
    public synchronized void status(String id, String status) {
        Content content = find(id);
        content.status = status;
        if (statusChangesModifiedDate) {
            content.versionAt = time(clock.now());
        }
    }

    /**
     * Removes a page or a blog post for good, as a purge from the trash does.
     *
     * @param id the id
     */
    public synchronized void purge(String id) {
        if (!pages.removeIf(content -> content.id.equals(id)) && !blogPosts.removeIf(content -> content.id.equals(id))) {
            throw new IllegalArgumentException("no page or blog post " + id);
        }
    }

    /**
     * Replaces an attachment's file: a new version, stamped now.
     *
     * @param id the attachment's id
     */
    public synchronized void replaceFile(String id) {
        Attachment attachment = attachment(id);
        attachment.versionNumber++;
        attachment.versionAt = time(clock.now());
    }

    /**
     * Adds a footer comment to a page, stamped now.
     *
     * @param id     the id of the comment
     * @param pageId the page
     * @param text   the text
     */
    public synchronized void addFooterComment(String id, String pageId, String text) {
        Comment comment = new Comment(id, false, pageId, null, null, null, 1, 0, "<p>" + text + "</p>");
        comment.versionAt = time(clock.now());
        comments.add(comment);
    }

    /**
     * Renames a space. A space has no version, so nothing else about it changes.
     *
     * @param key  the key of the space
     * @param name the new name
     */
    public synchronized void renameSpace(String key, String name) {
        spaces.stream().filter(space -> space.key.equals(key)).findFirst().orElseThrow().name = name;
    }

    private Content find(String id) {
        Content content = content(false, id);
        return content != null ? content : java.util.Objects.requireNonNull(content(true, id), "no page or blog post " + id);
    }

    // the things

    /**
     * A space.
     */
    static final class Space implements Row {
        final String id;
        final String key;
        String name;
        final String type;
        final String status;
        final String description;

        Space(String id, String key, String name, String type, String status, String description) {
            this.id = id;
            this.key = key;
            this.name = name;
            this.type = type;
            this.status = status;
            this.description = description;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String status() {
            return status;
        }

        @Override
        public String sortValue(String field) {
            return switch (field) {
                case "key" -> key;
                case "name" -> name;
                default -> id;
            };
        }

        @Override
        public Map<String, Object> listing(String bodyFormat, String descriptionFormat) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("key", key);
            json.put("name", name);
            json.put("type", type);
            json.put("status", status);
            json.put("authorId", "sim-account-1");
            json.put("createdAt", FIRST);
            json.put("homepageId", id.equals("10001") ? "300001" : null);
            if (descriptionFormat != null) {
                json.put("description", Map.of(descriptionFormat, bodyOf(descriptionFormat, description, description)));
            }
            json.put("_links", Map.of("webui", "/spaces/" + key));
            return json;
        }
    }

    /**
     * A page or a blog post.
     */
    static final class Content implements Row {
        final boolean blog;
        final String id;
        final String spaceId;
        final String title;
        String status;
        final String authorId;
        final String createdAt;
        int versionNumber;
        String versionAt;
        String storage;
        String rendered;
        final List<String> labels = new ArrayList<>();
        final Map<String, Object> properties = new LinkedHashMap<>();

        Content(boolean blog, String id, String spaceId, String title, String status, String authorId, String createdAt,
                int versionNumber, String versionAt) {
            this.blog = blog;
            this.id = id;
            this.spaceId = spaceId;
            this.title = title;
            this.status = status;
            this.authorId = authorId;
            this.createdAt = createdAt;
            this.versionNumber = versionNumber;
            this.versionAt = versionAt;
            this.storage = "<p>" + title + ": a text made up for the simulator.</p>";
            this.rendered = "<p>" + title + ": a text made up for the simulator.</p>";
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String status() {
            return status;
        }

        @Override
        public String sortValue(String field) {
            return switch (field) {
                case "modified-date" -> versionAt;
                case "created-date" -> createdAt;
                case "title" -> title;
                default -> id;
            };
        }

        Map<String, Object> version() {
            return versionOf(versionNumber, versionAt, authorId);
        }

        Map<String, Object> links() {
            String kind = blog ? "blog" : "pages";
            Map<String, Object> links = new LinkedHashMap<>();
            links.put("webui", "/spaces/" + spaceId + "/" + kind + "/" + id);
            links.put("editui", "/pages/resumedraft.action?draftId=" + id);
            links.put("tinyui", "/x/" + id);
            return links;
        }

        @Override
        public Map<String, Object> listing(String bodyFormat, String descriptionFormat) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("status", status);
            json.put("title", title);
            json.put("spaceId", spaceId);
            if (!blog) {
                json.put("parentId", null);
                json.put("parentType", null);
                json.put("position", null);
            }
            json.put("authorId", authorId);
            json.put("createdAt", createdAt);
            json.put("version", version());
            if (bodyFormat != null) {
                json.put("body", Map.of(bodyFormat, bodyOf(bodyFormat, storage, null)));
            }
            json.put("_links", links());
            return json;
        }

        /**
         * The single view {@code GET /pages/{id}} and {@code GET /blogposts/{id}} give.
         */
        Map<String, Object> detail(String bodyFormat, boolean labelsToo, boolean propertiesToo, boolean versionToo) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("status", status);
            json.put("title", title);
            json.put("spaceId", spaceId);
            if (!blog) {
                json.put("parentId", null);
                json.put("parentType", null);
                json.put("position", null);
            }
            json.put("authorId", authorId);
            json.put("createdAt", createdAt);
            if (versionToo) {
                json.put("version", version());
            }
            if (bodyFormat != null) {
                json.put("body", Map.of(bodyFormat, bodyOf(bodyFormat, storage, rendered)));
            }
            if (labelsToo) {
                json.put("labels", optional(labels.stream().limit(50).map(ConfluenceSite::label).toList(), labels.size() > 50,
                        "/wiki/api/v2/" + (blog ? "blogposts/" : "pages/") + id + "/labels"));
            }
            if (propertiesToo) {
                List<Object> shown = new ArrayList<>();
                properties.entrySet().stream().limit(50).forEach(entry -> shown.add(property(entry.getKey(), entry.getValue())));
                json.put("properties", optional(shown, properties.size() > 50,
                        "/wiki/api/v2/" + (blog ? "blogposts/" : "pages/") + id + "/properties"));
            }
            Map<String, Object> links = links();
            links.put("base", SITE_BASE);
            json.put("_links", links);
            return json;
        }

        private Map<String, Object> property(String key, Object value) {
            Map<String, Object> property = new LinkedHashMap<>();
            property.put("id", "7" + String.format("%05d", Math.abs(key.hashCode()) % 100000));
            property.put("key", key);
            property.put("value", value);
            property.put("version", versionOf(1, createdAt, authorId));
            return property;
        }
    }

    /**
     * An attachment.
     */
    static final class Attachment implements Row {
        final String id;
        final String containerId;
        final boolean onBlogPost;
        final String title;
        final String mediaType;
        final String status;
        int versionNumber;
        String versionAt;
        final String createdAt;
        Long declaredSize;
        boolean sizeUnknown;

        Attachment(String id, String containerId, boolean onBlogPost, String title, String mediaType, String status,
                   int versionNumber, int number, int atMinute) {
            this.id = id;
            this.containerId = containerId;
            this.onBlogPost = onBlogPost;
            this.title = title;
            this.mediaType = mediaType;
            this.status = status;
            this.versionNumber = versionNumber;
            this.createdAt = minutes(atMinute);
            this.versionAt = minutes(atMinute + (versionNumber - 1) * 60L);
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String status() {
            return status;
        }

        @Override
        public String sortValue(String field) {
            return switch (field) {
                case "modified-date" -> versionAt;
                default -> createdAt;
            };
        }

        long fileSize() {
            return declaredSize != null ? declaredSize : bytes(this, versionNumber).length;
        }

        String fileId() {
            return UUID.nameUUIDFromBytes(("file " + id).getBytes(StandardCharsets.UTF_8)).toString();
        }

        @Override
        public Map<String, Object> listing(String bodyFormat, String descriptionFormat) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("status", status);
            json.put("title", title);
            json.put("createdAt", createdAt);
            if (onBlogPost) {
                json.put("blogPostId", containerId);
            } else {
                json.put("pageId", containerId);
            }
            json.put("mediaType", mediaType);
            json.put("mediaTypeDescription", mediaType);
            json.put("comment", "");
            json.put("fileId", fileId());
            if (!sizeUnknown) {
                json.put("fileSize", fileSize());
            }
            json.put("webuiLink", "/pages/viewpageattachments.action?pageId=" + containerId);
            json.put("downloadLink", "/download/attachments/" + containerId + "/" + title + "?version=" + versionNumber);
            json.put("version", versionOf(versionNumber, versionAt, "sim-account-2"));
            Map<String, Object> links = new LinkedHashMap<>();
            links.put("webui", "/pages/viewpageattachments.action?pageId=" + containerId);
            links.put("download", "/download/attachments/" + containerId + "/" + title + "?version=" + versionNumber);
            json.put("_links", links);
            return json;
        }
    }

    /**
     * A footer or an inline comment.
     */
    static final class Comment implements Row {
        final String id;
        final boolean inline;
        final String pageId;
        final String blogPostId;
        final String attachmentId;
        final String parentCommentId;
        int versionNumber;
        String versionAt;
        final String storage;
        final String createdAt;
        String resolution;

        Comment(String id, boolean inline, String pageId, String blogPostId, String attachmentId, String parentCommentId,
                int versionNumber, int atMinute, String storage) {
            this.id = id;
            this.inline = inline;
            this.pageId = pageId;
            this.blogPostId = blogPostId;
            this.attachmentId = attachmentId;
            this.parentCommentId = parentCommentId;
            this.versionNumber = versionNumber;
            this.versionAt = minutes(atMinute);
            this.createdAt = minutes(atMinute - (versionNumber - 1) * 60L);
            this.storage = storage;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String status() {
            return "current";
        }

        @Override
        public String sortValue(String field) {
            return switch (field) {
                case "created-date" -> createdAt;
                default -> versionAt;
            };
        }

        @Override
        public Map<String, Object> listing(String bodyFormat, String descriptionFormat) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("status", "current");
            json.put("title", "Re: comment " + id);
            if (blogPostId != null) {
                json.put("blogPostId", blogPostId);
            }
            if (pageId != null) {
                json.put("pageId", pageId);
            }
            if (attachmentId != null) {
                json.put("attachmentId", attachmentId);
            }
            if (parentCommentId != null) {
                json.put("parentCommentId", parentCommentId);
            }
            json.put("version", versionOf(versionNumber, versionAt, "sim-account-3"));
            if (bodyFormat != null) {
                json.put("body", Map.of(bodyFormat, bodyOf(bodyFormat, storage, storage)));
            }
            if (inline) {
                json.put("resolutionStatus", resolution);
            }
            json.put("_links", Map.of("webui", "/pages/viewpage.action?pageId=" + (pageId != null ? pageId : blogPostId) + "#comment-" + id));
            return json;
        }
    }

    // shared shapes

    static Map<String, Object> versionOf(int number, String createdAt, String authorId) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("createdAt", createdAt);
        version.put("message", "");
        version.put("number", number);
        version.put("minorEdit", false);
        version.put("authorId", authorId);
        return version;
    }

    static Map<String, Object> bodyOf(String format, String storage, String rendered) {
        String value = switch (format) {
            case "storage" -> storage;
            case "atlas_doc_format" -> "{\"version\":1,\"type\":\"doc\",\"content\":[]}";
            default -> rendered != null ? rendered : storage;
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("representation", format);
        body.put("value", value);
        return body;
    }

    private static Map<String, Object> label(String name) {
        Map<String, Object> label = new LinkedHashMap<>();
        label.put("id", "8" + String.format("%05d", Math.abs(name.hashCode()) % 100000));
        label.put("name", name);
        label.put("prefix", LABEL_PREFIX);
        return label;
    }

    private static Map<String, Object> optional(List<?> results, boolean hasMore, String self) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("hasMore", hasMore);
        if (hasMore) {
            meta.put("cursor", "more-after-50");
        }
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("results", results);
        field.put("meta", meta);
        field.put("_links", Map.of("self", self));
        return field;
    }
}
