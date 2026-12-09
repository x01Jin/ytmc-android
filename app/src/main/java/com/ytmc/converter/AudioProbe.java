package com.ytmc.converter;

import android.content.Context;
import android.util.Log;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.FFprobeSession;
import com.arthenica.ffmpegkit.ReturnCode;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tag, duration, and cover probing via FFprobeKit, standing in for
 * desktop music-metadata reads. SAF-stored files are copied to a
 * cache temp because the native tools need real paths; temps are
 * always deleted after use.
 */
public final class AudioProbe {

    private static final String TAG = "YtmcProbe";

    private AudioProbe() {
    }

    public static class ProbeResult {
        public JSONObject tags = new JSONObject();
        public boolean hasCover;
        public Double durationSeconds;
        public String formatName = "";
        public long sizeBytes;
    }

    public static ProbeResult probe(Context context, String storedPath, String fileName) {
        ProbeResult result = new ProbeResult();
        File temp = null;
        try {
            File local = storedPath.startsWith("content://")
                    ? copyToTemp(context, storedPath, fileName)
                    : new File(storedPath);
            if (local == null || !local.exists()) {
                return result;
            }
            temp = storedPath.startsWith("content://") ? local : null;
            result.sizeBytes = local.length();
            String output = runFfprobe("-show_format -show_streams -of json "
                    + quote(local.getAbsolutePath()));
            if (output == null || output.trim().isEmpty()) {
                return result;
            }
            int jsonStart = output.indexOf('{');
            int jsonEnd = output.lastIndexOf('}');
            if (jsonStart < 0 || jsonEnd < jsonStart) {
                Log.w(TAG, "probe output not json len=" + output.length());
                return result;
            }
            JSONObject root;
            try {
                root = new JSONObject(output.substring(jsonStart, jsonEnd + 1));
            } catch (Exception parseError) {
                Log.w(TAG, "probe json parse failed, regex fallback: " + parseError.getMessage());
                parseFallback(output, result);
                return result;
            }
            JSONObject format = root.optJSONObject("format");
            if (format != null) {
                result.formatName = format.optString("format_name", "");
                if (format.has("duration") && !format.isNull("duration")) {
                    double parsed = format.optDouble("duration", Double.NaN);
                    if (!Double.isNaN(parsed)) {
                        result.durationSeconds = parsed;
                    }
                }
                JSONObject tags = format.optJSONObject("tags");
                if (tags != null) {
                    putIfPresent(result.tags, tags, "title", "title");
                    putIfPresent(result.tags, tags, "artist", "artist");
                    putIfPresent(result.tags, tags, "album", "album");
                    putIfPresent(result.tags, tags, "album_artist", "albumArtist");
                    putIfPresent(result.tags, tags, "albumArtist", "albumArtist");
                    putIfPresent(result.tags, tags, "date", "year");
                    putIfPresent(result.tags, tags, "year", "year");
                    putIfPresent(result.tags, tags, "genre", "genre");
                    putIfPresent(result.tags, tags, "track", "trackNumber");
                    putIfPresent(result.tags, tags, "comment", "comment");
                    String year = result.tags.optString("year", "");
                    if (year.length() > 4) {
                        result.tags.put("year", year.substring(0, 4));
                    }
                    String track = result.tags.optString("trackNumber", "");
                    String slash = track.split("/")[0].trim();
                    if (!slash.equals(track)) {
                        result.tags.put("trackNumber", slash);
                    }
                }
            }
            JSONArray streams = root.optJSONArray("streams");
            if (streams != null) {
                for (int i = 0; i < streams.length(); i++) {
                    JSONObject stream = streams.optJSONObject(i);
                    if (stream == null) {
                        continue;
                    }
                    if ("video".equals(stream.optString("codec_type", ""))) {
                        JSONObject disposition = stream.optJSONObject("disposition");
                        int attached = disposition == null ? 0 : disposition.optInt("attached_pic", 0);
                        String codec = stream.optString("codec_name", "");
                        if (attached == 1 || codec.equals("mjpeg") || codec.equals("png")) {
                            result.hasCover = true;
                        }
                    }
                }
            }
            return result;
        } catch (Exception e) {
            Log.w(TAG, "probe failed path=" + storedPath + " err=" + e);
            return result;
        } finally {
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    public static boolean extractArtwork(Context context, String storedPath,
                                         String fileName, File outJpeg) {
        File temp = null;
        try {
            File local = storedPath.startsWith("content://")
                    ? copyToTemp(context, storedPath, fileName)
                    : new File(storedPath);
            if (local == null || !local.exists()) {
                return false;
            }
            temp = storedPath.startsWith("content://") ? local : null;
            String command = "-y -i " + quote(local.getAbsolutePath())
                    + " -an -vcodec mjpeg -frames:v 1 -q:v 2 " + quote(outJpeg.getAbsolutePath());
            FFmpegSession session = runFfmpeg(command);
            return session != null
                    && ReturnCode.isSuccess(session.getReturnCode())
                    && outJpeg.exists() && outJpeg.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    static File copyToTemp(Context context, String storedPath, String fileName) throws Exception {
        String ext = "";
        String sourceName = fileName == null ? "" : fileName;
        int slash = Math.max(sourceName.lastIndexOf('/'), sourceName.lastIndexOf('\\'));
        if (slash >= 0) {
            sourceName = sourceName.substring(slash + 1);
        }
        int dot = sourceName.lastIndexOf('.');
        if (dot >= 0) {
            ext = sourceName.substring(dot);
        }
        File temp = new File(context.getCacheDir(),
                "probe-" + UUID.randomUUID() + ext);
        try (InputStream in = SafFiles.openStored(context, storedPath);
             OutputStream out = new FileOutputStream(temp)) {
            if (in == null) {
                return null;
            }
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return temp;
    }

    private static void parseFallback(String output, ProbeResult result) {
        try {
            int formatIdx = output.lastIndexOf("\"format\"");
            String haystack = formatIdx >= 0 ? output.substring(formatIdx) : output;
            Matcher durationMatch = Pattern.compile(
                    "\"duration\"\\s*:\\s*\"?([0-9]+(?:\\.[0-9]+)?)").matcher(haystack);
            if (durationMatch.find()) {
                result.durationSeconds = Double.parseDouble(durationMatch.group(1));
            }
            String[][] keys = {
                    {"title", "title"}, {"artist", "artist"}, {"album", "album"},
                    {"album_artist", "albumArtist"}, {"albumArtist", "albumArtist"},
                    {"date", "year"}, {"year", "year"}, {"genre", "genre"},
                    {"track", "trackNumber"}, {"comment", "comment"},
            };
            for (String[] pair : keys) {
                Matcher m = Pattern.compile("\"" + pair[0]
                        + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(haystack);
                if (m.find() && !m.group(1).isEmpty()
                        && !result.tags.has(pair[1])) {
                    result.tags.put(pair[1], m.group(1)
                            .replace("\\\"", "\"").replace("\\\\", "\\"));
                }
            }
            String year = result.tags.optString("year", "");
            if (year.length() > 4) {
                result.tags.put("year", year.substring(0, 4));
            }
            String track = result.tags.optString("trackNumber", "");
            String slash = track.split("/")[0].trim();
            if (!slash.equals(track)) {
                result.tags.put("trackNumber", slash);
            }
            boolean videoStream = Pattern.compile(
                    "\"codec_type\"\\s*:\\s*\"video\"").matcher(output).find();
            boolean imageCodec = Pattern.compile(
                    "\"codec_name\"\\s*:\\s*\"(mjpeg|png)\"").matcher(output).find();
            result.hasCover = output.contains("\"attached_pic\": 1")
                    || output.contains("\"attached_pic\":1")
                    || (videoStream && imageCodec);
        } catch (Exception ignored) {
        }
    }

    private static String runFfprobe(String command) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<FFprobeSession> ref = new AtomicReference<>();
        FFprobeKit.executeAsync(command, session -> {
            ref.set(session);
            latch.countDown();
        });
        if (!latch.await(60, TimeUnit.SECONDS)) {
            return null;
        }
        FFprobeSession session = ref.get();
        return session == null ? null : session.getOutput();
    }

    private static FFmpegSession runFfmpeg(String command) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<FFmpegSession> ref = new AtomicReference<>();
        FFmpegKit.executeAsync(command, session -> {
            ref.set(session);
            latch.countDown();
        });
        if (!latch.await(120, TimeUnit.SECONDS)) {
            try {
                FFmpegKit.cancel();
            } catch (Exception ignored) {
            }
            return null;
        }
        return ref.get();
    }

    private static void putIfPresent(JSONObject target, JSONObject source,
                                     String sourceKey, String targetKey) throws Exception {
        if (source.has(sourceKey) && !source.isNull(sourceKey)) {
            String value = source.optString(sourceKey, "");
            if (!value.isEmpty()) {
                target.put(targetKey, value);
            }
        }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
