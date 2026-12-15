package com.ytmc.converter;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Library operations port of the desktop api.ts library/tag routes.
 * Differences forced by the platform, recorded honestly:
 * - tag probing and cover extraction use FFprobeKit/FFmpegKit instead
 *   of music-metadata; covers are re-encoded to mjpeg on extraction.
 * - trim uses stream copy (frame-accurate enough for the supported
 *   containers) instead of the desktop audio edit service.
 * - WAV plus cover art is rejected with a locally worded 400 because
 *   the desktop CoverUnsupportedError text lives in the tag service
 *   which has no Android equivalent yet.
 * - reveal opens the file with a VIEW intent (FileProvider for
 *   internal storage, the SAF document URI for picked folders)
 *   instead of Explorer/Finder.
 */
public class LibraryService {

    private static final String TAG = "YtmcLibrary";
    private static final Set<String> AUDIO_EXTS = Set.of(
            "mp3", "m4a", "flac", "wav", "opus", "ogg", "aac");
    private static final Set<String> EDITABLE_FORMATS = Set.of(
            "mp3", "m4a", "opus", "flac", "wav");

    public static class LibraryException extends Exception {
        public final int status;

        public LibraryException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static class Target {
        String storedPath;
        String fileName;
        String format;
        String title;
        String author;
        String videoId;
        long completedAt;
        JSONObject tags;
        JSONObject record;
        JSONObject job;
    }

    private static class ScanEntry {
        String name;
        String storedPath;
        long size;
        long mtime;
    }

    private final Context appContext;
    private final SettingsService settingsService;
    private final LibraryStore libraryStore;
    private final JobManager jobManager;

    private final java.util.concurrent.atomic.AtomicBoolean probing =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.ExecutorService probeExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    public LibraryService(Context appContext, SettingsService settingsService,
                          LibraryStore libraryStore, JobManager jobManager) {
        this.appContext = appContext;
        this.settingsService = settingsService;
        this.libraryStore = libraryStore;
        this.jobManager = jobManager;
    }

    public JSONObject listLibrary() throws Exception {
        String downloadsDir = settingsService.getDownloadsDir();
        List<JSONObject> records = new ArrayList<>();
        org.json.JSONArray stored = libraryStore.list();
        Set<String> knownNames = new HashSet<>();
        Set<String> knownPaths = new HashSet<>();
        boolean dirty = false;
        for (int i = 0; i < stored.length(); i++) {
            JSONObject record = stored.optJSONObject(i);
            if (record == null) {
                continue;
            }
            String jobId = record.optString("jobId", "");
            String filePath = record.optString("filePath", "");
            if (filePath.isEmpty() || !SafFiles.storedExists(appContext, filePath)) {
                libraryStore.remove(jobId);
                dirty = true;
                continue;
            }
            knownNames.add(record.optString("fileName", ""));
            knownPaths.add(filePath);
            records.add(record);
        }

        List<ScanEntry> toIndex = new ArrayList<>();
        for (ScanEntry entry : scanAudioFiles(downloadsDir)) {
            if (!knownNames.contains(entry.name) && !knownPaths.contains(entry.storedPath)) {
                toIndex.add(entry);
            }
        }
        // Backfill candidates are snapshotted with the unknown files
        // so both kinds of probing share one background pass.
        List<JSONObject> needsTags = new ArrayList<>();
        for (JSONObject record : records) {
            if (!record.has("tags") || record.optJSONObject("tags") == null) {
                needsTags.add(record);
            }
        }

        // Probe new files in the background with bounded concurrency
        // like the desktop scan (mapLimit 4). Answering only after
        // every probe made first-open after a data wipe (empty
        // store) wait on dozens of ffprobe runs, so the GUI sat on
        // Loading or an empty shelf while the scan was healthy.
        // The response carries probing=true and the UI re-polls
        // until the background pass lands; probed records upsert as
        // they complete, so killing the app mid-probe keeps progress.
        if ((!toIndex.isEmpty() || !needsTags.isEmpty())
                && probing.compareAndSet(false, true)) {
            List<ScanEntry> pendingIndex = new ArrayList<>(toIndex);
            List<JSONObject> pendingTags = new ArrayList<>(needsTags);
            probeExecutor.submit(() -> {
                java.util.concurrent.ExecutorService probePool =
                        java.util.concurrent.Executors.newFixedThreadPool(4);
                try {
                    List<java.util.concurrent.Future<AudioProbe.ProbeResult>> probeFutures =
                            new ArrayList<>();
                    for (ScanEntry entry : pendingIndex) {
                        probeFutures.add(probePool.submit(
                                () -> AudioProbe.probe(appContext, entry.storedPath, entry.name)));
                    }
                    for (int scanIndex = 0; scanIndex < pendingIndex.size(); scanIndex++) {
                        ScanEntry entry = pendingIndex.get(scanIndex);
                        String jobId = "file:" + entry.name;
                        AudioProbe.ProbeResult probe;
                        try {
                            probe = probeFutures.get(scanIndex).get();
                        } catch (Exception probeError) {
                            probe = new AudioProbe.ProbeResult();
                        }
                        JSONObject record = new JSONObject();
                        record.put("jobId", jobId);
                        record.put("source", "import");
                        record.put("videoId", "");
                        String title = probe.tags.optString("title", "");
                        record.put("title", title.isEmpty() ? stripExt(entry.name) : title);
                        String artist = probe.tags.optString("artist", "");
                        record.put("author", artist.isEmpty() ? "Local file" : artist);
                        record.put("thumbnail", probe.hasCover ? artworkUrl(jobId, scanArtworkVersion(entry, probe)) : "");
                        record.put("format", extOf(entry.name));
                        record.put("fileName", entry.name);
                        record.put("filePath", entry.storedPath);
                        record.put("fileSizeBytes", entry.size > 0 ? entry.size : probe.sizeBytes);
                        record.put("completedAt", entry.mtime > 0 ? entry.mtime : System.currentTimeMillis());
                        record.put("hasCover", probe.hasCover);
                        record.put("tags", probe.tags);
                        libraryStore.upsert(record);
                    }
                    // Backfill tags for records indexed before ffprobe
                    // parsing was fixed (their first scan produced
                    // empty tags).
                    List<java.util.concurrent.Future<AudioProbe.ProbeResult>> tagFutures =
                            new ArrayList<>();
                    for (JSONObject record : pendingTags) {
                        String path = record.optString("filePath", "");
                        String name = record.optString("fileName", "");
                        tagFutures.add(probePool.submit(
                                () -> AudioProbe.probe(appContext, path, name)));
                    }
                    for (int i = 0; i < pendingTags.size(); i++) {
                        JSONObject record = pendingTags.get(i);
                        AudioProbe.ProbeResult probed;
                        try {
                            probed = tagFutures.get(i).get();
                        } catch (Exception probeError) {
                            continue;
                        }
                        // Persist even an empty probe result so untagged
                        // files are not re-probed on every library load.
                        record.put("hasCover", probed.hasCover);
                        if (probed.tags.length() > 0) {
                            record.put("tags", probed.tags);
                            if ("import".equals(record.optString("source", ""))
                                    && record.optString("title", "")
                                            .equals(stripExt(record.optString("fileName", "")))) {
                                String probedTitle = probed.tags.optString("title", "");
                                if (!probedTitle.isEmpty()) {
                                    record.put("title", probedTitle);
                                }
                            }
                            if ("import".equals(record.optString("source", ""))
                                    && record.optString("author", "").equals("Local file")) {
                                String probedArtist = probed.tags.optString("artist", "");
                                if (!probedArtist.isEmpty()) {
                                    record.put("author", probedArtist);
                                }
                            }
                        }
                        if (probed.hasCover && !record.optBoolean("hasCover", false)) {
                            record.put("hasCover", true);
                        }
                        libraryStore.upsert(record);
                    }
                } catch (Exception probeError) {
                    Log.w("LibraryService", "background library probe failed: " + probeError);
                } finally {
                    probePool.shutdown();
                    probing.set(false);
                }
            });
        }

        for (JSONObject record : records) {
            boolean hasCover = record.has("hasCover") && record.optBoolean("hasCover", false);
            String desired = hasCover
                    ? artworkUrl(record.optString("jobId", ""), artworkVersion(record))
                    : remoteThumbnail(record);
            if (!desired.equals(record.optString("thumbnail", ""))) {
                record.put("thumbnail", desired);
                libraryStore.upsert(record);
                dirty = true;
            }
        }

        long total = 0;
        org.json.JSONArray outRecords = new org.json.JSONArray();
        for (JSONObject record : records) {
            total += record.optLong("fileSizeBytes", 0);
            outRecords.put(record);
        }
        JSONObject data = new JSONObject();
        data.put("downloadsDir", downloadsDir);
        data.put("records", outRecords);
        data.put("totalSizeBytes", total);
        data.put("probing", probing.get());
        return data;
    }

    public byte[] artworkBytes(String id) throws Exception {
        Target target = resolveTarget(id);
        if (target == null || target.storedPath == null
                || !SafFiles.storedExists(appContext, target.storedPath)) {
            return null;
        }
        File temp = new File(appContext.getCacheDir(),
                "art-" + UUID.randomUUID() + ".jpg");
        try {
            boolean ok = AudioProbe.extractArtwork(
                    appContext, target.storedPath, target.fileName, temp);
            if (!ok) {
                return null;
            }
            return JsonFiles.readAllBytes(temp);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    public JSONObject probe(String id) throws Exception {
        Target target = requireTarget(id);
        requireInside(target);
        AudioProbe.ProbeResult probe = AudioProbe.probe(
                appContext, target.storedPath, target.fileName);
        JSONObject data = new JSONObject();
        data.put("durationSeconds", probe.durationSeconds == null
                ? JSONObject.NULL : probe.durationSeconds);
        data.put("format", extOf(target.fileName));
        long size = SafFiles.storedSize(appContext, target.storedPath);
        data.put("sizeBytes", size >= 0 ? size : probe.sizeBytes);
        return data;
    }

    public String delete(String id) throws Exception {
        JSONObject record = libraryStore.findByJobId(id);
        JSONObject job = jobManager.snapshot(id);
        String storedPath = record != null ? record.optString("filePath", "")
                : job == null ? "" : job.optString("outputFilePath", "");
        if (storedPath == null || storedPath.isEmpty()
                || !SafFiles.storedExists(appContext, storedPath)) {
            libraryStore.remove(id);
            return "Library entry removed.";
        }
        if (!isInsideLibrary(storedPath)) {
            throw new LibraryException(400, "File is outside the library folder.");
        }
        if (!SafFiles.deleteStored(appContext, storedPath)) {
            throw new LibraryException(500, "Could not delete the file.");
        }
        libraryStore.remove(id);
        return "File deleted from your library.";
    }

    public void importFile(String decodedFileName, byte[] bodyBytes) throws Exception {
        String fileName = decodedFileName;
        byte[] data = bodyBytes == null ? new byte[0] : bodyBytes;
        String looksJson = new String(data, 0, Math.min(data.length, 512),
                StandardCharsets.UTF_8).trim();
        if (looksJson.startsWith("{")) {
            try {
                JSONObject json = new JSONObject(new String(data, StandardCharsets.UTF_8));
                if (fileName == null || fileName.isEmpty()) {
                    fileName = json.optString("fileName", "");
                }
                String encoded = json.optString("data", "");
                if (!encoded.isEmpty()) {
                    data = Base64.decode(encoded, Base64.DEFAULT);
                }
            } catch (Exception ignored) {
            }
        }
        String ext = fileName == null ? "" : extOf(baseName(fileName));
        if (fileName == null || fileName.isEmpty() || !AUDIO_EXTS.contains(ext) || data.length == 0) {
            throw new LibraryException(400, "Drop an audio file supported by the library.");
        }
        String safeName = baseName(fileName);
        String downloadsDir = settingsService.getDownloadsDir();
        String finalName = SafFiles.dedupeName(appContext, downloadsDir, safeName);
        File temp = new File(appContext.getCacheDir(), "import-" + UUID.randomUUID());
        try {
            try (OutputStream out = new FileOutputStream(temp)) {
                out.write(data);
            }
            String storedPath = SafFiles.copyIntoDownloads(
                    appContext, downloadsDir, temp, finalName);
            AudioProbe.ProbeResult probe = AudioProbe.probe(appContext, storedPath, finalName);
            String jobId = "file:" + finalName;
            JSONObject record = new JSONObject();
            record.put("jobId", jobId);
            record.put("source", "import");
            record.put("videoId", "");
            String title = probe.tags.optString("title", "");
            record.put("title", title.isEmpty() ? stripExt(finalName) : title);
            String artist = probe.tags.optString("artist", "");
            record.put("author", artist.isEmpty() ? "Local file" : artist);
            record.put("thumbnail", probe.hasCover ? artworkUrl(jobId, temp.length() + "-" + Integer.toHexString(finalName.hashCode())) : "");
            record.put("format", ext);
            record.put("fileName", finalName);
            record.put("filePath", storedPath);
            record.put("fileSizeBytes", temp.length());
            record.put("completedAt", storedMtime(storedPath));
            record.put("hasCover", probe.hasCover);
            record.put("tags", probe.tags);
            libraryStore.upsert(record);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    public JSONObject trim(String id, String startRaw, String endRaw) throws Exception {
        Target target = requireTarget(id);
        requireInside(target);
        Double startSecs = null;
        boolean startInvalid = false;
        if (startRaw == null || startRaw.trim().isEmpty()) {
            startSecs = 0d;
        } else {
            startSecs = ConversionService.parseTrimSeconds(startRaw, null);
            startInvalid = startSecs == null;
        }
        Double endSecs = null;
        boolean endInvalid = false;
        if (endRaw != null && !endRaw.trim().isEmpty()) {
            endSecs = ConversionService.parseTrimSeconds(endRaw, null);
            endInvalid = endSecs == null;
        }
        if (startInvalid || endInvalid) {
            throw new LibraryException(400,
                    "Invalid trim times. Use seconds or MM:SS (e.g. 15 or 0:15).");
        }
        if (startSecs < 0 || (endSecs != null && endSecs <= startSecs)) {
            throw new LibraryException(400, "Trim start must be before trim end.");
        }
        AudioProbe.ProbeResult probe = AudioProbe.probe(
                appContext, target.storedPath, target.fileName);
        if (probe.durationSeconds != null) {
            if (startSecs >= probe.durationSeconds) {
                throw new LibraryException(400, "Trim start is past the end of the track.");
            }
            if (endSecs != null && endSecs > probe.durationSeconds) {
                throw new LibraryException(400, "Trim end is past the end of the track.");
            }
        }
        File tempIn = null;
        File tempOut = new File(appContext.getCacheDir(),
                "trim-" + UUID.randomUUID() + "." + target.format);
        try {
            File input = localInput(target.storedPath, target.fileName);
            tempIn = target.storedPath.startsWith("content://") ? input : null;
            StringBuilder cmd = new StringBuilder();
            cmd.append("-y");
            if (startSecs > 0) {
                cmd.append(" -ss ").append(formatSeconds(startSecs));
            }
            cmd.append(" -i ").append(quote(input.getAbsolutePath()));
            if (endSecs != null) {
                cmd.append(" -t ").append(formatSeconds(endSecs - startSecs));
            }
            cmd.append(" -c copy ").append(quote(tempOut.getAbsolutePath()));
            FFmpegSession session = runFfmpeg(cmd.toString());
            if (!ReturnCode.isSuccess(session.getReturnCode())) {
                throw new LibraryException(500, firstLine(session.getOutput()));
            }
            String oldPath = target.storedPath;
            String fileName = target.fileName;
            if (!SafFiles.deleteStored(appContext, oldPath)) {
                throw new LibraryException(500, "Could not replace the trimmed file.");
            }
            String newStored = SafFiles.copyIntoDownloads(
                    appContext, settingsService.getDownloadsDir(), tempOut, fileName);
            newStored = SafFiles.renameStored(appContext,
                    settingsService.getDownloadsDir(), newStored, fileName);
            fileName = SafFiles.storedName(appContext, newStored, fileName);
            long size = SafFiles.storedSize(appContext, newStored);
            JSONObject result = new JSONObject();
            result.put("filePath", newStored);
            result.put("fileName", fileName);
            result.put("fileSizeBytes", size >= 0 ? size : tempOut.length());
            result.put("format", target.format);
            updateRecordAfterFileChange(target, newStored, fileName, target.format,
                    size >= 0 ? size : tempOut.length(), target.title, target.author,
                    target.tags, probe.hasCover);
            return result;
        } finally {
            if (tempIn != null) {
                //noinspection ResultOfMethodCallIgnored
                tempIn.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tempOut.delete();
        }
    }

    public JSONObject edit(String id, JSONObject body) throws Exception {
        Target target = requireTarget(id);
        requireInside(target);
        String nextFormat = body.has("format") && !body.isNull("format")
                ? body.optString("format", "").toLowerCase(Locale.ROOT) : target.format;
        if (!EDITABLE_FORMATS.contains(nextFormat)) {
            throw new LibraryException(400, "Unsupported format. Choose one of: "
                    + String.join(", ", "mp3", "m4a", "opus", "flac", "wav") + ".");
        }
        String nextTitle = body.has("title") && !body.isNull("title")
                ? String.valueOf(body.opt("title")).trim() : target.title;
        String nextAuthor = body.has("artist") && !body.isNull("artist")
                ? String.valueOf(body.opt("artist")).trim() : target.author;
        if (nextTitle.isEmpty()) {
            throw new LibraryException(400, "Title cannot be empty.");
        }
        int gain = 100;
        if (body.has("volumeBoost") && !body.isNull("volumeBoost")) {
            Object raw = body.opt("volumeBoost");
            gain = raw instanceof Number ? ((Number) raw).intValue() : parseIntOr(raw, -1);
        }
        if (!(gain == 100 || gain == 125 || gain == 150)) {
            throw new LibraryException(400, "Invalid volume gain.");
        }
        String bitrate = body.has("bitrate") && !body.isNull("bitrate")
                ? body.optString("bitrate", "native") : "native";

        File tempIn = null;
        File coverTemp = null;
        File tempOut = new File(appContext.getCacheDir(),
                "edit-" + UUID.randomUUID() + "." + nextFormat);
        try {
            File input = localInput(target.storedPath, target.fileName);
            tempIn = target.storedPath.startsWith("content://") ? input : null;
            AudioProbe.ProbeResult before = AudioProbe.probe(
                    appContext, input.getAbsolutePath(), target.fileName);
            boolean coverOk = false;
            if (before.hasCover && !nextFormat.equals("wav")) {
                coverTemp = new File(appContext.getCacheDir(),
                        "edit-cover-" + UUID.randomUUID() + ".jpg");
                coverOk = AudioProbe.extractArtwork(
                        appContext, input.getAbsolutePath(), target.fileName, coverTemp);
            }
            boolean coverDropped = before.hasCover && !coverOk;
            StringBuilder cmd = new StringBuilder();
            cmd.append("-y -i ").append(quote(input.getAbsolutePath()));
            if (coverOk) {
                cmd.append(" -i ").append(quote(coverTemp.getAbsolutePath()));
            }
            cmd.append(" -map 0:a");
            if (coverOk) {
                cmd.append(" -map 1:v");
            }
            appendCodecArgs(cmd, nextFormat, bitrate);
            if (gain != 100) {
                cmd.append(" -af volume=").append(gainValue(gain));
            }
            if (coverOk) {
                cmd.append(" -disposition:v attached_pic");
            }
            cmd.append(" -metadata title=").append(quote(sanitizeForCommand(nextTitle)));
            cmd.append(" -metadata artist=").append(quote(sanitizeForCommand(nextAuthor)));
            appendPreservedMetadata(cmd, before.tags);
            cmd.append(' ').append(quote(tempOut.getAbsolutePath()));
            FFmpegSession session = runFfmpeg(cmd.toString());
            if (!ReturnCode.isSuccess(session.getReturnCode())) {
                throw new LibraryException(500, firstLine(session.getOutput()));
            }
            String displayName = ConversionService.buildDisplayFileName(
                    nextAuthor.isEmpty() ? "Unknown" : nextAuthor, nextTitle, nextFormat);
            String downloadsDir = settingsService.getDownloadsDir();
            String currentName = displayName.equals(target.fileName)
                    ? target.fileName
                    : SafFiles.dedupeName(appContext, downloadsDir, displayName);
            String oldPath = target.storedPath;
            String newStored = SafFiles.copyIntoDownloads(
                    appContext, downloadsDir, tempOut, currentName);
            if (!newStored.equals(oldPath)) {
                SafFiles.deleteStored(appContext, oldPath);
            }
            newStored = SafFiles.renameStored(appContext, downloadsDir, newStored, displayName);
            currentName = SafFiles.storedName(appContext, newStored, currentName);
            long size = SafFiles.storedSize(appContext, newStored);
            if (size < 0) {
                size = tempOut.length();
            }
            AudioProbe.ProbeResult after = AudioProbe.probe(
                    appContext, tempOut.getAbsolutePath(), currentName);
            JSONObject mergedTags = new JSONObject();
            if (target.tags != null) {
                copyKeys(target.tags, mergedTags);
            }
            copyKeys(after.tags, mergedTags);
            if (mergedTags.length() == 0) {
                mergedTags.put("title", nextTitle);
                mergedTags.put("artist", nextAuthor);
            }
            updateRecordAfterFileChange(target, newStored, currentName, nextFormat,
                    size, nextTitle, nextAuthor, mergedTags, coverOk);
            JSONObject data = new JSONObject();
            data.put("filePath", newStored);
            data.put("fileName", currentName);
            data.put("fileSizeBytes", size);
            data.put("format", nextFormat);
            data.put("coverDropped", coverDropped);
            JSONObject envelope = new JSONObject();
            envelope.put("message", coverDropped
                    ? "Changes applied. Note: cover art could not be carried to the new container, audio is intact."
                    : "Changes applied.");
            envelope.put("data", data);
            return envelope;
        } finally {
            if (tempIn != null) {
                //noinspection ResultOfMethodCallIgnored
                tempIn.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tempOut.delete();
            if (coverTemp != null) {
                //noinspection ResultOfMethodCallIgnored
                coverTemp.delete();
            }
        }
    }

    public JSONObject applyTags(String id, JSONObject tagsPatch) throws Exception {
        if (tagsPatch == null) {
            throw new LibraryException(400, "Valid music tags are required");
        }
        if (tagsPatch.has("title") && !tagsPatch.isNull("title")
                && tagsPatch.optString("title", "").trim().isEmpty()) {
            throw new LibraryException(400,
                    "Valid music tags with at least a title are required");
        }
        Target target = requireTarget(id);
        requireInside(target);
        String format = extOf(target.fileName);
        boolean removeCover = tagsPatch.optBoolean("removeCover", false);
        String coverData = tagsPatch.optString("coverData", "");
        String coverUrl = tagsPatch.optString("coverUrl", "");
        boolean hasCoverIntent = !coverData.isEmpty()
                || (coverUrl.startsWith("http://") || coverUrl.startsWith("https://"));
        if (format.equals("wav") && (hasCoverIntent || removeCover)) {
            throw new LibraryException(400, "Cover art is not supported for WAV files.");
        }

        JSONObject merged = new JSONObject();
        if (target.tags != null) {
            copyKeys(target.tags, merged);
        }
        java.util.Iterator<String> patchKeys = tagsPatch.keys();
        while (patchKeys.hasNext()) {
            String key = patchKeys.next();
            if (!tagsPatch.isNull(key)) {
                merged.put(key, tagsPatch.opt(key));
            }
        }
        String effTitle = merged.optString("title", "");
        if (effTitle.isEmpty()) {
            effTitle = target.title;
        }
        String effArtist = merged.optString("artist", "");
        if (effArtist.isEmpty()) {
            effArtist = target.author;
        }

        File tempIn = null;
        File coverTemp = null;
        File tempOut = new File(appContext.getCacheDir(),
                "tag-" + UUID.randomUUID() + "." + format);
        boolean coverDropped = false;
        String coverDropReason = null;
        boolean taggedWithCover = false;
        long applyStartMs = System.currentTimeMillis();
        try {
            File input = localInput(target.storedPath, target.fileName);
            tempIn = target.storedPath.startsWith("content://") ? input : null;
            if (!removeCover) {
                if (!coverData.isEmpty()) {
                    coverTemp = decodeCoverData(coverData);
                } else if (coverUrl.startsWith("http://") || coverUrl.startsWith("https://")) {
                    coverTemp = downloadCoverTemp(coverUrl);
                } else {
                    AudioProbe.ProbeResult existing = AudioProbe.probe(
                            appContext, input.getAbsolutePath(), target.fileName);
                    if (existing.hasCover) {
                        File extracted = new File(appContext.getCacheDir(),
                                "tag-keep-" + UUID.randomUUID() + ".jpg");
                        if (AudioProbe.extractArtwork(
                                appContext, input.getAbsolutePath(), target.fileName, extracted)) {
                            coverTemp = extracted;
                        }
                    }
                }
            }
            String command = buildTagCommand(input, coverTemp, tempOut, merged,
                    effTitle, effArtist, format);
            FFmpegSession session = runFfmpeg(command);
            if (!ReturnCode.isSuccess(session.getReturnCode())) {
                if (coverTemp != null) {
                    coverDropped = true;
                    coverDropReason = firstLine(session.getOutput());
                    String retry = buildTagCommand(input, null, tempOut, merged,
                            effTitle, effArtist, format);
                    session = runFfmpeg(retry);
                    if (!ReturnCode.isSuccess(session.getReturnCode())) {
                        throw new LibraryException(500, firstLine(session.getOutput()));
                    }
                } else {
                    throw new LibraryException(500, firstLine(session.getOutput()));
                }
            } else {
                taggedWithCover = coverTemp != null;
            }

            String displayName = ConversionService.buildDisplayFileName(
                    effArtist.isEmpty() ? "Unknown" : effArtist, effTitle, format);
            String downloadsDir = settingsService.getDownloadsDir();
            String finalName = displayName.equals(target.fileName)
                    ? target.fileName
                    : SafFiles.dedupeName(appContext, downloadsDir, displayName);
            String oldPath = target.storedPath;
            String newStored = SafFiles.copyIntoDownloads(
                    appContext, downloadsDir, tempOut, finalName);
            if (!newStored.equals(oldPath)) {
                SafFiles.deleteStored(appContext, oldPath);
            }
            // SAF dedupes the copy while the old file exists; now
            // that it is gone, normalize the name back to displayName.
            newStored = SafFiles.renameStored(appContext, downloadsDir, newStored, displayName);
            finalName = SafFiles.storedName(appContext, newStored, finalName);
            long size = SafFiles.storedSize(appContext, newStored);
            if (size < 0) {
                size = tempOut.length();
            }

            JSONObject storedTags = new JSONObject();
            copyKeys(merged, storedTags);
            storedTags.remove("coverData");
            storedTags.remove("removeCover");
            storedTags.put("title", effTitle);
            storedTags.put("artist", effArtist);
            if (removeCover || !coverData.isEmpty()) {
                storedTags.remove("coverUrl");
            } else if (coverUrl.startsWith("http://") || coverUrl.startsWith("https://")) {
                storedTags.put("coverUrl", coverUrl);
            } else if (target.tags != null
                    && isFetchable(target.tags.optString("coverUrl", ""))) {
                storedTags.put("coverUrl", target.tags.optString("coverUrl"));
            } else {
                storedTags.remove("coverUrl");
            }

            boolean hasCoverFinal = taggedWithCover;
            JSONObject updatedRecord = updateRecordAfterFileChange(target, newStored, finalName, format,
                    size, effTitle, effArtist, storedTags, hasCoverFinal);

            JSONObject jobObject = new JSONObject();
            if (target.job != null) {
                JSONObject snapshot = target.job;
                jobObject.put("id", snapshot.optString("id", id));
                jobObject.put("videoId", snapshot.optString("videoId", target.videoId));
                jobObject.put("title", effTitle);
                jobObject.put("author", effArtist);
                jobObject.put("thumbnail", hasCoverFinal
                        ? artworkUrl(id, artworkVersion(updatedRecord)) : snapshot.optString("thumbnail", ""));
                jobObject.put("format", format);
                jobObject.put("bitrate", snapshot.optString("bitrate", "native"));
                jobObject.put("status", snapshot.optString("status", "completed"));
                jobObject.put("progress", snapshot.optInt("progress", 100));
                jobObject.put("stageMessage", snapshot.optString("stageMessage", "Finished"));
                jobObject.put("outputFilePath", newStored);
                jobObject.put("outputFileName", finalName);
                jobObject.put("fileSizeBytes", size);
                jobObject.put("tags", storedTags);
                jobManager.updateJob(id, JobManager.patch(
                        "title", effTitle, "author", effArtist,
                        "outputFilePath", newStored, "outputFileName", finalName,
                        "fileSizeBytes", size, "tags", storedTags));
            } else {
                jobObject.put("id", id);
                jobObject.put("videoId", target.videoId);
                jobObject.put("title", effTitle);
                jobObject.put("author", effArtist);
                jobObject.put("thumbnail", hasCoverFinal ? artworkUrl(id, artworkVersion(updatedRecord)) : "");
                jobObject.put("format", format);
                jobObject.put("outputFilePath", newStored);
                jobObject.put("outputFileName", finalName);
                jobObject.put("fileSizeBytes", size);
                jobObject.put("tags", storedTags);
            }

            Log.w(TAG, "applyTags done ms=" + (System.currentTimeMillis() - applyStartMs)
                    + " coverDropped=" + coverDropped + " finalName=" + finalName);
            JSONObject envelope = new JSONObject();
            envelope.put("message", coverDropped
                    ? "Tags saved, but cover art was dropped (" + coverDropReason
                            + "). Audio is intact."
                    : "Audio tags updated successfully");
            envelope.put("coverDropped", coverDropped);
            if (coverDropped) {
                envelope.put("coverDropReason", coverDropReason);
            }
            envelope.put("job", jobObject);
            return envelope;
        } finally {
            if (tempIn != null) {
                //noinspection ResultOfMethodCallIgnored
                tempIn.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tempOut.delete();
            if (coverTemp != null) {
                //noinspection ResultOfMethodCallIgnored
                coverTemp.delete();
            }
        }
    }

    public String reveal(String id) throws Exception {
        Target target = requireTarget(id);
        requireInside(target);
        Uri uri;
        if (target.storedPath.startsWith("content://")) {
            uri = Uri.parse(target.storedPath);
        } else {
            uri = FileProvider.getUriForFile(appContext,
                    appContext.getPackageName() + ".fileprovider",
                    new File(target.storedPath));
        }
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(uri, mimeForFile(target.fileName));
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            appContext.startActivity(view);
        } catch (ActivityNotFoundException notFound) {
            Intent chooser = Intent.createChooser(view, "Open audio file");
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                appContext.startActivity(chooser);
            } catch (Exception e) {
                throw new LibraryException(500, "Could not reveal the file.");
            }
        }
        return target.storedPath;
    }

    private Target requireTarget(String id) throws Exception {
        Target target = resolveTarget(id);
        if (target == null) {
            throw new LibraryException(404, "Audio file not found");
        }
        return target;
    }

    private Target resolveTarget(String id) {
        JSONObject job = jobManager.snapshot(id);
        JSONObject record = libraryStore.findByJobId(id);
        String storedPath = null;
        if (job != null && !job.optString("outputFilePath", "").isEmpty()
                && SafFiles.storedExists(appContext, job.optString("outputFilePath"))) {
            storedPath = job.optString("outputFilePath");
        } else if (record != null && !record.optString("filePath", "").isEmpty()
                && SafFiles.storedExists(appContext, record.optString("filePath"))) {
            storedPath = record.optString("filePath");
        }
        if (storedPath == null) {
            return null;
        }
        Target target = new Target();
        target.storedPath = storedPath;
        target.job = job;
        target.record = record;
        target.fileName = firstNonEmpty(
                job == null ? "" : job.optString("outputFileName", ""),
                record == null ? "" : record.optString("fileName", ""),
                baseName(storedPath));
        target.format = extOf(target.fileName);
        target.title = firstNonEmpty(
                record == null ? "" : record.optString("title", ""),
                job == null ? "" : job.optString("title", ""),
                stripExt(target.fileName));
        target.author = firstNonEmpty(
                record == null ? "" : record.optString("author", ""),
                job == null ? "" : job.optString("author", ""),
                "Unknown");
        target.videoId = firstNonEmpty(
                record == null ? "" : record.optString("videoId", ""),
                job == null ? "" : job.optString("videoId", ""),
                id);
        target.completedAt = record != null
                ? record.optLong("completedAt", 0)
                : job == null ? 0 : job.optLong("completedAt", job.optLong("createdAt", 0));
        target.tags = record != null && record.has("tags")
                ? record.optJSONObject("tags")
                : job != null && job.has("tags") ? job.optJSONObject("tags") : null;
        return target;
    }

    private void requireInside(Target target) throws Exception {
        if (!isInsideLibrary(target.storedPath)) {
            throw new LibraryException(400, "File is outside the library folder.");
        }
    }

    private boolean isInsideLibrary(String storedPath) throws Exception {
        String downloadsDir = settingsService.getDownloadsDir();
        if (SafFiles.isSafUri(downloadsDir)) {
            return storedPath.startsWith(downloadsDir);
        }
        if (storedPath.startsWith("content://")) {
            return false;
        }
        File dir = new File(downloadsDir).getCanonicalFile();
        File file = new File(storedPath).getCanonicalFile();
        String dirPath = dir.getPath();
        String filePath = file.getPath();
        return filePath.equals(dirPath) || filePath.startsWith(dirPath + File.separator);
    }

    private JSONObject updateRecordAfterFileChange(Target target, String newStored, String fileName,
                                             String format, long size, String title,
                                             String author, JSONObject tags, boolean hasCover)
            throws Exception {
        JSONObject record = target.record != null
                ? new JSONObject(target.record.toString())
                : new JSONObject();
        String jobId = record.optString("jobId", "");
        if (jobId.isEmpty()) {
            jobId = target.job != null ? target.job.optString("id", "") : "";
        }
        if (!record.has("source")) {
            record.put("source", target.job != null ? "conversion" : "import");
        }
        record.put("jobId", jobId);
        record.put("videoId", target.videoId);
        record.put("title", title);
        record.put("author", author);
        String sourceThumbnail = firstNonEmpty(
                target.record == null ? "" : target.record.optString("sourceThumbnail", ""),
                target.job == null ? "" : target.job.optString("thumbnail", ""));
        long mediaVersion = record.optLong("mediaVersion", 0) + 1;
        record.put("mediaVersion", mediaVersion);
        String version = mediaVersion + "-" + size + "-"
                + Integer.toHexString((fileName == null ? "" : fileName).hashCode());
        record.put("thumbnail", hasCover ? artworkUrl(jobId, version)
                : isFetchable(sourceThumbnail) ? sourceThumbnail : "");
        if (isFetchable(sourceThumbnail) && !record.has("sourceThumbnail")) {
            record.put("sourceThumbnail", sourceThumbnail);
        }
        record.put("format", format);
        record.put("fileName", fileName);
        record.put("filePath", newStored);
        record.put("fileSizeBytes", size);
        record.put("completedAt", target.completedAt > 0
                ? target.completedAt : System.currentTimeMillis());
        record.put("hasCover", hasCover);
        if (tags != null && tags.length() > 0) {
            record.put("tags", tags);
        }
        if (!jobId.isEmpty()) {
            libraryStore.upsert(record);
        }
        return record;
    }

    private List<ScanEntry> scanAudioFiles(String downloadsDir) {
        List<ScanEntry> out = new ArrayList<>();
        try {
            if (SafFiles.isSafUri(downloadsDir)) {
                DocumentFile tree = DocumentFile.fromTreeUri(
                        appContext, Uri.parse(downloadsDir));
                if (tree == null || !tree.exists()) {
                    return out;
                }
                for (DocumentFile child : tree.listFiles()) {
                    String name = child.getName();
                    if (name == null || !child.isFile() || !AUDIO_EXTS.contains(extOf(name))) {
                        continue;
                    }
                    ScanEntry entry = new ScanEntry();
                    entry.name = name;
                    entry.storedPath = child.getUri().toString();
                    entry.size = child.length();
                    entry.mtime = child.lastModified();
                    out.add(entry);
                }
            } else {
                File dir = new File(downloadsDir);
                File[] files = dir.listFiles();
                if (files == null) {
                    return out;
                }
                for (File file : files) {
                    if (!file.isFile() || !AUDIO_EXTS.contains(extOf(file.getName()))) {
                        continue;
                    }
                    ScanEntry entry = new ScanEntry();
                    entry.name = file.getName();
                    entry.storedPath = file.getAbsolutePath();
                    entry.size = file.length();
                    entry.mtime = file.lastModified();
                    out.add(entry);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "library scan failed: " + e);
        }
        return out;
    }

    private String artworkUrl(String jobId, String version) throws Exception {
        return "/api/library/" + URLEncoder.encode(jobId, "UTF-8") + "/artwork?v="
                + URLEncoder.encode(version, "UTF-8");
    }

    private static String artworkVersion(JSONObject record) {
        return record.optLong("mediaVersion", 0) + "-" + record.optLong("fileSizeBytes", 0)
                + "-" + Integer.toHexString(record.optString("fileName", "").hashCode());
    }

    private static String scanArtworkVersion(ScanEntry entry, AudioProbe.ProbeResult probe) {
        long size = entry.size > 0 ? entry.size : probe.sizeBytes;
        long mtime = entry.mtime > 0 ? entry.mtime : 0;
        return size + "-" + mtime + "-" + Integer.toHexString(entry.name.hashCode());
    }

    private String remoteThumbnail(JSONObject record) {
        String source = record.optString("sourceThumbnail", "");
        if (isFetchable(source)) {
            return source;
        }
        String thumb = record.optString("thumbnail", "");
        return isFetchable(thumb) ? thumb : "";
    }

    private boolean isFetchable(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    private long storedMtime(String storedPath) {
        try {
            if (storedPath.startsWith("content://")) {
                DocumentFile doc = DocumentFile.fromSingleUri(
                        appContext, Uri.parse(storedPath));
                return doc == null ? System.currentTimeMillis() : doc.lastModified();
            }
            File file = new File(storedPath);
            long mtime = file.lastModified();
            return mtime > 0 ? mtime : System.currentTimeMillis();
        } catch (Exception e) {
            return System.currentTimeMillis();
        }
    }

    private File localInput(String storedPath, String fileName) throws Exception {
        if (!storedPath.startsWith("content://")) {
            return new File(storedPath);
        }
        return AudioProbe.copyToTemp(appContext, storedPath, fileName);
    }

    private String buildTagCommand(File input, File cover, File out, JSONObject merged,
                                   String effTitle, String effArtist, String format) {
        StringBuilder cmd = new StringBuilder();
        cmd.append("-y -i ").append(quote(input.getAbsolutePath()));
        boolean hasCover = cover != null && cover.exists() && cover.length() > 0;
        if (hasCover) {
            cmd.append(" -i ").append(quote(cover.getAbsolutePath()));
        }
        cmd.append(" -map 0:a");
        if (hasCover) {
            cmd.append(" -map 1:v");
        }
        cmd.append(" -c copy");
        if (hasCover) {
            cmd.append(" -id3v2_version 3 -disposition:v attached_pic");
        }
        cmd.append(" -metadata title=").append(quote(sanitizeForCommand(effTitle)));
        cmd.append(" -metadata artist=").append(quote(sanitizeForCommand(effArtist)));
        appendMetadataFields(cmd, merged);
        cmd.append(' ').append(quote(out.getAbsolutePath()));
        return cmd.toString();
    }

    private void appendMetadataFields(StringBuilder cmd, JSONObject tags) {
        appendMeta(cmd, tags, "album", "album");
        appendMeta(cmd, tags, "albumArtist", "album_artist");
        appendMeta(cmd, tags, "year", "date");
        appendMeta(cmd, tags, "genre", "genre");
        appendMeta(cmd, tags, "trackNumber", "track");
        appendMeta(cmd, tags, "comment", "comment");
    }

    private void appendPreservedMetadata(StringBuilder cmd, JSONObject tags) {
        if (tags == null) {
            return;
        }
        appendMeta(cmd, tags, "album", "album");
        appendMeta(cmd, tags, "albumArtist", "album_artist");
        appendMeta(cmd, tags, "year", "date");
        appendMeta(cmd, tags, "genre", "genre");
        appendMeta(cmd, tags, "trackNumber", "track");
        appendMeta(cmd, tags, "comment", "comment");
    }

    private void appendMeta(StringBuilder cmd, JSONObject tags, String key, String ffmpegKey) {
        if (tags == null || !tags.has(key) || tags.isNull(key)) {
            return;
        }
        String value = sanitizeForCommand(tags.optString(key, ""));
        if (!value.isEmpty()) {
            cmd.append(" -metadata ").append(ffmpegKey).append("=").append(quote(value));
        }
    }

    private void appendCodecArgs(StringBuilder cmd, String format, String bitrate) {
        switch (format) {
            case "mp3":
                cmd.append(" -c:a libmp3lame -b:a ")
                        .append(bitrate.equals("native") ? "160k" : bitrate);
                break;
            case "flac":
                cmd.append(" -c:a flac");
                break;
            case "wav":
                cmd.append(" -c:a pcm_s16le");
                break;
            case "m4a":
                cmd.append(" -c:a aac -b:a ")
                        .append(bitrate.equals("native") ? "128k" : bitrate);
                break;
            case "opus":
            default:
                cmd.append(" -c:a libopus -b:a ")
                        .append(bitrate.equals("native") ? "160k" : bitrate);
                break;
        }
    }

    private File decodeCoverData(String coverData) throws Exception {
        int comma = coverData.indexOf(',');
        String base64 = comma >= 0 ? coverData.substring(comma + 1) : coverData;
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
        if (bytes.length == 0) {
            return null;
        }
        String ext = coverData.substring(0, Math.max(0, comma)).contains("png") ? ".png" : ".jpg";
        File temp = new File(appContext.getCacheDir(),
                "tag-cover-" + UUID.randomUUID() + ext);
        try (OutputStream out = new FileOutputStream(temp)) {
            out.write(bytes);
        }
        return temp.length() > 0 ? temp : null;
    }

    private File downloadCoverTemp(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) {
                return null;
            }
            File temp = new File(appContext.getCacheDir(),
                    "tag-cover-" + UUID.randomUUID() + ".jpg");
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return temp.length() > 0 ? temp : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private FFmpegSession runFfmpeg(String command) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<FFmpegSession> ref = new AtomicReference<>();
        FFmpegKit.executeAsync(command, session -> {
            ref.set(session);
            latch.countDown();
        });
        if (!latch.await(10, TimeUnit.MINUTES)) {
            try {
                FFmpegKit.cancel();
            } catch (Exception ignored) {
            }
            throw new LibraryException(500, "ffmpeg timed out");
        }
        FFmpegSession session = ref.get();
        if (session == null) {
            throw new LibraryException(500, "ffmpeg produced no result");
        }
        return session;
    }

    private String gainValue(int volumeBoost) {
        double gain = volumeBoost / 100.0;
        return gain == Math.floor(gain) ? String.valueOf((int) gain) : String.valueOf(gain);
    }

    private String formatSeconds(double seconds) {
        return seconds == Math.floor(seconds)
                ? String.valueOf((long) seconds) : String.valueOf(seconds);
    }

    private int parseIntOr(Object raw, int fallback) {
        try {
            return Integer.parseInt(String.valueOf(raw).trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private String mimeForFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".flac")) {
            return "audio/flac";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".opus")) {
            return "audio/ogg";
        }
        return "audio/*";
    }

    private String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private String extOf(String name) {
        if (name == null) {
            return "";
        }
        String base = baseName(name);
        int dot = base.lastIndexOf('.');
        return dot >= 0 && dot < base.length() - 1
                ? base.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private String baseName(String path) {
        if (path == null) {
            return "";
        }
        String cleaned = path.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        return slash >= 0 ? cleaned.substring(slash + 1) : cleaned;
    }

    private String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private void copyKeys(JSONObject from, JSONObject to) {
        if (from == null) {
            return;
        }
        java.util.Iterator<String> keys = from.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            try {
                to.put(key, from.opt(key));
            } catch (Exception ignored) {
            }
        }
    }

    private String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private String sanitizeForCommand(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("'", "").replace("\"", "")
                .replace("\n", " ").replace("\r", " ").trim();
    }

    private String firstLine(String text) {
        if (text == null || text.trim().isEmpty()) {
            return "unknown error";
        }
        for (String line : text.split("\n")) {
            if (line.contains("ERROR:") || line.contains("error")) {
                return line.trim();
            }
        }
        return text.trim().split("\n")[0];
    }
}
