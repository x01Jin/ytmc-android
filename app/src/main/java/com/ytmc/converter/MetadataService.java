package com.ytmc.converter;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Port of desktop metadataService.ts. Differences on Android: engine is
 * the JunkFood02 in-process library (no Node js-runtime arg; bundled
 * runtime handled extract/download in spikes), POT strategy is
 * fallback-only so cookies are used whenever a cookies file exists,
 * and launch failure surfaces as probeError like desktop.
 * Returns metadata as JSONObject in the desktop VideoMetadata shape.
 */
public class MetadataService {

    private static final Pattern BOT_PATTERN = Pattern.compile(
            "sign in to confirm|not a bot|bot|login_required|cookies-from-browser|403",
            Pattern.CASE_INSENSITIVE);

    private final CookieService cookieService;
    private final Supplier<Boolean> ytDlpReadySupplier;

    public MetadataService(CookieService cookieService, Supplier<Boolean> ytDlpReadySupplier) {
        this.cookieService = cookieService;
        this.ytDlpReadySupplier = ytDlpReadySupplier;
    }

    public JSONObject fetchOEmbed(String canonicalUrl) {
        try {
            String endpoint = "https://www.youtube.com/oembed?url="
                    + URLEncoder.encode(canonicalUrl, "UTF-8") + "&format=json";
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
            String body = HttpJson.getBody(endpoint, headers, 10000);
            if (body == null) {
                return null;
            }
            JSONObject data = new JSONObject(body);
            JSONObject out = new JSONObject();
            out.put("title", optOr(data, "title", "Untitled Video"));
            out.put("author", optOr(data, "author_name", "Unknown Channel"));
            String authorUrl = data.optString("author_url", "");
            if (!authorUrl.isEmpty()) {
                out.put("authorUrl", authorUrl);
            }
            out.put("thumbnail", data.optString("thumbnail_url", ""));
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    public JSONObject getVideoInfo(String input) throws Exception {
        UrlService.Parsed parsed = UrlService.parseYouTubeInput(input);
        if (!parsed.isValid || parsed.videoId == null || parsed.canonicalUrl == null) {
            throw new Exception("Please enter a valid YouTube video URL or ID");
        }
        String videoId = parsed.videoId;
        String canonicalUrl = parsed.canonicalUrl;
        String cookiesPath = cookieService.getCookiesPath();
        boolean hasCookies = cookiesPath != null;

        JSONObject oembed = fetchOEmbed(canonicalUrl);

        JSONObject metadata = new JSONObject();
        metadata.put("id", videoId);
        metadata.put("title", oembed != null && !oembed.optString("title", "").isEmpty()
                ? oembed.optString("title") : "YouTube Video (" + videoId + ")");
        metadata.put("author", oembed != null && !oembed.optString("author", "").isEmpty()
                ? oembed.optString("author") : "YouTube Creator");
        if (oembed != null && !oembed.optString("authorUrl", "").isEmpty()) {
            metadata.put("authorUrl", oembed.optString("authorUrl"));
        }
        metadata.put("thumbnail", oembed != null && !oembed.optString("thumbnail", "").isEmpty()
                ? oembed.optString("thumbnail") : "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg");
        metadata.put("isAvailable", true);
        metadata.put("botVerificationRequired", false);
        metadata.put("hasCookiesConfigured", hasCookies);

        Boolean ready = ytDlpReadySupplier.get();
        if (ready == null || !ready) {
            metadata.put("probeError", "yt-dlp is still starting. Wait a moment and retry.");
            return metadata;
        }

        YoutubeDLRequest request = new YoutubeDLRequest(canonicalUrl);
        request.addOption("--dump-json");
        request.addOption("--no-playlist");
        request.addOption("--no-warnings");
        request.addOption("--skip-download");
        if (cookiesPath != null) {
            request.addOption("--cookies", cookiesPath);
        }
        try {
            var response = YoutubeDL.getInstance().execute(request, "metadata-info");
            String out = response.getOut() == null ? "" : response.getOut().trim();
            if (!out.isEmpty()) {
                applyDumpJson(metadata, new JSONObject(out), oembed);
            }
        } catch (Exception e) {
            String errStr = String.valueOf(e);
            if (BOT_PATTERN.matcher(errStr).find()) {
                metadata.put("botVerificationRequired", true);
            }
            String firstError = firstErrorLine(errStr);
            metadata.put("probeError", !firstError.isEmpty() ? firstError : truncate(errStr, 300));
        }
        return metadata;
    }

    private void applyDumpJson(JSONObject metadata, JSONObject details, JSONObject oembed) throws Exception {
        boolean hasOembedTitle = oembed != null && !oembed.optString("title", "").isEmpty();
        boolean hasOembedAuthor = oembed != null && !oembed.optString("author", "").isEmpty();
        if (!details.optString("title", "").isEmpty() && !hasOembedTitle) {
            metadata.put("title", details.optString("title"));
        }
        if (!details.optString("uploader", "").isEmpty() && !hasOembedAuthor) {
            metadata.put("author", details.optString("uploader"));
        }
        if (!details.optString("duration_string", "").isEmpty()) {
            metadata.put("duration", details.optString("duration_string"));
        }
        if (details.has("duration") && !details.isNull("duration")) {
            metadata.put("durationSeconds", details.optLong("duration"));
        }
        if (details.has("view_count") && !details.isNull("view_count")) {
            metadata.put("viewCount", details.optLong("view_count"));
        }
        if (!details.optString("upload_date", "").isEmpty()) {
            metadata.put("uploadDate", details.optString("upload_date"));
        }
        if (!details.optString("description", "").isEmpty()) {
            String desc = details.optString("description");
            metadata.put("description", desc.length() > 300 ? desc.substring(0, 300) : desc);
        }
        JSONArray formats = details.optJSONArray("formats");
        if (formats != null) {
            List<JSONObject> streams = new ArrayList<>();
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) {
                    continue;
                }
                String acodec = f.optString("acodec", "");
                String vcodec = f.optString("vcodec", "");
                boolean audioOnly = !acodec.isEmpty() && !acodec.equals("none")
                        && (vcodec.isEmpty() || vcodec.equals("none"));
                if (!audioOnly) {
                    continue;
                }
                String lower = acodec.toLowerCase(java.util.Locale.ROOT);
                boolean isOpus = lower.contains("opus");
                boolean isAac = lower.contains("mp4a") || lower.contains("aac");
                String codecName = isOpus ? "Opus" : isAac ? "AAC" : acodec;
                long abr = Math.round(f.has("abr") && !f.isNull("abr")
                        ? f.optDouble("abr") : f.has("tbr") ? f.optDouble("tbr") : 128);
                String ext = f.optString("ext", "");
                if (ext.isEmpty()) {
                    ext = isOpus ? "webm" : "m4a";
                }
                JSONObject s = new JSONObject();
                s.put("formatId", String.valueOf(f.optString("format_id", "")));
                s.put("codec", codecName);
                s.put("bitrateKbps", abr);
                s.put("container", ext);
                if (f.has("asr") && !f.isNull("asr")) {
                    s.put("sampleRateHz", f.optLong("asr"));
                }
                s.put("channels", f.has("audio_channels") && !f.isNull("audio_channels")
                        ? f.optInt("audio_channels") : 2);
                String note = codecName + " ~" + abr + " kbps (" + ext + ")";
                if (f.has("asr") && !f.isNull("asr")) {
                    note += " \u2022 " + (f.optLong("asr") / 1000) + "kHz";
                }
                s.put("note", note);
                streams.add(s);
            }
            streams.sort((a, b) -> Long.compare(b.optLong("bitrateKbps"), a.optLong("bitrateKbps")));
            if (!streams.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (JSONObject s : streams) {
                    arr.put(s);
                }
                metadata.put("nativeStreams", arr);
                metadata.put("bestNativeStream", streams.get(0));
            }
        }
        if (!metadata.has("bestNativeStream")) {
            JSONObject fallback = new JSONObject();
            fallback.put("formatId", "251");
            fallback.put("codec", "Opus");
            fallback.put("bitrateKbps", 160);
            fallback.put("container", "webm");
            fallback.put("sampleRateHz", 48000);
            fallback.put("channels", 2);
            fallback.put("note", "Opus ~160 kbps (48kHz) \u2022 YouTube Max Native Stream");
            metadata.put("bestNativeStream", fallback);
        }
    }

    private String optOr(JSONObject obj, String key, String fallback) {
        String v = obj.optString(key, "");
        return v.isEmpty() ? fallback : v;
    }

    private String firstErrorLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            if (line.contains("ERROR:")) {
                return line;
            }
        }
        return "";
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "Stream probe failed";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
