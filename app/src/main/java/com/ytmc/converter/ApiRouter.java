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
        public byte[] bodyBytes;
        public String contentType;
        public java.util.Map<String, String> headers;

        public ApiResponse(int status, String body) {
            this.status = status;
            this.body = body;
        }

        public ApiResponse(int status, byte[] bodyBytes, String contentType,
                           java.util.Map<String, String> headers) {
            this.status = status;
            this.bodyBytes = bodyBytes;
            this.contentType = contentType;
            this.headers = headers;
        }
    }

    private final android.content.Context appContext;
    private final SettingsService settingsService;
    private final HistoryStore historyStore;
    private final CookieService cookieService;
    private final MetadataService metadataService;
    private final YouTubeService youTubeService;
    private final TagFetcherService tagFetcherService;
    private final JobManager jobManager;
    private final ConversionService conversionService;
    private final LibraryStore libraryStore;
    private final LibraryService libraryService;
    private final UpdateService updateService;

    public ApiRouter(android.content.Context appContext, SettingsService settingsService,
                     HistoryStore historyStore, CookieService cookieService,
                     MetadataService metadataService, YouTubeService youTubeService,
                     TagFetcherService tagFetcherService, JobManager jobManager,
                     ConversionService conversionService, LibraryStore libraryStore,
                     LibraryService libraryService, UpdateService updateService) {
        this.appContext = appContext;
        this.settingsService = settingsService;
        this.historyStore = historyStore;
        this.cookieService = cookieService;
        this.metadataService = metadataService;
        this.youTubeService = youTubeService;
        this.tagFetcherService = tagFetcherService;
        this.jobManager = jobManager;
        this.conversionService = conversionService;
        this.libraryStore = libraryStore;
        this.libraryService = libraryService;
        this.updateService = updateService;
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
                try {
                    return okData(libraryService.listLibrary());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Failed to load library");
                }
            }
            if (method.equals("GET") && path.equals("/api/jobs")) {
                JSONArray jobs = new JSONArray();
                for (JSONObject job : jobManager.listRecentJobs()) {
                    jobs.put(job);
                }
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("jobs", jobs);
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("GET") && path.startsWith("/api/status/")) {
                String id = decode(path.substring("/api/status/".length()));
                JSONObject job = jobManager.snapshot(id);
                if (job == null) {
                    return error(404, "Job not found");
                }
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("job", job);
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("POST") && path.equals("/api/convert")) {
                String url = body.optString("url", "");
                if (url.isEmpty()) {
                    return error(400, "Target URL is required");
                }
                ConversionService.ConvertOptions opts = new ConversionService.ConvertOptions();
                opts.url = url;
                opts.format = body.has("format") && !body.isNull("format")
                        ? body.optString("format") : null;
                opts.bitrate = body.has("bitrate") && !body.isNull("bitrate")
                        ? body.optString("bitrate") : null;
                opts.trimStart = body.has("trimStart") && !body.isNull("trimStart")
                        ? body.optString("trimStart") : null;
                opts.trimEnd = body.has("trimEnd") && !body.isNull("trimEnd")
                        ? body.optString("trimEnd") : null;
                if (body.has("volumeBoost") && !body.isNull("volumeBoost")) {
                    Object rawVolume = body.opt("volumeBoost");
                    if (rawVolume instanceof Number) {
                        opts.volumeBoost = ((Number) rawVolume).intValue();
                    } else {
                        try {
                            opts.volumeBoost = Integer.parseInt(String.valueOf(rawVolume).trim());
                        } catch (Exception ignored) {
                            opts.volumeBoost = 100;
                        }
                    }
                }
                opts.embedThumbnail = !body.has("embedThumbnail")
                        || body.optBoolean("embedThumbnail", true);
                try {
                    JSONObject job = conversionService.startConversion(opts);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("job", job);
                    return new ApiResponse(200, out.toString());
                } catch (IllegalArgumentException e) {
                    return error(400, e.getMessage());
                } catch (Exception e) {
                    return error(400, e.getMessage() != null ? e.getMessage()
                            : "Failed to start conversion job");
                }
            }
            if (method.equals("POST") && path.startsWith("/api/cancel/")) {
                String id = decode(path.substring("/api/cancel/".length()));
                if (id.isEmpty()) {
                    return error(400, "Job id is required");
                }
                JSONObject job = jobManager.snapshot(id);
                if (job == null) {
                    return error(404, "Job not found");
                }
                String status = job.optString("status", "");
                if (status.equals("completed") || status.equals("error")) {
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("job", job);
                    return new ApiResponse(200, out.toString());
                }
                if (!conversionService.cancelConversion(id)) {
                    return error(409, "Job cannot be cancelled");
                }
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("job", jobManager.snapshot(id));
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("GET") && path.startsWith("/api/stream/")) {
                String id = decode(path.substring("/api/stream/".length()));
                String storedPath = resolveStoredPath(id);
                if (storedPath == null
                        || !SafFiles.storedExists(appContext, storedPath)) {
                    return error(404, "Audio file not found or still processing");
                }
                return serveRange(storedPath, headers.getOrDefault("range", null));
            }
            if (method.equals("GET") && path.startsWith("/api/download/")) {
                String id = decode(path.substring("/api/download/".length()));
                String storedPath = resolveStoredPath(id);
                if (storedPath == null
                        || !SafFiles.storedExists(appContext, storedPath)) {
                    return error(404, "Audio file not found");
                }
                String fileName = resolveFileName(id, storedPath);
                try (java.io.InputStream in = SafFiles.openStored(appContext, storedPath)) {
                    byte[] bytes = JsonFiles.readAllBytes(in);
                    java.util.Map<String, String> downloadHeaders = new java.util.LinkedHashMap<>();
                    downloadHeaders.put("Content-Disposition",
                            "attachment; filename=\"" + sanitizeHeaderValue(fileName) + "\"");
                    return new ApiResponse(200, bytes, mimeForFile(fileName), downloadHeaders);
                }
            }
            if (method.equals("POST") && path.equals("/api/library/import")) {
                String headerName = headers.getOrDefault("x-file-name", "");
                String decodedName = headerName.isEmpty() ? "" : decode(headerName);
                try {
                    libraryService.importFile(decodedName, bodyBytes);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(400, e.getMessage() != null ? e.getMessage()
                            : "Could not copy audio into the library.");
                }
            }
            if (method.equals("GET") && path.startsWith("/api/library/")
                    && path.endsWith("/artwork")) {
                String id = decode(path.substring("/api/library/".length(),
                        path.length() - "/artwork".length()));
                try {
                    byte[] artwork = libraryService.artworkBytes(id);
                    if (artwork == null) {
                        return new ApiResponse(404, new byte[0], "text/plain",
                                new java.util.LinkedHashMap<>());
                    }
                    java.util.Map<String, String> artworkHeaders =
                            new java.util.LinkedHashMap<>();
                    artworkHeaders.put("Cache-Control",
                            "public, max-age=31536000, immutable");
                    return new ApiResponse(200, artwork, "image/jpeg", artworkHeaders);
                } catch (Exception e) {
                    return new ApiResponse(404, new byte[0], "text/plain",
                            new java.util.LinkedHashMap<>());
                }
            }
            if (method.equals("GET") && path.startsWith("/api/library/")
                    && path.endsWith("/probe")) {
                String id = decode(path.substring("/api/library/".length(),
                        path.length() - "/probe".length()));
                try {
                    return okData(libraryService.probe(id));
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not probe the audio file");
                }
            }
            if (method.equals("POST") && path.startsWith("/api/library/")
                    && path.endsWith("/trim")) {
                String id = decode(path.substring("/api/library/".length(),
                        path.length() - "/trim".length()));
                String start = body.has("start") && !body.isNull("start")
                        ? body.optString("start") : null;
                String end = body.has("end") && !body.isNull("end")
                        ? body.optString("end") : null;
                try {
                    JSONObject data = libraryService.trim(id, start, end);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("message", "Trim applied.");
                    out.put("data", data);
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not trim the audio file");
                }
            }
            if (method.equals("POST") && path.startsWith("/api/library/")
                    && path.endsWith("/edit")) {
                String id = decode(path.substring("/api/library/".length(),
                        path.length() - "/edit".length()));
                try {
                    JSONObject envelope = libraryService.edit(id, body);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("message", envelope.optString("message", "Changes applied."));
                    out.put("data", envelope.optJSONObject("data"));
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not update the audio file");
                }
            }
            if (method.equals("DELETE") && path.startsWith("/api/library/")) {
                String id = decode(path.substring("/api/library/".length()));
                try {
                    String message = libraryService.delete(id);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("message", message);
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not delete the file.");
                }
            }
            if (method.equals("POST") && path.startsWith("/api/tags/apply/")) {
                String id = decode(path.substring("/api/tags/apply/".length()));
                JSONObject tags = body.has("tags")
                        && body.opt("tags") instanceof JSONObject
                        ? body.optJSONObject("tags") : null;
                try {
                    JSONObject envelope = libraryService.applyTags(id, tags);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("message", envelope.optString("message", ""));
                    out.put("coverDropped", envelope.optBoolean("coverDropped", false));
                    if (envelope.has("coverDropReason")) {
                        out.put("coverDropReason", envelope.optString("coverDropReason"));
                    }
                    out.put("job", envelope.optJSONObject("job"));
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Failed to apply audio tags");
                }
            }
            if (method.equals("POST") && path.equals("/api/files/reveal")) {
                String jobId = body.optString("jobId", "");
                if (jobId.isEmpty()) {
                    return error(400, "jobId is required");
                }
                try {
                    String revealedPath = libraryService.reveal(jobId);
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("path", revealedPath);
                    return new ApiResponse(200, out.toString());
                } catch (LibraryService.LibraryException e) {
                    return error(e.status, e.getMessage());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not reveal the file.");
                }
            }
            if (method.equals("GET") && path.equals("/api/app-update/status")) {
                return okData(updateService.status(false));
            }
            if (method.equals("POST") && path.equals("/api/app-update/check")) {
                return okData(updateService.status(true));
            }
            if (method.equals("POST") && path.equals("/api/app-update/download")) {
                boolean started = updateService.startDownload();
                JSONObject out = new JSONObject();
                out.put("success", true);
                out.put("started", started);
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("POST") && path.equals("/api/app-update/cancel-download")) {
                updateService.cancelDownload();
                JSONObject out = new JSONObject();
                out.put("success", true);
                return new ApiResponse(200, out.toString());
            }
            if (method.equals("POST") && path.equals("/api/app-update/install")) {
                try {
                    updateService.installDownloaded();
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    return new ApiResponse(200, out.toString());
                } catch (Exception e) {
                    return error(500, e.getMessage() != null ? e.getMessage()
                            : "Could not start the update install.");
                }
            }
            return error(404, "API endpoint not found");
        } catch (Exception e) {
            return error(500, e.getMessage() != null ? e.getMessage() : "Internal error");
        }
    }

    private String resolveStoredPath(String id) {
        JSONObject job = jobManager.snapshot(id);
        if (job != null && !job.optString("outputFilePath", "").isEmpty()) {
            String path = job.optString("outputFilePath");
            if (SafFiles.storedExists(appContext, path)) {
                return path;
            }
        }
        JSONObject record = libraryStore.findByJobId(id);
        if (record != null && !record.optString("filePath", "").isEmpty()) {
            String path = record.optString("filePath");
            if (SafFiles.storedExists(appContext, path)) {
                return path;
            }
        }
        return null;
    }

    private String resolveFileName(String id, String storedPath) {
        JSONObject job = jobManager.snapshot(id);
        if (job != null && !job.optString("outputFileName", "").isEmpty()) {
            return job.optString("outputFileName");
        }
        JSONObject record = libraryStore.findByJobId(id);
        if (record != null && !record.optString("fileName", "").isEmpty()) {
            return record.optString("fileName");
        }
        if (storedPath.startsWith("content://")) {
            return "audio.mp3";
        }
        String name = new java.io.File(storedPath).getName();
        return name == null || name.isEmpty() ? "audio.mp3" : name;
    }

    private ApiResponse serveRange(String storedPath, String rangeHeader) throws Exception {
        long size = SafFiles.storedSize(appContext, storedPath);
        if (size < 0) {
            size = 0;
        }
        String mime = mimeForFile(storedPath);
        if (rangeHeader == null || rangeHeader.trim().isEmpty()) {
            try (java.io.InputStream in = SafFiles.openStored(appContext, storedPath)) {
                byte[] bytes = JsonFiles.readAllBytes(in);
                java.util.Map<String, String> responseHeaders = new java.util.LinkedHashMap<>();
                responseHeaders.put("Accept-Ranges", "bytes");
                return new ApiResponse(200, bytes, mime, responseHeaders);
            }
        }
        java.util.regex.Matcher match = java.util.regex.Pattern
                .compile("^bytes=(\\d*)-(\\d*)$").matcher(rangeHeader.trim());
        long start = Long.MIN_VALUE;
        long end = size - 1;
        if (match.matches()) {
            String startPart = match.group(1);
            String endPart = match.group(2);
            if (startPart != null && !startPart.isEmpty()) {
                start = Long.parseLong(startPart);
                if (endPart != null && !endPart.isEmpty()) {
                    end = Long.parseLong(endPart);
                }
            } else if (endPart != null && !endPart.isEmpty()) {
                long suffix = Long.parseLong(endPart);
                start = Math.max(0, size - suffix);
            }
        }
        if (start == Long.MIN_VALUE || start < 0 || start >= Math.max(size, 1) || start > end || size == 0) {
            java.util.Map<String, String> responseHeaders = new java.util.LinkedHashMap<>();
            responseHeaders.put("Content-Range", "bytes */" + size);
            responseHeaders.put("Accept-Ranges", "bytes");
            return new ApiResponse(416, new byte[0], mime, responseHeaders);
        }
        end = Math.min(end, size - 1);
        int length = (int) (end - start + 1);
        byte[] slice = new byte[length];
        try (java.io.InputStream in = SafFiles.openStored(appContext, storedPath)) {
            long toSkip = start;
            while (toSkip > 0) {
                long skipped = in.skip(toSkip);
                if (skipped <= 0) {
                    if (in.read() == -1) {
                        break;
                    }
                    skipped = 1;
                }
                toSkip -= skipped;
            }
            int offset = 0;
            while (offset < length) {
                int read = in.read(slice, offset, length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            if (offset < length) {
                byte[] trimmed = new byte[offset];
                System.arraycopy(slice, 0, trimmed, 0, offset);
                slice = trimmed;
            }
        }
        java.util.Map<String, String> responseHeaders = new java.util.LinkedHashMap<>();
        responseHeaders.put("Content-Range", "bytes " + start + "-" + end + "/" + size);
        responseHeaders.put("Accept-Ranges", "bytes");
        return new ApiResponse(206, slice, mime, responseHeaders);
    }

    private String mimeForFile(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".opus")) {
            return "audio/ogg";
        }
        if (lower.endsWith(".flac")) {
            return "audio/flac";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".webm")) {
            return "audio/webm";
        }
        return "application/octet-stream";
    }

    private String sanitizeHeaderValue(String value) {
        return value.replace("\"", "").replace("\r", "").replace("\n", "");
    }

    private JSONObject settingsPayload() throws Exception {
        String downloadsDir = settingsService.getDownloadsDir();
        String defaultDir = settingsService.getDefaultDownloadsDir();
        JSONObject out = new JSONObject();
        out.put("downloadsDir", downloadsDir);
        out.put("defaultDownloadsDir", defaultDir);
        out.put("isCustom", !normalizePath(downloadsDir).equals(normalizePath(defaultDir)));
        JSONArray records = libraryStore.list();
        long totalBytes = 0;
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record != null) {
                totalBytes += record.optLong("fileSizeBytes", 0);
            }
        }
        out.put("folderFileCount", records.length());
        out.put("folderSizeBytes", totalBytes);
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
