package io.descoped.dc.collectors.moveit.simulator;

import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.descoped.dc.testkit.simulator.Documents.JSON;
import static io.descoped.dc.testkit.simulator.Documents.TEXT;

/**
 * Progress MOVEit Transfer's REST API (v1) as the example specification reads it, after its public API reference: the
 * password grant, the folder list, the files of a folder page by page, and their download. Only what the example
 * exercises is served.
 *
 * <p>The data is made up: three folders, of which {@value #ROOT_PATH} holds {@value #FILES} text files, uploaded one
 * a minute. Answers:
 * <ul>
 * <li>{@code POST /api/v1/token} with {@code grant_type=password&username=&password=} (form encoded, whatever the
 * Content-Type): {@code {"access_token", "token_type": "bearer", "expires_in", "refresh_token"}} for the user
 * {@value #USERNAME} with the password {@value #PASSWORD}; 400 {@code {"error": "invalid_grant", ...}} otherwise.</li>
 * <li>{@code GET /api/v1/folders}: {@code {"items", "paging", "sorting"}}, the folders with {@code id}, {@code name},
 * {@code path}, {@code parentId} and {@code folderType}, on one page.</li>
 * <li>{@code GET /api/v1/folders/{id}/files?page=&perPage=&sortField=uploadStamp&sortDirection=asc}: the page's files
 * with {@code id}, {@code name}, {@code path}, {@code size} and {@code uploadStamp}, and {@code paging} ({@code page},
 * {@code perPage}, {@code totalItems}, {@code totalPages}); a page past the last has no items. Pages count from 1. 404
 * for an unknown folder.</li>
 * <li>{@code GET /api/v1/folders/{id}/files/{fileId}/download}: the file's content; 404 for an unknown file.</li>
 * </ul>
 * Every other call needs the bearer token from the grant, or gets 401. File ids grow with the upload time, so the
 * example's positions are in order. It is a simulated source of one origin, the server's ({@link #origins()}), which a
 * case serves ({@code SpecificationCase.serve}); each test makes its own.
 */
public final class MoveItTransfer implements SimulatedSource {

    /**
     * The user the token endpoint takes (made up).
     */
    public static final String USERNAME = "simulert";

    /**
     * The user's password (made up).
     */
    public static final String PASSWORD = "simulert-passord";

    /**
     * The path of the REST API.
     */
    public static final String API = "/api/v1";
    static final String FOLDERS = API + "/folders";
    static final String ROOT_PATH = "/Home/moveitapi";
    static final String HOME_ID = "100000001";
    /**
     * The id of the folder {@value #ROOT_PATH}, which holds the files.
     */
    public static final String ROOT_ID = "100000002";
    static final String ARCHIVE_ID = "100000003";
    static final int FILES = 23;
    /**
     * The bearer token the grant gives the user.
     */
    public static final String TOKEN = "simulated-moveit-" + UUID.nameUUIDFromBytes((USERNAME + " " + PASSWORD).getBytes(StandardCharsets.UTF_8));
    static final String PAGING = "paging";
    static final String ITEMS = "items";
    static final String PATH = "path";
    static final String NAME_FIELD = "name";
    static final String UPLOAD_STAMP = "uploadStamp";

    private final String origin;
    private final ScriptedSource source = new ScriptedSource();

    /**
     * A MOVEit Transfer server at an origin.
     *
     * @param origin the server's origin, such as {@code https://moveit.example.com}
     */
    public MoveItTransfer(String origin) {
        this.origin = origin;
        source.script(MoveItTransfer::answer);
    }

    /**
     * The requests the server got, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return source.lines();
    }

    // the made-up data

    static String fileId(int file) {
        return String.valueOf(900000001 + file);
    }

    static String fileName(int file) {
        return String.format("rapport-%02d.txt", file + 1);
    }

    static String uploadStamp(int file) {
        return String.format("2026-05-04T10:%02d:00", file);
    }

    static String content(int file) {
        return "Simulert rapport " + (file + 1) + "\nlinjer: " + (10 + file) + "\n";
    }

    static Map<String, Object> folder(String id, String name, String path, String parentId) {
        Map<String, Object> folder = new LinkedHashMap<>();
        folder.put("id", id);
        folder.put(NAME_FIELD, name);
        folder.put(PATH, path);
        folder.put("parentId", parentId);
        folder.put("folderType", "Normal");
        return folder;
    }

    static Map<String, Object> fileOf(int file) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", fileId(file));
        document.put(NAME_FIELD, fileName(file));
        document.put(PATH, ROOT_PATH + "/" + fileName(file));
        document.put("size", content(file).getBytes(StandardCharsets.UTF_8).length);
        document.put(UPLOAD_STAMP, uploadStamp(file));
        return document;
    }

    static Map<String, Object> pagingOf(long page, long perPage, int totalItems) {
        Map<String, Object> paging = new LinkedHashMap<>();
        paging.put("page", page);
        paging.put("perPage", perPage);
        paging.put("totalItems", totalItems);
        paging.put("totalPages", (totalItems + perPage - 1) / perPage);
        return paging;
    }

    static List<Map<String, Object>> sorting(String field) {
        Map<String, Object> sorting = new LinkedHashMap<>();
        sorting.put("sortField", field);
        sorting.put("sortDirection", "asc");
        return List.of(sorting);
    }

    // the service

    /**
     * The server's origin.
     *
     * @return the origin
     */
    @Override
    public List<String> origins() {
        return List.of(origin);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        source.serve(exchange);
    }

    static Answer answer(Received request) {
        String path = request.path();
        if ((API + "/token").equals(path) && "POST".equals(request.method())) {
            return grant(request);
        } else if (!("Bearer " + TOKEN).equals(request.header("Authorization"))) {
            return Documents.answer(401, TEXT, "");
        } else if (!"GET".equals(request.method())) {
            return Documents.answer(405, TEXT, "");
        } else if (FOLDERS.equals(path)) {
            return folderList();
        } else if (path.startsWith(FOLDERS + "/")) {
            return folderResource(path.substring(FOLDERS.length() + 1).split("/"), Documents.query(request));
        }
        return Documents.answer(404, TEXT, "");
    }

    static Answer grant(Received request) {
        Map<String, List<String>> form = Documents.query(request.bodyText());
        if (!"password".equals(Documents.first(form, "grant_type"))
                || !USERNAME.equals(Documents.first(form, "username")) || !PASSWORD.equals(Documents.first(form, "password"))) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", "invalid_grant");
            error.put("error_description", "The user name or password is incorrect.");
            return Documents.answer(400, JSON, Documents.toJson(error));
        }
        Map<String, Object> token = new LinkedHashMap<>();
        token.put("access_token", TOKEN);
        token.put("token_type", "bearer");
        token.put("expires_in", 1200);
        token.put("refresh_token", "simulated-moveit-refresh");
        return Documents.answer(200, JSON, Documents.toJson(token));
    }

    static Answer folderList() {
        List<Map<String, Object>> folders = List.of(
                folder(HOME_ID, "Home", "/Home", null),
                folder(ROOT_ID, "moveitapi", ROOT_PATH, HOME_ID),
                folder(ARCHIVE_ID, "arkiv", "/Home/arkiv", HOME_ID));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put(ITEMS, folders);
        answer.put(PAGING, pagingOf(1, 25, folders.size()));
        answer.put("sorting", sorting(PATH));
        return Documents.answer(200, JSON, Documents.toJson(answer));
    }

    static Answer folderResource(String[] segments, Map<String, List<String>> parameters) {
        if (!ROOT_ID.equals(segments[0]) && !HOME_ID.equals(segments[0]) && !ARCHIVE_ID.equals(segments[0])) {
            return Documents.answer(404, TEXT, "");
        } else if (segments.length == 2 && "files".equals(segments[1])) {
            return fileList(ROOT_ID.equals(segments[0]) ? FILES : 0, parameters);
        } else if (segments.length == 4 && "files".equals(segments[1]) && "download".equals(segments[3])) {
            return download(ROOT_ID.equals(segments[0]) ? segments[2] : "");
        }
        return Documents.answer(404, TEXT, "");
    }

    static Answer fileList(int total, Map<String, List<String>> parameters) {
        Long page = Documents.number(Documents.first(parameters, "page"));
        Long perPage = Documents.number(Documents.first(parameters, "perPage"));
        long current = page == null || page < 1 ? 1 : page;
        long size = perPage == null || perPage < 1 ? 25 : perPage;
        List<Map<String, Object>> items = new ArrayList<>();
        for (long file = (current - 1) * size; file < Math.min(total, current * size); file++) {
            items.add(fileOf((int) file));
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put(ITEMS, items);
        answer.put(PAGING, pagingOf(current, size, total));
        answer.put("sorting", sorting(UPLOAD_STAMP));
        return Documents.answer(200, JSON, Documents.toJson(answer));
    }

    static Answer download(String fileId) {
        for (int file = 0; file < FILES; file++) {
            if (fileId(file).equals(fileId)) {
                return Documents.answer(200, "application/octet-stream", content(file));
            }
        }
        return Documents.answer(404, TEXT, "");
    }
}
