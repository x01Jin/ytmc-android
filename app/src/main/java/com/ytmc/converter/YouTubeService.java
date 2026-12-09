package com.ytmc.converter;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Port of desktop youtubeService.ts. Desktop parses NDJSON lines from
 * --dump-json --flat-playlist; the on-device library returns the
 * playlist object with an entries array (proven in Spike 3). Both
 * shapes are accepted here.
 */
public class YouTubeService {

    private static final int MAX_QUERY_LENGTH = 120;
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{11}$");
    private static final Pattern BOT_PATTERN = Pattern.compile(
            "sign in to confirm|not a bot|login[ _]required|cookies-from-browser|HTTP Error 403",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BOT_MESSAGE_PATTERN = Pattern.compile(
            "session|verification|sign in to confirm|not a bot|login[ _]required|cookies-from-browser|HTTP Error 403",
            Pattern.CASE_INSENSITIVE);

    private final CookieService cookieService;
    private final Supplier<Boolean> ytDlpReadySupplier;

    public YouTubeService(CookieService cookieService, Supplier<Boolean> ytDlpReadySupplier) {
        this.cookieService = cookieService;
        this.ytDlpReadySupplier = ytDlpReadySupplier;
    }

    public static int clampLimit(String raw) {
        int fallback = 12;
        if (raw == null) {
            return fallback;
        }
        try {
            int n = Integer.parseInt(raw.trim());
            return Math.min(25, Math.max(1, n));
        } catch (Exception e) {
            return fallback;
        }
    }

    public static String sanitizeQuery(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.length() > MAX_QUERY_LENGTH ? trimmed.substring(0, MAX_QUERY_LENGTH) : trimmed;
    }

    public static boolean isBotBlockedMessage(String text) {
        if (text == null) {
            return false;
        }
        return BOT_MESSAGE_PATTERN.matcher(text).find();
    }

    public JSONArray searchVideos(String query, String limitRaw) throws Exception {
        String clean = sanitizeQuery(query);
        if (clean.isEmpty()) {
            throw new Exception("Search text is required");
        }
        int count = clampLimit(limitRaw);
        Boolean ready = ytDlpReadySupplier.get();
        if (ready == null || !ready) {
            throw new Exception("yt-dlp is still starting. Wait a moment and retry.");
        }
        String cookiesPath = cookieService.getCookiesPath();
        YoutubeDLRequest request = new YoutubeDLRequest("ytsearch" + count + ":" + clean);
        request.addOption("--dump-json");
        request.addOption("--flat-playlist");
        request.addOption("--no-playlist");
        request.addOption("--no-warnings");
        request.addOption("--skip-download");
        if (cookiesPath != null) {
            request.addOption("--cookies", cookiesPath);
        }
        String out;
        try {
            var response = YoutubeDL.getInstance().execute(request, "youtube-search");
            out = response.getOut() == null ? "" : response.getOut();
        } catch (Exception e) {
            String detail = String.valueOf(e);
            if (BOT_PATTERN.matcher(detail).find()) {
                throw new Exception(botErrorMessage());
            }
            String firstError = firstErrorLine(detail);
            throw new Exception("YouTube search failed: "
                    + (firstError.isEmpty() ? truncate(detail, 300) : firstError));
        }
        JSONArray results = new JSONArray();
        String trimmedOut = out.trim();
        boolean parsedObject = false;
        if (trimmedOut.startsWith("{")) {
            try {
                JSONObject root = new JSONObject(trimmedOut);
                JSONArray entries = root.optJSONArray("entries");
                if (entries != null) {
                    parsedObject = true;
                    for (int i = 0; i < entries.length() && results.length() < count; i++) {
                        JSONObject item = toSearchResult(entries.optJSONObject(i));
                        if (item != null) {
                            results.put(item);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (!parsedObject) {
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) {
                    continue;
                }
                try {
                    JSONObject item = toSearchResult(new JSONObject(t));
                    if (item != null) {
                        results.put(item);
                    }
                } catch (Exception ignored) {
                }
                if (results.length() >= count) {
                    break;
                }
            }
        }
        return results;
    }

    private JSONObject toSearchResult(JSONObject entry) throws Exception {
        if (entry == null) {
            return null;
        }
        String id = entry.optString("id", "");
        if (id.isEmpty() || !VIDEO_ID_PATTERN.matcher(id).matches()) {
            return null;
        }
        JSONObject result = new JSONObject();
        result.put("id", id);
        String title = entry.optString("title", "");
        result.put("title", title.isEmpty() ? "YouTube Video (" + id + ")" : title);
        String author = entry.optString("channel", "");
        if (author.isEmpty()) {
            author = entry.optString("uploader", "");
        }
        result.put("author", author.isEmpty() ? "YouTube" : author);
        result.put("thumbnail", pickThumbnail(entry, id));
        String durationString = entry.optString("duration_string", "");
        if (!durationString.isEmpty()) {
            result.put("duration", durationString);
        }
        if (entry.has("duration") && !entry.isNull("duration")) {
            result.put("durationSeconds", entry.optDouble("duration"));
        }
        if (entry.has("view_count") && !entry.isNull("view_count")) {
            result.put("viewCount", entry.optLong("view_count"));
        }
        return result;
    }

    private String pickThumbnail(JSONObject entry, String videoId) {
        String thumb = entry.optString("thumbnail", "");
        if (!thumb.isEmpty()) {
            return thumb;
        }
        JSONArray thumbs = entry.optJSONArray("thumbnails");
        if (thumbs != null && thumbs.length() > 0) {
            String best = null;
            double bestWidth = -1;
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) {
                    continue;
                }
                String url = t.optString("url", "");
                double width = t.has("width") ? t.optDouble("width") : -1;
                if (!url.isEmpty() && width > bestWidth) {
                    bestWidth = width;
                    best = url;
                }
            }
            if (best != null) {
                return best;
            }
            JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
            if (last != null && !last.optString("url", "").isEmpty()) {
                return last.optString("url");
            }
        }
        return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
    }

    private String botErrorMessage() {
        return "YouTube is asking for session verification for this right now. "
                + "Open Session & Cookie Settings to import browser cookies or auto-fetch a fresh session, then try again.";
    }

    private String firstErrorLine(String text) {
        for (String line : text.split("\n")) {
            if (line.contains("ERROR:")) {
                return line;
            }
        }
        return "";
    }

    private String truncate(String s, int max) {
        String t = s == null ? "" : s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
