package com.ytmc.converter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Route dispatch mirroring desktop server/routes/api.ts envelopes and
 * status codes for the Phase 3 slice 1 surface: settings, history,
 * cookies, tags search, info, YouTube search, and empty library/jobs
 * shapes so every screen loads cleanly. Conversion, library file
 * operations, tags apply, streaming, and reveal arrive in later slices
 * and intentionally fall through to the 404 envelope for now.
 */
public class ApiRouter {

    public static class ApiResponse {
        public int status;
        public String body;

        public ApiResponse(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private final SettingsService settingsService;
    private final HistoryStore historyStore;
    private final CookieService cookieService;
    private final MetadataService metadataService;
    private final YouTubeService youTubeService;
    private final TagFetcherService tagFetcherService;

    public ApiRouter(SettingsService settingsService, HistoryStore historyStore,
                     CookieService cookieService, MetadataService metadataService,
                     YouTubeService youTubeService, TagFetcherService tagFetcherService) {
        this.settingsService = settingsService;
        this.historyStore = historyStore;
        this.cookieService = cookieService;
        this.metadataService = metadataService;
        this.youTubeService = youTubeService;
        this.tagFetcherService = tagFetcherService;
    }

    public ApiResponse dispatch(String method, String path, Map<String, String> query,
                                Map<String, String> headers, byte[] bodyBytes) {
        try {
            JSONObject body = parseBody(bodyBytes);
            if (method.equals("GET") && path.equals("/api/settings")) {
                return okData(settingsPayload());
            }
            if (method.equals("PATCH") && path.equals("/api/settings")) {
                String downloadsDir = null;
                if (body.has("downloadsDir") && !body.isNull("downloadsDir")) {
                    Object v = body.opt("downloadsDir");
                    if (!(v instanceof String)) {
                        return error(400, "Library folder must be a path string.");
                    }
                    downloadsDir = (String) v;
                }
                try {
                    settingsService.updateDownloadsDir(downloadsDir);
                } catch (IllegalArgumentException e) {
                    return error(400, e.getMessage());
                }
                return okData(settingsPayload());
            }
            if (method.equals("POST") && path.equals("/api/settings/reset")) {
                settingsService.resetDownloadsDir();
                return okData(settingsPayload());
            }
            if (method.equals("GET") && path.equals("/api/history")) {
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("data", historyStore.list());
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("DELETE") && path.equals("/api/history")) {
                historyStore.clear();
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("message", "History cleared.");
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("DELETE") && path.startsWith("/api/history/")) {
                String id = decode(path.substring("/api/history/".length()));
                if (id.isEmpty()) {
                    return error(400, "History id is required");
                }
                if (!historyStore.remove(id)) {
                    return error(404, "History entry not found");
                }
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("message", "History entry removed.");
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("GET") && path.equals("/api/cookies")) {
                return okData(cookieService.getStatus());
            }
            if (method.equals("POST") && path.equals("/api/cookies/auto-fetch")) {
                try {
                    JSONObject result = cookieService.autoFetchGuestSession();
                    JSONObject out = new JSONObject();
                    out.put("success", result.optBoolean("success", false));
                    out.put("message", result.optString("message", ""));
                    out.put("count", result.optInt("count", 0));
                    out.put("status", cookieService.getStatus());
                    return new ApiResponse(200, out.toString());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Failed to auto-fetch guest session");
                }
            }
            if (method.equals("POST") && path.equals("/api/cookies/test")) {
                JSONObject data = cookieService.testSession();
                return okData(data);
            }
            if (method.equals("POST") && path.equals("/api/cookies")) {
                String cookies = body.optString("cookies", "");
                if (cookies.isEmpty()) {
                    return error(400, "Cookies text is required");
                }
                try {
                    JSONObject result = cookieService.saveCookies(cookies);
                    JSONObject out = new JSONObject();
                    out.put("success", result.optBoolean("success", false));
                    out.put("message", result.optString("message", ""));
                    out.put("count", result.optInt("count", 0));
                    return new ApiResponse(200, out.toString());
                } catch (IllegalArgumentException e) {
                    return error(400, e.getMessage());
                }
            }
            if (method.equals("DELETE") && path.equals("/api/cookies")) {
                return new ApiResponse(200, cookieService.clearCookies().toString());
            }
            if (method.equals("GET") && path.equals("/api/tags/search")) {
                String q = query.getOrDefault("q", "");
                String source = query.getOrDefault("source", "all");
                if (q.trim().isEmpty()) {
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("count", 0);
                    out.put("data", new JSONArray());
                    return new ApiResponse(200, out.toString());
                }
                JSONArray results = tagFetcherService.searchTags(q.trim(), source);
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("count", results.length());
                out.put("data", results);
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("GET") && path.equals("/api/info")) {
                String url = query.getOrDefault("url", "");
                if (url.isEmpty()) {
                    return error(400, "YouTube URL or video ID is required");
                }
                try {
                    JSONObject data = metadataService.getVideoInfo(url);
                    return okData(data);
                } catch (Exception e) {
                    return error(400, e.getMessage() != null ? e.getMessage()
                            : "Failed to fetch video information");
                }
            }
            if (method.equals("GET") && path.equals("/api/youtube/search")) {
                String q = YouTubeService.sanitizeQuery(query.getOrDefault("q", ""));
                if (q.isEmpty()) {
                    return error(400, "Search text is required");
                }
                try {
                    JSONArray data = youTubeService.searchVideos(q, query.get("limit"));
                    return okData(data);
                } catch (Exception e) {
                    String message = e.getMessage() != null ? e.getMessage() : "YouTube search failed";
                    int status = YouTubeService.isBotBlockedMessage(message) ? 502 : 500;
                    return error(status, message);
                }
            }
            if (method.equals("GET") && path.equals("/api/library")) {
                JSONObject data = new JSONObject();
                data.put("downloadsDir", settingsService.getDownloadsDir());
                data.put("records", new JSONArray());
                data.put("totalSizeBytes", 0);
                return okData(data);
            }
            if (method.equals("GET") && path.equals("/api/jobs")) {
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("jobs", new JSONArray());
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("GET") && path.startsWith("/api/status/")) {
                return error(404, "Job not found");
            }
            return error(404, "API endpoint not found");
        } catch (Exception e) {
            return error(500, e.getMessage() != null ? e.getMessage() : "Internal error");
        }
    }

    private JSONObject settingsPayload() throws Exception {
        String downloadsDir = settingsService.getDownloadsDir();
        String defaultDir = settingsService.getDefaultDownloadsDir();
        JSONObject out = new JSONObject();
        out.put("downloadsDir", downloadsDir);
        out.put("defaultDownloadsDir", defaultDir);
        out.put("isCustom", !normalizePath(downloadsDir).equals(normalizePath(defaultDir)));
        return out;
    }

    private String normalizePath(String p) {
        String n = p.trim();
        while (n.length() > 1 && n.endsWith("/")) {
            n = n.substring(0, n.length() - 1);
        }
        return n;
    }

    private ApiResponse okData(Object data) throws Exception {
        JSONObject out = new JSONObject();
        out.put("success", true);
        out.put("data", data);
        return new ApiResponse(200, out.toString());
    }

    private ApiResponse error(int status, String message) {
        try {
            JSONObject out = new JSONObject();
            out.put("success", false);
            out.put("error", message == null ? "" : message);
            return new ApiResponse(status, out.toString());
        } catch (Exception e) {
            return new ApiResponse(status, "{\"success\":false,\"error\":\"error\"}");
        }
    }

    private JSONObject parseBody(byte[] bodyBytes) {
        if (bodyBytes == null || bodyBytes.length == 0) {
            return new JSONObject();
        }
        try {
            return new JSONObject(new String(bodyBytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            if (eq < 0) {
                map.put(decode(pair), "");
            } else {
                map.put(decode(pair.substring(0, eq)), decode(pair.substring(eq + 1)));
            }
        }
        return map;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }
}
